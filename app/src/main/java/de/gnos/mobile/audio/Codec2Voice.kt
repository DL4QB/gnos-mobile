package de.gnos.mobile.audio

import de.gnos.mobile.modem.NativeCodec2
import de.gnos.mobile.protocol.gnos.Codec2Audio

/**
 * Verbindet das Media-Format (C2-Kopf + Codec2-Bits) mit der nativen
 * Codec2-Bibliothek. Es wird ausschliesslich 3200 bps verwendet.
 */
object Codec2Voice {
    data class Decoded(val pcm: ShortArray, val bitrate: Int, val durationSec: Double)

    /** Kodiert PCM (8 kHz Mono) als Codec2 3200 mit C2-Kopf, hoechstens 10 KB bzw. [maxDurationSec]. */
    fun encode(pcm: ShortArray, maxDurationSec: Double? = null): Result<ByteArray> = runCatching {
        val bitrate = Codec2Audio.BITRATE_3200
        val spf = Codec2Audio.samplesPerFrame(bitrate)
        val maxFrames = if (maxDurationSec != null) {
            minOf(
                Codec2Audio.maxFrames(bitrate),
                Codec2Audio.maxFramesForDuration(maxDurationSec, bitrate),
            )
        } else {
            Codec2Audio.maxFrames(bitrate)
        }
        val frames = minOf(pcm.size / spf, maxFrames)
        if (frames <= 0) error("Aufnahme ist zu kurz")
        val use = if (pcm.size == frames * spf) pcm else pcm.copyOf(frames * spf)
        val raw = NativeCodec2.encodePcm(use, bitrate)
            ?: error("Codec2-Kodierung fehlgeschlagen")
        val out = Codec2Audio.wrap(raw, bitrate)
        if (out.size > Codec2Audio.MAX_UPLOAD_BYTES) {
            error("Sprachnachricht ueberschreitet ${Codec2Audio.MAX_UPLOAD_BYTES} Byte")
        }
        out
    }

    /** Dekodiert eine empfangene Sprachnachricht (Codec2 3200) zu PCM. */
    fun decode(bytes: ByteArray): Result<Decoded> = runCatching {
        val frame = Codec2Audio.parse(bytes) ?: error("Unbekanntes Codec2-Format")
        val bpf = Codec2Audio.bytesPerFrame(frame.bitrate)
        val spf = Codec2Audio.samplesPerFrame(frame.bitrate)
        val frames = frame.rawBits.size / bpf
        if (frames <= 0) error("Sprachnachricht ist leer")
        val raw = if (frame.rawBits.size == frames * bpf) {
            frame.rawBits
        } else {
            frame.rawBits.copyOf(frames * bpf)
        }
        val pcm = NativeCodec2.decodeBits(raw, frame.bitrate)
            ?: error("Codec2-Dekodierung fehlgeschlagen")
        Decoded(
            pcm = pcm,
            bitrate = frame.bitrate,
            durationSec = frames * spf.toDouble() / Codec2Audio.SAMPLE_RATE.toDouble(),
        )
    }
}
