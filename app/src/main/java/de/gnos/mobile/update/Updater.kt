package de.gnos.mobile.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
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
 * Zustand der App-Aktualisierung fuer UI und Einstellungen.
 */
data class UpdateUiState(
    val checking: Boolean = false,
    val available: UpdateInfo? = null,
    val bannerDismissed: Boolean = false,
    val downloadingPercent: Int? = null,
    val installing: Boolean = false,
    val awaitingConfirmation: Boolean = false,
    val pendingSystemInstall: Int? = null,
    val manualDownloadOffered: Boolean = false,
    val bannerError: String? = null,
    val settingsResult: String? = null,
) {
    val blocksConnection: Boolean
        get() = installing || downloadingPercent != null
}

/**
 * Singleton fuer Suche, Download, Pruefung und Installation von App-Updates.
 * Haelt den Zustand ueber Konfigurationswechsel der Activity hinweg.
 *
 * Die Installation erfolgt gezielt ueber den Android-System-Paketinstaller
 * (ACTION_VIEW mit FileProvider-URI), weil Play Protect auf Android 13 bei
 * PackageInstaller-Sessions einer Drittanbieter-App seinen Pruefdialog mit
 * NullPointerException beendet und die Sitzung sonst haengen bleibt.
 */
object Updater {

    const val BASE_URL = "https://github.com/DL4QB/gnos-mobile/releases"

    private const val USER_AGENT = "gnos-mobile"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_PROPERTIES_BYTES = 4096
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val DISCONNECT_TIMEOUT_MS = 12_000L
    private const val RETRY_AFTER_FAILURE_MS = 15L * 60L * 1000L
    private const val INSTALL_PREFS = "updates"
    private const val KEY_PENDING_VERSION = "pendingSystemInstallVersion"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var lastCheckMs: Long = 0L

    private var checkJob: Job? = null
    private var updateJob: Job? = null
    private var installSessionId: Int? = null
    private var systemInstallerLaunched: Boolean = false
    private var launchedTargetVersion: Int? = null

    fun apkUrl(info: UpdateInfo): String = "$BASE_URL/download/v${info.versionName}/gnos-mobile.apk"

