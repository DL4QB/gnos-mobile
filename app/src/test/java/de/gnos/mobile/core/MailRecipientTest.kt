package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.isEmailAddress
import de.gnos.mobile.protocol.gnos.normalizeMailRecipient
import de.gnos.mobile.protocol.gnos.validMailRecipient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailRecipientTest {

    @Test
    fun internetAddressesAndDarcShorthand() {
        assertEquals("dl4qb@darc.de", normalizeMailRecipient("dl4qb@darc.de"))
        assertEquals("dl4qb@darc.de", normalizeMailRecipient(" DL4QB@DARC "))
        assertEquals("dl4qb@darc.de", normalizeMailRecipient("DL4QB@DARC.DE"))
        assertEquals("dl4qb@example.org", normalizeMailRecipient("DL4QB@example.org"))
        assertTrue(validMailRecipient("dl4qb@darc.de"))
        assertTrue(validMailRecipient("DL4QB@DARC"))
        assertTrue(validMailRecipient("dl4qb@example.org"))
        assertTrue(isEmailAddress("first.last@sub.example.org"))
    }

    @Test
    fun callsignsAndInvalidAddresses() {
        assertEquals("DL4QB-2", normalizeMailRecipient(" dl4qb-2 "))
        assertTrue(validMailRecipient("DL4QB"))
        assertTrue(validMailRecipient("DF4QB-5"))
        assertFalse(validMailRecipient("dl4qb@"))
        assertFalse(validMailRecipient("@darc.de"))
        assertEquals("dl4qb@darc.de", normalizeMailRecipient("dl4qb@darc"))
        assertTrue(validMailRecipient("dl4qb@darc"))
        assertFalse(isEmailAddress("dl4qb@darc"))
        assertFalse(validMailRecipient("dl4qb @darc.de"))
        assertFalse(validMailRecipient("dl4qb@localhost"))
        assertFalse(validMailRecipient("dl4qb@@darc.de"))
        assertFalse(validMailRecipient("dl4qb@darc..de"))
        assertFalse(validMailRecipient("dl4qb@darc.d"))
        assertFalse(isEmailAddress("dl4qb@darc.de\nX: y"))
    }
}
