package de.gnos.mobile.radio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import de.gnos.mobile.modem.NativeModem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/**
 * UKW-Funkstrecke ueber USB-Soundkarte (48 kHz) und natives 2400-bps-QPSK-Modem.
 */
class AudioModemLink(
    private val context: Context,
    private val settings: RadioSettings = RadioSettings(),
    private val ptt: Ptt = createPtt(context, settings),
    private val csma: CsmaController = CsmaController(
        dwaitMs = settings.dwaitMs,
        slottimeMs = settings.slottimeMs,
        persist = settings.persist
    )
) : RadioLink {

    private val _received = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val received: Flow<ByteArray> = _received.asSharedFlow()

    private val _rxLevels = MutableSharedFlow<Int>(extraBufferCapacity = 64)
    override val rxLevels: Flow<Int> = _rxLevels.asSharedFlow()

    private val _state = MutableStateFlow<LinkState>(LinkState.Closed)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    @Volatile
    private var rxGainPercent: Int = settings.rxLevelPercent.coerceIn(MIN_RX_LEVEL_PERCENT, MAX_RX_LEVEL_PERCENT)

    @Volatile
    private var txAmplitude: Int = settings.amplitude.coerceIn(1, 100)

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val rxMutex = Mutex()
    private val txMutex = Mutex()
    private val openCloseMutex = Mutex()
    private val transmitting = AtomicBoolean(false)
    private val lastDcd = AtomicBoolean(false)
    override val channelBusy: Boolean get() = lastDcd.get()

    private var scope: CoroutineScope? = null
    private var rxJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    @SuppressLint("MissingPermission")
    override suspend fun open() {
        openCloseMutex.withLock {
            if (_state.value == LinkState.Ready || _state.value == LinkState.Opening) {
                return
            }
            setState(LinkState.Opening)

            val usbInput = findUsbDevice(AudioManager.GET_DEVICES_INPUTS)
            val usbOutput = findUsbDevice(AudioManager.GET_DEVICES_OUTPUTS)
            if (usbInput == null || usbOutput == null) {
                val msg = "Kein USB-Audiogeraet gefunden (Input=${usbInput != null}, Output=${usbOutput != null})"
                Log.e(TAG, msg)
                setState(LinkState.Error(msg))
                return
            }

            try {
                ptt.open()

                val initialized = rxMutex.withLock {
                    NativeModem.init(SAMPLE_RATE)
                }
                if (!initialized) {
                    throw IllegalStateException("NativeModem.init fehlgeschlagen")
                }

                val audioSource = selectAudioSource()
                val minRecBytes = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minRecBytes <= 0) {
                    throw IllegalStateException("Ungueltige AudioRecord-Puffergroesse: $minRecBytes")
                }
                val recBufferBytes = maxOf(minRecBytes, RX_CHUNK_SAMPLES * 2 * 4)
                val record = AudioRecord.Builder()
                    .setAudioSource(audioSource)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(recBufferBytes)
                    .build()

                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    record.release()
                    throw IllegalStateException("AudioRecord konnte nicht initialisiert werden")
                }
                if (!record.setPreferredDevice(usbInput)) {
                    Log.w(TAG, "setPreferredDevice fuer AudioRecord fehlgeschlagen")
                }

                val minTrackBytes = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minTrackBytes <= 0) {
                    record.release()
                    throw IllegalStateException("Ungueltige AudioTrack-Puffergroesse: $minTrackBytes")
                }
                val trackBufferBytes = maxOf(minTrackBytes, TX_CHUNK_SHORTS * 2 * 4)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(trackBufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    record.release()
                    track.release()
                    throw IllegalStateException("AudioTrack konnte nicht initialisiert werden")
                }
                if (!track.setPreferredDevice(usbOutput)) {
                    Log.w(TAG, "setPreferredDevice fuer AudioTrack fehlgeschlagen")
                }

                audioRecord = record
                audioTrack = track
                record.startRecording()

                val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                scope = newScope
                rxJob = newScope.launch { runRxLoop(record) }

                setState(LinkState.Ready)
            } catch (e: SecurityException) {
                Log.e(TAG, "Fehlende Audioberechtigung beim Oeffnen", e)
                cleanupInternal()
                setState(LinkState.Error("Fehlende Audioberechtigung: ${e.message ?: "RECORD_AUDIO"}"))
            } catch (e: CancellationException) {
                cleanupInternal()
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Fehler beim Oeffnen der Funkstrecke", e)
                cleanupInternal()
                setState(LinkState.Error(e.message ?: "Unbekannter Fehler beim Oeffnen"))
            }
        }
    }

    override suspend fun send(frames: List<ByteArray>): Boolean {
        if (frames.isEmpty()) return false
        if (_state.value != LinkState.Ready) {
            Log.e(TAG, "Senden abgebrochen: Schnittstelle nicht bereit (${_state.value})")
            return false
        }

        return txMutex.withLock {
            if (_state.value != LinkState.Ready) {
                return@withLock false
            }
            val track = audioTrack ?: run {
                setState(LinkState.Error("AudioTrack nicht verfuegbar"))
                return@withLock false
            }

            val usbOutput = findUsbDevice(AudioManager.GET_DEVICES_OUTPUTS)
            if (usbOutput == null) {
                val msg = "Kein USB-Audio-Ausgang fuer Sendung verfuegbar"
                Log.e(TAG, msg)
                setState(LinkState.Error(msg))
                return@withLock false
            }
            track.setPreferredDevice(usbOutput)

            val amp = txAmplitude
            val monoSamples = withContext(Dispatchers.Default) {
                NativeModem.modulate(
                    frames.toTypedArray(),
                    settings.txDelayMs,
                    settings.txTailMs,
                    settings.fx25,
                    amp
                )
            }
            if (monoSamples.isEmpty()) {
                Log.e(TAG, "Modulation lieferte leeres Signal")
                return@withLock false
            }

            val durationMs = (monoSamples.size * 1000L) / SAMPLE_RATE
            if (durationMs > MAX_TX_DURATION_MS) {
                Log.e(TAG, "Sendedauer ueberschreitet 30 s ($durationMs ms), Sendung abgebrochen")
                return@withLock false
            }

            val stereoSamples = ptt.buildStereoSamples(monoSamples)

            csma.waitForTransmitSlot { transmitting.get() || lastDcd.get() }

            if (_state.value != LinkState.Ready) {
                return@withLock false
            }

            // Vor dem Tasten pruefen, ob die Ausgabe auf USB geroutet bleibt.
            if (findUsbDevice(AudioManager.GET_DEVICES_OUTPUTS) == null) {
                val msg = "USB-Audio-Ausgang vor Sendung verloren"
                Log.e(TAG, msg)
                setState(LinkState.Error(msg))
                return@withLock false
            }

            Log.i(TAG, "TX start: ${frames.size} Rahmen, ${durationMs} ms")
            frames.forEachIndexed { idx, frame ->
                Log.i(TAG, "TX[$idx] len=${frame.size} head=${formatHead(frame)}")
            }

            transmitting.set(true)
            var pttKeyed = false
            var watchdog: Job? = null
            // Frist knapp ueber der Signaldauer, damit die PTT nie lange haengt
            val limitMs = minOf(durationMs + TX_MARGIN_MS, MAX_TX_DURATION_MS)
            try {
                withTimeout(limitMs) {
                    track.flush()
                    val startHead = track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
                    track.play()

                    // Erst etwas Stille schreiben: vorher kennt Android die Route nicht.
                    // Stille tastet auch die VOX nicht.
                    val silence = ShortArray(SILENCE_FRAMES * 2)
                    track.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
                    var waited = 0
                    while (track.routedDevice == null && waited < ROUTE_WAIT_MS) {
                        delay(10L)
                        waited += 10
                    }

                    val routed = track.routedDevice
                    if (routed == null || !isUsbAudioDevice(routed)) {
                        val msg = "Ausgabe nicht auf USB-Audiogeraet geroutet (${routed?.type})"
                        Log.e(TAG, msg)
                        setState(LinkState.Error(msg))
                        return@withTimeout false
                    }

                    // Waechter in eigener Koroutine: loest die PTT auch, wenn write() blockiert
                    watchdog = scope?.launch {
                        delay(limitMs)
                        Log.e(TAG, "PTT-Waechter: Sendung dauert zu lange, PTT wird geloest")
                        try {
                            track.pause()
                            ptt.setPtt(false)
                        } catch (e: Exception) {
                            Log.e(TAG, "PTT-Waechter fehlgeschlagen", e)
                        }
                    }
                    pttKeyed = true
                    ptt.setPtt(true)

                    withContext(Dispatchers.IO) {
                        var offset = 0
                        while (offset < stereoSamples.size && isActive) {
                            val chunk = minOf(TX_CHUNK_SHORTS, stereoSamples.size - offset)
                            val written = track.write(stereoSamples, offset, chunk, AudioTrack.WRITE_BLOCKING)
                            if (written < 0) {
                                throw IllegalStateException("AudioTrack.write Fehler: $written")
                            }
                            offset += written
                        }

                        val totalFrames = (SILENCE_FRAMES + monoSamples.size).toLong()
                        while (isActive) {
                            val played = (track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL) - startHead
                            if (played >= totalFrames) {
                                break
                            }
                            delay(10L)
                        }
                    }
                    true
                }
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "Sendung abgebrochen: Zeitlimit $limitMs ms erreicht")
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Fehler waehrend der Sendung", e)
                setState(LinkState.Error(e.message ?: "Sendefehler"))
                false
            } finally {
                withContext(NonCancellable) {
                    try {
                        track.pause()
                        track.flush()
                    } catch (_: Exception) {
                    }
                    if (pttKeyed) {
                        try {
                            ptt.setPtt(false)
                        } catch (e: Exception) {
                            Log.e(TAG, "Fehler beim Loesen der PTT", e)
                        }
                    }
                    watchdog?.cancel()
                    transmitting.set(false)
                }
            }
        }
    }

    override fun updateAudioLevels(rxLevelPercent: Int, txLevelPercent: Int) {
        rxGainPercent = rxLevelPercent.coerceIn(MIN_RX_LEVEL_PERCENT, MAX_RX_LEVEL_PERCENT)
        txAmplitude = txLevelPercent.coerceIn(1, 100)
    }

    override fun close() {
        cleanupInternal()
        setState(LinkState.Closed)
    }

    private suspend fun runRxLoop(record: AudioRecord) {
        val buffer = ShortArray(RX_CHUNK_SAMPLES)
        val scaledBuffer = ShortArray(RX_CHUNK_SAMPLES)
        try {
            while (currentCoroutineContext().isActive) {
                val read = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read < 0) {
                    Log.e(TAG, "AudioRecord.read Fehler: $read")
                    setState(LinkState.Error("AudioRecord-Lesefehler: $read"))
                    break
                }
                if (read == 0) continue

                // Waehrend des Sendens Empfang verwerfen, Puffer aber weiter leeren.
                if (transmitting.get()) {
                    continue
                }

                val pcm = scalePcmSamples(buffer, read, rxGainPercent, scaledBuffer)
                var levels = EMPTY_INTS
                val frames = rxMutex.withLock {
                    val decoded = NativeModem.receive(pcm, read)
                    if (decoded.isNotEmpty()) {
                        levels = NativeModem.lastRxLevels()
                    }
                    lastDcd.set(NativeModem.dcd())
                    decoded
                }

                for (lvl in levels) {
                    if (lvl >= 0) _rxLevels.tryEmit(lvl)
                }
                for (frame in frames) {
                    Log.i(TAG, "RX len=${frame.size} head=${formatHead(frame)}")
                    _received.tryEmit(frame)
                }
            }
        } finally {
            try {
                record.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun cleanupInternal() {
        rxJob?.cancel()
        rxJob = null
        scope?.cancel()
        scope = null

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        audioRecord = null // Freigabe in der Leseschleife

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null

        try {
            ptt.close()
        } catch (_: Exception) {
        }
        transmitting.set(false)
        lastDcd.set(false)
    }

    private fun selectAudioSource(): Int {
        val unprocessedSupported =
            audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return if (unprocessedSupported) {
            MediaRecorder.AudioSource.UNPROCESSED
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
    }

    private fun findUsbDevice(flags: Int): AudioDeviceInfo? =
        audioManager.getDevices(flags).firstOrNull { isUsbAudioDevice(it) }

    private fun isUsbAudioDevice(device: AudioDeviceInfo): Boolean =
        device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            device.type == AudioDeviceInfo.TYPE_USB_HEADSET

    private fun setState(newState: LinkState) {
        _state.value = newState
        Log.i(TAG, "Status: $newState")
    }

    companion object {
        const val TAG = "gnosm"
        const val SAMPLE_RATE = 48000
        const val MAX_TX_DURATION_MS = 30_000L
        const val MIN_RX_LEVEL_PERCENT = 1
        const val MAX_RX_LEVEL_PERCENT = 200
        private val EMPTY_INTS = IntArray(0)
        private const val RX_CHUNK_SAMPLES = 960 // 20 ms bei 48 kHz
        private const val TX_CHUNK_SHORTS = 4096
        private const val TX_MARGIN_MS = 3_000L
        private const val SILENCE_FRAMES = 960 // 20 ms
        private const val ROUTE_WAIT_MS = 200

        /**
         * Skaliert 16-Bit-PCM-Empfangssamples mit [gainPercent] (100 % = unveraendert,
         * Sättigung auf -32768..32767).
         */
        internal fun scalePcmSamples(
            src: ShortArray,
            count: Int,
            gainPercent: Int,
            dst: ShortArray,
        ): ShortArray {
            val gain = gainPercent.coerceIn(MIN_RX_LEVEL_PERCENT, MAX_RX_LEVEL_PERCENT)
            if (gain == 100 || count <= 0) return src
            val n = minOf(count, src.size, dst.size)
            for (i in 0 until n) {
                val scaled = (src[i].toInt() * gain) / 100
                dst[i] = scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return dst
        }

        fun createPtt(context: Context, settings: RadioSettings): Ptt = when (settings.pttMode) {
            PttMode.TONE_VOX -> TonePtt(
                sampleRate = SAMPLE_RATE,
                toneFreqHz = settings.toneFreqHz,
                amplitudePercent = settings.toneAmplitudePercent
            )

            PttMode.CIV_SERIAL -> CivPtt(
                context = context,
                civAddress = settings.civAddress,
                baudRate = settings.civBaudRate,
                device = settings.civDevice,
            )

            PttMode.YAESU_SERIAL -> Yaesu991aPtt(
                context = context,
                baudRate = settings.civBaudRate,
            )
        }

        internal fun formatHead(frame: ByteArray): String =
            frame.take(8).joinToString(" ") { "%02X".format(it) }
    }
}
