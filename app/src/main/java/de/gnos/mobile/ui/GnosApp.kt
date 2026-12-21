package de.gnos.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.gnos.mobile.core.AppLog
import de.gnos.mobile.core.GnosCore
import de.gnos.mobile.core.InterfaceType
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
    val broadcasts by core.broadcasts.collectAsState()
    val broadcastStatus by core.broadcastStatus.collectAsState()
    val convers by core.convers.collectAsState()
    val media by core.media.collectAsState()
    val mails by core.mails.collectAsState()
    val mailStatus by core.mailStatus.collectAsState()
    val mheard by core.mheard.collectAsState()
    val updateState by Updater.state.collectAsState()
    val context = LocalContext.current

    var mainTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Postfach, 1 = Chat/Rundruf, 2 = MHeard, 3 = Media
    var showSettings by rememberSaveable { mutableStateOf(settings.callsign.isBlank()) }
    var monitorExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingChatPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMailTo by rememberSaveable { mutableStateOf<String?>(null) }
    var showDisconnectUpdateDialog by rememberSaveable { mutableStateOf(false) }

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

    GnosHudTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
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
                    onOpenSettings = {
                        monitorExpanded = false
                        showSettings = true
                    },
                    onExit = {
                        AppLog.info("UI", "Beenden geklickt")
                        onExit()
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
                } else {
                    if (showSettings) {
                        SettingsScreen(
                            currentSettings = settings,
                            rxLevel = rxLevel,
                            onPreviewRxLevel = { core.previewRxLevel(it) },
                            onSave = { core.saveSettings(it) },
                            onClose = { showSettings = false },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        if (!keyboardOpen) {
                            SingleChoiceSegmentedButtonRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                SegmentedButton(
                                    selected = mainTab == 0,
                                    onClick = { mainTab = 0 },
                                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 4),
                                ) {
                                    Text("Postfach")
                                }
                                SegmentedButton(
                                    selected = mainTab == 1,
                                    onClick = { mainTab = 1 },
                                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 4),
                                ) {
                                    Text("Chat")
                                }
                                SegmentedButton(
                                    selected = mainTab == 2,
                                    onClick = { mainTab = 2 },
                                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 4),
                                ) {
                                    Text("MHeard")
                                }
                                SegmentedButton(
                                    selected = mainTab == 3,
                                    onClick = { mainTab = 3 },
                                    shape = SegmentedButtonDefaults.itemShape(index = 3, count = 4),
                                ) {
                                    Text("Media")
                                }
                            }
                        }

                        when (mainTab) {
                            0 -> MailboxScreen(
                                settings = settings,
                                mails = mails,
                                mailStatus = mailStatus,
                                onFetchMail = { core.fetchMail() },
                                onMarkRead = { core.markMailRead(it) },
                                onDeleteMail = { core.deleteMail(it) },
                                onSendMail = { to, subject, body -> core.sendMail(to, subject, body) },
                                onResendMail = { core.resendMail(it) },
                                pendingMailTo = pendingMailTo,
                                onPendingMailToHandled = { pendingMailTo = null },
                                modifier = Modifier.weight(1f),
                            )
                            1 -> ChatScreen(
                                settings = settings,
                                conversations = conversations,
                                messages = messages,
                                broadcasts = broadcasts,
                                broadcastStatus = broadcastStatus,
                                convers = convers,
                                linkReady = linkState is LinkState.Ready,
                                onOpenChat = { peer, via -> core.openChat(peer, via) },
                                onCloseChat = { core.closeChat(it) },
                                onSendChat = { peer, text -> core.sendChat(peer, text) },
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
                                modifier = Modifier.weight(1f),
                            )
                            2 -> MHeardScreen(
                                entries = mheard,
                                onOpenChat = { peer ->
                                    // Chat aus MHeard sofort verbinden (ohne festen Digipeater-Weg)
                                    core.openChat(peer, "")
                                    pendingChatPeer = peer
                                    mainTab = 1
                                },
                                onComposeMail = { baseCall ->
                                    pendingMailTo = baseCall
                                    mainTab = 0
                                },
                                onClear = { core.clearMHeard() },
                                modifier = Modifier.weight(1f),
                            )
                            else -> MediaScreen(
                                media = media,
                                hasCallsign = settings.callsign.isNotBlank(),
                                isHamnet = settings.interfaceType == InterfaceType.HAMNET,
                                onFetch = { core.fetchLastMedia() },
                                onUpload = { bytes, mime, text -> core.uploadMedia(bytes, mime, text) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (!keyboardOpen) {
                        MonitorBar(
                            entries = monitor,
                            expanded = false,
                            onToggleExpand = { monitorExpanded = true },
                        )
                    }
                }
            }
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
                    }
                ) {
                    Text("Aktualisieren")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectUpdateDialog = false }) {
                    Text("Abbrechen")
                }
            },
        )
    }
    }
}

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
                            Button(onClick = { Updater.openInstallPermissionSettings(context) }) {
                                Text("Erlauben")
                            }
                        }
                        UpdatePhase.NEEDS_DELETE_PERMISSION -> {
                            Button(onClick = { Updater.openAllFilesAccessSettings(context) }) {
                                Text("Erlauben")
                            }
                        }
                        UpdatePhase.CLEANING,
                        UpdatePhase.DISCONNECTING,
                        UpdatePhase.DOWNLOADING,
                        UpdatePhase.INSTALLING -> {
                            TextButton(onClick = { Updater.cancelUpdate(context) }) {
                                Text("Abbrechen")
                            }
                        }
                        else -> {
                            if (info != null) {
                                Button(onClick = onUpdate) {
                                    Text(
                                        when {
                                            error != null -> "Erneut versuchen"
                                            phase == UpdatePhase.BROWSER_OPENED -> "Nochmal laden"
                                            else -> "Aktualisieren"
                                        }
                                    )
                                }
                                if (hasError) {
                                    TextButton(onClick = { onBrowser(info) }) {
                                        Text("Browser")
                                    }
                                }
                            }
                            TextButton(onClick = onDismiss) {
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
