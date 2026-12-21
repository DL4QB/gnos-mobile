package de.gnos.mobile.modem

/**
 * JNI-Wrapper fuer den nativen 2400-bps-QPSK-Modemkern (libgnosmodem.so).
 */
object NativeModem {
    init {
        System.loadLibrary("gnosmodem")
    }

    external fun init(sampleRate: Int): Boolean

    external fun receive(samples: ShortArray, count: Int): Array<ByteArray>

    external fun lastRxLevels(): IntArray

    external fun dcd(): Boolean

    external fun modulate(
        frames: Array<ByteArray>,
        txDelayMs: Int,
        txTailMs: Int,
        fx25: Int,
        amplitude: Int
    ): ShortArray
}