    private fun updateApkFile(context: Context): File =
        File(File(context.cacheDir, "update"), "gnos-mobile.apk")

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
        _state.update { it.copy(bannerDismissed = true, bannerError = null) }
    }

    /**
     * Bereinigt liegengebliebene PackageInstaller-Sessions aelterer App-Versionen
     * sowie veraltete System-Installer-Zustaende nach einem Neustart.
     */
    @Synchronized
    fun recoverInstallation(context: Context) {
        if (installSessionId != null || updateJob?.isActive == true) return
        val prefs = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
        val pending = prefs.getInt(KEY_PENDING_VERSION, 0)
        if (pending > 0) {
            prefs.edit().remove(KEY_PENDING_VERSION).apply()
            if (installedVersionCode(context) >= pending.toLong()) {
                cleanupCachedApk(context)
            }
            systemInstallerLaunched = false
            launchedTargetVersion = null
            _state.update { it.copy(installing = false, pendingSystemInstall = null, awaitingConfirmation = false) }
        }
        val session = runCatching {
            context.packageManager.packageInstaller.mySessions
                .firstOrNull { it.appPackageName == context.packageName }
        }.getOrNull() ?: return
        installSessionId = session.sessionId
        _state.update { it.copy(installing = true) }
        cancelInstallation(context, session.sessionId, "Vorheriges Update nach App-Neustart abgebrochen.")
    }

    @Synchronized
    fun cancelPendingConfirmation(context: Context) {
        val sessionId = installSessionId
        if (sessionId != null) {
            cancelInstallation(context, sessionId, "Installation abgebrochen.")
            return
        }
        if (_state.value.pendingSystemInstall != null || systemInstallerLaunched) {
            context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_PENDING_VERSION).apply()
            systemInstallerLaunched = false
            launchedTargetVersion = null
            _state.update {
                it.copy(
                    installing = false,
                    pendingSystemInstall = null,
                    awaitingConfirmation = false,
                    bannerError = "Installation abgebrochen.",
                )
            }
        }
    }

    /**
     * Laedt die angebotene APK herunter, prueft Signatur/Groesse/Paket und uebergibt sie
     * an den Android-System-Paketinstaller. Trennt vorher zwingend die Funkverbindung.
     */
    @Synchronized
    fun startUpdate(context: Context, core: GnosCore, info: UpdateInfo) {
        val appContext = context.applicationContext
        if (updateJob?.isActive == true || _state.value.installing) return
        _state.update {
            it.copy(
                bannerDismissed = false,
                bannerError = null,
                downloadingPercent = 0,
                manualDownloadOffered = false,
                pendingSystemInstall = null,
            )
        }
        updateJob = scope.launch {
            val apkFile = updateApkFile(appContext)
            val downloadError = downloadAndVerify(appContext, info, apkFile)
            if (downloadError != null) {
                apkFile.delete()
                _state.update {
                    it.copy(
                        downloadingPercent = null,
                        installing = false,
                        bannerError = downloadError,
                    )
                }
                return@launch
            }

            _state.update { it.copy(downloadingPercent = null, installing = true) }

            // Sicherheit am Funkgeraet: aktive Schnittstelle vor dem Prozessende trennen (PTT los).
            if (core.link.value !is LinkState.Closed) {
                core.disconnectLink()
                val closed = withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    core.link.first { it is LinkState.Closed }
                }
                if (closed == null) {
                    _state.update {
                        it.copy(
                            installing = false,
                            bannerError = "Schnittstelle konnte nicht getrennt werden.",
                        )
                    }
                    return@launch
                }
            }

            // Start ueber MainActivity im Vordergrund (RESUMED), damit Android den Systemdialog
            // zuverlaessig oeffnet und nach Abbruch sauber zur App zurueckkehrt.
            _state.update { it.copy(pendingSystemInstall = info.versionCode) }
        }
    }

    /**
     * Oeffnet den Android-System-Paketinstaller direkt mit der geprueften APK.
     * Muss aus einer resumed Activity aufgerufen werden.
     */
    @Synchronized
    fun launchSystemInstaller(activity: Activity) {
        val targetVersion = _state.value.pendingSystemInstall ?: return
        _state.update { it.copy(pendingSystemInstall = null) }

        val apkFile = updateApkFile(activity)
        if (!apkFile.isFile) {
            _state.update {
                it.copy(
                    installing = false,
                    manualDownloadOffered = true,
                    bannerError = "Installationsdatei nicht gefunden. Bitte erneut versuchen oder Installationshilfe öffnen.",
                )
            }
            return
        }

        val intent = buildSystemInstallIntent(activity, apkFile)
        if (intent == null) {
            Log.w(USER_AGENT, "No system package installer resolved for APK install")
            _state.update {
                it.copy(
                    installing = false,
                    manualDownloadOffered = true,
                    bannerError = "Android-Paketinstaller nicht gefunden. Öffnen Sie die Installationshilfe.",
                )
            }
            return
        }

        try {
            activity.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_PENDING_VERSION, targetVersion).commit()
            systemInstallerLaunched = true
            launchedTargetVersion = targetVersion
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(USER_AGENT, "Could not start package installer", e)
            failSystemLaunch(activity, "Android-Installationsdialog konnte nicht geöffnet werden.")
        } catch (e: SecurityException) {
            Log.w(USER_AGENT, "Permission error starting package installer", e)
            failSystemLaunch(activity, "Android hat die Installation nicht erlaubt.")
        } catch (e: Exception) {
            Log.w(USER_AGENT, "Unexpected error starting package installer", e)
            failSystemLaunch(activity, "Installation konnte nicht gestartet werden.")
        }
    }

    private fun failSystemLaunch(context: Context, message: String) {
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_PENDING_VERSION).apply()
        systemInstallerLaunched = false
        launchedTargetVersion = null
        _state.update {
            it.copy(
                installing = false,
                manualDownloadOffered = true,
                bannerError = message,
            )
        }
    }

    /**
     * Wird in MainActivity.onResume() aufgerufen, sobald der Nutzer vom System-Paketinstaller
     * (oder Play Protect) zur App zurueckkehrt. Gibt die App sofort wieder frei, falls die
     * Installation abgebrochen oder blockiert wurde.
     */
    @Synchronized
    fun onReturnedFromInstaller(context: Context) {
        if (!systemInstallerLaunched) return
        val target = launchedTargetVersion ?: 0
        systemInstallerLaunched = false
        launchedTargetVersion = null
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_PENDING_VERSION).apply()

        if (target > 0 && installedVersionCode(context) >= target.toLong()) {
            cleanupCachedApk(context)
            _state.update {
                it.copy(
                    available = null,
                    downloadingPercent = null,
                    installing = false,
                    awaitingConfirmation = false,
                    pendingSystemInstall = null,
                    manualDownloadOffered = false,
                    bannerError = null,
                )
            }
        } else {
            // APK hier bewusst noch nicht sofort loeschen, falls InstallInstalling im Hintergrund
            // noch kurz aus dem FileProvider liest; wird beim naechsten Download oder nach Erfolg entfernt.
            _state.update {
                it.copy(
                    downloadingPercent = null,
                    installing = false,
                    awaitingConfirmation = false,
                    pendingSystemInstall = null,
                    bannerError = "Installation wurde nicht abgeschlossen.",
                )
            }
        }
    }

    /**
     * Entfernt eine zwischengespeicherte Update-APK (z. B. nach erfolgreichem Update).
     */
    fun cleanupCachedApk(context: Context) {
        runCatching {
            val file = updateApkFile(context)
            if (file.exists()) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                file.delete()
            }
        }
    }

    private fun buildSystemInstallIntent(context: Context, apkFile: File): Intent? {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val pm = context.packageManager

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val viewHandlers = querySystemActivitiesCompat(pm, viewIntent)
        val preferredView = pickPackageInstaller(viewHandlers)
        if (preferredView != null) {
            viewIntent.setClassName(preferredView.activityInfo.packageName, preferredView.activityInfo.name)
            return viewIntent
        }

        @Suppress("DEPRECATION")
        val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val installHandlers = querySystemActivitiesCompat(pm, installIntent)
        val preferredInstall = pickPackageInstaller(installHandlers) ?: return null
        installIntent.setClassName(preferredInstall.activityInfo.packageName, preferredInstall.activityInfo.name)
        return installIntent
    }

    private fun pickPackageInstaller(handlers: List<ResolveInfo>): ResolveInfo? {
        if (handlers.isEmpty()) return null
        return handlers.firstOrNull {
            it.activityInfo.packageName.contains("packageinstaller", ignoreCase = true)
        } ?: handlers.first()
    }

    private fun querySystemActivitiesCompat(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, flags)
        }
    }

    @Synchronized
    internal fun cancelInstallation(
        context: Context, sessionId: Int, message: String, offerManualDownload: Boolean = false,
    ) {
        if (installSessionId != sessionId) return
        val installer = context.packageManager.packageInstaller
        if (runCatching { installer.abandonSession(sessionId) }.isSuccess) {
            finishInstallation(context, sessionId, message, offerManualDownload)
        } else {
            _state.update { it.copy(bannerError = "Android hat den Abbruch nicht bestätigt.") }
        }
    }

    @Synchronized
    internal fun isCurrentInstallation(sessionId: Int): Boolean = installSessionId == sessionId

    @Synchronized
    internal fun onConfirmationRequested(sessionId: Int) {
        if (installSessionId == sessionId) {
            _state.update { it.copy(awaitingConfirmation = true) }
        }
    }

    @Synchronized
    internal fun finishInstallation(
        context: Context, sessionId: Int, error: String?, offerManualDownload: Boolean = false,
    ) {
        if (installSessionId != sessionId) return
        installSessionId = null
        cleanupCachedApk(context)
        _state.update {
            it.copy(
                available = if (error == null) null else it.available,
                downloadingPercent = null,
                installing = false,
                awaitingConfirmation = false,
                manualDownloadOffered = offerManualDownload,
                bannerError = error,
            )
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

    private fun startCheck(appContext: Context, manual: Boolean) {
        if (checkJob?.isActive == true || updateJob?.isActive == true || _state.value.installing) return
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
                                manualDownloadOffered = keepStatus && prev.manualDownloadOffered,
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
        } catch (e: IOException) {
            Result.failure(IOException("Keine Verbindung zum Update-Server."))
        } catch (e: Exception) {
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
                            _state.update { it.copy(downloadingPercent = percent) }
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
 * Empfaengt das Ergebnis noch offener PackageInstaller-Sessions aus aelteren Versionen.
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
                        Updater.onConfirmationRequested(sessionId)
                        context.startActivity(confirmIntent)
                    } catch (_: ActivityNotFoundException) {
                        Updater.cancelInstallation(context, sessionId, "Installationsbestätigung konnte nicht geöffnet werden.")
                    }
                } else {
                    Updater.cancelInstallation(context, sessionId, "Installationsbestätigung fehlt.")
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
 * Bereinigt die Update-Datei und zeigt nach erfolgreicher App-Aktualisierung eine lautlose
 * Benachrichtigung an.
 */
class ReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Updater.cleanupCachedApk(context)
        RadioService.notifyPost(
            context = context,
            title = "gnos mobile wurde aktualisiert",
            text = "Antippen, um die App zu öffnen",
        )
    }
}
