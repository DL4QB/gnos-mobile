package de.gnos.mobile.core

import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.SMTP_SSID
import de.gnos.mobile.protocol.gnos.BcDel
import de.gnos.mobile.protocol.gnos.Broadcast
import de.gnos.mobile.protocol.gnos.ChatSession
import de.gnos.mobile.protocol.gnos.LineFeeder
import de.gnos.mobile.protocol.gnos.Mail
import de.gnos.mobile.protocol.gnos.MercuryMailReceiver
import de.gnos.mobile.protocol.gnos.MailSender
import de.gnos.mobile.protocol.link.Ax25Connection
import de.gnos.mobile.protocol.link.Ax25Listener
import de.gnos.mobile.protocol.link.Ax25Params
import de.gnos.mobile.protocol.link.Ax25Station
import de.gnos.mobile.ui.mailStateLabel
import de.gnos.mobile.protocol.parseCall
import de.gnos.mobile.protocol.sabm
import de.gnos.mobile.protocol.ua
import de.gnos.mobile.protocol.ui
import de.gnos.mobile.radio.AudioModemLink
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
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.Deflater

private class FakeRadioLink : RadioLink {
    val txFrames = CopyOnWriteArrayList<Frame>()
    private val rxChannel = Channel<ByteArray>(Channel.UNLIMITED)
    private val rxLevelChannel = Channel<Int>(Channel.UNLIMITED)
    override val received: Flow<ByteArray> = rxChannel.receiveAsFlow()
    override val rxLevels: Flow<Int> = rxLevelChannel.receiveAsFlow()
    override val state = MutableStateFlow<LinkState>(LinkState.Closed)
    var openCount = 0
    var closeCount = 0
    var lastRxLevelPercent = 100
    var lastTxLevelPercent = 50

    override suspend fun open() {
        openCount += 1
        state.value = LinkState.Ready
    }

    override suspend fun send(frames: List<ByteArray>): Boolean {
        frames.forEach { raw -> txFrames.add(Frame.fromBytes(raw)) }
        return true
    }

    override fun updateAudioLevels(rxLevelPercent: Int, txLevelPercent: Int) {
        lastRxLevelPercent = rxLevelPercent
        lastTxLevelPercent = txLevelPercent
    }

    override fun close() {
        closeCount += 1
        state.value = LinkState.Closed
    }

    fun injectRx(frame: Frame) {
        rxChannel.trySend(frame.toBytes())
    }

    fun injectRxLevel(level: Int) {
        rxLevelChannel.trySend(level)
    }
}

private val NO_KEEP_ALIVE = object : KeepAlive {
    override fun start(microphone: Boolean, text: String) {}
    override fun update(text: String) {}
    override fun stop() {}
}

