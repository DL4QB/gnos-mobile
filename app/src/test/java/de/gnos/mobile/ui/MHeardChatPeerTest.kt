package de.gnos.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MHeardChatPeerTest {

    @Test
    fun anySsidMapsToBaseCall() {
        assertEquals("DL1ABC", chatPeerFromMHeard("DL1ABC-7"))
        assertEquals("DL1ABC", chatPeerFromMHeard("DL1ABC-0"))
        assertEquals("DL1ABC", chatPeerFromMHeard("DL1ABC"))
        assertEquals("DL1ABC", chatPeerFromMHeard(" dl1abc-12 "))
    }
}
