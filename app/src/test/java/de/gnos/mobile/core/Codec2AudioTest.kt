package de.gnos.mobile.core

import de.gnos.mobile.audio.VoiceRecordingStatus
import de.gnos.mobile.protocol.gnos.Codec2Audio
import de.gnos.mobile.protocol.gnos.FileReceiver
import de.gnos.mobile.protocol.gnos.FileSender
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Codec2AudioTest {

    @Test
    fun limitsFor3200Bitrate() {
        assertEquals(1279, Codec2Audio.maxFrames(Codec2Audio.BITRATE_3200))
        assertEquals(204_640, Codec2Audio.maxSamples(Codec2Audio.BITRATE_3200))
        assertEquals(25.58, Codec2Audio.maxDurationSec(Codec2Audio.BITRATE_3200), 0.0001)
        val bytes = Codec2Audio.wrap(ByteArray(8 * 1279))
        assertEquals(4 + 8 * 1279, bytes.size)
        assertTrue(bytes.size <= Codec2Audio.MAX_UPLOAD_BYTES)
    }

    @Test
    fun headerRoundTripAndDuration() {
        val raw = ByteArray(80) { it.toByte() }
        val wrapped = Codec2Audio.wrap(raw, Codec2Audio.BITRATE_3200)
        val frame = Codec2Audio.parse(wrapped)
        assertNotNull(frame)
        assertEquals(Codec2Audio.BITRATE_3200, frame!!.bitrate)
        assertEquals(raw.toList(), frame.rawBits.toList())
        // 80 Byte bei 8 Byte/20 ms = 10 Frames -> 200 ms
        assertEquals(0.2, Codec2Audio.durationSecForSize(wrapped.size, 3200), 0.001)
        assertEquals(0.2, Codec2Audio.durationSec(wrapped), 0.001)
    }

    @Test
    fun invalidAndOldModesRejected() {
        assertNull(Codec2Audio.parse(byteArrayOf()))
        assertNull(Codec2Audio.parse("C2".toByteArray()))
        assertNull(Codec2Audio.parse("XX\u0009\u0060".toByteArray()))
        assertNull(Codec2Audio.parse("C2\u0004\u0000".toByteArray()))
        assertTrue(Codec2Audio.parse(Codec2Audio.header(3200)) == null)
        assertNull(Codec2Audio.parse(Codec2Audio.header(2400) + ByteArray(8)))
        assertNull(Codec2Audio.parse(Codec2Audio.header(1600) + ByteArray(8)))
        assertEquals(-1.0, Codec2Audio.durationSecForSize(100, 2400), 0.0)
    }

    @Test
    fun chatVoiceLimitsAndFilenameValidation() {
        assertEquals(15.0, Codec2Audio.CHAT_MAX_DURATION_SEC, 0.0001)
        assertEquals(750, Codec2Audio.maxFramesForDuration(15.0))
        assertEquals(120_000, Codec2Audio.maxSamplesForDuration(15.0))
        assertEquals(6004, Codec2Audio.maxBytesForDuration(15.0))

        assertTrue(Codec2Audio.isVoiceFileName("voice-123.c2"))
        assertTrue(Codec2Audio.isVoiceFileName("VOICE-123.C2"))
        assertFalse(Codec2Audio.isVoiceFileName("voice-123.bin"))
        assertFalse(Codec2Audio.isVoiceFileName(".c2"))
        assertFalse(Codec2Audio.isVoiceFileName(""))

        val valid15s = Codec2Audio.wrap(ByteArray(8 * 750))
        assertEquals(6004, valid15s.size)
        assertEquals(15.0, Codec2Audio.durationSec(valid15s), 0.0001)
        assertTrue(Codec2Audio.isChatVoice("voice-1.c2", valid15s))
        assertFalse(Codec2Audio.isChatVoice("voice-1.bin", valid15s))

        val tooLong = Codec2Audio.wrap(ByteArray(8 * 751))
        assertFalse(Codec2Audio.isChatVoice("voice-2.c2", tooLong))
        assertFalse(Codec2Audio.isChatVoice("voice-3.c2", byteArrayOf(1, 2, 3, 4, 5)))
        // Unvollstaendige Frames und ein Byte ueber der 15-s-Grenze sind ungueltig
        assertFalse(Codec2Audio.isChatVoice("voice-4.c2", valid15s + byteArrayOf(0)))
        assertFalse(Codec2Audio.isChatVoice("voice-5.c2", Codec2Audio.wrap(ByteArray(8 * 749 + 1))))
    }

    @Test
    fun voiceRecordingStatusRespectsMediaAndChatLimits() {
        val mediaStatus = VoiceRecordingStatus()
        assertEquals(204_640, mediaStatus.maxSamples)
        assertEquals(Codec2Audio.MAX_UPLOAD_BYTES - Codec2Audio.HEADER_BYTES, mediaStatus.remainingBytes)
        assertEquals(25.58, mediaStatus.remainingSec, 0.0001)

        val chatStatus = VoiceRecordingStatus(
            active = true,
            samples = 0,
            maxSamples = Codec2Audio.maxSamplesForDuration(Codec2Audio.CHAT_MAX_DURATION_SEC),
            maxBytes = Codec2Audio.maxBytesForDuration(Codec2Audio.CHAT_MAX_DURATION_SEC),
        )
        assertEquals(120_000, chatStatus.maxSamples)
        assertEquals(6000, chatStatus.remainingBytes)
        assertEquals(15.0, chatStatus.remainingSec, 0.0001)
    }

    @Test
    fun fileSenderReceiverRoundtripPreservesC2VoiceHeader() {
        val raw = ByteArray(8 * 25) { (it * 7).toByte() }
        val voiceBytes = Codec2Audio.wrap(raw, Codec2Audio.BITRATE_3200)
        val sender = FileSender(voiceBytes, "voice-1700000000000.c2", transferId = "1234abcd")
        var received: FileReceiver.ReceivedFile? = null
        val receiver = FileReceiver(send = {})
        receiver.onFinished = { received = it }

        receiver.start(sender.startLine().substringAfter("FILE "))
        for (seq in 0 until sender.totalChunks) {
            receiver.data(sender.dataLine(seq).substringAfter("FDATA "))
        }
        receiver.end(sender.endLine().substringAfter("FEND "))

        val got = received!!
        assertEquals("voice-1700000000000.c2", got.filename)
        assertArrayEquals(voiceBytes, got.data)
        assertTrue(Codec2Audio.isChatVoice(got.filename, got.data))
    }
}
