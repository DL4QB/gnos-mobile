package de.gnos.mobile.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcomMenuTest {
    @Test
    fun modelleHabenIhreEigenenMenuepunkte() {
        val ic705 = IcomMenu.specFor(CivDevice.IC705)
        assertEquals(CivMenuAddress(0x01, 0x19), ic705.dataMod)
        assertEquals(CivMenuAddress(0x01, 0x25), ic705.usbSend)
        assertEquals(setOf(1, 2), ic705.dataUsbValues)
        assertEquals(1, ic705.dataSetValue)
        assertEquals(3, ic705.usbSendSetValue)

        val ic9700 = IcomMenu.specFor(CivDevice.IC9700)
        assertEquals(CivMenuAddress(0x01, 0x16), ic9700.dataMod)
        assertEquals(CivMenuAddress(0x01, 0x20), ic9700.usbSend)
        assertEquals(setOf(3, 4), ic9700.dataUsbValues)
        assertEquals(3, ic9700.dataSetValue)
        assertEquals(3, ic9700.usbSendSetValue)

        val ic7100 = IcomMenu.specFor(CivDevice.IC7100)
        assertEquals(CivMenuAddress(0x00, 0x91), ic7100.dataMod)
        assertNull(ic7100.usbSend)
        assertEquals(setOf(3), ic7100.dataUsbValues)

        val ic7300 = IcomMenu.specFor(CivDevice.IC7300)
        assertEquals(CivMenuAddress(0x00, 0x67), ic7300.dataMod)
        assertEquals(CivMenuAddress(0x00, 0x78), ic7300.usbSend)
        assertEquals(setOf(3, 4), ic7300.dataUsbValues)
        assertEquals(1, ic7300.usbSendSetValue)
    }

    @Test
    fun bautLeseUndSchreibRahmen() {
        val item = CivMenuAddress(0x01, 0x19)
        assertArrayEquals(
            b(
                0xFE, 0xFE, 0xA4, 0xE0,
                0x1A, 0x05, 0x01, 0x19, 0xFD,
            ),
            IcomMenu.buildReadFrame(0xA4, item),
        )
        assertArrayEquals(
            b(
                0xFE, 0xFE, 0xA4, 0xE0,
                0x1A, 0x05, 0x01, 0x19, 0x01, 0xFD,
            ),
            IcomMenu.buildWriteFrame(0xA4, item, 1),
        )
    }

    @Test
    fun liestWertAusAntwortMitFremdenRahmen() {
        val item = CivMenuAddress(0x01, 0x25)
        val data = b(
            0xFE, 0xFE, 0xE0, 0xA4,
            0x03, 0x00, 0x00, 0x14, 0x95, 0x00, 0xFD,
            0xFE, 0xFE, 0xE0, 0xA4,
            0x1A, 0x05, 0x01, 0x25, 0x03, 0xFD,
        )
        assertEquals(3, IcomMenu.parseReply(data, 0xA4, item))
    }

    @Test
    fun ignoriertEchoFalscheAdresseUndUnvollstaendigeRahmen() {
        val item = CivMenuAddress(0x01, 0x25)
        // Echo des eigenen Schreibbefehls (Adresse zuerst, nicht E0)
        val echo = b(
            0xFE, 0xFE, 0xA4, 0xE0,
            0x1A, 0x05, 0x01, 0x25, 0x01, 0xFD,
        )
        assertNull(IcomMenu.parseReply(echo, 0xA4, item))

        val wrongAddress = b(
            0xFE, 0xFE, 0xE0, 0xA2,
            0x1A, 0x05, 0x01, 0x25, 0x01, 0xFD,
        )
        assertNull(IcomMenu.parseReply(wrongAddress, 0xA4, item))

        val incomplete = b(
            0xFE, 0xFE, 0xE0, 0xA4,
            0x1A, 0x05, 0x01, 0x25, 0x01,
        )
        assertNull(IcomMenu.parseReply(incomplete, 0xA4, item))
    }

    @Test
    fun bewertetMenueZustand() {
        val spec705 = IcomMenu.specFor(CivDevice.IC705)
        val good = IcomMenuStatus(spec = spec705, address = 0xA4, dataMod = 1, usbSend = 3)
        assertTrue(good.dataModOk)
        assertTrue(good.usbSendOk)
        assertFalse(good.needsFix)

        val wrong = IcomMenuStatus(spec = spec705, address = 0xA4, dataMod = 0, usbSend = 0)
        assertFalse(wrong.dataModOk)
        assertFalse(wrong.usbSendOk)
        assertTrue(wrong.needsFix)

        val micUsb = IcomMenuStatus(spec = spec705, address = 0xA4, dataMod = 2, usbSend = 1)
        assertTrue(micUsb.dataModOk)
        assertTrue(micUsb.usbSendOk)
    }

    @Test
    fun ic7100HatKeinenUsbSendMenuepunkt() {
        val spec = IcomMenu.specFor(CivDevice.IC7100)
        val ok = IcomMenuStatus(spec = spec, address = 0x88, dataMod = 3, usbSend = null)
        assertTrue(ok.dataModOk)
        assertTrue(ok.usbSendOk)
        assertFalse(ok.needsFix)
        val wrong = IcomMenuStatus(spec = spec, address = 0x88, dataMod = 1, usbSend = null)
        assertFalse(wrong.dataModOk)
        assertTrue(wrong.needsFix)
        assertEquals("kein USB SEND", IcomMenu.usbSendLabel(spec, null))
    }

    @Test
    fun beschriftetUsbSendWerte() {
        val spec705 = IcomMenu.specFor(CivDevice.IC705)
        assertEquals("OFF", IcomMenu.usbSendLabel(spec705, 0))
        assertEquals("USB (A) DTR", IcomMenu.usbSendLabel(spec705, 1))
        assertEquals("USB (B) DTR", IcomMenu.usbSendLabel(spec705, 3))

        val spec7300 = IcomMenu.specFor(CivDevice.IC7300)
        assertEquals("OFF", IcomMenu.usbSendLabel(spec7300, 0))
        assertEquals("DTR", IcomMenu.usbSendLabel(spec7300, 1))
        assertEquals("RTS", IcomMenu.usbSendLabel(spec7300, 2))
    }
}

private fun b(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }
