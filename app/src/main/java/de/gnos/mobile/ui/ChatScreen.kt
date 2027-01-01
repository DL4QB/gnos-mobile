package de.gnos.mobile.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gnos.mobile.R
import de.gnos.mobile.audio.Codec2Voice
import de.gnos.mobile.audio.VoicePlayer
import de.gnos.mobile.audio.VoiceRecorder
import de.gnos.mobile.audio.VoiceRecordingStatus
import de.gnos.mobile.core.AppSettings
import de.gnos.mobile.core.AprsPosition
import de.gnos.mobile.core.BroadcastMessage
import de.gnos.mobile.core.ChatFileInfo
import de.gnos.mobile.core.chatFileRejectReason
import de.gnos.mobile.core.isAllowedChatFile
import de.gnos.mobile.core.ChatMessage
import de.gnos.mobile.core.ConversLine
import de.gnos.mobile.core.ConversLineKind
import de.gnos.mobile.core.ConversUiState
import de.gnos.mobile.core.Conversation
import de.gnos.mobile.core.FileTransferState
import de.gnos.mobile.core.MAX_CHAT_FILE_BYTES
import de.gnos.mobile.core.MeshComEntry
import de.gnos.mobile.core.PeerState
import de.gnos.mobile.core.isRadio
import de.gnos.mobile.protocol.gnos.Codec2Audio
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatScreen(
    settings: AppSettings,
    conversations: List<Conversation>,
    messages: List<ChatMessage>,
    typingPeers: Set<String> = emptySet(),
    broadcasts: List<BroadcastMessage>,
    broadcastStatus: String = "",
    convers: ConversUiState = ConversUiState(),
    linkReady: Boolean = false,
    aprsStatus: String = "",
    onSendAprsPosition: (alsoBroadcast: Boolean, position: AprsPosition) -> Unit = { _, _ -> },
    onOpenChat: (peer: String, via: String) -> Unit,
    onCloseChat: (String) -> Unit,
    onSendChat: (peer: String, text: String) -> Unit,
    onChatTyping: (peer: String) -> Unit = {},
    onSendChatFile: (peer: String, filename: String, data: ByteArray) -> Unit,
    onCancelChatFile: (transferId: String) -> Unit,
    onReadSharedFile: (storedName: String) -> ByteArray?,
    onSendBroadcast: (text: String) -> Unit,
    onSyncBroadcasts: () -> Unit = {},
    onStartConvers: (peer: String, channel: String) -> Unit = { _, _ -> },
    onAcceptConversInvite: () -> Unit = {},
    onDeclineConversInvite: () -> Unit = {},
    onCancelConversRequest: () -> Unit = {},
    onSendConvers: (text: String) -> Unit = {},
    onLeaveConvers: () -> Unit = {},
    onStartConversRoom: () -> Unit = {},
    pendingPeer: String? = null,
    onPendingPeerHandled: () -> Unit = {},
    onDetailViewChange: (Boolean) -> Unit = {},
    meshComEntries: List<MeshComEntry> = emptyList(),
    meshComStatus: String = "",
    onSyncMeshCom: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Chat, 1 = Rundruf, 2 = Convers, 3 = MeshCom
    var selectedPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var newPeerInput by rememberSaveable { mutableStateOf("") }
    var newPeerError by rememberSaveable { mutableStateOf<String?>(null) }
    var chatInput by rememberSaveable { mutableStateOf("") }
    var lastTypingMs by remember { mutableStateOf(0L) }
    var broadcastInput by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val fetchLocation = rememberLocationFetcher()
    var showGpsDialog by rememberSaveable { mutableStateOf(false) }
    var gpsBusy by rememberSaveable { mutableStateOf(false) }

    val inChatDetail = subTab == 0 && selectedPeer != null
    LaunchedEffect(inChatDetail) {
        onDetailViewChange(inChatDetail)
    }
    DisposableEffect(Unit) {
        onDispose { onDetailViewChange(false) }
    }

    convers.pendingInvite?.let { invite ->
        if (!invite.outgoing) {
            AlertDialog(
                onDismissRequest = onDeclineConversInvite,
                title = { Text("Convers-Einladung") },
                text = {
                    Text("${invite.nick} lädt zu Convers ${invite.channel} ein (über ${invite.peer}).")
                },
                confirmButton = {
                    Button(
                        onClick = {
                            subTab = 2
                            onAcceptConversInvite()
                        },
                    ) { Text("Annehmen") }
                },
                dismissButton = {
                    TextButton(onClick = onDeclineConversInvite) { Text("Ablehnen") }
                },
            )
        }
    }

    if (showGpsDialog) {
        GpsPositionDialog(
            onDismiss = { showGpsDialog = false },
            onConfirm = { broadcast ->
                showGpsDialog = false
                gpsBusy = true
                fetchLocation { result ->
                    gpsBusy = false
                    when (result) {
                        is LocationResult.Found -> onSendAprsPosition(broadcast, result.position)
                        is LocationResult.Failed -> {
                            val msg = if (result.reason == LocationFailure.DENIED) {
                                "Standortberechtigung fehlt."
                            } else {
                                "Standort nicht verfuegbar (GPS/Netz aktiv?)."
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
        )
    }

    LaunchedEffect(pendingPeer) {
        if (pendingPeer != null) {
            subTab = 0
            selectedPeer = pendingPeer
            onPendingPeerHandled()
        }
    }

    // Convers-Modus: beim Oeffnen des Reiters direkt mit Kanal 262 verbinden.
    LaunchedEffect(subTab, linkReady) {
        if (subTab == 2 && linkReady && !convers.active && !convers.connecting) {
            onStartConversRoom()
        }
    }

    val hasCallsign = settings.callsign.isNotBlank()
    // Bei offener Tastatur wird der Platz knapp: Umschalter ausblenden, damit
    // Eingabefeld und Text nicht abgeschnitten werden (wie die Hauptumschalter).
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    if (subTab == 0 && selectedPeer != null) {
        val peer = selectedPeer!!
        val conv = conversations.firstOrNull { it.peer == peer }
        val convState = conv?.state ?: PeerState.DISCONNECTED
        val convRelay = conv?.relay == true
        val peerMessages = messages.filter { it.peer == peer }
        BackHandler { selectedPeer = null }
        ChatDetailView(
            peer = peer,
            state = convState,
            relay = convRelay,
            messages = peerMessages,
            typing = peer in typingPeers,
            input = chatInput,
            hasCallsign = hasCallsign,
            isRadio = settings.interfaceType.isRadio(),
            onInputChange = { value ->
                chatInput = value
                if (value.isBlank()) {
                    lastTypingMs = 0L
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastTypingMs >= 10_000L) {
                        lastTypingMs = now
                        onChatTyping(peer)
                    }
                }
            },
            onBack = { selectedPeer = null },
            onConnect = { onOpenChat(peer, "") },
            onDisconnect = { onCloseChat(peer) },
            onSend = {
                onSendChat(peer, chatInput)
                chatInput = ""
                lastTypingMs = 0L
            },
            onSendFile = { filename, data -> onSendChatFile(peer, filename, data) },
            onCancelFile = onCancelChatFile,
            onReadSharedFile = onReadSharedFile,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
    ) {
        if (!keyboardOpen) {
            val conversLabel = if (convers.pendingInvite != null || convers.active) "Convers●" else "Convers"
            val conversAlerts = if (convers.pendingInvite != null || convers.active) setOf(2) else emptySet()
            HudTabs(
                labels = listOf("Chat", "Rundruf", conversLabel, "MeshCom"),
                selected = subTab,
                onSelect = { subTab = it },
                alerts = conversAlerts,
            )

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    gpsBusy = false
                    showGpsDialog = true
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = HudAccent),
                border = BorderStroke(1.dp, HudAccentLine),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_location),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "GPS Position",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (gpsBusy || aprsStatus.isNotBlank()) {
                Text(
                    text = if (gpsBusy) "Standort wird ermittelt …" else aprsStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = HudMuted,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Spacer(Modifier.height(10.dp))
        }

        if (subTab == 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                OutlinedTextField(
                    value = newPeerInput,
                    onValueChange = {
                        newPeerInput = it.uppercase()
                        newPeerError = null
                    },
                    label = { Text("Neues Rufzeichen") },
                    isError = newPeerError != null,
                    supportingText = newPeerError?.let { err -> { Text(err) } },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val norm = normalizeCallsign(newPeerInput)
                        if (!isValidCallsign(norm)) {
                            newPeerError = "Ungültiges Rufzeichen"
                        } else {
                            newPeerInput = ""
                            newPeerError = null
                            // Neue FlexNet-artige Wegsuche/Relay uebernimmt die Route automatisch
                            onOpenChat(norm, "")
                            selectedPeer = norm
                        }
                    },
                    enabled = hasCallsign && newPeerInput.isNotBlank(),
                    modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp),
                ) {
                    Text("Öffnen")
                }
            }

            if (settings.chatRelay) {
                Text(
                    text = "Relay (Knotenkette) ist in den Einstellungen aktiv: bekannte Mesh-Routen werden automatisch über Relay aufgebaut.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Spacer(Modifier.height(8.dp))

            if (conversations.isEmpty()) {
                Text(
                    text = "Noch keine Verbindungen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                Text(
                    text = "Verbindungen",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(conversations, key = { it.peer }) { conv ->
                        ConversationListItem(
                            conversation = conv,
                            onClick = { selectedPeer = conv.peer },
                        )
                    }
                }
            }
        } else if (subTab == 1) {
            BroadcastView(
                broadcasts = broadcasts,
                status = broadcastStatus,
                input = broadcastInput,
                hasCallsign = hasCallsign,
                onInputChange = { broadcastInput = it },
                onSend = {
                    onSendBroadcast(broadcastInput)
                    broadcastInput = ""
                },
                onSync = onSyncBroadcasts,
                modifier = Modifier.weight(1f),
            )
        } else if (subTab == 2) {
            ConversView(
                state = convers,
                hasCallsign = hasCallsign,
                linkReady = linkReady,
                onStart = onStartConvers,
                onStartRoom = onStartConversRoom,
                onCancelRequest = onCancelConversRequest,
                onSend = onSendConvers,
                onLeave = onLeaveConvers,
                modifier = Modifier.weight(1f),
            )
        } else {
            MeshComLiveView(
                entries = meshComEntries,
                status = meshComStatus,
                hasCallsign = hasCallsign,
                onSync = onSyncMeshCom,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ConversationListItem(
    conversation: Conversation,
    onClick: () -> Unit,
) {
    // Aktive Verbindung deutlich hervorheben: gefuellte Cyan-Zeile mit Rahmen und Kante
    val connected = conversation.state == PeerState.CONNECTED
    val connecting = conversation.state == PeerState.CONNECTING
    val shape = RoundedCornerShape(13.dp)
    val borderColor = when {
        connected -> HudAccent
        connecting -> GnosTheme.colors.warn.copy(alpha = 0.85f)
        else -> HudBorder.copy(alpha = 0.85f)
    }
    val bgColor = when {
        connected -> Color(0xFF0E3F52)
        connecting -> GnosTheme.colors.warnBg
        else -> HudCardGlass
    }
    val barColor = when {
        connected -> HudAccent
        connecting -> GnosTheme.colors.warn
        else -> HudBorder.copy(alpha = 0.45f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(if (connected) {
                Brush.linearGradient(listOf(Color(0xFF12526A), Color(0xFF0A2635)))
            } else {
                Brush.linearGradient(listOf(bgColor, bgColor))
            }, shape)
            .border(if (connected) 1.5.dp else 1.dp, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(barColor),
        )
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (connected) {
                        Box(
                            modifier = Modifier
                                .width(8.dp)
                                .height(8.dp)
                                .background(GnosTheme.colors.ok, CircleShape),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = conversation.peer,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (connected) Color(0xFFEAFDFF) else HudText,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = peerStateLabel(conversation.state) + " • " + formatDateTime(conversation.lastTimeMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        connected -> GnosTheme.colors.ok
                        connecting -> GnosTheme.colors.warn
                        else -> HudNavHead
                    },
                    fontWeight = if (connected || connecting) FontWeight.Bold else FontWeight.Normal,
                )
            }
            if (conversation.lastText.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = conversation.lastText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (connected) Color(0xFFD6F4FF) else HudMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ChatDetailView(
    peer: String,
    state: PeerState,
    relay: Boolean = false,
    messages: List<ChatMessage>,
    typing: Boolean,
    input: String,
    hasCallsign: Boolean,
    isRadio: Boolean,
    onInputChange: (String) -> Unit,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onSend: () -> Unit,
    onSendFile: (filename: String, data: ByteArray) -> Unit,
    onCancelFile: (transferId: String) -> Unit,
    onReadSharedFile: (storedName: String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingRadioFile by remember { mutableStateOf<PickedFileResult.Ok?>(null) }
    var filePickError by remember { mutableStateOf<String?>(null) }
    var pendingSaveFile by remember { mutableStateOf<ChatFileInfo?>(null) }
    var showDirectOnly by remember { mutableStateOf(false) }

    var recorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    val fallbackStatus = remember {
        MutableStateFlow(
            VoiceRecordingStatus(
                maxSamples = Codec2Audio.maxSamplesForDuration(Codec2Audio.CHAT_MAX_DURATION_SEC),
                maxBytes = Codec2Audio.maxBytesForDuration(Codec2Audio.CHAT_MAX_DURATION_SEC),
            ),
        )
    }
    val recStatus by (recorder?.status ?: fallbackStatus).collectAsState()
    var encodingVoice by remember { mutableStateOf(false) }
    val latestPeer = rememberUpdatedState(peer)
    val player = remember { VoicePlayer(context) }
    var playingTransferId by remember { mutableStateOf<String?>(null) }
    val latestRecorder = rememberUpdatedState(recorder)

    DisposableEffect(peer) {
        onDispose {
            latestRecorder.value?.cancel()
            recorder = null
            player.stop()
            playingTransferId = null
        }
    }

    // Waehrend der Aufnahme verwirft die Zurueck-Taste die Aufnahme statt den Chat zu schliessen.
    BackHandler(enabled = recorder != null) {
        recorder?.cancel()
        recorder = null
    }

    fun toggleVoicePlayback(transferId: String, bytes: ByteArray) {
        if (playingTransferId == transferId) {
            player.stop { scope.launch { if (playingTransferId == transferId) playingTransferId = null } }
            return
        }
        player.stop()
        playingTransferId = null
        player.toggle(
            bytes,
            onState = { playing ->
                scope.launch {
                    if (playing) {
                        playingTransferId = transferId
                    } else if (playingTransferId == transferId) {
                        playingTransferId = null
                    }
                }
            },
            onError = { msg ->
                scope.launch {
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    fun startVoiceRecording() {
        if (relay) { showDirectOnly = true; return }
        if (!hasCallsign || recorder != null || encodingVoice) return
        player.stop()
        playingTransferId = null
        val startedPeer = peer
        val rec = VoiceRecorder(maxDurationSec = Codec2Audio.CHAT_MAX_DURATION_SEC)
        recorder = rec
        rec.start { pcm, error ->
            scope.launch {
                if (recorder !== rec) return@launch
                recorder = null
                if (error != null) {
                    Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (pcm == null || pcm.isEmpty()) {
                    Toast.makeText(context, "Aufnahme zu kurz", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                encodingVoice = true
                val result = withContext(Dispatchers.IO) {
                    Codec2Voice.encode(pcm, Codec2Audio.CHAT_MAX_DURATION_SEC)
                }
                encodingVoice = false
                if (latestPeer.value != startedPeer) return@launch
                result.onSuccess { bytes ->
                    onSendFile("voice-${System.currentTimeMillis()}.c2", bytes)
                }.onFailure { err ->
                    Toast.makeText(
                        context,
                        "Sprachnachricht nicht sendbar: ${err.message ?: "Fehler"}",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val recordPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startVoiceRecording()
        } else {
            Toast.makeText(context, "Mikrofon-Berechtigung fehlt", Toast.LENGTH_SHORT).show()
        }
    }

    if (showDirectOnly) {
        AlertDialog(
            onDismissRequest = { showDirectOnly = false },
            title = { Text("Nur direkte Verbindung") },
            text = {
                Text(
                    "Dateien und Sprachnachrichten funktionieren nur in einer direkten " +
                        "1:1-Verbindung, wenn sich beide Stationen auf demselben Medium " +
                        "(HAMNET oder UKW) direkt hören. Über mehrere Zwischenstationen " +
                        "(Relay) werden nur Textnachrichten übertragen.",
                )
            },
            confirmButton = {
                TextButton(onClick = { showDirectOnly = false }) { Text("OK") }
            },
        )
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        when (val res = readPickedDocument(context, uri, MAX_CHAT_FILE_BYTES)) {
            is PickedFileResult.Error -> filePickError = res.reason
            is PickedFileResult.Ok -> {
                if (!isAllowedChatFile(res.name, res.data)) {
                    filePickError = chatFileRejectReason(res.name, res.data)
                        ?: "Nur Textdateien (max. 10 kB) sind im Chat erlaubt"
                } else if (isRadio) {
                    pendingRadioFile = res
                } else {
                    onSendFile(res.name, res.data)
                }
            }
        }
    }

    val saveDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val file = pendingSaveFile
        pendingSaveFile = null
        if (uri == null || file == null) return@rememberLauncherForActivityResult
        val bytes = onReadSharedFile(file.storedName)
        val ok = bytes != null && saveBytesToUri(context, uri, bytes)
        Toast.makeText(
            context,
            if (ok) "Gespeichert: ${file.name}" else "Speichern fehlgeschlagen",
            Toast.LENGTH_SHORT,
        ).show()
    }

    filePickError?.let { err ->
        AlertDialog(
            onDismissRequest = { filePickError = null },
            title = { Text("Datei nicht auswählbar") },
            text = { Text(err) },
            confirmButton = {
                TextButton(onClick = { filePickError = null }) { Text("OK") }
            },
        )
    }

    pendingRadioFile?.let { picked ->
        AlertDialog(
            onDismissRequest = { pendingRadioFile = null },
            title = { Text("Datei über Funk senden?") },
            text = {
                Text(
                    "Datei: ${picked.name} (${formatBytes(picked.data.size)})\n" +
                        "Geschätzte Dauer bei 2400 Baud (ca. 100 Byte/s): " +
                        "${estimateRadioDuration(picked.data.size)}.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRadioFile = null
                        onSendFile(picked.name, picked.data)
                    },
                ) { Text("Senden") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRadioFile = null }) { Text("Abbrechen") }
            },
        )
    }

    val listState = rememberLazyListState()
    // Auch beim Oeffnen der Tastatur ans Ende, sonst verdeckt sie die letzten Zeilen
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(messages.size, keyboardOpen) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
                border = BorderStroke(1.5.dp, HudAccent),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = HudAccentSoft,
                    contentColor = HudAccent,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_back),
                    contentDescription = "Zurück",
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = peer,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = peerStateLabel(state),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state == PeerState.CONNECTED) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (state == PeerState.DISCONNECTED) {
                OutlinedButton(
                    onClick = onConnect,
                    enabled = hasCallsign,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text("Chat verbinden", maxLines = 1, softWrap = false)
                }
            } else {
                Button(
                    onClick = onDisconnect,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HudAlert,
                        contentColor = HudAccentText,
                    ),
                ) {
                    Text(
                        "Chat trennen",
                        maxLines = 1,
                        softWrap = false,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(messages) { msg ->
                val file = msg.file
                if (file != null) {
                    val voiceBytes = remember(file.storedName, file.state) {
                        if (file.state == FileTransferState.DONE &&
                            file.storedName.isNotBlank() &&
                            Codec2Audio.isVoiceFileName(file.name)
                        ) {
                            onReadSharedFile(file.storedName)
                        } else {
                            null
                        }
                    }
                    val voiceDuration = remember(voiceBytes, file.name) {
                        if (voiceBytes != null && Codec2Audio.isChatVoice(file.name, voiceBytes)) {
                            Codec2Audio.durationSec(voiceBytes)
                        } else {
                            -1.0
                        }
                    }
                    if (voiceBytes != null && voiceDuration > 0.0) {
                        VoiceMessageBubble(
                            sender = if (msg.outgoing) "Ich" else msg.peer,
                            timeMs = msg.timeMs,
                            outgoing = msg.outgoing,
                            durationSec = voiceDuration,
                            playing = playingTransferId == file.transferId,
                            onTogglePlay = { toggleVoicePlayback(file.transferId, voiceBytes) },
                            onSaveAs = {
                                pendingSaveFile = file
                                saveDocLauncher.launch(file.name)
                            },
                            onShare = {
                                if (!shareBytes(context, file.name, storedName = file.storedName)) {
                                    Toast.makeText(context, "Teilen nicht möglich", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    } else {
                        FileTransferBubble(
                            sender = if (msg.outgoing) "Ich" else msg.peer,
                            file = file,
                            timeMs = msg.timeMs,
                            outgoing = msg.outgoing,
                            onCancel = { onCancelFile(file.transferId) },
                            onSaveAs = {
                                pendingSaveFile = file
                                saveDocLauncher.launch(file.name)
                            },
                            onShare = {
                                if (!shareBytes(context, file.name, storedName = file.storedName)) {
                                    Toast.makeText(context, "Teilen nicht möglich", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                } else {
                    MessageBubble(
                        sender = if (msg.outgoing) "Ich" else msg.peer,
                        text = msg.text,
                        timeMs = msg.timeMs,
                        outgoing = msg.outgoing,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (typing) {
            Text(
                text = "✎ schreibt …",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        if (encodingVoice) {
            Text(
                text = "Sprachnachricht wird kodiert …",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        if (recorder != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Aufnahme läuft …",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = HudText,
                        )
                        Text(
                            text = "Noch ${fmtVoiceOne(recStatus.remainingSec)} s",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = {
                            (recStatus.samples.toFloat() / recStatus.maxSamples.coerceAtLeast(1).toFloat())
                                .coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                recorder?.cancel()
                                recorder = null
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Abbrechen")
                        }
                        Button(
                            onClick = { recorder?.stop() },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Senden")
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    placeholder = { Text("Nachricht") },
                    singleLine = false,
                    minLines = 1,
                    maxLines = 5,
                    modifier = Modifier.weight(1f),
                )
                OutlinedIconButton(
                    onClick = {
                        if (relay) showDirectOnly = true else openDocLauncher.launch(arrayOf("*/*"))
                    },
                    enabled = hasCallsign && !encodingVoice,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_attach),
                        contentDescription = "Datei senden",
                        modifier = Modifier.size(22.dp),
                    )
                }
                if (input.isNotBlank()) {
                    Button(
                        onClick = onSend,
                        enabled = hasCallsign && !encodingVoice,
                        modifier = Modifier.size(48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_send),
                            contentDescription = "Senden",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            if (relay) {
                                showDirectOnly = true
                            } else {
                                val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    startVoiceRecording()
                                } else {
                                    recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        enabled = hasCallsign && !encodingVoice,
                        modifier = Modifier.size(48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mic),
                            contentDescription = "Sprachnachricht aufnehmen",
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceMessageBubble(
    sender: String,
    timeMs: Long,
    outgoing: Boolean,
    durationSec: Double,
    playing: Boolean,
    onTogglePlay: () -> Unit,
    onSaveAs: () -> Unit,
    onShare: () -> Unit,
) {
    val alignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart
    val containerColor = if (outgoing) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = alignment,
    ) {
        Surface(
            color = containerColor,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .heightIn(min = 48.dp)
                .clickable(onClick = onTogglePlay),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "$sender • ${formatTime(timeMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (playing) "■" else "▶",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Sprachnachricht · ${formatVoiceSeconds(durationSec)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = HudText,
                    )
                }
                if (!outgoing) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onSaveAs,
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text("Speichern unter", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onShare,
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text("Teilen")
                        }
                    }
                }
            }
        }
    }
}

private fun fmtVoiceOne(value: Double): String = String.format(Locale.GERMANY, "%.1f", value)

private fun formatVoiceSeconds(sec: Double): String = if (sec <= 0.0) "0,0 s" else "${fmtVoiceOne(sec)} s"

@Composable
private fun FileTransferBubble(
    sender: String,
    file: ChatFileInfo,
    timeMs: Long,
    outgoing: Boolean,
    onCancel: () -> Unit,
    onSaveAs: () -> Unit,
    onShare: () -> Unit,
) {
    val alignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart
    val containerColor = if (outgoing) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = alignment,
    ) {
        Surface(
            color = containerColor,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "$sender • ${formatTime(timeMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${file.name} (${formatBytes(file.size)})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = HudText,
                )
                if (file.state == FileTransferState.TRANSFERRING) {
                    val progress = if (file.total > 0) {
                        (file.transferred.toFloat() / file.total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "${file.transferred} / ${file.total} B",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (file.detail.isNotBlank()) {
                    Text(
                        text = file.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (file.state == FileTransferState.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (file.state == FileTransferState.TRANSFERRING) {
                    OutlinedButton(onClick = onCancel) {
                        Text("Abbrechen")
                    }
                } else if (!outgoing && file.state == FileTransferState.DONE && file.storedName.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onSaveAs) {
                            Text("Speichern unter")
                        }
                        OutlinedButton(onClick = onShare) {
                            Text("Teilen")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BroadcastView(
    broadcasts: List<BroadcastMessage>,
    status: String,
    input: String,
    hasCallsign: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(broadcasts.size, broadcasts.lastOrNull()?.timeMs) {
        if (broadcasts.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = status.ifBlank { "Rundrufe der letzten 24 h nachholen" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            OutlinedButton(onClick = onSync, enabled = hasCallsign, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Nachholen")
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(
            state = listState,
            reverseLayout = true,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(broadcasts.asReversed()) { msg ->
                MessageBubble(
                    sender = if (msg.synced) "↺ ${msg.from}" else msg.from,
                    text = msg.text,
                    timeMs = msg.timeMs,
                    outgoing = msg.outgoing,
                    stationKey = msg.from,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = { Text("Rundruf") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onSend,
                enabled = hasCallsign && input.isNotBlank(),
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_send),
                    contentDescription = "Rundruf senden",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ConversView(
    state: ConversUiState,
    hasCallsign: Boolean,
    linkReady: Boolean,
    onStart: (String, String) -> Unit,
    onStartRoom: () -> Unit,
    onCancelRequest: () -> Unit,
    onSend: (String) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Liste ist umgekehrt (neueste Zeile unten): Position 0 ist das Ende.
    LaunchedEffect(state.lines.size, state.lines.lastOrNull()?.timeMs, keyboardOpen) {
        if (state.lines.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(0) }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (state.active) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.roomMode) "Convers Kanal ${state.channel} (${state.peer})"
                        else "Convers ${state.channel}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (state.roomMode) {
                        Text(
                            text = "Ping-Pong-Kanal ${state.channel} · Gegenstelle ${state.peer}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!state.roomMode && state.topic.isNotBlank()) {
                        Text(
                            text = "Thema: ${state.topic}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!state.roomMode && state.members.isNotEmpty()) {
                        Text(
                            text = "Mitglieder: ${state.members.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(onClick = onLeave, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Verlassen")
                }
            }
            if (state.status.isNotBlank()) {
                Text(
                    text = state.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(state.lines.asReversed()) { line -> ConversLineRow(line) }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(if (state.roomMode) "Nachricht (/join 262, /who, /help)" else "Nachricht (/help)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        onSend(input)
                        input = ""
                    },
                    enabled = input.isNotBlank(),
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_send),
                        contentDescription = "Senden",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        } else {
            val pending = state.pendingInvite
            if (pending != null && pending.outgoing) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Warte auf Zustimmung von ${pending.peer} für ${pending.channel} …",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = onCancelRequest, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Abbrechen")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            } else if (pending == null) {
                Text(
                    text = "Convers verbindet sich über DL4QB-2 direkt zum Convers-Raum " +
                        "und meldet sich im Ping-Pong-Kanal 262 an (wie in der Weboberfläche am PC).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (!linkReady) {
                    Text(
                        text = "Zuerst die Schnittstelle verbinden (HAMNET oder Funk), danach startet Convers automatisch.",
                        style = MaterialTheme.typography.bodySmall,
                        color = GnosTheme.colors.warn,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Button(
                    onClick = onStartRoom,
                    enabled = hasCallsign && linkReady && !state.connecting,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (state.connecting) "Verbinde mit Convers 262 …" else "Convers verbinden (Kanal 262)")
                }
            }
            if (state.status.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = state.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.lines.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Text(
                    text = "Zuletzt ${state.channel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.lines.asReversed()) { line -> ConversLineRow(line) }
                }
            }
        }
    }
}

@Composable
private fun ConversLineRow(line: ConversLine) {
    when (line.kind) {
        ConversLineKind.INFO -> LinkedText(
            text = line.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
        ConversLineKind.ACTION -> {
            // Aktionen wie Rundruf-Nachrichten mit Absenderfarbe und Farbkante
            val station = if (line.outgoing) null else stationColor(line.nick)
            val alignment = if (line.outgoing) Alignment.CenterEnd else Alignment.CenterStart
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = alignment) {
                Surface(
                    color = when {
                        line.outgoing -> MaterialTheme.colorScheme.primaryContainer
                        station != null -> station.bg
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.widthIn(max = 320.dp),
                ) {
                    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                        if (station != null) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(station.border),
                            )
                        }
                        LinkedText(
                            text = line.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = station?.fg ?: MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
        else -> MessageBubble(
            sender = if (line.outgoing) "Ich" else line.nick,
            text = line.text,
            timeMs = line.timeMs,
            outgoing = line.outgoing,
            stationKey = line.nick,
        )
    }
}

@Composable
private fun MessageBubble(
    sender: String,
    text: String,
    timeMs: Long,
    outgoing: Boolean,
    stationKey: String? = null,
) {
    val alignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart
    val station = if (outgoing) null else stationColor(stationKey)
    val containerColor = when {
        outgoing -> MaterialTheme.colorScheme.primaryContainer
        station != null -> station.bg
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val headStyle = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = alignment,
    ) {
        Surface(
            color = containerColor,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                if (station != null) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(station.border),
                    )
                }
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    color = station?.fg ?: muted,
                                    fontWeight = if (station != null) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                            ) { append(sender) }
                            withStyle(SpanStyle(color = muted)) { append(" • ${formatTime(timeMs)}") }
                        },
                        style = headStyle,
                    )
                    LinkedText(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = HudText,
                    )
                }
            }
        }
    }
}
