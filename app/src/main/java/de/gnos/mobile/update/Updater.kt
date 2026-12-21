package de.gnos.mobile.update

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Phase des App-Updates fuer die Anzeige im Banner.
 */
enum class UpdatePhase {
    IDLE,
    NEEDS_PERMISSION,
    NEEDS_DELETE_PERMISSION,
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
    val browserOpened: Boolean = false,
    val bannerError: String? = null,
    val settingsResult: String? = null,
) {
    val busy: Boolean
        get() = phase == UpdatePhase.CLEANING ||
            phase == UpdatePhase.DISCONNECTING ||
            phase == UpdatePhase.DOWNLOADING ||
            phase == UpdatePhase.INSTALLING

    val blocksConnection: Boolean
        get() = phase == UpdatePhase.CLEANING ||
            phase == UpdatePhase.DISCONNECTING ||
            phase == UpdatePhase.DOWNLOADING ||
            phase == UpdatePhase.INSTALLING
}

/**
 * Update-Suche auf GitHub und Download ueber den Browser (Chrome).
 *
 * Bewusst OHNE Selbst-Installer-Rechte (REQUEST_INSTALL_PACKAGES /
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION) und ohne eigenen APK-Download in der App:
 * Google Play Protect stuft Apps mit Selbst-Installer beim Cloud-Scan als
 * "Schaedliche App blockiert" ein.  Der Download im Browser und die Installation
 * ueber die Paketinstallation (Chrome) werden von Play Protect sauber als
 * unbekannte App geprueft (hoechstens ein Scan-Hinweis, keine Blockade).
 */
object Updater {

    const val BASE_URL = "https://github.com/DL4QB/gnos-mobile/releases"

    private const val USER_AGENT = "gnos-mobile"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_PROPERTIES_BYTES = 4096
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val DISCONNECT_TIMEOUT_MS = 12_000L
    private const val RETRY_AFTER_FAILURE_MS = 15L * 60L * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var lastCheckMs: Long = 0L

    private var checkJob: Job? = null
    private var updateJob: Job? = null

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

    /** Beendet laufende Update-Pruefungen beim vollstaendigen Schliessen der App. */
    fun cancelPendingWork() {
        checkJob?.cancel()
        checkJob = null
        updateJob?.cancel()
        updateJob = null
        _state.update { UpdateUiState() }
    }

    /** Kompatibilitaetsfunktion (frueherer Selbst-Installer-Weg). */
    fun canInstallPackages(context: Context): Boolean = false