@OptIn(ExperimentalCoroutinesApi::class)
class RealCoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun awaitCond(
        timeoutMs: Long = 5_000L,
        diag: () -> String = { "" },
        cond: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(20)
        }
        error("Zeitueberschreitung beim Warten auf Bedingung: ${diag()}")
    }

    @Test
    fun shutdownDisconnectsLinkAndStopsKeepAlive() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        var starts = 0
        var stops = 0
        val keepAlive = object : KeepAlive {
            override fun start(microphone: Boolean, text: String) { starts += 1 }
            override fun update(text: String) {}
            override fun stop() { stops += 1 }
        }
        val core = RealCore(
            store = Store(tempFolder.newFolder("shutdown")),
            links = { link },
            keepAlive = keepAlive,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        assertTrue(starts >= 1)

        core.shutdown()

        assertEquals(LinkState.Closed, core.link.value)
        assertEquals(1, link.closeCount)
        assertTrue(stops >= 1)
        scope.cancel()
    }

    @Test
    fun resendFailedMailKeepsSameId() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("resend")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        // Ohne Verbindung schlaegt sendMail fehl
        core.sendMail("DL2XYZ", "Betreff", "Inhalt")
        awaitCond { core.mails.value.firstOrNull()?.state == MailState.FAILED }
        val failedId = core.mails.value.first().id

        // Jetzt verbinden und mit gleicher ID erneut senden
        core.connectLink()
        awaitCond(diag = { "link=${core.link.value}, status=${core.mailStatus.value}" }) {
            core.link.value == LinkState.Ready
        }
        core.resendMail(failedId)
        awaitCond {
            core.mails.value.firstOrNull()?.state == MailState.SENDING &&
                link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB-2") }
        }
        assertEquals(1, core.mails.value.size)
        assertEquals(failedId, core.mails.value.first().id)

        // Erneutes Aufrufen waehrend SENDING hat keine Wirkung
        val sabmBefore = link.txFrames.count { it.type == "SABM" }
        core.resendMail(failedId)
        delay(80)
        assertEquals(sabmBefore, link.txFrames.count { it.type == "SABM" })

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun bcDelRemovesRevokedBroadcastAndBlocksReAdd() = runBlocking {
        val link = FakeRadioLink()
        val dir = tempFolder.newFolder("bcdel")
        val store = Store(dir)
        val testPub = ByteArray(32) { i ->
            "03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8".substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = store,
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            bcDelParser = { line -> BcDel.parseRevoke(line, testPub) },
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                notifyBroadcasts = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        link.injectRx(
            ui(parseCall("DL2XYZ"), Address("BEACON"), Broadcast.info("DL2XYZ", "Hallo 1").toByteArray()),
        )
        link.injectRx(
            ui(parseCall("DL2XYZ"), Address("BEACON"), Broadcast.info("DL2XYZ", "Hallo 2").toByteArray()),
        )
        awaitCond { core.broadcasts.value.size == 2 }

        // Ungueltige Signatur darf nichts loeschen
        link.injectRx(
            ui(
                parseCall("DL2XYZ"),
                Address("BEACON"),
                "GNOS/1 BCDEL DL2XYZ c3611d2ebe72b80d PrZeoo1jqOS&~;v>x{qRv~n4JJo%n2<A{{rj_2El6_5q<S=Y5Vw`(9z1tHw+<mjUjH_fEFUyy3ol1DxQ"
                    .toByteArray(),
            ),
        )
        delay(100)
        assertEquals(2, core.broadcasts.value.size)

        // Gueltiger Widerruf entfernt den passenden Rundruf
        val line = "GNOS/1 BCDEL DL2XYZ c3611d2ebe72b80d " +
            "PrZeoo1jqOS&~;v>x{qRv~n4JJo%n2<A{{rj_2El6_5q<S=Y5Vw`(9z1tHw+<mjUjH_fEFUyy3ol1DxR"
        link.injectRx(ui(parseCall("DL2XYZ"), Address("BEACON"), line.toByteArray()))
        awaitCond(diag = { "broadcasts=${core.broadcasts.value}, status=${core.broadcastStatus.value}" }) {
            core.broadcasts.value.size == 1
        }
        assertEquals("Hallo 2", core.broadcasts.value.single().text)
        assertEquals("Rundruf von DL2XYZ widerrufen", core.broadcastStatus.value)
        assertEquals(1, store.loadBroadcasts().size)
        val revoked = store.loadRevokedBroadcasts()
        assertTrue(revoked.containsKey("c3611d2ebe72b80d"))

        // Erneuter Empfang des widerrufenen Texts wird nicht aufgenommen
        link.injectRx(
            ui(parseCall("DL2XYZ"), Address("BEACON"), Broadcast.info("DL2XYZ", "Hallo 1").toByteArray()),
        )
        delay(100)
        assertEquals(1, core.broadcasts.value.size)

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun notificationsOnlyInBackgroundAndRespectBroadcastToggle() = runBlocking {
        val link = FakeRadioLink()
        var foreground = true
        val notices = CopyOnWriteArrayList<Pair<String, String>>()
        val tones = CopyOnWriteArrayList<MessageTone>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("notify")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            notifier = { title, text -> notices.add(title to text) },
            tone = { kind -> tones.add(kind) },
            isForeground = { foreground },
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                notifyBroadcasts = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond(diag = { "link=${core.link.value}, status=${core.mailStatus.value}" }) {
            core.link.value == LinkState.Ready
        }

        // Im Vordergrund: Rundruf loest nichts aus
        link.injectRx(
            ui(parseCall("DL2XYZ"), Address("BEACON"), Broadcast.info("DL2XYZ", "Hallo 1").toByteArray()),
        )
        awaitCond { core.broadcasts.value.size == 1 }
        assertTrue(notices.isEmpty())
        assertTrue(tones.isEmpty())

        // Im Hintergrund, aber Rundruf-Schalter aus: weiter keine Benachrichtigung
        foreground = false
        link.injectRx(
            ui(parseCall("DL2XYZ"), Address("BEACON"), Broadcast.info("DL2XYZ", "Hallo 2").toByteArray()),
        )
        awaitCond { core.broadcasts.value.size == 2 }
        assertTrue(notices.isEmpty())
        assertTrue(tones.isEmpty())

        // Schalter an: Rundruf benachrichtigt im Hintergrund
        core.saveSettings(core.settings.value.copy(notifyBroadcasts = true))
        delay(50)
        link.injectRx(
            ui(parseCall("DL2XYZ"), Address("BEACON"), Broadcast.info("DL2XYZ", "Hallo 3").toByteArray()),
        )
        awaitCond { notices.any { it.first == "Rundruf von DL2XYZ" && it.second == "Hallo 3" } }
        awaitCond { tones.contains(MessageTone.BROADCAST) }

        // Eingehende Chat-Verbindung simuliert ueber Ax25Station
        var remoteConn: Ax25Connection? = null
        var activeSender: MailSender? = null
        val remoteStation = Ax25Station(
            localAddresses = listOf(parseCall("DL3AAA")),
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    remoteConn = conn
                }
                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    activeSender?.onData(bytes)
                }
                override fun disconnected(conn: Ax25Connection, reason: String) {}
            },
        )
        val chatJob = launch(Dispatchers.Default) {
            // Rahmen von core an remoteStation weiterleiten
            var idx = 0
            while (isActive) {
                while (idx < link.txFrames.size) {
                    val f = link.txFrames[idx++]
                    if (f.src == parseCall("DL1ABC-1") || f.src == Address("DL1ABC", SMTP_SSID)) {
                        remoteStation.onFrame(f, System.currentTimeMillis())
                    }
                }
                delay(15)
            }
        }
        val conn = remoteStation.connect(parseCall("DL1ABC-1"), parseCall("DL3AAA"))
        awaitCond { remoteConn != null }
        val remoteChat = ChatSession("DL3AAA", "pc", "DL1ABC-1", { remoteStation.send(conn, it) })
        remoteChat.sendHello()
        remoteChat.sendChat("Servus aus der Luft")
        awaitCond { notices.any { it.first == "Chat von DL3AAA" && it.second == "Servus aus der Luft" } }

        // Vordergrund wieder aktiv -> keine Benachrichtigung mehr, aber Ton
        foreground = true
        val countBefore = notices.size
        remoteChat.sendChat("Im Vordergrund")
        awaitCond { core.messages.value.any { it.text == "Im Vordergrund" } }
        assertEquals(countBefore, notices.size)
        awaitCond { tones.contains(MessageTone.CHAT) }

        // Mail-Zustellung im Hintergrund ueber die bestehende Verbindung
        foreground = false
        val smtpSender = MailSender("DL3AAA") { remoteStation.send(conn, it) }
        activeSender = smtpSender
        smtpSender.sendMail(Mail("DL3AAA", "DL1ABC-1", "Testbetreff", "Mailtext", "msg-notify-1"), resume = false)
        awaitCond(diag = { "notices=$notices, mails=${core.mails.value}, status=${core.mailStatus.value}" }) {
            notices.any { it.first == "Neue Mail von DL3AAA" && it.second == "Testbetreff" }
        }

        chatJob.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun chatTypingExchangeThrottledVisibleAndBackwardCompatible() = runBlocking {
        val link = FakeRadioLink()
        var nowMs = 1_700_000_000_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("typing")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            clockMs = { nowMs },
            typingTtlMs = 400L,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        var remoteConn: Ax25Connection? = null
        var remoteChat: ChatSession? = null
        val remoteStation = Ax25Station(
            localAddresses = listOf(parseCall("DL3AAA")),
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) { remoteConn = conn }
                override fun data(conn: Ax25Connection, bytes: ByteArray) { remoteChat?.onData(bytes) }
                override fun disconnected(conn: Ax25Connection, reason: String) {}
            },
        )
        val pump = launch(Dispatchers.Default) {
            var idx = 0
            while (isActive) {
                while (idx < link.txFrames.size) {
                    val frame = link.txFrames[idx++]
                    if (frame.src == parseCall("DL1ABC-1")) {
                        remoteStation.onFrame(frame, System.currentTimeMillis())
                    }
                }
                delay(15)
            }
        }
        val conn = remoteStation.connect(parseCall("DL1ABC-1"), parseCall("DL3AAA"))
        awaitCond { remoteConn != null }
        var remoteTyping = 0
        val chat = ChatSession("DL3AAA", "pc", "DL1ABC-1", { remoteStation.send(conn, it) })
        chat.onTyping = { remoteTyping += 1 }
        remoteChat = chat
        chat.sendHello()
        awaitCond(diag = { "tx=${link.txFrames.map { String(it.info, Charsets.UTF_8) }}" }) {
            link.txFrames.any {
                it.type == "I" && String(it.info, Charsets.UTF_8).contains("GNOS/1 HELLO") &&
                    String(it.info, Charsets.UTF_8).contains("caps=") &&
                    String(it.info, Charsets.UTF_8).contains("typing")
            }
        }

        // Lokal tippen: erstes Signal sofort, weitere Tastendruecke innerhalb 10 s nicht
        core.notifyChatTyping("DL3AAA")
        awaitCond { remoteTyping == 1 }
        core.notifyChatTyping("DL3AAA")
        delay(100)
        assertEquals(1, remoteTyping)
        nowMs += 10_001L
        core.notifyChatTyping("DL3AAA")
        awaitCond { remoteTyping == 2 }
        val typingFrames = link.txFrames.count {
            it.type == "I" && String(it.info, Charsets.UTF_8).contains("GNOS/1 TYPING")
        }
        assertEquals(2, typingFrames)

        // Gegenstelle tippt: Indikator erscheint, Chatzeile loescht ihn sofort
        chat.sendTyping()
        awaitCond { "DL3AAA" in core.typingPeers.value }
        chat.sendChat("Hallo")
        awaitCond { core.messages.value.any { it.text == "Hallo" } }
        awaitCond { "DL3AAA" !in core.typingPeers.value }

        // Erneut tippen: Anzeige laeuft nach TTL wieder ab
        chat.sendTyping()
        awaitCond { "DL3AAA" in core.typingPeers.value }
        awaitCond(timeoutMs = 5_000L) { "DL3AAA" !in core.typingPeers.value }

        // Alte Gegenstelle ohne Cap: kein Schreib-Signal
        chat.sendLine("GNOS/1 HELLO DL3AAA pc caps=zlib,box")
        delay(200)
        nowMs += 10_001L
        core.notifyChatTyping("DL3AAA")
        delay(250)
        assertEquals(
            typingFrames,
            link.txFrames.count {
                it.type == "I" && String(it.info, Charsets.UTF_8).contains("GNOS/1 TYPING")
            },
        )

        pump.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun digipeaterPathAppliedToForwarderAndCustomChat() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("digi")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                forwarderPath = "DB0AAA, DB0BBB-1",
                interfaceType = InterfaceType.DIGIRIG,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond(diag = { "link=${core.link.value}, status=${core.mailStatus.value}" }) {
            core.link.value == LinkState.Ready
        }

        // MAILQ nutzt Weg zum Forwarder
        core.fetchMail()
        awaitCond(diag = {
            "link=${core.link.value}, status=${core.mailStatus.value}, tx=${link.txFrames.size}, mon=${core.monitor.value}"
        }) { link.txFrames.any { it.type == "UI" && it.dst == parseCall("DL4QB-2") } }
        val mailqFrame = link.txFrames.first { it.type == "UI" && it.dst == parseCall("DL4QB-2") }
        assertEquals(listOf(parseCall("DB0AAA"), parseCall("DB0BBB-1")), mailqFrame.digis)

        // Rundruf nutzt Weg zum Forwarder
        core.sendBroadcast("Testrundruf")
        awaitCond { link.txFrames.any { it.type == "UI" && it.dst == Address("BEACON") } }
        val bcFrame = link.txFrames.first { it.type == "UI" && it.dst == Address("BEACON") }
        assertEquals(listOf(parseCall("DB0AAA"), parseCall("DB0BBB-1")), bcFrame.digis)

        // Chat zum Forwarder nutzt Weg zum Forwarder
        core.openChat("DL4QB-2")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB-2") } }
        val fwdSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB-2") }
        assertEquals(listOf(parseCall("DB0AAA"), parseCall("DB0BBB-1")), fwdSabm.digis)

        // Chat zu anderer Station mit eigenem Weg
        core.openChat("DL2XYZ", "DB0CCC-2")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL2XYZ") } }
        val chatSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL2XYZ") }
        assertEquals(listOf(parseCall("DB0CCC-2")), chatSabm.digis)

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun beaconTimingFormatPathTxLockAndCleanStop() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("beacon")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60L,
            beaconIntervalMs = 120L,
        )
        // Funk mit txAllowed = false: Bake darf nicht gesendet werden
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                forwarderPath = "DB0AAA",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = false,
                beaconEnabled = true,
            ),
        )
        core.connectLink()
        awaitCond(diag = { "link=${core.link.value}, status=${core.mailStatus.value}" }) {
            core.link.value == LinkState.Ready
        }
        delay(180)
        assertEquals(0, link.txFrames.size)

        // Senden erlauben: Bake erscheint mit exaktem Text und Weg
        core.saveSettings(core.settings.value.copy(txAllowed = true))
        awaitCond { link.txFrames.count { it.type == "UI" && it.dst == Address("BEACON") } >= 2 }
        val beacons = link.txFrames.filter { it.type == "UI" && it.dst == Address("BEACON") }
        assertEquals("GNOS/1 BEACON DL1ABC-1 QRV mobil", beacons[0].info.toString(Charsets.UTF_8))
        assertEquals(parseCall("DL1ABC-1"), beacons[0].src)
        assertEquals(listOf(parseCall("DB0AAA")), beacons[0].digis)

        // Trennen beendet den Timer sauber
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        val countAfterStop = link.txFrames.size
        delay(220)
        assertEquals(countAfterStop, link.txFrames.size)
        scope.cancel()
    }

    @Test
    fun chatFileRespectsTxLockAndMaxSize() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("chatfile")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        // Ohne Sende-Erlaubnis darf keine Datei gesendet werden
        core.sendChatFile("DL2XYZ", "test.bin", byteArrayOf(1, 2, 3))
        awaitCond { core.messages.value.any { it.file?.state == FileTransferState.FAILED } }
        assertEquals(0, link.txFrames.size)

        // Uebergrosse Datei (> 10 kB) wird sofort abgelehnt
        core.saveSettings(core.settings.value.copy(txAllowed = true))
        core.sendChatFile("DL2XYZ", "gross.bin", ByteArray(MAX_CHAT_FILE_BYTES + 1))
        awaitCond {
            core.messages.value.any {
                it.file?.name == "gross.bin" && it.file?.state == FileTransferState.FAILED
            }
        }
        assertEquals(0, link.txFrames.size)

        // Gueltige ausgehende Sprachnachricht (.c2) legt Bytes fuer Wiedergabe in Shared-Ablage
        val voiceBytes = de.gnos.mobile.protocol.gnos.Codec2Audio.wrap(ByteArray(8 * 10) { it.toByte() })
        core.sendChatFile("DL2XYZ", "voice-12345.c2", voiceBytes)
        awaitCond {
            core.messages.value.any { it.file?.name == "voice-12345.c2" }
        }
        val voiceFile = core.messages.value.first { it.file?.name == "voice-12345.c2" }.file!!
        assertTrue(voiceFile.storedName.isNotBlank())
        assertTrue(voiceBytes.contentEquals(core.readSharedFile(voiceFile.storedName)))

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun mheardCapturesRxFramesAndBatchesPersistence() = runBlocking {
        val dir = tempFolder.newFolder("mheard_core")
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(dir),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            mheardSaveDelayMs = 250L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        // Eigenes Rufzeichen (exakt) wird ausgelassen; andere SSID wird erfasst
        link.injectRx(ui(parseCall("DL1ABC-1"), Address("BEACON"), "GNOS/1 BEACON DL1ABC-1".toByteArray()))
        link.injectRx(ui(parseCall("DL1ABC-2"), Address("BEACON"), "Test-Bake".toByteArray()))

        // Bake ueber Digipeater: nur DB0AAA hat cBit=true (wiederholt), DB0BBB hat cBit=false
        val repeated = Address("DB0AAA", 0, cBit = true)
        val unrepeated = Address("DB0BBB", 0, cBit = false)
        link.injectRx(
            ui(
                parseCall("DL4QB-2"),
                Address("BEACON"),
                "GNOS/1 BEACON DL4QB-2 QRV".toByteArray(),
                digis = listOf(repeated, unrepeated),
            ),
        )
        // Zweiter Rahmen von DL4QB-2 ohne Bake und direkt: Anzahl steigt, Bakentext bleibt
        link.injectRx(sabm(parseCall("DL4QB-2"), parseCall("DL9ZZZ")))

        // GNOS/1 MHEARD-Zeile anderer Station wird nicht uebernommen
        link.injectRx(
            ui(
                parseCall("DL2XYZ"),
                Address("BEACON"),
                "GNOS/1 MHEARD DL9AAA 10".toByteArray(),
            ),
        )

        awaitCond { core.mheard.value.size == 3 }
        val ukwDl4qb = core.mheard.value.first { it.call == "DL4QB-2" && it.medium == MHeardMedium.UKW }
        assertEquals(2, ukwDl4qb.count)
        assertEquals("", ukwDl4qb.path)
        assertEquals("GNOS/1 BEACON DL4QB-2 QRV", ukwDl4qb.beaconText)

        val dl2xyz = core.mheard.value.first { it.call == "DL2XYZ" }
        assertEquals("", dl2xyz.beaconText)
        assertTrue(core.mheard.value.none { it.call == "DL9AAA" })
        assertTrue(core.mheard.value.none { it.call == "DL1ABC-1" })
        assertTrue(core.mheard.value.any { it.call == "DL1ABC-2" })

        // Nach Buendelungs-Verzoegerung ist die Datei gespeichert
        val mheardFile = java.io.File(dir, "mheard.dat")
        awaitCond { mheardFile.isFile && Store(dir).loadMHeard().size == 3 }

        // Wechsel auf HAMNET: gleicher Absender ergibt eigenen HAMNET-Eintrag
        core.saveSettings(core.settings.value.copy(interfaceType = InterfaceType.HAMNET))
        awaitCond { core.link.value == LinkState.Closed }
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        link.injectRx(
            ui(
                parseCall("DL4QB-2"),
                Address("BEACON"),
                "HAMNET Bake".toByteArray(),
                digis = listOf(Address("DB0HAM", 1, cBit = true)),
            ),
        )
        awaitCond { core.mheard.value.size == 4 }
        val hamnetDl4qb = core.mheard.value.first { it.call == "DL4QB-2" && it.medium == MHeardMedium.HAMNET }
        assertEquals("DB0HAM-1", hamnetDl4qb.path)
        assertEquals("HAMNET Bake", hamnetDl4qb.beaconText)

        // Trennen sichert gepufferte Aenderungen sofort, keine Aussendung
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        assertEquals(4, Store(dir).loadMHeard().size)
        // HAMNET sendet beim Verbinden ein Mesh-HELLO; keine Funk-/Nutzdaten
        assertEquals(0, link.txFrames.count { it.dst != Address("MESH") })

        // Leeren loescht Liste und Datei
        core.clearMHeard()
        awaitCond { core.mheard.value.isEmpty() && Store(dir).loadMHeard().isEmpty() }
        scope.cancel()
    }

    @Test
    fun selectMailCandidatesFiltersByMediumAgeOwnBaseForwarderAndGnos() = runBlocking {
        val dir = tempFolder.newFolder("candidates")
        val nowMs = 2_000_000_000L
        val store = Store(dir)
        store.saveMHeard(
            listOf(
                MHeardEntry("DL2AAA-1", MHeardMedium.UKW, nowMs - 10_000L, isGnos = true),
                MHeardEntry("DL2BBB-1", MHeardMedium.UKW, nowMs - 20_000L, isGnos = true),
                MHeardEntry("DL2CCC-1", MHeardMedium.UKW, nowMs - 30_000L, isGnos = true),
                MHeardEntry("DL2DDD-1", MHeardMedium.UKW, nowMs - 40_000L, isGnos = true),
                // Ausgeschlossen: anderes Medium, zu alt, eigenes Grundrufzeichen, Forwarder, kein GNOS
                MHeardEntry("DL3HAM-1", MHeardMedium.HAMNET, nowMs - 5_000L, isGnos = true),
                MHeardEntry("DL3OLD-1", MHeardMedium.UKW, nowMs - 31 * 60_000L, isGnos = true),
                MHeardEntry("DL1ABC-5", MHeardMedium.UKW, nowMs - 5_000L, isGnos = true),
                MHeardEntry("DL4QB-2", MHeardMedium.UKW, nowMs - 5_000L, isGnos = true),
                MHeardEntry("DL3NON-1", MHeardMedium.UKW, nowMs - 5_000L, isGnos = false),
            ),
        )
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = store,
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            clockMs = { nowMs },
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        val candidates = core.selectMailCandidates("DL4QB-2", nowMs)
        assertEquals(listOf("DL2AAA-1", "DL2BBB-1", "DL2CCC-1"), candidates)
        scope.cancel()
    }

    @Test
    fun mailFallbackTriesThreeSabmsAndHandsOverToNewestHeardGnosStation() = runBlocking {
        val dir = tempFolder.newFolder("mail_fallback")
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(dir),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            ax25Params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0),
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                forwarderPath = "DB0DIG",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        // Nicht-GNOS-Station, aeltere GNOS-Station (DL3BBB) und neueste GNOS-Station (DL2AAA)
        link.injectRx(ui(parseCall("DL9NON"), Address("BEACON"), "APRS Test".toByteArray()))
        link.injectRx(ui(parseCall("DL3BBB"), Address("BEACON"), "GNOS/1 BEACON DL3BBB".toByteArray()))
        delay(20)
        link.injectRx(ui(parseCall("DL2AAA"), Address("BEACON"), "GNOS/1 BEACON DL2AAA".toByteArray()))
        awaitCond { core.mheard.value.size == 3 }

        // Gegenstelle DL2AAA nimmt Mails ueber ChatSession an und quittiert mit MAILOK
        var receivedMail: Mail? = null
        val statuses = mutableListOf<String>()
        val statusJob = scope.launch { core.mailStatus.collect { if (it.isNotEmpty()) statuses.add(it) } }
        var remoteConn: Ax25Connection? = null
        lateinit var remoteStation: Ax25Station
        var remoteFeeder: LineFeeder? = null
        var remoteMailRx: MercuryMailReceiver? = null
        remoteStation = Ax25Station(
            localAddresses = listOf(parseCall("DL2AAA")),
            params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0),
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    remoteConn = conn
                    val sendBytes: (ByteArray) -> Unit = { bytes -> remoteStation.send(conn, bytes) }
                    val rx = MercuryMailReceiver("DL2AAA", sendBytes, baseCalls = setOf("DL9ZZZ")).apply {
                        onMail = { mail -> receivedMail = mail }
                    }
                    remoteMailRx = rx
                    remoteFeeder = LineFeeder()
                    sendBytes("GNOS/1 HELLO DL2AAA relais caps=zlib,box\n".toByteArray())
                }

                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    remoteFeeder?.feed(bytes) { line ->
                        if (line.startsWith("GNOS/1 MAIL ")) {
                            remoteMailRx?.mail(line.removePrefix("GNOS/1 MAIL "))
                        }
                    }
                }

                override fun disconnected(conn: Ax25Connection, reason: String) {
                    if (remoteConn == conn) remoteConn = null
                }
            },
        )
        // Alle von der App gesendeten Rahmen mitschneiden und DL2AAA-Rahmen zustellen
        val forwardedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val pumpRemote = scope.launch {
            while (isActive) {
                while (forwardedCount.get() < link.txFrames.size) {
                    val idx = forwardedCount.getAndIncrement()
                    val frame = link.txFrames[idx]
                    if (frame.dst == parseCall("DL2AAA")) {
                        remoteStation.onFrame(frame, System.currentTimeMillis())
                    }
                }
                remoteStation.tick(System.currentTimeMillis())
                delay(20)
            }
        }

        core.sendMail("DL9ZZZ", "Ersatzweg", "Hallo ueber Ersatzstation")
        awaitCond(timeoutMs = 15_000) {
            core.mails.value.any { it.subject == "Ersatzweg" && it.state == MailState.SENT }
        }

        val mail = core.mails.value.first { it.subject == "Ersatzweg" }
        assertEquals("DL2AAA", mail.forwardedVia)
        assertEquals("an DL2AAA zur Weiterleitung übergeben", mailStateLabel(mail))
        assertEquals("DL9ZZZ", receivedMail?.to)
        assertEquals(mail.id, receivedMail?.msgid)

        val txDecoded = link.txFrames
        val forwarderSabms = txDecoded.filter { it.type == "SABM" && it.dst == parseCall("DL4QB-2") }
        assertEquals(3, forwarderSabms.size)
        assertTrue(forwarderSabms.all { it.digis.map { d -> d.toString() } == listOf("DB0DIG") })

        val candidateSabms = txDecoded.filter { it.type == "SABM" && it.dst == parseCall("DL2AAA") }
        assertTrue(candidateSabms.isNotEmpty())
        assertTrue(candidateSabms.all { it.digis.isEmpty() })
        assertTrue(statuses.any { it.contains("DL4QB-2 nicht erreichbar, versuche DL2AAA") })

        pumpRemote.cancel()
        statusJob.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun noFallbackWhenReachableForwarderRefusesTheMail() = runBlocking {
        val dir = tempFolder.newFolder("mail_refused")
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0)
        val core = RealCore(
            store = Store(dir),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.injectRx(ui(parseCall("DL2AAA"), Address("BEACON"), "GNOS/1 BEACON DL2AAA".toByteArray()))
        awaitCond { core.mheard.value.size == 1 }

        // Der Forwarder antwortet auf SABM und lehnt die Mail ab
        lateinit var forwarder: Ax25Station
        val feeder = LineFeeder()
        var refused = false
        forwarder = Ax25Station(
            localAddresses = listOf(parseCall("DL4QB-2")),
            params = params,
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                private var conn: Ax25Connection? = null
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    this.conn = conn
                    forwarder.send(conn, "GNOS/1 HELLO DL4QB-2 test caps=zlib,box\n".toByteArray())
                }

                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    feeder.feed(bytes) { line ->
                        if (line.startsWith("GNOS/1 MAIL ") && !refused) {
                            refused = true
                            forwarder.send(conn, "GNOS/1 MAILERR bm8\n".toByteArray())
                        }
                    }
                }

                override fun disconnected(conn: Ax25Connection, reason: String) = Unit
            },
        )
        var handled = 0
        val pump = scope.launch {
            while (isActive) {
                while (handled < link.txFrames.size) {
                    val frame = link.txFrames[handled++]
                    if (frame.dst == parseCall("DL4QB-2")) forwarder.onFrame(frame, System.currentTimeMillis())
                }
                forwarder.tick(System.currentTimeMillis())
                delay(20)
            }
        }

        core.sendMail("DL9ZZZ", "Abgelehnt", "Text")
        awaitCond(timeoutMs = 15_000) {
            core.mails.value.any { it.subject == "Abgelehnt" && it.state == MailState.FAILED }
        }
        assertTrue(refused)
        assertEquals(0, link.txFrames.count { it.type == "SABM" && it.dst == parseCall("DL2AAA") })

        pump.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun mailFallbackRespectsTxLock() = runBlocking {
        val dir = tempFolder.newFolder("mail_txlock")
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(dir),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.injectRx(ui(parseCall("DL2AAA"), Address("BEACON"), "GNOS/1 BEACON DL2AAA".toByteArray()))
        awaitCond { core.mheard.value.size == 1 }

        core.sendMail("DL9ZZZ", "Gesperrt", "Darf nicht senden")
        awaitCond { core.mails.value.any { it.subject == "Gesperrt" && it.state == MailState.FAILED } }
        assertEquals(0, link.txFrames.size)
        assertTrue(core.mailStatus.value.contains("Senden gesperrt"))

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun outgoingChatCoalescesHelloAndQueuedMessagesIntoSingleFrame() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("coalesce_chat")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        core.sendChat("DL4QB", "Hallo von unterwegs")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB") } }
        link.injectRx(ua(parseCall("DL4QB"), parseCall("DF4QB"), final = true))

        awaitCond { link.txFrames.any { it.type == "I" && it.dst == parseCall("DL4QB") } }
        delay(60)
        val iFrames = link.txFrames.filter { it.type == "I" && it.dst == parseCall("DL4QB") }
        assertEquals("HELLO und CHAT muessen in einem gemeinsamen I-Rahmen liegen", 1, iFrames.size)
        val payload = iFrames[0].info.toString(Charsets.UTF_8)
        assertTrue(payload.contains("GNOS/1 HELLO DF4QB "))
        assertTrue(payload.contains("GNOS/1 CHAT "))

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun rxLevelScalingEvaluationAndLiveUpdateWithoutDisconnect() = runBlocking {
        // 1) PCM-Skalierung inkl. Saettigung pruefen
        val src = shortArrayOf(0, 10_000, -10_000, 25_000, -25_000)
        val dst = ShortArray(src.size)
        assertTrue(AudioModemLink.scalePcmSamples(src, src.size, 100, dst) === src)

        AudioModemLink.scalePcmSamples(src, src.size, 50, dst)
        assertEquals(listOf<Short>(0, 5_000, -5_000, 12_500, -12_500), dst.toList())

        AudioModemLink.scalePcmSamples(src, src.size, 200, dst)
        assertEquals(listOf<Short>(0, 20_000, -20_000, Short.MAX_VALUE, Short.MIN_VALUE), dst.toList())

        // 2) Schwellenwerte wie PC audiolevel.py pruefen
        assertEquals(RxLevelStatus.NONE, computeRxLevelInfo(emptyList()).status)
        assertEquals(RxLevelStatus.LOW, computeRxLevelInfo(listOf(10, 14, 19)).status)
        assertEquals(RxLevelStatus.OK, computeRxLevelInfo(listOf(42, 50, 58)).status)
        assertEquals(RxLevelStatus.HIGH, computeRxLevelInfo(listOf(80, 88, 95)).status)
        assertEquals(RxLevelStatus.CLIP, computeRxLevelInfo(listOf(50, 52, 105)).status)

        // 3) Live-Vorschau und Speichern ohne Verbindungsabbruch
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("rxlevel")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB",
                interfaceType = InterfaceType.DIGIRIG,
                rxLevelPercent = 100,
                txLevelPercent = 50,
                txAllowed = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        assertEquals(1, link.openCount)
        assertEquals(100, link.lastRxLevelPercent)

        link.injectRxLevel(14)
        link.injectRxLevel(18)
        awaitCond { core.rxLevel.value.count == 2 }
        assertEquals(RxLevelStatus.LOW, core.rxLevel.value.status)
        assertEquals(16, core.rxLevel.value.median)

        // Vorschau im Regler wirkt sofort und setzt die alten Pegelwerte zurueck
        core.previewRxLevel(150)
        awaitCond { link.lastRxLevelPercent == 150 && core.rxLevel.value.status == RxLevelStatus.NONE }
        assertEquals(LinkState.Ready, core.link.value)
        assertEquals(1, link.openCount)

        link.injectRxLevel(48)
        link.injectRxLevel(54)
        awaitCond { core.rxLevel.value.count == 2 }
        assertEquals(RxLevelStatus.OK, core.rxLevel.value.status)
        assertEquals(51, core.rxLevel.value.median)

        // Speichern geaenderter Audio-Pegel haelt die Funkstrecke offen
        core.saveSettings(core.settings.value.copy(rxLevelPercent = 150, txLevelPercent = 65))
        awaitCond { link.lastTxLevelPercent == 65 }
        assertEquals(LinkState.Ready, core.link.value)
        assertEquals(1, link.openCount)
        assertEquals(2, core.rxLevel.value.count) // gleicher RX-Wert wie Vorschau -> Historie bleibt

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        assertEquals(RxLevelStatus.NONE, core.rxLevel.value.status)
        scope.cancel()
    }

    @Test
    fun mailRetryQueueRetriesFiveTimesThenStopsUntilManualOrRestart() = runBlocking {
        val dir = tempFolder.newFolder("mail_retry_queue")
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 60L, txOverheadMs = 0L, baud = 0, retry = 1)
        val core = RealCore(
            store = Store(dir),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            mailRetryIntervalMs = 150L,
            mailMaxAutoRetries = 5,
            ax25Params = params,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        // Senden bei gesperrtem TX: schlaegt fehl, verbraucht aber keinen Versuch
        core.sendMail("DL9ZZZ", "Warteschlange", "Testtext")
        awaitCond { core.mails.value.firstOrNull()?.state == MailState.FAILED }
        delay(350)
        assertEquals(0, link.txFrames.size)

        // Jetzt TX erlauben: Timer probiert bis zu 5 Versuche (je 3 SABM) und gibt dann auf
        core.saveSettings(core.settings.value.copy(txAllowed = true))
        awaitCond(timeoutMs = 15_000) {
            core.mailStatus.value.contains("nach 5 Versuchen fehlgeschlagen")
        }
        val sabmsAfterFive = link.txFrames.count { it.type == "SABM" && it.dst == parseCall("DL4QB-2") }
        assertEquals(15, sabmsAfterFive) // 5 Versuche * (1 + MAIL_CONNECT_RETRIES=2)

        // Danach keine weiteren automatischen Versuche
        delay(450)
        assertEquals(sabmsAfterFive, link.txFrames.count { it.type == "SABM" && it.dst == parseCall("DL4QB-2") })

        // Manueller Anstoss setzt den Zaehler zurueck (startet wieder neue Versuche)
        val mailId = core.mails.value.first().id
        core.resendMail(mailId)
        awaitCond(timeoutMs = 5_000) {
            link.txFrames.count { it.type == "SABM" && it.dst == parseCall("DL4QB-2") } > sabmsAfterFive
        }
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()

        // Simulierter Neustart (neue RealCore-Instanz auf demselben Store): startet wieder Versuche
        val link2 = FakeRadioLink()
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core2 = RealCore(
            store = Store(dir),
            links = { link2 },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope2,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            mailRetryIntervalMs = 150L,
            mailMaxAutoRetries = 5,
            ax25Params = params,
        )
        core2.connectLink()
        awaitCond { core2.link.value == LinkState.Ready }
        awaitCond(timeoutMs = 5_000) {
            link2.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB-2") }
        }
        core2.disconnectLink()
        awaitCond { core2.link.value == LinkState.Closed }
        scope2.cancel()
    }

    private fun zlibBcsyncPayload(json: String): String {
        val def = Deflater(9)
        def.setInput(json.toByteArray(StandardCharsets.UTF_8))
        def.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!def.finished()) {
            val n = def.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        def.end()
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    @Test
    fun broadcastSyncFetchesMissingBroadcastsAutomaticallyOnConnect() = runBlocking {
        val nowMs = 1_700_000_000_000L
        val nowSec = nowMs / 1000.0
        val dir = tempFolder.newFolder("bcsync_auto")
        val store = Store(dir)
        store.saveBroadcasts(
            listOf(BroadcastMessage("DL2AAA", false, "Schon da", ((nowSec - 3600) * 1000).toLong(), synced = false)),
        )
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0)
        val core = RealCore(
            store = store,
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
            clockMs = { nowMs },
            broadcastSyncInitialDelayMs = 60L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        val json = """[{"ts":${nowSec - 3600},"call":"DL2AAA","text":"Schon da","rep":false,"prio":false,"uv":false},""" +
            """{"ts":${nowSec - 1800},"call":"DL3BBB","text":"Neu äöü","rep":false,"prio":true,"uv":false}]"""
        val b64 = zlibBcsyncPayload(json)
        val parts = b64.chunked(40)
        val okLines = CopyOnWriteArrayList<String>()
        val remoteFeeder = LineFeeder()
        lateinit var remote: Ax25Station
        remote = Ax25Station(
            localAddresses = listOf(parseCall("DL4QB-10")),
            params = params,
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    val hello = "GNOS/1 HELLO DL4QB-10 mailbox caps=zlib,bcsync\n"
                    remote.send(conn, hello.toByteArray(StandardCharsets.UTF_8))
                }
                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    remoteFeeder.feed(bytes) { line ->
                        when {
                            line.startsWith("GNOS/1 BCSYNC GET ") -> {
                                val sb = StringBuilder()
                                parts.forEachIndexed { idx, p ->
                                    sb.append("GNOS/1 BCSYNC PART ${idx + 1} ${parts.size} $p\n")
                                }
                                sb.append("GNOS/1 BCSYNC END ${parts.size} 2\n")
                                remote.send(conn, sb.toString().toByteArray(StandardCharsets.UTF_8))
                            }
                            line.startsWith("GNOS/1 BCSYNC OK ") -> okLines.add(line)
                            line.startsWith("GNOS/1 HELLO ") -> {
                                assertEquals(true, line.contains("caps=zlib,bcsync"))
                            }
                        }
                    }
                }
                override fun disconnected(conn: Ax25Connection, reason: String) = Unit
            },
        )
        var handled = 0
        val pump = scope.launch {
            while (isActive) {
                while (handled < link.txFrames.size) {
                    val frame = link.txFrames[handled++]
                    if (frame.dst == parseCall("DL4QB-10")) {
                        remote.onFrame(frame, System.currentTimeMillis())
                    }
                }
                remote.tick(System.currentTimeMillis())
                delay(20)
            }
        }
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        awaitCond(timeoutMs = 10_000, diag = {
            "status=${core.broadcastStatus.value}, broadcasts=${core.broadcasts.value}, ok=$okLines"
        }) {
            core.broadcasts.value.size == 2 &&
                core.broadcasts.value.any { it.from == "DL3BBB" && it.text == "[PRIO] Neu äöü" && it.synced }
        }
        assertTrue(core.broadcastStatus.value.contains("nachgeholt"))
        awaitCond { okLines.any { it == "GNOS/1 BCSYNC OK 1" } }
        val stored = Store(dir).loadBroadcasts()
        assertEquals(2, stored.size)
        assertTrue(stored.any { it.from == "DL3BBB" && it.synced })
        assertTrue(stored.any { it.from == "DL2AAA" && !it.synced })

        pump.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun broadcastSyncManualRespectsTxLock() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("bcsync_txlock")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = false,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        core.syncBroadcasts()
        awaitCond { core.broadcastStatus.value == "Senden gesperrt" }
        assertEquals(0, link.txFrames.size)
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun meshComSyncFetchesMissingEntriesAutomatically() = runBlocking {
        val nowMs = 1_700_000_000_000L
        val nowSec = nowMs / 1000.0
        val dir = tempFolder.newFolder("meshsync_auto")
        val store = Store(dir)
        store.saveMeshCom(
            listOf(
                MeshComEntry(
                    tsMs = ((nowSec - 1800) * 1000).toLong(),
                    src = "DL2AAA",
                    dst = "262",
                    text = "Schon da",
                    msgnum = "11",
                    synced = true,
                ),
            ),
        )
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0)
        val core = RealCore(
            store = store,
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
            clockMs = { nowMs },
            broadcastSyncInitialDelayMs = -1L,
            meshComSyncInitialDelayMs = 60L,
            meshComSyncIntervalMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        val json = """[{"ts":${nowSec - 1800},"src":"DL2AAA","dst":"262","text":"Schon da","msgnum":"11"},""" +
            """{"ts":${nowSec - 600},"src":"DL3BBB","dst":"*","text":"Neu Mesh äöü","msgnum":"12"}]"""
        val b64 = zlibBcsyncPayload(json)
        val parts = b64.chunked(40)
        val okLines = CopyOnWriteArrayList<String>()
        val getLines = CopyOnWriteArrayList<String>()
        val remoteFeeder = LineFeeder()
        lateinit var remote: Ax25Station
        remote = Ax25Station(
            localAddresses = listOf(parseCall("DL4QB-10")),
            params = params,
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    val hello = "GNOS/1 HELLO DL4QB-10 mailbox caps=zlib,meshsync\n"
                    remote.send(conn, hello.toByteArray(StandardCharsets.UTF_8))
                }
                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    remoteFeeder.feed(bytes) { line ->
                        when {
                            line.startsWith("GNOS/1 MESHSYNC GET ") -> {
                                getLines.add(line)
                                val sb = StringBuilder()
                                parts.forEachIndexed { idx, p ->
                                    sb.append("GNOS/1 MESHSYNC PART ${idx + 1} ${parts.size} $p\n")
                                }
                                sb.append("GNOS/1 MESHSYNC END ${parts.size} 2\n")
                                remote.send(conn, sb.toString().toByteArray(StandardCharsets.UTF_8))
                            }
                            line.startsWith("GNOS/1 MESHSYNC OK ") -> okLines.add(line)
                            line.startsWith("GNOS/1 HELLO ") -> {
                                assertEquals(true, line.contains("caps=zlib,meshsync"))
                            }
                        }
                    }
                }
                override fun disconnected(conn: Ax25Connection, reason: String) = Unit
            },
        )
        var handled = 0
        val pump = scope.launch {
            while (isActive) {
                while (handled < link.txFrames.size) {
                    val frame = link.txFrames[handled++]
                    if (frame.dst == parseCall("DL4QB-10")) {
                        remote.onFrame(frame, System.currentTimeMillis())
                    }
                }
                remote.tick(System.currentTimeMillis())
                delay(20)
            }
        }
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        awaitCond(timeoutMs = 10_000, diag = {
            "status=${core.meshComStatus.value}, entries=${core.meshComEntries.value}, ok=$okLines"
        }) {
            core.meshComEntries.value.size == 2 &&
                core.meshComEntries.value.any { it.src == "DL3BBB" && it.dst == "*" && it.text == "Neu Mesh äöü" && it.synced }
        }
        assertTrue(getLines.any { it.contains("groups=*,262") && it.contains("latest=") })
        assertTrue(core.meshComStatus.value.contains("nachgeholt"))
        awaitCond { okLines.any { it == "GNOS/1 MESHSYNC OK 1" } }
        val stored = Store(dir).loadMeshCom()
        assertEquals(2, stored.size)

        pump.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun conversInviteAcceptMessagesCommandsAndIncomingInvite() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0)
        val core = RealCore(
            store = Store(tempFolder.newFolder("convers")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        val lines = CopyOnWriteArrayList<String>()
        val feeder = LineFeeder()
        lateinit var remote: Ax25Station
        var remoteConn: Ax25Connection? = null
        remote = Ax25Station(
            localAddresses = listOf(parseCall("DL2XYZ-2")),
            params = params,
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    remoteConn = conn
                    remote.send(conn, "GNOS/1 HELLO DL2XYZ-2 pc caps=zlib,box\n".toByteArray())
                }
                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    feeder.feed(bytes) { line -> lines.add(line) }
                }
                override fun disconnected(conn: Ax25Connection, reason: String) {
                    if (remoteConn === conn) remoteConn = null
                }
            },
        )
        var handled = 0
        val pump = scope.launch {
            while (isActive) {
                while (handled < link.txFrames.size) {
                    val frame = link.txFrames[handled++]
                    if (frame.dst == parseCall("DL2XYZ-2")) {
                        remote.onFrame(frame, System.currentTimeMillis())
                    }
                }
                remote.tick(System.currentTimeMillis())
                delay(20)
            }
        }
        fun remoteSay(text: String) {
            val conn = remoteConn ?: error("keine Gegenstelle")
            remote.send(conn, text.toByteArray(StandardCharsets.UTF_8))
        }

        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }

        // Ausgehende Einladung; Gegenstelle bestaetigt und tritt bei
        core.startConvers("DL2XYZ-2", "#gnos")
        awaitCond(timeoutMs = 5000, diag = { "lines=$lines" }) {
            lines.any { it.startsWith("GNOS/1 CONVERS INVITE ") }
        }
        val inviteLine = lines.first { it.startsWith("GNOS/1 CONVERS INVITE ") }
        val inviteId = inviteLine.split(' ')[3]
        assertEquals(true, core.convers.value.pendingInvite?.outgoing)
        remoteSay("GNOS/1 CONVERS ACCEPT $inviteId #gnos DL2XYZ-2\n")
        remoteSay("GNOS/1 CONVERS JOIN #gnos DL2XYZ-2\n")
        awaitCond(diag = { "convers=${core.convers.value}" }) {
            core.convers.value.active && core.convers.value.channel == "#gnos"
        }
        awaitCond { lines.any { it == "GNOS/1 CONVERS JOIN #gnos DL1ABC-1" } }
        assertTrue(core.convers.value.members.containsAll(listOf("DL1ABC-1", "DL2XYZ-2")))

        remoteSay("GNOS/1 CONVERS MSG #gnos DL2XYZ-2 Hallo App\n")
        remoteSay("GNOS/1 CONVERS TOPIC #gnos Abendrunde\n")
        remoteSay("GNOS/1 CONVERS ACTION #gnos DL2XYZ-2 winkt\n")
        remoteSay("GNOS/1 CONVERS PRIV #gnos DL2XYZ-2 DL1ABC-1 leise\n")
        awaitCond(diag = { "convers=${core.convers.value}" }) {
            val st = core.convers.value
            st.topic == "Abendrunde" &&
                st.lines.any { it.kind == ConversLineKind.MSG && it.nick == "DL2XYZ-2" && it.text == "Hallo App" } &&
                st.lines.any { it.kind == ConversLineKind.ACTION && it.text.contains("winkt") } &&
                st.lines.any { it.kind == ConversLineKind.PRIV && it.text.contains("leise") }
        }

        core.sendConvers("Hallo zurück")
        awaitCond { lines.any { it == "GNOS/1 CONVERS MSG #gnos DL1ABC-1 Hallo zurück" } }
        core.sendConvers("/me testet")
        awaitCond { lines.any { it == "GNOS/1 CONVERS ACTION #gnos DL1ABC-1 testet" } }
        core.sendConvers("/topic Neues Thema")
        awaitCond { lines.any { it == "GNOS/1 CONVERS TOPIC #gnos Neues Thema" } }
        core.sendConvers("/msg DL2XYZ-2 privat")
        awaitCond { lines.any { it == "GNOS/1 CONVERS PRIV #gnos DL1ABC-1 DL2XYZ-2 privat" } }
        core.sendConvers("/who")
        awaitCond { lines.any { it == "GNOS/1 CONVERS WHO #gnos" } }
        remoteSay("GNOS/1 CONVERS NAMES #gnos DL1ABC-1,DL2XYZ-2,DL3CCC\n")
        awaitCond { core.convers.value.members.contains("DL3CCC") }

        core.leaveConvers()
        awaitCond { lines.any { it == "GNOS/1 CONVERS LEAVE #gnos DL1ABC-1" } }
        awaitCond { !core.convers.value.active }

        // Eingehende Einladung ablehnen, dann annehmen
        remoteSay("GNOS/1 CONVERS INVITE 77-1 #test DL2XYZ-2\n")
        awaitCond { core.convers.value.pendingInvite?.id == "77-1" }
        core.declineConversInvite()
        awaitCond { lines.any { it == "GNOS/1 CONVERS DECLINE 77-1 declined" } }
        awaitCond { core.convers.value.pendingInvite == null }

        remoteSay("GNOS/1 CONVERS INVITE 77-2 #test DL2XYZ-2\n")
        awaitCond { core.convers.value.pendingInvite?.id == "77-2" }
        core.acceptConversInvite()
        awaitCond(diag = { "lines=$lines, convers=${core.convers.value}" }) {
            core.convers.value.active && core.convers.value.channel == "#test"
        }
        awaitCond {
            lines.any { it == "GNOS/1 CONVERS ACCEPT 77-2 #test DL1ABC-1" } &&
                lines.any { it == "GNOS/1 CONVERS JOIN #test DL1ABC-1" }
        }
        core.leaveConvers()
        awaitCond { !core.convers.value.active }

        pump.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun chatWithoutViaHasNoDigipeaterUntilUserEntersOne() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("chat_path")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        core.sendChat("DL2XYZ", "Hallo")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL2XYZ") } }
        val sabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL2XYZ") }
        assertEquals(emptyList<de.gnos.mobile.protocol.Address>(), sabm.digis)

        core.openChat("DL3AAA", "DB0CCC")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL3AAA") } }
        val overrideSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL3AAA") }
        assertEquals(listOf(parseCall("DB0CCC")), overrideSabm.digis)

        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun conversRoomConnectsViaDl4qb2AndJoinsChannel262() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 200L, txOverheadMs = 0L, baud = 0)
        val core = RealCore(
            store = Store(tempFolder.newFolder("convers_room")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        val remoteLines = CopyOnWriteArrayList<String>()
        val feeder = LineFeeder()
        lateinit var remote: Ax25Station
        var remoteConn: Ax25Connection? = null
        remote = Ax25Station(
            localAddresses = listOf(parseCall("DL4QB-11")),
            params = params,
            transmit = { frames -> frames.forEach { link.injectRx(it) } },
            listener = object : Ax25Listener {
                override fun connected(conn: Ax25Connection, incoming: Boolean) {
                    remoteConn = conn
                    remote.send(conn, "GNOS/1 HELLO DL4QB-11 convers caps=zlib,mailbox,room\n".toByteArray())
                }
                override fun data(conn: Ax25Connection, bytes: ByteArray) {
                    feeder.feed(bytes) { line ->
                        remoteLines.add(line)
                        if (line == "GNOS/1 CHAT /join 262") {
                            val hi = "GNOS/1 CHAT *** Convers #gnos auf DL4QB-11 - willkommen, DL1ABC-1\n" +
                                "GNOS/1 CHAT DL2XYZ> Hallo Runde\n"
                            remote.send(conn, hi.toByteArray(StandardCharsets.UTF_8))
                        }
                    }
                }
                override fun disconnected(conn: Ax25Connection, reason: String) {
                    if (remoteConn === conn) remoteConn = null
                }
            },
        )
        var handled = 0
        val pump = scope.launch {
            while (isActive) {
                while (handled < link.txFrames.size) {
                    val frame = link.txFrames[handled++]
                    if (frame.dst == parseCall("DL4QB-11")) {
                        // Test-Digipeater: Rahmen ohne Via-Feld an die Gegenstelle geben
                        val forwarded = Frame(frame.dst, frame.src, frame.control, frame.pid, frame.info)
                        remote.onFrame(forwarded, System.currentTimeMillis())
                    }
                }
                remote.tick(System.currentTimeMillis())
                delay(20)
            }
        }
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        core.startConversRoom()
        awaitCond(diag = { "tx=${link.txFrames.size}, lines=$remoteLines" }) {
            link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB-11") }
        }
        val sabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB-11") }
        assertEquals(listOf(parseCall("DL4QB-2")), sabm.digis)
        awaitCond(timeoutMs = 5000, diag = { "convers=${core.convers.value}, lines=$remoteLines" }) {
            val c = core.convers.value
            c.active && c.roomMode && c.channel == "262" &&
                c.lines.any { it.kind == ConversLineKind.MSG && it.nick == "DL2XYZ" && it.text == "Hallo Runde" }
        }
        assertTrue(remoteLines.contains("GNOS/1 CHAT /join 262"))

        core.sendConvers("Hallo zurück")
        awaitCond { remoteLines.contains("GNOS/1 CHAT Hallo zurück") }
        awaitCond {
            core.convers.value.lines.any { it.outgoing && it.text == "Hallo zurück" }
        }
        core.leaveConvers()
        awaitCond { remoteLines.contains("GNOS/1 CHAT /quit") }
        awaitCond { !core.convers.value.active }

        pump.cancel()
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun meshHelloCarriesIntervalFlagOnlyOnHamnet() = runBlocking {
        val hamnetLink = FakeRadioLink()
        val hamnetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val hamnetCore = RealCore(
            store = Store(tempFolder.newFolder("mesh_hello_hamnet")),
            links = { hamnetLink },
            keepAlive = NO_KEEP_ALIVE,
            scope = hamnetScope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        hamnetCore.saveSettings(
            AppSettings(
                callsign = "DF4QB-6",
                forwarder = "",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        hamnetCore.connectLink()
        awaitCond { hamnetCore.link.value == LinkState.Ready }
        awaitCond(diag = { "tx=${hamnetLink.txFrames.map { it.text() }}" }) {
            hamnetLink.txFrames.any { it.dst == Address("MESH") }
        }
        val hamnetHello = hamnetLink.txFrames.first { it.dst == Address("MESH") }
        assertTrue(
            "HAMNET-HELLO mit v-Flag und Client-Kennung erwartet: ${hamnetHello.text()}",
            hamnetHello.text().matches(Regex("GNOS/1 MESH H1 \\d+ mcvf -")),
        )
        hamnetCore.disconnectLink()
        awaitCond { hamnetCore.link.value == LinkState.Closed }
        hamnetScope.cancel()

        val radioLink = FakeRadioLink()
        val radioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val radioCore = RealCore(
            store = Store(tempFolder.newFolder("mesh_hello_radio")),
            links = { radioLink },
            keepAlive = NO_KEEP_ALIVE,
            scope = radioScope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        radioCore.saveSettings(
            AppSettings(
                callsign = "DF4QB-6",
                forwarder = "",
                interfaceType = InterfaceType.DIGIRIG,
                txAllowed = true,
                beaconEnabled = false,
            ),
        )
        radioCore.connectLink()
        awaitCond { radioCore.link.value == LinkState.Ready }
        awaitCond(diag = { "tx=${radioLink.txFrames.map { it.text() }}" }) {
            radioLink.txFrames.any { it.dst == Address("MESH") }
        }
        val radioHello = radioLink.txFrames.first { it.dst == Address("MESH") }
        assertTrue(
            "Funk-HELLO ohne v-Flag, mit Client-Kennung erwartet: ${radioHello.text()}",
            radioHello.text().matches(Regex("GNOS/1 MESH H1 \\d+ mc -")),
        )
        radioCore.disconnectLink()
        awaitCond { radioCore.link.value == LinkState.Closed }
        radioScope.cancel()
    }

    @Test
    fun hamnetMeshHelloNeverListsGatewaysAsTransit() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("mesh_hello_gateway")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB-5",
                forwarder = "",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        awaitCond { link.txFrames.any { it.dst == Address("MESH") } }
        // Gateway-HELLO empfangen: die App bleibt Endstation und meldet
        // keine Nachbarliste (kein Mail-Transit/alternativer Forwarder).
        val before = link.txFrames.count { it.dst == Address("MESH") }
        link.injectRx(
            ui(
                parseCall("DL4QB-2"),
                Address("MESH"),
                "GNOS/1 MESH H1 1 mvj +DL4QB-5/9".toByteArray(),
            ),
        )
        awaitCond(diag = { "tx=${link.txFrames.map { it.text() }}" }) {
            link.txFrames.count { it.dst == Address("MESH") } > before
        }
        val hello = link.txFrames.last { it.dst == Address("MESH") }
        assertTrue(
            "HELLO als Client ohne Nachbarliste erwartet: ${hello.text()}",
            hello.text().matches(Regex("GNOS/1 MESH H1 \\d+ mcvf -")),
        )
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun incomingOnBaseAliasAcceptsOwnSsid() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("basealias")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-5",
                forwarder = "",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        // Eingehender Anruf an den Basisruf (SSID 0), obwohl die App auf -5 laeuft
        link.injectRx(sabm(parseCall("DL4QB-7"), Address("DL1ABC", 0)))
        awaitCond(diag = { "mon=${core.monitor.value}" }) {
            link.txFrames.any { it.type == "UA" && it.dst == parseCall("DL4QB-7") }
        }
        val ua = link.txFrames.first { it.type == "UA" && it.dst == parseCall("DL4QB-7") }
        assertEquals(Address("DL1ABC", 0), ua.src)
        awaitCond { core.conversations.value.any { it.peer == "DL4QB-7" && it.state == PeerState.CONNECTED } }
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun automaticViaFromMeshHelloAndManualOverride() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("autovia")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB-6",
                forwarder = "",
                interfaceType = InterfaceType.DIGIRIG,
                beaconEnabled = false,
                chatRelay = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.injectRx(
            ui(
                parseCall("DF4QB-4"),
                Address("MESH"),
                "GNOS/1 MESH H1 7 m +DL4QB-5/9,+DL1ABC/9".toByteArray(),
            ),
        )
        // Ohne manuellen Weg: Basisruf-Ziel wird ueber den Gateway gerufen
        core.openChat("DL4QB", "")
        awaitCond(diag = { "tx=${link.txFrames.map { "${it.src}>${it.dst}/${it.digis}" }}" }) {
            link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB") }
        }
        val autoSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB") }
        assertEquals(listOf(parseCall("DF4QB-4")), autoSabm.digis)
        assertTrue(core.messages.value.any {
            it.peer == "DL4QB" && it.text == "*** Verbindung über DF4QB-4 (Mesh-Route)"
        })
        // Manueller Weg hat Vorrang
        core.openChat("DL4QB-5", "DB0CCC")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB-5") } }
        val manualSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB-5") }
        assertEquals(listOf(parseCall("DB0CCC")), manualSabm.digis)
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun automaticViaRetriesNextRouteAfterTimeout() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        var now = 1_000L
        val params = Ax25Params(t1Ms = 120L, retry = 1, baud = 0, txOverheadMs = 0L)
        val core = RealCore(
            store = Store(tempFolder.newFolder("autovia_retry")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
            clockMs = { now },
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB-6",
                forwarder = "",
                interfaceType = InterfaceType.DIGIRIG,
                beaconEnabled = false,
                chatRelay = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.injectRx(
            ui(
                parseCall("DF4QB-4"),
                Address("MESH"),
                "GNOS/1 MESH H1 1 m +DL4QB-5/9".toByteArray(),
            ),
        )
        now = 2_000L
        link.injectRx(
            ui(
                parseCall("DL8SRV-3"),
                Address("MESH"),
                "GNOS/1 MESH H1 2 m +DL4QB-5/3".toByteArray(),
            ),
        )
        core.openChat("DL4QB", "")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB") } }
        val first = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB") }
        assertEquals(listOf(parseCall("DF4QB-4")), first.digis)
        awaitCond(timeoutMs = 5_000, diag = { "tx=${link.txFrames.map { "${it.dst}/${it.digis}" }}" }) {
            link.txFrames.any {
                it.type == "SABM" && it.dst == parseCall("DL4QB") &&
                    it.digis == listOf(parseCall("DL8SRV-3"))
            }
        }
        assertTrue(core.messages.value.any {
            it.text == "*** Keine Antwort über DF4QB-4; versuche DL8SRV-3 (Mesh-Route)"
        })
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun hamnetAutoViaCrossMediumButNeverForDirectHamnetTarget() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("hamnet_autovia")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB-6",
                forwarder = "",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
                chatRelay = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        // Gateway HELLO: lehrt 2-Hop-Routen zu UKW- und HAMNET-Zielen ueber DF4QB-4.
        link.injectRx(
            ui(
                parseCall("DF4QB-4"),
                Address("MESH"),
                "GNOS/1 MESH H1 7 m +DL4QB-5/9,+DL3MC-4/9".toByteArray(),
            ),
        )
        // UKW-Ziel (nur ueber Gateway bekannt): Auto-Via ueber DF4QB-4.
        core.openChat("DL4QB", "")
        awaitCond(diag = { "tx=${link.txFrames.map { "${it.src}>${it.dst}/${it.digis}" }}" }) {
            link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB") }
        }
        val autoSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB") }
        assertEquals(listOf(parseCall("DF4QB-4")), autoSabm.digis)
        assertTrue(core.messages.value.any {
            it.peer == "DL4QB" && it.text == "*** Verbindung über DF4QB-4 (Mesh-Route)"
        })
        // DL3MC-4 ist direkt im HAMNET gehoert: kein Via, auch nicht manuell.
        link.injectRx(
            ui(
                parseCall("DL3MC-4"),
                Address("MESH"),
                "GNOS/1 MESH H1 2 m -".toByteArray(),
            ),
        )
        core.openChat("DL3MC", "")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL3MC") } }
        val directSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL3MC") }
        assertTrue(directSabm.digis.isEmpty())
        core.openChat("DL3MC-4", "DB0CCC")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL3MC-4") } }
        val directManualSabm = link.txFrames.first {
            it.type == "SABM" && it.dst == parseCall("DL3MC-4")
        }
        assertTrue(directManualSabm.digis.isEmpty())
        // Nicht direktes Ziel: manueller Weg bleibt moeglich.
        core.openChat("DL4QB-5", "DB0CCC")
        awaitCond { link.txFrames.any { it.type == "SABM" && it.dst == parseCall("DL4QB-5") } }
        val manualSabm = link.txFrames.first { it.type == "SABM" && it.dst == parseCall("DL4QB-5") }
        assertEquals(listOf(parseCall("DB0CCC")), manualSabm.digis)
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }

    @Test
    fun internetMailIsSentToGatewayWithForwardedSubject() {
        val item = MailItem(
            id = "mail-1",
            from = "DF4QB-5",
            to = "dl4qb@darc.de",
            subject = "Hallo",
            body = "Text",
            timeMs = 1_700_000_000_000L,
            state = MailState.SENDING,
            read = true,
        )
        val wire = wireMailFor(item, "DL4QB-2")
        assertEquals("DL4QB-2", wire.to)
        assertEquals("[GATEWAY] dl4qb@darc.de: Hallo", wire.subject)
        assertEquals("Text", wire.body)
        assertEquals("mail-1", wire.msgid)
        // Kurzform @darc wird zu @darc.de
        val short = wireMailFor(item.copy(to = "DL4QB@DARC"), "DL4QB-2")
        assertEquals("[GATEWAY] dl4qb@darc.de: Hallo", short.subject)
        // Normale Rufzeichen-Mail bleibt unveraendert
        val normal = wireMailFor(item.copy(to = "DL2XYZ"), "DL4QB-2")
        assertEquals("DL2XYZ", normal.to)
        assertEquals("Hallo", normal.subject)
    }

    @Test
    fun mediaUploadRejectsOversizedImageWithoutConnection() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val core = RealCore(
            store = Store(tempFolder.newFolder("media_size")),
            links = { FakeRadioLink() },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DL1ABC-1",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.HAMNET,
                beaconEnabled = false,
            ),
        )
        core.uploadMedia(ByteArray(MAX_MEDIA_BYTES + 1), "image/webp", "zu gross")
        awaitCond { core.media.value.status.contains("zu groß") }
        assertTrue(!core.media.value.busy)
        scope.cancel()
    }

    @Test
    fun dsrFailoverSearchesNewRouteWhenCachedRouteFails() = runBlocking {
        val link = FakeRadioLink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val params = Ax25Params(t1Ms = 120L, retry = 1, baud = 0, txOverheadMs = 0L)
        val core = RealCore(
            store = Store(tempFolder.newFolder("dsr_failover")),
            links = { link },
            keepAlive = NO_KEEP_ALIVE,
            scope = scope,
            ax25Params = params,
            beaconInitialDelayMs = 60_000L,
            beaconIntervalMs = 60_000L,
            broadcastSyncInitialDelayMs = 60_000L,
        )
        core.saveSettings(
            AppSettings(
                callsign = "DF4QB-6",
                forwarder = "DL4QB-2",
                interfaceType = InterfaceType.DIGIRIG,
                beaconEnabled = false,
                chatRelay = false,
            ),
        )
        core.connectLink()
        awaitCond { core.link.value == LinkState.Ready }
        link.injectRx(
            ui(
                parseCall("DL4QB-2"),
                Address("MESH"),
                "GNOS/1 MESH H1 1 m +DL4QB-5/9".toByteArray(),
            ),
        )
        core.openChat("DL4QB-5", "")
        awaitCond(diag = { "tx=${link.txFrames.map { "${it.dst}/${it.digis}" }}" }) {
            link.txFrames.any {
                it.type == "SABM" && it.dst == parseCall("DL4QB-5") &&
                    it.digis == listOf(parseCall("DL4QB-2"))
            }
        }
        // Nach ausbleibender Antwort sendet die App eine neue DSR-Suche mit TTL 6
        awaitCond(timeoutMs = 5_000, diag = { "tx=${link.txFrames.map { it.text(120) }}" }) {
            link.txFrames.any {
                it.dst == Address("MESH") &&
                    it.text().startsWith("GNOS/1 MESH Q1 ") &&
                    "DL4QB-5 6 -" in it.text()
            }
        }
        val rreq = link.txFrames.last {
            it.dst == Address("MESH") && it.text().startsWith("GNOS/1 MESH Q1 ")
        }
        val rid = Regex("Q1 DF4QB-6 (\\d+) DL4QB-5 6 -").find(rreq.text())!!
            .groupValues[1]
        link.injectRx(
            ui(
                parseCall("DL8SRV-3"),
                Address("MESH"),
                "GNOS/1 MESH P1 DF4QB-6 DF4QB-6 $rid - DL8SRV-3,DL4QB-5".toByteArray(),
            ),
        )
        awaitCond(timeoutMs = 5_000, diag = { "tx=${link.txFrames.map { "${it.dst}/${it.digis}" }}" }) {
            link.txFrames.any {
                it.type == "SABM" && it.dst == parseCall("DL4QB-5") &&
                    it.digis == listOf(parseCall("DL8SRV-3"))
            }
        }
        assertTrue(core.messages.value.any { it.text.contains("suche neue Route (DSR)") })
        assertTrue(core.messages.value.any {
            it.peer == "DL4QB-5" && it.text == "*** Verbindung über DL8SRV-3 (Mesh-Route)"
        })
        core.disconnectLink()
        awaitCond { core.link.value == LinkState.Closed }
        scope.cancel()
    }
}
