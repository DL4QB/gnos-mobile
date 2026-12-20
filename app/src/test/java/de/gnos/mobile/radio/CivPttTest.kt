package de.gnos.mobile.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class CivPttTest {

    @Test
    fun pttEinRahmenStandardAdresse() {
        val frame = CivPtt.buildCivPttFrame(civAddress = 0x88, tx = true)
        val expected = byteArrayOf(
            0xFE.toByte(), 0xFE.toByte(), 0x88.toByte(), 0xE0.toByte(),
            0x1C, 0x00, 0x01, 0xFD.toByte()
        )
        assertArrayEquals(expected, frame)
    }

    @Test
    fun pttAusRahmenStandardAdresse() {
        val frame = CivPtt.buildCivPttFrame(civAddress = 0x88, tx = false)
        val expected = byteArrayOf(
            0xFE.toByte(), 0xFE.toByte(), 0x88.toByte(), 0xE0.toByte(),
            0x1C, 0x00, 0x00, 0xFD.toByte()
        )
        assertArrayEquals(expected, frame)
    }

    @Test
    fun pttRahmenBenutzerdefinierteAdresse() {
        val frame = CivPtt.buildCivPttFrame(civAddress = 0x94, tx = true)
        val expected = byteArrayOf(
            0xFE.toByte(), 0xFE.toByte(), 0x94.toByte(), 0xE0.toByte(),
            0x1C, 0x00, 0x01, 0xFD.toByte()
        )
        assertArrayEquals(expected, frame)
    }

    @Test
    fun rechterKanalIstKopieDesLinken() {
        val mono = shortArrayOf(100, -200, 32767, -32768)
        val stereo = CivPtt.interleaveCopy(mono)
        val expected = shortArrayOf(100, 100, -200, -200, 32767, 32767, -32768, -32768)
        assertArrayEquals(expected, stereo)
    }

    @Test
    fun nurDerAnschlussBWirdUebergangen() {
        assertTrue(CivPtt.isSecondPort("IC-7100 03001576 B"))
        assertFalse(CivPtt.isSecondPort("IC-7100 03001576 A"))
        assertFalse(CivPtt.isSecondPort("0001"))
        assertFalse(CivPtt.isSecondPort(null))
    }
}
