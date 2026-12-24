package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Codec2Audio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Codec2AudioTest {

    @Test
    fun limitsFor2400Bitrate() {
        assertEquals(1706, Codec2Audio.maxFrames(Codec2Audio.BITRATE_2400))
        assertEquals(272_960, Codec2Audio.maxSamples(Codec2Audio.BITRATE_2400))
        assertEquals(34.12, Codec2Audio.maxDurationSec(Codec2Audio.BITRATE_2400), 0.0001)
        val bytes = Codec2Audio.wrap(ByteArray(6 * 1706))
        assertEquals(Codec2Audio.MAX_UPLOAD_BYTES, bytes.size)
    }

    @Test
    fun headerRoundTripAndDuration() {
        val raw = ByteArray(60) { it.toByte() }
        val wrapped = Codec2Audio.wrap(raw, Codec2Audio.BITRATE_1600)
        val frame = Codec2Audio.parse(wrapped)
        assertNotNull(frame)
        assertEquals(Codec2Audio.BITRATE_1600, frame!!.bitrate)
        assertEquals(raw.toList(), frame.rawBits.toList())
        // 60 Byte bei 8 Byte/40 ms = 7 ganze Frames -> 280 ms
        assertEquals(0.28, Codec2Audio.durationSecForSize(wrapped.size, 1600), 0.001)
    }

    @Test
    fun invalidFormatRejected() {
        assertNull(Codec2Audio.parse(byteArrayOf()))
        assertNull(Codec2Audio.parse("C2".toByteArray()))
        assertNull(Codec2Audio.parse("XX\u0009\u0060".toByteArray()))
        assertNull(Codec2Audio.parse("C2\u0004\u0000".toByteArray()))
        assertTrue(Codec2Audio.parse(Codec2Audio.header(2400)) == null)
    }
}
