package de.gnos.mobile.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

/** Art des eingehenden Ereignisses fuer den kurzen Hinweiston. */
enum class MessageTone { CHAT, BROADCAST, CONVERS, MAIL }

internal data class ToneNote(val frequencyHz: Double, val durationMs: Int)

/** Erzeugt die kurzen, weichen Tonfolgen als PCM-Daten (ohne Android-Abhaengigkeit). */
internal object MessageTones {
    const val SAMPLE_RATE = 44100
    private const val GAP_MS = 24
    private const val FADE_MS = 8
    private const val AMPLITUDE = 0.28
    private const val HARMONIC = 0.16

    // Bewusst kurz und weich: Chat zwei aufsteigende Toene, Rundruf ein
    // doppelter mittlerer Ton, Convers drei abwechselnde Toene, Post zwei
    // absteigende Toene.
    private val patterns = mapOf(
        MessageTone.CHAT to listOf(ToneNote(783.99, 70), ToneNote(1046.50, 95)),
        MessageTone.BROADCAST to listOf(ToneNote(587.33, 85), ToneNote(587.33, 110)),
        MessageTone.CONVERS to listOf(
            ToneNote(880.00, 55),
            ToneNote(739.99, 55),
            ToneNote(880.00, 75),
        ),
        MessageTone.MAIL to listOf(ToneNote(1046.50, 75), ToneNote(783.99, 105)),
    )

    internal fun pattern(kind: MessageTone): List<ToneNote> = patterns.getValue(kind)

    internal fun samples(kind: MessageTone, sampleRate: Int = SAMPLE_RATE): ShortArray {
        val notes = pattern(kind)
        val gapSamples = sampleRate * GAP_MS / 1000
        val fadeSamples = sampleRate * FADE_MS / 1000
        val total = notes.sumOf { sampleRate * it.durationMs / 1000 } +
            gapSamples * (notes.size - 1)
        val out = ShortArray(total)
        var pos = 0
        for ((index, note) in notes.withIndex()) {
            val count = sampleRate * note.durationMs / 1000
            for (i in 0 until count) {
                val t = i.toDouble() / sampleRate
                val attack = (i + 1).toDouble() / fadeSamples
                val release = (count - i).toDouble() / fadeSamples
                val env = minOf(1.0, attack, release)
                val wave = sin(2.0 * PI * note.frequencyHz * t) +
                    HARMONIC * sin(4.0 * PI * note.frequencyHz * t)
                val value = AMPLITUDE * env * wave / (1.0 + HARMONIC)
                out[pos + i] = (value * Short.MAX_VALUE).toInt().toShort()
            }
            pos += count
            if (index < notes.lastIndex) pos += gapSamples
        }
        return out
    }
}

/**
 * Spielt die Hinweistoene ueber die Medienlautstaerke ab; so sind sie auch bei
 * aktivem "Nicht stoeren" bzw. lautlosem Benachrichtigungs-Stream hoerbar.
 * Liegt USB-Audio an (Digirig/Funkgeraet), wird der Ton auf den
 * Telefonlautsprecher umgeleitet, damit er nicht in den Funk-Audioweg geraet.
 */
object MessageTonePlayer {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "gnos-message-tone").apply { isDaemon = true }
    }

    @Volatile
    private var pending = 0

    fun play(context: Context, kind: MessageTone) {
        if (pending >= 2) return // bei schneller Folge nicht aufstauen
        pending += 1
        val app = context.applicationContext
        executor.execute {
            try {
                playBlocking(app, kind)
            } catch (e: Exception) {
                AppLog.warn("Ton", "Hinweiston konnte nicht gespielt werden", e)
            } finally {
                pending -= 1
            }
        }
    }

    private fun playBlocking(context: Context, kind: MessageTone) {
        val samples = MessageTones.samples(kind)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(MessageTones.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(samples.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            preferredSpeakerIfUsbAudio(context)?.let { device ->
                if (!track.setPreferredDevice(device)) {
                    AppLog.warn("Ton", "Lautsprecher-Routing nicht moeglich")
                }
            }
            track.write(samples, 0, samples.size)
            track.play()
            AppLog.info("Ton", "Hinweiston ${kind.name}")
            Thread.sleep(samples.size * 1000L / MessageTones.SAMPLE_RATE + 60L)
        } finally {
            try {
                track.stop()
            } catch (_: IllegalStateException) {
            }
            track.release()
        }
    }

    private fun preferredSpeakerIfUsbAudio(context: Context): AudioDeviceInfo? {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasUsb = outputs.any {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        if (!hasUsb) return null
        return outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }
}
