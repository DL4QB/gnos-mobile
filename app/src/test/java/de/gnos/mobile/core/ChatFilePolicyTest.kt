package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Codec2Audio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFilePolicyTest {
    @Test
    fun limitIsTenKilobytesAndTextExtensionsAllowed() {
        assertEquals(10 * 1024, MAX_CHAT_FILE_BYTES)
        assertTrue(isAllowedChatFile("notiz.txt", "Hallo Reinhard\n".toByteArray()))
        assertTrue(isAllowedChatFile("liste.CSV", "a;b\n1;2\n".toByteArray()))
        assertTrue(isAllowedChatFile("daten.json", "{\"a\":1}".toByteArray()))
        assertTrue(isAllowedChatFile("text.md", "# Titel\n".toByteArray()))
        assertFalse(isAllowedChatFile("bild.bin", "abc".toByteArray()))
        assertFalse(isAllowedChatFile("notiz.txt", "abc\u0000def".toByteArray()))
        assertFalse(isAllowedChatFile("notiz.txt", byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
        assertFalse(isAllowedChatFile("leer.txt", ByteArray(0)))
        assertFalse(isAllowedChatFile("gross.txt", ByteArray(MAX_CHAT_FILE_BYTES + 1) { 'x'.code.toByte() }))
    }

    @Test
    fun validVoiceIsExceptionInvalidVoiceRejected() {
        val voice = Codec2Audio.wrap(ByteArray(8 * 10) { it.toByte() })
        assertTrue(isAllowedChatFile("voice-123.c2", voice))
        assertFalse(isAllowedChatFile("voice-123.c2", byteArrayOf(1, 2, 3)))
        assertFalse(isAllowedChatFile("voice-123.bin", voice))
        val tooLong = Codec2Audio.wrap(ByteArray(8 * 751))
        assertFalse(isAllowedChatFile("voice-124.c2", tooLong))
        assertNull(chatFileRejectReason("voice-123.c2", voice))
        assertEquals("Nur Textdateien (max. 10 kB) sind im Chat erlaubt",
            chatFileRejectReason("bild.bin", "abc".toByteArray()))
    }
}
