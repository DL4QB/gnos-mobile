package de.gnos.mobile.core

import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.gnos.encodeClose
import de.gnos.mobile.protocol.gnos.encodeData
import de.gnos.mobile.protocol.gnos.encodeOk
import de.gnos.mobile.protocol.gnos.encodeOpen
import de.gnos.mobile.protocol.gnos.parseRelayLine
import de.gnos.mobile.protocol.link.Ax25Connection
import de.gnos.mobile.protocol.link.Ax25Listener
import de.gnos.mobile.protocol.link.Ax25Params
import de.gnos.mobile.protocol.link.Ax25Station
import de.gnos.mobile.protocol.parseCall
import de.gnos.mobile.protocol.ui
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.radio.RadioLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

private class RelayLink : RadioLink {
    val tx = CopyOnWriteArrayList<Frame>()
    private val rxChannel = Channel<ByteArray>(Channel.UNLIMITED)
    private val rxLevelChannel = Channel<Int>(Channel.UNLIMITED)
    override val received: Flow<ByteArray> = rxChannel.receiveAsFlow()
    override val rxLevels: Flow<Int> = rxLevelChannel.receiveAsFlow()
    override val state = MutableStateFlow<LinkState>(LinkState.Closed)
    override suspend fun open() { state.value = LinkState.Ready }
    override suspend fun send(frames: List<ByteArray>): Boolean {
        frames.forEach { tx.add(Frame.fromBytes(it)) }
        return true
    }
    override fun updateAudioLevels(rxLevelPercent: Int, txLevelPercent: Int) {}
    override fun close() { state.value = LinkState.Closed }
    fun inject(frame: Frame) { rxChannel.trySend(frame.toBytes()) }
}

private val RELAY_KEEP_ALIVE = object : KeepAlive {
    override fun start(microphone: Boolean, text: String) {}
    override fun update(text: String) {}
    override fun stop() {}
}

private class RemotePeer(
    localCalls: List<String>,
    private val params: Ax25Params,
    private val link: RelayLink,
) : Ax25Listener {
    var conn: Ax25Connection? = null
    val heard = CopyOnWriteArrayList<String>()
    var onLine: ((String) -> Unit)? = null
    private val buf = StringBuilder()
    val station = Ax25Station(
        localAddresses = localCalls.map { parseCall(it) },
        params = params,
        transmit = { frames -> frames.forEach { link.inject(it) } },
        listener = this,
    )

    override fun connected(conn: Ax25Connection, incoming: Boolean) {
        this.conn = conn
    }

    override fun data(conn: Ax25Connection, bytes: ByteArray) {
        buf.append(String(bytes, Charsets.UTF_8))
        while (true) {
            val i = buf.indexOf('\n')
            if (i < 0) break
            val line = buf.substring(0, i).trimEnd('\r')
            buf.delete(0, i + 1)
            heard.add(line)
            onLine?.invoke(line)
        }
    }

    override fun disconnected(conn: Ax25Connection, reason: String) {}
}

