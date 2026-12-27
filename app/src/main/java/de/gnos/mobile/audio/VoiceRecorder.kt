package de.gnos.mobile.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import de.gnos.mobile.protocol.gnos.Codec2Audio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** Live-Zustand der laufenden Sprachnachricht-Aufnahme. */
data class VoiceRecordingStatus(
    val active: Boolean = false,
    val samples: Int = 0,
    val maxSamples: Int = Codec2Audio.maxSamples(Codec2Audio.BITRATE_3200),
    val maxBytes: Int = Codec2Audio.MAX_UPLOAD_BYTES,
) {
    val remainingSec: Double
        get() = maxOf(0, maxSamples - samples).toDouble() / Codec2Audio.SAMPLE_RATE
    val usedBytes: Int
        get() {
            val frames = samples / Codec2Audio.samplesPerFrame(Codec2Audio.BITRATE_3200)
            return Codec2Audio.HEADER_BYTES + frames * Codec2Audio.bytesPerFrame(Codec2Audio.BITRATE_3200)
        }
    val remainingBytes: Int
        get() = maxOf(0, maxBytes - usedBytes)
}

/**
 * Nimmt das Mikrofon mit 16 kHz Mono auf und rechnet auf 8 kHz herunter.
 * Die Aufnahme stoppt am konfigurierten Limit (Standard: 10 KB / 25,58 s fuer Media)
 * selbsttaetig; der Fortschritt wird live ueber [status] gemeldet.
 */
class VoiceRecorder(maxDurationSec: Double? = null) {
    private val maxSamples: Int = if (maxDurationSec != null) {
        minOf(
            Codec2Audio.maxSamples(Codec2Audio.BITRATE_3200),
            Codec2Audio.maxSamplesForDuration(maxDurationSec, Codec2Audio.BITRATE_3200),
        )
    } else {
        Codec2Audio.maxSamples(Codec2Audio.BITRATE_3200)
    }
    private val maxBytes: Int = if (maxDurationSec != null) {
        minOf(
            Codec2Audio.MAX_UPLOAD_BYTES,
            Codec2Audio.maxBytesForDuration(maxDurationSec, Codec2Audio.BITRATE_3200),
        )
    } else {
        Codec2Audio.MAX_UPLOAD_BYTES
    }
    private val _status = MutableStateFlow(
        VoiceRecordingStatus(maxSamples = maxSamples, maxBytes = maxBytes),
    )
    val status: StateFlow<VoiceRecordingStatus> = _status.asStateFlow()

    private val stopRequested = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private var worker: Thread? = null
    @Volatile
    private var callback: ((ShortArray?, String?) -> Unit)? = null

    fun start(onDone: (pcm: ShortArray?, error: String?) -> Unit) {
        if (worker != null) return
        callback = onDone
        stopRequested.set(false)
        cancelled.set(false)
        finished.set(false)
        _status.value = VoiceRecordingStatus(
            active = true,
            samples = 0,
            maxSamples = maxSamples,
            maxBytes = maxBytes,
        )
        worker = Thread({ recordLoop() }, "voice-recorder").also { it.start() }
    }

    fun stop() {
        stopRequested.set(true)
    }

    fun cancel() {
        cancelled.set(true)
        stopRequested.set(true)
    }

    private fun finish(pcm: ShortArray?, error: String?) {
        if (!finished.compareAndSet(false, true)) return
        _status.value = _status.value.copy(
            active = false,
            samples = pcm?.size ?: _status.value.samples,
        )
        val cb = callback
        callback = null
        worker = null
        cb?.invoke(pcm, error)
    }

    @SuppressLint("MissingPermission")
    private fun recordLoop() {
        val srcRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            srcRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            finish(null, "Mikrofon nicht verfügbar")
            return
        }
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(srcRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBuf * 2, 6400))
                .build()
        } catch (_: Exception) {
            finish(null, "Mikrofon nicht verfügbar")
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            try { record.release() } catch (_: Exception) {}
            finish(null, "Mikrofon nicht verfügbar")
            return
        }
        val out = ShortArray(maxSamples)
        var written = 0
        var carry: Short? = null
        val tmp = ShortArray(1600)
        var lastUi = 0
        try {
            record.startRecording()
            while (!stopRequested.get() && written < maxSamples) {
                val n = record.read(tmp, 0, tmp.size, AudioRecord.READ_BLOCKING)
                if (n < 0) {
                    if (!cancelled.get()) finish(null, "Aufnahme fehlgeschlagen")
                    else finish(null, null)
                    return
                }
                if (n == 0) continue
                var i = 0
                val c = carry
                if (c != null && i < n) {
                    out[written++] = avg(c, tmp[i++])
                    carry = null
                }
                while (i + 1 < n && written < maxSamples) {
                    out[written++] = avg(tmp[i], tmp[i + 1])
                    i += 2
                }
                if (i < n && written < maxSamples) carry = tmp[i]
                if (written - lastUi >= 400 || written >= maxSamples) {
                    lastUi = written
                    _status.value = VoiceRecordingStatus(
                        active = true,
                        samples = written,
                        maxSamples = maxSamples,
                        maxBytes = maxBytes,
                    )
                }
                if (written >= maxSamples) break
            }
        } catch (_: Exception) {
            if (!cancelled.get()) {
                finish(null, "Aufnahme fehlgeschlagen")
                return
            }
        } finally {
            try { record.stop() } catch (_: Exception) {}
            try { record.release() } catch (_: Exception) {}
        }
        if (cancelled.get()) {
            finish(null, null)
            return
        }
        finish(out.copyOf(written), null)
    }

    private fun avg(a: Short, b: Short): Short =
        ((a.toInt() + b.toInt()) / 2).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}
