package de.gnos.mobile.core

import android.util.Log
import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.SMTP_SSID
import de.gnos.mobile.protocol.gnos.Broadcast
import de.gnos.mobile.protocol.gnos.ChatSession
import de.gnos.mobile.protocol.gnos.FileReceiver
import de.gnos.mobile.protocol.gnos.FileSendSession
import de.gnos.mobile.protocol.gnos.FileSender
import de.gnos.mobile.protocol.gnos.Mail
import de.gnos.mobile.protocol.gnos.MAIL_RESUME_CAP
import de.gnos.mobile.protocol.gnos.MailQuery
import de.gnos.mobile.protocol.gnos.MailReceiver
import de.gnos.mobile.protocol.gnos.MailSender
import de.gnos.mobile.protocol.gnos.ackLine
import de.gnos.mobile.protocol.gnos.encodeUtf8
import de.gnos.mobile.protocol.gnos.parseStartEx
import de.gnos.mobile.protocol.gnos.safeFilename
import de.gnos.mobile.protocol.gnos.validCall
import de.gnos.mobile.protocol.link.Ax25Connection
import de.gnos.mobile.protocol.link.Ax25Params
import de.gnos.mobile.protocol.link.MAX_DIGIS
import de.gnos.mobile.protocol.parseCall
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.radio.RadioLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.UUID

private const val TAG = "gnosm"
private const val HOSTNAME = "gnos-mobile"
private const val MONITOR_LIMIT = 500
private const val MAIL_QUERY_WAIT_MS = 30_000L
private const val MAIL_BASE_TIMEOUT_MS = 90_000L
private const val MAIL_MS_PER_BYTE = 20L
private const val MAIL_IDLE_CLOSE_MS = 60_000L
private const val MAIL_HELLO_WAIT_MS = 15_000L
private const val BROADCAST_REPEAT_MS = 60_000L
private const val BEACON_INITIAL_DELAY_MS = 60_000L
private const val BEACON_INTERVAL_MS = 15 * 60_000L
private const val MHEARD_SAVE_DELAY_MS = 3_000L
private const val MHEARD_CANDIDATE_MAX_AGE_MS = 30 * 60_000L
private const val MAIL_CONNECT_RETRIES = 2
private const val MAX_MAIL_CANDIDATES = 3
private const val MAIL_RETRY_INTERVAL_MS = 60_000L
private const val MAIL_MAX_AUTO_RETRIES = 5
private val GNOS1_PREFIX = "GNOS/1 ".toByteArray(Charsets.US_ASCII)
private const val FILE_TICK_MS = 1_000L
private const val FILE_STALE_TIMEOUT_MS = 600_000L

/** Groesstes Info-Feld eines Rundrufs (bleibt FX.25-tauglich). */
private const val MAX_BROADCAST_BYTES = 200

/** Groesste Dateigroesse im 1:1-Chat (50 kB). */
const val MAX_CHAT_FILE_BYTES = 50_000

/** Oeffnet die zu den Einstellungen passende Funkstrecke. */
fun interface LinkFactory {
    fun create(settings: AppSettings): RadioLink
}

/** Haelt die App bei offener Schnittstelle am Leben (Android: Vordergrunddienst). */
interface KeepAlive {
    fun start(microphone: Boolean, text: String)
    fun update(text: String)
    fun stop()
}

/** Benachrichtigt ueber neue Post, wenn die App nicht im Vordergrund ist. */
fun interface PostNotifier {
    fun notify(title: String, text: String)
}

