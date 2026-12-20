package de.gnos.mobile.radio

import android.util.Log
import de.gnos.mobile.protocol.CMD_DATA
import de.gnos.mobile.protocol.ERR_PREFIX
import de.gnos.mobile.protocol.HAMNET_DEFAULT_PORT
import de.gnos.mobile.protocol.KissDecoder
import de.gnos.mobile.protocol.authCode
import de.gnos.mobile.protocol.encodeKiss
import de.gnos.mobile.protocol.idFrame
import de.gnos.mobile.protocol.isErrLine
import de.gnos.mobile.protocol.isGreetingLine
import de.gnos.mobile.protocol.isOkLine
import de.gnos.mobile.protocol.parseNonce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

private const val TAG = "gnosm"

/**
 * HAMNET-Schnittstelle ueber TCP/KISS inkl. Challenge-Response-Anmeldung.
 *
 * Verbindet sich mit einem gnos-HamnetServer, wertet die Kennzeile
 * (``GNOS-HAMNET ... nonce=...``) aus, sendet den UI-Anmelderahmen an ``ID``
 * und wartet auf ``GNOS-HAMNET-OK`` bzw. ``GNOS-HAMNET-ERR``.
 * Bei Verbindungsverlust wird mit steigender Wartezeit erneut verbunden.
 */
