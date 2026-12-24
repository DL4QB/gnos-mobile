package de.gnos.mobile.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import de.gnos.mobile.protocol.gnos.Codec2Audio
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dekodiert und spielt eine Sprachnachricht (Codec2 2400/1600) ueber
 * AudioTrack ab. Liegt USB-Audio an (Funkgeraet/Digirig), wird bewusst der
 * Telefonlautsprecher gewaehlt, damit kein Ton in den Sender geraet.
 */
class VoicePlayer(context: Context) {
    private val appContext = context.applicationContext
    private val generation = AtomicInteger(0)
    private var track: AudioTrack? = null
    @Volatile
    private var playing = false

    fun toggle(bytes: ByteArray, onState: (Boolean) -> Unit) {
        if (playing) {
            stop(onState)
            return
        }
        val gen = generation.incrementAndGet()
        Thread({
            val decoded = Codec2Voice.decode(bytes).getOrNull()
            if (decoded == null || generation.get() != gen) {
                onState(false)
                return@Thread
            }
            val pcm = decoded.pcm
            if (pcm.isEmpty()) {
                onState(false)
                return@Thread
            }
            val audio = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(Codec2Audio.SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(maxOf(pcm.size * 2, 3200))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            } catch (_: Exception) {
                onState(false)
                return@Thread
            }
            if (audio.state != AudioTrack.STATE_INITIALIZED) {
                try { audio.release() } catch (_: Exception) {}
                onState(false)
                return@Thread
            }
            preferredSpeakerIfUsbAudio()?.let { device ->
                try { audio.setPreferredDevice(device) } catch (_: Exception) {}
            }
            try {
                audio.write(pcm, 0, pcm.size)
                track = audio
                playing = true
                onState(true)
                audio.play()
                val totalMs = pcm.size.toLong() * 1000L / Codec2Audio.SAMPLE_RATE
                val deadline = System.currentTimeMillis() + totalMs + 500L
                while (playing && generation.get() == gen &&
                    audio.playbackHeadPosition < pcm.size && System.currentTimeMillis() < deadline
                ) {
                    Thread.sleep(40)
                }
            } catch (_: Exception) {
                // Abbruch/Fehler: unten sauber freigeben
            } finally {
                val wasCurrent = track === audio
                if (wasCurrent) track = null
                playing = false
                try { audio.stop() } catch (_: Exception) {}
                try { audio.release() } catch (_: Exception) {}
                if (generation.get() == gen) onState(false)
            }
        }, "voice-player").start()
    }

    fun stop(onState: ((Boolean) -> Unit)? = null) {
        generation.incrementAndGet()
        playing = false
        val t = track
        track = null
        if (t != null) {
            try { t.stop() } catch (_: Exception) {}
            try { t.release() } catch (_: Exception) {}
        }
        onState?.invoke(false)
    }

    private fun preferredSpeakerIfUsbAudio(): AudioDeviceInfo? {
        val manager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val outputs = try {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (_: Exception) {
            return null
        }
        val hasUsb = outputs.any {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        if (!hasUsb) return null
        return outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }
}