/**
 * Der Kern der App: verbindet Oberflaeche, Ablage, AX.25 und GNOS-Protokoll.
 * Der gesamte Zustand wird nur auf dem einfaedigen Dispatcher von [scope] veraendert.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RealCore(
    private val store: Store,
    private val links: LinkFactory,
    private val keepAlive: KeepAlive,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
    private val notifier: PostNotifier = PostNotifier { _, _ -> },
    private val isForeground: () -> Boolean = { false },
    private val beaconInitialDelayMs: Long = BEACON_INITIAL_DELAY_MS,
    private val beaconIntervalMs: Long = BEACON_INTERVAL_MS,
    private val mheardSaveDelayMs: Long = MHEARD_SAVE_DELAY_MS,
    private val mailRetryIntervalMs: Long = MAIL_RETRY_INTERVAL_MS,
    private val mailMaxAutoRetries: Int = MAIL_MAX_AUTO_RETRIES,
    private val ax25Params: Ax25Params? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : GnosCore {

    private val _settings = MutableStateFlow(store.loadSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _link = MutableStateFlow<LinkState>(LinkState.Closed)
    override val link: StateFlow<LinkState> = _link.asStateFlow()

    private val _rxLevel = MutableStateFlow(RxLevelInfo())
    override val rxLevel: StateFlow<RxLevelInfo> = _rxLevel.asStateFlow()

    private val _monitor = MutableStateFlow<List<MonitorEntry>>(emptyList())
    override val monitor: StateFlow<List<MonitorEntry>> = _monitor.asStateFlow()

    private val _messages = MutableStateFlow(store.loadChats())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _broadcasts = MutableStateFlow(store.loadBroadcasts())
    override val broadcasts: StateFlow<List<BroadcastMessage>> = _broadcasts.asStateFlow()

    private val _mails = MutableStateFlow(
        // Beim letzten Beenden noch unterwegs = nicht bestaetigt
        store.loadMails().map { if (it.state == MailState.SENDING) it.copy(state = MailState.FAILED) else it },
    )
    override val mails: StateFlow<List<MailItem>> = _mails.asStateFlow()

    private val _mailStatus = MutableStateFlow("")
    override val mailStatus: StateFlow<String> = _mailStatus.asStateFlow()

    private val _mheard = MutableStateFlow(store.loadMHeard())
    override val mheard: StateFlow<List<MHeardEntry>> = _mheard.asStateFlow()

    /** Eine AX.25-Verbindung mit ihrer Aufgabe. */
    private class Session(val conn: Ax25Connection, val peer: String) {
        var connected = false
        var closing = false
        var chat: ChatSession? = null
        var helloSent = false
        var receiver: MailReceiver? = null
        var sender: MailSender? = null
        var pendingMail: Mail? = null

        /** Faehigkeiten der Gegenstelle aus deren HELLO; null = noch nicht gesehen. */
        var peerCaps: Set<String>? = null

        /** Mail wurde bereits abgesetzt (verhindert doppeltes Senden). */
        var mailSent = false

        /** Nur fuer eine Mail aufgebaut: danach wieder trennen. */
        var mailOnly = false
        val queuedTexts = mutableListOf<String>()
        var fileSend: FileSendSession? = null
        var pendingFileSend: FileSendSession? = null
        var fileReceiver: FileReceiver? = null
        var fileTickJob: Job? = null
        var batchingSend = false
        val sendBatch = ByteArrayOutputStream()
    }

    private val linkMutex = Mutex()
    private var transport: Transport? = null
    private var activeRadioLink: RadioLink? = null
    private var openSettings: AppSettings? = null
    private var appliedRxLevelPercent: Int = _settings.value.rxLevelPercent
    private val rxRecentLevels = ArrayDeque<Int>()
    private var rxTotalLevelCount: Int = 0
    private val sessions = LinkedHashMap<Long, Session>()
    private val openedPeers = LinkedHashMap<String, Long>()
    private val peerPaths = LinkedHashMap<String, List<Address>>()
    private val outbox = ArrayDeque<String>()
    private val mailAttempts = mutableMapOf<String, Int>()
    private var mailRetryJob: Job? = null
    private var sendingId: String? = null
    private var mailAttemptForwarder: String? = null
    private val mailCandidates = ArrayDeque<String>()
    private var mailCandidatesComputed = false
    private var mailCurrentPeer: String? = null
    private var mailCurrentIsForwarder = false
    private var mailTimeout: Job? = null
    private var mailHelloTimeout: Job? = null
    private var queryTimeout: Job? = null
    private var beaconJob: Job? = null
    private var mheardSaveJob: Job? = null
    private var mheardDirty = false

    init {
        rebuildConversations()
    }

    // ------------------------------------------------------------ Oeffentlich

    override fun saveSettings(settings: AppSettings) {
        _settings.value = settings
        scope.launch {
            store.saveSettings(settings)
            val rxClamped = settings.rxLevelPercent.coerceIn(1, 200)
            val txClamped = settings.txLevelPercent.coerceIn(1, 100)
            if (rxClamped != appliedRxLevelPercent) {
                appliedRxLevelPercent = rxClamped
                resetRxLevelHistory()
            }
            activeRadioLink?.updateAudioLevels(rxClamped, txClamped)

            val used = openSettings
            if (used == null) {
                if (!settings.beaconEnabled) stopBeaconLoop()
                return@launch
            }
            // Sperre, Audio-Pegel, Forwarder, Weg, Benachrichtigung und Bake wirken sofort
            val same = used.copy(
                txAllowed = settings.txAllowed,
                rxLevelPercent = settings.rxLevelPercent,
                txLevelPercent = settings.txLevelPercent,
                forwarder = settings.forwarder,
                forwarderPath = settings.forwarderPath,
                notifyBroadcasts = settings.notifyBroadcasts,
                beaconEnabled = settings.beaconEnabled,
            ) == settings
            if (!same) {
                closeLink()
                return@launch
            }
            openSettings = settings
            if (!settings.beaconEnabled) {
                stopBeaconLoop()
            } else if (_link.value == LinkState.Ready && beaconJob == null) {
                startBeaconLoop()
            }
        }
    }

    override fun previewRxLevel(rxLevelPercent: Int) {
        scope.launch {
            val clamped = rxLevelPercent.coerceIn(1, 200)
            if (clamped != appliedRxLevelPercent) {
                appliedRxLevelPercent = clamped
                resetRxLevelHistory()
            }
            activeRadioLink?.updateAudioLevels(clamped, _settings.value.txLevelPercent)
        }
    }

    override fun connectLink() {
        scope.launch { openLink() }
    }

    override fun disconnectLink() {
        scope.launch { closeLink() }
    }

    override fun openChat(peer: String, via: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val parsedVia = if (via.isBlank()) {
                peerPaths.remove(name)
                null
            } else {
                parsePath(via) ?: run {
                    addMessage(name, false, "*** Ungültiger Digipeater-Weg: $via")
                    return@launch
                }
            }
            if (parsedVia != null) {
                peerPaths[name] = parsedVia
            }
            openedPeers[name] = System.currentTimeMillis()
            val (session, problem) = ensureSession(name, mailOnly = false, viaOverride = parsedVia)
            if (session == null) addMessage(name, false, "*** Keine Verbindung: $problem")
            rebuildConversations()
        }
    }

    override fun closeChat(peer: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            sessions.values.filter { it.peer == name && it.receiver == null }.toList().forEach { close(it) }
            rebuildConversations()
        }
    }

    override fun sendChat(peer: String, text: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val line = text.replace("\r", " ").replace("\n", " ").trim()
            if (line.isEmpty()) return@launch
            if (name !in openedPeers) openedPeers[name] = System.currentTimeMillis()
            val (session, problem) = ensureSession(name, mailOnly = false)
            when {
                session == null -> addMessage(name, true, "*** Nicht gesendet ($problem): $line")
                !session.connected -> {
                    session.queuedTexts.add(line)
                    addMessage(name, true, line)
                }
                transport?.mayTransmit == true -> {
                    session.chat?.sendChat(line)
                    addMessage(name, true, line)
                }
                else -> addMessage(name, true, "*** Nicht gesendet (Senden gesperrt): $line")
            }
        }
    }

    override fun sendChatFile(peer: String, filename: String, data: ByteArray) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val safeName = safeFilename(filename)
            if (name !in openedPeers) openedPeers[name] = System.currentTimeMillis()
            if (data.isEmpty() || data.size > MAX_CHAT_FILE_BYTES) {
                val tid = UUID.randomUUID().toString().take(8)
                val reason = if (data.isEmpty()) {
                    "Datei ist leer"
                } else {
                    "Datei zu gross (${data.size} > $MAX_CHAT_FILE_BYTES Byte)"
                }
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(tid, safeName, data.size, 0, data.size, FileTransferState.FAILED, reason),
                )
                return@launch
            }
            val sender = FileSender(data, safeName, maxSize = MAX_CHAT_FILE_BYTES)
            val (session, problem) = ensureSession(name, mailOnly = false)
            if (session == null) {
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(sender.transferId, safeName, sender.size, 0, sender.wireSize, FileTransferState.FAILED, problem),
                )
                return@launch
            }
            if (transport?.mayTransmit != true) {
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(sender.transferId, safeName, sender.size, 0, sender.wireSize, FileTransferState.FAILED, "Senden gesperrt"),
                )
                return@launch
            }
            if (session.fileSend != null || session.pendingFileSend != null) {
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(sender.transferId, safeName, sender.size, 0, sender.wireSize, FileTransferState.FAILED, "Es laeuft bereits eine Dateiuebertragung"),
                )
                return@launch
            }
            val sendSession = FileSendSession(
                sender = sender,
                send = { bytes -> sendSessionBytes(session, bytes) },
            )
            sendSession.onDone = { ok, detail ->
                if (session.fileSend === sendSession) session.fileSend = null
                if (session.pendingFileSend === sendSession) session.pendingFileSend = null
                session.fileTickJob?.cancel()
                session.fileTickJob = null
                updateFileTransfer(
                    sender.transferId,
                    transferred = if (ok) sender.wireSize else null,
                    total = sender.wireSize,
                    state = if (ok) FileTransferState.DONE else FileTransferState.FAILED,
                    detail = if (ok) "Gesendet" else translateFileError(detail),
                )
            }
            val initialDetail = if (session.connected) "Warte auf Annahme …" else "Verbinde …"
            addFileMessage(
                name,
                true,
                ChatFileInfo(sender.transferId, safeName, sender.size, 0, sender.wireSize, FileTransferState.TRANSFERRING, initialDetail),
            )
            if (!session.connected) {
                session.pendingFileSend = sendSession
            } else {
                session.fileSend = sendSession
                sendSession.start(System.currentTimeMillis())
                startFileTick(session)
            }
        }
    }

    override fun cancelChatFile(transferId: String) {
        scope.launch {
            for (session in sessions.values) {
                if (session.fileSend?.transferId == transferId) {
                    session.fileSend?.cancel("Abgebrochen")
                    return@launch
                }
                if (session.pendingFileSend?.transferId == transferId) {
                    session.pendingFileSend?.cancel("Abgebrochen")
                    return@launch
                }
                if (session.fileReceiver?.progress(transferId) != null) {
                    session.fileReceiver?.abort(transferId)
                    if (transport?.mayTransmit == true) {
                        transport?.send(session.conn, encodeUtf8(ackLine(transferId, false, "aborted") + "\n"))
                    }
                    updateFileTransfer(
                        transferId,
                        state = FileTransferState.FAILED,
                        detail = "Abgebrochen",
                    )
                    return@launch
                }
            }
        }
    }

    override fun readSharedFile(storedName: String): ByteArray? = store.readSharedFile(storedName)

    override fun sendBroadcast(text: String) {
        scope.launch {
            val clean = text.replace("\r", " ").replace("\n", " ").trim()
            if (clean.isEmpty()) return@launch
            val own = ownAddress() ?: return@launch
            val info = Broadcast.info(own.toString(), clean).toByteArray(Charsets.UTF_8)
            val problem = when {
                info.size > MAX_BROADCAST_BYTES -> "zu lang"
                transport?.sendUi(own, Address("BEACON"), info, digis = forwarderVia()) != true -> sendProblem()
                else -> null
            }
            val shown = if (problem == null) clean else "*** Nicht gesendet ($problem): $clean"
            addBroadcast(BroadcastMessage(own.toString(), true, shown, System.currentTimeMillis()))
        }
    }

    override fun sendMail(to: String, subject: String, body: String) {
        scope.launch {
            val own = ownAddress()
            if (own == null) {
                setMailStatus("Bitte zuerst ein Rufzeichen eintragen")
                return@launch
            }
            val recipient = to.trim().uppercase()
            val now = System.currentTimeMillis()
            val item = MailItem(
                id = "${own.call}-${now / 1000}-${UUID.randomUUID().toString().take(6)}",
                from = own.toString(),
                to = recipient,
                subject = subject.replace("\r", " ").replace("\n", " ").trim(),
                body = body,
                timeMs = now,
                state = if (validCall(recipient)) MailState.SENDING else MailState.FAILED,
                read = true,
            )
            saveMails(listOf(item) + _mails.value)
            if (item.state == MailState.FAILED) {
                setMailStatus("Ungültiger Empfänger: $recipient")
                return@launch
            }
            mailAttempts[item.id] = 0
            outbox.addLast(item.id)
            pumpOutbox()
        }
    }

    override fun resendMail(id: String) {
        scope.launch {
            val item = _mails.value.firstOrNull { it.id == id } ?: return@launch
            if (item.state != MailState.FAILED) return@launch
            if (sendingId == id || id in outbox) return@launch
            if (ownAddress() == null) {
                setMailStatus("Bitte zuerst ein Rufzeichen eintragen")
                return@launch
            }
            if (!validCall(item.to)) {
                setMailStatus("Ungültiger Empfänger: ${item.to}")
                return@launch
            }
            // Manueller Anstoss startet einen neuen Versuchszyklus (bis zu 5 Versuche)
            mailAttempts[id] = 0
            setMailState(id, MailState.SENDING, forwardedVia = "")
            outbox.addLast(id)
            pumpOutbox()
        }
    }

    override fun fetchMail() {
        scope.launch {
            val own = ownAddress() ?: return@launch
            val forwarder = normalize(_settings.value.forwarder)
            if (forwarder == null) {
                setMailStatus("Kein Mail-Forwarder eingetragen")
                return@launch
            }
            val info = MailQuery.query(own.toString()).toByteArray(Charsets.US_ASCII)
            if (transport?.sendUi(own, parseCall(forwarder), info, digis = forwarderVia()) != true) {
                setMailStatus("Abholen nicht möglich: ${sendProblem()}")
                return@launch
            }
            setMailStatus("Frage $forwarder nach Post …")
            queryTimeout?.cancel()
            queryTimeout = scope.launch {
                delay(MAIL_QUERY_WAIT_MS)
                setMailStatus("$forwarder antwortet nicht")
            }
        }
    }

    override fun markMailRead(id: String) {
        scope.launch {
            saveMails(_mails.value.map { if (it.id == id && !it.read) it.copy(read = true) else it })
        }
    }

    override fun deleteMail(id: String) {
        scope.launch {
            outbox.remove(id)
            mailAttempts.remove(id)
            saveMails(_mails.value.filterNot { it.id == id })
        }
    }

    override fun clearMHeard() {
        scope.launch {
            mheardSaveJob?.cancel()
            mheardSaveJob = null
            mheardDirty = false
            _mheard.value = emptyList()
            store.saveMHeard(emptyList())
        }
    }

    // ------------------------------------------------------------ Schnittstelle

    private suspend fun openLink() {
        val state = _link.value
        if (transport != null && state !is LinkState.Error) return
        if (transport != null) closeLink()
        linkMutex.withLock {
            if (transport != null) return
            val current = _settings.value
            val own = ownAddress()
            if (own == null) {
                _link.value = LinkState.Error("Bitte zuerst ein Rufzeichen eintragen")
                return
            }
            if (own.ssid == SMTP_SSID) {
                _link.value = LinkState.Error("SSID $SMTP_SSID ist für Mail reserviert")
                return
            }
            val radio = try {
                links.create(current)
            } catch (e: Exception) {
                Log.e(TAG, "Schnittstelle nicht verfuegbar", e)
                _link.value = LinkState.Error(e.message ?: "Schnittstelle nicht verfügbar")
                return
            }
            val isHamnet = current.interfaceType == InterfaceType.HAMNET
            val effectiveAx25 = ax25Params ?: if (isHamnet) {
                Ax25Params.HAMNET
            } else {
                Ax25Params.UKW.copy(
                    txOverheadMs = maxOf(1_000L, current.txDelayMs.toLong() + 400L),
                )
            }
            appliedRxLevelPercent = current.rxLevelPercent.coerceIn(1, 200)
            resetRxLevelHistory()
            radio.updateAudioLevels(appliedRxLevelPercent, current.txLevelPercent)
            val created = Transport(
                scope = scope,
                link = radio,
                localAddresses = listOf(own, Address(own.call, SMTP_SSID)),
                maySend = { isHamnet || _settings.value.txAllowed },
                events = events,
                ax25Params = effectiveAx25,
            )
            activeRadioLink = radio
            transport = created
            openSettings = current
            keepAlive.start(microphone = !isHamnet, text = "Schnittstelle wird geöffnet …")
            created.start()
        }
    }

    private suspend fun closeLink() {
        linkMutex.withLock {
            stopBeaconLoop()
            stopMailRetryLoop()
            mheardSaveJob?.cancel()
            mheardSaveJob = null
            flushMHeard()
            val current = transport ?: run {
                _link.value = LinkState.Closed
                return
            }
            current.stop()
            transport = null
            activeRadioLink = null
            openSettings = null
            resetRxLevelHistory()
            sessions.values.toList().also { sessions.clear() }.forEach { dropped(it, "Schnittstelle getrennt") }
            _link.value = LinkState.Closed
            keepAlive.stop()
            rebuildConversations()
        }
    }

    private val events = object : TransportEvents {
        override fun monitor(entry: MonitorEntry) {
            _monitor.value = (_monitor.value + entry).takeLast(MONITOR_LIMIT)
        }

        override fun linkState(state: LinkState) {
            if (transport == null) return
            _link.value = state
            if (state == LinkState.Ready) {
                if (_settings.value.beaconEnabled && beaconJob == null) {
                    startBeaconLoop()
                }
                if (mailRetryJob == null) {
                    startMailRetryLoop()
                }
            } else {
                stopBeaconLoop()
                stopMailRetryLoop()
            }
            val text = when (state) {
                LinkState.Ready -> "Empfang läuft"
                LinkState.Opening -> "Schnittstelle wird geöffnet …"
                LinkState.Closed -> "Schnittstelle geschlossen"
                is LinkState.Error -> "Fehler: ${state.text}"
            }
            keepAlive.update(text)
        }

        override fun rxFrame(frame: Frame) = onRxFrame(frame)
        override fun rxAudioLevel(level: Int) = onRxAudioLevel(level)
        override fun uiFrame(frame: Frame) = onUiFrame(frame)
        override fun connected(conn: Ax25Connection, incoming: Boolean) = onConnected(conn, incoming)
        override fun data(conn: Ax25Connection, bytes: ByteArray) = onData(conn, bytes)

        override fun disconnected(conn: Ax25Connection, reason: String) {
            val session = sessions.remove(conn.id) ?: return
            dropped(session, reason)
            rebuildConversations()
        }
    }

    // ------------------------------------------------------------ Verbindungen

    /** Vorhandene Verbindung zur Gegenstelle oder eine neue; sonst der Grund. */
    private fun ensureSession(
        peer: String,
        mailOnly: Boolean,
        viaOverride: List<Address>? = null,
        connectRetry: Int? = null,
    ): Pair<Session?, String> {
        val existing = sessions.values.firstOrNull { it.peer == peer && it.receiver == null }
        if (existing != null) {
            if (existing.closing) return null to "Trennung läuft noch"
            if (!mailOnly) existing.mailOnly = false
            return existing to ""
        }
        val own = ownAddress() ?: return null to "kein Rufzeichen"
        val current = transport ?: return null to "Schnittstelle nicht verbunden"
        val via = viaOverride ?: peerPaths[peer] ?: if (peer == normalize(_settings.value.forwarder)) {
            forwarderVia()
        } else {
            emptyList()
        }
        val conn = try {
            current.connect(parseCall(peer), own, via, connectRetry = connectRetry)
        } catch (e: IllegalArgumentException) {
            return null to "Verbindung nicht möglich"
        } ?: return null to sendProblem()
        val session = Session(conn, peer)
        session.mailOnly = mailOnly
        sessions[conn.id] = session
        return session to ""
    }

    private fun sendProblem(): String {
        val current = transport
        return when {
            current == null || !current.isReady -> "Schnittstelle nicht verbunden"
            !current.mayTransmit -> "Senden gesperrt"
            else -> "Fehler"
        }
    }

    private fun onConnected(conn: Ax25Connection, incoming: Boolean) {
        val session = sessions.getOrPut(conn.id) { Session(conn, conn.remote.toString()) }
        session.connected = true
        val send: (ByteArray) -> Unit = { sendSessionBytes(session, it) }
        withBatchedSend(session) {
            if (incoming && conn.local.ssid == SMTP_SSID) {
                val receiver = MailReceiver(
                    conn.local.toString(),
                    send,
                    resumeStore = store.transfers,
                    resumePeer = session.peer,
                )
                receiver.onMail = { receiveMail(it) }
                receiver.onFinish = { closeLater(session) }
                session.receiver = receiver
                setMailStatus("Post von ${session.peer} kommt …")
                receiver.start()
            } else {
                val chat = ChatSession(conn.local.toString(), HOSTNAME, session.peer, send)
                chat.onHello = { _, hello ->
                    session.peerCaps = hello.caps
                    if (!session.helloSent) {
                        session.helloSent = true
                        chat.sendHello()
                    }
                    trySendPendingMail(session)
                }
                chat.onChat = { peer, text ->
                    addMessage(peer, false, text)
                    if (!isForeground()) notifier.notify("Chat von $peer", text)
                }
                chat.onMail = { receiveMail(it) }
                val fileReceiver = FileReceiver(
                    send = send,
                    maxSize = MAX_CHAT_FILE_BYTES,
                    autoAccept = true,
                )
                var currentStartTid: String? = null
                var currentStartSize = 0
                var currentStartTotal = 0
                fileReceiver.onAccepted = { filename, size ->
                    val tid = currentStartTid ?: UUID.randomUUID().toString().take(8)
                    val total = if (currentStartTotal > 0) currentStartTotal else size
                    addFileMessage(
                        session.peer,
                        false,
                        ChatFileInfo(tid, filename, size, 0, total, FileTransferState.TRANSFERRING, "Empfange …"),
                    )
                }
                fileReceiver.onProgress = { filename, received, total ->
                    updateIncomingFileProgress(session.peer, filename, received, total)
                }
                fileReceiver.onFinished = { file ->
                    val storedName = store.saveSharedFile(file.data)
                    updateFileTransfer(
                        file.transferId,
                        transferred = file.size,
                        total = file.size,
                        state = FileTransferState.DONE,
                        detail = "Empfangen",
                        storedName = storedName,
                    )
                    if (!isForeground()) {
                        notifier.notify("Datei von ${session.peer}", "${file.filename} (${file.size} Byte)")
                    }
                }
                fileReceiver.onRefused = { filename, reason ->
                    val tid = currentStartTid
                    val msg = translateFileError(reason)
                    if (tid != null) {
                        addFileMessage(
                            session.peer,
                            false,
                            ChatFileInfo(tid, filename, currentStartSize, 0, currentStartSize, FileTransferState.FAILED, msg),
                        )
                    } else {
                        failIncomingFile(session.peer, filename, msg)
                    }
                }
                session.fileReceiver = fileReceiver
                chat.onFileStart = { arg ->
                    val parsed = parseStartEx(arg)
                    currentStartTid = parsed?.transferId
                    currentStartSize = parsed?.size ?: 0
                    currentStartTotal = if (parsed != null && parsed.wireSize >= 0) parsed.wireSize else (parsed?.size ?: 0)
                    fileReceiver.start(arg)
                    currentStartTid = null
                }
                chat.onFileData = { arg -> fileReceiver.data(arg) }
                chat.onFileEnd = { arg -> fileReceiver.end(arg) }
                chat.onFileAck = { arg -> session.fileSend?.onAck(arg) }
                session.chat = chat
                if (!incoming) {
                    session.helloSent = true
                    chat.sendHello()
                    session.queuedTexts.forEach { chat.sendChat(it) }
                    session.queuedTexts.clear()
                    session.pendingFileSend?.let { pending ->
                        session.pendingFileSend = null
                        session.fileSend = pending
                        pending.start(System.currentTimeMillis())
                        startFileTick(session)
                    }
                    trySendPendingMail(session)
                }
            }
        }
        rebuildConversations()
    }

    private fun onData(conn: Ax25Connection, bytes: ByteArray) {
        val session = sessions[conn.id] ?: return
        withBatchedSend(session) {
            val receiver = session.receiver
            if (receiver != null) {
                receiver.onData(bytes)
                return@withBatchedSend
            }
            session.chat?.onData(bytes)
            session.sender?.onData(bytes)
        }
    }

    private fun sendSessionBytes(session: Session, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (session.batchingSend && !session.closing) {
            session.sendBatch.write(bytes)
        } else {
            transport?.send(session.conn, bytes)
        }
    }

    private fun flushSendBatch(session: Session) {
        if (session.sendBatch.size() <= 0) return
        val combined = session.sendBatch.toByteArray()
        session.sendBatch.reset()
        if (session.connected && !session.closing) {
            transport?.send(session.conn, combined)
        }
    }

    private inline fun withBatchedSend(session: Session, block: () -> Unit) {
        val outer = session.batchingSend
        session.batchingSend = true
        try {
            block()
        } finally {
            if (!outer) {
                session.batchingSend = false
                flushSendBatch(session)
            }
        }
    }

    private fun onRxAudioLevel(level: Int) {
        if (level < 0) return
        rxTotalLevelCount += 1
        if (rxRecentLevels.size >= RX_LEVEL_RECENT_WINDOW) {
            rxRecentLevels.removeFirst()
        }
        rxRecentLevels.addLast(level)
        _rxLevel.value = computeRxLevelInfo(
            recentLevels = rxRecentLevels.toList(),
            totalCount = rxTotalLevelCount,
            updatedAtMs = clockMs(),
        )
    }

    private fun resetRxLevelHistory() {
        rxRecentLevels.clear()
        rxTotalLevelCount = 0
        _rxLevel.value = RxLevelInfo()
    }

    private fun dropped(session: Session, reason: String) {
        session.queuedTexts.forEach { addMessage(session.peer, true, "*** Nicht gesendet ($reason): $it") }
        session.queuedTexts.clear()
        session.fileTickJob?.cancel()
        session.fileTickJob = null
        session.pendingFileSend?.cancel(reason)
        session.pendingFileSend = null
        session.fileSend?.cancel(reason)
        session.fileSend = null
        session.fileReceiver?.ids()?.forEach { tid ->
            updateFileTransfer(tid, state = FileTransferState.FAILED, detail = reason)
        }
        session.fileReceiver?.abortAll()
        if (session.sender != null) mailResult(session, false, reason)
        if (session.receiver != null && _mailStatus.value.endsWith("kommt …")) {
            setMailStatus("Empfang von ${session.peer} abgebrochen")
        }
        if (!session.connected && session.receiver == null && !session.mailOnly && !session.closing) {
            addMessage(session.peer, false, "*** Keine Verbindung: $reason")
        }
    }

    private fun close(session: Session) {
        flushSendBatch(session)
        session.closing = true
        transport?.disconnect(session.conn)
    }

    /** Die Gegenstelle trennt selbst; nur falls nicht, nach einer Weile nachhelfen. */
    private fun closeLater(session: Session) {
        scope.launch {
            delay(MAIL_IDLE_CLOSE_MS)
            if (sessions[session.conn.id] === session) close(session)
        }
    }

    // ------------------------------------------------------------ Mail

    private fun pumpOutbox() {
        while (sendingId == null) {
            val id = outbox.removeFirstOrNull() ?: return
            val item = _mails.value.firstOrNull { it.id == id } ?: continue
            val forwarder = normalize(_settings.value.forwarder)
            if (forwarder == null) {
                setMailState(id, MailState.FAILED)
                setMailStatus("Senden nicht möglich: kein Forwarder")
                continue
            }
            val current = transport
            if (current == null || !current.isReady || !current.mayTransmit) {
                setMailState(id, MailState.FAILED)
                setMailStatus("Senden nicht möglich: ${sendProblem()}")
                continue
            }
            sendingId = id
            mailAttemptForwarder = forwarder
            mailAttempts[id] = (mailAttempts[id] ?: 0) + 1
            mailCandidates.clear()
            mailCandidatesComputed = false
            if (!startMailAttempt(item, forwarder, isForwarder = true, via = forwarderVia())) {
                // Falls der Forwarder sofort scheitert (z. B. alte Sitzung schliesst noch),
                // direkt ueber die Ersatzkandidaten weiterlaufen.
                mailCandidatesComputed = true
                mailCandidates.addAll(selectMailCandidates(forwarder))
                var started = false
                while (mailCandidates.isNotEmpty()) {
                    val candidate = mailCandidates.removeFirst()
                    if (startMailAttempt(item, candidate, isForwarder = false, via = emptyList())) {
                        started = true
                        break
                    }
                }
                if (!started) {
                    finishMailFailed(id, sendProblem())
                }
            }
        }
    }

    private fun startMailAttempt(
        item: MailItem,
        peer: String,
        isForwarder: Boolean,
        via: List<Address>,
    ): Boolean {
        val (session, _) = ensureSession(
            peer = peer,
            mailOnly = true,
            viaOverride = via,
            connectRetry = MAIL_CONNECT_RETRIES,
        )
        if (session == null) return false
        val mail = Mail(item.from, item.to, item.subject, item.body, item.id)
        val sender = MailSender(item.from) { sendSessionBytes(session, it) }
        sender.onResult = { ok, detail -> mailResult(session, ok, detail) }
        mailCurrentPeer = peer
        mailCurrentIsForwarder = isForwarder
        session.sender = sender
        session.pendingMail = mail
        session.mailSent = false
        val status = if (isForwarder) {
            "Sende Mail an ${item.to} über $peer …"
        } else {
            "${mailAttemptForwarder ?: ""} nicht erreichbar, versuche $peer …"
        }
        setMailStatus(status)
        mailTimeout?.cancel()
        mailTimeout = scope.launch {
            delay(MAIL_BASE_TIMEOUT_MS + item.body.toByteArray().size * MAIL_MS_PER_BYTE)
            mailResult(session, false, "Zeitüberschreitung")
        }
        mailHelloTimeout?.cancel()
        // Faehigkeiten der Gegenstelle abwarten; ohne HELLO faellt der Versand
        // nach kurzer Wartezeit auf den bisherigen Weg (ohne Fortsetzung) zurueck.
        mailHelloTimeout = scope.launch {
            delay(MAIL_HELLO_WAIT_MS)
            if (session.peerCaps == null) session.peerCaps = emptySet()
            trySendPendingMail(session)
        }
        trySendPendingMail(session)
        return true
    }

    /** Mail absetzen, sobald Verbindung und (ggf.) Faehigkeiten vorliegen. */
    private fun trySendPendingMail(session: Session) {
        val mail = session.pendingMail ?: return
        val sender = session.sender ?: return
        if (session.mailSent || !session.connected) return
        val caps = session.peerCaps ?: return // auf HELLO oder Zeitueberwachung warten
        session.mailSent = true
        withBatchedSend(session) {
            sender.sendMail(mail, resume = MAIL_RESUME_CAP in caps)
        }
    }

    private fun mailResult(session: Session, ok: Boolean, detail: String) {
        val id = sendingId ?: return
        if (session.sender == null) return
        mailTimeout?.cancel()
        mailHelloTimeout?.cancel()
        session.sender = null
        session.pendingMail = null
        session.mailSent = false
        val peer = mailCurrentPeer ?: session.peer
        val wasForwarder = mailCurrentIsForwarder
        if (session.mailOnly && (!ok || !wasForwarder || outbox.isEmpty()) && sessions[session.conn.id] === session) {
            close(session)
        }
        if (ok) {
            sendingId = null
            mailAttemptForwarder = null
            mailCandidates.clear()
            mailCandidatesComputed = false
            mailCurrentPeer = null
            mailAttempts.remove(id)
            val forwardedVia = if (wasForwarder) "" else peer
            setMailState(id, MailState.SENT, forwardedVia = forwardedVia)
            setMailStatus(
                if (wasForwarder) {
                    "Mail an den Forwarder übergeben"
                } else {
                    "Mail an $peer zur Weiterleitung übergeben"
                },
            )
            pumpOutbox()
            return
        }
        // Ausweichen nur, wenn der Forwarder nicht erreichbar war (3 SABM ohne Antwort).
        // Hat er geantwortet (Ablehnung, Abbruch mittendrin), bleibt es bei "Fehlgeschlagen".
        if (wasForwarder && session.connected) {
            finishMailFailed(id, detail)
            return
        }
        val current = transport
        if (current == null || !current.isReady || !current.mayTransmit) {
            finishMailFailed(id, detail)
            return
        }
        if (!mailCandidatesComputed) {
            mailCandidatesComputed = true
            val forwarder = mailAttemptForwarder
            if (forwarder != null) {
                mailCandidates.addAll(selectMailCandidates(forwarder))
            }
        }
        val item = _mails.value.firstOrNull { it.id == id }
        if (item == null) {
            sendingId = null
            mailAttemptForwarder = null
            mailCandidates.clear()
            mailCandidatesComputed = false
            mailCurrentPeer = null
            pumpOutbox()
            return
        }
        while (mailCandidates.isNotEmpty()) {
            val nextPeer = mailCandidates.removeFirst()
            if (startMailAttempt(item, nextPeer, isForwarder = false, via = emptyList())) {
                return
            }
        }
        finishMailFailed(id, detail)
    }

    private fun finishMailFailed(id: String, detail: String) {
        sendingId = null
        mailAttemptForwarder = null
        mailCandidates.clear()
        mailCandidatesComputed = false
        mailCurrentPeer = null
        val attempts = mailAttempts[id] ?: 0
        setMailState(id, MailState.FAILED, forwardedVia = "")
        val status = when {
            attempts >= mailMaxAutoRetries ->
                "Senden nach $mailMaxAutoRetries Versuchen fehlgeschlagen: $detail"
            attempts > 0 ->
                "Senden fehlgeschlagen (Versuch $attempts/$mailMaxAutoRetries): $detail"
            else ->
                "Senden fehlgeschlagen: $detail"
        }
        setMailStatus(status)
        pumpOutbox()
    }

    private fun startMailRetryLoop() {
        mailRetryJob?.cancel()
        mailRetryJob = scope.launch {
            while (isActive) {
                delay(mailRetryIntervalMs)
                retryFailedMails()
            }
        }
    }

    private fun stopMailRetryLoop() {
        mailRetryJob?.cancel()
        mailRetryJob = null
    }

    private fun retryFailedMails() {
        if (sendingId != null || outbox.isNotEmpty()) return
        if (ownAddress() == null || normalize(_settings.value.forwarder) == null) return
        val current = transport ?: return
        if (!current.isReady || !current.mayTransmit) return
        val next = _mails.value.asReversed().firstOrNull { item ->
            item.state == MailState.FAILED &&
                validCall(item.to) &&
                (mailAttempts[item.id] ?: 0) < mailMaxAutoRetries
        } ?: return
        setMailState(next.id, MailState.SENDING, forwardedVia = "")
        outbox.addLast(next.id)
        pumpOutbox()
    }

    /**
     * Waehlt bis zu drei Ersatzstationen aus der eigenen MHeard-Liste:
     * gleiches Medium, in den letzten 30 min gehoert, nicht eigenes Grundrufzeichen,
     * nicht der Forwarder und als GNOS-Station erkannt; zuletzt gehoerte zuerst.
     */
    internal fun selectMailCandidates(forwarder: String, nowMs: Long = clockMs()): List<String> {
        val activeSettings = openSettings ?: _settings.value
        val activeMedium = if (activeSettings.interfaceType.isRadio()) {
            MHeardMedium.UKW
        } else {
            MHeardMedium.HAMNET
        }
        val ownBase = ownAddress()?.call
        val cutoffMs = nowMs - MHEARD_CANDIDATE_MAX_AGE_MS
        return _mheard.value
            .asSequence()
            .filter { it.medium == activeMedium }
            .filter { it.isGnos }
            .filter { it.timeMs >= cutoffMs }
            .mapNotNull { entry ->
                val norm = normalize(entry.call) ?: return@mapNotNull null
                if (norm == forwarder) return@mapNotNull null
                if (ownBase != null && parseCall(norm).call == ownBase) return@mapNotNull null
                norm to entry.timeMs
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .take(MAX_MAIL_CANDIDATES)
            .toList()
    }

    private fun receiveMail(mail: Mail) {
        val known = mail.msgid?.let { id -> _mails.value.firstOrNull { it.id == id } }
        if (known != null && known.state == MailState.RECEIVED) return // erneute Zustellung
        val id = when {
            mail.msgid.isNullOrEmpty() -> UUID.randomUUID().toString()
            known != null -> "${mail.msgid}-r"
            else -> mail.msgid
        }
        val item = MailItem(
            id, mail.from, mail.to, mail.subject, mail.body,
            System.currentTimeMillis(), MailState.RECEIVED, read = false,
        )
        saveMails(listOf(item) + _mails.value)
        setMailStatus("Neue Mail von ${mail.from}")
        if (!isForeground()) {
            notifier.notify("Neue Mail von ${mail.from}", mail.subject.ifBlank { "(kein Betreff)" })
        }
    }

    private fun setMailState(id: String, state: MailState, forwardedVia: String? = null) {
        saveMails(
            _mails.value.map {
                if (it.id == id) {
                    it.copy(state = state, forwardedVia = forwardedVia ?: it.forwardedVia)
                } else {
                    it
                }
            },
        )
    }

    private fun saveMails(mails: List<MailItem>) {
        _mails.value = mails
        store.saveMails(mails)
    }

    private fun setMailStatus(text: String) {
        _mailStatus.value = text
    }

    // ------------------------------------------------------------ MHeard

    private fun onRxFrame(frame: Frame) {
        if (frame.src.call.isBlank()) return
        val own = ownAddress()
        // Eigenes Rufzeichen (exakt mit SSID) auslassen
        if (own != null && frame.src == own) return

        val srcCall = frame.src.toString()
        val medium = if (openSettings?.interfaceType?.isRadio() == true) {
            MHeardMedium.UKW
        } else {
            MHeardMedium.HAMNET
        }
        val repeatedPath = frame.digis.filter { it.cBit }.joinToString(",") { it.toString() }
        val beaconText = if (frame.type == "UI" && frame.dst.call == "BEACON") {
            val txt = frame.text(200).trim()
            if (txt.isEmpty() || txt.startsWith("GNOS/1 MHEARD") || txt.startsWith("GNOS/1 BROADCAST")) {
                null
            } else {
                txt
            }
        } else {
            null
        }

        val now = clockMs()
        val frameIsGnos = isGnosFrame(frame)
        val current = _mheard.value
        val existing = current.firstOrNull { it.call == srcCall && it.medium == medium }
        val updated = if (existing != null) {
            existing.copy(
                timeMs = now,
                path = repeatedPath,
                beaconText = beaconText ?: existing.beaconText,
                count = existing.count + 1,
                isGnos = existing.isGnos || frameIsGnos,
            )
        } else {
            MHeardEntry(
                call = srcCall,
                medium = medium,
                timeMs = now,
                path = repeatedPath,
                beaconText = beaconText ?: "",
                count = 1,
                isGnos = frameIsGnos,
            )
        }
        _mheard.value = (listOf(updated) + current.filterNot { it.call == srcCall && it.medium == medium })
            .sortedByDescending { it.timeMs }
            .take(Store.MAX_MHEARD)
        scheduleMHeardSave()
    }

    private fun isGnosFrame(frame: Frame): Boolean {
        val info = frame.info
        if (info.size < GNOS1_PREFIX.size) return false
        for (i in GNOS1_PREFIX.indices) {
            if (info[i] != GNOS1_PREFIX[i]) return false
        }
        return true
    }

    private fun scheduleMHeardSave() {
        mheardDirty = true
        if (mheardSaveJob != null) return
        mheardSaveJob = scope.launch {
            delay(mheardSaveDelayMs)
            mheardSaveJob = null
            flushMHeard()
        }
    }

    private fun flushMHeard() {
        if (!mheardDirty) return
        mheardDirty = false
        store.saveMHeard(_mheard.value)
    }

    // ------------------------------------------------------------ Chat, Rundruf

    private fun onUiFrame(frame: Frame) {
        val text = frame.info.toString(Charsets.UTF_8).trim()
        val own = ownAddress()
        if (text.startsWith("GNOS/1 BROADCAST")) {
            val info = Broadcast.parse(text, frame.src.toString()) ?: return
            if (own != null && info.call == own.toString()) return
            val now = System.currentTimeMillis()
            val shown = if (info.prio) "[PRIO] ${info.text}" else info.text
            val repeat = _broadcasts.value.any {
                it.from == info.call && it.text == shown && now - it.timeMs < BROADCAST_REPEAT_MS
            }
            if (!repeat) {
                addBroadcast(BroadcastMessage(info.call, false, shown, now))
                if (_settings.value.notifyBroadcasts && !isForeground()) {
                    notifier.notify("Rundruf von ${info.call}", shown)
                }
            }
        } else if (text.startsWith(MailQuery.MAILQA) && own != null &&
            frame.dst.call == own.call && frame.dst.ssid == own.ssid
        ) {
            val forwarder = normalize(_settings.value.forwarder) ?: return
            if (frame.src.call != parseCall(forwarder).call) return
            val count = MailQuery.parse(text) ?: return
            queryTimeout?.cancel()
            setMailStatus(if (count > 0) "${frame.src}: $count Mail(s), Zustellung folgt" else "${frame.src}: keine Mail")
        }
    }

    private fun addMessage(peer: String, outgoing: Boolean, text: String) {
        val message = ChatMessage(peer, outgoing, text, System.currentTimeMillis())
        _messages.value = (_messages.value + message).takeLast(Store.MAX_HISTORY)
        store.saveChats(_messages.value)
        rebuildConversations()
    }

    private fun addFileMessage(peer: String, outgoing: Boolean, file: ChatFileInfo) {
        val label = "Datei: ${file.name}"
        val message = ChatMessage(peer, outgoing, label, System.currentTimeMillis(), file = file)
        _messages.value = (_messages.value + message).takeLast(Store.MAX_HISTORY)
        store.saveChats(_messages.value)
        rebuildConversations()
    }

    private fun updateFileTransfer(
        transferId: String,
        transferred: Int? = null,
        total: Int? = null,
        state: FileTransferState? = null,
        detail: String? = null,
        storedName: String? = null,
    ) {
        var changed = false
        val updated = _messages.value.map { msg ->
            val f = msg.file
            if (f != null && f.transferId == transferId) {
                changed = true
                msg.copy(
                    file = f.copy(
                        transferred = transferred ?: f.transferred,
                        total = total ?: f.total,
                        state = state ?: f.state,
                        detail = detail ?: f.detail,
                        storedName = storedName ?: f.storedName,
                    ),
                )
            } else {
                msg
            }
        }
        if (changed) {
            _messages.value = updated
            store.saveChats(updated)
            rebuildConversations()
        }
    }

    private fun updateIncomingFileProgress(peer: String, filename: String, received: Int, total: Int) {
        val target = _messages.value.lastOrNull { msg ->
            !msg.outgoing && msg.peer == peer && msg.file != null &&
                msg.file.name == filename && msg.file.state == FileTransferState.TRANSFERRING
        } ?: return
        updateFileTransfer(
            target.file!!.transferId,
            transferred = received,
            total = total,
            detail = "Empfange …",
        )
    }

    private fun failIncomingFile(peer: String, filename: String, reason: String) {
        val target = _messages.value.lastOrNull { msg ->
            !msg.outgoing && msg.peer == peer && msg.file != null &&
                msg.file.name == filename && msg.file.state == FileTransferState.TRANSFERRING
        } ?: return
        updateFileTransfer(
            target.file!!.transferId,
            state = FileTransferState.FAILED,
            detail = reason,
        )
    }

    private fun startFileTick(session: Session) {
        session.fileTickJob?.cancel()
        session.fileTickJob = scope.launch {
            // Die Bloecke liegen sofort komplett in der Warteschlange der Verbindung;
            // der echte Fortschritt ergibt sich aus den noch offenen Rahmen.
            var queued = 0
            while (isActive && session.fileSend != null) {
                delay(FILE_TICK_MS)
                val now = System.currentTimeMillis()
                val sending = session.fileSend
                if (sending != null && sending.phase == FileSendSession.Phase.WAIT_END) {
                    val open = transport?.pendingFrames(session.conn) ?: 0
                    if (open > 0) {
                        queued = maxOf(queued, open, sending.sender.totalChunks + 1)
                        sending.hold(now)
                        val total = sending.sender.wireSize
                        updateFileTransfer(
                            sending.transferId,
                            transferred = (total.toLong() * (queued - open) / queued).toInt(),
                            total = total,
                            detail = "Sende …",
                        )
                    }
                }
                session.fileSend?.tick(now)
                val stale = session.fileReceiver?.abortStale(now, FILE_STALE_TIMEOUT_MS).orEmpty()
                for (name in stale) {
                    failIncomingFile(session.peer, name, "Zeitueberschreitung")
                }
            }
        }
    }

    private fun translateFileError(detail: String): String = when {
        detail.startsWith("file too large") -> "Datei zu gross (max. $MAX_CHAT_FILE_BYTES Byte)"
        detail == "aborted" -> "Abgebrochen"
        detail == "automatic acceptance disabled" -> "Empfang deaktiviert"
        detail == "SHA-256 does not match" -> "Pruefsumme stimmt nicht"
        detail == "decompression failed" -> "Entpacken fehlgeschlagen"
        detail.startsWith("timeout") -> "Zeitueberschreitung"
        else -> detail
    }

    private fun addBroadcast(message: BroadcastMessage) {
        _broadcasts.value = (_broadcasts.value + message).takeLast(Store.MAX_HISTORY)
        store.saveBroadcasts(_broadcasts.value)
    }

    private fun rebuildConversations() {
        val history = _messages.value.groupBy { it.peer }
        val chats = sessions.values.filter { it.receiver == null && !it.mailOnly }
        val peers = history.keys + openedPeers.keys + chats.map { it.peer }
        _conversations.value = peers.map { peer ->
            val last = history[peer]?.lastOrNull()
            val session = chats.firstOrNull { it.peer == peer }
            val state = when {
                session == null || session.closing -> PeerState.DISCONNECTED
                session.connected -> PeerState.CONNECTED
                else -> PeerState.CONNECTING
            }
            val lastText = when {
                last == null -> ""
                last.file != null -> "Datei: ${last.file.name}"
                else -> last.text
            }
            Conversation(peer, state, lastText, last?.timeMs ?: openedPeers[peer] ?: 0L)
        }.sortedByDescending { it.lastTimeMs }
    }

    // ------------------------------------------------------------ Bake

    private fun startBeaconLoop() {
        beaconJob?.cancel()
        beaconJob = scope.launch {
            delay(beaconInitialDelayMs)
            while (isActive) {
                sendBeacon()
                delay(beaconIntervalMs)
            }
        }
    }

    private fun stopBeaconLoop() {
        beaconJob?.cancel()
        beaconJob = null
    }

    private fun sendBeacon() {
        if (!_settings.value.beaconEnabled) return
        val own = ownAddress() ?: return
        val current = transport ?: return
        if (!current.isReady) return
        val info = "GNOS/1 BEACON $own QRV mobil".toByteArray(Charsets.UTF_8)
        current.sendUi(own, Address("BEACON"), info, digis = forwarderVia())
    }

    // ------------------------------------------------------------ Hilfen

    private fun forwarderVia(): List<Address> = parsePath(_settings.value.forwarderPath) ?: emptyList()

    private fun parsePath(raw: String): List<Address>? {
        val tokens = raw.split(',', ' ', '\t', '\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.size > MAX_DIGIS) return null
        return try {
            tokens.map { parseCall(it) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun ownAddress(): Address? = try {
        _settings.value.callsign.takeIf { it.isNotBlank() }?.let { parseCall(it) }
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun normalize(call: String): String? = try {
        parseCall(call).toString()
    } catch (e: IllegalArgumentException) {
        null
    }
}
