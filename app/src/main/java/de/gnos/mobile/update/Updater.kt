package de.gnos.mobile.update

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import de.gnos.mobile.core.GnosCore
import de.gnos.mobile.core.UpdateInfo
import de.gnos.mobile.core.parseUpdateInfo
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.radio.RadioService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Phase des App-Updates fuer die Anzeige im Banner.
 */
enum class UpdatePhase {
    IDLE,
    NEEDS_PERMISSION,
    CLEANING,
    DISCONNECTING,
    DOWNLOADING,
    INSTALLING,
    BROWSER_OPENED,
}

/**
 * Zustand der App-Aktualisierung fuer UI und Einstellungen.
 */
data class UpdateUiState(
    val checking: Boolean = false,
    val available: UpdateInfo? = null,
    val bannerDismissed: Boolean = false,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val downloadPercent: Int? = null,
    val bannerError: String? = null,
    val settingsResult: String? = null,
) {
    val busy: Boolean
        get() = phase == UpdatePhase.NEEDS_PERMISSION ||
            phase == UpdatePhase.CLEANING ||
            phase == UpdatePhase.DISCONNECTING ||
            phase == UpdatePhase.DOWNLOADING ||
            phase == UpdatePhase.INSTALLING

    val blocksConnection: Boolean
        get() = phase == UpdatePhase.DISCONNECTING ||
            phase == UpdatePhase.DOWNLOADING ||
            phase == UpdatePhase.INSTALLING
}

/**
 * Singleton fuer Update-Suche auf GitHub, Download mit Pruefsummenkontrolle und
 * Installation ueber eine PackageInstaller-Sitzung.
 *
 * Die Installation wartet bewusst geduldig: Auf Geraeten mit defektem Play-Protect-Dialog
 * (Play Store 55.1.11-31 auf Android 13) startet der Dialog nicht, und Android beendet die
 * Pruefung erst nach etwa 75 Sekunden mit "erlaubt". Ein zu frueher Abbruch macht das Update
 * scheinbar unmoeglich; deshalb bleibt die Sitzung aktiv und die Oberflaeche zeigt den
 * Wartezustand an. Als Rueckfall bleibt der Browser-Download verfuegbar.
 */
object Updater {

    const val BASE_URL = "https://github.com/DL4QB/gnos-mobile/releases"

    private const val USER_AGENT = "gnos-mobile"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_PROPERTIES_BYTES = 4096
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val DISCONNECT_TIMEOUT_MS = 12_000L
    private const val RETRY_AFTER_FAILURE_MS = 15L * 60L * 1000L
    private const val INSTALL_PREFS = "updates"
    private const val KEY_PENDING_VERSION = "pendingVersion"
    const val REQUEST_CLEANUP_APKS = 40041

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var lastCheckMs: Long = 0L

    private var checkJob: Job? = null
    private var updateJob: Job? = null
    private var installSessionId: Int? = null

    private var pendingCleanupActivity: Activity? = null
    private var pendingCleanupContext: Context? = null
    private var pendingCleanupCore: GnosCore? = null
    private var pendingCleanupInfo: UpdateInfo? = null

    fun apkFileName(info: UpdateInfo): String = "gnos-mobile-${info.versionName}.apk"

    /**
     * Versionsbezogener Dateiname verhindert Kollisionen mit einer bereits im
     * Downloads-Ordner liegenden alten gnos-mobile.apk.
     */
    fun apkUrl(info: UpdateInfo): String = "$BASE_URL/download/v${info.versionName}/${apkFileName(info)}"

    /**
     * Prueft beim Oeffnen oder Zurueckkehren der App, sofern mindestens 6 Stunden vergangen sind.
     */
    fun checkIfDue(context: Context) {
        val now = System.currentTimeMillis()
        if (lastCheckMs != 0L && now - lastCheckMs < CHECK_INTERVAL_MS) return
        startCheck(context.applicationContext, manual = false)
    }

    /**
     * Startet eine sofortige Update-Suche (z. B. aus den Einstellungen).
     */
    fun checkNow(context: Context) {
        startCheck(context.applicationContext, manual = true)
    }

