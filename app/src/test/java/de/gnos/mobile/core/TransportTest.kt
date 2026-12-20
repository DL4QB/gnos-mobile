package de.gnos.mobile.core

import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.link.Ax25Connection
import de.gnos.mobile.protocol.link.Ax25Params
import de.gnos.mobile.protocol.parseCall
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.radio.RadioLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

private class PipeLink : RadioLink {
    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    lateinit var other: PipeLink
    var sentFrames = 0
    override val received: Flow<ByteArray> = inbox.receiveAsFlow()
    override val state = MutableStateFlow<LinkState>(LinkState.Closed)
    override suspend fun open() { state.value = LinkState.Ready }
    override suspend fun send(frames: List<ByteArray>): Boolean {
        delay(20)
        sentFrames += frames.size
        frames.forEach { other.inbox.trySend(it) }
        return true
    }
    override fun close() { state.value = LinkState.Closed }
}

private class Recorder : TransportEvents {
    val data = ByteArrayOutputStream()
    var conn: Ax25Connection? = null
    var closed = ""
    val monitor = mutableListOf<MonitorEntry>()
    override fun connected(conn: Ax25Connection, incoming: Boolean) { this.conn = conn }
    override fun data(conn: Ax25Connection, bytes: ByteArray) { data.write(bytes) }
    override fun disconnected(conn: Ax25Connection, reason: String) { closed = reason }
    override fun monitor(entry: MonitorEntry) { monitor.add(entry) }
    override fun uiFrame(frame: Frame) {}
    override fun linkState(state: LinkState) {}
}

@OptIn(ExperimentalCoroutinesApi::class)
class TransportTest {

    @Test
    fun connectTransferDisconnect() = runBlocking {
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(dispatcher)
        val a = PipeLink()
        val b = PipeLink()
        a.other = b
        b.other = a
        val ra = Recorder()
        val rb = Recorder()
        val ta = Transport(scope, a, listOf(parseCall("DL1ABC")), { true }, ra)
        val tb = Transport(scope, b, listOf(parseCall("DL2XYZ-7")), { true }, rb)
        val payload = ByteArray(5000) { (it % 251).toByte() }
        withContext(dispatcher) {
            ta.start()
            tb.start()
        }
        withTimeout(20_000) {
            while (!ta.isReady || !tb.isReady) delay(20)
            val conn = withContext(dispatcher) { ta.connect(parseCall("DL2XYZ-7"), parseCall("DL1ABC"))!! }
            while (ra.conn == null || rb.conn == null) delay(20)
            withContext(dispatcher) { assertTrue(ta.send(conn, payload)) }
            while (rb.data.size() < payload.size) delay(20)
            withContext(dispatcher) { ta.disconnect(conn) }
            while (rb.closed.isEmpty() || ra.closed.isEmpty()) delay(20)
        }
        assertArrayEquals(payload, rb.data.toByteArray())
        withContext(dispatcher) {
            ta.stop()
            tb.stop()
        }
        scope.cancel()
    }

    @Test
    fun blockedTransmitterSendsNothing() = runBlocking {
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(dispatcher)
        val a = PipeLink()
        val b = PipeLink()
        a.other = b
        b.other = a
        val ra = Recorder()
        val rb = Recorder()
        val ta = Transport(scope, a, listOf(parseCall("DL1ABC")), { true }, ra)
        val tb = Transport(scope, b, listOf(parseCall("DL2XYZ")), { false }, rb)
        withContext(dispatcher) {
            ta.start()
            tb.start()
        }
        withTimeout(10_000) {
            while (!ta.isReady || !tb.isReady) delay(20)
            withContext(dispatcher) {
                assertNull(tb.connect(parseCall("DL1ABC"), parseCall("DL2XYZ")))
                ta.connect(parseCall("DL2XYZ"), parseCall("DL1ABC"))
            }
            delay(600)
        }
        // Gesperrte Station empfaengt und zeigt an, antwortet aber nicht
        assertEquals(0, b.sentFrames)
        assertNull(rb.conn)
        assertTrue(rb.monitor.any { !it.tx && it.text.startsWith("SABM") })
        scope.cancel()
    }

    @Test
    fun connectRetryLimitsSabmCountWhileDefaultKeepsEightRetries() = runBlocking {
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(dispatcher)
        val link = PipeLink()
        val rec = Recorder()
        var nowMs = 0L
        val params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0, retry = 8)
        val transport = Transport(
            scope = scope,
            link = link,
            localAddresses = listOf(parseCall("DL1ABC")),
            maySend = { true },
            events = rec,
            clock = { nowMs },
            ax25Params = params,
        )
        withContext(dispatcher) { transport.start() }
        withTimeout(5_000) {
            while (!transport.isReady) delay(10)
            // Begrenzte Mail-Verbindung: insgesamt 3 SABM (1 + 2 Wiederholungen)
            withContext(dispatcher) {
                transport.connect(parseCall("DL4QB-2"), parseCall("DL1ABC"), connectRetry = 2)
            }
            while (rec.closed.isEmpty()) {
                delay(20)
                nowMs += 250L
            }
            val mailSabms = rec.monitor.count { it.tx && it.destination == "DL4QB-2" && it.text.startsWith("SABM") }
            assertEquals(3, mailSabms)

            // Standard-Verbindung (Chat): weiterhin 1 + 8 = 9 SABM
            rec.closed = ""
            rec.monitor.clear()
            withContext(dispatcher) {
                transport.connect(parseCall("DL2XYZ"), parseCall("DL1ABC"))
            }
            while (rec.closed.isEmpty()) {
                delay(20)
                nowMs += 250L
            }
            val chatSabms = rec.monitor.count { it.tx && it.destination == "DL2XYZ" && it.text.startsWith("SABM") }
            assertEquals(9, chatSabms)
        }
        withContext(dispatcher) { transport.stop() }
        scope.cancel()
    }
}
