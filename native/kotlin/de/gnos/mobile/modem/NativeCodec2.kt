package de.gnos.mobile.modem

/**
 * JNI-Wrapper fuer den Codec2-Sprachcodec (FreeDV) in libgnosmodem.so.
 * [mode] ist die Bitrate (2400 oder 1600); Senden nutzt immer 2400.
 */
object NativeCodec2 {
    init {
        System.loadLibrary("gnosmodem")
    }

    const val BITRATE_1600 = 1600
    const val BITRATE_2400 = 2400

    external fun samplesPerFrame(mode: Int): Int

    external fun bytesPerFrame(mode: Int): Int

    /** PCM 16 Bit Mono: ganze Frames werden kodiert; Rueckgabe = rohe Bits ohne Kopf. */
    external fun encodePcm(pcm: ShortArray, mode: Int): ByteArray?

    /** Rohe Bits ohne Kopf; Rueckgabe = PCM 16 Bit Mono. */
    external fun decodeBits(bits: ByteArray, mode: Int): ShortArray?
}
