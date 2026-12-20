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
        assertFalse(InterfaceType.HAMNET.isRadio())
    }

    @Test
    fun usesCivNurBeiIcomGeraeten() {
        assertFalse(InterfaceType.DIGIRIG.usesCiv())
        assertTrue(InterfaceType.IC7100.usesCiv())
        assertTrue(InterfaceType.IC7300.usesCiv())
        assertTrue(InterfaceType.IC705.usesCiv())
        assertFalse(InterfaceType.HAMNET.usesCiv())
    }

    @Test
    fun vorgabeAdressenJeGeraet() {
        assertEquals(0x88, InterfaceType.IC7100.defaultCivAddress())
        assertEquals(0x94, InterfaceType.IC7300.defaultCivAddress())
        assertEquals(0xA4, InterfaceType.IC705.defaultCivAddress())
        // Digirig und HAMNET haben kein CI-V, Fallback bleibt 0x88
        assertEquals(0x88, InterfaceType.DIGIRIG.defaultCivAddress())
        assertEquals(0x88, InterfaceType.HAMNET.defaultCivAddress())
    }
}
