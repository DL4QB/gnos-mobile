package de.gnos.mobile.ui

import de.gnos.mobile.core.MailItem
import de.gnos.mobile.core.MailState
import de.gnos.mobile.protocol.gnos.packAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MailForwardTest {
    private fun mail(subject: String = "Hallo", body: String = "Text\nZeile 2"): MailItem =
        MailItem(
            id = "1",
            from = "DL1ABC",
            to = "DL4QB-4",
            subject = subject,
            body = body,
            timeMs = 1_700_000_000_000L,
            state = MailState.RECEIVED,
            read = true,
        )

    @Test
    fun forwardSubjectSetsPrefixOnce() {
        assertEquals("Fwd: Hallo", forwardSubject("Hallo"))
        assertEquals("Fwd: Hallo", forwardSubject("Fwd: Hallo"))
        assertEquals("Wg: Hallo", forwardSubject("Wg: Hallo"))
        assertEquals("Fwd:", forwardSubject("  "))
    }

    @Test
    fun forwardBodyContainsHeaderAndOriginalText() {
        val body = forwardBody(mail())
        assertTrue(body.contains("----- Weitergeleitete Nachricht -----"))
        assertTrue(body.contains("Von: DL1ABC"))
        assertTrue(body.contains("An: DL4QB-4"))
        assertTrue(body.contains("Betreff: Hallo"))
        assertTrue(body.contains("Text\nZeile 2"))
    }

    @Test
    fun forwardBodyKeepsAttachmentSeparate() {
        val packed = packAttachment("Original", "datei.txt", byteArrayOf(1, 2, 3))
        val body = forwardBody(mail(body = packed))
        assertTrue(body.contains("Original"))
        assertTrue(!body.contains("GNOS-ATTACHMENT"))
    }
}
