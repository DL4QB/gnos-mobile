package de.gnos.mobile

import android.Manifest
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.gnos.mobile.core.CoreProvider
import de.gnos.mobile.core.GnosCore
import de.gnos.mobile.core.InterfaceType
import de.gnos.mobile.core.isRadio
import de.gnos.mobile.ui.GnosApp
import de.gnos.mobile.update.Updater
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var core: GnosCore

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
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

        Updater.recoverInstallation(applicationContext)
        core = CoreProvider.get(applicationContext)
        requestNotificationPermissionIfNeeded()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                Updater.state.collect { update ->
                    if (update.pendingSystemInstall != null) {
                        Updater.launchSystemInstaller(this@MainActivity)
                    }
                }
            }
        }

        setContent {
            GnosApp(
                core = core,
                onRequestConnect = { handleConnectRequest() },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        CoreProvider.setForeground(true)
        if (core.settings.value.updateCheck) {
            Updater.checkIfDue(applicationContext)
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.onReturnedFromInstaller(applicationContext)
    }

    override fun onStop() {
        CoreProvider.setForeground(false)
        super.onStop()
    }

    private fun handleConnectRequest() {
        if (Updater.state.value.blocksConnection) return
        val iface = core.settings.value.interfaceType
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
