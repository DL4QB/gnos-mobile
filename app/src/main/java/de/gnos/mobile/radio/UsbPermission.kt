package de.gnos.mobile.radio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Hilfsfunktionen fuer USB-Geraeteerkennung und USB-Berechtigungen.
 */
object UsbPermissionHelper {
    const val CP210X_VENDOR_ID = 0x10C4
    const val CMEDIA_VENDOR_ID = 0x0D8C
    const val ICOM_VENDOR_ID = 0x0C26
    const val ICOM_705_PRODUCT_ID = 0x0036

    /**
     * Sucht alle angeschlossenen CP210x-USB-Seriell-Geraete (z. B. IC-7100).
     */
    fun findCp210xDevices(usbManager: UsbManager): List<UsbDevice> =
        usbManager.deviceList.values.filter { it.vendorId == CP210X_VENDOR_ID }

    /**
     * Prueft die USB-Berechtigung fuer ein Geraet und fragt sie bei Bedarf beim Nutzer an.
     */
    suspend fun requestPermission(context: Context, device: UsbDevice): Boolean {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        if (usbManager.hasPermission(device)) {
            return true
        }

        val appContext = context.applicationContext
        val action = "${appContext.packageName}.USB_PERMISSION.${device.deviceId}"

        return suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action != action) return
                    if (!finished.compareAndSet(false, true)) return
                    try {
                        appContext.unregisterReceiver(this)
                    } catch (_: IllegalArgumentException) {
                    }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    cont.resume(granted)
                }
            }

            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )

            cont.invokeOnCancellation {
                if (finished.compareAndSet(false, true)) {
                    try {
                        appContext.unregisterReceiver(receiver)
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }

            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val intent = Intent(action).setPackage(appContext.packageName)
            val pendingIntent = PendingIntent.getBroadcast(appContext, device.deviceId, intent, flags)
            usbManager.requestPermission(device, pendingIntent)
        }
    }
}
