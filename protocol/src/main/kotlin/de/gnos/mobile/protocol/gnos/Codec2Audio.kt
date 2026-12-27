package de.gnos.mobile.protocol.gnos

/**
 * Format und Grenzen der Codec2-Sprachnachrichten (FreeDV) in Media.
 *
 * Drahtformat (wie gnos-ng web/static/vendor/codec2/codec2.js):
 * 4-Byte-Kopf "C2" + Bitrate als 16-Bit-Big-Endian (3200 = 0x0C80),
 * danach rohe Codec2-Bits. Abtastrate 8000 Hz Mono.
 * Es wird ausschliesslich Codec2 3200 bps verwendet.
 */
object Codec2Audio {
    const val MIME = "audio/codec2"
    const val SAMPLE_RATE = 8000
    const val BITRATE_3200 = 3200
    const val DEFAULT_BITRATE = BITRATE_3200
    const val HEADER_BYTES = 4

    /** Obergrenze fuer eine Sprachnachricht inklusive 4-Byte-Kopf. */
    const val MAX_UPLOAD_BYTES = 10 * 1024

    /** Maximale Dauer einer 1:1-Chat-Sprachnachricht in Sekunden. */
    const val CHAT_MAX_DURATION_SEC = 15.0

    /** 3200 bps: 64 Bit = 8 Byte je 20-ms-Frame (160 Samples bei 8 kHz). */
    fun samplesPerFrame(bitrate: Int = DEFAULT_BITRATE): Int {
        require(bitrate == BITRATE_3200) { "Nur Codec2 3200 bps" }
        return 160
    }

    fun bytesPerFrame(bitrate: Int = DEFAULT_BITRATE): Int {
        require(bitrate == BITRATE_3200) { "Nur Codec2 3200 bps" }
        return 8
    }

    fun frameDurationMs(bitrate: Int = DEFAULT_BITRATE): Int =
        samplesPerFrame(bitrate) * 1000 / SAMPLE_RATE

    fun maxFrames(bitrate: Int = DEFAULT_BITRATE): Int =
        (MAX_UPLOAD_BYTES - HEADER_BYTES) / bytesPerFrame(bitrate)

    fun maxSamples(bitrate: Int = DEFAULT_BITRATE): Int =
        maxFrames(bitrate) * samplesPerFrame(bitrate)

    fun maxDurationSec(bitrate: Int = DEFAULT_BITRATE): Double =
        maxSamples(bitrate).toDouble() / SAMPLE_RATE.toDouble()

    /** Maximale Anzahl Frames fuer eine gegebene Dauer in Sekunden. */
    fun maxFramesForDuration(durationSec: Double, bitrate: Int = DEFAULT_BITRATE): Int {
        if (durationSec <= 0.0) return 0
        val totalSamples = kotlin.math.floor(durationSec * SAMPLE_RATE + 1e-9).toInt()
        return (totalSamples / samplesPerFrame(bitrate)).coerceAtLeast(0)
    }

    /** Maximale Anzahl PCM-Samples fuer eine gegebene Dauer in Sekunden. */
    fun maxSamplesForDuration(durationSec: Double, bitrate: Int = DEFAULT_BITRATE): Int =
        maxFramesForDuration(durationSec, bitrate) * samplesPerFrame(bitrate)

    /** Maximale Bytegroesse (inkl. C2-Kopf) fuer eine gegebene Dauer in Sekunden. */
    fun maxBytesForDuration(durationSec: Double, bitrate: Int = DEFAULT_BITRATE): Int =
        HEADER_BYTES + maxFramesForDuration(durationSec, bitrate) * bytesPerFrame(bitrate)

    /** Prueft, ob ein Dateiname auf eine Codec2-Sprachnachricht (.c2) hinweist. */
    fun isVoiceFileName(filename: String): Boolean {
        val clean = filename.trim()
        return clean.length > 3 && clean.endsWith(".c2", ignoreCase = true)
    }

    /** Prueft, ob Dateiname und Inhalt einer gueltigen Chat-Sprachnachricht (<= 15 s) entsprechen. */
    fun isChatVoice(filename: String, bytes: ByteArray): Boolean {
        if (!isVoiceFileName(filename)) return false
        if (bytes.size <= HEADER_BYTES || bytes.size > maxBytesForDuration(CHAT_MAX_DURATION_SEC)) return false
        if ((bytes.size - HEADER_BYTES) % bytesPerFrame(BITRATE_3200) != 0) return false
        val frame = parse(bytes) ?: return false
        val sec = frame.rawBits.size.toDouble() / bytesPerFrame(frame.bitrate) *
            samplesPerFrame(frame.bitrate).toDouble() / SAMPLE_RATE.toDouble()
        return sec > 0.0 && sec <= CHAT_MAX_DURATION_SEC
    }

    fun header(bitrate: Int = DEFAULT_BITRATE): ByteArray = byteArrayOf(
        'C'.code.toByte(),
        '2'.code.toByte(),
        ((bitrate shr 8) and 0xFF).toByte(),
        (bitrate and 0xFF).toByte(),
    )

    /** Rohe Codec2-Bits mit C2-Kopf und Bitrate verpacken. */
    fun wrap(rawBits: ByteArray, bitrate: Int = DEFAULT_BITRATE): ByteArray {
        val out = ByteArray(HEADER_BYTES + rawBits.size)
        System.arraycopy(header(bitrate), 0, out, 0, HEADER_BYTES)
        System.arraycopy(rawBits, 0, out, HEADER_BYTES, rawBits.size)
        return out
    }

    data class Frame(val bitrate: Int, val rawBits: ByteArray)

    /** Kopf auswerten; null bei unbekanntem Format/Modus. */
    fun parse(bytes: ByteArray): Frame? {
        if (bytes.size < HEADER_BYTES) return null
        if (bytes[0] != 'C'.code.toByte() || bytes[1] != '2'.code.toByte()) return null
        val bitrate = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        if (bitrate != BITRATE_3200) return null
        if (bytes.size == HEADER_BYTES) return null
        return Frame(bitrate, bytes.copyOfRange(HEADER_BYTES, bytes.size))
    }

    /** Dauer aus Groesse (inkl. Kopf) und Bitrate; -1, wenn ungueltig. */
    fun durationSecForSize(sizeBytes: Int, bitrate: Int = DEFAULT_BITRATE): Double {
        if (bitrate != BITRATE_3200) return -1.0
        val payload = sizeBytes - HEADER_BYTES
        if (payload <= 0) return -1.0
        val frames = payload / bytesPerFrame(bitrate)
        return frames * samplesPerFrame(bitrate).toDouble() / SAMPLE_RATE.toDouble()
    }

    fun durationSec(bytes: ByteArray): Double {
        val frame = parse(bytes) ?: return -1.0
        val frames = frame.rawBits.size / bytesPerFrame(frame.bitrate)
        return frames * samplesPerFrame(frame.bitrate).toDouble() / SAMPLE_RATE.toDouble()
    }
}
