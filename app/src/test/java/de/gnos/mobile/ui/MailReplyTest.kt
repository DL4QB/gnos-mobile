package de.gnos.mobile.ui

import de.gnos.mobile.core.MailItem
import de.gnos.mobile.core.MailState
import de.gnos.mobile.protocol.gnos.packAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailReplyTest {

    @Test
    fun replySubjectAddsPrefixOnce() {
        assertEquals("Re: Testbetreff", replySubject("Testbetreff"))
        assertEquals("Re: Testbetreff", replySubject("Re: Testbetreff"))
        assertEquals("re: Testbetreff", replySubject("re: Testbetreff"))
        assertEquals("AW: Testbetreff", replySubject("AW: Testbetreff"))
        assertEquals("Re:", replySubject("   "))
    }

    @Test
    fun replyBodyQuotesPlainTextWithoutAttachmentData() {
        val packed = packAttachment(
            "Hallo DF4QB\nZweite Zeile\n\n",
            "bild.bin",
            byteArrayOf(1, 2, 3, 4, 5),
        )
        val mail = MailItem(
            id = "m1",
            from = "DL4QB-2",
            to = "DF4QB",
            subject = "Bericht",
            body = packed,
            timeMs = 1_700_000_000_000L,
            state = MailState.RECEIVED,
            read = true,
        )

        val quoted = replyBody(mail)
        assertTrue(quoted.startsWith("\n\nAm "))
        assertTrue(quoted.contains("schrieb DL4QB-2:\n> Hallo DF4QB\n> Zweite Zeile"))
        assertFalse(quoted.contains("GNOS-ATTACHMENT/1"))
    }
}
