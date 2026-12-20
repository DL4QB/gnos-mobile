package de.gnos.mobile.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TonePttTest {

    @Test
    fun tonerzeugung2000Hz80ProzentBei48kHz() {
        val tone = TonePtt.generateTone(
            sampleCount = 48,
            sampleRate = 48000,
            freqHz = 2000,
            amplitudePercent = 80
        )

        assertEquals(48, tone.size)
        val expectedPeak = (Short.MAX_VALUE * 0.80).toInt() // 26213

        // Periode bei 2000 Hz / 48000 Hz ist 24 Samples
        assertEquals(0, tone[0].toInt())
        assertTrue(abs(tone[6].toInt() - expectedPeak) <= 1)
        assertTrue(abs(tone[12].toInt()) <= 1)
        assertTrue(abs(tone[18].toInt() + expectedPeak) <= 1)
        assertTrue(tone.all { abs(it.toInt()) <= expectedPeak + 1 })
    }

    @Test
    fun stereoVerschachtelungLinksModemRechtsTon() {
        val left = shortArrayOf(11, 22, 33, 44)
        val right = shortArrayOf(-11, -22, -33, -44)

        val stereo = TonePtt.interleaveStereo(left, right)

        assertArrayEquals(shortArrayOf(11, -11, 22, -22, 33, -33, 44, -44), stereo)
    }

    @Test
    fun tonePttBautStereoPufferMitModemLinksUndTonRechts() {
        val ptt = TonePtt(sampleRate = 48000, toneFreqHz = 2000, amplitudePercent = 80)
        val mono = ShortArray(24) { (it * 100).toShort() }

        val stereo = ptt.buildStereoSamples(mono)

        assertEquals(48, stereo.size)
        for (i in mono.indices) {
            assertEquals(mono[i], stereo[2 * i])
        }
        // Rechter Kanal am Viertelpunkt (Index 6 -> stereo[13]) hat positiven Spitzenwert
        assertTrue(stereo[13] > 26000)
    }
}
