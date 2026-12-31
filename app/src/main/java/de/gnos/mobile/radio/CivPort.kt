package de.gnos.mobile.radio

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Oeffnet den CI-V-Anschluss (Port A) eines Icom-Geraets und setzt DTR/RTS
 * aus, damit die USB-Seriell-Leitung nicht versehentlich tastet.
 * Liefert Port und USB-Verbindung; der Aufrufer schliesst beide wieder.
 */
internal suspend fun openCivPort(
    context: Context,
    device: CivDevice,
    baudRate: Int,
    permissionRequester: suspend (Context, UsbDevice) -> Boolean =
        UsbPermissionHelper::requestPermission,
): Pair<UsbSerialPort, UsbDeviceConnection> {
    val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        ?: throw IOException("UsbManager nicht verfuegbar")

    val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
    if (drivers.isEmpty()) throw IOException("Kein USB-Seriell-Geraet fuer CI-V gefunden")

    // Passende Geraete vorauswaehlen (rein, testbar): CP210x fuer IC-7100/IC-7300/IC-9700,
    // CDC-ACM (0C26:0036) fuer IC-705. Die Reihenfolge der Geraeteliste ist
    // zufaellig, deshalb nach Geraetepfad sortieren.
    val candidates = drivers
        .map { driver ->
            CivCandidate(
                vendorId = driver.device.vendorId,
                productId = driver.device.productId,
                serialNumber = null,
                deviceName = driver.device.deviceName,
            )
        }
        .filter { device.matches(it) }
        .sortedBy { it.deviceName }

    if (candidates.isEmpty()) {
        throw IOException("Kein passendes USB-Seriell-Geraet fuer ${device.name} gefunden")
    }

    // Seriennummer erst mit USB-Berechtigung lesbar. Der Reihe nach anfragen und
    // beim ersten passenden aufhoeren, damit nur eine Abfrage erscheint.
    val resolved = mutableListOf<CivCandidate>()
    var selection: CivSelection? = null
    for (candidate in candidates) {
        val driver = drivers.first { it.device.deviceName == candidate.deviceName }
        if (!permissionRequester(context, driver.device)) {
            throw IOException("USB-Berechtigung fuer CI-V-Geraet verweigert")
        }
        resolved += candidate.copy(serialNumber = runCatching { driver.device.serialNumber }.getOrNull())
        selection = selectCivPort(device, resolved)
        if (selection != null) break
    }
    if (selection == null) throw IOException("CI-V-Anschluss (A) nicht gefunden")

    val driver = drivers.first { it.device.deviceName == selection.candidate.deviceName }
    val chosenPort = driver.ports.getOrNull(selection.portIndex)
        ?: throw IOException("CI-V-Geraet hat keinen seriellen Port ${selection.portIndex}")

    val conn = usbManager.openDevice(driver.device)
        ?: throw IOException("USB-Geraet fuer CI-V konnte nicht geoeffnet werden")

    try {
        withContext(Dispatchers.IO) {
            chosenPort.open(conn)
            chosenPort.setParameters(
                baudRate,
                8,
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            )
            // DTR/RTS koennen am Geraet als Sendetaste eingestellt sein
            chosenPort.setDTR(false)
            chosenPort.setRTS(false)
        }
        return chosenPort to conn
    } catch (e: Exception) {
        try {
            chosenPort.close()
        } catch (_: Exception) {
        }
        conn.close()
        throw e
    }
}
