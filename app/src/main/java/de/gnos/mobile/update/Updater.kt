package de.gnos.mobile.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import de.gnos.mobile.BuildConfig
import de.gnos.mobile.core.AppLog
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
    val bannerError: String? = null,
    val settingsResult: String? = null,
) {
    val busy: Boolean
        get() = phase == UpdatePhase.NEEDS_PERMISSION ||
            phase == UpdatePhase.NEEDS_DELETE_PERMISSION ||
            phase == UpdatePhase.CLEANING ||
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
 * Singleton fuer Update-Suche auf GitHub, Download mit Pruefsummenkontrolle und
 * Installation ueber eine PackageInstaller-Sitzung.
 *
 * Die Installation laeuft nach dem Trennen der Funkschnittstelle im Hintergrund;
 * auf Geraeten mit defektem Play-Protect-Dialog (Play Store 55.1.11-31 auf
 * Android 13) kann die Android-Pruefung bis zu zwei Minuten dauern. Deshalb
 * bleibt die Sitzung aktiv und die Oberflaeche zeigt den Wartezustand an.
 * Als Rueckfall bleibt der Browser-Download verfuegbar.
 */
object Updater {

    val BASE_URL: String = BuildConfig.UPDATE_BASE_URL

    private const val USER_AGENT = "gnos-mobile"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_PROPERTIES_BYTES = 4096
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val DISCONNECT_TIMEOUT_MS = 12_000L
    private const val RETRY_AFTER_FAILURE_MS = 15L * 60L * 1000L
    private const val INSTALL_PREFS = "updates"
    private const val KEY_PENDING_VERSION = "pendingVersion"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var lastCheckMs: Long = 0L

    private var checkJob: Job? = null
    private var updateJob: Job? = null
    private var installSessionId: Int? = null

    fun apkFileName(info: UpdateInfo): String = "gnos-mobile-${info.versionName}.apk"

    /**
     * Versionsbezogener Dateiname verhindert Kollisionen mit einer bereits im
     * Downloads-Ordner liegenden alten gnos-mobile.apk.
     */
    fun apkUrl(info: UpdateInfo): String = "$BASE_URL/download/v${info.versionName}/${apkFileName(info)}"

    /** Schreibt den aktuellen Update-Zustand ins Debug-Protokoll. */
    fun logState(reason: String) {
        val st = _state.value
        val info = st.available
        AppLog.info(
            "Updater",
            "Zustand ($reason): phase=${st.phase}, checking=${st.checking}, busy=${st.busy}, " +
                "available=${info?.versionName ?: "-"}/${info?.versionCode ?: 0}, " +
                "bannerError=${st.bannerError ?: "-"}, " +
                "settingsResult=${st.settingsResult ?: "-"}",
        )
    }

    /**
     * Prueft beim Oeffnen oder Zurueckkehren der App, sofern mindestens 6 Stunden vergangen sind.
     */
    fun checkIfDue(context: Context) {
        // Play-Fassung: Updates kommen ausschliesslich ueber Google Play.
        if (BuildConfig.PLAY_BUILD) return
        val now = System.currentTimeMillis()
        if (lastCheckMs != 0L && now - lastCheckMs < CHECK_INTERVAL_MS) return
        startCheck(context.applicationContext, manual = false)
    }

    /**
     * Startet eine sofortige Update-Suche (z. B. aus den Einstellungen).
     */
    fun checkNow(context: Context) {
        if (BuildConfig.PLAY_BUILD) return
        AppLog.info("Updater", "Manuelle Update-Suche ausgelöst")
        startCheck(context.applicationContext, manual = true)
    }

    /** Beendet laufende Update-Arbeiten beim vollstaendigen Schliessen der App. */
    @Synchronized
    fun cancelPendingWork(context: Context? = null) {
        AppLog.info("Updater", "Laufende Update-Arbeiten werden abgebrochen")
        checkJob?.cancel()
        checkJob = null
        updateJob?.cancel()
        updateJob = null
        val sessionId = installSessionId
        installSessionId = null
        if (sessionId != null && context != null) {
            try {
                context.applicationContext.packageManager.packageInstaller.abandonSession(sessionId)
                AppLog.info("Updater", "Installationssitzung $sessionId abgebrochen")
            } catch (e: Exception) {
                AppLog.warn("Updater", "Installationssitzung $sessionId nicht abbrechbar", e)
            }
        }
        if (context != null) {
            clearPendingVersion(context.applicationContext)
            cleanupUpdateFiles(context.applicationContext)
        }
        _state.update { UpdateUiState() }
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
        AppLog.info("Updater", "Öffne Einstellungen für Installationsfreigabe")
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            AppLog.warn("Updater", "Einstellungen für Installationsfreigabe nicht gefunden", e)
            val fallback = Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallback)
            } catch (e2: Exception) {
                // Einstellungen nicht erreichbar
                AppLog.warn("Updater", "Sicherheitseinstellungen nicht erreichbar", e2)
            }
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
        AppLog.info("Updater", "Öffne Einstellungen für Dateizugriff")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            try {
                context.startActivity(appIntent)
                return
            } catch (e: ActivityNotFoundException) {
                // Hersteller ohne app-spezifische Seite
                AppLog.warn("Updater", "App-eigene Dateizugriff-Seite fehlt", e)
            } catch (e: Exception) {
                // Weiter mit allgemeiner Seite
                AppLog.warn("Updater", "App-eigene Dateizugriff-Seite nicht erreichbar", e)
            }
            val allIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(allIntent)
                return
            } catch (e: Exception) {
                // Einstellungen nicht erreichbar
                AppLog.warn("Updater", "Allgemeine Dateizugriff-Seite nicht erreichbar", e)
            }
        }
        openInstallPermissionSettings(context)
    }

    /**
     * Bereinigt liegengebliebene PackageInstaller-Sessions und alte APK-Dateien in
     * den app-eigenen Verzeichnissen (ohne zusaetzliche Speicherrechte).
     */
    @Synchronized
    fun recoverInstallation(context: Context) {
        // Bei einem Konfigurationswechsel laeuft eine eigene Installation weiter; nicht abbrechen.
        if (_state.value.busy) {
            AppLog.info("Updater", "Installations-Aufräumen übersprungen: Update läuft")
            return
        }
        try {
            cleanAppOwnedApks(context)
            val prefs = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            val pending = prefs.getInt(KEY_PENDING_VERSION, 0)
            if (pending > 0) {
                prefs.edit().remove(KEY_PENDING_VERSION).apply()
                val installed = installedVersionCode(context)
                AppLog.info("Updater", "Offene Update-Markierung: Ziel=$pending, installiert=$installed")
                if (installed >= pending.toLong()) {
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
            var abandoned = 0
            installer.mySessions
                .filter { it.appPackageName == context.packageName }
                .forEach { session ->
                    try {
                        installer.abandonSession(session.sessionId)
                        abandoned += 1
                    } catch (e: Exception) {
                        // Sitzung wurde von Android bereits geschlossen
                        AppLog.warn("Updater", "Installationssitzung ${session.sessionId} nicht abbrechbar", e)
                    }
                }
            if (abandoned > 0) {
                AppLog.info("Updater", "$abandoned alte Installationssitzung(en) abgebrochen")
            }
        } catch (e: Exception) {
            // Aufraeumen darf den App-Start nicht behindern
            AppLog.warn("Updater", "Installations-Aufräumen fehlgeschlagen", e)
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
        val installedCode = installedVersionCode(context)
        AppLog.info(
            "Updater",
            "Rückkehr in die App: installiert ${installedVersionName(context)} ($installedCode), " +
                "angeboten ${info.versionName} (${info.versionCode}), Phase=${st.phase}",
        )
        if (installedCode >= info.versionCode.toLong()) {
            AppLog.info("Updater", "Update auf ${info.versionName} ist installiert")
            cleanupUpdateFiles(context)
            _state.update {
                it.copy(
                    available = null,
                    phase = UpdatePhase.IDLE,
                    downloadPercent = null,
                    bannerError = null,
                )
            }
        } else {
            AppLog.info("Updater", "Update noch nicht installiert")
        }
    }

    /**
     * Nach der Freigabe "Unbekannte Apps installieren" im Systemmenue das Update fortsetzen.
     */
    fun resumeAfterPermission(context: Context, core: GnosCore) {
        val st = _state.value
        val appContext = context.applicationContext
        val info = st.available ?: return
        when (st.phase) {
            UpdatePhase.NEEDS_PERMISSION -> {
                val allowed = canInstallPackages(appContext)
                AppLog.info("Updater", "Rückkehr aus Installationsfreigabe: erlaubt=$allowed")
                if (!allowed) return
            }
            UpdatePhase.NEEDS_DELETE_PERMISSION -> {
                val allowed = canManageAllFiles(appContext)
                AppLog.info("Updater", "Rückkehr aus Dateiberechtigung: erlaubt=$allowed")
                if (!allowed) return
            }
            else -> return
        }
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
        AppLog.info("Updater", "Update wird abgebrochen (Phase=$phase)")
        updateJob?.cancel()
        updateJob = null
        val sessionId = installSessionId
        installSessionId = null
        if (sessionId != null) {
            try {
                appContext.packageManager.packageInstaller.abandonSession(sessionId)
                AppLog.info("Updater", "Installationssitzung $sessionId abgebrochen")
            } catch (e: Exception) {
                // Sitzung war bereits beendet
                AppLog.warn("Updater", "Installationssitzung $sessionId nicht abbrechbar", e)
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
        if (BuildConfig.PLAY_BUILD) return
        val appContext = context.applicationContext
        val allowedPhases = _state.value.phase == UpdatePhase.NEEDS_PERMISSION ||
            _state.value.phase == UpdatePhase.NEEDS_DELETE_PERMISSION
        val busyWithoutPermission = _state.value.busy && !allowedPhases
        val canInstall = canInstallPackages(appContext)
        val canFiles = canManageAllFiles(appContext)
        AppLog.info(
            "Updater",
            "Update auf ${info.versionName} (${info.versionCode}) starten: Phase=${_state.value.phase}, " +
                "Installationsfreigabe=$canInstall, Dateiberechtigung=$canFiles, Link=${core.link.value}, " +
                "installiert=${installedVersionName(appContext)} (${installedVersionCode(appContext)})",
        )
        if (updateJob?.isActive == true || busyWithoutPermission) {
            AppLog.info("Updater", "Update-Start ignoriert: bereits aktiv")
            return
        }
        if (!canInstall) {
            AppLog.warn("Updater", "Installationsfreigabe fehlt; warte auf Erlauben")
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
        if (!canFiles) {
            AppLog.warn("Updater", "Dateiberechtigung fehlt; warte auf Erlauben")
            _state.update {
                it.copy(
                    available = info,
                    bannerDismissed = false,
                    bannerError = null,
                    phase = UpdatePhase.NEEDS_DELETE_PERMISSION,
                    downloadPercent = null,
                )
            }
            return
        }
        beginUpdate(appContext, core, info)
    }

    private fun beginUpdate(
        appContext: Context,
        core: GnosCore,
        info: UpdateInfo,
    ) {
        _state.update {
            it.copy(
                bannerDismissed = false,
                bannerError = null,
                phase = UpdatePhase.CLEANING,
                downloadPercent = null,
            )
        }
        updateJob = scope.launch {
            val cleanStart = System.currentTimeMillis()
            // Alte gnos-APK-Dateien entfernen: oeffentlicher Downloads-Ordner und app-eigene
            // Bestaende. Die gerade geladene APK entsteht erst danach und bleibt bis zur
            // Installation erhalten.
            try {
                cleanOldDownloadedApks(appContext)
                cleanAppOwnedApks(appContext)
            } catch (e: Exception) {
                AppLog.warn("Updater", "Aufräumen vor Update fehlgeschlagen", e)
            }
            AppLog.info(
                "Updater",
                "Aufräumen abgeschlossen (${System.currentTimeMillis() - cleanStart} ms)",
            )

            // Sicherheit am Funkgeraet: aktive Schnittstelle vor dem Prozessende trennen (PTT los).
            if (core.link.value !is LinkState.Closed) {
                _state.update { it.copy(phase = UpdatePhase.DISCONNECTING) }
                AppLog.info("Updater", "Schnittstelle wird vor Update getrennt: ${core.link.value}")
                core.disconnectLink()
                val closed = withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    core.link.first { it is LinkState.Closed }
                }
                if (closed == null) {
                    AppLog.warn(
                        "Updater",
                        "Zeitüberschreitung beim Trennen der Schnittstelle nach ${DISCONNECT_TIMEOUT_MS} ms " +
                            "(Zustand=${core.link.value})",
                    )
                    failUpdate(appContext, "Schnittstelle konnte nicht getrennt werden.")
                    return@launch
                }
                AppLog.info("Updater", "Schnittstelle vor Update getrennt")
            }

            _state.update { it.copy(phase = UpdatePhase.DOWNLOADING, downloadPercent = 0) }
            val apkFile = updateApkFile(appContext, info)
            AppLog.info("Updater", "Download startet: ${apkUrl(info)} -> ${apkFile.name} (${info.size} Bytes)")
            val downloadError = downloadAndVerify(appContext, info, apkFile)
            if (downloadError != null) {
                AppLog.warn("Updater", "Download/Prüfung fehlgeschlagen: $downloadError")
                apkFile.delete()
                failUpdate(appContext, downloadError)
                return@launch
            }
            AppLog.info("Updater", "Download und Prüfung erfolgreich (${apkFile.length()} Bytes)")

            _state.update { it.copy(phase = UpdatePhase.INSTALLING, downloadPercent = null) }
            AppLog.info("Updater", "Installation über PackageInstaller startet")
            val installError = installApk(appContext, info, apkFile)
            if (installError != null) {
                AppLog.warn("Updater", "Installation konnte nicht gestartet werden: $installError")
                apkFile.delete()
                failUpdate(appContext, installError)
            }
        }
    }

    /**
     * Loescht alte gnos-APK-Dateien im oeffentlichen Downloads-Ordner. Braucht ab Android 11
     * die Freigabe "Alle Dateien lesen und schreiben"; ohne Freigabe bleibt der Ordner unberuehrt.
     */
    private fun cleanOldDownloadedApks(context: Context) {
        if (!canManageAllFiles(context)) return
        try {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            var deleted = 0
            downloads.listFiles()?.forEach { file ->
                val name = file.name.lowercase()
                if (file.isFile && name.startsWith("gnos-mobile") && name.endsWith(".apk")) {
                    try {
                        if (file.delete()) deleted += 1
                    } catch (e: Exception) {
                        // Einzelne Datei ignorieren
                        AppLog.warn("Updater", "Alte APK ${file.name} nicht löschbar", e)
                    }
                }
            }
            AppLog.info("Updater", "Downloads: $deleted alte gnos-APK(s) gelöscht")
        } catch (e: Exception) {
            // Aufraeumen darf das Update nicht verhindern
            AppLog.warn("Updater", "Downloads-Aufräumen fehlgeschlagen", e)
        }
    }

    /**
     * Startet als Rueckfall den bisherigen Browser-Download auf GitHub.
     */
    fun openBrowserDownload(context: Context, info: UpdateInfo) {
        if (BuildConfig.PLAY_BUILD) return
        val appContext = context.applicationContext
        AppLog.info("Updater", "Browser-Download als Rückfall: ${apkUrl(info)}")
        _state.update {
            it.copy(bannerDismissed = false, bannerError = null, phase = UpdatePhase.BROWSER_OPENED)
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl(info))).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            AppLog.info("Updater", "Browser-Activity gestartet")
        } catch (e: ActivityNotFoundException) {
            AppLog.warn("Updater", "Kein Browser verfügbar", e)
            _state.update {
                it.copy(phase = UpdatePhase.IDLE, bannerError = "Kein Browser verfügbar.")
            }
        } catch (e: Exception) {
            AppLog.warn("Updater", "Browser konnte nicht geöffnet werden", e)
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
        AppLog.warn("Updater", "Update abgebrochen: $message")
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
        if (checkJob?.isActive == true || updateJob?.isActive == true || _state.value.busy) {
            AppLog.info("Updater", "Update-Suche übersprungen: Prüfung/Update bereits aktiv")
            return
        }
        lastCheckMs = System.currentTimeMillis()
        AppLog.info(
            "Updater",
            "Update-Suche startet (manuell=$manual, Basis=$BASE_URL, " +
                "installiert=${installedVersionName(appContext)}/${installedVersionCode(appContext)})",
        )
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
                    AppLog.info(
                        "Updater",
                        "Update-Suche OK: angeboten ${info.versionName} (${info.versionCode}), installiert $installed",
                    )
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
                    AppLog.warn("Updater", "Update-Suche fehlgeschlagen: $message", err)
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
        val url = "$BASE_URL/latest/download/update.properties"
        return try {
            conn = openConnection(url)
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                AppLog.warn("Updater", "Update-Info: HTTP $code von $url")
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
                        AppLog.warn("Updater", "Update-Info: Antwort zu groß (> $MAX_PROPERTIES_BYTES Bytes)")
                        return Result.failure(IOException("Update-Datei zu groß."))
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            val parsed = parseUpdateInfo(bytes.toString(Charsets.UTF_8))
            if (parsed == null) {
                AppLog.warn("Updater", "Update-Info: ungültiger Inhalt (${bytes.size} Bytes)")
                return Result.failure(IOException("Ungültige Update-Informationen."))
            }
            AppLog.info(
                "Updater",
                "Update-Info geladen: ${parsed.versionName} (${parsed.versionCode}), ${parsed.size} Bytes",
            )
            Result.success(parsed)
        } catch (e: IOException) {
            AppLog.warn("Updater", "Update-Info: Netzwerkfehler zu $url", e)
            Result.failure(IOException("Keine Verbindung zum Update-Server."))
        } catch (e: Exception) {
            AppLog.warn("Updater", "Update-Info: unerwarteter Fehler zu $url", e)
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
                AppLog.warn("Updater", "Download fehlgeschlagen: HTTP $code für ${apkUrl(info)}")
                return "Download fehlgeschlagen (HTTP $code)."
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var totalRead = 0L
            var lastPercent = 0
            var lastLoggedBucket = -1

            conn.inputStream.use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        totalRead += read
                        if (totalRead > info.size) {
                            AppLog.warn("Updater", "Download zu groß: $totalRead > ${info.size}")
                            return "Datei größer als erwartet."
                        }
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        val percent = ((totalRead * 100L) / info.size).toInt().coerceIn(0, 100)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            _state.update { it.copy(downloadPercent = percent) }
                        }
                        val bucket = percent / 25
                        if (bucket != lastLoggedBucket) {
                            lastLoggedBucket = bucket
                            AppLog.info("Updater", "Download: $percent % ($totalRead von ${info.size} Bytes)")
                        }
                    }
                }
            }

            if (totalRead != info.size) {
                AppLog.warn("Updater", "Download unvollständig: $totalRead von ${info.size} Bytes")
                return "Unvollständiger Download ($totalRead von ${info.size} Byte)."
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(info.sha256, ignoreCase = true)) {
                AppLog.warn("Updater", "Prüfsumme der APK stimmt nicht (ist=$actualSha, soll=${info.sha256})")
                return "Prüfsumme der APK stimmt nicht."
            }

            val archiveInfo = getPackageArchiveInfoCompat(appContext.packageManager, apkFile.absolutePath)
                ?: run {
                    AppLog.warn("Updater", "Heruntergeladene APK ist ungültig")
                    return "Heruntergeladene APK ist ungültig."
                }
            if (archiveInfo.packageName != appContext.packageName) {
                AppLog.warn("Updater", "APK-Paketname falsch: ${archiveInfo.packageName}")
                return "APK gehört zu einem anderen Paket."
            }
            val archiveVersion = PackageInfoCompat.getLongVersionCode(archiveInfo)
            if (archiveVersion != info.versionCode.toLong()) {
                AppLog.warn("Updater", "APK-Version falsch: $archiveVersion statt ${info.versionCode}")
                return "APK-Version stimmt nicht mit den Update-Informationen überein."
            }
            val installedVersion = installedVersionCode(appContext)
            if (archiveVersion <= installedVersion) {
                AppLog.warn("Updater", "APK-Version $archiveVersion nicht neuer als $installedVersion")
                return "APK-Version ist nicht neuer als die installierte Version."
            }

            AppLog.info("Updater", "APK geprüft: Paket=${archiveInfo.packageName}, Version=$archiveVersion, SHA-256 OK")
            null
        } catch (e: IOException) {
            AppLog.warn("Updater", "Download-Fehler (Netzwerk)", e)
            "Download fehlgeschlagen."
        } catch (e: Exception) {
            AppLog.warn("Updater", "Fehler beim Herunterladen/Prüfen", e)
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
            AppLog.info("Updater", "PackageInstaller-Sitzung $id angelegt (Paket=${appContext.packageName})")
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
                AppLog.info("Updater", "Installationssitzung $id übergeben (commit)")
            }
            null
        } catch (e: SecurityException) {
            AppLog.warn("Updater", "SecurityException beim Start der Installation", e)
            if (sessionId != null) {
                try {
                    installer.abandonSession(sessionId)
                } catch (_: Exception) {
                    // Sitzung war bereits beendet
                }
            }
            clearPendingVersion(appContext)
            synchronized(this) { installSessionId = null }
            if (!canInstallPackages(appContext)) {
                AppLog.warn("Updater", "Installationsfreigabe wurde entzogen")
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
        } catch (e: Exception) {
            AppLog.warn("Updater", "Installation konnte nicht gestartet werden", e)
            if (sessionId != null) {
                try {
                    installer.abandonSession(sessionId)
                } catch (_: Exception) {
                    // Sitzung war bereits beendet
                }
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
        AppLog.info("Updater", "Android verlangt eine Installationsbestätigung")
    }

    @Synchronized
    internal fun finishInstallation(context: Context, sessionId: Int, error: String?) {
        if (installSessionId != null && installSessionId != sessionId) return
        AppLog.info(
            "Updater",
            "Installationssitzung $sessionId beendet: ${error ?: "Erfolg"}",
        )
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
            try {
                dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
                    ?.forEach { file ->
                        try {
                            file.delete()
                        } catch (e: Exception) {
                            // Alte Datei ignorieren
                            AppLog.warn("Updater", "Alte APK ${file.name} nicht löschbar", e)
                        }
                    }
            } catch (e: Exception) {
                AppLog.warn("Updater", "App-eigenes APK-Aufräumen fehlgeschlagen ($dir)", e)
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
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        AppLog.info(
            "InstallReceiver",
            "Status=$status, Sitzung=$sessionId, Detail=${detail ?: "-"}",
        )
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
                        AppLog.info("InstallReceiver", "Bestätigungsdialog gestartet")
                    } catch (e: ActivityNotFoundException) {
                        AppLog.warn("InstallReceiver", "Bestätigungsdialog nicht verfügbar", e)
                        Updater.finishInstallation(
                            context,
                            sessionId,
                            "Installationsbestätigung konnte nicht geöffnet werden.",
                        )
                    }
                } else {
                    AppLog.warn("InstallReceiver", "Bestätigungsdialog fehlt")
                    Updater.finishInstallation(context, sessionId, "Installationsbestätigung fehlt.")
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppLog.info("InstallReceiver", "Installation erfolgreich")
                Updater.finishInstallation(context, sessionId, error = null)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppLog.warn("InstallReceiver", "Installation abgebrochen")
                Updater.finishInstallation(context, sessionId, "Installation abgebrochen.")
            }

            else -> {
                AppLog.warn("InstallReceiver", "Installation fehlgeschlagen: Status $status, Detail=${detail ?: "-"}")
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
        AppLog.init(context)
        AppLog.info(
            "Update",
            "Paket ersetzt (ACTION_MY_PACKAGE_REPLACED): Version " +
                "${Updater.installedVersionName(context)} (${Updater.installedVersionCode(context)})",
        )
        Updater.recoverInstallation(context)
        RadioService.notifyPost(
            context = context,
            title = "gnos mobile wurde aktualisiert",
            text = "Antippen, um die App zu öffnen",
        )
    }
}
