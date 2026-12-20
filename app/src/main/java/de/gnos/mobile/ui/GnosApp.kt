package de.gnos.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.gnos.mobile.core.GnosCore

@Composable
fun GnosApp(
    core: GnosCore,
    onRequestConnect: () -> Unit,
) {
    val settings by core.settings.collectAsState()
    val linkState by core.link.collectAsState()
    val monitor by core.monitor.collectAsState()
    val conversations by core.conversations.collectAsState()
    val messages by core.messages.collectAsState()
    val broadcasts by core.broadcasts.collectAsState()
    val mails by core.mails.collectAsState()
    val mailStatus by core.mailStatus.collectAsState()
    val mheard by core.mheard.collectAsState()

    var mainTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Postfach, 1 = Chat/Rundruf, 2 = MHeard
    var showSettings by rememberSaveable { mutableStateOf(settings.callsign.isBlank()) }
    var monitorExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingChatPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMailTo by rememberSaveable { mutableStateOf<String?>(null) }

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
                    onDisconnect = { core.disconnectLink() },
                    onOpenSettings = {
                        monitorExpanded = false
                        showSettings = true
                    },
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
                                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                                ) {
                                    Text("Postfach")
                                }
                                SegmentedButton(
                                    selected = mainTab == 1,
                                    onClick = { mainTab = 1 },
                                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                                ) {
                                    Text("Chat/Rundruf")
                                }
                                SegmentedButton(
                                    selected = mainTab == 2,
                                    onClick = { mainTab = 2 },
                                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                                ) {
                                    Text("MHeard")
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
                                onOpenChat = { peer, via -> core.openChat(peer, via) },
                                onCloseChat = { core.closeChat(it) },
                                onSendChat = { peer, text -> core.sendChat(peer, text) },
                                onSendChatFile = { peer, name, data -> core.sendChatFile(peer, name, data) },
                                onCancelChatFile = { core.cancelChatFile(it) },
                                onReadSharedFile = { core.readSharedFile(it) },
                                onSendBroadcast = { text -> core.sendBroadcast(text) },
                                pendingPeer = pendingChatPeer,
                                onPendingPeerHandled = { pendingChatPeer = null },
                                modifier = Modifier.weight(1f),
                            )
                            else -> MHeardScreen(
                                entries = mheard,
                                onOpenChat = { peer ->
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
    }
}