    /** Kompatibilitaetsfunktion (wird im Browser-Update nicht mehr benoetigt). */
    fun openInstallPermissionSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
        } catch (_: Exception) {
            openAllFilesAccessSettings(context)
        }
    }

    /**
     * Fur das Aufraeumen alter APK-Dateien im oeffentlichen Downloads-Ordner braucht
     * Android ab Version 11 die Freigabe "Alle Dateien lesen und schreiben".
     */
    fun canManageAllFiles(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        return Environment.isExternalStorageManager()
    }

    /**
     * Oeffnet die Android-Einstellungen "Alle Dateien lesen und schreiben" fuer diese App.
     */
    fun openAllFilesAccessSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            try {
                context.startActivity(appIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Hersteller ohne app-spezifische Seite
            } catch (_: Exception) {
                // Weiter mit allgemeiner Seite
            }
            val allIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(allIntent)
                return
            } catch (_: Exception) {
                // Einstellungen nicht erreichbar
            }
        }
        openInstallPermissionSettings(context)
    }

    /**
     * Bereinigt liegengebliebene PackageInstaller-Sessions und alte APK-Dateien in
     * den app-eigenen Verzeichnissen (ohne zusaetzliche Speicherrechte).
     */
    fun recoverInstallation(context: Context) {
        if (_state.value.busy) return
        try {
            cleanAppOwnedApks(context)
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
     * inzwischen installiert wurde.
     */
    fun onAppResumed(context: Context) {
        val st = _state.value
        val info = st.available ?: return
        if (installedVersionCode(context) >= info.versionCode.toLong()) {
            _state.update {
                it.copy(
                    available = null,
                    phase = UpdatePhase.IDLE,
                    downloadPercent = null,
                    browserOpened = false,
                    bannerError = null,
                )
            }
        }
    }

    /**
     * Nach der Freigabe "Alle Dateien lesen und schreiben" das Update fortsetzen.
     */
    fun resumeAfterPermission(context: Context, core: GnosCore) {
        val st = _state.value
        if (st.phase != UpdatePhase.NEEDS_DELETE_PERMISSION) return
        val info = st.available ?: return
        if (!canManageAllFiles(context.applicationContext)) return
        startUpdate(context, core, info)
    }

    /**
     * Bricht das Aufraeumen/Trennen ab.
     */
    fun cancelUpdate(context: Context) {
        if (!_state.value.busy) return
        updateJob?.cancel()
        updateJob = null
        _state.update {
            it.copy(
                phase = UpdatePhase.IDLE,
                downloadPercent = null,
                bannerError = "Update abgebrochen.",
            )
        }
    }

    /**
     * Raeumt alte gnos-APK-Dateien auf, trennt zwingend eine aktive Funk- oder
     * Netzschnittstelle (PTT los) und oeffnet dann den offiziellen GitHub-Download
     * im Browser.
     */
    fun startUpdate(context: Context, core: GnosCore, info: UpdateInfo) {
        val appContext = context.applicationContext
        val phase = _state.value.phase
        if (updateJob?.isActive == true || (_state.value.busy && phase != UpdatePhase.NEEDS_DELETE_PERMISSION)) return
        if (!canManageAllFiles(appContext)) {
            _state.update {
                it.copy(
                    available = info,
                    bannerDismissed = false,
                    bannerError = null,
                    phase = UpdatePhase.NEEDS_DELETE_PERMISSION,
                    browserOpened = false,
                )
            }
            return
        }
        _state.update {
            it.copy(
                bannerDismissed = false,
                bannerError = null,
                phase = UpdatePhase.CLEANING,
                browserOpened = false,
            )
        }
        updateJob = scope.launch {
            try {
                cleanOldDownloadedApks(appContext)
                cleanAppOwnedApks(appContext)
            } catch (_: Exception) {
                // Aufraeumen darf das Update nicht verhindern
            }
            if (core.link.value !is LinkState.Closed) {
                _state.update { it.copy(phase = UpdatePhase.DISCONNECTING) }
                core.disconnectLink()
                val closed = withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    core.link.first { it is LinkState.Closed }
                }
                if (closed == null) {
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.IDLE,
                            bannerError = "Schnittstelle konnte nicht getrennt werden.",
                        )
                    }
                    return@launch
                }
            }
            launchBrowser(appContext, info)
        }
    }

    /**
     * Oeffnet direkt den bisherigen Browser-Download auf GitHub (Rueckfall/erneut).
     */
    fun openBrowserDownload(context: Context, info: UpdateInfo) {
        launchBrowser(context.applicationContext, info)
    }

    private fun launchBrowser(appContext: Context, info: UpdateInfo) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl(info))).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            _state.update {
                it.copy(
                    phase = UpdatePhase.BROWSER_OPENED,
                    browserOpened = true,
                    downloadPercent = null,
                    bannerError = null,
                )
            }
        } catch (_: ActivityNotFoundException) {
            _state.update {
                it.copy(phase = UpdatePhase.IDLE, browserOpened = false, bannerError = "Kein Browser verfügbar.")
            }
        } catch (_: Exception) {
            _state.update {
                it.copy(phase = UpdatePhase.IDLE, browserOpened = false, bannerError = "Browser konnte nicht geöffnet werden.")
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
    private fun failUpdate(message: String) {
        _state.update {
            it.copy(
                phase = UpdatePhase.IDLE,
                downloadPercent = null,
                bannerDismissed = false,
                browserOpened = false,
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
                                browserOpened = keepStatus && prev.browserOpened,
                                settingsResult = "Neue Version ${info.versionName} verfügbar.",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                checking = false,
                                available = null,
                                bannerError = null,
                                browserOpened = false,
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

    private fun openConnection(urlString: String): HttpURLConnection {
        val conn = URL(urlString).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", USER_AGENT)
        return conn
    }

    private fun cleanOldDownloadedApks(context: Context) {
        if (!canManageAllFiles(context)) return
        try {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            downloads.listFiles()?.forEach { file ->
                val name = file.name.lowercase()
                if (file.isFile && name.startsWith("gnos-mobile") && name.endsWith(".apk")) {
                    try {
                        file.delete()
                    } catch (_: Exception) {
                        // Einzelne Datei ignorieren
                    }
                }
            }
        } catch (_: Exception) {
            // Aufraeumen darf das Update nicht verhindern
        }
    }

    private fun cleanAppOwnedApks(context: Context) {
        try {
            File(context.cacheDir, "update").listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {
            // Aufraeumen darf nicht stoeren
        }
        try {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
                ?.forEach { it.delete() }
        } catch (_: Exception) {
            // Alte Datei ignorieren
        }
    }

    private fun getPackageInfoCompat(pm: PackageManager, packageName: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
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
