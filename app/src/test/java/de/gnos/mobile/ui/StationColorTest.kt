package de.gnos.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StationColorTest {

    @Test
    fun indexMatchesGnosNgStationColorClass() {
        // Werte wie stationColorClass() in gnos-ng (FNV-1a, Modulo 10)
        assertEquals(4, stationColorIndex("DL4QB-2"))
        assertEquals(4, stationColorIndex("dl4qb"))
        assertEquals(9, stationColorIndex("DL0ABC-2"))
        assertEquals(7, stationColorIndex("DF1XYZ"))
        assertEquals(3, stationColorIndex("DL1XYZ"))
        assertEquals(6, stationColorIndex("DL0XYZ-5"))
    }

    @Test
    fun ssidIsIgnoredAndEmptyCallHasNoColor() {
        assertEquals(stationColorIndex("DL4QB-2"), stationColorIndex("DL4QB"))
        assertNull(stationColorIndex(""))
        assertNull(stationColorIndex("  "))
        assertNull(stationColor(""))
        assertEquals(stationColor("DL4QB-2"), stationColor("DL4QB"))
        assertNotNull(stationColor("DL0ABC-2"))
    }

    @Test
    fun differentCallsUseDifferentColors() {
        val colors = listOf("DL0ABC-2", "DF1XYZ", "DL1XYZ", "DL0XYZ-5", "DM2HEY").map { stationColor(it) }
        assertTrue(colors.all { it != null })
        assertNotEquals(colors[0], colors[1])
        assertNotEquals(colors[1], colors[2])
    }
}
