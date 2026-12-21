package de.gnos.mobile.core

import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.PID_NO_L3
import de.gnos.mobile.protocol.gnos.FileSendSession
import de.gnos.mobile.protocol.gnos.FileSender
import de.gnos.mobile.protocol.gnos.ackLine
import de.gnos.mobile.protocol.iframe
import de.gnos.mobile.protocol.link.Ax25Connection
import de.gnos.mobile.protocol.link.Ax25Listener
import de.gnos.mobile.protocol.link.Ax25Params
import de.gnos.mobile.protocol.link.Ax25Station
import de.gnos.mobile.protocol.parseCall
import de.gnos.mobile.protocol.rr
import de.gnos.mobile.protocol.ua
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
        val ta = Transport(scope, a, listOf(parseCall("DL1ABC")), { true }, ra, ax25Params = Ax25Params.HAMNET)
        val tb = Transport(scope, b, listOf(parseCall("DL2XYZ-7")), { true }, rb, ax25Params = Ax25Params.HAMNET)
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

    @Test
    fun t2CoalescesBurstAckPiggybacksReplyAndWaitsForDcd() {
        val txBatches = mutableListOf<List<Frame>>()
        val local = parseCall("DF4QB")
        val remote = parseCall("DL4QB-2")
        lateinit var station: Ax25Station
        var replyOnEighthFrame = false
        var activeConn: Ax25Connection? = null

        station = Ax25Station(
            localAddresses = listOf(local),
            params = Ax25Params.UKW,
            transmit = { frames -> txBatches.add(frames) },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    activeConn = conn
                }
                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    if (replyOnEighthFrame && bytes.decodeToString().endsWith("ENDE\n")) {
                        station.send(conn, "250 OK\n".toByteArray())
                    }
                }
                override fun disconnected(conn: Ax25Connection, reason: String) {}
            },
        )

        val conn = station.connect(remote, local)
        station.onFrame(ua(remote, local, final = true), 100L)
        assertEquals(conn, activeConn)
        txBatches.clear()

        // 4 I-Rahmen im 880-ms-Takt (2400 Bd FX.25): waehrend des Bursts kein einziges Einzel-RR
        val times = listOf(1_000L, 1_880L, 2_760L, 3_640L)
        for ((idx, t) in times.withIndex()) {
            station.onFrame(iframe(remote, local, ns = idx, nr = 0, info = ByteArray(200) { idx.toByte() }, pid = PID_NO_L3), t)
            station.tick(t + 100L)
        }
        assertTrue("Waehrend des 4er-Bursts darf kein RR gesendet werden", txBatches.isEmpty())

        // T2 waere bei 3640 + 1500 = 5140 ms faellig; aktiver DCD haelt das RR noch zurueck
        station.channelBusy(5_200L)
        station.tick(5_200L)
        assertTrue("Waehrend aktivem DCD darf T2 kein veraltetes RR senden", txBatches.isEmpty())

        // DCD frei -> genau ein gesammeltes RR(nr=4) fuer alle 4 Rahmen
        station.tick(5_400L)
        assertEquals(1, txBatches.size)
        assertEquals(1, txBatches[0].size)
        assertEquals("RR", txBatches[0][0].type)
        assertEquals(4, txBatches[0][0].nr)

        // Zweiter 4er-Burst mit sofortiger Anwendungsantwort -> Huckepack im I-Rahmen, 0 Einzel-RR
        txBatches.clear()
        replyOnEighthFrame = true
        for (idx in 4..7) {
            val payload = if (idx == 7) "LETZTER BLOCK ENDE\n".toByteArray() else ByteArray(200) { idx.toByte() }
            val t = 6_000L + (idx - 4) * 880L
            station.onFrame(iframe(remote, local, ns = idx, nr = 0, info = payload, pid = PID_NO_L3), t)
        }
        assertEquals(1, txBatches.size)
        assertEquals(1, txBatches[0].size)
        assertEquals("I", txBatches[0][0].type)
        assertEquals(0, txBatches[0][0].nr) // Modulo 8: alle 8 Rahmen quittiert
        station.tick(12_000L)
        assertEquals("Kein nachlaufendes RR nach Huckepack-Antwort", 1, txBatches.size)
    }

    @Test
    fun sendQueueCoalescesSmallChunksAndFileTransferPacksFullFrames() {
        val sentFrames = mutableListOf<Frame>()
        val local = parseCall("DF4QB")
        val remote = parseCall("DL4QB")
        val station = Ax25Station(
            localAddresses = listOf(local),
            params = Ax25Params.UKW,
            transmit = { frames -> sentFrames.addAll(frames) },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {}
                override fun data(conn: Ax25Connection, bytes: ByteArray) {}
                override fun disconnected(conn: Ax25Connection, reason: String) {}
            },
        )
        val conn = station.connect(remote, local)
        station.onFrame(ua(remote, local, final = true), 100L)
        sentFrames.clear()

        // Nicht komprimierbare 3-kB-Datei ueber FileSendSession mit Sende-Buendelung (wie RealCore.withBatchedSend)
        val rnd = java.util.Random(77L)
        val raw = ByteArray(3_000).also { rnd.nextBytes(it) }
        val sender = FileSender(raw, "messung.bin")
        val batch = java.io.ByteArrayOutputStream()
        var batching = false
        val session = FileSendSession(
            sender,
            send = { bytes -> if (batching) batch.write(bytes) else station.send(conn, bytes) },
        )
        session.start(200L)
        // FILE-Zeile quittieren, damit alle FDATA + FEND eingereiht werden
        station.onFrame(rr(remote, local, nr = 1), 300L)
        sentFrames.clear()

        batching = true
        session.onAck(ackLine(sender.transferId, true, "accepted", phase = "START").removePrefix("GNOS/1 FACK "))
        batching = false
        station.send(conn, batch.toByteArray())
        batch.reset()

        // Kleine Einzelstuecke bei vollem Fenster muessen in Ax25Station.sendq zusammengefasst werden
        station.send(conn, ByteArray(50) { 1 })
        station.send(conn, ByteArray(50) { 2 })
        station.send(conn, ByteArray(100) { 3 })

        var t = 500L
        while (station.pendingCount(conn) > 0) {
            val lastNs = sentFrames.last { it.type == "I" }.ns
            t += 1_000L
            station.onFrame(rr(remote, local, nr = (lastNs + 1) % 8), t)
        }

        val dataFrames = sentFrames.filter { it.type == "I" }
        assertTrue(dataFrames.size >= 16)
        // Alle Rahmen ausser dem letzten Restrahmen muessen voll (paclen = 200 Byte) sein
        assertTrue(
            "Keine Fragmente zwischen den Rahmen erlaubt: ${dataFrames.map { it.info.size }}",
            dataFrames.dropLast(1).all { it.info.size == 200 },
        )
    }
}
