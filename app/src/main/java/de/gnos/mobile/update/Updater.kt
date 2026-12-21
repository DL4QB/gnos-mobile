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
 * Zustand der App-Aktualisierung fuer UI und Einstellungen.
 */
data class UpdateUiState(
    val checking: Boolean = false,
    val available: UpdateInfo? = null,
    val bannerDismissed: Boolean = false,
    val disconnecting: Boolean = false,
    val browserOpened: Boolean = false,
    val bannerError: String? = null,
    val settingsResult: String? = null,
) {
    val blocksConnection: Boolean
        get() = disconnecting
}

/**
 * Singleton fuer Update-Suche auf GitHub und sicheren Browser-Download.
 *
 * Bewusst ohne Selbst-Installer-Berechtigungen (REQUEST_INSTALL_PACKAGES /
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION) und ohne APK-Download in der App:
 * Google Play Protect stuft nicht im Play Store gelistete Apps mit Selbst-Updater
 * beim Cloud-Scan pauschal als schaedlich (POTENTIALLY_UNWANTED) ein und liess
 * den eigenen Dialog bei PackageInstaller-Sessions auf Android 13 abstuerzen.
 * Ohne diese Rechte bewertet Play Protect die App als SAFE und das Update laeuft
 * sauber ueber Browser-Download und Paketinstallation.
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
     * Versionsbezogener Dateiname verhindert Kollisionen und "Nochmal laden"-Haenger
     * mit einer bereits im Downloads-Ordner liegenden alten gnos-mobile.apk.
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
        _state.update { it.copy(bannerDismissed = true, bannerError = null) }
    }

    /**
     * Bereinigt liegengebliebene PackageInstaller-Sessions und alte APKs in
     * den app-eigenen Verzeichnissen (ohne zusaetzliche Speicherrechte).
     */
    fun recoverInstallation(context: Context) {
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

    private fun cleanAppOwnedApks(context: Context) {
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

    /**
     * Trennt vor dem Update zwingend eine aktive Funk- oder Netzschnittstelle (PTT los)
     * und oeffnet danach den offiziellen GitHub-Download im Browser.
     */
    @Synchronized
    fun startUpdate(context: Context, core: GnosCore, info: UpdateInfo) {
        val appContext = context.applicationContext
        if (updateJob?.isActive == true) return
        _state.update { it.copy(bannerDismissed = false, bannerError = null, browserOpened = false) }
        updateJob = scope.launch {
            if (core.link.value !is LinkState.Closed) {
                _state.update { it.copy(disconnecting = true) }
                core.disconnectLink()
                val closed = withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                    core.link.first { it is LinkState.Closed }
                }
                if (closed == null) {
                    _state.update {
                        it.copy(
                            disconnecting = false,
                            bannerError = "Schnittstelle konnte nicht getrennt werden.",
                        )
                    }
                    return@launch
                }
            }
            _state.update { it.copy(disconnecting = false) }
            try {
                cleanAppOwnedApks(appContext)
            } catch (_: Exception) {
                // Aufraeumen darf den Browser-Download nicht blockieren
            }
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl(info))).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(intent)
                _state.update { it.copy(browserOpened = true, bannerError = null) }
            } catch (_: ActivityNotFoundException) {
                _state.update { it.copy(bannerError = "Kein Browser verfügbar.") }
            } catch (_: Exception) {
                _state.update { it.copy(bannerError = "Browser konnte nicht geöffnet werden.") }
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

    private fun startCheck(appContext: Context, manual: Boolean) {
        if (checkJob?.isActive == true || updateJob?.isActive == true) return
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
            conn = (URL("$BASE_URL/latest/download/update.properties").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
            }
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
