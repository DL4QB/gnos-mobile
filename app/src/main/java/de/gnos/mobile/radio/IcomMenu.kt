package de.gnos.mobile.radio

import android.content.Context
import android.hardware.usb.UsbDevice
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Menuepunkt-Adresse (High, Low) im CI-V-Befehl 1A 05.
 */
data class CivMenuAddress(val high: Int, val low: Int)

/**
 * Modellbezogene CI-V-Menuepunkte fuer DATA MOD und USB SEND.
 * Werte nach Icom-CI-V-Referenz; siehe gnos-ng/gnos_ng/rigdetect.py.
 */
data class IcomMenuSpec(
    val model: String,
    val dataMod: CivMenuAddress,
    /** Zulaessige Werte fuer USB(-Anteil) bei DATA MOD. */
    val dataUsbValues: Set<Int>,
    /** Wert, der fuer DATA MOD = USB geschrieben wird. */
    val dataSetValue: Int,
    /** Menuepunkt USB SEND oder null, wenn das Geraet keinen hat (IC-7100). */
    val usbSend: CivMenuAddress? = null,
    /** Wert, der bei USB SEND = OFF geschrieben wird. */
    val usbSendSetValue: Int = 0,
    val menuPath: String,
)

/** Gelesener Menuezustand eines Icom-Geraets. */
data class IcomMenuStatus(
    val spec: IcomMenuSpec,
    val address: Int,
    val dataMod: Int,
    val usbSend: Int?,
) {
    val dataModOk: Boolean get() = dataMod in spec.dataUsbValues

    /** USB SEND ist nur bei Geraeten mit diesem Menuepunkt relevant. */
    val usbSendOk: Boolean get() = spec.usbSend == null || (usbSend != null && usbSend != 0)

    val needsFix: Boolean get() = !dataModOk || !usbSendOk
}

/**
 * CI-V-Menuepruefung und -Korrektur fuer die von gnos mobile unterstuetzten
 * Icom-Geraete. Reine Frame-Funktionen sind fuer Unit-Tests getrennt.
 */
object IcomMenu {
    // IC-705: DATA MOD 0119 (01=USB, 02=MIC,USB), USB SEND 0125
    //          (00=OFF, 01=A DTR, 02=A RTS, 03=B DTR, 04=B RTS)
    // IC-9700: DATA MOD 0116 (03=USB, 04=MIC,USB), USB SEND 0120
    // IC-7100: DATA MOD 0091 (03=USB), kein USB SEND
    // IC-7300: DATA MOD 0067 (03=USB, 04=MIC,USB), USB SEND 0078
    //          (00=OFF, 01=DTR, 02=RTS auf dem einzigen USB-Seriell-Port)
    fun specFor(device: CivDevice): IcomMenuSpec = when (device) {
        CivDevice.IC7100 -> IcomMenuSpec(
            model = "IC-7100",
            dataMod = CivMenuAddress(0x00, 0x91),
            dataUsbValues = setOf(3),
            dataSetValue = 3,
            usbSend = null,
            menuPath = "MENU > SET > Connectors > MOD Input > DATA MOD = USB",
        )

        CivDevice.IC705 -> IcomMenuSpec(
            model = "IC-705",
            dataMod = CivMenuAddress(0x01, 0x19),
            dataUsbValues = setOf(1, 2),
            dataSetValue = 1,
            usbSend = CivMenuAddress(0x01, 0x25),
            usbSendSetValue = 3,
            menuPath = "MENU > SET > Connectors > MOD Input > DATA MOD = USB",
        )

        CivDevice.IC9700 -> IcomMenuSpec(
            model = "IC-9700",
            dataMod = CivMenuAddress(0x01, 0x16),
            dataUsbValues = setOf(3, 4),
            dataSetValue = 3,
            usbSend = CivMenuAddress(0x01, 0x20),
            usbSendSetValue = 3,
            menuPath = "MENU > SET > Connectors > MOD Input > DATA MOD = USB",
        )

        CivDevice.IC7300 -> IcomMenuSpec(
            model = "IC-7300",
            dataMod = CivMenuAddress(0x00, 0x67),
            dataUsbValues = setOf(3, 4),
            dataSetValue = 3,
            usbSend = CivMenuAddress(0x00, 0x78),
            usbSendSetValue = 1,
            menuPath = "MENU > SET > Connectors > MOD Input > DATA MOD = USB",
        )
    }

    /** Baut den CI-V-Lesebefehl: FE FE <adr> E0 1A 05 <High> <Low> FD. */
    fun buildReadFrame(address: Int, item: CivMenuAddress): ByteArray = byteArrayOf(
        0xFE.toByte(),
        0xFE.toByte(),
        (address and 0xFF).toByte(),
        0xE0.toByte(),
        0x1A,
        0x05,
        (item.high and 0xFF).toByte(),
        (item.low and 0xFF).toByte(),
        0xFD.toByte(),
    )

    /** Baut den CI-V-Schreibbefehl: FE FE <adr> E0 1A 05 <High> <Low> <Wert> FD. */
    fun buildWriteFrame(address: Int, item: CivMenuAddress, value: Int): ByteArray = byteArrayOf(
        0xFE.toByte(),
        0xFE.toByte(),
        (address and 0xFF).toByte(),
        0xE0.toByte(),
        0x1A,
        0x05,
        (item.high and 0xFF).toByte(),
        (item.low and 0xFF).toByte(),
        (value and 0xFF).toByte(),
        0xFD.toByte(),
    )

