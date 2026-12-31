package de.gnos.mobile.radio

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import com.hoho.android.usbserial.driver.UsbSerialPort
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
        val (chosenPort, conn) = openCivPort(context, device, baudRate, permissionRequester)
        connection = conn
        port = chosenPort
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
