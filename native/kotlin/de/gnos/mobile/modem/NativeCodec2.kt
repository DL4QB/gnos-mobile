package de.gnos.mobile.modem

/**
 * JNI-Wrapper fuer den Codec2-Sprachcodec (FreeDV) in libgnosmodem.so.
 * [mode] ist die Bitrate; unterstuetzt wird ausschliesslich 3200 bps.
 */
object NativeCodec2 {
    init {
        System.loadLibrary("gnosmodem")
    }

    const val BITRATE_3200 = 3200

    external fun samplesPerFrame(mode: Int): Int

    external fun bytesPerFrame(mode: Int): Int

    /** PCM 16 Bit Mono: ganze Frames werden kodiert; Rueckgabe = rohe Bits ohne Kopf. */
    external fun encodePcm(pcm: ShortArray, mode: Int): ByteArray?

    /** Rohe Bits ohne Kopf; Rueckgabe = PCM 16 Bit Mono. */
    external fun decodeBits(bits: ByteArray, mode: Int): ShortArray?
}
