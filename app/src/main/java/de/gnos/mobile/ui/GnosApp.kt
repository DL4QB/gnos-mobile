package de.gnos.mobile.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.gnos.mobile.core.AppLog
import de.gnos.mobile.core.AprsFormat
import de.gnos.mobile.core.GnosCore
import de.gnos.mobile.core.InterfaceType
import de.gnos.mobile.core.MailState
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.update.UpdatePhase
import de.gnos.mobile.update.UpdateUiState
import de.gnos.mobile.update.Updater

@Composable
fun GnosApp(
    core: GnosCore,
    onRequestConnect: () -> Unit,
    onExit: () -> Unit = {},
) {
    val settings by core.settings.collectAsState()
    val linkState by core.link.collectAsState()
    val rxLevel by core.rxLevel.collectAsState()
    val monitor by core.monitor.collectAsState()
    val conversations by core.conversations.collectAsState()
    val messages by core.messages.collectAsState()
    val typingPeers by core.typingPeers.collectAsState()
    val broadcasts by core.broadcasts.collectAsState()
    val broadcastStatus by core.broadcastStatus.collectAsState()
    val meshComEntries by core.meshComEntries.collectAsState()
    val meshComStatus by core.meshComStatus.collectAsState()
    val convers by core.convers.collectAsState()
    val media by core.media.collectAsState()
    val mails by core.mails.collectAsState()
    val mailStatus by core.mailStatus.collectAsState()
    val mheard by core.mheard.collectAsState()
    val aprsStatus by core.aprsStatus.collectAsState()
    val meshGraph by core.meshRouteGraph.collectAsState()
    val updateState by Updater.state.collectAsState()
    val context = LocalContext.current

    var mainTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Postfach, 1 = Chat/Rundruf, 2 = MHeard, 3 = Media
    var showMeshRoute by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(settings.callsign.isBlank()) }
    var monitorExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingChatPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMailTo by rememberSaveable { mutableStateOf<String?>(null) }
    var showDisconnectUpdateDialog by rememberSaveable { mutableStateOf(false) }
    var showMoreSheet by rememberSaveable { mutableStateOf(false) }
    // Detail-/Compose-Ansicht aktiv: untere Navigation und Monitor einklappen
    var inDetailView by remember { mutableStateOf(false) }
    // Laufende Medienaufnahme/-verarbeitung schuetzen vor Tabwechsel
    var mediaBusy by remember { mutableStateOf(false) }
    // Bitmaske der hervorzuhebenden Tabs: 0 Postfach, 1 Chat, 2 MHeard, 3 Media
    var alertMask by rememberSaveable { mutableIntStateOf(0) }
    val tabStateHolder = rememberSaveableStateHolder()
    val fetchLocation = rememberLocationFetcher()

    fun openOwnPosition() {
        Toast.makeText(context, "Standort wird ermittelt …", Toast.LENGTH_SHORT).show()
        fetchLocation { result ->
            when (result) {
                is LocationResult.Found -> {
                    val url = AprsFormat.aprsFiUrl(result.position.latitude, result.position.longitude)
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "Kein Browser verfuegbar.", Toast.LENGTH_SHORT).show()
                    }
                }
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
    }

    fun clearAlert(tab: Int) {
        alertMask = alertMask and (1 shl tab).inv()
    }

    fun selectTab(tab: Int) {
        if (mediaBusy) return
        showMoreSheet = false
        showSettings = false
        showMeshRoute = false
        monitorExpanded = false
        inDetailView = false
        clearAlert(tab)
        mainTab = tab
    }

    LaunchedEffect(mainTab) {
        clearAlert(mainTab)
    }

    // Neue Ereignisse je Tab erkennen (Anfangsbestand ist bereits gesehen)
    val mailKeys = mails.filter { !it.read && it.state == MailState.RECEIVED }.map { it.id }.toSet()
    val seenMailKeys = remember { mutableStateOf(mailKeys) }
    LaunchedEffect(mailKeys, mainTab) {
        val added = mailKeys - seenMailKeys.value
        seenMailKeys.value = mailKeys
        if (added.isNotEmpty() && mainTab != 0) alertMask = alertMask or (1 shl 0)
    }

    val chatKeys = (
        messages.filter { !it.outgoing }.map { "m|${it.peer}|${it.timeMs}|${it.text}" } +
            broadcasts.filter { !it.outgoing }.map { "b|${it.from}|${it.timeMs}|${it.text}" } +
            listOfNotNull(
                convers.pendingInvite?.takeIf { !it.outgoing }?.let { "i|${it.id}" },
            )
    ).toSet()
    val seenChatKeys = remember { mutableStateOf(chatKeys) }
    LaunchedEffect(chatKeys, mainTab) {
        val added = chatKeys - seenChatKeys.value
        seenChatKeys.value = chatKeys
        if (added.isNotEmpty() && mainTab != 1) alertMask = alertMask or (1 shl 1)
    }

    val mheardKeys = mheard.map { "${it.call}|${it.medium}" }.toSet()
    val seenMheardKeys = remember { mutableStateOf(mheardKeys) }
    LaunchedEffect(mheardKeys, mainTab) {
        val added = mheardKeys - seenMheardKeys.value
        seenMheardKeys.value = mheardKeys
        if (added.isNotEmpty() && mainTab != 2) alertMask = alertMask or (1 shl 2)
    }

    val mediaKeys = media.items.filter { !it.info.outgoing }.map { it.info.id }.toSet()
    val seenMediaKeys = remember { mutableStateOf(mediaKeys) }
    LaunchedEffect(mediaKeys, mainTab) {
        val added = mediaKeys - seenMediaKeys.value
        seenMediaKeys.value = mediaKeys
        if (added.isNotEmpty() && mainTab != 3) alertMask = alertMask or (1 shl 3)
    }

    fun onUpdateClick() {
        val info = updateState.available ?: return
        AppLog.info(
            "UpdateUI",
            "Aktualisieren geklickt: Version ${info.versionName} (${info.versionCode}), Link=$linkState",
        )
        if (linkState !is LinkState.Closed) {
            showDisconnectUpdateDialog = true
        } else {
            Updater.startUpdate(context, core, info)
        }
    }

    // Bei offener Tastatur wird der Platz knapp: Umschalter und Monitorzeile ausblenden,
    // sonst werden Verlauf und Eingabefeld zusammengedrueckt.
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Querformat/kurze Fenster: eingeklappte Monitorleiste nur als Kopfzeile
    val compactChrome = LocalConfiguration.current.screenHeightDp < 480

    GnosHudTheme {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .hudBackground(),
            color = Color.Transparent,
            contentColor = HudText,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding(),
            ) {
                HeaderBar(
                    settings = settings,
                    linkState = linkState,
                    onConnect = onRequestConnect,
                    connectBlocked = updateState.blocksConnection,
                    onDisconnect = {
                        AppLog.info("UI", "Trennen geklickt")
                        core.disconnectLink()
                    },
                )

                UpdateBanner(
                    state = updateState,
                    onUpdate = { onUpdateClick() },
                    onBrowser = { Updater.openBrowserDownload(context, it) },
                    onDismiss = { Updater.dismissBanner() },
                )

                if (monitorExpanded) {
                    MonitorBar(
                        entries = monitor,
                        expanded = true,
                        onToggleExpand = { monitorExpanded = false },
                        modifier = Modifier.weight(1f),
                    )
                } else if (showMeshRoute) {
                    MeshRouteScreen(
                        graph = meshGraph,
                        onBack = { showMeshRoute = false },
                        modifier = Modifier.weight(1f),
                    )
                } else if (showSettings) {
                    SettingsScreen(
                        currentSettings = settings,
                        rxLevel = rxLevel,
                        onPreviewRxLevel = { core.previewRxLevel(it) },
                        onSave = { core.saveSettings(it) },
                        onClose = { showSettings = false },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        tabStateHolder.SaveableStateProvider(mainTab) {
                            when (mainTab) {
                                0 -> MailboxScreen(
                                    settings = settings,
                                    mails = mails,
                                    mailStatus = mailStatus,
                                    onFetchMail = { core.fetchMail() },
                                    onMarkRead = {
                                        core.markMailRead(it)
                                        clearAlert(0)
                                    },
                                    onDeleteMail = { core.deleteMail(it) },
                                    onSendMail = { to, subject, body -> core.sendMail(to, subject, body) },
                                    onResendMail = { core.resendMail(it) },
                                    pendingMailTo = pendingMailTo,
                                    onPendingMailToHandled = { pendingMailTo = null },
                                    onDetailViewChange = { inDetailView = it },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                1 -> ChatScreen(
                                    settings = settings,
                                    conversations = conversations,
                                    messages = messages,
                                    typingPeers = typingPeers,
                                    broadcasts = broadcasts,
                                    broadcastStatus = broadcastStatus,
                                    convers = convers,
                                    linkReady = linkState is LinkState.Ready,
                                    aprsStatus = aprsStatus,
                                    onSendAprsPosition = { alsoBroadcast, position ->
                                        core.sendAprsPosition(alsoBroadcast, position)
                                    },
                                    onOpenChat = { peer, via -> core.openChat(peer, via) },
                                    onCloseChat = { core.closeChat(it) },
                                    onSendChat = { peer, text -> core.sendChat(peer, text) },
                                    onChatTyping = { peer -> core.notifyChatTyping(peer) },
                                    onSendChatFile = { peer, name, data -> core.sendChatFile(peer, name, data) },
                                    onCancelChatFile = { core.cancelChatFile(it) },
                                    onReadSharedFile = { core.readSharedFile(it) },
                                    onSendBroadcast = { text -> core.sendBroadcast(text) },
                                    onSyncBroadcasts = { core.syncBroadcasts() },
                                    onStartConvers = { peer, channel -> core.startConvers(peer, channel) },
                                    onAcceptConversInvite = { core.acceptConversInvite() },
                                    onDeclineConversInvite = { core.declineConversInvite() },
                                    onCancelConversRequest = { core.cancelConversRequest() },
                                    onSendConvers = { core.sendConvers(it) },
                                    onLeaveConvers = { core.leaveConvers() },
                                    onStartConversRoom = { core.startConversRoom() },
                                    pendingPeer = pendingChatPeer,
                                    onPendingPeerHandled = { pendingChatPeer = null },
                                    onDetailViewChange = { inDetailView = it },
                                    meshComEntries = meshComEntries,
                                    meshComStatus = meshComStatus,
                                    onSyncMeshCom = { core.syncMeshCom() },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                2 -> MHeardScreen(
                                    entries = mheard,
                                    onOpenChat = { peer ->
                                        // Chat aus MHeard sofort verbinden (ohne festen Digipeater-Weg)
                                        core.openChat(peer, "")
                                        pendingChatPeer = peer
                                        clearAlert(2)
                                        clearAlert(1)
                                        inDetailView = false
                                        mainTab = 1
                                    },
                                    onComposeMail = { baseCall ->
                                        pendingMailTo = baseCall
                                        clearAlert(2)
                                        clearAlert(0)
                                        inDetailView = false
                                        mainTab = 0
                                    },
                                    onClear = { core.clearMHeard() },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                else -> MediaScreen(
                                    media = media,
                                    hasCallsign = settings.callsign.isNotBlank(),
                                    isHamnet = settings.interfaceType == InterfaceType.HAMNET,
                                    linkReady = linkState is LinkState.Ready,
                                    ownCallsign = settings.callsign,
                                    onFetch = { core.fetchLastMedia() },
                                    onUpload = { bytes, mime, text, thumbBytes, thumbMime, durationSec ->
                                        core.uploadMedia(bytes, mime, text, thumbBytes, thumbMime, durationSec)
                                    },
                                    onDelete = { core.deleteMedia(it) },
                                    onBusyChange = { mediaBusy = it },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }

                    if (!keyboardOpen && !inDetailView) {
                        MonitorBar(
                            entries = monitor,
                            expanded = false,
                            enabled = !mediaBusy,
                            compact = compactChrome,
                            onToggleExpand = { monitorExpanded = true },
                        )
                    }
                }

                if (!keyboardOpen && !showSettings && !showMeshRoute && !inDetailView) {
                    HudBottomNavigation(
                        selectedTab = mainTab,
                        alertMask = alertMask,
                        enabled = !mediaBusy,
                        onSelectTab = { selectTab(it) },
                        onMore = { showMoreSheet = true },
                    )
                }
            }
        }

        if (showMoreSheet) {
            HudMoreSheet(
                onDismiss = { showMoreSheet = false },
                onOpenSettings = {
                    showMoreSheet = false
                    monitorExpanded = false
                    inDetailView = false
                    showMeshRoute = false
                    showSettings = true
                },
                onOpenMeshRoute = {
                    showMoreSheet = false
                    monitorExpanded = false
                    inDetailView = false
                    showSettings = false
                    showMeshRoute = true
                },
                onOpenOwnPosition = {
                    showMoreSheet = false
                    openOwnPosition()
                },
                onExit = {
                    showMoreSheet = false
                    AppLog.info("UI", "Beenden geklickt")
                    onExit()
                },
            )
        }
    // Dialoge gehoeren mit ins App-Design
    if (showDisconnectUpdateDialog) {
        AlertDialog(
            onDismissRequest = { showDisconnectUpdateDialog = false },
            text = { Text("Zum Aktualisieren wird die Verbindung getrennt.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDisconnectUpdateDialog = false
                        val info = updateState.available
                        if (info != null) {
                            Updater.startUpdate(context, core, info)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = UpdateActionRed,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Aktualisieren", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectUpdateDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Abbrechen")
                }
            },
        )
    }
    }
}

// Kraeftiges Rot fuer den Aktualisieren-Knopf, damit ein erkanntes Update sofort auffaellt.
private val UpdateActionRed = Color(0xFFD32F2F)

@Composable
private fun UpdateBanner(
    state: UpdateUiState,
    onUpdate: () -> Unit,
    onBrowser: (de.gnos.mobile.core.UpdateInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    if (state.bannerDismissed) return
    val info = state.available
    val error = state.bannerError
    val phase = state.phase
    val context = LocalContext.current

    val show = info != null || phase != UpdatePhase.IDLE || error != null
    if (!show) return

    val hasError = error != null && phase == UpdatePhase.IDLE
    val bgColor = if (hasError) GnosTheme.colors.errBg else MaterialTheme.colorScheme.primaryContainer
    val textColor = if (hasError) GnosTheme.colors.err else MaterialTheme.colorScheme.onPrimaryContainer

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = bgColor,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val message = when {
                    phase == UpdatePhase.NEEDS_PERMISSION ->
                        "Bitte erlauben Sie gnos mobile, Updates zu installieren."
                    phase == UpdatePhase.NEEDS_DELETE_PERMISSION ->
                        "Bitte erlauben Sie gnos mobile, alte Update-Dateien zu löschen."
                    phase == UpdatePhase.CLEANING -> "Alte Update-Dateien werden gelöscht …"
                    phase == UpdatePhase.DISCONNECTING -> "Trenne Verbindung …"
                    phase == UpdatePhase.DOWNLOADING -> {
                        val percent = state.downloadPercent
                        if (percent != null) "Lade Update herunter … $percent %" else "Lade Update herunter …"
                    }
                    phase == UpdatePhase.INSTALLING ->
                        "Android installiert … das kann bis zu zwei Minuten dauern."
                    phase == UpdatePhase.BROWSER_OPENED && info != null ->
                        "Download von ${Updater.apkFileName(info)} im Browser gestartet. Tippen Sie auf die Datei → Paketinstallation → Aktualisieren."
                    hasError -> error ?: ""
                    info != null -> "Neue Version ${info.versionName} ist da"
                    else -> ""
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (phase) {
                        UpdatePhase.NEEDS_PERMISSION -> {
                            Button(onClick = { Updater.openInstallPermissionSettings(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Erlauben")
                            }
                        }
                        UpdatePhase.NEEDS_DELETE_PERMISSION -> {
                            Button(onClick = { Updater.openAllFilesAccessSettings(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Erlauben")
                            }
                        }
                        UpdatePhase.CLEANING,
                        UpdatePhase.DISCONNECTING,
                        UpdatePhase.DOWNLOADING,
                        UpdatePhase.INSTALLING -> {
                            TextButton(onClick = { Updater.cancelUpdate(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Abbrechen")
                            }
                        }
                        else -> {
                            if (info != null) {
                                // Update erkannt: Hauptknopf rot und deutlich hervorgehoben
                                Button(
                                    onClick = onUpdate,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = UpdateActionRed,
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        text = when {
                                            error != null -> "Erneut versuchen"
                                            phase == UpdatePhase.BROWSER_OPENED -> "Nochmal laden"
                                            else -> "Aktualisieren"
                                        },
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (hasError) {
                                    TextButton(onClick = { onBrowser(info) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text("Browser")
                                    }
                                }
                            }
                            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Später")
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
