package de.gnos.mobile.radio

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Abstrakte PTT-Steuerung fuer Sendetastung und Stereo-Aufbereitung.
 */
interface Ptt : Closeable {
    /** Bereitet die PTT-Hardware vor (z. B. seriellen Port oeffnen). */
    suspend fun open() {}

    /** Schaltet die PTT ein (tx = true) oder aus (tx = false). */
    suspend fun setPtt(tx: Boolean)

    /** Erzeugt aus Mono-Modemsamples das Stereo-Ausgangssignal (links/rechts). */
    fun buildStereoSamples(monoModemSamples: ShortArray): ShortArray

    override fun close() {}
}

/**
 * PTT per VOX-Ton auf dem rechten Kanal (Digirig Lite).
 * Linker Kanal traegt das Modemsignal, rechter Kanal den Dauerton.
 */
class TonePtt(
    private val sampleRate: Int = 48000,
    private val toneFreqHz: Int = 2000,
    private val amplitudePercent: Int = 80
) : Ptt {
    init {
        require(sampleRate > 0) { "sampleRate muss groesser als 0 sein" }
        require(toneFreqHz > 0) { "toneFreqHz muss groesser als 0 sein" }
        require(amplitudePercent in 0..100) { "amplitudePercent muss zwischen 0 und 100 liegen" }
    }

    override suspend fun setPtt(tx: Boolean) {
        // VOX-Ton auf dem rechten Kanal steuert die PTT automatisch.
    }

    override fun buildStereoSamples(monoModemSamples: ShortArray): ShortArray {
        val tone = generateTone(monoModemSamples.size, sampleRate, toneFreqHz, amplitudePercent)
        return interleaveStereo(monoModemSamples, tone)
    }

    companion object {
        /**
         * Erzeugt einen Sinus-Ton als 16-Bit-PCM-Samples.
         */
        fun generateTone(
            sampleCount: Int,
            sampleRate: Int = 48000,
            freqHz: Int = 2000,
            amplitudePercent: Int = 80
        ): ShortArray {
            require(sampleCount >= 0) { "sampleCount darf nicht negativ sein" }
            require(sampleRate > 0) { "sampleRate muss groesser als 0 sein" }
            require(freqHz > 0) { "freqHz muss groesser als 0 sein" }
            require(amplitudePercent in 0..100) { "amplitudePercent muss zwischen 0 und 100 liegen" }

            val out = ShortArray(sampleCount)
            val peak = Short.MAX_VALUE * (amplitudePercent / 100.0)
            val omega = 2.0 * PI * freqHz / sampleRate
            for (i in 0 until sampleCount) {
                val value = (sin(omega * i) * peak).roundToInt()
                out[i] = value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return out
        }

        /**
         * Verschachtelt linken und rechten Kanal zu einem Stereo-PCM16-Puffer.
         */
        fun interleaveStereo(left: ShortArray, right: ShortArray): ShortArray {
            require(left.size == right.size) { "Linker und rechter Kanal muessen gleich lang sein" }
            val stereo = ShortArray(left.size * 2)
            for (i in left.indices) {
                stereo[2 * i] = left[i]
                stereo[2 * i + 1] = right[i]
            }
            return stereo
        }
    }
}

/**
 * PTT per CI-V ueber USB-Seriell (IC-7100/IC-7300 mit CP210x, IC-705 mit
 * CDC-ACM). CI-V liegt jeweils auf dem ersten Anschluss "A"; der rechte
 * Audiokanal ist eine Kopie des linken.
 */
class CivPtt(
    private val context: Context,
    private val civAddress: Int = 0x88,
    private val baudRate: Int = 19200,
    private val device: CivDevice = CivDevice.IC7100,
    private val permissionRequester: suspend (Context, UsbDevice) -> Boolean = UsbPermissionHelper::requestPermission
) : Ptt {
    private var connection: UsbDeviceConnection? = null
    private var port: UsbSerialPort? = null

    override suspend fun open() {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: throw IOException("UsbManager nicht verfuegbar")

        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        if (drivers.isEmpty()) throw IOException("Kein USB-Seriell-Geraet fuer CI-V gefunden")

        // Passende Geraete vorauswaehlen (rein, testbar): CP210x fuer IC-7100/IC-7300,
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
            selection = selectCivPort(this.device, resolved)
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
            connection = conn
            port = chosenPort
        } catch (e: Exception) {
            try {
                chosenPort.close()
            } catch (_: Exception) {
            }
            conn.close()
            throw e
        }
    }

    override suspend fun setPtt(tx: Boolean) {
        val activePort = port ?: if (tx) {
            throw IOException("CI-V-Port ist nicht geoeffnet")
        } else {
            return
        }
        val frame = buildCivPttFrame(civAddress, tx)
        withContext(Dispatchers.IO) {
            activePort.write(frame, WRITE_TIMEOUT_MS)
        }
    }

    override fun buildStereoSamples(monoModemSamples: ShortArray): ShortArray =
        interleaveCopy(monoModemSamples)

    override fun close() {
        // Nie mit getasteter PTT schliessen (z. B. Abbruch waehrend einer Sendung)
        try {
            port?.write(buildCivPttFrame(civAddress, false), WRITE_TIMEOUT_MS)
        } catch (_: Exception) {
        }
        try {
            port?.close()
        } catch (_: Exception) {
        } finally {
            port = null
        }
        try {
            connection?.close()
        } catch (_: Exception) {
        } finally {
            connection = null
        }
    }

    companion object {
        private const val WRITE_TIMEOUT_MS = 1000

        /** Zweiter Anschluss (B) eines Icom-Geraets, z. B. "IC-7100 03001576 B" oder "IC-9700 ... B". */
        fun isSecondPort(serial: String?): Boolean {
            val s = serial?.trim()?.uppercase().orEmpty()
            if (s.isEmpty()) return false
            return s.endsWith(" B") || s.endsWith("_B") || s.endsWith("-B")
        }

        /**
         * Baut einen CI-V-PTT-Rahmen: FE FE <adr> E0 1C 00 <01|00> FD.
         */
        fun buildCivPttFrame(civAddress: Int, tx: Boolean): ByteArray = byteArrayOf(
            0xFE.toByte(),
            0xFE.toByte(),
            (civAddress and 0xFF).toByte(),
            0xE0.toByte(),
            0x1C,
            0x00,
            if (tx) 0x01 else 0x00,
            0xFD.toByte()
        )

        /**
         * Kopiert das Monosignal gleichmaessig auf linken und rechten Kanal.
         */
        fun interleaveCopy(mono: ShortArray): ShortArray =
            TonePtt.interleaveStereo(mono, mono)
    }
}
