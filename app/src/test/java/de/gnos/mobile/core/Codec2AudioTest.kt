package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Codec2Audio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Codec2AudioTest {

    @Test
    fun limitsFor3200Bitrate() {
        assertEquals(1279, Codec2Audio.maxFrames(Codec2Audio.BITRATE_3200))
        assertEquals(204_640, Codec2Audio.maxSamples(Codec2Audio.BITRATE_3200))
        assertEquals(25.58, Codec2Audio.maxDurationSec(Codec2Audio.BITRATE_3200), 0.0001)
        val bytes = Codec2Audio.wrap(ByteArray(8 * 1279))
        assertEquals(4 + 8 * 1279, bytes.size)
        assertTrue(bytes.size <= Codec2Audio.MAX_UPLOAD_BYTES)
    }

    @Test
    fun headerRoundTripAndDuration() {
        val raw = ByteArray(80) { it.toByte() }
        val wrapped = Codec2Audio.wrap(raw, Codec2Audio.BITRATE_3200)
        val frame = Codec2Audio.parse(wrapped)
        assertNotNull(frame)
        assertEquals(Codec2Audio.BITRATE_3200, frame!!.bitrate)
        assertEquals(raw.toList(), frame.rawBits.toList())
        // 80 Byte bei 8 Byte/20 ms = 10 Frames -> 200 ms
        assertEquals(0.2, Codec2Audio.durationSecForSize(wrapped.size, 3200), 0.001)
        assertEquals(0.2, Codec2Audio.durationSec(wrapped), 0.001)
    }

    @Test
    fun invalidAndOldModesRejected() {
        assertNull(Codec2Audio.parse(byteArrayOf()))
        assertNull(Codec2Audio.parse("C2".toByteArray()))
        assertNull(Codec2Audio.parse("XX\u0009\u0060".toByteArray()))
        assertNull(Codec2Audio.parse("C2\u0004\u0000".toByteArray()))
        assertTrue(Codec2Audio.parse(Codec2Audio.header(3200)) == null)
        assertNull(Codec2Audio.parse(Codec2Audio.header(2400) + ByteArray(8)))
        assertNull(Codec2Audio.parse(Codec2Audio.header(1600) + ByteArray(8)))
        assertEquals(-1.0, Codec2Audio.durationSecForSize(100, 2400), 0.0)
    }
}
