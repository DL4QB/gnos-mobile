package de.gnos.mobile.protocol.gnos

/**
 * Format und Grenzen der Codec2-Sprachnachrichten (FreeDV) in Media.
 *
 * Drahtformat (wie gnos-ng web/static/vendor/codec2/codec2.js):
 * 4-Byte-Kopf "C2" + Bitrate als 16-Bit-Big-Endian (2400 = 0x0960,
 * 1600 = 0x0640), danach rohe Codec2-Bits. Abtastrate 8000 Hz Mono.
 * Senden immer 2400 bps; Dekodieren unterstuetzt 2400 und 1600.
 */
object Codec2Audio {
    const val MIME = "audio/codec2"
    const val SAMPLE_RATE = 8000
    const val BITRATE_1600 = 1600
    const val BITRATE_2400 = 2400
    const val DEFAULT_BITRATE = BITRATE_2400
    const val HEADER_BYTES = 4

    /** Obergrenze fuer eine Sprachnachricht inklusive 4-Byte-Kopf. */
    const val MAX_UPLOAD_BYTES = 10 * 1024

    /** 2400 bps: 48 Bit = 6 Byte je 20-ms-Frame (160 Samples bei 8 kHz). */
    fun samplesPerFrame(bitrate: Int): Int = when (bitrate) {
        BITRATE_1600 -> 320
        else -> 160
    }

    fun bytesPerFrame(bitrate: Int): Int = when (bitrate) {
        BITRATE_1600 -> 8
        else -> 6
    }

    fun frameDurationMs(bitrate: Int): Int =
        samplesPerFrame(bitrate) * 1000 / SAMPLE_RATE

    fun maxFrames(bitrate: Int = BITRATE_2400): Int =
        (MAX_UPLOAD_BYTES - HEADER_BYTES) / bytesPerFrame(bitrate)

    fun maxSamples(bitrate: Int = BITRATE_2400): Int =
        maxFrames(bitrate) * samplesPerFrame(bitrate)

    fun maxDurationSec(bitrate: Int = BITRATE_2400): Double =
        maxSamples(bitrate).toDouble() / SAMPLE_RATE.toDouble()

    fun header(bitrate: Int = BITRATE_2400): ByteArray = byteArrayOf(
        'C'.code.toByte(),
        '2'.code.toByte(),
        ((bitrate shr 8) and 0xFF).toByte(),
        (bitrate and 0xFF).toByte(),
    )

    /** Rohe Codec2-Bits mit C2-Kopf und Bitrate verpacken. */
    fun wrap(rawBits: ByteArray, bitrate: Int = BITRATE_2400): ByteArray {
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
        if (bitrate != BITRATE_2400 && bitrate != BITRATE_1600) return null
        if (bytes.size == HEADER_BYTES) return null
        return Frame(bitrate, bytes.copyOfRange(HEADER_BYTES, bytes.size))
    }

    /** Dauer aus Groesse (inkl. Kopf) und Bitrate; -1, wenn ungueltig. */
    fun durationSecForSize(sizeBytes: Int, bitrate: Int = BITRATE_2400): Double {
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
