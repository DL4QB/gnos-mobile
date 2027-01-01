package de.gnos.mobile.core

import android.util.Log
import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.SMTP_SSID
import de.gnos.mobile.protocol.gnos.BcDel
import de.gnos.mobile.protocol.gnos.Bcsync
import de.gnos.mobile.protocol.gnos.Broadcast
import de.gnos.mobile.protocol.gnos.ChatSession
import de.gnos.mobile.protocol.gnos.Convers
import de.gnos.mobile.protocol.gnos.FileReceiver
import de.gnos.mobile.protocol.gnos.FileSendSession
import de.gnos.mobile.protocol.gnos.FileSender
import de.gnos.mobile.protocol.gnos.HELLO_CAPS
import de.gnos.mobile.protocol.gnos.Imgsync
import de.gnos.mobile.protocol.gnos.Mail
import de.gnos.mobile.protocol.gnos.MeshRoutes
import de.gnos.mobile.protocol.gnos.Meshsync
import de.gnos.mobile.protocol.gnos.RELAY_SSID
import de.gnos.mobile.protocol.gnos.RelayEndpoint
import de.gnos.mobile.protocol.gnos.MAIL_RESUME_CAP
import de.gnos.mobile.protocol.gnos.MailQuery
import de.gnos.mobile.protocol.gnos.MailReceiver
import de.gnos.mobile.protocol.gnos.MailSender
import de.gnos.mobile.protocol.gnos.ackLine
import de.gnos.mobile.protocol.gnos.encodeUtf8
import de.gnos.mobile.protocol.gnos.gatewayForwardSubject
import de.gnos.mobile.protocol.gnos.isEmailAddress
import de.gnos.mobile.protocol.gnos.normalizeMailRecipient
import de.gnos.mobile.protocol.gnos.parseStartEx
import de.gnos.mobile.protocol.gnos.safeFilename
import de.gnos.mobile.protocol.gnos.validCall
import de.gnos.mobile.protocol.gnos.validMailRecipient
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
import kotlinx.coroutines.flow.update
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
private const val BCDEL_KEEP_MS = 24 * 3600 * 1000L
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
private const val BROADCAST_SYNC_HOURS_SEC = 24 * 3600.0
private const val BROADCAST_SYNC_HELLO_TIMEOUT_MS = 30_000L
private const val BROADCAST_SYNC_ANSWER_TIMEOUT_MS = 300_000L
private const val BROADCAST_SYNC_CLOSE_DELAY_MS = 1_500L
private const val MESHCOM_SYNC_HOURS_SEC = 3 * 3600.0
private const val MESHCOM_SYNC_HELLO_TIMEOUT_MS = 30_000L
private const val MESHCOM_SYNC_ANSWER_TIMEOUT_MS = 300_000L
private const val MESHCOM_SYNC_CLOSE_DELAY_MS = 1_500L
private const val CONVERS_INVITE_TIMEOUT_MS = 60_000L
private const val CONVERS_ROOM_CALL_SUFFIX = "-11"
private const val CONVERS_ROOM_CHANNEL = "262"
private const val MEDIA_HELLO_TIMEOUT_MS = 30_000L
private const val MEDIA_ANSWER_TIMEOUT_MS = 180_000L
private const val MEDIA_CLOSE_DELAY_MS = 1_500L
const val MAX_MEDIA_BYTES = 6144

/** Funk-Mail bauen: E-Mail-Empfaenger gehen als Gateway-Mail an den Forwarder. */
internal fun wireMailFor(item: MailItem, gatewayCall: String): Mail {
    val recipient = normalizeMailRecipient(item.to)
    if (!isEmailAddress(recipient)) {
        return Mail(item.from, item.to, item.subject, item.body, item.id)
    }
    return Mail(
        from = item.from,
        to = gatewayCall,
        subject = gatewayForwardSubject(recipient, item.subject),
        body = item.body,
        msgid = item.id,
    )
}

/**
 * Takt-Hinweis im Mesh-HELLO auf HAMNET (v<L>): Klasse f = 249 s, passend
 * zum gnos-ng-Grundtakt von 200 s plus Jitter. Ohne v stuft gnos-ng die App
 * als Altstation ein und haelt den gemeinsamen HAMNET-Kanal auf 200 s fest.
 * ``c`` markiert die App als Endstation/Client: sie ist nie Mail-Transit
 * (kein alternativer Forwarder).
 */
private const val MESH_HELLO_FLAGS_HAMNET = "mcvf"
private const val MESH_HELLO_FLAGS_RADIO = "mc"

/** Abstand fuer periodische Mesh-HELLOs auf HAMNET (kleiner als die 249-s-Klasse). */
private const val MESH_HELLO_REFRESH_MS = 200_000L

/** Abstand fuer periodische Mesh-HELLOs auf Funk (haelt die Nachbarschaft frisch). */
private const val MESH_HELLO_REFRESH_RADIO_MS = 600_000L

/** 1:1-Chat-Relay (Knotenkette): AX.25-SABM-Versuche und Zeitlimits. */
private const val RELAY_CONNECT_RETRIES = 1
private const val RELAY_SETUP_TIMEOUT_MS = 90_000L
private const val RELAY_TARGET_OPEN_TIMEOUT_MS = 15_000L
private val RELAY_CHAT_COMMANDS = setOf("HELLO", "CHAT", "TYPING", "NOTICE")

/** Wartezeit auf eine DSR-Antwort (RREP) vor dem Verbindungsaufbau. */
private const val DSR_WAIT_MS = 4_000L

/** Nach der ersten RREP kurz auf die kuerzere/Forwarder-Antwort warten. */
private const val DSR_REPLY_GRACE_MS = 1_500L
private const val DSR_POLL_MS = 100L
private const val DSR_TTL_HOPS = 3
private const val DSR_RELAY_TTL_HOPS = 6

/** Neue Routensuche, wenn eine bekannte Route nicht antwortet (z. B. Forwarder weg). */
private const val DSR_FAILOVER_TTL_HOPS = 6
private const val DSR_FAILOVER_WAIT_MS = 6_000L

/** Groesstes Info-Feld eines Rundrufs (bleibt FX.25-tauglich). */
private const val MAX_BROADCAST_BYTES = 200
private const val APRS_AUTO_INTERVAL_MS = 5 * 60_000L

/** 1:1-Chat: hoechstens ein Schreib-Signal alle 10 s, sichtbar fuer 15 s. */
private const val TYPING_INTERVAL_MS = 10_000L
private const val TYPING_TTL_MS = 15_000L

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

/** Haelt den Prozess fuer die 5-Minuten-APRS-Automatik am Leben. */
interface AprsKeepAlive {
    fun start()
    fun stop()
}

