package de.gnos.mobile.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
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
import kotlinx.coroutines.delay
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
 */
object Updater {

    const val BASE_URL = "https://github.com/DL4QB/gnos-mobile/releases"

    private const val USER_AGENT = "gnos-mobile"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_PROPERTIES_BYTES = 4096
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val DISCONNECT_TIMEOUT_MS = 12_000L
    private const val RETRY_AFTER_FAILURE_MS = 15L * 60L * 1000L
    // Play Protect verdicts normally arrive within seconds; its crashed confirmation UI
    // otherwise leaves this session pending and needlessly blocks the app for two minutes.
    private const val INSTALL_TIMEOUT_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var lastCheckMs: Long = 0L

    private var checkJob: Job? = null
    private var updateJob: Job? = null
    private var watchdogJob: Job? = null
    private var installSessionId: Int? = null

    fun apkUrl(info: UpdateInfo): String = "$BASE_URL/download/v${info.versionName}/gnos-mobile.apk"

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

    @Synchronized
    fun recoverInstallation(context: Context) {
        if (installSessionId != null || updateJob?.isActive == true) return
        val session = context.packageManager.packageInstaller.mySessions
            .firstOrNull { it.appPackageName == context.packageName } ?: return
        installSessionId = session.sessionId
        _state.update { it.copy(installing = true) }
        cancelInstallation(context, session.sessionId, "Vorheriges Update nach App-Neustart abgebrochen.")
    }

    @Synchronized
    fun cancelPendingConfirmation(context: Context) {
        if (!_state.value.awaitingConfirmation) return
        val sessionId = installSessionId ?: return
        cancelInstallation(context, sessionId, "Installation abgebrochen.")
    }

    /**
     * Laedt die angebotene APK herunter, prueft Signatur/Groesse/Paket und installiert sie.
     * Trennt vor der Installation zwingend die aktive Funk- oder Netzschnittstelle.
     */
    @Synchronized
    fun startUpdate(context: Context, core: GnosCore, info: UpdateInfo) {
        val appContext = context.applicationContext
        if (updateJob?.isActive == true || _state.value.installing) return
        _state.update {
            it.copy(bannerDismissed = false, bannerError = null, downloadingPercent = 0, manualDownloadOffered = false)
        }
        updateJob = scope.launch {
            val apkFile = File(File(appContext.cacheDir, "update"), "gnos-mobile.apk")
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

            val installError = installApk(appContext, apkFile)
            if (installError != null) {
                _state.update {
                    it.copy(
                        installing = false,
                        bannerError = installError,
                    )
                }
            }
        }
    }

    /**
     * Meldet sich Android nach der Uebergabe nicht (z. B. abgestuerztes Play-Protect-Fenster),
     * die Sitzung verwerfen, damit sie nicht spaeter unbemerkt mitten im Betrieb installiert.
     */
    @Synchronized
    internal fun cancelInstallation(
        context: Context, sessionId: Int, message: String, offerManualDownload: Boolean = false,
    ) {
        if (installSessionId != sessionId) return
        val installer = context.packageManager.packageInstaller
        if (runCatching { installer.abandonSession(sessionId) }.isSuccess) {
            finishInstallation(context, sessionId, message, offerManualDownload)
        } else {
            // Android kann die Installation bereits abschliessen. Auf das Ergebnis warten.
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
        watchdogJob?.cancel()
        watchdogJob = null
        File(File(context.cacheDir, "update"), "gnos-mobile.apk").delete()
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

    private fun installApk(appContext: Context, apkFile: File): String? {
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
                synchronized(this) {
                    session.commit(pendingIntent.intentSender)
                    installSessionId = id
                    watchdogJob = scope.launch {
                        delay(INSTALL_TIMEOUT_MS)
                        cancelInstallation(
                            appContext, id, "Androids Installationsprüfung hat nicht geantwortet. Öffnen Sie die Installationshilfe.",
                            offerManualDownload = true,
                        )
                    }
                }
            }
            null
        } catch (e: Exception) {
            if (sessionId != null) {
                runCatching { installer.abandonSession(sessionId) }
                    .onFailure { Log.w(USER_AGENT, "Could not discard installation session", it) }
            }
            "Installation fehlgeschlagen: ${e.message ?: "Unbekannter Fehler"}"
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
 * Empfaengt das Ergebnis einer PackageInstaller-Session.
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
 * Zeigt nach erfolgreicher App-Aktualisierung eine lautlose Benachrichtigung an.
 */
class ReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        RadioService.notifyPost(
            context = context,
            title = "gnos mobile wurde aktualisiert",
            text = "Antippen, um die App zu öffnen",
        )
    }
}
