package de.gnos.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceTypeTest {

    @Test
    fun isRadioGiltFuerAlleFunkschnittstellen() {
        assertTrue(InterfaceType.DIGIRIG.isRadio())
        assertTrue(InterfaceType.IC7100.isRadio())
        assertTrue(InterfaceType.IC7300.isRadio())
        assertTrue(InterfaceType.IC705.isRadio())
        assertTrue(InterfaceType.IC9700.isRadio())
        assertTrue(InterfaceType.YAESU991A.isRadio())
        assertFalse(InterfaceType.HAMNET.isRadio())
    }

    @Test
    fun usesCivNurBeiIcomGeraeten() {
        assertFalse(InterfaceType.DIGIRIG.usesCiv())
        assertTrue(InterfaceType.IC7100.usesCiv())
        assertTrue(InterfaceType.IC7300.usesCiv())
        assertTrue(InterfaceType.IC705.usesCiv())
        assertTrue(InterfaceType.IC9700.usesCiv())
        assertFalse(InterfaceType.YAESU991A.usesCiv())
        assertFalse(InterfaceType.HAMNET.usesCiv())
    }

    @Test
    fun vorgabeAdressenJeGeraet() {
        assertEquals(0x88, InterfaceType.IC7100.defaultCivAddress())
        assertEquals(0x94, InterfaceType.IC7300.defaultCivAddress())
        assertEquals(0xA4, InterfaceType.IC705.defaultCivAddress())
        assertEquals(0xA2, InterfaceType.IC9700.defaultCivAddress())
        // Digirig und HAMNET haben kein CI-V, Fallback bleibt 0x88
        assertEquals(0x88, InterfaceType.DIGIRIG.defaultCivAddress())
        assertEquals(0x88, InterfaceType.HAMNET.defaultCivAddress())
    }

    @Test
    fun yaesu991aCatUndSeriellePtt() {
        assertTrue(InterfaceType.YAESU991A.usesYaesuCat())
        assertTrue(InterfaceType.YAESU991A.usesSerialPtt())
        assertEquals(4800, InterfaceType.YAESU991A.defaultSerialBaud())
        assertEquals(19200, InterfaceType.IC9700.defaultSerialBaud())
        assertTrue(InterfaceType.IC7100.usesSerialPtt())
        assertTrue(InterfaceType.IC9700.usesSerialPtt())
        assertFalse(InterfaceType.DIGIRIG.usesSerialPtt())
    }
}
