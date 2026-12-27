package de.gnos.mobile.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.gnos.mobile.R
import de.gnos.mobile.core.AppSettings
import de.gnos.mobile.core.MailItem
import de.gnos.mobile.core.MailState
import de.gnos.mobile.core.isRadio
import de.gnos.mobile.protocol.gnos.Attachment
import de.gnos.mobile.protocol.gnos.MAX_ATTACHMENT
import de.gnos.mobile.protocol.gnos.attachmentFilename
import de.gnos.mobile.protocol.gnos.packAttachment
import de.gnos.mobile.protocol.gnos.unpackAttachment

// Anhang (max. 50 kB) ueber Konfigurationswechsel/Tabwechsel erhalten.
private val AttachmentSaver = listSaver<Attachment?, Any>(
    save = { att ->
        if (att == null) emptyList()
        else listOf(att.name, att.size, att.data)
    },
    restore = { saved ->
        if (saved.size < 3) null
        else Attachment(saved[0] as String, saved[1] as Int, saved[2] as ByteArray)
    },
)

@Composable
fun MailboxScreen(
    settings: AppSettings,
    mails: List<MailItem>,
    mailStatus: String,
    onFetchMail: () -> Unit,
    onMarkRead: (String) -> Unit,
    onDeleteMail: (String) -> Unit,
    onSendMail: (to: String, subject: String, body: String) -> Unit,
    onResendMail: (String) -> Unit,
    pendingMailTo: String? = null,
    onPendingMailToHandled: () -> Unit = {},
    onDetailViewChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var selectedMailId by rememberSaveable { mutableStateOf<String?>(null) }
    var composing by rememberSaveable { mutableStateOf(false) }
    var replying by rememberSaveable { mutableStateOf(false) }
    var forwarding by rememberSaveable { mutableStateOf(false) }
    var deleteConfirmId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSent by rememberSaveable { mutableStateOf(false) }

    var draftTo by rememberSaveable { mutableStateOf("") }
    var draftSubject by rememberSaveable { mutableStateOf("") }
    var draftBody by rememberSaveable { mutableStateOf("") }
    var draftAttachment by rememberSaveable(stateSaver = AttachmentSaver) {
        mutableStateOf<Attachment?>(null)
    }

    LaunchedEffect(composing, selectedMailId) {
        onDetailViewChange(composing || selectedMailId != null)
    }
    DisposableEffect(Unit) {
        onDispose { onDetailViewChange(false) }
    }

    fun resetDraft() {
        draftTo = ""
        draftSubject = ""
        draftBody = ""
        draftAttachment = null
        replying = false
        forwarding = false
    }

    LaunchedEffect(pendingMailTo) {
        if (pendingMailTo != null) {
            selectedMailId = null
            if (replying || forwarding) resetDraft()
            draftTo = pendingMailTo
            composing = true
            onPendingMailToHandled()
        }
    }

    if (deleteConfirmId != null) {
        val idToDelete = deleteConfirmId!!
        AlertDialog(
            onDismissRequest = { deleteConfirmId = null },
            title = { Text("Mail löschen?") },
            text = { Text("Möchtest du diese Mail wirklich löschen?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteMail(idToDelete)
                        if (selectedMailId == idToDelete) {
                            selectedMailId = null
                        }
                        deleteConfirmId = null
                    }
                ) {
                    Text("Löschen")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmId = null }) {
                    Text("Abbrechen")
                }
            },
        )
    }

    if (composing) {
        val cancelCompose = {
            if (replying || forwarding) resetDraft()
            composing = false
        }
        BackHandler(onBack = cancelCompose)
        MailComposeView(
            title = if (replying) "Antworten" else if (forwarding) "Weiterleiten" else "Neue Mail",
            hasCallsign = settings.callsign.isNotBlank(),
            isRadio = settings.interfaceType.isRadio(),
            to = draftTo,
            recipientPlaceholder = "Rufzeichen oder name@darc.de",
            subject = draftSubject,
            body = draftBody,
            attachment = draftAttachment,
            onToChange = { draftTo = it },
            onSubjectChange = { draftSubject = it },
            onBodyChange = { draftBody = it },
            onAttachmentChange = { draftAttachment = it },
            onCancel = cancelCompose,
            onSend = { packedBody ->
                onSendMail(draftTo, draftSubject, packedBody)
                resetDraft()
                composing = false
            },
            modifier = modifier,
        )
        return
    }

    val selectedMail = selectedMailId?.let { id -> mails.firstOrNull { it.id == id } }
    if (selectedMail != null) {
        BackHandler { selectedMailId = null }
        MailDetailView(
            mail = selectedMail,
            hasCallsign = settings.callsign.isNotBlank(),
            isRadio = settings.interfaceType.isRadio(),
            onBack = { selectedMailId = null },
            onReply = {
                draftTo = selectedMail.from.trim().uppercase()
                draftSubject = replySubject(selectedMail.subject)
                draftBody = replyBody(selectedMail)
                draftAttachment = null
                forwarding = false
                replying = true
                selectedMailId = null
                composing = true
            },
            onForward = {
                val (_, attachment) = unpackAttachment(selectedMail.body)
                draftTo = ""
                draftSubject = forwardSubject(selectedMail.subject)
                draftBody = forwardBody(selectedMail)
                draftAttachment = attachment
                replying = false
                forwarding = true
                selectedMailId = null
                composing = true
            },
            onResend = {
                onResendMail(selectedMail.id)
                selectedMailId = null
            },
            onDelete = { deleteConfirmId = selectedMail.id },
            modifier = modifier,
        )
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val buttonPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                OutlinedButton(
                    onClick = onFetchMail,
                    enabled = settings.callsign.isNotBlank(),
                    contentPadding = buttonPadding,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Abholen", maxLines = 1, softWrap = false)
                }
                if (!showSent) {
                    Button(
                        onClick = { showSent = false },
                        contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Eingang", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { showSent = true },
                        contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Gesendet", maxLines = 1, softWrap = false)
                    }
                } else {
                    OutlinedButton(
                        onClick = { showSent = false },
                        contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Eingang", maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = { showSent = true },
                        contentPadding = buttonPadding,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Gesendet", maxLines = 1, softWrap = false)
                    }
                }
            }
            if (showSent) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Gesendet (${mails.count { it.state == MailState.SENT }})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (mailStatus.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = mailStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            val visibleMails = (if (showSent) {
                mails.filter { it.state == MailState.SENT }
            } else {
                mails.filter { it.state != MailState.SENT }
            }).sortedByDescending { it.timeMs }
            if (visibleMails.isEmpty()) {
                Text(
                    text = if (showSent) "Keine gesendeten Mails." else "Keine Mails vorhanden.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visibleMails, key = { it.id }) { item ->
                        MailListItem(
                            mail = item,
                            onClick = {
                                if (!item.read) {
                                    onMarkRead(item.id)
                                }
                                selectedMailId = item.id
                            },
                        )
                    }
                }
            }
        }

        if (settings.callsign.isNotBlank()) {
            ExtendedFloatingActionButton(
                onClick = {
                    if (replying || forwarding) resetDraft()
                    composing = true
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp),
                containerColor = HudAccent,
                contentColor = HudAccentText,
                shape = RoundedCornerShape(18.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_compose),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Neue Mail", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MailListItem(
    mail: MailItem,
    onClick: () -> Unit,
) {
    // WhatsApp-aehnliche Listenzeile im HUD-Look: Avatar, Partner, Betreff, Zeit
    val unread = !mail.read && mail.state != MailState.SENT
    val shape = RoundedCornerShape(13.dp)
    val partner = (if (mail.state == MailState.RECEIVED) mail.from else mail.to)
        .ifBlank { if (mail.from.isNotBlank()) mail.from else mail.to }
    val station = stationColor(partner)
    val baseColor = if (unread) Color(0xCC0A2635) else HudCardGlass
    val tintColor = station?.bg?.copy(alpha = if (unread) 0.34f else 0.18f) ?: Color.Transparent
    val borderColor = station?.border?.copy(alpha = if (unread) 0.70f else 0.34f)
        ?: if (unread) HudAccentLine else HudBorder.copy(alpha = 0.85f)
    val weight = if (unread) FontWeight.Bold else FontWeight.SemiBold
    val initial = partner.trim().trimStart('-').take(1).uppercase().ifEmpty { "?" }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(baseColor)
            .background(tintColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(station?.bg?.copy(alpha = if (unread) 0.50f else 0.30f) ?: HudNavActive)
                .border(
                    1.dp,
                    station?.border?.copy(alpha = if (unread) 0.90f else 0.55f)
                        ?: if (unread) HudAccentLine else HudBorder,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = station?.fg ?: if (unread) HudAccent else HudNavText,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = partner,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = weight,
                    color = if (unread) Color(0xFFCFF3FF) else HudText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatDateTime(mail.timeMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = HudNavHead,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = mail.subject.ifBlank { "(kein Betreff)" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                color = HudText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (unread) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(HudAccent, CircleShape),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = mailStateLabel(mail),
                    style = MaterialTheme.typography.labelSmall,
                    color = HudMuted,
                )
            }
        }
    }
}

@Composable
private fun MailDetailView(
    mail: MailItem,
    hasCallsign: Boolean,
    isRadio: Boolean,
    onBack: () -> Unit,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onResend: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val (displayBody, attachment) = remember(mail.id, mail.body) { unpackAttachment(mail.body) }
    var confirmRadioResend by remember { mutableStateOf(false) }

    val saveAttachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val att = attachment ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = saveBytesToUri(context, uri, att.data)
        Toast.makeText(
            context,
            if (ok) "Gespeichert: ${att.name}" else "Speichern fehlgeschlagen",
            Toast.LENGTH_SHORT,
        ).show()
    }

    if (confirmRadioResend && attachment != null) {
        val mailBytes = mail.body.toByteArray(Charsets.UTF_8).size
        AlertDialog(
            onDismissRequest = { confirmRadioResend = false },
            title = { Text("Mail mit Anhang über Funk senden?") },
            text = {
                Text(
                    "Anhang: ${attachment.name} (${formatBytes(attachment.size)})\n" +
                        "Geschätzte Dauer bei 2400 Baud (ca. 100 Byte/s): " +
                        "${estimateRadioDuration(mailBytes)}.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRadioResend = false
                        onResend()
                    },
                ) { Text("Senden") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRadioResend = false }) { Text("Abbrechen") }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_back),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Zurück")
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Löschen")
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (mail.state == MailState.RECEIVED) {
                Button(
                    onClick = onReply,
                    enabled = hasCallsign && mail.from.isNotBlank(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text("Antworten", maxLines = 1, softWrap = false)
                }
            }
            if (mail.state == MailState.FAILED) {
                Button(
                    onClick = {
                        if (isRadio && attachment != null) {
                            confirmRadioResend = true
                        } else {
                            onResend()
                        }
                    },
                    enabled = hasCallsign,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text("Erneut senden", maxLines = 1, softWrap = false)
                }
            }
            OutlinedButton(
                onClick = onForward,
                enabled = hasCallsign,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text("Weiterleiten", maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = mail.subject,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Von: ${mail.from}   An: ${mail.to}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = "${formatDateTime(mail.timeMs)} • ${mailStateLabel(mail)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (attachment != null) {
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Anhang: ${attachment.name} (${formatBytes(attachment.size)})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { saveAttachmentLauncher.launch(attachment.name) },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text("Speichern unter", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                if (!shareBytes(context, attachment.name, data = attachment.data)) {
                                    Toast.makeText(context, "Teilen nicht möglich", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text("Teilen")
                        }
                    }
                }
            }
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        LinkedText(
            text = displayBody,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun MailComposeView(
    title: String,
    hasCallsign: Boolean,
    isRadio: Boolean,
    to: String,
    recipientPlaceholder: String,
    subject: String,
    body: String,
    attachment: Attachment?,
    onToChange: (String) -> Unit,
    onSubjectChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onAttachmentChange: (Attachment?) -> Unit,
    onCancel: () -> Unit,
    onSend: (packedBody: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var attachError by remember { mutableStateOf<String?>(null) }
    var pendingRadioSend by remember { mutableStateOf<String?>(null) }

    val attachLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        when (val res = readPickedDocument(context, uri, MAX_ATTACHMENT)) {
            is PickedFileResult.Error -> attachError = res.reason
            is PickedFileResult.Ok -> {
                val validName = try {
                    attachmentFilename(res.name)
                } catch (e: IllegalArgumentException) {
                    attachError = "Ungültiger Dateiname: ${res.name}"
                    return@rememberLauncherForActivityResult
                }
                attachError = null
                onAttachmentChange(Attachment(validName, res.data.size, res.data))
            }
        }
    }

    pendingRadioSend?.let { packed ->
        val mailBytes = packed.toByteArray(Charsets.UTF_8).size
        AlertDialog(
            onDismissRequest = { pendingRadioSend = null },
            title = { Text("Mail mit Anhang über Funk senden?") },
            text = {
                Text(
                    "Anhang: ${attachment?.name.orEmpty()} (${formatBytes(attachment?.size ?: 0)})\n" +
                        "Geschätzte Dauer bei 2400 Baud (ca. 100 Byte/s): " +
                        "${estimateRadioDuration(mailBytes)}.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRadioSend = null
                        onSend(packed)
                    },
                ) { Text("Senden") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRadioSend = null }) { Text("Abbrechen") }
            },
        )
    }

    val sendEnabled = hasCallsign && to.isNotBlank() && (body.isNotBlank() || attachment != null)
    val sendAction = {
        val packed = if (attachment != null) {
            packAttachment(body, attachment.name, attachment.data)
        } else {
            body
        }
        if (isRadio && attachment != null) {
            pendingRadioSend = packed
        } else {
            onSend(packed)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = HudAccent,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = to,
                onValueChange = { onToChange(if ('@' in it) it else it.uppercase()) },
                label = { Text("An") },
                placeholder = {
                    if (recipientPlaceholder.isNotBlank()) {
                        Text(recipientPlaceholder, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = subject,
                onValueChange = onSubjectChange,
                label = { Text("Betreff") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { attachLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(if (attachment == null) "Anhang (max. 50 kB)" else "Anhang ersetzen")
                }
                if (attachment != null) {
                    Text(
                        text = "${attachment.name} (${formatBytes(attachment.size)})",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onAttachmentChange(null) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Text("Entfernen")
                    }
                }
            }
            attachError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedTextField(
                value = body,
                onValueChange = onBodyChange,
                label = { Text("Text") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Surface(
            color = HudCard,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = HudBorder.copy(alpha = 0.7f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Abbrechen", maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = { sendAction() },
                        enabled = sendEnabled,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Senden", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

internal fun replySubject(subject: String): String {
    val clean = subject.replace("\r", " ").replace("\n", " ").trim()
    if (clean.isEmpty()) return "Re:"
    val lower = clean.lowercase()
    return if (lower.startsWith("re:") || lower.startsWith("aw:")) clean else "Re: $clean"
}

internal fun replyBody(mail: MailItem): String {
    val (plainText, _) = unpackAttachment(mail.body)
    val trimmed = plainText.replace("\r\n", "\n").trimEnd()
    if (trimmed.isEmpty()) return ""
    val quoted = trimmed.lines().joinToString("\n") { line ->
        if (line.isEmpty()) ">" else "> $line"
    }
    return "\n\nAm ${formatDateTime(mail.timeMs)} schrieb ${mail.from}:\n$quoted"
}
