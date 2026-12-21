package de.gnos.mobile.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CivSelectionTest {

    private fun cp210x(serial: String?, name: String) =
        CivCandidate(0x10C4, 0xEA60, serial, name)

    private fun icom705(name: String) =
        CivCandidate(0x0C26, 0x0036, serialNumber = null, deviceName = name)

    @Test
    fun ic7100WaehltAnschlussANichtB() {
        val a = cp210x("IC-7100 03001576 A", "/dev/bus/usb/001/002")
        val b = cp210x("IC-7100 03001576 B", "/dev/bus/usb/001/003")

        val selection = selectCivPort(CivDevice.IC7100, listOf(b, a))

        assertEquals(a, selection?.candidate)
        assertEquals(0, selection?.portIndex)
    }

    @Test
    fun ic7100IgnoriertFremdeGeraete() {
        val fremd = CivCandidate(0x1234, 0x0001, "irgendwas A", "/dev/bus/usb/001/001")
        val a = cp210x("IC-7100 03001576 A", "/dev/bus/usb/001/002")

        val selection = selectCivPort(CivDevice.IC7100, listOf(fremd, a))

        assertEquals(a, selection?.candidate)
    }

    @Test
    fun ic7100OhneSeriennummerWaehltErstenKandidaten() {
        // Seriennummer nicht lesbar -> kann A/B nicht unterscheiden, nimmt den ersten.
        val erster = cp210x(null, "/dev/bus/usb/001/002")
        val zweiter = cp210x(null, "/dev/bus/usb/001/003")

        val selection = selectCivPort(CivDevice.IC7100, listOf(zweiter, erster))

        assertEquals(erster, selection?.candidate)
    }

    @Test
    fun ic9700WaehltAnschlussAUndErkenntAuchUnterstrichB() {
        val a = cp210x("IC-9700_13004780_A", "/dev/bus/usb/001/010")
        val b = cp210x("IC-9700_13004780_B", "/dev/bus/usb/001/011")
        val selection = selectCivPort(CivDevice.IC9700, listOf(b, a))
        assertEquals(a, selection?.candidate)
        assertTrue(CivDevice.IC9700.matches(cp210x(null, "/dev/1")))
        assertTrue(CivPtt.isSecondPort("IC-9700_13004780_B"))
        assertFalse(CivPtt.isSecondPort("IC-9700_13004780_A"))
    }

    @Test
    fun ic7300WaehltDenEinenCp210x() {
        val cp = cp210x(null, "/dev/bus/usb/001/002")

        val selection = selectCivPort(CivDevice.IC7300, listOf(cp))

        assertEquals(cp, selection?.candidate)
    }

    @Test
    fun ic705WaehltIcomCdcPort0UndIgnoriertCp210x() {
        val cp = cp210x(null, "/dev/bus/usb/001/002")
        val icom = icom705("/dev/bus/usb/001/003")

        val selection = selectCivPort(CivDevice.IC705, listOf(cp, icom))

        assertEquals(icom, selection?.candidate)
        assertEquals(0, selection?.portIndex)
    }

    @Test
    fun ic705OhneIcomGeraetLiefertNull() {
        val cp = cp210x(null, "/dev/bus/usb/001/002")

        assertNull(selectCivPort(CivDevice.IC705, listOf(cp)))
    }

    @Test
    fun matchesPrueftHerstellerUndProdukt() {
        assertTrue(CivDevice.IC7100.matches(cp210x(null, "/dev/1")))
        assertTrue(CivDevice.IC7300.matches(cp210x(null, "/dev/1")))
        assertTrue(CivDevice.IC705.matches(icom705("/dev/1")))

        assertFalse(CivDevice.IC705.matches(cp210x(null, "/dev/1")))
        assertFalse(CivDevice.IC7100.matches(icom705("/dev/1")))
        assertFalse(CivDevice.IC705.matches(CivCandidate(0x0C26, 0x0001, null, "/dev/1")))
    }
}