private object NoAprsKeepAlive : AprsKeepAlive {
    override fun start() {}
    override fun stop() {}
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
    private val tone: (MessageTone) -> Unit = {},
    private val isForeground: () -> Boolean = { false },
    private val beaconInitialDelayMs: Long = BEACON_INITIAL_DELAY_MS,
    private val beaconIntervalMs: Long = BEACON_INTERVAL_MS,
    private val mheardSaveDelayMs: Long = MHEARD_SAVE_DELAY_MS,
    private val mailRetryIntervalMs: Long = MAIL_RETRY_INTERVAL_MS,
    private val mailMaxAutoRetries: Int = MAIL_MAX_AUTO_RETRIES,
    private val ax25Params: Ax25Params? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val typingTtlMs: Long = TYPING_TTL_MS,
    private val broadcastSyncInitialDelayMs: Long = 2_000L,
    private val meshGraphRefreshMs: Long = 5_000L,
    private val bcDelParser: (String) -> Pair<String, String>? = { BcDel.parseRevoke(it) },
    private val meshComSyncInitialDelayMs: Long = 8_000L,
    private val meshComSyncIntervalMs: Long = 300_000L,
    private val meshComRetentionMs: Long = 6L * 3600L * 1000L,
    private val aprs: AprsGateway = NoAprsGateway,
    private val aprsAutoIntervalMs: Long = APRS_AUTO_INTERVAL_MS,
    private val aprsKeepAlive: AprsKeepAlive = NoAprsKeepAlive,
) : GnosCore {

    private val _settings = MutableStateFlow(store.loadSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _meshRouteGraph = MutableStateFlow(MeshRouteGraph())
    override val meshRouteGraph: StateFlow<MeshRouteGraph> = _meshRouteGraph.asStateFlow()

    private val _link = MutableStateFlow<LinkState>(LinkState.Closed)
    override val link: StateFlow<LinkState> = _link.asStateFlow()

    private val _rxLevel = MutableStateFlow(RxLevelInfo())
    override val rxLevel: StateFlow<RxLevelInfo> = _rxLevel.asStateFlow()

    private val _monitor = MutableStateFlow<List<MonitorEntry>>(emptyList())
    override val monitor: StateFlow<List<MonitorEntry>> = _monitor.asStateFlow()

    private val _messages = MutableStateFlow(store.loadChats())
    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _typingPeers = MutableStateFlow<Set<String>>(emptySet())
    override val typingPeers: StateFlow<Set<String>> = _typingPeers.asStateFlow()
    private val typingClearJobs = mutableMapOf<String, Job>()

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    private val _broadcasts = MutableStateFlow(store.loadBroadcasts())
    override val broadcasts: StateFlow<List<BroadcastMessage>> = _broadcasts.asStateFlow()
    // Widerrufene Rundruf-Kennungen (mid -> Ablauf in ms), 24 h merken
    private val revokedBroadcasts: MutableMap<String, Long> =
        LinkedHashMap(store.loadRevokedBroadcasts())

    private val _broadcastStatus = MutableStateFlow("")
    override val broadcastStatus: StateFlow<String> = _broadcastStatus.asStateFlow()

    private val _meshComEntries = MutableStateFlow(
        store.loadMeshCom().filter { it.tsMs >= clockMs() - meshComRetentionMs }
    )
    override val meshComEntries: StateFlow<List<MeshComEntry>> = _meshComEntries.asStateFlow()

    private val _meshComStatus = MutableStateFlow("")
    override val meshComStatus: StateFlow<String> = _meshComStatus.asStateFlow()

    private val _convers = MutableStateFlow(ConversUiState(lines = store.loadConversLines()))
    override val convers: StateFlow<ConversUiState> = _convers.asStateFlow()

    private val _media = MutableStateFlow(MediaUiState())
    override val media: StateFlow<MediaUiState> = _media.asStateFlow()
    private var mediaSession: Session? = null
    private var mediaActive = false
    private var conversLines: List<ConversLine> = _convers.value.lines
    private var conversSession: Session? = null
    private var conversChannel = _convers.value.lines.lastOrNull()?.channel ?: ""
    private var conversNick = ""
    private var conversTopic = ""
    private var conversConfirmId: String? = null
    private var conversRoomMode = false
    private var conversConnecting = false
    private val conversMembers = LinkedHashSet<String>()
    private var pendingInvite: ConversInvite? = null
    private var pendingInviteSession: Session? = null
    private var inviteTimeoutJob: Job? = null
    private var inviteSeq: Int = 0

    private val _mails = MutableStateFlow(
        // Beim letzten Beenden noch unterwegs = nicht bestaetigt
        store.loadMails().map { if (it.state == MailState.SENDING) it.copy(state = MailState.FAILED) else it },
    )
    override val mails: StateFlow<List<MailItem>> = _mails.asStateFlow()

    private val _mailStatus = MutableStateFlow("")
    override val mailStatus: StateFlow<String> = _mailStatus.asStateFlow()

    private val _mheard = MutableStateFlow(store.loadMHeard())
    override val mheard: StateFlow<List<MHeardEntry>> = _mheard.asStateFlow()

    private val _aprsStatus = MutableStateFlow("")
    override val aprsStatus: StateFlow<String> = _aprsStatus.asStateFlow()

    /** Eine AX.25-Verbindung mit ihrer Aufgabe. */
    private class Session(val conn: Ax25Connection, var peer: String) {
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

        /** Letztes eigenes Schreib-Signal an diese Gegenstelle (Drosselung). */
        var lastTypingSentMs = 0L

        /** Nur fuer eine Mail aufgebaut: danach wieder trennen. */
        var mailOnly = false
        val queuedTexts = mutableListOf<String>()
        var fileSend: FileSendSession? = null
        var pendingFileSend: FileSendSession? = null
        var fileReceiver: FileReceiver? = null
        var fileTickJob: Job? = null
        var batchingSend = false
        val sendBatch = ByteArrayOutputStream()

        /** Laufender Rundruf-Abgleich auf dieser Verbindung. */
        var bcsync: Bcsync.Session? = null
        var bcsyncStarted = false
        var bcsyncTimeoutJob: Job? = null

        /** Laufender MeshCom-Live-Abgleich auf dieser Verbindung. */
        var meshsync: Meshsync.Session? = null
        var meshsyncStarted = false
        var meshsyncTimeoutJob: Job? = null

        /** CONVERS-Zeile, die nach dem Verbindungsaufbau gesendet wird. */
        var pendingConversLine: String? = null

        /** Direkte Verbindung zum Convers-Raum (Kanal 262). */
        var conversRoom = false
        var conversRoomEntered = false
        var pendingConversRoom = false

        /** Media-Abgleich (letztes Bild holen oder Bild hochladen). */
        var mediaClient: MediaClient? = null
        var mediaClientStarted = false
        var mediaTimeoutJob: Job? = null

        /** Automatisch aus Mesh-Routen gewaehlter Digipeater-Weg und Alternativen. */
        var autoRouteCurrent: List<Address> = emptyList()
        val autoRouteRemaining = mutableListOf<List<Address>>()
        val autoRouteTried = mutableListOf<List<Address>>()

        /** Verbindung darf automatisch (DSR) geroutet und neu gesucht werden. */
        var autoRouted = false

        /** Zahl der DSR-Neuversuche nach ausbleibender Antwort (hoechstens 1). */
        var dsrFailovers = 0

        /** 1:1-Chat-Relay (Knotenkette): Rolle caller/target, Protokoll-Endpunkt. */
        var relayRole = ""
        var relay: RelayEndpoint? = null
        var relayReady = false
        var relaySetupJob: Job? = null
        var relayTarget = ""
        var relayHops: List<String> = emptyList()
        var relayCurrentHops: List<Address> = emptyList()
        var relayFallbackVia: List<List<Address>> = emptyList()
        var relayFallbackRelay: List<List<Address>> = emptyList()
        var relayFallbackHandled = false

        /** Eingehender Relay-Aufbau: erst nach akzeptiertem OPEN als Chat sichtbar. */
        var relayPendingIncoming = false
    }

    private val meshRoutes = MeshRoutes(clockMs)
    private var meshHelloSeq = 0
    private var meshHelloJob: Job? = null
    private var meshHelloKeys: String = ""

    private val linkMutex = Mutex()
    private var transport: Transport? = null
    private var activeRadioLink: RadioLink? = null
    private var openSettings: AppSettings? = null
    private var appliedRxLevelPercent: Int = _settings.value.rxLevelPercent
    private val rxRecentLevels = ArrayDeque<Int>()
    private var rxTotalLevelCount: Int = 0
    private val sessions = LinkedHashMap<Long, Session>()
    private val peerEpochs = HashMap<String, Int>()
    private fun peerEpoch(name: String): Int = peerEpochs[name] ?: 0
    private fun bumpPeerEpoch(name: String) {
        peerEpochs[name] = peerEpoch(name) + 1
    }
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
    private var broadcastSyncAutoJob: Job? = null
    private var broadcastSyncSession: Session? = null
    private var broadcastSyncActive = false
    private var meshComSyncAutoJob: Job? = null
    private var meshComSyncSession: Session? = null
    private var meshComSyncActive = false
    private var aprsAutoJob: Job? = null
    private var aprsKeepAliveStarted = false

    private var meshGraphJob: Job? = null
    private var meshComPruneJob: Job? = null
    private var meshGraphMedium: String? = null

    init {
        val stored = store.loadMedia()
        if (stored.isNotEmpty()) {
            _media.value = MediaUiState(items = stored)
        }
        rebuildConversations()
        meshGraphJob = scope.launch {
            refreshMeshRouteGraph()
            while (true) {
                delay(meshGraphRefreshMs.coerceAtLeast(1L))
                if (_link.value == LinkState.Ready || _meshRouteGraph.value.neighbors.isNotEmpty() ||
                    _meshRouteGraph.value.routes.isNotEmpty() || _meshRouteGraph.value.downLinks.isNotEmpty()
                ) refreshMeshRouteGraph()
            }
        }
        meshComPruneJob = scope.launch {
            while (true) {
                delay(60_000L)
                pruneMeshComEntries()
            }
        }
        updateAprsAutoJob()
    }

    private fun pruneMeshComEntries() {
        val cutoffMs = clockMs() - meshComRetentionMs
        val current = _meshComEntries.value
        val kept = current.filter { it.tsMs >= cutoffMs }
        if (kept.size != current.size) {
            _meshComEntries.value = kept
            store.saveMeshCom(kept)
        }
    }

    private fun refreshMeshRouteGraph() {
        val now = clockMs()
        val medium = if ((openSettings ?: _settings.value).interfaceType == InterfaceType.HAMNET) "HAMNET" else "UKW"
        if (meshGraphMedium != null && meshGraphMedium != medium) {
            // Alte Nachbarn/Routen gehoeren zum Medium der vorherigen Schnittstelle.
            meshRoutes.clear()
            meshHelloKeys = ""
        }
        meshGraphMedium = medium
        val topology = meshRoutes.topologySnapshot(now)
        _meshRouteGraph.value = MeshRouteGraph(
            ownCall = normalize(_settings.value.callsign) ?: "",
            enabled = _link.value == LinkState.Ready,
            medium = medium,
            neighbors = topology.neighbors.map { MeshRouteNeighbor(it.call, it.quality, it.bidir, ((now - it.seenMs).coerceAtLeast(0L) / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) },
            routes = topology.routes.map { MeshRoutePath(it.dest, it.path, it.hops, it.quality) },
            downLinks = topology.downLinks.map { MeshRouteDownLink(it.a, it.b) },
            updatedAtMs = now,
        )
    }

    // ------------------------------------------------------------ Oeffentlich

    override fun saveSettings(settings: AppSettings) {
        _settings.value = settings
        AppLog.info(
            "Core",
            "Einstellungen gespeichert: Schnittstelle=${settings.interfaceType}, " +
                "UpdateCheck=${settings.updateCheck}, Senden=${settings.txAllowed}",
        )
        scope.launch {
            refreshMeshRouteGraph()
            store.saveSettings(settings)
            updateAprsAutoJob()
            val rxClamped = settings.rxLevelPercent.coerceIn(1, 200)
            val txClamped = settings.txLevelPercent.coerceIn(1, 100)
            if (rxClamped != appliedRxLevelPercent) {
                appliedRxLevelPercent = rxClamped
                resetRxLevelHistory()
            }
            activeRadioLink?.updateAudioLevels(rxClamped, txClamped)

            val used = openSettings
            if (used == null) {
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
                notifySounds = settings.notifySounds,
                beaconEnabled = settings.beaconEnabled,
                aprsPasscode = settings.aprsPasscode,
                aprsAutoSend = settings.aprsAutoSend,
            ) == settings
            if (!same) {
                closeLink()
                return@launch
            }
            openSettings = settings
            if (_link.value == LinkState.Ready && beaconJob == null) {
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

    override suspend fun shutdown() {
        aprsAutoJob?.cancel()
        aprsAutoJob = null
        if (aprsKeepAliveStarted) {
            aprsKeepAlive.stop()
            aprsKeepAliveStarted = false
        }
        meshGraphJob?.cancel()
        meshGraphJob = null
        meshComPruneJob?.cancel()
        meshComPruneJob = null
        closeLink()
        // Auch ohne offenen Transport darf kein Vordergrunddienst weiterlaufen.
        keepAlive.stop()
    }

    override fun openChat(peer: String, via: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val epoch = peerEpoch(name)
            fun cancelled(): Boolean = peerEpoch(name) != epoch
            val parsedVia = if (via.isBlank()) {
                // Kein fest vorbelegter Weg: nur ein vom Nutzer gesetzter Weg wird verwendet.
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
            val (session, problem) = ensureSessionAuto(
                name, mailOnly = false, viaOverride = parsedVia, cancelled = ::cancelled,
            )
            if (cancelled()) {
                // Waehrend der Suche/Warteschleife wurde "Chat trennen" gedrueckt.
                if (session != null) close(session)
                return@launch
            }
            if (session == null) addMessage(name, false, "*** Keine Verbindung: $problem")
            rebuildConversations()
        }
    }

    override fun closeChat(peer: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            // Laufende Suche/Warteschleife fuer dieses Ziel abbrechen, auch
            // wenn noch keine Session in sessions steht.
            bumpPeerEpoch(name)
            sessions.values.filter { it.peer == name && it.receiver == null }.toList().forEach { close(it) }
            rebuildConversations()
        }
    }

    override fun sendChat(peer: String, text: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val epoch = peerEpoch(name)
            fun cancelled(): Boolean = peerEpoch(name) != epoch
            val line = text.replace("\r", " ").replace("\n", " ").trim()
            if (line.isEmpty()) return@launch
            if (name !in openedPeers) openedPeers[name] = System.currentTimeMillis()
            val (session, problem) = ensureSessionAuto(
                name, mailOnly = false, cancelled = ::cancelled,
            )
            if (cancelled()) {
                if (session != null) close(session)
                return@launch
            }
            val ready = if (session != null && session.relayRole.isNotEmpty()) {
                session.relayReady
            } else {
                session?.connected == true
            }
            val chat = session?.chat
            when {
                session == null -> addMessage(name, true, "*** Nicht gesendet ($problem): $line")
                !ready || chat == null -> {
                    session.queuedTexts.add(line)
                    addMessage(name, true, line)
                }
                transport?.mayTransmit == true -> {
                    chat.sendChat(line)
                    addMessage(name, true, line)
                }
                else -> addMessage(name, true, "*** Nicht gesendet (Senden gesperrt): $line")
            }
        }
    }

    override fun notifyChatTyping(peer: String) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val session = sessions.values.firstOrNull { it.peer == name && it.receiver == null } ?: return@launch
            if (!session.connected) return@launch
            val caps = session.peerCaps ?: return@launch
            if ("typing" !in caps) return@launch
            val chat = session.chat ?: return@launch
            if (transport?.mayTransmit != true) return@launch
            val now = clockMs()
            if (session.lastTypingSentMs != 0L && now - session.lastTypingSentMs < TYPING_INTERVAL_MS) {
                return@launch
            }
            session.lastTypingSentMs = now
            chat.sendTyping()
        }
    }

    override fun sendChatFile(peer: String, filename: String, data: ByteArray) {
        scope.launch {
            val name = normalize(peer) ?: return@launch
            val epoch = peerEpoch(name)
            fun cancelled(): Boolean = peerEpoch(name) != epoch
            val safeName = safeFilename(filename)
            if (name !in openedPeers) openedPeers[name] = System.currentTimeMillis()
            val reject = chatFileRejectReason(safeName, data)
            if (reject != null) {
                val tid = UUID.randomUUID().toString().take(8)
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(tid, safeName, data.size, 0, data.size, FileTransferState.FAILED, reject),
                )
                return@launch
            }
            val sender = FileSender(data, safeName, maxSize = MAX_CHAT_FILE_BYTES)
            val (session, problem) = ensureSessionAuto(
                name, mailOnly = false, cancelled = ::cancelled,
            )
            if (cancelled()) {
                if (session != null) close(session)
                return@launch
            }
            if (session == null) {
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(sender.transferId, safeName, sender.size, 0, sender.wireSize, FileTransferState.FAILED, problem),
                )
                return@launch
            }
            if (session.relayRole.isNotEmpty()) {
                addFileMessage(
                    name,
                    true,
                    ChatFileInfo(sender.transferId, safeName, sender.size, 0, sender.wireSize, FileTransferState.FAILED, "Nur in direkter 1:1-Verbindung auf demselben Medium (HAMNET oder UKW)"),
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
            val storedName = if (de.gnos.mobile.protocol.gnos.Codec2Audio.isChatVoice(safeName, data)) {
                try {
                    store.saveSharedFile(data)
                } catch (e: Exception) {
                    AppLog.warn("Chat", "Sprachnachricht nicht speicherbar: ${e.message}")
                    ""
                }
            } else {
                ""
            }
            val initialDetail = if (session.connected) "Warte auf Annahme …" else "Verbinde …"
            addFileMessage(
                name,
                true,
                ChatFileInfo(
                    sender.transferId,
                    safeName,
                    sender.size,
                    0,
                    sender.wireSize,
                    FileTransferState.TRANSFERRING,
                    initialDetail,
                    storedName = storedName,
                ),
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

    private suspend fun deliverBroadcast(text: String): String? {
        val clean = text.replace("\r", " ").replace("\n", " ").trim()
        if (clean.isEmpty()) return "leer"
        val own = ownAddress() ?: return "kein Rufzeichen"
        val info = Broadcast.info(own.toString(), clean).toByteArray(Charsets.UTF_8)
        val problem = when {
            info.size > MAX_BROADCAST_BYTES -> "zu lang"
            transport?.sendUi(own, Address("BEACON"), info, digis = forwarderVia()) != true -> sendProblem()
            else -> null
        }
        val shown = if (problem == null) clean else "*** Nicht gesendet ($problem): $clean"
        addBroadcast(BroadcastMessage(own.toString(), true, shown, System.currentTimeMillis()))
        return problem
    }

    override fun sendBroadcast(text: String) {
        scope.launch { deliverBroadcast(text) }
    }

    // ------------------------------------------------------------ APRS

    override fun sendAprsPosition(alsoBroadcast: Boolean, position: AprsPosition?) {
        scope.launch { sendAprsPositionInternal(alsoBroadcast = alsoBroadcast, manual = true, provided = position) }
    }

    private fun updateAprsAutoJob() {
        val enabled = _settings.value.aprsAutoSend
        if (!enabled) {
            aprsAutoJob?.cancel()
            aprsAutoJob = null
            if (aprsKeepAliveStarted) {
                aprsKeepAlive.stop()
                aprsKeepAliveStarted = false
            }
            return
        }
        if (!aprsKeepAliveStarted) {
            aprsKeepAlive.start()
            aprsKeepAliveStarted = true
        }
        if (aprsAutoJob?.isActive == true) return
        aprsAutoJob = scope.launch {
            while (isActive && _settings.value.aprsAutoSend) {
                val started = clockMs()
                sendAprsPositionInternal(alsoBroadcast = false, manual = false, provided = null)
                val elapsed = (clockMs() - started).coerceAtLeast(0L)
                delay((aprsAutoIntervalMs - elapsed).coerceAtLeast(1_000L))
            }
        }
    }

    private suspend fun sendAprsPositionInternal(
        alsoBroadcast: Boolean,
        manual: Boolean,
        provided: AprsPosition?,
    ) {
        val current = _settings.value
        val call = normalize(current.callsign.trim().uppercase())
        if (call == null) {
            val msg = "APRS: Bitte zuerst ein Rufzeichen eintragen"
            _aprsStatus.value = msg
            AppLog.info("APRS", msg)
            return
        }
        val passcode = current.aprsPasscode.trim()
        if (!AprsFormat.isValidPasscode(passcode)) {
            val msg = "APRS: Passcode fehlt oder ist ungueltig (Einstellungen)"
            _aprsStatus.value = msg
            AppLog.info("APRS", msg)
            return
        }
        if (manual) _aprsStatus.value = "APRS: Standort wird ermittelt …"
        val position = provided ?: aprs.currentPosition()
        if (position == null) {
            val msg = "APRS: Standort nicht verfuegbar (GPS/Netz und Berechtigung pruefen)"
            _aprsStatus.value = msg
            AppLog.info("APRS", msg)
            return
        }
        if (manual) _aprsStatus.value = "APRS: Position wird gesendet …"
        val upload = aprs.upload(call, passcode, position)
        val aprsText = when (upload) {
            is AprsUploadResult.Ok -> "APRS-Position gesendet"
            is AprsUploadResult.Error -> "APRS fehlgeschlagen: ${upload.message}"
        }
        val parts = mutableListOf(aprsText)
        if (alsoBroadcast) {
            val url = AprsFormat.aprsFiCallUrl(call)
            val problem = deliverBroadcast("Meine aktuelle Position: $url")
            parts += if (problem == null) {
                "Rundruf abgesetzt"
            } else {
                "Rundruf nicht gesendet ($problem)"
            }
        }
        val status = parts.joinToString("; ")
        _aprsStatus.value = status
        AppLog.info("APRS", "${if (manual) "manuell" else "automatisch"}: $status; lat=${position.latitude}, lon=${position.longitude}")
    }

    // ------------------------------------------------------------ Rundruf-Nachholen

    override fun syncBroadcasts() {
        scope.launch { startBroadcastSync(manual = true) }
    }

    /**
     * Baut als ersten Verbindungsversuch nach dem Verbinden der Schnittstelle
     * den Abgleich mit der Server-Mailbox auf (kurze Verzoegerung, damit die
     * Schnittstelle ruhig ist). Der Abgleich laeuft nur einmal je Verbindung;
     * manuell laesst er sich jederzeit wiederholen.
     */
    private fun startAutoBroadcastSync() {
        if (broadcastSyncInitialDelayMs < 0) return
        broadcastSyncAutoJob?.cancel()
        broadcastSyncAutoJob = scope.launch {
            delay(broadcastSyncInitialDelayMs)
            broadcastSyncAutoJob = null
            if (_link.value == LinkState.Ready &&
                transport?.isReady == true &&
                !broadcastSyncActive
            ) {
                startBroadcastSync(manual = false)
            }
        }
    }

    private fun stopAutoBroadcastSync() {
        broadcastSyncAutoJob?.cancel()
        broadcastSyncAutoJob = null
    }

    private fun broadcastSyncTarget(): String? {
        val forwarder = normalize(_settings.value.forwarder) ?: return null
        val base = forwarder.substringBefore('-')
        if (base.isEmpty()) return null
        return normalize("$base-10")
    }

    private fun startBroadcastSync(manual: Boolean) {
        if (broadcastSyncActive || broadcastSyncSession != null) {
            if (manual) _broadcastStatus.value = "Abgleich läuft bereits."
            return
        }
        if (ownAddress() == null) {
            if (manual) _broadcastStatus.value = "Bitte zuerst ein Rufzeichen eintragen"
            return
        }
        val target = broadcastSyncTarget() ?: run {
            if (manual) _broadcastStatus.value = "Kein Mail-Forwarder eingetragen"
            return
        }
        if (target == ownAddress().toString()) {
            if (manual) _broadcastStatus.value = "Kein Abgleichsziel"
            return
        }
        val current = transport
        if (current == null || !current.isReady) {
            if (manual) _broadcastStatus.value = "Schnittstelle nicht verbunden"
            return
        }
        if (!current.mayTransmit) {
            if (manual) _broadcastStatus.value = "Senden gesperrt"
            return
        }
        if (sessions.values.any { it.peer == target }) {
            if (manual) _broadcastStatus.value = "Verbindung zu $target läuft bereits"
            return
        }
        val nowSec = clockMs() / 1000.0
        val (session, problem) = ensureSession(target, mailOnly = true, connectRetry = 2)
        if (session == null) {
            if (manual) _broadcastStatus.value = "Nachholen nicht möglich: $problem"
            return
        }
        session.bcsync = Bcsync.Session(nowSec - BROADCAST_SYNC_HOURS_SEC) { clockMs() / 1000.0 }
        session.bcsyncStarted = false
        broadcastSyncSession = session
        broadcastSyncActive = true
        _broadcastStatus.value = "Rundrufe werden nachgeholt ($target) …"
        scheduleBcsyncTimeout(session, BROADCAST_SYNC_HELLO_TIMEOUT_MS)
    }

    private fun scheduleBcsyncTimeout(session: Session, delayMs: Long) {
        session.bcsyncTimeoutJob?.cancel()
        session.bcsyncTimeoutJob = scope.launch {
            delay(delayMs)
            if (session.bcsync != null && sessions[session.conn.id] === session) {
                failBroadcastSync(session, "Zeitüberschreitung beim Nachholen")
            }
        }
    }

    private fun onBcsyncLine(session: Session, arg: String) {
        val sync = session.bcsync ?: return
        scheduleBcsyncTimeout(session, BROADCAST_SYNC_ANSWER_TIMEOUT_MS)
        if (!sync.onLine(arg)) return
        val err = sync.error
        if (err != null) {
            failBroadcastSync(session, "Nachholen fehlgeschlagen: $err")
            return
        }
        finishBroadcastSync(session, sync.entries)
    }

    private fun failBroadcastSync(session: Session, message: String) {
        session.bcsyncTimeoutJob?.cancel()
        session.bcsyncTimeoutJob = null
        val wasActive = broadcastSyncSession === session
        session.bcsync = null
        session.bcsyncStarted = false
        if (wasActive) {
            broadcastSyncSession = null
            broadcastSyncActive = false
        }
        _broadcastStatus.value = message
        if (sessions[session.conn.id] === session) close(session)
    }

    private fun finishBroadcastSync(session: Session, remote: List<Bcsync.Entry>) {
        val local = _broadcasts.value.map { b ->
            val prio = b.text.startsWith("[PRIO] ")
            val plain = if (prio) b.text.removePrefix("[PRIO] ") else b.text
            Bcsync.Entry(b.timeMs / 1000.0, b.from, plain, prio = prio)
        }
        val missing = Bcsync.merge(local, remote)
            .filterNot { isBroadcastRevoked(it.call, it.text) }
        var added = 0
        if (missing.isNotEmpty()) {
            added = missing.size
            val newMessages = missing.map { e ->
                val shown = if (e.prio) "[PRIO] ${e.text}" else e.text
                BroadcastMessage(
                    from = e.call.uppercase(),
                    outgoing = false,
                    text = shown,
                    timeMs = (e.ts * 1000.0).toLong(),
                    synced = true,
                )
            }
            val merged = (_broadcasts.value + newMessages)
                .sortedBy { it.timeMs }
                .takeLast(Store.MAX_HISTORY)
            _broadcasts.value = merged
            store.saveBroadcasts(merged)
        }
        val target = session.peer
        session.chat?.sendLine(Bcsync.okLine(added))
        _broadcastStatus.value = if (added > 0) {
            "$added Rundruf(e) von $target nachgeholt"
        } else {
            "Keine neuen Rundrufe ($target)"
        }
        if (added > 0) {
            playTone(MessageTone.BROADCAST)
            if (_settings.value.notifyBroadcasts && !isForeground()) {
                notifier.notify("Rundrufe nachgeholt", "$added neue Rundrufe von $target")
            }
        }
        session.bcsyncTimeoutJob?.cancel()
        session.bcsyncTimeoutJob = null
        session.bcsync = null
        session.bcsyncStarted = false
        if (broadcastSyncSession === session) {
            broadcastSyncSession = null
            broadcastSyncActive = false
        }
        // OK-Zeile erst noch senden lassen, dann trennen
        scope.launch {
            delay(BROADCAST_SYNC_CLOSE_DELAY_MS)
            if (sessions[session.conn.id] === session) close(session)
        }
    }

    // ------------------------------------------------------------ MeshCom Live

    override fun syncMeshCom() {
        scope.launch { startMeshComSync(manual = true) }
    }

    private fun startAutoMeshComSync() {
        if (meshComSyncInitialDelayMs < 0) return
        meshComSyncAutoJob?.cancel()
        meshComSyncAutoJob = scope.launch {
            delay(meshComSyncInitialDelayMs)
            while (isActive && _link.value == LinkState.Ready && transport?.isReady == true) {
                pruneMeshComEntries()
                if (!meshComSyncActive && meshComSyncSession == null) {
                    val target = broadcastSyncTarget()
                    if (target != null && sessions.values.any { it.peer == target }) {
                        // z.B. Rundruf-Abgleich laeuft noch: kurz warten und erneut versuchen
                        delay(10_000L)
                        continue
                    }
                    if (startMeshComSync(manual = false)) {
                        if (meshComSyncIntervalMs <= 0) break
                        delay(meshComSyncIntervalMs)
                        continue
                    }
                }
                delay(10_000L)
            }
        }
    }

    private fun stopAutoMeshComSync() {
        meshComSyncAutoJob?.cancel()
        meshComSyncAutoJob = null
    }

    private fun startMeshComSync(manual: Boolean): Boolean {
        if (meshComSyncActive || meshComSyncSession != null) {
            if (manual) _meshComStatus.value = "Abgleich läuft bereits."
            return false
        }
        if (ownAddress() == null) {
            if (manual) _meshComStatus.value = "Bitte zuerst ein Rufzeichen eintragen"
            return false
        }
        val target = broadcastSyncTarget() ?: run {
            if (manual) _meshComStatus.value = "Kein Mail-Forwarder eingetragen"
            return false
        }
        if (target == ownAddress().toString()) {
            if (manual) _meshComStatus.value = "Kein Abgleichsziel"
            return false
        }
        val current = transport
        if (current == null || !current.isReady) {
            if (manual) _meshComStatus.value = "Schnittstelle nicht verbunden"
            return false
        }
        if (!current.mayTransmit) {
            if (manual) _meshComStatus.value = "Senden gesperrt"
            return false
        }
        if (sessions.values.any { it.peer == target }) {
            if (manual) _meshComStatus.value = "Verbindung zu $target läuft bereits"
            return false
        }
        val nowSec = clockMs() / 1000.0
        val (session, problem) = ensureSession(target, mailOnly = true, connectRetry = 2)
        if (session == null) {
            if (manual) _meshComStatus.value = "Nachholen nicht möglich: $problem"
            return false
        }
        session.meshsync = Meshsync.Session(nowSec - MESHCOM_SYNC_HOURS_SEC) { clockMs() / 1000.0 }
        session.meshsyncStarted = false
        meshComSyncSession = session
        meshComSyncActive = true
        _meshComStatus.value = "MeshCom Live wird nachgeholt ($target) …"
        scheduleMeshsyncTimeout(session, MESHCOM_SYNC_HELLO_TIMEOUT_MS)
        return true
    }

    private fun scheduleMeshsyncTimeout(session: Session, delayMs: Long) {
        session.meshsyncTimeoutJob?.cancel()
        session.meshsyncTimeoutJob = scope.launch {
            delay(delayMs)
            if (session.meshsync != null && sessions[session.conn.id] === session) {
                failMeshComSync(session, "Zeitüberschreitung beim Nachholen")
            }
        }
    }

    private fun onMeshsyncLine(session: Session, arg: String) {
        val sync = session.meshsync ?: return
        scheduleMeshsyncTimeout(session, MESHCOM_SYNC_ANSWER_TIMEOUT_MS)
        if (!sync.onLine(arg)) return
        val err = sync.error
        if (err != null) {
            failMeshComSync(session, "Nachholen fehlgeschlagen: $err")
            return
        }
        finishMeshComSync(session, sync.entries)
    }

    private fun failMeshComSync(session: Session, message: String) {
        session.meshsyncTimeoutJob?.cancel()
        session.meshsyncTimeoutJob = null
        val wasActive = meshComSyncSession === session
        session.meshsync = null
        session.meshsyncStarted = false
        if (wasActive) {
            meshComSyncSession = null
            meshComSyncActive = false
        }
        _meshComStatus.value = message
        if (sessions[session.conn.id] === session) close(session)
    }

    private fun finishMeshComSync(session: Session, remote: List<Meshsync.Entry>) {
        val cutoffMs = clockMs() - meshComRetentionMs
        val localEntries = _meshComEntries.value.filter { it.tsMs >= cutoffMs }
        val local = localEntries.map { e ->
            Meshsync.Entry(
                ts = e.tsMs / 1000.0,
                src = e.src,
                dst = e.dst,
                text = e.text,
                msgnum = e.msgnum.ifEmpty { null },
            )
        }
        val ownCall = ownAddress()?.toString() ?: ""
        val missing = Meshsync.merge(local, remote, ownCall = ownCall)
        var added = 0
        if (missing.isNotEmpty()) {
            added = missing.size
            val newEntries = missing.map { e ->
                MeshComEntry(
                    tsMs = (e.ts * 1000.0).toLong(),
                    src = e.src,
                    dst = e.dst,
                    text = e.text,
                    msgnum = e.msgnum ?: "",
                    synced = true,
                )
            }
            val merged = (localEntries + newEntries)
                .filter { it.tsMs >= cutoffMs }
                .sortedBy { it.tsMs }
                .takeLast(Store.MAX_HISTORY)
            _meshComEntries.value = merged
            store.saveMeshCom(merged)
        } else if (localEntries.size != _meshComEntries.value.size) {
            _meshComEntries.value = localEntries
            store.saveMeshCom(localEntries)
        }
        val target = session.peer
        session.chat?.sendLine(Meshsync.okLine(added))
        _meshComStatus.value = when {
            added == 1 -> "1 MeshCom-Nachricht von $target nachgeholt"
            added > 1 -> "$added MeshCom-Nachrichten von $target nachgeholt"
            else -> "Keine neuen MeshCom-Nachrichten ($target)"
        }
        session.meshsyncTimeoutJob?.cancel()
        session.meshsyncTimeoutJob = null
        session.meshsync = null
        session.meshsyncStarted = false
        if (meshComSyncSession === session) {
            meshComSyncSession = null
            meshComSyncActive = false
        }
        // OK-Zeile erst noch senden lassen, dann trennen
        scope.launch {
            delay(MESHCOM_SYNC_CLOSE_DELAY_MS)
            if (sessions[session.conn.id] === session) close(session)
        }
    }

    // ------------------------------------------------------------ Convers

    override fun startConversRoom() {
        scope.launch { startConversRoomInternal() }
    }

    private fun startConversRoomInternal() {
        if (conversSession != null) {
            setConversStatus("Convers ${conversChannel} ist bereits aktiv.")
            return
        }
        if (conversConnecting) return
        AppLog.info("Convers", "Verbinden angefordert (Schnittstelle=${_settings.value.interfaceType}, Forwarder=${_settings.value.forwarder})")
        val own = ownAddress()
        if (own == null) {
            setConversStatus("Bitte zuerst ein Rufzeichen eintragen")
            AppLog.info("Convers", "Abbruch: kein Rufzeichen")
            return
        }
        val current = transport
        if (current == null || !current.isReady) {
            setConversStatus("Schnittstelle nicht verbunden")
            AppLog.info("Convers", "Abbruch: Schnittstelle nicht verbunden")
            return
        }
        if (!current.mayTransmit) {
            setConversStatus("Senden gesperrt")
            AppLog.info("Convers", "Abbruch: Senden gesperrt")
            return
        }
        val forwarder = normalize(_settings.value.forwarder) ?: normalize("DL4QB-2")
        if (forwarder == null) {
            setConversStatus("Kein Mail-Forwarder eingetragen")
            return
        }
        val base = forwarder.substringBefore('-')
        val roomCall = normalize("$base$CONVERS_ROOM_CALL_SUFFIX")
        if (roomCall == null) {
            setConversStatus("Kein Convers-Ziel")
            return
        }
        val via = if (_settings.value.interfaceType.isRadio() && roomCall != forwarder) {
            try {
                listOf(de.gnos.mobile.protocol.parseCall(forwarder))
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        AppLog.info("Convers", "Ziel $roomCall, Weg=${via.joinToString(",") { it.toString() }.ifBlank { "direkt" }}")
        val (session, problem) = ensureSession(roomCall, mailOnly = false, viaOverride = via, connectRetry = 2)
        if (session == null) {
            setConversStatus("Convers nicht möglich: $problem")
            AppLog.info("Convers", "Verbindung nicht moeglich: $problem")
            return
        }
        if (sessions.values.any { it !== session && it.conversRoom }) {
            setConversStatus("Convers-Verbindung läuft bereits.")
            return
        }
        session.conversRoom = true
        session.mailOnly = false
        conversConnecting = true
        publishConvers("Verbinde mit Convers $roomCall (Kanal $CONVERS_ROOM_CHANNEL) …")
        if (session.connected && session.chat != null) {
            enterConversRoom(session, own.toString())
            session.chat?.sendChat("/join $CONVERS_ROOM_CHANNEL")
        } else {
            session.pendingConversRoom = true
        }
    }

    private fun enterConversRoom(session: Session, ownCall: String) {
        clearInvite()
        conversSession = session
        conversRoomMode = true
        conversConnecting = false
        conversChannel = CONVERS_ROOM_CHANNEL
        conversNick = Convers.normalizeNick(ownCall)
        conversTopic = ""
        conversConfirmId = null
        conversMembers.clear()
        conversMembers.add(conversNick)
        conversLines = emptyList()
        store.saveConversLines(emptyList())
        AppLog.info("Convers", "Verbunden mit ${session.peer}, Kanal $CONVERS_ROOM_CHANNEL")
        publishConvers("Convers Kanal $CONVERS_ROOM_CHANNEL verbunden (${session.peer})")
        addConversLine(ConversLineKind.INFO, "", "Convers $CONVERS_ROOM_CHANNEL über ${session.peer} verbunden.")
    }

    private fun onConversRoomLine(session: Session, text: String) {
        if (conversSession !== session) return
        val raw = text.trimEnd()
        if (raw.isEmpty()) return
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        val privMatch = Regex("^\\*privat\\*\\s*(.+?)>\\s?(.*)$").find(trimmed)
        if (privMatch != null) {
            val privNick = privMatch.groupValues[1]
            addConversLine(ConversLineKind.PRIV, privNick, "*privat* $privNick> ${privMatch.groupValues[2]}")
            if (!isOwnCallsignBase(privNick)) playTone(MessageTone.CONVERS)
            return
        }
        if (trimmed.startsWith("***")) {
            addConversLine(ConversLineKind.INFO, "", trimmed.removePrefix("***").trimStart())
            return
        }
        val bracketed = Regex("^\\[([^\\]]+)\\]\\s+([^>]{1,25})>\\s?(.*)$").find(trimmed)
        if (bracketed != null) {
            val roomNick = bracketed.groupValues[2]
            addConversLine(ConversLineKind.MSG, roomNick, bracketed.groupValues[3])
            if (!isOwnCallsignBase(roomNick)) playTone(MessageTone.CONVERS)
            if (_settings.value.notifyBroadcasts && !isForeground()) {
                notifier.notify("Convers ${bracketed.groupValues[1]}", "$roomNick: ${bracketed.groupValues[3]}")
            }
            return
        }
        val msgMatch = Regex("^([^>]{1,25})>\\s?(.*)$").find(trimmed)
        if (msgMatch != null) {
            val nick = msgMatch.groupValues[1].trim()
            val body = msgMatch.groupValues[2]
            addConversLine(ConversLineKind.MSG, nick, body)
            if (!isOwnCallsignBase(nick)) playTone(MessageTone.CONVERS)
            if (_settings.value.notifyBroadcasts && !isForeground()) {
                notifier.notify("Convers $conversChannel", "$nick: $body")
            }
            return
        }
        val colonMatch = Regex("^([A-Za-z0-9-]{3,12}):\\s?(.*)$").find(trimmed)
        if (colonMatch != null) {
            addConversLine(ConversLineKind.MSG, colonMatch.groupValues[1], colonMatch.groupValues[2])
            return
        }
        addConversLine(ConversLineKind.INFO, "", trimmed)
    }

    override fun startConvers(peer: String, channel: String) {
        scope.launch {
            val name = normalize(peer)
            if (name == null) {
                setConversStatus("Ungültiges Rufzeichen")
                return@launch
            }
            val ch = Convers.normalizeChannel(channel)
            if (ch == null) {
                setConversStatus("Ungültiger Kanal (z. B. #gnos)")
                return@launch
            }
            if (conversSession != null) {
                setConversStatus("Convers ${conversChannel} ist bereits aktiv.")
                return@launch
            }
            if (pendingInvite != null) {
                setConversStatus("Eine Convers-Einladung läuft bereits.")
                return@launch
            }
            val own = ownAddress()
            if (own == null) {
                setConversStatus("Bitte zuerst ein Rufzeichen eintragen")
                return@launch
            }
            val current = transport
            if (current == null || !current.isReady) {
                setConversStatus("Schnittstelle nicht verbunden")
                return@launch
            }
            if (!current.mayTransmit) {
                setConversStatus("Senden gesperrt")
                return@launch
            }
            val (session, problem) = ensureSessionAuto(name, mailOnly = false)
            if (session == null) {
                setConversStatus("Keine Verbindung: $problem")
                return@launch
            }
            inviteSeq += 1
            val id = "${clockMs() / 1000}-$inviteSeq"
            val nick = Convers.normalizeNick(own.toString())
            val inv = ConversInvite(id, name, ch, nick, outgoing = true)
            pendingInvite = inv
            pendingInviteSession = session
            scheduleInviteTimeout(inv)
            val invite = Convers.inviteLine(id, ch, nick)
            if (session.connected && session.chat != null) {
                session.chat?.sendLine(invite)
            } else {
                session.pendingConversLine = invite
            }
            publishConvers("Convers-Einladung an $name gesendet ($ch)")
        }
    }

    override fun acceptConversInvite() {
        scope.launch {
            val inv = pendingInvite ?: return@launch
            if (inv.outgoing) return@launch
            val session = pendingInviteSession ?: sessions.values.firstOrNull { it.peer == inv.peer }
            if (session == null || session.closing) {
                clearInvite()
                publishConvers("Verbindung nicht mehr vorhanden.")
                return@launch
            }
            val own = ownAddress()?.toString() ?: return@launch
            val nick = Convers.normalizeNick(own)
            session.chat?.sendLine(Convers.acceptLine(inv.id, inv.channel, nick))
            clearInvite()
            enterConvers(session, inv.channel, nick, inv.nick, inv.id)
        }
    }

    override fun declineConversInvite() {
        scope.launch {
            val inv = pendingInvite ?: return@launch
            if (inv.outgoing) return@launch
            pendingInviteSession?.chat?.sendLine(Convers.declineLine(inv.id, "declined"))
            clearInvite()
            publishConvers("Convers-Einladung von ${inv.nick} abgelehnt.")
        }
    }

    override fun cancelConversRequest() {
        scope.launch {
            val inv = pendingInvite ?: return@launch
            if (!inv.outgoing) return@launch
            pendingInviteSession?.chat?.sendLine(Convers.declineLine(inv.id, "aborted"))
            clearInvite()
            publishConvers("Convers-Einladung abgebrochen.")
        }
    }

    override fun sendConvers(text: String) {
        scope.launch { sendConversLine(text) }
    }

    override fun leaveConvers() {
        scope.launch { leaveConversInternal("Convers verlassen.") }
    }

    // ------------------------------------------------------------ Media

    override fun fetchLastMedia() {
        scope.launch {
            val active = openSettings ?: _settings.value
            val fetchMax = if (active.interfaceType == InterfaceType.HAMNET) null else 2
            startMediaTask(null, fetchMax)
        }
    }

    override fun uploadMedia(
        imageBytes: ByteArray,
        mime: String,
        text: String,
        thumbBytes: ByteArray,
        thumbMime: String,
        durationSec: Double,
    ) {
        scope.launch {
            val isAudio = mime == de.gnos.mobile.protocol.gnos.Codec2Audio.MIME
            val limit = if (isAudio) {
                de.gnos.mobile.protocol.gnos.Codec2Audio.MAX_UPLOAD_BYTES
            } else {
                MAX_MEDIA_BYTES
            }
            if (imageBytes.isEmpty()) {
                setMediaStatus(if (isAudio) "Sprachnachricht ist leer" else "Bild ist leer")
                return@launch
            }
            if (imageBytes.size > limit) {
                setMediaStatus(
                    if (isAudio) {
                        "Sprachnachricht zu groß (${imageBytes.size} > $limit Byte)"
                    } else {
                        "Bild zu groß (${imageBytes.size} > $limit Byte)"
                    },
                )
                return@launch
            }
            startMediaTask(
                MediaClient.UploadRequest(
                    imageBytes, mime, text, thumbBytes, thumbMime, durationSec,
                ),
                null,
            )
        }
    }

    override fun deleteMedia(id: String) {
        scope.launch {
            val own = ownAddress()
            if (own == null) {
                setMediaStatus("Bitte zuerst ein Rufzeichen eintragen")
                return@launch
            }
            val target = _media.value.items.firstOrNull { it.info.id == id }
            if (target == null) {
                setMediaStatus("Bild nicht gefunden")
                return@launch
            }
            val ownBase = own.toString().substringBefore('-').uppercase()
            val senderBase = target.info.sender.trim().substringBefore('-').uppercase()
            if (!target.info.outgoing && senderBase != ownBase) {
                setMediaStatus("Nur eigene Bilder können gelöscht werden.")
                return@launch
            }
            // Zuerst lokal entfernen und Loeschvormerkung als Datei ablegen (keine Datenbank)
            val remaining = _media.value.items.filterNot { it.info.id == id }
            store.saveMedia(remaining)
            val pending = store.loadMediaTombstones().filterNot { it.id == id } +
                MediaTombstone(
                    id = id.lowercase(),
                    deletedAtSec = clockMs() / 1000L,
                    deletedBy = own.toString().uppercase(),
                )
            store.saveMediaTombstones(pending)
            _media.value = MediaUiState(items = remaining, busy = false, status = "Medium gelöscht.")
            val current = transport
            val canSync = current != null && current.isReady && current.mayTransmit
            if (!canSync || mediaActive || mediaSession != null) {
                _media.update {
                    it.copy(
                        status = "Medium gelöscht; Löschung wird beim nächsten Abholen übertragen.",
                    )
                }
                return@launch
            }
            startMediaTask(upload = null, fetchMax = null, deleteOnly = true)
        }
    }

    private fun setMediaStatus(text: String) {
        _media.update { it.copy(busy = false, status = text) }
    }

    private fun startMediaTask(
        upload: MediaClient.UploadRequest?,
        fetchMax: Int?,
        deleteOnly: Boolean = false,
    ) {
        if (mediaActive || mediaSession != null) {
            setMediaStatus("Media-Abgleich läuft bereits.")
            return
        }
        val own = ownAddress()
        if (own == null) {
            setMediaStatus("Bitte zuerst ein Rufzeichen eintragen")
            return
        }
        val target = broadcastSyncTarget()
        if (target == null) {
            setMediaStatus("Kein Mail-Forwarder eingetragen")
            return
        }
        val current = transport
        if (current == null || !current.isReady) {
            setMediaStatus("Schnittstelle nicht verbunden")
            return
        }
        if (!current.mayTransmit) {
            setMediaStatus("Senden gesperrt")
            return
        }
        if (sessions.values.any { it.peer == target }) {
            setMediaStatus("Verbindung zu $target läuft bereits")
            return
        }
        val pendingTombstones = store.loadMediaTombstones()
        if (deleteOnly && pendingTombstones.isEmpty()) {
            setMediaStatus("Keine offene Löschung.")
            return
        }
        val (session, problem) = ensureSession(target, mailOnly = true, connectRetry = 2)
        if (session == null) {
            setMediaStatus("Media nicht möglich: $problem")
            return
        }
        session.mediaClient = MediaClient(
            upload = upload,
            fetchMax = fetchMax,
            existingIds = _media.value.items.map { it.info.id }.toSet(),
            sender = own.toString(),
            createdSec = clockMs() / 1000.0,
            send = { line -> session.chat?.sendLine(line) },
            pendingTombstones = pendingTombstones,
            pendingDeleteIds = pendingTombstones.map { it.id }.toSet(),
            deleteOnly = deleteOnly,
        )
        mediaSession = session
        mediaActive = true
        _media.update {
            it.copy(
                busy = true,
                status = when {
                    upload != null -> if (upload.mime == de.gnos.mobile.protocol.gnos.Codec2Audio.MIME) {
                        "Sprachnachricht wird gesendet …"
                    } else {
                        "Bild wird gesendet …"
                    }
                    deleteOnly -> "Löschung wird übertragen …"
                    fetchMax == null -> "Medien werden abgeholt …"
                    else -> "Letzte Medien werden abgeholt …"
                },
            )
        }
        scheduleMediaTimeout(session, MEDIA_HELLO_TIMEOUT_MS)
    }

    private fun scheduleMediaTimeout(session: Session, delayMs: Long) {
        session.mediaTimeoutJob?.cancel()
        session.mediaTimeoutJob = scope.launch {
            delay(delayMs)
            if (session.mediaClient != null && sessions[session.conn.id] === session) {
                failMedia(session, "Zeitüberschreitung")
            }
        }
    }

    private fun onImgsyncLine(session: Session, arg: String) {
        val client = session.mediaClient ?: return
        scheduleMediaTimeout(session, MEDIA_ANSWER_TIMEOUT_MS)
        val result = client.onLine(arg) ?: client.takeResult()
        if (result != null) {
            finishMedia(session, result)
        }
    }

    private fun finishMedia(session: Session, result: MediaClient.Result) {
        session.mediaTimeoutJob?.cancel()
        session.mediaTimeoutJob = null
        session.mediaClient = null
        session.mediaClientStarted = false
        if (mediaSession === session) {
            mediaSession = null
            mediaActive = false
        }
        // Vom Server bestaetigte Loeschungen (eigener Push oder Server-Tombstone) austragen
        val confirmedDeletes = result.pushedTombstoneIds + result.deletedIds
        if (confirmedDeletes.isNotEmpty()) {
            val pending = store.loadMediaTombstones()
            val rest = pending.filterNot { it.id in confirmedDeletes }
            if (rest.size != pending.size) store.saveMediaTombstones(rest)
        }
        if (result.ok) {
            val active = openSettings ?: _settings.value
            val keepMax = if (active.interfaceType == InterfaceType.HAMNET) Store.MAX_MEDIA else 2
            val previous = _media.value.items
            // Bei vollstaendiger Liste (HAMNET) ist die Serverliste massgeblich:
            // lokal vorhandene Bilder, die dort fehlen, werden entfernt.
            val allowedIds = result.authoritativeIds?.let { it - result.deletedIds }
            val merged = LinkedHashMap<String, MediaImage>()
            for (item in result.items) {
                if (item.info.id !in result.deletedIds &&
                    (allowedIds == null || item.info.id in allowedIds)
                ) {
                    merged[item.info.id] = MediaImage(item.info, item.data)
                }
            }
            for (item in previous) {
                if (item.info.id !in result.deletedIds &&
                    (allowedIds == null || item.info.id in allowedIds) &&
                    item.info.id !in merged
                ) {
                    merged[item.info.id] = item
                }
            }
            val list = merged.values.sortedByDescending { it.info.timeMs }.take(keepMax)
            val keptIds = list.map { it.info.id }.toSet()
            val removed = previous.count { it.info.id !in keptIds }
            if (list.isNotEmpty() || previous.isNotEmpty()) {
                store.saveMedia(list)
            }
            val added = result.items.count { it.info.id !in result.deletedIds }
            val pushed = result.pushedTombstoneIds.size
            val status = when {
                added > 0 && removed > 0 -> "$added Medium/Medien abgeholt, $removed gelöscht."
                added > 0 -> result.message
                removed > 0 -> "$removed gelöschte(s) Medium/Medien entfernt."
                pushed > 0 && result.items.isEmpty() && result.deletedIds.isEmpty() -> result.message
                else -> result.message
            }
            _media.value = MediaUiState(items = list, busy = false, status = status)
        } else {
            _media.update { it.copy(busy = false, status = "Media fehlgeschlagen: ${result.message}") }
        }
        scope.launch {
            delay(MEDIA_CLOSE_DELAY_MS)
            if (sessions[session.conn.id] === session) close(session)
        }
    }

    private fun failMedia(session: Session, message: String) {
        finishMedia(session, MediaClient.Result(false, emptyList(), message))
    }

    override fun sendMail(to: String, subject: String, body: String) {
        scope.launch {
            val own = ownAddress()
            if (own == null) {
                setMailStatus("Bitte zuerst ein Rufzeichen eintragen")
                return@launch
            }
            val recipient = normalizeMailRecipient(to)
            val now = System.currentTimeMillis()
            val item = MailItem(
                id = "${own.call}-${now / 1000}-${UUID.randomUUID().toString().take(6)}",
                from = own.toString(),
                to = recipient,
                subject = subject.replace("\r", " ").replace("\n", " ").trim(),
                body = body,
                timeMs = now,
                state = if (validMailRecipient(recipient)) MailState.SENDING else MailState.FAILED,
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
            if (!validMailRecipient(item.to)) {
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
                refreshMeshRouteGraph()
                return
            }
            if (own.ssid == SMTP_SSID) {
                _link.value = LinkState.Error("SSID $SMTP_SSID ist für Mail reserviert")
                refreshMeshRouteGraph()
                return
            }
            val radio = try {
                links.create(current)
            } catch (e: Exception) {
                Log.e(TAG, "Schnittstelle nicht verfuegbar", e)
                _link.value = LinkState.Error(e.message ?: "Schnittstelle nicht verfügbar")
                refreshMeshRouteGraph()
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
            // Basisruf (SSID 0) zusaetzlich als 1:1-Chat-Adresse annehmen,
            // auch wenn die Station eine eigene SSID nutzt (wie PC-gnos).
            val localAddresses = linkedSetOf(
                own, Address(own.call, SMTP_SSID), Address(own.call, 0), Address(own.call, RELAY_SSID),
            )
            val created = Transport(
                scope = scope,
                link = radio,
                localAddresses = localAddresses.toList(),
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
            stopAutoBroadcastSync()
            stopAutoMeshComSync()
            stopMeshHelloLoop()
            meshHelloKeys = ""
            clearInvite()
            mheardSaveJob?.cancel()
            mheardSaveJob = null
            flushMHeard()
            val current = transport ?: run {
                meshRoutes.clear()
                keepAlive.stop()
                _link.value = LinkState.Closed
                refreshMeshRouteGraph()
                return
            }
            current.stop()
            transport = null
            activeRadioLink = null
            openSettings = null
            resetRxLevelHistory()
            sessions.values.toList().also { sessions.clear() }.forEach { dropped(it, "Schnittstelle getrennt") }
            meshRoutes.clear()
            meshHelloKeys = ""
            _link.value = LinkState.Closed
            refreshMeshRouteGraph()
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
            val previous = _link.value
            if (state == LinkState.Closed || state is LinkState.Error) {
                // Getrennte/fehlerhafte Schnittstelle: alte Nachbarn/Routen nicht weiter anzeigen.
                meshRoutes.clear()
                meshHelloKeys = ""
            }
            _link.value = state
            refreshMeshRouteGraph()
            if (previous != state) AppLog.info("Core", "Link-Zustand: $previous -> $state")
            if (state == LinkState.Ready) {
                if (beaconJob == null) {
                    startBeaconLoop()
                }
                if (mailRetryJob == null) {
                    startMailRetryLoop()
                }
                startAutoBroadcastSync()
                startAutoMeshComSync()
                startMeshHelloLoop()
                sendMeshHello()
            } else {
                stopBeaconLoop()
                stopMailRetryLoop()
                stopAutoBroadcastSync()
                stopAutoMeshComSync()
                stopMeshHelloLoop()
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
            if (session.relayRole.isNotEmpty()) {
                session.relaySetupJob?.cancel()
                session.relaySetupJob = null
                val wasReady = session.relayReady
                session.relayReady = false
                session.relay = null
                session.relayPendingIncoming = false
                // Nur bei unbeabsichtigtem Abbruch neu aufbauen; "Chat trennen"
                // setzt closing und darf keinen neuen Relay-/Via-Versuch starten.
                if (!wasReady && session.relayRole == "caller" && !session.closing) {
                    handleRelayFailure(session, reason)
                    return
                }
                if (wasReady) addMessage(session.peer, false, "*** Verbindung beendet: $reason")
                dropped(session, reason)
                rebuildConversations()
                return
            }
            if (retryAutoRoute(session, reason)) {
                rebuildConversations()
                return
            }
            if (startDsrFailover(session, reason)) {
                rebuildConversations()
                return
            }
            dropped(session, reason)
            rebuildConversations()
        }
    }

    // ------------------------------------------------------------ Verbindungen

    /** Erster Kandidaten-Hop ist der bevorzugte Forwarder (sofern eingetragen). */
    private fun hasPreferredRoute(
        peer: String,
        forwarder: String?,
        allowRelay: Boolean = true,
    ): Boolean {
        if (forwarder.isNullOrEmpty()) return false
        val relayFirst = if (allowRelay) {
            meshRoutes.relayCandidates(peer, preferVia = forwarder)
                .firstOrNull()?.firstOrNull()?.toString()
        } else {
            null
        }
        val viaFirst = meshRoutes.viaCandidates(peer, preferVia = forwarder)
            .firstOrNull()?.firstOrNull()?.toString()
        return relayFirst == forwarder || viaFirst == forwarder
    }

    /**
     * Verbindungsaufbau mit vorheriger DSR-Routensuche, wenn das Ziel nicht
     * direkt erreichbar ist und noch keine Route im Cache liegt. Der Forwarder
     * wird bei der Wegewahl bevorzugt.
     */
    /** Startet eine ausgehende Relay-Verbindung (Knotenkette) zum naechsten Hop. */
    private fun connectRelayCaller(peer: String, hops: List<Address>): Pair<Session?, String> {
        val own = ownAddress() ?: return null to "kein Rufzeichen"
        val current = transport ?: return null to "Schnittstelle nicht verbunden"
        if (!current.isReady) return null to "Schnittstelle nicht verbunden"
        val first = hops.firstOrNull() ?: return null to "keine Relay-Route"
        val conn = try {
            current.connect(
                Address(first.call, RELAY_SSID), own, emptyList(),
                connectRetry = RELAY_CONNECT_RETRIES,
            )
        } catch (e: IllegalArgumentException) {
            return null to "Verbindung nicht möglich"
        } ?: return null to sendProblem()
        val session = Session(conn, peer)
        session.relayRole = "caller"
        session.relayTarget = peer
        session.relayCurrentHops = hops
        session.relayHops = hops.map { it.toString() }
        val forwarder = normalize(_settings.value.forwarder)
        session.relayFallbackRelay = meshRoutes.relayCandidates(peer, preferVia = forwarder).drop(1)
        session.relayFallbackVia = meshRoutes.viaCandidates(peer, preferVia = forwarder)
        addMessage(
            peer, false,
            "*** Verbindung über Relay (Knotenkette): ${hops.joinToString(",") { it.toString() }}",
        )
        sessions[conn.id] = session
        return session to ""
    }

    private suspend fun ensureSessionAuto(
        peer: String,
        mailOnly: Boolean,
        viaOverride: List<Address>? = null,
        connectRetry: Int? = null,
        cancelled: (() -> Boolean)? = null,
    ): Pair<Session?, String> {
        if (cancelled?.invoke() == true) return null to "abgebrochen"
        val existing = sessions.values.firstOrNull {
            it.peer == peer && it.receiver == null && !it.relayPendingIncoming
        }
        if (existing != null || transport?.isReady != true) {
            return ensureSession(
                peer, mailOnly, viaOverride, connectRetry, autoRoute = true,
            )
        }
        val forwarder = normalize(_settings.value.forwarder)
        val isHamnet = _settings.value.interfaceType == InterfaceType.HAMNET
        val directHamnet = isHamnet && meshRoutes.isDirect(peer)
        val manual = if (directHamnet) null else (viaOverride ?: peerPaths[peer])
        val relayAllowed = _settings.value.chatRelay && manual == null && !directHamnet &&
            peer != forwarder
        fun relayCandidates(): List<List<Address>> =
            if (relayAllowed) meshRoutes.relayCandidates(peer, preferVia = forwarder) else emptyList()
        val hasRoute = meshRoutes.isDirect(peer) ||
            meshRoutes.viaCandidates(peer, preferVia = forwarder).isNotEmpty() ||
            relayCandidates().isNotEmpty()
        val needSearch = manual == null && peer != forwarder && !directHamnet && !hasRoute
        if (needSearch) {
            val own = ownAddress()
            val current = transport
            if (own != null && current != null && current.isReady && current.mayTransmit) {
                val ttl = if (_settings.value.chatRelay) DSR_RELAY_TTL_HOPS else DSR_TTL_HOPS
                val req = meshRoutes.startSearch(peer, own.toString(), ttl = ttl)
                if (req != null) {
                    current.sendUi(
                        own,
                        Address("MESH"),
                        req.toByteArray(Charsets.US_ASCII),
                    )
                    var waited = 0L
                    var anyReadyAt = -1L
                    while (waited < DSR_WAIT_MS) {
                        if (cancelled?.invoke() == true) return null to "abgebrochen"
                        if (meshRoutes.isDirect(peer) || hasPreferredRoute(peer, forwarder, relayAllowed)) {
                            break
                        }
                        val anyReady = meshRoutes.viaCandidates(peer, preferVia = forwarder).isNotEmpty() ||
                            relayCandidates().isNotEmpty()
                        if (anyReady) {
                            if (anyReadyAt < 0L) anyReadyAt = waited
                            if (waited - anyReadyAt >= DSR_REPLY_GRACE_MS) break
                        }
                        val cur = transport
                        if (cur == null || !cur.isReady) break
                        delay(DSR_POLL_MS)
                        waited += DSR_POLL_MS
                    }
                }
            }
        }
        if (cancelled?.invoke() == true) return null to "abgebrochen"
        if (relayAllowed) {
            val candidates = relayCandidates()
            if (candidates.isNotEmpty()) {
                val (relaySession, problem) = connectRelayCaller(peer, candidates.first())
                if (relaySession != null) return relaySession to ""
                addMessage(peer, false, "*** Relay nicht gestartet ($problem)")
            }
        }
        if (cancelled?.invoke() == true) return null to "abgebrochen"
        return ensureSession(peer, mailOnly, viaOverride, connectRetry, autoRoute = true)
    }

    /** Vorhandene Verbindung zur Gegenstelle oder eine neue; sonst der Grund. */
    private fun ensureSession(
        peer: String,
        mailOnly: Boolean,
        viaOverride: List<Address>? = null,
        connectRetry: Int? = null,
        autoRoute: Boolean = false,
    ): Pair<Session?, String> {
        val existing = sessions.values.firstOrNull {
            it.peer == peer && it.receiver == null && !it.relayPendingIncoming
        }
        if (existing != null) {
            if (existing.closing) return null to "Trennung läuft noch"
            if (!mailOnly) existing.mailOnly = false
            return existing to ""
        }
        val own = ownAddress() ?: return null to "kein Rufzeichen"
        val current = transport ?: return null to "Schnittstelle nicht verbunden"
        val forwarder = normalize(_settings.value.forwarder)
        // Direkt im HAMNET gehoerte Ziele (gleiches Medium wie der Anrufer)
        // immer ohne Via rufen. Ziele auf anderem Medium duerfen Auto-Via
        // ueber ein Gateway nutzen (z. B. HAMNET -> CSL -> UKW).
        val isHamnet = _settings.value.interfaceType == InterfaceType.HAMNET
        val directHamnet = isHamnet && meshRoutes.isDirect(peer)
        val manual = if (directHamnet) null else (viaOverride ?: peerPaths[peer])
        val autoCandidates = if (autoRoute && manual == null && peer != forwarder &&
            !directHamnet
        ) {
            meshRoutes.viaCandidates(peer, preferVia = forwarder)
        } else {
            emptyList()
        }
        val autoVia = autoCandidates.firstOrNull() ?: emptyList()
        val via = when {
            directHamnet -> emptyList()
            manual != null -> manual
            peer == forwarder -> forwarderVia()
            else -> autoVia
        }
        val conn = try {
            current.connect(parseCall(peer), own, via, connectRetry = connectRetry)
        } catch (e: IllegalArgumentException) {
            return null to "Verbindung nicht möglich"
        } ?: return null to sendProblem()
        val session = Session(conn, peer)
        session.mailOnly = mailOnly
        session.autoRouted = autoRoute && manual == null && peer != forwarder
        if (autoVia.isNotEmpty()) {
            session.autoRouteCurrent = autoVia
            session.autoRouteTried.add(autoVia)
            session.autoRouteRemaining.addAll(autoCandidates.drop(1))
            addMessage(peer, false, "*** Verbindung über ${autoVia.joinToString(",")} (Mesh-Route)")
        }
        sessions[conn.id] = session
        return session to ""
    }

    /** Automatischer Routen-Weg ohne Antwort: naechste Route versuchen. */
    private fun retryAutoRoute(session: Session, reason: String): Boolean {
        if (session.connected || session.closing) return false
        if (session.autoRouteCurrent.isEmpty() || session.autoRouteRemaining.isEmpty()) return false
        if (!(reason.startsWith("no answer") || reason == "peer refuses")) return false
        val own = ownAddress() ?: return false
        val current = transport ?: return false
        if (!current.isReady || !current.mayTransmit) return false
        val next = session.autoRouteRemaining.firstOrNull() ?: return false
        // Die nicht antwortende Route verwerfen, damit sie nicht erneut gewaehlt wird.
        meshRoutes.removeRoute(session.peer, session.autoRouteCurrent, ownAddress()?.toString())
        refreshMeshRouteGraph()
        val conn = try {
            current.connect(parseCall(session.peer), own, next)
        } catch (_: IllegalArgumentException) {
            return false
        } ?: return false
        session.autoRouteRemaining.removeAt(0)
        addMessage(
            session.peer,
            false,
            "*** Keine Antwort über ${session.autoRouteCurrent.joinToString(",")}; " +
                "versuche ${next.joinToString(",")} (Mesh-Route)",
        )
        val replacement = Session(conn, session.peer)
        transferPending(session, replacement)
        replacement.autoRouteCurrent = next
        replacement.autoRouteTried.addAll(session.autoRouteTried)
        replacement.autoRouteTried.add(next)
        replacement.autoRouteRemaining.addAll(session.autoRouteRemaining)
        sessions[conn.id] = replacement
        return true
    }

    /**
     * Keine Antwort auf bekannter Route: Route verwerfen und mit hoeherem TTL
     * eine neue DSR-Suche starten (auch ohne erreichbaren Forwarder).
     */
    private fun startDsrFailover(session: Session, reason: String): Boolean {
        if (session.connected || session.closing) return false
        if (!session.autoRouted || session.dsrFailovers >= 1) return false
        if (!(reason.startsWith("no answer") || reason == "peer refuses")) return false
        val current = transport ?: return false
        if (!current.isReady || !current.mayTransmit) return false
        val own = ownAddress() ?: return false
        val peer = session.peer
        val epoch = peerEpoch(peer)
        fun cancelled(): Boolean = peerEpoch(peer) != epoch
        // Auch eine direkte oder zuletzt uebergebene Route kann veraltet sein.
        meshRoutes.removeRoute(peer, session.autoRouteCurrent, ownAddress()?.toString())
        refreshMeshRouteGraph()
        if (!session.mailOnly) {
            addMessage(peer, false, "*** Keine Antwort; suche neue Route (DSR) …")
        }
        scope.launch {
            val req = meshRoutes.startSearch(
                peer,
                own.toString(),
                ttl = DSR_FAILOVER_TTL_HOPS,
                force = true,
            )
            if (req != null) {
                val cur = transport
                if (cur != null && cur.isReady && cur.mayTransmit) {
                    cur.sendUi(own, Address("MESH"), req.toByteArray(Charsets.US_ASCII))
                }
            }
            var waited = 0L
            var anyReadyAt = -1L
            while (waited < DSR_FAILOVER_WAIT_MS) {
                if (cancelled()) return@launch
                val forwarder = normalize(_settings.value.forwarder)
                // Failover baut ueber ensureSession nur Via-Kandidaten auf,
                // daher zaehlt hier keine reine Relay-Route als verfuegbar.
                if (meshRoutes.isDirect(peer) || hasPreferredRoute(peer, forwarder, allowRelay = false)) {
                    break
                }
                val anyReady = meshRoutes.viaCandidates(peer, preferVia = forwarder).isNotEmpty()
                if (anyReady) {
                    if (anyReadyAt < 0L) anyReadyAt = waited
                    if (waited - anyReadyAt >= DSR_REPLY_GRACE_MS) break
                }
                val cur = transport
                if (cur == null || !cur.isReady) break
                delay(DSR_POLL_MS)
                waited += DSR_POLL_MS
            }
            if (cancelled()) return@launch
            val (replacement, problem) = ensureSession(
                peer = peer,
                mailOnly = session.mailOnly,
                viaOverride = null,
                connectRetry = null,
                autoRoute = true,
            )
            if (cancelled()) {
                if (replacement != null) close(replacement)
                return@launch
            }
            if (replacement == null) {
                dropped(session, "keine Route ($problem)")
                rebuildConversations()
                return@launch
            }
            transferPending(session, replacement)
            replacement.dsrFailovers = session.dsrFailovers + 1
            rebuildConversations()
        }
        return true
    }

    /** Laufenden Zustand auf die Ersatz-Session einer neuen Verbindung uebernehmen. */
    private fun transferPending(old: Session, new: Session) {
        new.mailOnly = old.mailOnly
        new.queuedTexts.addAll(old.queuedTexts)
        new.pendingFileSend = old.pendingFileSend
        new.pendingConversLine = old.pendingConversLine
        new.conversRoom = old.conversRoom
        new.pendingConversRoom = old.pendingConversRoom
        new.autoRouted = old.autoRouted
        new.dsrFailovers = old.dsrFailovers
        if (pendingInviteSession === old) pendingInviteSession = new
    }

    private fun sendProblem(): String {
        val current = transport
        return when {
            current == null || !current.isReady -> "Schnittstelle nicht verbunden"
            !current.mayTransmit -> "Senden gesperrt"
            else -> "Fehler"
        }
    }

    // ------------------------------------------------------------ 1:1-Chat-Relay (Knotenkette)

    private fun attachRelayChat(session: Session) {
        val own = ownAddress()?.toString() ?: session.conn.local.call
        val send: (ByteArray) -> Unit = { bytes -> sendRelayChatBytes(session, bytes) }
        val chat = ChatSession(own, HOSTNAME, session.peer, send, HELLO_CAPS)
        chat.onHello = { _, hello ->
            session.peerCaps = hello.caps
            if (!session.helloSent) {
                session.helloSent = true
                chat.sendHello()
            }
        }
        chat.onTyping = { peer -> markPeerTyping(peer) }
        chat.onChat = { peer, text ->
            clearPeerTyping(peer)
            addMessage(peer, false, text)
            playTone(MessageTone.CHAT)
            if (_settings.value.notifyBroadcasts && !isForeground()) {
                notifier.notify("Chat von $peer", text)
            }
        }
        session.chat = chat
    }

    /** Chatzeilen (HELLO/CHAT/TYPING/NOTICE) in Relay-DATA verpacken. */
    private fun sendRelayChatBytes(session: Session, bytes: ByteArray) {
        val endpoint = session.relay ?: return
        val text = String(bytes, Charsets.UTF_8)
        for (raw in text.split('\n')) {
            val line = raw.trimEnd('\r')
            if (line.isEmpty() || !line.startsWith("GNOS/1 ")) continue
            val cmd = line.substring(7).substringBefore(' ').uppercase()
            if (cmd in RELAY_CHAT_COMMANDS) endpoint.sendLine(line)
        }
    }

    private fun setupRelayCaller(session: Session) {
        val own = ownAddress()?.toString() ?: session.conn.local.toString()
        val send: (ByteArray) -> Unit = { bytes -> sendSessionBytes(session, bytes) }
        val endpoint = RelayEndpoint.caller(
            own, HOSTNAME, session.relayTarget, session.relayHops, send,
        )
        endpoint.onReady = {
            session.relayReady = true
            session.relaySetupJob?.cancel()
            session.relaySetupJob = null
            attachRelayChat(session)
            session.helloSent = true
            session.chat?.sendHello()
            session.queuedTexts.forEach { session.chat?.sendChat(it) }
            session.queuedTexts.clear()
            addMessage(session.peer, false, "*** Relay verbunden: ${session.peer}")
            rebuildConversations()
        }
        endpoint.onData = { line ->
            session.chat?.onData((line + "\n").toByteArray(Charsets.UTF_8))
        }
        endpoint.onFail = { reason -> handleRelayFailure(session, reason) }
        endpoint.onClose = {
            if (session.relayReady) {
                relaySessionClosed(session, "*** Relay-Verbindung beendet")
            } else {
                handleRelayFailure(session, "geschlossen")
            }
        }
        session.relay = endpoint
        endpoint.startCaller()
        session.relaySetupJob = scope.launch {
            delay(RELAY_SETUP_TIMEOUT_MS)
            if (!session.relayReady && session.relay != null) {
                handleRelayFailure(session, "timeout")
            }
        }
        rebuildConversations()
    }

    private fun setupRelayTarget(session: Session) {
        val send: (ByteArray) -> Unit = { bytes -> sendSessionBytes(session, bytes) }
        val own = ownAddress()?.toString() ?: session.conn.local.toString()
        val endpoint = RelayEndpoint.target(own, HOSTNAME, send)
        endpoint.onIncomingOpen = { msg ->
            val local = ownAddress()
            val ok = local != null &&
                (msg.dst == local.toString() || msg.dst == local.call) &&
                msg.hops.isEmpty() &&
                msg.src.substringBefore('-') != local.call
            if (ok) {
                session.peer = msg.src
                session.relayPendingIncoming = false
                session.relayTarget = msg.src
            }
            ok
        }
        endpoint.onReady = {
            session.relayReady = true
            session.relaySetupJob?.cancel()
            session.relaySetupJob = null
            attachRelayChat(session)
            addMessage(session.peer, false, "*** Relay-Verbindung von ${session.peer} angenommen")
            rebuildConversations()
        }
        endpoint.onData = { line ->
            session.chat?.onData((line + "\n").toByteArray(Charsets.UTF_8))
        }
        endpoint.onFail = { reason -> relaySessionClosed(session, "*** Relay abgelehnt: $reason") }
        endpoint.onClose = { relaySessionClosed(session, "*** Relay-Verbindung beendet") }
        session.relay = endpoint
        session.relaySetupJob = scope.launch {
            delay(RELAY_TARGET_OPEN_TIMEOUT_MS)
            if (!session.relayReady && session.relay != null) {
                relaySessionClosed(session, "*** Relay-Zeitüberschreitung")
            }
        }
        rebuildConversations()
    }

    private fun relaySessionClosed(session: Session, text: String) {
        session.relaySetupJob?.cancel()
        session.relaySetupJob = null
        val wasReady = session.relayReady
        session.relayReady = false
        val endpoint = session.relay
        session.relay = null
        session.relayPendingIncoming = false
        if (endpoint != null && !endpoint.isClosed && wasReady) endpoint.close()
        if (!session.closing && sessions[session.conn.id] === session) {
            if (text.isNotEmpty()) addMessage(session.peer, false, text)
            close(session)
        }
        rebuildConversations()
    }

    /** Relay vor "connected" gescheitert: alternative Relay-Route oder Via-Fallback. */
    private fun handleRelayFailure(session: Session, reason: String) {
        if (session.closing) return
        val peer = session.peer
        session.relaySetupJob?.cancel()
        session.relaySetupJob = null
        val endpoint = session.relay
        session.relay = null
        session.relayReady = false
        session.relayPendingIncoming = false
        if (endpoint != null && !endpoint.isClosed && !session.closing) endpoint.close()
        if (session.relayFallbackHandled) return
        session.relayFallbackHandled = true
        sessions.remove(session.conn.id)
        if (session.connected && !session.closing) {
            session.closing = true
            transport?.disconnect(session.conn)
        }
        val nextRelay = session.relayFallbackRelay.firstOrNull()
        if (nextRelay != null) {
            addMessage(peer, false, "*** Relay fehlgeschlagen ($reason); versuche nächste Relay-Route")
            val (replacement, problem) = connectRelayCaller(peer, nextRelay)
            if (replacement != null) {
                val rest = session.relayFallbackRelay.drop(1)
                replacement.relayFallbackRelay = rest
                replacement.relayFallbackVia = session.relayFallbackVia
                transferPending(session, replacement)
                rebuildConversations()
                return
            }
            addMessage(peer, false, "*** Keine Verbindung: $problem")
        }
        val via = session.relayFallbackVia.firstOrNull()
        if (via != null) {
            addMessage(
                peer, false,
                "*** Relay fehlgeschlagen ($reason); versuche Via ${via.joinToString(",") { it.toString() }}",
            )
            val (replacement, problem) = ensureSession(
                peer = peer,
                mailOnly = session.mailOnly,
                viaOverride = via,
                connectRetry = null,
                autoRoute = true,
            )
            if (replacement != null) {
                transferPending(session, replacement)
                rebuildConversations()
                return
            }
            addMessage(peer, false, "*** Keine Verbindung: $problem")
        } else if (nextRelay == null) {
            addMessage(peer, false, "*** Relay-Verbindung fehlgeschlagen: $reason")
        }
        rebuildConversations()
    }

    private fun onConnected(conn: Ax25Connection, incoming: Boolean) {
        val session = sessions.getOrPut(conn.id) { Session(conn, conn.remote.toString()) }
        session.connected = true
        if (incoming && conn.local.ssid == RELAY_SSID) {
            withBatchedSend(session) { setupRelayTarget(session) }
            return
        }
        if (session.relayRole == "caller") {
            withBatchedSend(session) { setupRelayCaller(session) }
            return
        }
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
                val helloCaps = when {
                    session.bcsync != null -> "caps=zlib,bcsync"
                    session.meshsync != null -> "caps=zlib,meshsync"
                    session.mediaClient != null -> Imgsync.HELLO_CAPS
                    else -> HELLO_CAPS
                }
                val chat = ChatSession(conn.local.toString(), HOSTNAME, session.peer, send, helloCaps)
                chat.onHello = { _, hello ->
                    session.peerCaps = hello.caps
                    if (!session.helloSent) {
                        session.helloSent = true
                        chat.sendHello()
                    }
                    val mediaClient = session.mediaClient
                    if (mediaClient != null && !session.mediaClientStarted) {
                        if (Imgsync.CAP in hello.caps) {
                            session.mediaClientStarted = true
                            mediaClient.start()
                            scheduleMediaTimeout(session, MEDIA_ANSWER_TIMEOUT_MS)
                        } else {
                            failMedia(session, "${session.peer} unterstützt kein Media (imgsync)")
                        }
                    }
                    val sync = session.bcsync
                    if (sync != null && !session.bcsyncStarted) {
                        if ("bcsync" in hello.caps) {
                            session.bcsyncStarted = true
                            chat.sendLine(Bcsync.getLine(sync.sinceSec.toLong()))
                            scheduleBcsyncTimeout(session, BROADCAST_SYNC_ANSWER_TIMEOUT_MS)
                        } else {
                            failBroadcastSync(session, "${session.peer} unterstützt kein Nachholen")
                        }
                    }
                    val meshSync = session.meshsync
                    if (meshSync != null && !session.meshsyncStarted) {
                        if ("meshsync" in hello.caps) {
                            session.meshsyncStarted = true
                            val sinceSec = meshSync.sinceSec
                            val latestSec = _meshComEntries.value
                                .asSequence()
                                .filter { it.synced && (it.tsMs / 1000.0) >= sinceSec }
                                .maxOfOrNull { it.tsMs / 1000.0 }
                            chat.sendLine(Meshsync.getLine(sinceSec.toLong(), groups = "*,262", latestSec = latestSec))
                            scheduleMeshsyncTimeout(session, MESHCOM_SYNC_ANSWER_TIMEOUT_MS)
                        } else {
                            failMeshComSync(session, "${session.peer} unterstützt kein MeshCom-Nachholen")
                        }
                    }
                    trySendPendingMail(session)
                }
                chat.onTyping = { peer -> markPeerTyping(peer) }
                chat.onChat = { peer, text ->
                    clearPeerTyping(peer)
                    if (session.conversRoom) {
                        onConversRoomLine(session, text)
                    } else {
                        addMessage(peer, false, text)
                        playTone(MessageTone.CHAT)
                        if (_settings.value.notifyBroadcasts && !isForeground()) {
                            notifier.notify("Chat von $peer", text)
                        }
                    }
                }
                chat.onMail = { receiveMail(it) }
                chat.onConvers = { _, arg -> onConversLine(session, arg) }
                chat.onBcsync = { _, arg -> onBcsyncLine(session, arg) }
                chat.onImgsync = { _, arg -> onImgsyncLine(session, arg) }
                chat.onMeshsync = { _, arg -> onMeshsyncLine(session, arg) }
                val fileReceiver = FileReceiver(
                    send = send,
                    maxSize = MAX_CHAT_FILE_BYTES,
                    autoAccept = true,
                    contentFilter = { filename, bytes ->
                        if (!isAllowedChatFile(filename, bytes)) {
                            "only text files up to 10 KB are allowed in chat"
                        } else null
                    },
                )
                fileReceiver.acceptFilter = { info ->
                    val proposed = safeFilename(info.filename)
                    if (!isTextChatFileName(proposed) && !de.gnos.mobile.protocol.gnos.Codec2Audio.isVoiceFileName(proposed)) {
                        "only text files up to 10 KB are allowed in chat"
                    } else null
                }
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
                    playTone(MessageTone.CHAT)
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
                    session.pendingConversLine?.let { line ->
                        session.pendingConversLine = null
                        chat.sendLine(line)
                    }
                    if (session.conversRoom && !session.conversRoomEntered) {
                        session.conversRoomEntered = true
                        val ownCall = ownAddress()?.toString() ?: conn.local.toString()
                        enterConversRoom(session, ownCall)
                        chat.sendChat("/join $CONVERS_ROOM_CHANNEL")
                    }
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
            val relay = session.relay
            if (relay != null) {
                relay.onBytes(bytes)
                return@withBatchedSend
            }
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
        clearPeerTyping(session.peer)
        session.relaySetupJob?.cancel()
        session.relaySetupJob = null
        session.relay = null
        session.relayReady = false
        session.relayPendingIncoming = false
        session.mediaTimeoutJob?.cancel()
        session.mediaTimeoutJob = null
        if (session.mediaClient != null) {
            val wasActive = mediaSession === session
            session.mediaClient = null
            session.mediaClientStarted = false
            if (wasActive) {
                mediaSession = null
                mediaActive = false
                _media.update {
                    it.copy(busy = false, status = "Media fehlgeschlagen: $reason")
                }
            }
        }
        session.bcsyncTimeoutJob?.cancel()
        session.bcsyncTimeoutJob = null
        if (session.bcsync != null) {
            session.bcsync = null
            session.bcsyncStarted = false
            if (broadcastSyncSession === session) {
                broadcastSyncSession = null
                broadcastSyncActive = false
                _broadcastStatus.value = "Nachholen fehlgeschlagen: $reason"
            }
        }
        session.meshsyncTimeoutJob?.cancel()
        session.meshsyncTimeoutJob = null
        if (session.meshsync != null) {
            session.meshsync = null
            session.meshsyncStarted = false
            if (meshComSyncSession === session) {
                meshComSyncSession = null
                meshComSyncActive = false
                _meshComStatus.value = "Nachholen fehlgeschlagen: $reason"
            }
        }
        if (conversSession === session) {
            val wasRoom = conversRoomMode
            clearConversActive()
            addConversLine(ConversLineKind.INFO, "", "Convers ${conversChannel} beendet: $reason")
            publishConvers(if (wasRoom) "Convers ${conversChannel} beendet: $reason" else "Convers ${conversChannel} beendet: $reason")
        } else if (session.conversRoom && conversConnecting) {
            conversConnecting = false
            AppLog.info("Convers", "Verbindung fehlgeschlagen: $reason")
            publishConvers("Convers-Verbindung fehlgeschlagen: $reason")
        }
        session.conversRoom = false
        session.conversRoomEntered = false
        session.pendingConversRoom = false
        if (pendingInviteSession === session) {
            clearInvite()
            publishConvers("Convers-Einladung abgebrochen: $reason")
        }
        session.pendingConversLine = null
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
            val tried = session.autoRouteTried.joinToString(" / ") { it.joinToString(",") }
            val suffix = if (tried.isNotEmpty()) " (Mesh-Routen: $tried)" else ""
            addMessage(session.peer, false, "*** Keine Verbindung: $reason$suffix")
        }
    }

    private fun markPeerTyping(peer: String) {
        val name = normalize(peer) ?: return
        _typingPeers.update { it + name }
        typingClearJobs.remove(name)?.cancel()
        typingClearJobs[name] = scope.launch {
            delay(typingTtlMs)
            _typingPeers.update { it - name }
            typingClearJobs.remove(name)
        }
    }

    private fun clearPeerTyping(peer: String) {
        val name = normalize(peer) ?: return
        typingClearJobs.remove(name)?.cancel()
        _typingPeers.update { it - name }
    }

    private fun close(session: Session) {
        session.closing = true
        clearPeerTyping(session.peer)
        flushSendBatch(session)
        session.relaySetupJob?.cancel()
        session.relaySetupJob = null
        val endpoint = session.relay
        session.relayReady = false
        session.relay = null
        session.relayPendingIncoming = false
        if (endpoint != null && !endpoint.isClosed) endpoint.close()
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
        val gateway = mailAttemptForwarder ?: normalize(_settings.value.forwarder) ?: peer
        val mail = wireMailFor(item, gateway)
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
                validMailRecipient(item.to) &&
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
        // Die App ist kein Forwarder: nur Post fuer das eigene Rufzeichen
        // annehmen.  Fremde Empfaenger werden hier sicherheitshalber erneut
        // abgewiesen (die SMTP-/MAIL-Empfänger pruefen das bereits).
        val own = ownAddress()?.call ?: return
        val toNorm = normalize(mail.to) ?: return
        if (toNorm.substringBefore('-') != own) {
            AppLog.info("Mail", "Mail fuer ${mail.to} ist nicht fuer $own - nicht angenommen")
            return
        }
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
        playTone(MessageTone.MAIL)
        if (_settings.value.notifyBroadcasts && !isForeground()) {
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
        if (text.startsWith(MeshRoutes.PREFIX)) {
            meshRoutes.onMeshText(text, frame.src.toString(), frame.digis.isEmpty(), own?.toString())
            refreshMeshRouteGraph()
            val active = openSettings ?: _settings.value
            if (active.interfaceType == InterfaceType.HAMNET) {
                val neighbors = meshRoutes.directNeighbors()
                if (neighbors.isNotEmpty()) {
                    val keys = neighbors.joinToString(",") { it.call }
                    if (keys != meshHelloKeys) sendMeshHello()
                }
            }
            return
        }
        if (text.startsWith(BcDel.PREFIX)) {
            // Widerruf nur mit gueltiger Signatur anwenden, ungueltige ignorieren
            val revoke = bcDelParser(text) ?: return
            applyBcDelRevoke(revoke.first, revoke.second)
            return
        }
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
                playTone(MessageTone.BROADCAST)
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
        detail.startsWith("file too large") -> "Datei zu gross (max. 10 kB)"
        detail == "only text files up to 10 KB are allowed in chat" -> "Nur Textdateien (max. 10 kB) sind im Chat erlaubt"
        detail == "aborted" -> "Abgebrochen"
        detail == "automatic acceptance disabled" -> "Empfang deaktiviert"
        detail == "SHA-256 does not match" -> "Pruefsumme stimmt nicht"
        detail == "decompression failed" -> "Entpacken fehlgeschlagen"
        detail.startsWith("timeout") -> "Zeitueberschreitung"
        else -> detail
    }

    private fun addBroadcast(message: BroadcastMessage) {
        if (!message.outgoing && isBroadcastRevoked(message.from, message.text)) return
        _broadcasts.value = (_broadcasts.value + message).takeLast(Store.MAX_HISTORY)
        store.saveBroadcasts(_broadcasts.value)
    }

    /** Prueft, ob ein Rundruf per BCDEL widerrufen wurde (24 h Merkliste). */
    private fun isBroadcastRevoked(call: String, text: String): Boolean {
        val mid = BcDel.messageId(call, text)
        val expiry = revokedBroadcasts[mid] ?: return false
        if (expiry <= System.currentTimeMillis()) {
            revokedBroadcasts.remove(mid)
            return false
        }
        return true
    }

    /** Gueltigen Widerruf anwenden: betroffene Rundrufe entfernen und Kennung merken. */
    private fun applyBcDelRevoke(call: String, mid: String) {
        val now = System.currentTimeMillis()
        revokedBroadcasts[mid] = now + BCDEL_KEEP_MS
        val expired = revokedBroadcasts.filterValues { it <= now }.keys
        if (expired.isNotEmpty()) revokedBroadcasts.keys.removeAll(expired)
        store.saveRevokedBroadcasts(revokedBroadcasts)
        val before = _broadcasts.value
        val remaining = before.filterNot { b ->
            val base = b.from.trim().uppercase().substringBefore('-')
            base == call && BcDel.messageId(b.from, b.text) == mid
        }
        if (remaining.size != before.size) {
            _broadcasts.value = remaining
            store.saveBroadcasts(remaining)
            _broadcastStatus.value = "Rundruf von $call widerrufen"
        }
    }

    // ------------------------------------------------------------ Convers-Hilfen

    private fun publishConvers(status: String = _convers.value.status) {
        _convers.value = ConversUiState(
            active = conversSession != null,
            peer = conversSession?.peer ?: "",
            channel = conversChannel,
            nick = conversNick,
            topic = conversTopic,
            members = conversMembers.toList(),
            pendingInvite = pendingInvite,
            lines = conversLines.takeLast(Store.MAX_HISTORY),
            status = status,
            roomMode = conversRoomMode,
            connecting = conversConnecting,
        )
    }

    /** Kurzer Hinweiston, sofern Benachrichtigungen und Toene eingeschaltet sind. */
    private fun playTone(kind: MessageTone) {
        if (!_settings.value.notifyBroadcasts || !_settings.value.notifySounds) return
        tone(kind)
    }

    private fun isOwnCallsignBase(call: String): Boolean {
        val own = _settings.value.callsign.trim().uppercase().substringBefore("-")
        val other = call.trim().uppercase().substringBefore("-")
        return own.isNotEmpty() && own == other
    }

    private fun setConversStatus(text: String) {
        publishConvers(text)
    }

    private fun addConversLine(
        kind: ConversLineKind,
        nick: String,
        text: String,
        outgoing: Boolean = false,
        status: String? = null,
    ) {
        val line = ConversLine(
            channel = conversChannel,
            nick = nick,
            text = text,
            kind = kind,
            outgoing = outgoing,
            timeMs = clockMs(),
        )
        conversLines = (conversLines + line).takeLast(Store.MAX_HISTORY)
        store.saveConversLines(conversLines)
        publishConvers(status ?: _convers.value.status)
    }

    private fun clearInvite() {
        inviteTimeoutJob?.cancel()
        inviteTimeoutJob = null
        pendingInvite = null
        pendingInviteSession = null
    }

    private fun scheduleInviteTimeout(inv: ConversInvite) {
        inviteTimeoutJob?.cancel()
        inviteTimeoutJob = scope.launch {
            delay(CONVERS_INVITE_TIMEOUT_MS)
            inviteTimeoutJob = null
            if (pendingInvite?.id != inv.id) return@launch
            pendingInviteSession?.chat?.sendLine(Convers.declineLine(inv.id, "timeout"))
            clearInvite()
            publishConvers(
                if (inv.outgoing) "Keine Antwort auf die Convers-Einladung."
                else "Convers-Einladung abgelaufen."
            )
        }
    }

    private fun enterConvers(session: Session, channel: String, nick: String, remoteNick: String, confirmedId: String?) {
        conversSession = session
        conversChannel = channel
        conversNick = nick
        conversTopic = ""
        conversConfirmId = confirmedId
        conversMembers.clear()
        conversMembers.add(nick)
        if (remoteNick.isNotBlank()) conversMembers.add(Convers.normalizeNick(remoteNick))
        conversLines = emptyList()
        store.saveConversLines(emptyList())
        session.chat?.sendLine(Convers.joinLine(channel, nick))
        publishConvers("Convers $channel beigetreten als $nick")
        addConversLine(ConversLineKind.INFO, "", "Convers $channel beigetreten als $nick.")
    }

    private fun clearConversActive() {
        conversSession = null
        conversConfirmId = null
        conversRoomMode = false
        conversConnecting = false
        conversMembers.clear()
    }

    private fun leaveConversInternal(statusMessage: String) {
        val session = conversSession ?: return
        val channel = conversChannel
        if (conversRoomMode) {
            session.chat?.sendChat("/quit")
            clearConversActive()
            addConversLine(ConversLineKind.INFO, "", "Convers $channel verlassen.")
            publishConvers(statusMessage)
            scope.launch {
                delay(1_000L)
                if (sessions[session.conn.id] === session) close(session)
            }
            return
        }
        val nick = conversNick
        session.chat?.sendLine(Convers.leaveLine(channel, nick))
        clearConversActive()
        addConversLine(ConversLineKind.INFO, "", "Convers $channel verlassen.")
        publishConvers(statusMessage)
    }

    private fun baseCallOf(call: String): String = call.trim().uppercase().substringBefore('-')

    private fun sendConversLine(text: String) {
        val session = conversSession
        if (session == null) {
            setConversStatus("Nicht im Convers-Modus.")
            return
        }
        val chat = session.chat
        if (chat == null || !session.connected) {
            addConversLine(ConversLineKind.INFO, "", "*** Verbindung getrennt.")
            return
        }
        val raw = text.trim()
        if (raw.isEmpty()) return
        if (conversRoomMode) {
            chat.sendChat(raw)
            if (!raw.startsWith("/")) {
                addConversLine(ConversLineKind.MSG, conversNick, raw, outgoing = true)
            } else if (raw.startsWith("/me ")) {
                val action = raw.removePrefix("/me ").trim()
                if (action.isNotEmpty()) {
                    addConversLine(ConversLineKind.ACTION, conversNick, "* $conversNick $action", outgoing = true)
                }
            }
            return
        }
        if (raw.startsWith("/")) {
            val cmd = raw.substring(1).substringBefore(' ').lowercase()
            val rest = raw.substringAfter(' ', "").trim()
            when (cmd) {
                "leave", "quit", "exit" -> leaveConversInternal("Convers verlassen.")
                "me" -> {
                    if (rest.isEmpty()) {
                        setConversStatus("Verwendung: /me <Text>")
                    } else {
                        chat.sendLine(Convers.actionLine(conversChannel, conversNick, rest))
                        addConversLine(ConversLineKind.ACTION, conversNick, "* $conversNick $rest", outgoing = true)
                    }
                }
                "topic" -> {
                    if (rest.isEmpty()) {
                        addConversLine(
                            ConversLineKind.INFO, "",
                            "Topic $conversChannel: ${conversTopic.ifEmpty { "(leer)" }}",
                        )
                    } else {
                        chat.sendLine(Convers.topicLine(conversChannel, rest))
                        conversTopic = rest
                        addConversLine(ConversLineKind.INFO, "", "Topic $conversChannel: $rest")
                    }
                }
                "who", "names" -> {
                    chat.sendLine(Convers.whoLine(conversChannel))
                    addConversLine(ConversLineKind.INFO, "", "Frage Mitglieder ab …")
                }
                "msg" -> {
                    val target = rest.substringBefore(' ')
                    val msg = rest.substringAfter(' ', "").trim()
                    if (target.isEmpty() || msg.isEmpty()) {
                        setConversStatus("Verwendung: /msg <Name> <Text>")
                    } else {
                        chat.sendLine(Convers.privLine(conversChannel, conversNick, target, msg))
                        addConversLine(
                            ConversLineKind.PRIV, conversNick,
                            "*privat an $target* $msg", outgoing = true,
                        )
                    }
                }
                "join" -> {
                    val newChannel = Convers.normalizeChannel(rest)
                    if (newChannel == null) {
                        setConversStatus("Ungültiger Kanal (z. B. #gnos)")
                    } else if (newChannel == conversChannel) {
                        setConversStatus("Du bist schon in $newChannel.")
                    } else {
                        chat.sendLine(Convers.leaveLine(conversChannel, conversNick))
                        conversChannel = newChannel
                        conversTopic = ""
                        conversMembers.clear()
                        conversMembers.add(conversNick)
                        conversLines = emptyList()
                        store.saveConversLines(emptyList())
                        chat.sendLine(Convers.joinLine(newChannel, conversNick))
                        publishConvers("Convers $newChannel beigetreten.")
                        addConversLine(ConversLineKind.INFO, "", "Convers $newChannel beigetreten.")
                    }
                }
                "nick" -> {
                    val newNick = Convers.normalizeNick(rest, conversNick)
                    if (newNick != conversNick) {
                        conversMembers.remove(conversNick)
                        conversNick = newNick
                        conversMembers.add(newNick)
                        addConversLine(ConversLineKind.INFO, "", "Convers-Name: $newNick")
                    }
                }
                "help" -> addConversLine(
                    ConversLineKind.INFO, "",
                    "Befehle: /me <Text>, /topic [Text], /who, /msg <Name> <Text>, /join #kanal, /leave",
                )
                else -> setConversStatus("Unbekannter Befehl: /$cmd")
            }
            return
        }
        val clean = raw.replace('\r', ' ').replace('\n', ' ')
        chat.sendLine(Convers.msgLine(conversChannel, conversNick, clean))
        addConversLine(ConversLineKind.MSG, conversNick, clean, outgoing = true)
    }

    private fun onConversLine(session: Session, arg: String) {
        val ev = Convers.parse(arg) ?: return
        val verb = ev.verb
        val parts = ev.parts
        when (verb) {
            "INVITE" -> {
                if (parts.size < 3) return
                val id = parts[0]
                val channel = Convers.normalizeChannel(parts[1]) ?: return
                val nick = Convers.normalizeNick(parts[2], session.peer)
                val busy = when {
                    pendingInvite != null -> "other request open"
                    conversSession != null && conversChannel != channel -> "Convers $conversChannel active"
                    else -> ""
                }
                if (busy.isNotEmpty()) {
                    session.chat?.sendLine(Convers.declineLine(id, "busy"))
                    setConversStatus("Convers-Einladung von $nick ($channel) abgelehnt: $busy.")
                    return
                }
                if (conversSession != null) {
                    if (conversMembers.add(nick)) {
                        addConversLine(ConversLineKind.INFO, "", "$nick ist da.")
                    }
                    return
                }
                val inv = ConversInvite(id, session.peer, channel, nick, outgoing = false)
                pendingInvite = inv
                pendingInviteSession = session
                scheduleInviteTimeout(inv)
                publishConvers("$nick lädt zu Convers $channel ein.")
                playTone(MessageTone.CONVERS)
                if (!isForeground()) notifier.notify("Convers-Einladung von $nick", "Kanal $channel")
            }

            "ACCEPT" -> {
                val inv = pendingInvite ?: return
                if (!inv.outgoing) return
                if (parts.isNotEmpty() && parts[0] != inv.id) return
                val target = pendingInviteSession ?: session
                val remoteNick = Convers.normalizeNick(parts.getOrNull(2) ?: inv.nick, session.peer)
                val ownNick = Convers.normalizeNick(ownAddress()?.toString() ?: "N0CALL")
                clearInvite()
                enterConvers(target, inv.channel, ownNick, remoteNick, inv.id)
            }

            "DECLINE" -> {
                val inv = pendingInvite
                if (inv != null && inv.outgoing) {
                    if (parts.isNotEmpty() && parts[0] != inv.id) return
                    val reason = parts.drop(1).joinToString(" ").trim().ifEmpty { "declined" }
                    clearInvite()
                    publishConvers("Convers-Einladung abgelehnt: $reason")
                    return
                }
                val confirmId = conversConfirmId
                if (conversSession != null && confirmId != null && parts.isNotEmpty() && parts[0] == confirmId) {
                    leaveConversInternal("Convers abgebrochen: Gegenstelle hat nicht bestätigt.")
                }
            }

            "JOIN" -> {
                if (parts.size < 2) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                val nick = Convers.normalizeNick(parts[1], session.peer)
                if (conversSession == null) {
                    val pending = pendingInvite
                    if (pending != null && pending.outgoing) {
                        val target = pendingInviteSession ?: session
                        val ownNick = Convers.normalizeNick(ownAddress()?.toString() ?: "N0CALL")
                        clearInvite()
                        enterConvers(target, pending.channel, ownNick, nick, null)
                        return
                    }
                    if (pending == null) {
                        val inv = ConversInvite(
                            "legacy-${clockMs() / 1000}", session.peer, channel, nick, outgoing = false,
                        )
                        pendingInvite = inv
                        pendingInviteSession = session
                        scheduleInviteTimeout(inv)
                        publishConvers("$nick möchte Convers $channel starten.")
                        playTone(MessageTone.CONVERS)
                        if (!isForeground()) notifier.notify("Convers-Einladung von $nick", "Kanal $channel")
                    }
                    return
                }
                if (channel != conversChannel) {
                    setConversStatus("Convers: $nick ist in $channel, du in $conversChannel.")
                    return
                }
                if (conversMembers.add(nick)) {
                    addConversLine(ConversLineKind.INFO, "", "Convers $channel: $nick ist da.")
                }
            }

            "MSG" -> {
                if (parts.size < 3) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                val nick = Convers.normalizeNick(parts[1])
                val text = parts.drop(2).joinToString(" ")
                if (conversMembers.add(nick)) publishConvers()
                addConversLine(ConversLineKind.MSG, nick, text)
                if (!isOwnCallsignBase(nick)) playTone(MessageTone.CONVERS)
                if (_settings.value.notifyBroadcasts && !isForeground()) {
                    notifier.notify("Convers $channel", "$nick: $text")
                }
            }

            "ACTION" -> {
                if (parts.size < 3) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                val nick = Convers.normalizeNick(parts[1])
                val text = parts.drop(2).joinToString(" ")
                if (conversMembers.add(nick)) publishConvers()
                addConversLine(ConversLineKind.ACTION, nick, "* $nick $text")
            }

            "PRIV" -> {
                if (parts.size < 4) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                val sender = Convers.normalizeNick(parts[1])
                val target = parts[2]
                val text = parts.drop(3).joinToString(" ")
                if (conversMembers.add(sender)) publishConvers()
                val own = ownAddress()
                val mine = target.equals(conversNick, ignoreCase = true) ||
                    (own != null && (target.equals(own.toString(), ignoreCase = true) ||
                        target.equals(own.call, ignoreCase = true)))
                if (mine) {
                    addConversLine(ConversLineKind.PRIV, sender, "*privat* $sender> $text")
                } else {
                    addConversLine(ConversLineKind.INFO, "", "*private Nachricht an $target gesehen.")
                }
            }

            "TOPIC" -> {
                if (parts.isEmpty()) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                conversTopic = parts.drop(1).joinToString(" ")
                addConversLine(
                    ConversLineKind.INFO, "",
                    "Topic $channel: ${conversTopic.ifEmpty { "(leer)" }}",
                )
            }

            "LEAVE" -> {
                if (parts.size < 2) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                val nick = Convers.normalizeNick(parts[1])
                conversMembers.remove(nick)
                addConversLine(ConversLineKind.INFO, "", "Convers $channel: $nick ist gegangen.")
                val peerLeft = nick != conversNick &&
                    baseCallOf(nick) == baseCallOf(session.peer) &&
                    baseCallOf(nick) != baseCallOf(conversNick)
                if (peerLeft) {
                    clearConversActive()
                    addConversLine(ConversLineKind.INFO, "", "Convers $channel beendet – zurück zum Chat.")
                    publishConvers("Convers $channel beendet.")
                }
            }

            "WHO" -> {
                if (parts.isEmpty()) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                val members = if (conversMembers.isEmpty()) listOf(conversNick) else conversMembers.toList()
                session.chat?.sendLine(Convers.namesLine(channel, members))
            }

            "NAMES" -> {
                if (parts.size < 2) return
                val channel = Convers.normalizeChannel(parts[0]) ?: return
                if (conversSession == null || channel != conversChannel) return
                val names = parts[1].split(',')
                    .map { Convers.normalizeNick(it) }
                    .filter { it.isNotBlank() }
                if (names.isNotEmpty()) {
                    conversMembers.clear()
                    conversMembers.addAll(names)
                    if (conversNick !in conversMembers) conversMembers.add(conversNick)
                }
                addConversLine(ConversLineKind.INFO, "", "Mitglieder: ${conversMembers.joinToString(", ").ifEmpty { "(niemand)" }}")
            }
        }
    }

    private fun rebuildConversations() {
        val history = _messages.value.groupBy { it.peer }
        val chats = sessions.values.filter {
            it.receiver == null && !it.mailOnly && !it.relayPendingIncoming
        }
        val peers = history.keys + openedPeers.keys + chats.map { it.peer }
        _conversations.value = peers.map { peer ->
            val last = history[peer]?.lastOrNull()
            val session = chats.firstOrNull { it.peer == peer }
            val state = when {
                session == null || session.closing -> PeerState.DISCONNECTED
                session.relayRole.isNotEmpty() -> {
                    if (session.relayReady) PeerState.CONNECTED else PeerState.CONNECTING
                }
                session.connected -> PeerState.CONNECTED
                else -> PeerState.CONNECTING
            }
            val lastText = when {
                last == null -> ""
                last.file != null -> "Datei: ${last.file.name}"
                else -> last.text
            }
            Conversation(peer, state, lastText, last?.timeMs ?: openedPeers[peer] ?: 0L,
                relay = session != null && session.relayRole.isNotEmpty())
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
        val own = ownAddress() ?: return
        val current = transport ?: return
        if (!current.isReady) return
        val info = "GNOS/1 BEACON $own QRV mobil".toByteArray(Charsets.UTF_8)
        current.sendUi(own, Address("BEACON"), info, digis = forwarderVia())
    }

    /** Mesh-HELLO als Client; nie Nachbarliste (kein Transit/Forwarder). */
    private fun sendMeshHello() {
        val own = ownAddress() ?: return
        val current = transport ?: return
        if (!current.isReady) return
        meshHelloSeq = (meshHelloSeq + 1) and 0xFFFF
        val active = openSettings ?: _settings.value
        val isHamnet = active.interfaceType == InterfaceType.HAMNET
        val flags = if (isHamnet) MESH_HELLO_FLAGS_HAMNET else MESH_HELLO_FLAGS_RADIO
        val info = "GNOS/1 MESH H1 $meshHelloSeq $flags -".toByteArray(Charsets.US_ASCII)
        if (current.sendUi(own, Address("MESH"), info) && isHamnet) {
            meshHelloKeys = meshRoutes.directNeighbors().joinToString(",") { it.call }
        }
    }

    private fun startMeshHelloLoop() {
        stopMeshHelloLoop()
        val active = openSettings ?: _settings.value
        val interval = if (active.interfaceType == InterfaceType.HAMNET) {
            MESH_HELLO_REFRESH_MS
        } else {
            MESH_HELLO_REFRESH_RADIO_MS
        }
        meshHelloJob = scope.launch {
            while (isActive) {
                delay(interval)
                if (transport?.isReady == true) sendMeshHello()
            }
        }
    }

    private fun stopMeshHelloLoop() {
        meshHelloJob?.cancel()
        meshHelloJob = null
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