@OptIn(ExperimentalCoroutinesApi::class)
class RelayCoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun awaitCond(timeoutMs: Long = 5_000L, diag: () -> String = { "" }, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(20)
        }
        error("Zeitueberschreitung: ${diag()}")
    }

    private fun params() = Ax25Params(t1Ms = 120L, retry = 1, baud = 0, txOverheadMs = 0L)

    private fun makeCore(name: String, link: RelayLink, scope: CoroutineScope, call: String, relay: Boolean): RealCore {
        val core = RealCore(
            store = Store(tempFolder.newFolder(name)),
            links = { link },
            keepAlive = RELAY_KEEP_ALIVE,
            scope = scope,
            ax25Params = params(),
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = call,
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
                chatRelay = relay,
            ),
        )
        return core
    }

    private fun pump(link: RelayLink, coreCall: String, station: Ax25Station, scope: CoroutineScope) =
        scope.launch(Dispatchers.Default) {
            var idx = 0
            while (isActive) {
                while (idx < link.tx.size) {
                    val frame = link.tx[idx++]
                    if (frame.src.call == coreCall) station.onFrame(frame, System.currentTimeMillis())
                }
                delay(10)
            }
        }

    @Test
    fun defaultSettingsEnableRelayAndStoreKeepsValue() {
        assertTrue(AppSettings().chatRelay)
        val store = Store(tempFolder.newFolder("relay_defaults"))
        assertTrue(store.loadSettings().chatRelay)
        val off = AppSettings(callsign = "DL1AAA-5", chatRelay = false)
        store.saveSettings(off)
        assertEquals(false, store.loadSettings().chatRelay)
    }

    @Test
    fun callerSendsOpenViaHop15GetsOkAndChats() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_caller", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        val remote = RemotePeer(listOf("DL4QB-15"), params(), link)
        var sid = ""
        remote.onLine = { line ->
            val msg = parseRelayLine(line)
            if (msg?.kind == "OPEN" && remote.conn != null) {
                sid = msg.sid
                assertEquals("DL1AAA-5", msg.src)
                assertEquals("DL2XYZ-1", msg.dst)
                assertEquals(listOf("DL4QB-2"), msg.hops)
                remote.station.send(remote.conn!!, (encodeOk(sid, "DL2XYZ-1") + "\n").toByteArray())
            }
        }
        val job = pump(link, "DL1AAA", remote.station, scope)

        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"), "GNOS/1 MESH H1 1 m +DL2XYZ-1/9".toByteArray()))
        core.openChat("DL2XYZ-1", "")
        awaitCond(diag = { "tx=${link.tx.map { "${it.type} ${it.src}>${it.dst} ${it.digis}" }}" }) {
            link.tx.any {
                it.type == "SABM" && it.dst == parseCall("DL4QB-15") &&
                    it.src == parseCall("DL1AAA-5") && it.digis.isEmpty()
            }
        }
        awaitCond(diag = { "heard=${remote.heard} msgs=${core.messages.value.map { it.text }}" }) {
            core.messages.value.any { it.peer == "DL2XYZ-1" && it.text.contains("Relay verbunden") }
        }
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any {
                parseRelayLine(it)?.let { m -> m.kind == "DATA" && m.data.startsWith("GNOS/1 HELLO") } == true
            }
        }
        core.sendChat("DL2XYZ-1", "hallo relay")
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any {
                parseRelayLine(it)?.let { m -> m.kind == "DATA" && m.data == "GNOS/1 CHAT hallo relay" } == true
            }
        }
        remote.station.send(remote.conn!!, (encodeData(sid, "GNOS/1 CHAT antwort") + "\n").toByteArray())
        awaitCond { core.messages.value.any { it.peer == "DL2XYZ-1" && !it.outgoing && it.text == "antwort" } }
        core.closeChat("DL2XYZ-1")
        awaitCond(diag = { "heard=${remote.heard}" }) { remote.heard.any { parseRelayLine(it)?.kind == "CLOSE" } }

        job.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun closeChatDuringRelaySetupDoesNotStartNewAttempt() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_close", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        val remote = RemotePeer(listOf("DL4QB-15"), params(), link)
        val job = pump(link, "DL1AAA", remote.station, scope)
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"), "GNOS/1 MESH H1 1 m +DL2XYZ-1/9".toByteArray()))
        core.openChat("DL2XYZ-1", "")
        awaitCond(diag = { "tx=${link.tx.map { "${it.type} ${it.src}>${it.dst}" }}" }) {
            link.tx.any { it.type == "SABM" && it.dst == parseCall("DL4QB-15") }
        }
        // Relay-Dienst verbunden, OPEN gesendet, aber noch kein OK: "Chat trennen"
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any { parseRelayLine(it)?.kind == "OPEN" }
        }
        val txBefore = link.tx.size
        core.closeChat("DL2XYZ-1")
        delay(800)
        val after = link.tx.drop(txBefore)
        assertTrue("Kein neuer SABM nach Chat trennen: $after", after.none { it.type == "SABM" })
        assertTrue(core.messages.value.none {
            it.peer == "DL2XYZ-1" &&
                (it.text.contains("Relay fehlgeschlagen") || it.text.contains("versuche Via"))
        })

        job.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun closeChatDuringActiveRelayDoesNotReconnect() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_close_ready", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        val remote = RemotePeer(listOf("DL4QB-15"), params(), link)
        val job = pump(link, "DL1AAA", remote.station, scope)
        remote.onLine = { line ->
            val msg = parseRelayLine(line)
            if (msg?.kind == "OPEN" && remote.conn != null) {
                remote.station.send(remote.conn!!, (encodeOk(msg.sid, "DL2XYZ-1") + "\n").toByteArray())
            }
        }
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"), "GNOS/1 MESH H1 1 m +DL2XYZ-1/9".toByteArray()))
        core.openChat("DL2XYZ-1", "")
        awaitCond(diag = { "msgs=${core.messages.value.map { it.text }}" }) {
            core.messages.value.any { it.peer == "DL2XYZ-1" && it.text.contains("Relay verbunden") }
        }
        val txBefore = link.tx.size
        core.closeChat("DL2XYZ-1")
        delay(900)
        val after = link.tx.drop(txBefore)
        assertTrue("Kein neuer SABM nach Chat trennen: $after", after.none { it.type == "SABM" })
        assertTrue(core.messages.value.none {
            it.peer == "DL2XYZ-1" &&
                (it.text.contains("Relay fehlgeschlagen") || it.text.contains("versuche Via"))
        })

        job.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun callerCollectsMultipleRrepsAndPrefersForwarder() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_multi_rrep", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        val openJob = scope.launch { core.openChat("DL2XYZ-1", "") }
        var rid = ""
        awaitCond(diag = { "tx=${link.tx.map { it.info.toString(Charsets.UTF_8) }}" }) {
            val q = link.tx.firstOrNull { it.dst == Address("MESH") &&
                it.info.toString(Charsets.UTF_8).startsWith("GNOS/1 MESH Q1 DL1AAA-5 ") }
            if (q != null) {
                rid = q.info.toString(Charsets.UTF_8).trim().split(' ')[4]
                true
            } else false
        }
        // Zuerst ein Umweg ueber DL1UDO-2, kurz danach der kuerzere Weg ueber den Forwarder.
        link.inject(ui(parseCall("DL1UDO-2"), Address("MESH"),
            "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid c DL1UDO-2,DL4QB-2,DL2XYZ-1".toByteArray()))
        delay(120)
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"),
            "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid c DL4QB-2,DL2XYZ-1".toByteArray()))
        openJob.join()
        awaitCond(diag = { "tx=${link.tx.map { "${it.type} ${it.dst}" }} msgs=${core.messages.value.map { it.text }}" }) {
            link.tx.any { it.type == "SABM" && it.dst == parseCall("DL4QB-15") }
        }
        assertTrue(link.tx.none { it.type == "SABM" && it.dst == parseCall("DL1UDO-15") })
        core.closeChat("DL2XYZ-1")
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun closeChatDuringDsrSearchDoesNotConnectLater() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_close_dsr", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        val openJob = scope.launch { core.openChat("DL2XYZ-1", "") }
        var rid = ""
        awaitCond(diag = { "tx=${link.tx.map { it.info.toString(Charsets.UTF_8) }}" }) {
            val q = link.tx.firstOrNull { it.dst == Address("MESH") &&
                it.info.toString(Charsets.UTF_8).startsWith("GNOS/1 MESH Q1 DL1AAA-5 ") }
            if (q != null) {
                rid = q.info.toString(Charsets.UTF_8).trim().split(' ')[4]
                true
            } else false
        }
        core.closeChat("DL2XYZ-1")
        // Verspaetete RREP nach "Chat trennen": darf keine Verbindung mehr starten.
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"),
            "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid c DL4QB-2,DL2XYZ-1".toByteArray()))
        delay(700)
        assertTrue("Kein SABM nach Chat trennen: ${link.tx}", link.tx.none { it.type == "SABM" })
        openJob.join()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun closeChatDuringDsrFailoverDoesNotConnectLater() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_close_failover", link, scope, "DL1AAA-5", relay = false)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"), "GNOS/1 MESH H1 1 m +DL2XYZ-1/9".toByteArray()))
        core.openChat("DL2XYZ-1", "")
        // Erster Via-Versuch (Digi DL4QB-2) laeuft ohne Antwort in den DSR-Failover.
        var rid = ""
        awaitCond(timeoutMs = 5_000, diag = { "tx=${link.tx.map { "${it.type} ${it.dst} ${it.digis}" }}" }) {
            val q = link.tx.firstOrNull { it.dst == Address("MESH") &&
                it.info.toString(Charsets.UTF_8).startsWith("GNOS/1 MESH Q1 DL1AAA-5 ") }
            if (q != null) {
                rid = q.info.toString(Charsets.UTF_8).trim().split(' ')[4]
                true
            } else false
        }
        val txBefore = link.tx.size
        core.closeChat("DL2XYZ-1")
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"),
            "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid c DL4QB-2,DL2XYZ-1".toByteArray()))
        delay(900)
        val after = link.tx.drop(txBefore)
        assertTrue("Kein neuer SABM nach Chat trennen im Failover: $after", after.none { it.type == "SABM" })
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun closeChatDuringViaFallbackDoesNotRetry() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_close_via", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"), "GNOS/1 MESH H1 1 m +DL2XYZ-1/9".toByteArray()))
        core.openChat("DL2XYZ-1", "")
        awaitCond(timeoutMs = 4_000, diag = { "tx=${link.tx.map { "${it.type} ${it.dst} ${it.digis}" }}" }) {
            link.tx.any {
                it.type == "SABM" && it.dst == parseCall("DL2XYZ-1") &&
                    it.digis.map { d -> d.toString() } == listOf("DL4QB-2")
            }
        }
        val txBefore = link.tx.size
        core.closeChat("DL2XYZ-1")
        delay(800)
        val after = link.tx.drop(txBefore)
        assertTrue("Kein neuer SABM nach Chat trennen: $after", after.none { it.type == "SABM" })
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun callerFallsBackToViaWhenFirstHopDoesNotSupportRelay() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_fallback", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.inject(ui(parseCall("DL4QB-2"), Address("MESH"), "GNOS/1 MESH H1 1 m +DL2XYZ-1/9".toByteArray()))
        core.openChat("DL2XYZ-1", "")
        // Kein Remote antwortet: Relay-SABM an DL4QB-15 laeuft in T1, danach Via-SABM mit Digi DL4QB-2.
        awaitCond(timeoutMs = 4_000, diag = { "tx=${link.tx.map { "${it.type} ${it.src}>${it.dst} ${it.digis}" }}" }) {
            link.tx.any {
                it.type == "SABM" && it.dst == parseCall("DL2XYZ-1") &&
                    it.digis.map { d -> d.toString() } == listOf("DL4QB-2")
            }
        }
        assertTrue(core.messages.value.any {
            it.text.contains("Relay fehlgeschlagen") && it.text.contains("versuche Via DL4QB-2")
        })
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun targetAcceptsOwnRelayAddressDeliversAndReplies() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = makeCore("relay_target", link, scope, "DL1AAA-5", relay = true)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        val remote = RemotePeer(listOf("DL2XYZ-1"), params(), link)
        val job = pump(link, "DL1AAA", remote.station, scope)
        val conn = remote.station.connect(parseCall("DL1AAA-15"), parseCall("DL2XYZ-1"))
        awaitCond(diag = { "tx=${link.tx.map { "${it.type} ${it.src}>${it.dst}" }}" }) {
            link.tx.any { it.type == "UA" && it.src == parseCall("DL1AAA-15") && it.dst == parseCall("DL2XYZ-1") }
        }
        val open = encodeOpen("abcd1234", "DL2XYZ-1", "DL1AAA-5", emptyList())
        remote.station.send(conn, (open + "\n").toByteArray())
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any { parseRelayLine(it)?.kind == "OK" }
        }
        assertTrue(core.messages.value.any {
            it.peer == "DL2XYZ-1" && it.text.contains("Relay-Verbindung von DL2XYZ-1 angenommen")
        })
        remote.station.send(conn, (encodeData("abcd1234", "GNOS/1 HELLO DL2XYZ-1 handy caps=typing") + "\n").toByteArray())
        remote.station.send(conn, (encodeData("abcd1234", "GNOS/1 CHAT hallo handy") + "\n").toByteArray())
        awaitCond { core.messages.value.any { it.peer == "DL2XYZ-1" && !it.outgoing && it.text == "hallo handy" } }
        core.sendChat("DL2XYZ-1", "antwort vom handy")
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any {
                parseRelayLine(it)?.let { m -> m.kind == "DATA" && m.data == "GNOS/1 CHAT antwort vom handy" } == true
            }
        }
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any {
                parseRelayLine(it)?.let { m -> m.kind == "DATA" && m.data.startsWith("GNOS/1 HELLO DL1AAA-5") } == true
            }
        }
        remote.station.send(conn, (encodeClose("abcd1234") + "\n").toByteArray())
        awaitCond {
            core.conversations.value.firstOrNull { it.peer == "DL2XYZ-1" }?.state == PeerState.DISCONNECTED
        }

        job.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun callerWithDefaultChatRelayUsesFourNodeChainViaRrepAndChats() = runBlocking {
        val link = RelayLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("relay_chain_default")),
            links = { link },
            keepAlive = RELAY_KEEP_ALIVE,
            scope = scope,
            ax25Params = params(),
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        // Ohne explizite chatRelay-Angabe greift der Default (true)
        core.saveSettings(
            AppSettings(
                callsign = "DL1AAA-5",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        assertTrue(core.settings.value.chatRelay)
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        val remote = RemotePeer(listOf("DL4QB-15"), params(), link)
        var sid = ""
        remote.onLine = { line ->
            val msg = parseRelayLine(line)
            if (msg?.kind == "OPEN" && remote.conn != null) {
                sid = msg.sid
                assertEquals("DL1AAA-5", msg.src)
                assertEquals("DL2XYZ-1", msg.dst)
                assertEquals(4, msg.ttl)
                assertEquals(listOf("DL4QB-2", "DL3QB-3", "DL4QB-4"), msg.hops)
                remote.station.send(remote.conn!!, (encodeOk(sid, "DL2XYZ-1") + "\n").toByteArray())
            }
        }
        val job = pump(link, "DL1AAA", remote.station, scope)

        // openChat loest DSR-RREQ aus; RREP liefert 4-Knoten-Pfad (3 Zwischenknoten)
        val openJob = scope.launch { core.openChat("DL2XYZ-1", "") }
        var rreqText = ""
        awaitCond(diag = { "tx=${link.tx.map { it.info.toString(Charsets.UTF_8) }}" }) {
            val found = link.tx.firstOrNull { frame ->
                frame.dst == Address("MESH") &&
                    frame.info.toString(Charsets.UTF_8).startsWith("GNOS/1 MESH Q1 DL1AAA-5 ")
            }
            if (found != null) {
                rreqText = found.info.toString(Charsets.UTF_8).trim()
                true
            } else {
                false
            }
        }
        val rid = rreqText.split(' ')[4]
        link.inject(
            ui(
                parseCall("DL4QB-2"),
                Address("MESH"),
                "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid - DL4QB-2,DL3QB-3,DL4QB-4,DL2XYZ-1".toByteArray(),
            ),
        )
        openJob.join()

        awaitCond(diag = { "tx=${link.tx.map { "${it.type} ${it.src}>${it.dst} ${it.digis}" }}" }) {
            link.tx.any {
                it.type == "SABM" && it.dst == parseCall("DL4QB-15") &&
                    it.src == parseCall("DL1AAA-5") && it.digis.isEmpty()
            }
        }
        awaitCond(diag = { "heard=${remote.heard} msgs=${core.messages.value.map { it.text }}" }) {
            core.messages.value.any { it.peer == "DL2XYZ-1" && it.text.contains("Relay verbunden") }
        }
        core.sendChat("DL2XYZ-1", "hallo 4-knoten-kette")
        awaitCond(diag = { "heard=${remote.heard}" }) {
            remote.heard.any {
                parseRelayLine(it)?.let { m -> m.kind == "DATA" && m.data == "GNOS/1 CHAT hallo 4-knoten-kette" } == true
            }
        }
        remote.station.send(remote.conn!!, (encodeData(sid, "GNOS/1 CHAT antwort 4-knoten") + "\n").toByteArray())
        awaitCond { core.messages.value.any { it.peer == "DL2XYZ-1" && !it.outgoing && it.text == "antwort 4-knoten" } }
        core.closeChat("DL2XYZ-1")
        awaitCond(diag = { "heard=${remote.heard}" }) { remote.heard.any { parseRelayLine(it)?.kind == "CLOSE" } }

        job.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }
}