class HamnetLink(
    private val host: String,
    private val port: Int = HAMNET_DEFAULT_PORT,
    private val call: String,
    private val secret: String = "",
    private val version: String = "0.1.0",
    private val connectTimeoutMs: Int = 5_000,
    private val loginTimeoutMs: Long = 10_000L,
    private val reconnectDelayMs: Long = 3_000L,
    private val maxReconnectDelayMs: Long = 30_000L,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RadioLink {

    private val _received = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val received: Flow<ByteArray> = _received.asSharedFlow()

    private val _state = MutableStateFlow<LinkState>(LinkState.Closed)
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val sendMutex = Mutex()
    private val lifecycleLock = Any()

    private var scope: CoroutineScope? = null
    private var runnerJob: Job? = null
    @Volatile
    private var activeSocket: Socket? = null
    @Volatile
    private var activeOut: OutputStream? = null

    /** Ablehnung, die sich durch Wiederholen nicht bessert (Schluessel, Zulassung). */
    @Volatile
    private var rejected = false

    override suspend fun open() {
        synchronized(lifecycleLock) {
            if (runnerJob?.isActive == true) return
            val newScope = CoroutineScope(SupervisorJob() + ioDispatcher)
            scope = newScope
            _state.value = LinkState.Opening
            runnerJob = newScope.launch {
                runLoop()
            }
        }
    }

    override suspend fun send(frames: List<ByteArray>): Boolean {
        if (frames.isEmpty()) return true
        if (_state.value != LinkState.Ready) return false
        val out = activeOut ?: return false

        val batch = ByteArrayOutputStream()
        for (raw in frames) {
            batch.write(encodeKiss(raw, port = 0, command = CMD_DATA))
        }
        val bytes = batch.toByteArray()

        return withContext(ioDispatcher) {
            sendMutex.withLock {
                if (_state.value != LinkState.Ready || activeOut !== out) {
                    return@withLock false
                }
                try {
                    out.write(bytes)
                    out.flush()
                    true
                } catch (e: IOException) {
                    Log.w(TAG, "HAMNET send error: ${e.message}")
                    closeActiveSocket()
                    false
                }
            }
        }
    }

    override fun close() {
        val toCancel: CoroutineScope?
        synchronized(lifecycleLock) {
            toCancel = scope
            scope = null
            runnerJob = null
            _state.value = LinkState.Closed
        }
        closeActiveSocket()
        toCancel?.cancel()
    }

    private suspend fun runLoop() {
        var waitMs = reconnectDelayMs.coerceAtLeast(100L)
        val maxWaitMs = maxReconnectDelayMs.coerceAtLeast(waitMs)

        while (scope?.isActive == true) {
            _state.value = LinkState.Opening
            val ok = try {
                runSingleSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "HAMNET session error ($host:$port): $msg")
                _state.value = LinkState.Error(msg)
                false
            } finally {
                closeActiveSocket()
            }

            // Nicht weiter probieren: der Server sperrt nach Fehlversuchen
            if (scope?.isActive != true || rejected) break
            if (ok) {
                waitMs = reconnectDelayMs.coerceAtLeast(100L)
            }
            delay(waitMs)
            if (!ok) {
                waitMs = (waitMs * 2).coerceAtMost(maxWaitMs)
            }
        }
    }

    /**
     * Fuehrt eine einzelne TCP-Sitzung inkl. Anmeldung aus.
     * Liefert true, wenn die Anmeldung erfolgreich war (Wartezeit wird zurueckgesetzt).
     */
    private suspend fun runSingleSession(): Boolean {
        val sock = Socket()
        try {
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
            sock.soTimeout = 1_000
        } catch (e: IOException) {
            try {
                sock.close()
            } catch (_: IOException) {
            }
            _state.value = LinkState.Error(e.message ?: "Verbindung fehlgeschlagen")
            return false
        }

        activeSocket = sock
        val input = sock.getInputStream()
        val output = sock.getOutputStream()
        activeOut = output

        val decoder = KissDecoder()
        val buf = ByteArray(4096)
        var greetingSeen = false
        var loggedIn = false
        val loginDeadline = System.currentTimeMillis() + loginTimeoutMs

        while (scope?.isActive == true && !sock.isClosed) {
            if (!loggedIn && System.currentTimeMillis() > loginDeadline) {
                _state.value = LinkState.Error("Zeitueberschreitung bei HAMNET-Anmeldung")
                return false
            }

            val n = try {
                input.read(buf)
            } catch (_: java.net.SocketTimeoutException) {
                continue
            } catch (e: IOException) {
                if (scope?.isActive == true) {
                    _state.value = LinkState.Error(e.message ?: "Verbindung getrennt")
                }
                return loggedIn
            }

            if (n < 0) {
                if (scope?.isActive == true && _state.value !is LinkState.Error) {
                    _state.value = LinkState.Error("Verbindung vom Server getrennt")
                }
                return loggedIn
            }

            val chunk = buf.copyOfRange(0, n)
            val frames = decoder.feed(chunk)

            if (!loggedIn) {
                for (line in decoder.completeLines()) {
                    if (!greetingSeen && isGreetingLine(line)) {
                        greetingSeen = true
                        val nonce = parseNonce(line)
                        val auth = if (secret.isNotEmpty() && nonce.isNotEmpty()) {
                            authCode(secret, nonce, call)
                        } else {
                            ""
                        }
                        val loginKiss = encodeKiss(idFrame(call, version, auth), port = 0, command = CMD_DATA)
                        sendMutex.withLock {
                            output.write(loginKiss)
                            output.flush()
                        }
                    } else if (isOkLine(line)) {
                        loggedIn = true
                        _state.value = LinkState.Ready
                        Log.i(TAG, "HAMNET angemeldet als $call an $host:$port")
                    } else if (isErrLine(line)) {
                        val reason = line.removePrefix(ERR_PREFIX).trim()
                            .ifEmpty { "Anmeldung abgelehnt" }
                        Log.w(TAG, "HAMNET abgelehnt: $reason")
                        rejected = "authentication" in reason || "allow list" in reason
                        _state.value = LinkState.Error(reason)
                        return false
                    }
                }
            }

            for ((_, cmd, payload) in frames) {
                if (cmd == CMD_DATA && payload.isNotEmpty()) {
                    _received.emit(payload)
                }
            }
        }
        return loggedIn
    }

    private fun closeActiveSocket() {
        val sock = activeSocket
        activeSocket = null
        activeOut = null
        if (sock != null) {
            try {
                sock.close()
            } catch (_: IOException) {
            }
        }
    }
}
