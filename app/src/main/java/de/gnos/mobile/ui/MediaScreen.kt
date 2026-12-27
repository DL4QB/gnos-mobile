package de.gnos.mobile.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import de.gnos.mobile.audio.Codec2Voice
import de.gnos.mobile.audio.VoicePlayer
import de.gnos.mobile.audio.VoiceRecorder
import de.gnos.mobile.audio.VoiceRecordingStatus
import de.gnos.mobile.R
import de.gnos.mobile.core.MAX_MEDIA_BYTES
import de.gnos.mobile.core.MediaImage
import de.gnos.mobile.core.MediaItemInfo
import de.gnos.mobile.core.MediaUiState
import de.gnos.mobile.protocol.gnos.Codec2Audio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class PendingVoice(val bytes: ByteArray, val durationSec: Double)

/**
 * Media (Bilder-Pinnwand): zeigt Bilder und Sprachnachrichten (auf Funk
 * hoechstens die letzten 2 Medien, per HAMNET alle) und holt bzw. sendet
 * Medien nur auf Knopfdruck. Keine automatische Uebertragung.
 */
@Composable
fun MediaScreen(
    media: MediaUiState,
    hasCallsign: Boolean,
    isHamnet: Boolean,
    linkReady: Boolean = false,
    ownCallsign: String = "",
    onFetch: () -> Unit,
    onUpload: (bytes: ByteArray, mime: String, text: String, thumbBytes: ByteArray, thumbMime: String, durationSec: Double) -> Unit,
    onDelete: (String) -> Unit = {},
    onBusyChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingMedia by remember { mutableStateOf<CompressedMediaImage?>(null) }
    var pendingCaption by rememberSaveable { mutableStateOf("") }
    var pendingVoice by remember { mutableStateOf<PendingVoice?>(null) }
    var pendingVoiceCaption by rememberSaveable { mutableStateOf("") }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var compressing by remember { mutableStateOf(false) }
    var encodingVoice by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<MediaImage?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    val fallbackStatus = remember { MutableStateFlow(VoiceRecordingStatus()) }
    val recStatus by (recorder?.status ?: fallbackStatus).collectAsState()
    val player = remember { VoicePlayer(context) }
    var playingId by remember { mutableStateOf<String?>(null) }
    val latestRecorder = rememberUpdatedState(recorder)

    DisposableEffect(Unit) {
        onDispose {
            latestRecorder.value?.cancel()
            player.stop()
        }
    }

    fun togglePlayback(id: String, bytes: ByteArray) {
        if (playingId == id) {
            player.stop { scope.launch { if (playingId == id) playingId = null } }
            return
        }
        player.stop()
        playingId = null
        player.toggle(
            bytes,
            onState = { playing ->
                scope.launch {
                    if (playing) {
                        playingId = id
                    } else if (playingId == id) {
                        playingId = null
                    }
                }
            },
            onError = { msg ->
                scope.launch {
                    localStatus = msg
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    fun startVoiceRecording() {
        if (!hasCallsign) return
        if (recorder != null || encodingVoice || media.busy) return
        player.stop()
        playingId = null
        localStatus = null
        val rec = VoiceRecorder()
        recorder = rec
        rec.start { pcm, error ->
            scope.launch {
                if (recorder !== rec) return@launch
                recorder = null
                if (error != null) {
                    localStatus = error
                    return@launch
                }
                if (pcm == null || pcm.isEmpty()) {
                    localStatus = null
                    return@launch
                }
                encodingVoice = true
                localStatus = "Sprachnachricht wird kodiert …"
                val result = withContext(Dispatchers.IO) { Codec2Voice.encode(pcm) }
                encodingVoice = false
                localStatus = null
                result.onSuccess { bytes ->
                    pendingVoiceCaption = ""
                    pendingVoice = PendingVoice(bytes, Codec2Audio.durationSec(bytes))
                }.onFailure { err ->
                    localStatus = "Sprachnachricht nicht sendbar: ${err.message ?: "Fehler"}"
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
            localStatus = "Mikrofon-Berechtigung fehlt"
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val entry = pendingSave
        pendingSave = null
        if (uri == null || entry == null) return@rememberLauncherForActivityResult
        val ok = saveBytesToUri(context, uri, entry.data)
        Toast.makeText(
            context,
            if (ok) "Gespeichert: ${mediaFileName(entry.info)}" else "Speichern fehlgeschlagen",
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun compressPickedImage(uri: Uri, cleanup: () -> Unit = {}) {
        compressing = true
        localStatus = "Bild wird komprimiert …"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                compressImageForMedia(context, uri, MAX_MEDIA_BYTES)
            }
            cleanup()
            compressing = false
            result.onSuccess { img ->
                localStatus = null
                pendingCaption = ""
                pendingMedia = img
            }.onFailure { err ->
                localStatus = "Bild nicht sendbar: ${err.message ?: "Fehler"}"
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) compressPickedImage(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val file = cameraFile
        val uri = cameraUri
        cameraFile = null
        cameraUri = null
        if (ok && uri != null) {
            compressPickedImage(uri) { file?.delete() }
        } else {
            file?.delete()
        }
    }

    val busy = media.busy || compressing || recorder != null || encodingVoice

    fun startCamera() {
        if (!hasCallsign || busy) return
        try {
            val dir = File(context.cacheDir, "camera")
            dir.mkdirs()
            val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraFile = file
            cameraUri = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            cameraFile?.delete()
            cameraFile = null
            cameraUri = null
            localStatus = "Kamera nicht verfügbar"
        }
    }
    val mediaWorkBusy = compressing || recorder != null || encodingVoice
    LaunchedEffect(mediaWorkBusy) { onBusyChange(mediaWorkBusy) }
    DisposableEffect(Unit) {
        onDispose { onBusyChange(false) }
    }

    pendingMedia?.let { img ->
        val preview = remember(img.bytes) { decodeOrientedBitmap(img.bytes) }
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    pendingMedia = null
                    pendingCaption = ""
                }
            },
            title = { Text("Bild senden") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (preview != null) {
                        Image(
                            bitmap = preview.asImageBitmap(),
                            contentDescription = "Vorschau des ausgewählten Bildes",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp),
                        )
                    } else {
                        Text(
                            text = "Vorschau nicht möglich (${img.mime}, ${formatBytes(img.bytes.size)}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = pendingCaption,
                        onValueChange = { pendingCaption = it.take(240) },
                        label = { Text("Beschriftung (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val text = pendingCaption
                        pendingMedia = null
                        pendingCaption = ""
                        onUpload(img.bytes, img.mime, text, img.thumbBytes, img.thumbMime, 0.0)
                    },
                    enabled = hasCallsign && !busy,
                ) {
                    Text("Senden")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingMedia = null
                        pendingCaption = ""
                    },
                    enabled = !busy,
                ) {
                    Text("Abbrechen")
                }
            },
        )
    }

    pendingVoice?.let { voice ->
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    player.stop()
                    playingId = null
                    pendingVoice = null
                    pendingVoiceCaption = ""
                }
            },
            title = { Text("Sprachnachricht senden") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { togglePlayback("preview", voice.bytes) },
                            enabled = !busy,
                        ) {
                            Text(if (playingId == "preview") "■ Stopp" else "▶ Abspielen")
                        }
                        Text(
                            text = "${formatSeconds(voice.durationSec)} • ${formatBytes(voice.bytes.size)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Text(
                        text = "Codec2 3200 bps (max. 10 KB)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = pendingVoiceCaption,
                        onValueChange = { pendingVoiceCaption = it.take(240) },
                        label = { Text("Beschriftung (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val text = pendingVoiceCaption
                        player.stop()
                        playingId = null
                        pendingVoice = null
                        pendingVoiceCaption = ""
                        onUpload(
                            voice.bytes,
                            Codec2Audio.MIME,
                            text,
                            ByteArray(0),
                            "",
                            voice.durationSec,
                        )
                    },
                    enabled = hasCallsign && !busy,
                ) {
                    Text("Senden")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        player.stop()
                        playingId = null
                        pendingVoice = null
                        pendingVoiceCaption = ""
                    },
                    enabled = !busy,
                ) {
                    Text("Abbrechen")
                }
            },
        )
    }

    if (recorder != null) {
        val s = recStatus
        AlertDialog(
            onDismissRequest = {
                recorder?.cancel()
                recorder = null
            },
            title = { Text("Sprachnachricht aufnehmen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Noch ${fmtOne(s.remainingSec)} s",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${fmtOne(s.remainingBytes / 1024.0)} KB frei (max. 10 KB, Codec2 3200)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(
                        progress = {
                            (s.samples.toFloat() / s.maxSamples.coerceAtLeast(1).toFloat())
                                .coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Aufnahme läuft – stoppt am Limit automatisch.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = { recorder?.stop() }) {
                    Text("Stoppen")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        recorder?.cancel()
                        recorder = null
                    },
                ) {
                    Text("Abbrechen")
                }
            },
        )
    }

    val status = localStatus ?: media.status
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val actionPadding = PaddingValues(horizontal = 4.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onFetch,
                            enabled = hasCallsign && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = actionPadding,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Abholen", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = { picker.launch(arrayOf("image/*")) },
                            enabled = hasCallsign && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = actionPadding,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_nav_media),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Bild", maxLines = 1, softWrap = false)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { startCamera() },
                            enabled = hasCallsign && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = actionPadding,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_camera),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Kamera", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    startVoiceRecording()
                                } else {
                                    recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            enabled = hasCallsign && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = actionPadding,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_mic),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Audio", maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (status.isNotBlank()) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = when {
                        isHamnet && linkReady ->
                            "HAMNET verbunden: beim Abholen dürfen alle Medien aus Media geholt werden."
                        isHamnet ->
                            "HAMNET ist noch nicht verbunden: Zum Abholen aller Medien zuerst oben „Verbinden“ tippen."
                        else ->
                            "Nur auf Aufforderung: beim Abholen werden die letzten 2 Medien geholt."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (media.items.isEmpty()) {
            item {
                Text(
                    text = if (isHamnet) {
                        "Noch kein Medium. „Abholen“ holt alle Medien aus Media; „Bild“ wählt ein Bild, „Kamera“ nimmt ein Foto auf, „Audio“ nimmt eine Sprachnachricht auf (max. 10 KB)."
                    } else {
                        "Noch kein Medium. „Abholen“ holt die letzten 2 Medien; „Bild“ wählt ein Bild, „Kamera“ nimmt ein Foto auf, „Audio“ nimmt eine Sprachnachricht auf (max. 10 KB)."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else {
            val ownBase = ownCallsign.trim().substringBefore('-').uppercase()
            items(media.items, key = { it.info.id }) { entry ->
                val senderBase = entry.info.sender.trim().substringBefore('-').uppercase()
                val canDelete = entry.info.outgoing || (ownBase.isNotEmpty() && senderBase == ownBase)
                MediaCard(
                    entry = entry,
                    canDelete = canDelete,
                    playing = playingId == entry.info.id,
                    onPlay = { togglePlayback(entry.info.id, entry.data) },
                    onSave = {
                        pendingSave = entry
                        saveLauncher.launch(mediaFileName(entry.info))
                    },
                    onDelete = { onDelete(entry.info.id) },
                )
            }
        }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun MediaCard(
    entry: MediaImage,
    canDelete: Boolean,
    playing: Boolean,
    onPlay: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val item = entry.info
    val isVoice = item.mime == Codec2Audio.MIME
    val imageBitmap = if (isVoice) null else remember(item.id, entry.data) {
        decodeOrientedBitmap(entry.data)
    }
    var showFullscreen by remember(item.id) { mutableStateOf(false) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (isVoice) "Sprachnachricht löschen?" else "Bild löschen?") },
            text = {
                Text(
                    if (isVoice) {
                        "Die Sprachnachricht wird auf dem Handy und in Media auf dem Server gelöscht. Die Löschung wird beim Abgleich übertragen."
                    } else {
                        "Das Bild wird auf dem Handy und in Media auf dem Server gelöscht. Die Löschung wird beim Abgleich übertragen."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text("Löschen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") }
            },
        )
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${if (item.outgoing) "Gesendet" else "Von ${item.sender.ifEmpty { "?" }}"} • ${formatDateTime(item.timeMs)}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            if (item.text.isNotBlank()) {
                LinkedText(item.text, style = MaterialTheme.typography.bodyMedium)
            }
            if (isVoice) {
                val seconds = if (item.durationSec > 0) {
                    item.durationSec
                } else {
                    Codec2Audio.durationSec(entry.data).coerceAtLeast(0.0)
                }
                Text(
                    text = "🎤 Sprachnachricht",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = HudText,
                )
                Text(
                    text = "${formatSeconds(seconds)} • ${formatBytes(item.size)} (max. 10 KB)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onPlay,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (playing) "■ Stopp" else "▶ Abspielen")
                }
            } else {
                Text(
                    text = "${item.mime} • ${formatBytes(item.size)} (max. ${MAX_MEDIA_BYTES / 1024} KB)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (imageBitmap != null) {
                    Image(
                        bitmap = imageBitmap.asImageBitmap(),
                        contentDescription = "Bild aus Media, zum Vergrößern antippen",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .clickable { showFullscreen = true },
                    )
                } else {
                    Text(
                        text = "Bild kann auf diesem Gerät nicht angezeigt werden (${item.mime}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onSave) {
                    Text(if (isVoice) "Speichern" else "Bild speichern")
                }
                if (canDelete) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(if (isVoice) "Löschen" else "Bild löschen")
                    }
                }
            }
        }
    }
    if (showFullscreen && imageBitmap != null) {
        FullscreenImageDialog(imageBitmap, onDismiss = { showFullscreen = false })
    }
}

private fun fmtOne(value: Double): String = String.format(Locale.GERMANY, "%.1f", value)

private fun formatSeconds(sec: Double): String = if (sec <= 0.0) "0,0 s" else "${fmtOne(sec)} s"

/** Dateiname fuer "Speichern" mit passender Endung. */
private fun mediaFileName(item: MediaItemInfo): String {
    val ext = when (item.mime.lowercase()) {
        "image/webp" -> "webp"
        "image/avif" -> "avif"
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/gif" -> "gif"
        Codec2Audio.MIME -> "c2"
        else -> "img"
    }
    return "media-${item.id.take(12)}.$ext"
}

/** Zeigt ein Media-Bild bildschirmfuellend im richtigen Hoch- oder Querformat. */
@Composable
private fun FullscreenImageDialog(
    bitmap: Bitmap,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Bild in Vollansicht",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(8.dp),
            ) {
                Text("Schließen", color = Color.White)
            }
        }
    }
}
