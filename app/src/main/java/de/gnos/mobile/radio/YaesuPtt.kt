package de.gnos.mobile.radio

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * PTT fuer Yaesu FT-991A ueber die USB-Seriell-Schnittstelle (CP2105, zwei
 * Anschluesse).  Wie in gnos-ng: CAT (4800 Bd, "ID;") auf dem Enhanced-Port,
 * PTT auf dem Standard-Port ueber DTR oder RTS (vor dem Senden kurz geprueft).
 * Ist nur ein Port vorhanden, wird ueber CAT "TX1;"/"TX0;" getastet.
 */
class Yaesu991aPtt(
    private val context: Context,
    private val baudRate: Int = 4800,
    private val permissionRequester: suspend (Context, UsbDevice) -> Boolean =
        UsbPermissionHelper::requestPermission,
) : Ptt {
    private var connection: UsbDeviceConnection? = null
    private val ports = mutableListOf<UsbSerialPort>()
    private var catPort: UsbSerialPort? = null
    private var pttPort: UsbSerialPort? = null
    private var useCatTx = false
    private var pttLine = 'D'

    override suspend fun open() {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: throw IOException("UsbManager nicht verfuegbar")
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            .filter { it.device.vendorId == UsbPermissionHelper.CP210X_VENDOR_ID }
            .sortedByDescending { it.ports.size }
            .sortedBy { it.device.deviceName }
        if (drivers.isEmpty()) throw IOException("Kein USB-Seriell-Geraet fuer FT-991A gefunden")
        // Bevorzugt ein Geraet mit zwei Ports (CP2105: Enhanced + Standard)
        val ordered = drivers.sortedWith(compareByDescending<com.hoho.android.usbserial.driver.UsbSerialDriver> { it.ports.size }.thenBy { it.device.deviceName })
        var chosen: com.hoho.android.usbserial.driver.UsbSerialDriver? = null
        for (driver in ordered) {
            if (permissionRequester(context, driver.device)) {
                chosen = driver
                break
            }
        }
        val driver = chosen ?: throw IOException("USB-Berechtigung fuer FT-991A verweigert")
        val conn = usbManager.openDevice(driver.device)
            ?: throw IOException("USB-Geraet fuer FT-991A konnte nicht geoeffnet werden")
        connection = conn
        try {
            withContext(Dispatchers.IO) {
                for (port in driver.ports) {
                    port.open(conn)
                    port.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                    port.setDTR(false)
                    port.setRTS(false)
                    ports.add(port)
                }
            }
            if (ports.isEmpty()) throw IOException("Keine seriellen Anschluesse am FT-991A")
            // CAT-Port anhand der Antwort auf "ID;" erkennen (FT-991A: ID0670;)
            var foundCat: UsbSerialPort? = null
            withContext(Dispatchers.IO) {
                for (port in ports) {
                    if (query(port, "ID;").contains("ID")) {
                        foundCat = port
                        break
                    }
                }
            }
            if (foundCat != null) {
                catPort = foundCat
                pttPort = ports.firstOrNull { it !== foundCat }
            } else if (ports.size >= 2) {
                catPort = ports[0]
                pttPort = ports[1]
            } else {
                catPort = ports.first()
                useCatTx = true
            }
            if (pttPort != null) {
                detectPttLine()
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private suspend fun detectPttLine() {
        val p = pttPort ?: return
        val cat = catPort
        if (cat == null) return
        for (line in listOf('D', 'R')) {
            withContext(Dispatchers.IO) {
                setLine(p, line, true)
            }
            delay(120)
            val keyed = withContext(Dispatchers.IO) {
                val reply = query(cat, "TX;").uppercase()
                reply.contains("TX1") || reply.contains("TX2")
            }
            withContext(Dispatchers.IO) { setLine(p, line, false) }
            if (keyed) {
                pttLine = line
                return
            }
        }
        pttLine = 'D'
    }

    private fun setLine(port: UsbSerialPort, line: Char, on: Boolean) {
        if (line == 'R') {
            port.setDTR(false)
            port.setRTS(on)
        } else {
            port.setRTS(false)
            port.setDTR(on)
        }
    }

    private fun query(port: UsbSerialPort, command: String): String {
        return try {
            port.write(command.toByteArray(StandardCharsets.US_ASCII), 500)
            val buf = ByteArray(64)
            val end = System.currentTimeMillis() + 350
            val sb = StringBuilder()
            while (System.currentTimeMillis() < end) {
                val n = port.read(buf, 80)
                if (n > 0) {
                    sb.append(String(buf, 0, n, StandardCharsets.US_ASCII))
                    if (';' in sb) break
                }
            }
            sb.toString()
        } catch (_: Exception) {
            ""
        }
    }

    override suspend fun setPtt(tx: Boolean) {
        val ptt = pttPort
        if (ptt != null) {
            withContext(Dispatchers.IO) {
                setLine(ptt, pttLine, tx)
            }
            return
        }
        if (useCatTx) {
            val cat = catPort ?: throw IOException("FT-991A-Port nicht geoeffnet")
            withContext(Dispatchers.IO) {
                cat.write((if (tx) "TX1;" else "TX0;").toByteArray(StandardCharsets.US_ASCII), 500)
            }
            return
        }
        if (tx) throw IOException("FT-991A-Port nicht geoeffnet")
    }

    override fun buildStereoSamples(monoModemSamples: ShortArray): ShortArray =
        CivPtt.interleaveCopy(monoModemSamples)

    override fun close() {
        val ptt = pttPort
        if (ptt != null) {
            try { setLine(ptt, pttLine, false) } catch (_: Exception) {}
        } else if (useCatTx) {
            try { catPort?.write("TX0;".toByteArray(StandardCharsets.US_ASCII), 500) } catch (_: Exception) {}
        }
        for (port in ports) {
            try { port.close() } catch (_: Exception) {}
        }
        ports.clear()
        catPort = null
        pttPort = null
        try { connection?.close() } catch (_: Exception) {}
        connection = null
    }

    companion object {
        /** CAT-Tastbefehl (Fallback mit nur einem seriellen Anschluss). */
        fun catTxCommand(tx: Boolean): String = if (tx) "TX1;" else "TX0;"
    }
}
