package de.gnos.mobile.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MessageToneTest {

    @Test
    fun eachMessageKindUsesItsOwnNotePattern() {
        val patterns = MessageTone.entries.map { MessageTones.pattern(it) }
        for (i in patterns.indices) {
            assertTrue(patterns[i].isNotEmpty())
            for (j in i + 1 until patterns.size) {
                assertNotEquals(patterns[i], patterns[j])
            }
        }
    }

    @Test
    fun samplesAreShortBoundedAndStartAndEndQuiet() {
        for (kind in MessageTone.entries) {
            val samples = MessageTones.samples(kind)
            val durationMs = samples.size * 1000 / MessageTones.SAMPLE_RATE
            assertTrue("$kind zu lang: $durationMs ms", durationMs in 100..600)
            val peak = samples.maxOf { abs(it.toInt()) }
            assertTrue("$kind unhoerbar: peak=$peak", peak > 3000)
            assertTrue("$kind zu laut: peak=$peak", peak <= (0.35 * Short.MAX_VALUE).toInt())
            assertTrue(abs(samples.first().toInt()) < 100)
            assertTrue(abs(samples.last().toInt()) < 100)
        }
    }

    @Test
    fun sameKindAlwaysProducesSameSamples() {
        assertArrayEquals(MessageTones.samples(MessageTone.CHAT), MessageTones.samples(MessageTone.CHAT))
        assertFalse(MessageTones.samples(MessageTone.CHAT).contentEquals(MessageTones.samples(MessageTone.MAIL)))
    }
}
