package de.gnos.mobile

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import de.gnos.mobile.core.AppLog
import de.gnos.mobile.core.CoreProvider
import de.gnos.mobile.core.GnosCore
import de.gnos.mobile.core.InterfaceType
import de.gnos.mobile.core.isRadio
import de.gnos.mobile.radio.RadioService
import de.gnos.mobile.ui.GnosApp
import de.gnos.mobile.update.Updater
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var core: GnosCore
    private var exitInProgress = false

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        AppLog.info("Lifecycle", "Mikrofonrecht erteilt=$granted")
        if (Updater.state.value.blocksConnection) return@registerForActivityResult
        if (granted) {
            core.connectLink()
        } else {
            Toast.makeText(
                this,
                "Mikrofonrecht wird für die Funk-Schnittstelle benötigt.",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        // HUD ist immer dunkel: Symbole der Status- und Navigationsleiste hell halten.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        AppLog.init(applicationContext)
        AppLog.installCrashHandler()
        AppLog.info(
            "Lifecycle",
            "onCreate Version ${Updater.installedVersionName(this)} (${Updater.installedVersionCode(this)}), " +
                "Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}, " +
                "Gerät ${Build.MANUFACTURER} ${Build.MODEL}, PID ${android.os.Process.myPid()}",
        )
        Updater.recoverInstallation(applicationContext)
        core = CoreProvider.get(applicationContext)
        requestNotificationPermissionIfNeeded()

        setContent {
            GnosApp(
                core = core,
                onRequestConnect = { handleConnectRequest() },
                onExit = { exitApp() },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        AppLog.info("Lifecycle", "onStart")
        Updater.logState("onStart")
        CoreProvider.setForeground(true)
        if (!BuildConfig.PLAY_BUILD && core.settings.value.updateCheck) {
            Updater.checkIfDue(applicationContext)
        }
    }

    override fun onResume() {
        super.onResume()
        AppLog.info("Lifecycle", "onResume")
        Updater.logState("onResume vor Prüfung")
        Updater.onAppResumed(applicationContext)
        Updater.resumeAfterPermission(this, core)
        Updater.logState("onResume nach Prüfung")
    }

    override fun onStop() {
        AppLog.info("Lifecycle", "onStop")
        Updater.logState("onStop")
        CoreProvider.setForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        AppLog.info("Lifecycle", "onDestroy")
        super.onDestroy()
    }

    /**
     * Beendet die App vollstaendig: zuerst die Funkverbindung sauber schliessen
     * (PTT loesen, Sitzungen trennen, Dienst stoppen), dann Task und Benachrichtigungen entfernen.
     */
    private fun exitApp() {
        if (exitInProgress) return
        exitInProgress = true
        AppLog.info("Lifecycle", "App beenden angefordert")
        Updater.cancelPendingWork(applicationContext)
        lifecycleScope.launch {
            try {
                core.shutdown()
            } catch (e: Exception) {
                // Beenden darf nicht haengen bleiben
                AppLog.warn("Lifecycle", "Fehler beim Herunterfahren", e)
            }
            AppLog.info("Lifecycle", "Kern beendet, stoppe Funkdienst")
            RadioService.stop(applicationContext)
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancelAll()
            finishAndRemoveTask()
            AppLog.info("Lifecycle", "Task entfernt, Prozess wird beendet")
            // Prozess endgueltig beenden, damit kein gecachter Rest weiterlaeuft.
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                android.os.Process.killProcess(android.os.Process.myPid())
            }, 250L)
        }
    }

    private fun handleConnectRequest() {
        val iface = core.settings.value.interfaceType
        AppLog.info("Core", "Verbinden angefordert: Schnittstelle=$iface")
        if (Updater.state.value.blocksConnection) {
            AppLog.info("Core", "Verbinden während laufendem Update gesperrt")
            return
        }
        val needsAudio = iface.isRadio()
        if (!needsAudio) {
            core.connectLink()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            core.connectLink()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