    /**
     * Blendet den Hinweisstreifen bis zum naechsten App-Start aus.
     */
    fun dismissBanner() {
        if (_state.value.busy) return
        _state.update { it.copy(bannerDismissed = true, bannerError = null) }
    }

    /**
     * Darf die App Pakete installieren? Ab Android 8 muss der Nutzer das einmalig in den
     * Einstellungen erlauben; danach bleibt die Freigabe auch ueber Updates hinweg erhalten.
     */
    fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    /**
     * Oeffnet die Android-Einstellungen "Unbekannte Apps installieren" fuer diese App.
     */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallback)
            } catch (_: Exception) {
                // Einstellungen nicht erreichbar
            }
        }
    }

    /**
     * Bereinigt liegengebliebene PackageInstaller-Sessions und alte APK-Dateien in
     * den app-eigenen Verzeichnissen (ohne zusaetzliche Speicherrechte).
     */
    @Synchronized
    fun recoverInstallation(context: Context) {
        // Bei einem Konfigurationswechsel laeuft eine eigene Installation weiter; nicht abbrechen.
        if (_state.value.busy) return
        try {
            cleanAppOwnedApks(context)
            val prefs = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            val pending = prefs.getInt(KEY_PENDING_VERSION, 0)
            if (pending > 0) {
                prefs.edit().remove(KEY_PENDING_VERSION).apply()
                if (installedVersionCode(context) >= pending.toLong()) {
                    cleanupUpdateFiles(context)
                    _state.update {
                        it.copy(
                            available = null,
                            phase = UpdatePhase.IDLE,
                            downloadPercent = null,
                            bannerError = null,
                        )
                    }
                }
            }
            val installer = context.packageManager.packageInstaller
            installer.mySessions
                .filter { it.appPackageName == context.packageName }
                .forEach { session ->
                    try {
                        installer.abandonSession(session.sessionId)
                    } catch (_: Exception) {
                        // Sitzung wurde von Android bereits geschlossen
                    }
                }
        } catch (_: Exception) {
            // Aufraeumen darf den App-Start nicht behindern
        }
    }

    /**
     * Wird beim Zurueckkehren in die App aufgerufen: prueft, ob ein Browser-Update
     * inzwischen installiert wurde, und setzt einen festhaengenden Zustand zurueck.
     */
    @Synchronized
    fun onAppResumed(context: Context) {
        val st = _state.value
        val info = st.available ?: return
        if (installedVersionCode(context) >= info.versionCode.toLong()) {
            cleanupUpdateFiles(context)
            _state.update {
                it.copy(
                    available = null,
                    phase = UpdatePhase.IDLE,
                    downloadPercent = null,
                    bannerError = null,
                )
            }
        }
    }

    /**
     * Nach der Freigabe "Unbekannte Apps installieren" im Systemmenue das Update fortsetzen.
     */
    fun resumeAfterPermission(context: Context, core: GnosCore) {
        val st = _state.value
        if (st.phase != UpdatePhase.NEEDS_PERMISSION) return
        val info = st.available ?: return
        if (!canInstallPackages(context.applicationContext)) return
        startUpdate(context, core, info)
    }

    /**
     * Bricht Download oder eine noch wartende Installation ab und bietet danach den
     * Browser-Weg als Rueckfall an.
     */
    @Synchronized
    fun cancelUpdate(context: Context) {
        val appContext = context.applicationContext
        val phase = _state.value.phase
        if (!_state.value.busy) return
        pendingCleanupActivity = null
        pendingCleanupContext = null
        pendingCleanupCore = null
        pendingCleanupInfo = null
        updateJob?.cancel()
        updateJob = null
        val sessionId = installSessionId
        installSessionId = null
        if (sessionId != null) {
            try {
                appContext.packageManager.packageInstaller.abandonSession(sessionId)
            } catch (_: Exception) {
                // Sitzung war bereits beendet
            }
        }
        clearPendingVersion(appContext)
        cleanupUpdateFiles(appContext)
        _state.update {
            it.copy(
                phase = UpdatePhase.IDLE,
                downloadPercent = null,
                bannerError = if (phase == UpdatePhase.INSTALLING) {
                    "Installation abgebrochen."
                } else {
                    "Update abgebrochen."
                },
            )
        }
    }

    /**
     * Laedt die angebotene APK herunter, prueft Groesse, Pruefsumme, Paketname und Version
     * und installiert sie ueber eine PackageInstaller-Sitzung. Trennt vorher zwingend die
     * aktive Funk- oder Netzschnittstelle (PTT los).
     *
     * Vorher werden alte gnos-APK-Dateien aufgeraeumt: app-eigene Bestaende sofort, alte
     * Dateien im oeffentlichen Downloads-Ordner ueber Androids einmalige Loeschbestaetigung.
     * Nur die gerade geladene APK bleibt waehrend der Installation erhalten.
     */
    @Synchronized
    fun startUpdate(context: Context, core: GnosCore, info: UpdateInfo) {
        val appContext = context.applicationContext
        val busyWithoutPermission = _state.value.busy &&
            _state.value.phase != UpdatePhase.NEEDS_PERMISSION
        if (updateJob?.isActive == true || busyWithoutPermission) return
        if (!canInstallPackages(appContext)) {
            _state.update {
                it.copy(
                    available = info,
                    bannerDismissed = false,
                    bannerError = null,
                    phase = UpdatePhase.NEEDS_PERMISSION,
                    downloadPercent = null,
                )
            }
            return
        }
        val activity = context as? Activity
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val oldFiles = findOldDownloadApks(appContext)
            if (oldFiles.isNotEmpty()) {
                pendingCleanupActivity = activity
                pendingCleanupContext = appContext
                pendingCleanupCore = core
                pendingCleanupInfo = info
                _state.update {
                    it.copy(
                        bannerDismissed = false,
                        bannerError = null,
                        phase = UpdatePhase.CLEANING,
                        downloadPercent = null,
                    )
                }
                try {
                    val request = MediaStore.createDeleteRequest(activity.contentResolver, oldFiles)
                    activity.startIntentSenderForResult(
                        request.intentSender,
                        REQUEST_CLEANUP_APKS,
                        null,
                        0,
                        0,
                        0,
                    )
                    return
                } catch (_: Exception) {
                    // Ohne Systemdialog weiter; app-eigene Dateien werden trotzdem aufgeraeumt
                    pendingCleanupActivity = null
                    pendingCleanupContext = null
                    pendingCleanupCore = null
                    pendingCleanupInfo = null
                }
            }
        }
        beginUpdate(activity, appContext, core, info)
    }

    /**
     * Wird nach der optionalen Systembestaetigung zum Loeschen alter APK-Dateien aufgerufen.
     * Das Update laeuft auch dann weiter, wenn der Nutzer das Aufraeumen ueberspringt.
     */
    @Synchronized
    fun onCleanupFinished() {
        val activity = pendingCleanupActivity
        val appContext = pendingCleanupContext
        val core = pendingCleanupCore
        val info = pendingCleanupInfo
        pendingCleanupActivity = null
        pendingCleanupContext = null
        pendingCleanupCore = null
        pendingCleanupInfo = null
        if (_state.value.phase != UpdatePhase.CLEANING) return
        if (appContext == null || core == null || info == null) {
            _state.update { it.copy(phase = UpdatePhase.IDLE) }
            return
        }
        beginUpdate(activity, appContext, core, info)
    }

    private fun beginUpdate(
        activity: Activity?,
        appContext: Context,
        core: GnosCore,
        info: UpdateInfo,
    ) {
        if (!canInstallPackages(appContext)) {
            _state.update {
                it.copy(
                    available = info,
                    bannerDismissed = false,
                    bannerError = null,
                    phase = UpdatePhase.NEEDS_PERMISSION,
                    downloadPercent = null,
                )
            }
            return
        }
        _state.update {
            it.copy(
                bannerDismissed = false,
                bannerError = null,
                phase = UpdatePhase.DISCONNECTING,
                downloadPercent = null,
            )
        }
        updateJob = scope.launch {
            // Nur die aktuelle APK behalten: alte Dateien in app-eigenen Ordnern entfernen.
            cleanAppOwnedApks(appContext)

            // Sicherheit am Funkgeraet: aktive Schnittstelle vor dem Prozessende trennen (PTT los).
            if (core.link.value !is LinkState.Closed) {
                core.disconnectLink()
                val closed = withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    core.link.first { it is LinkState.Closed }
                }
                if (closed == null) {
                    failUpdate(appContext, "Schnittstelle konnte nicht getrennt werden.")
                    return@launch
                }
            }

            _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, downloadPercent = 0) }
            val apkFile = updateApkFile(appContext, info)
            val downloadError = downloadAndVerify(appContext, info, apkFile)
            if (downloadError != null) {
                apkFile.delete()
                failUpdate(appContext, downloadError)
                return@launch
            }

            _state.update { it.copy(phase = UpdatePhase.INSTALLING, downloadPercent = null) }
            val installError = installApk(appContext, info, apkFile)
            if (installError != null) {
                apkFile.delete()
                failUpdate(appContext, installError)
            }
        }
    }

    /**
     * Sucht alte gnos-APK-Dateien im oeffentlichen Downloads-Ordner.
     * Die aktuelle Update-APK liegt im app-eigenen Cache und wird hier nicht beruehrt.
     */
    private fun findOldDownloadApks(context: Context): List<Uri> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        return try {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Downloads._ID)
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? AND " +
                "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("gnos-mobile%", "%.apk")
            context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val result = ArrayList<Uri>()
                while (cursor.moveToNext()) {
                    result.add(ContentUris.withAppendedId(collection, cursor.getLong(idColumn)))
                }
                result
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Startet als Rueckfall den bisherigen Browser-Download auf GitHub.
     */
    fun openBrowserDownload(context: Context, info: UpdateInfo) {
        val appContext = context.applicationContext
        _state.update {
            it.copy(bannerDismissed = false, bannerError = null, phase = UpdatePhase.BROWSER_OPENED)
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl(info))).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            _state.update {
                it.copy(phase = UpdatePhase.IDLE, bannerError = "Kein Browser verfügbar.")
            }
        } catch (_: Exception) {
            _state.update {
                it.copy(phase = UpdatePhase.IDLE, bannerError = "Browser konnte nicht geöffnet werden.")
            }
        }
    }

    fun installedVersionName(context: Context): String {
        return try {
            getPackageInfoCompat(context.packageManager, context.packageName)?.versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
    }

    fun installedVersionCode(context: Context): Long {
        return try {
            val info = getPackageInfoCompat(context.packageManager, context.packageName) ?: return 0L
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            0L
        }
    }

    @Synchronized
    private fun failUpdate(context: Context, message: String) {
        clearPendingVersion(context)
        installSessionId = null
        _state.update {
            it.copy(
                phase = UpdatePhase.IDLE,
                downloadPercent = null,
                bannerDismissed = false,
                bannerError = message,
            )
        }
    }

    private fun startCheck(appContext: Context, manual: Boolean) {
        if (checkJob?.isActive == true || updateJob?.isActive == true || _state.value.busy) return
        lastCheckMs = System.currentTimeMillis()
        checkJob = scope.launch {
            _state.update {
                it.copy(
                    checking = true,
                    settingsResult = if (manual) null else it.settingsResult,
                )
            }
            val result = fetchUpdateInfo()
            result.fold(
                onSuccess = { info ->
                    val installed = installedVersionCode(appContext)
                    if (info.versionCode.toLong() > installed) {
                        _state.update { prev ->
                            val keepStatus = !manual && prev.available?.versionCode == info.versionCode
                            prev.copy(
                                checking = false,
                                available = info,
                                bannerDismissed = keepStatus && prev.bannerDismissed,
                                bannerError = if (keepStatus) prev.bannerError else null,
                                settingsResult = "Neue Version ${info.versionName} verfügbar.",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                checking = false,
                                available = null,
                                bannerError = null,
                                settingsResult = "Sie haben die neueste Version.",
                            )
                        }
                    }
                },
                onFailure = { err ->
                    // Ohne Netz nicht erst nach 6 h wieder versuchen
                    lastCheckMs = System.currentTimeMillis() - CHECK_INTERVAL_MS + RETRY_AFTER_FAILURE_MS
                    val message = err.message ?: "Prüfung fehlgeschlagen."
                    _state.update {
                        it.copy(
                            checking = false,
                            settingsResult = if (manual) message else it.settingsResult,
                        )
                    }
                },
            )
        }
    }

    private fun fetchUpdateInfo(): Result<UpdateInfo> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection("$BASE_URL/latest/download/update.properties")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return Result.failure(IOException("Keine Update-Informationen (HTTP $code)."))
            }
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_PROPERTIES_BYTES) {
                        return Result.failure(IOException("Update-Datei zu groß."))
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            val parsed = parseUpdateInfo(bytes.toString(Charsets.UTF_8))
                ?: return Result.failure(IOException("Ungültige Update-Informationen."))
            Result.success(parsed)
        } catch (_: IOException) {
            Result.failure(IOException("Keine Verbindung zum Update-Server."))
        } catch (_: Exception) {
            Result.failure(IOException("Prüfung fehlgeschlagen."))
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadAndVerify(
        appContext: Context,
        info: UpdateInfo,
        apkFile: File,
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            apkFile.parentFile?.mkdirs()
            apkFile.delete()

            conn = openConnection(apkUrl(info))
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return "Download fehlgeschlagen (HTTP $code)."
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var totalRead = 0L
            var lastPercent = 0

            conn.inputStream.use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        totalRead += read
                        if (totalRead > info.size) {
                            return "Datei größer als erwartet."
                        }
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        val percent = ((totalRead * 100L) / info.size).toInt().coerceIn(0, 100)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            _state.update { it.copy(downloadPercent = percent) }
                        }
                    }
                }
            }

            if (totalRead != info.size) {
                return "Unvollständiger Download ($totalRead von ${info.size} Byte)."
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(info.sha256, ignoreCase = true)) {
                return "Prüfsumme der APK stimmt nicht."
            }

            val archiveInfo = getPackageArchiveInfoCompat(appContext.packageManager, apkFile.absolutePath)
                ?: return "Heruntergeladene APK ist ungültig."
            if (archiveInfo.packageName != appContext.packageName) {
                return "APK gehört zu einem anderen Paket."
            }
            val archiveVersion = PackageInfoCompat.getLongVersionCode(archiveInfo)
            if (archiveVersion != info.versionCode.toLong()) {
                return "APK-Version stimmt nicht mit den Update-Informationen überein."
            }
            val installedVersion = installedVersionCode(appContext)
            if (archiveVersion <= installedVersion) {
                return "APK-Version ist nicht neuer als die installierte Version."
            }

            null
        } catch (_: IOException) {
            "Download fehlgeschlagen."
        } catch (_: Exception) {
            "Fehler beim Herunterladen."
        } finally {
            conn?.disconnect()
        }
    }

    private fun installApk(appContext: Context, info: UpdateInfo, apkFile: File): String? {
        val installer = appContext.packageManager.packageInstaller
        var sessionId: Int? = null
        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(appContext.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            sessionId = id
            installer.openSession(id).use { session ->
                apkFile.inputStream().use { input ->
                    session.openWrite("gnos-mobile.apk", 0, apkFile.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                val intent = Intent(appContext, InstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(appContext, id, intent, flags)
                savePendingVersion(appContext, info.versionCode)
                synchronized(this) { installSessionId = id }
                session.commit(pendingIntent.intentSender)
            }
            null
        } catch (e: SecurityException) {
            if (sessionId != null) {
                runCatching { installer.abandonSession(sessionId) }
            }
            clearPendingVersion(appContext)
            synchronized(this) { installSessionId = null }
            if (!canInstallPackages(appContext)) {
                _state.update {
                    it.copy(
                        phase = UpdatePhase.NEEDS_PERMISSION,
                        downloadPercent = null,
                        bannerError = null,
                    )
                }
                null
            } else {
                "Android hat die Installation nicht erlaubt."
            }
        } catch (_: Exception) {
            if (sessionId != null) {
                runCatching { installer.abandonSession(sessionId) }
            }
            clearPendingVersion(appContext)
            synchronized(this) { installSessionId = null }
            "Installation konnte nicht gestartet werden."
        }
    }

    @Synchronized
    internal fun isCurrentInstallation(sessionId: Int): Boolean {
        val current = installSessionId
        return current == null || current == sessionId
    }

    @Synchronized
    internal fun onConfirmationRequested() {
        // Android verlangt doch eine Bestaetigung; der Dialog laeuft dann im Vordergrund.
    }

    @Synchronized
    internal fun finishInstallation(context: Context, sessionId: Int, error: String?) {
        if (installSessionId != null && installSessionId != sessionId) return
        installSessionId = null
        clearPendingVersion(context)
        cleanupUpdateFiles(context)
        if (error == null) {
            _state.update {
                it.copy(
                    available = null,
                    phase = UpdatePhase.IDLE,
                    downloadPercent = null,
                    bannerError = null,
                )
            }
        } else {
            _state.update {
                it.copy(
                    phase = UpdatePhase.IDLE,
                    downloadPercent = null,
                    bannerDismissed = false,
                    bannerError = error,
                )
            }
        }
    }

    private fun updateApkFile(context: Context, info: UpdateInfo): File =
        File(File(context.cacheDir, "update"), apkFileName(info))

    private fun savePendingVersion(context: Context, versionCode: Int) {
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_PENDING_VERSION, versionCode).apply()
    }

    private fun clearPendingVersion(context: Context) {
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_PENDING_VERSION).apply()
    }

    private fun cleanupUpdateFiles(context: Context) {
        try {
            File(context.cacheDir, "update").listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {
            // Aufraeumen darf nicht stoeren
        }
    }

    private fun cleanAppOwnedApks(context: Context) {
        cleanupUpdateFiles(context)
        val dirs = listOfNotNull(
            File(context.cacheDir, "update"),
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
        )
        for (dir in dirs) {
            dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
                ?.forEach { file ->
                    try {
                        file.delete()
                    } catch (_: Exception) {
                        // Alte Datei ignorieren
                    }
                }
        }
    }

    private fun openConnection(urlString: String): HttpURLConnection {
        val conn = URL(urlString).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", USER_AGENT)
        return conn
    }

    private fun getPackageInfoCompat(pm: PackageManager, packageName: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
    }

    private fun getPackageArchiveInfoCompat(pm: PackageManager, archivePath: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(archivePath, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(archivePath, 0)
        }
    }
}

/**
 * Empfaengt das Ergebnis einer PackageInstaller-Sitzung.
 */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (!Updater.isCurrentInstallation(sessionId)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        Updater.onConfirmationRequested()
                        context.startActivity(confirmIntent)
                    } catch (_: ActivityNotFoundException) {
                        Updater.finishInstallation(
                            context,
                            sessionId,
                            "Installationsbestätigung konnte nicht geöffnet werden.",
                        )
                    }
                } else {
                    Updater.finishInstallation(context, sessionId, "Installationsbestätigung fehlt.")
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                Updater.finishInstallation(context, sessionId, error = null)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Updater.finishInstallation(context, sessionId, "Installation abgebrochen.")
            }

            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                val msg = if (!detail.isNullOrBlank()) {
                    "Installation fehlgeschlagen: $detail"
                } else {
                    "Installation fehlgeschlagen (Status $status)."
                }
                Updater.finishInstallation(context, sessionId, msg)
            }
        }
    }
}

/**
 * Zeigt nach erfolgreicher App-Aktualisierung eine lautlose Benachrichtigung an.
 */
class ReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Updater.recoverInstallation(context)
        RadioService.notifyPost(
            context = context,
            title = "gnos mobile wurde aktualisiert",
            text = "Antippen, um die App zu öffnen",
        )
    }
}
