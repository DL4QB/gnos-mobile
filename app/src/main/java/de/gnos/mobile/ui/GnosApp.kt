package de.gnos.mobile.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import de.gnos.mobile.core.GnosCore
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.update.UpdateUiState
import de.gnos.mobile.update.Updater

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
    val updateState by Updater.state.collectAsState()
    val context = LocalContext.current

    var mainTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Postfach, 1 = Chat/Rundruf, 2 = MHeard
    var showSettings by rememberSaveable { mutableStateOf(settings.callsign.isBlank()) }
    var monitorExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingChatPeer by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMailTo by rememberSaveable { mutableStateOf<String?>(null) }
    var showInstallPermissionDialog by rememberSaveable { mutableStateOf(false) }
    var showDisconnectUpdateDialog by rememberSaveable { mutableStateOf(false) }
    var showPlayProtectHelp by rememberSaveable { mutableStateOf(false) }

    fun proceedWithUpdate() {
        val info = updateState.available ?: return
        if (linkState !is LinkState.Closed) {
            showDisconnectUpdateDialog = true
        } else {
            Updater.startUpdate(context, core, info)
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (context.packageManager.canRequestPackageInstalls()) {
            proceedWithUpdate()
        }
    }

    fun onUpdateClick() {
        val offered = updateState.available ?: return
        if (updateState.manualDownloadOffered) {
            if (core.link.value !is LinkState.Closed) {
                Toast.makeText(context, "Bitte zuerst die Schnittstelle trennen.", Toast.LENGTH_SHORT).show()
                return
            }
            showPlayProtectHelp = true
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            showInstallPermissionDialog = true
        } else {
            proceedWithUpdate()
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
                    onDisconnect = { core.disconnectLink() },
                    onOpenSettings = {
                        monitorExpanded = false
                        showSettings = true
                    },
                )

                UpdateBanner(
                    state = updateState,
                    onUpdate = { onUpdateClick() },
                    onDismiss = { Updater.dismissBanner() },
                    onCancel = { Updater.cancelPendingConfirmation(context) },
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

    // Dialoge gehoeren mit ins App-Design
    if (showInstallPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showInstallPermissionDialog = false },
            text = {
                Text(
                    "Damit gnos mobile sich selbst aktualisieren darf, schalten Sie im nächsten Fenster den Schalter ein und gehen Sie dann zurück."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showInstallPermissionDialog = false
                        val intent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}"),
                        )
                        unknownSourcesLauncher.launch(intent)
                    }
                ) {
                    Text("Weiter")
                }
            },
            dismissButton = {
                TextButton(onClick = { showInstallPermissionDialog = false }) {
                    Text("Abbrechen")
                }
            },
        )
    }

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

    if (showPlayProtectHelp) {
        AlertDialog(
            onDismissRequest = { showPlayProtectHelp = false },
            title = { Text("Android-Installation hängt") },
            text = {
                Text(
                    "Der Android-Installationsdialog konnte auf diesem Gerät nicht geöffnet werden. Laden Sie die APK im Browser. " +
                        "Tippen Sie nach dem Download auf die Datei, wählen Sie „Paketinstallation“ und bestätigen Sie „Aktualisieren“. " +
                        "Play Protect kann eingeschaltet bleiben."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPlayProtectHelp = false
                        val info = updateState.available ?: return@Button
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.apkUrl(info))))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, "Kein Browser verfügbar.", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("APK im Browser laden")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPlayProtectHelp = false }) {
                    Text("Schließen")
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
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
) {
    if (state.bannerDismissed) return
    val info = state.available
    val percent = state.downloadingPercent
    val error = state.bannerError

    val show = info != null || percent != null || state.installing || error != null
    if (!show) return

    val bgColor = if (error != null) GnosTheme.colors.errBg else MaterialTheme.colorScheme.primaryContainer
    val textColor = if (error != null) GnosTheme.colors.err else MaterialTheme.colorScheme.onPrimaryContainer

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
                    error != null -> error
                    percent != null && info != null -> "Lade Version ${info.versionName} … $percent %"
                    state.installing && info != null -> "Installiere Version ${info.versionName} …"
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
                if (state.awaitingConfirmation) {
                    TextButton(onClick = onCancel) {
                        Text("Abbrechen")
                    }
                } else if (percent == null && !state.installing) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (info != null) {
                            Button(onClick = onUpdate) {
                                Text(if (state.manualDownloadOffered) "Installationshilfe" else "Aktualisieren")
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Später")
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