    /**
     * Sucht in den empfangenen Bytes die Antwort FE FE E0 <adr> 1A 05 <High> <Low> <Wert> FD
     * und liefert den Wert. Fremde Rahmen oder ein Echo des Befehls werden ignoriert.
     */
    fun parseReply(data: ByteArray, address: Int, item: CivMenuAddress): Int? {
        var i = 0
        while (i + 1 < data.size) {
            if (data[i] != 0xFE.toByte() || data[i + 1] != 0xFE.toByte()) {
                i++
                continue
            }
            var start = i + 2
            while (start < data.size && data[start] == 0xFE.toByte()) start++
            var end = start
            while (end < data.size && data[end] != 0xFD.toByte()) end++
            if (end >= data.size) return null
            val frame = data.copyOfRange(start, end)
            if (frame.size == 7 &&
                frame[0] == 0xE0.toByte() &&
                frame[1] == (address and 0xFF).toByte() &&
                frame[2] == 0x1A.toByte() &&
                frame[3] == 0x05.toByte() &&
                frame[4] == item.high.toByte() &&
                frame[5] == item.low.toByte()
            ) {
                return frame[6].toInt() and 0xFF
            }
            i = end + 1
        }
        return null
    }

    fun usbSendLabel(spec: IcomMenuSpec, value: Int?): String {
        if (spec.usbSend == null) return "kein USB SEND"
        if (value == null) return "unbekannt"
        return if (spec.model == "IC-7300") {
            when (value) {
                0 -> "OFF"
                1 -> "DTR"
                2 -> "RTS"
                else -> "Wert $value"
            }
        } else {
            when (value) {
                0 -> "OFF"
                1 -> "USB (A) DTR"
                2 -> "USB (A) RTS"
                3 -> "USB (B) DTR"
                4 -> "USB (B) RTS"
                else -> "Wert $value"
            }
        }
    }

    suspend fun read(
        context: Context,
        device: CivDevice,
        address: Int,
        baudRate: Int,
        permissionRequester: suspend (Context, UsbDevice) -> Boolean =
            UsbPermissionHelper::requestPermission,
    ): IcomMenuStatus = withMenuPort(context, device, baudRate, permissionRequester) { port ->
        readStatus(port, address, specFor(device))
    }

    /**
     * Liest die Menuewerte, korrigiert DATA MOD auf USB und USB SEND nur dann,
     * wenn es auf OFF steht, und liest zur Kontrolle erneut.
     */
    suspend fun fix(
        context: Context,
        device: CivDevice,
        address: Int,
        baudRate: Int,
        permissionRequester: suspend (Context, UsbDevice) -> Boolean =
            UsbPermissionHelper::requestPermission,
    ): IcomMenuStatus = withMenuPort(context, device, baudRate, permissionRequester) { port ->
        val spec = specFor(device)
        var status = readStatus(port, address, spec)
        if (!status.dataModOk) {
            writeMenu(port, address, spec.dataMod, spec.dataSetValue)
            val value = readMenu(port, address, spec.dataMod)
                ?: throw IOException("Keine Antwort auf DATA MOD")
            status = status.copy(dataMod = value)
            if (!status.dataModOk) throw IOException("DATA MOD wurde nicht uebernommen")
        }
        val sendItem = spec.usbSend
        if (sendItem != null && !status.usbSendOk) {
            writeMenu(port, address, sendItem, spec.usbSendSetValue)
            val value = readMenu(port, address, sendItem)
                ?: throw IOException("Keine Antwort auf USB SEND")
            status = status.copy(usbSend = value)
            if (!status.usbSendOk) throw IOException("USB SEND wurde nicht uebernommen")
        }
        status
    }

    private suspend fun <T> withMenuPort(
        context: Context,
        device: CivDevice,
        baudRate: Int,
        permissionRequester: suspend (Context, UsbDevice) -> Boolean,
        block: (UsbSerialPort) -> T,
    ): T = withContext(Dispatchers.IO) {
        val (port, connection) = openCivPort(context, device, baudRate, permissionRequester)
        try {
            block(port)
        } finally {
            try {
                port.close()
            } catch (_: Exception) {
            }
            try {
                connection.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readStatus(port: UsbSerialPort, address: Int, spec: IcomMenuSpec): IcomMenuStatus {
        val dataMod = readMenu(port, address, spec.dataMod)
            ?: throw IOException("Keine Antwort von ${spec.model} auf DATA MOD")
        val usbSend = spec.usbSend?.let { item ->
            readMenu(port, address, item)
                ?: throw IOException("Keine Antwort von ${spec.model} auf USB SEND")
        }
        return IcomMenuStatus(spec = spec, address = address, dataMod = dataMod, usbSend = usbSend)
    }

    private fun drain(port: UsbSerialPort) {
        val buf = ByteArray(128)
        try {
            while (port.read(buf, 20) > 0) {
                // alte Rahmen verwerfen
            }
        } catch (_: Exception) {
        }
    }

    private fun readMenu(port: UsbSerialPort, address: Int, item: CivMenuAddress): Int? {
        drain(port)
        port.write(buildReadFrame(address, item), 500)
        val buf = ByteArray(128)
        val out = ByteArrayOutputStream()
        val end = System.currentTimeMillis() + 800
        while (System.currentTimeMillis() < end) {
            val n = try {
                port.read(buf, 80)
            } catch (_: Exception) {
                -1
            }
            if (n > 0) {
                out.write(buf, 0, n)
                val value = parseReply(out.toByteArray(), address, item)
                if (value != null) return value
                if (out.size() > 512) out.reset()
            } else if (n < 0) {
                break
            }
        }
        return null
    }

    private fun writeMenu(port: UsbSerialPort, address: Int, item: CivMenuAddress, value: Int) {
        drain(port)
        port.write(buildWriteFrame(address, item, value), 500)
        // Geraet braucht kurz fuer die Uebernahme; anschliessend wird zur Kontrolle gelesen.
        Thread.sleep(300)
    }
}
