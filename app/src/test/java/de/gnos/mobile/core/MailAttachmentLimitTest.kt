package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.ATTACHMENT_END
import de.gnos.mobile.protocol.gnos.ATTACHMENT_MARKER
import de.gnos.mobile.protocol.gnos.b85encode
import de.gnos.mobile.protocol.gnos.packAttachment
import de.gnos.mobile.protocol.gnos.unpackAttachment
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MailAttachmentLimitTest {
    @Test
    fun binaryAttachmentAtLimitRoundTrips() {
        val data = ByteArray(10_000) { it.toByte() }
        val packed = packAttachment("Nachricht", "daten.bin", data)
        val (body, attachment) = unpackAttachment(packed)

        assertEquals("Nachricht", body)
        requireNotNull(attachment)
        assertEquals("daten.bin", attachment.name)
        assertEquals(10_000, attachment.size)
        assertArrayEquals(data, attachment.data)
    }

    @Test
    fun attachmentAboveLimitIsRejectedWhenPacking() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            packAttachment("Nachricht", "daten.bin", ByteArray(10_001))
        }
        assertEquals("Attachment exceeds 10 kB (10,000 bytes).", error.message)
    }

    @Test
    fun attachmentAboveLimitIsRejectedWhenUnpacking() {
        val data = ByteArray(10_001) { it.toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val body = "Nachricht" + ATTACHMENT_MARKER +
            "{\"name\": \"daten.bin\", \"size\": 10001, \"sha256\": \"$sha\"}\n" +
            b85encode(data).chunked(100).joinToString("\n") + ATTACHMENT_END

        val (text, attachment) = unpackAttachment(body)
        assertEquals(body, text)
        assertNull(attachment)
    }
}
