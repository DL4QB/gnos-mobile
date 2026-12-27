package de.gnos.mobile.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import de.gnos.mobile.core.AppLog
import de.gnos.mobile.protocol.gnos.Codec2Audio
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dekodiert und spielt eine Sprachnachricht (Codec2 3200) ueber
 * AudioTrack (Stream-Modus) ab. Liegt USB-Audio an (Funkgeraet/Digirig),
 * wird bewusst der Telefonlautsprecher gewaehlt, damit kein Ton in den
 * Sender geraet.
 */
class VoicePlayer(context: Context) {
    private val appContext = context.applicationContext
    private val generation = AtomicInteger(0)
    private val lock = Any()
    private var track: AudioTrack? = null
    @Volatile
    private var playing = false

    fun toggle(
        bytes: ByteArray,
        onState: (Boolean) -> Unit,
        onError: (String) -> Unit = {},
    ) {
        if (playing) {
            stop(onState)
            return
        }
        val gen = generation.incrementAndGet()
        Thread({
            val decoded = try {
                Codec2Voice.decode(bytes).getOrNull()
            } catch (_: Throwable) {
                null
            }
            if (generation.get() != gen) return@Thread
            if (decoded == null) {
                AppLog.warn("VoicePlayer", "Sprachnachricht konnte nicht dekodiert werden")
                onError("Sprachnachricht kann nicht dekodiert werden")
                if (generation.get() == gen) onState(false)
                return@Thread
            }
            val pcm = decoded.pcm
            if (pcm.isEmpty()) {
                onError("Sprachnachricht ist leer")
                if (generation.get() == gen) onState(false)
                return@Thread
            }
            val minBuf = try {
                AudioTrack.getMinBufferSize(
                    Codec2Audio.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            } catch (_: Exception) {
                -1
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
                    .setBufferSizeInBytes(maxOf(minBuf * 2, 3200))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                AppLog.warn("VoicePlayer", "AudioTrack nicht verfuegbar: ${e.message}")
                onError("Wiedergabe nicht möglich")
                if (generation.get() == gen) onState(false)
                return@Thread
            }
            if (audio.state != AudioTrack.STATE_INITIALIZED) {
                AppLog.warn("VoicePlayer", "AudioTrack nicht initialisiert (state=${audio.state})")
                try { audio.release() } catch (_: Exception) {}
                onError("Wiedergabe nicht möglich")
                if (generation.get() == gen) onState(false)
                return@Thread
            }
            preferredSpeakerIfUsbAudio()?.let { device ->
                try { audio.setPreferredDevice(device) } catch (_: Exception) {}
            }
            // Zwischen Vorbereitung und Start kann stop()/toggle() dazwischenkommen.
            synchronized(lock) {
                if (generation.get() != gen) {
                    try { audio.release() } catch (_: Exception) {}
                    return@Thread
                }
                track = audio
                playing = true
            }
            try {
                onState(true)
                audio.play()
                var offset = 0
                while (offset < pcm.size && generation.get() == gen) {
                    val count = minOf(1600, pcm.size - offset)
                    val written = audio.write(
                        pcm, offset, count, AudioTrack.WRITE_BLOCKING,
                    )
                    if (written <= 0) break
                    offset += written
                }
                // Rest im Puffer ausspielen lassen (hoechstens etwa die Puffergroesse)
                if (offset >= pcm.size && generation.get() == gen) {
                    val remaining = maxOf(0, pcm.size - audio.playbackHeadPosition)
                    val end = System.currentTimeMillis() + remaining * 1000L / Codec2Audio.SAMPLE_RATE + 150L
                    while (generation.get() == gen && System.currentTimeMillis() < end) {
                        Thread.sleep(30)
                    }
                }
            } catch (e: Exception) {
                AppLog.warn("VoicePlayer", "Wiedergabe abgebrochen: ${e.message}")
                if (generation.get() == gen) onError("Wiedergabe fehlgeschlagen")
            } finally {
                synchronized(lock) {
                    if (track === audio) {
                        track = null
                        playing = false
                    }
                }
                try { audio.stop() } catch (_: Exception) {}
                try { audio.release() } catch (_: Exception) {}
                if (generation.get() == gen) onState(false)
            }
        }, "voice-player").start()
    }

    fun stop(onState: ((Boolean) -> Unit)? = null) {
        generation.incrementAndGet()
        val t = synchronized(lock) {
            playing = false
            val cur = track
            track = null
            cur
        }
        if (t != null) {
            try { t.stop() } catch (_: Exception) {}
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
