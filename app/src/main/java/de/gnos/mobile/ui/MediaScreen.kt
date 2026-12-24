package de.gnos.mobile.ui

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.gnos.mobile.core.MAX_MEDIA_BYTES
import de.gnos.mobile.core.MediaImage
import de.gnos.mobile.core.MediaItemInfo
import de.gnos.mobile.core.MediaUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Media (Bilder-Pinnwand): zeigt die gespeicherten Bilder (auf Funk hoechstens
 * die letzten 2, per HAMNET alle) und holt bzw. sendet Bilder nur auf
 * Knopfdruck.  Keine automatische Uebertragung.
 */
@Composable
fun MediaScreen(
    media: MediaUiState,
    hasCallsign: Boolean,
    isHamnet: Boolean,
    ownCallsign: String = "",
    onFetch: () -> Unit,
    onUpload: (bytes: ByteArray, mime: String, text: String, thumbBytes: ByteArray, thumbMime: String) -> Unit,
    onDelete: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingMedia by remember { mutableStateOf<CompressedMediaImage?>(null) }
    var pendingCaption by rememberSaveable { mutableStateOf("") }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var compressing by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<MediaImage?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/*"),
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

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        compressing = true
        localStatus = "Bild wird komprimiert …"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                compressImageForMedia(context, uri, MAX_MEDIA_BYTES)
            }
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

    val busy = media.busy || compressing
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
                        onUpload(img.bytes, img.mime, text, img.thumbBytes, img.thumbMime)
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

    val status = localStatus ?: media.status
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onFetch,
                        enabled = hasCallsign && !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (isHamnet) "Alle abholen" else "Abholen (2 Bilder)")
                    }
                    Button(
                        onClick = { picker.launch(arrayOf("image/*")) },
                        enabled = hasCallsign && !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Bild auswählen")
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
                    text = if (isHamnet) {
                        "HAMNET verbunden: beim Abholen dürfen alle Bilder aus Media geholt werden."
                    } else {
                        "Nur auf Aufforderung: beim Abholen werden die letzten 2 Bilder geholt."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (media.items.isEmpty()) {
            item {
                Text(
                    text = "Noch kein Bild. Mit „Abholen“ wird das letzte Bild aus Media geholt.",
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
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val item = entry.info
    val imageBitmap = remember(item.id, entry.data) {
        decodeOrientedBitmap(entry.data)
    }
    var showFullscreen by remember(item.id) { mutableStateOf(false) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Bild löschen?") },
            text = {
                Text("Das Bild wird auf dem Handy und in Media auf dem Server gelöscht. Die Löschung wird beim Abgleich übertragen.")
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onSave) {
                    Text("Bild speichern")
                }
                if (canDelete) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Bild löschen")
                    }
                }
            }
        }
    }
    if (showFullscreen && imageBitmap != null) {
        FullscreenImageDialog(imageBitmap, onDismiss = { showFullscreen = false })
    }
}

/** Dateiname fuer "Bild speichern" mit passender Endung. */
private fun mediaFileName(item: MediaItemInfo): String {
    val ext = when (item.mime.lowercase()) {
        "image/webp" -> "webp"
        "image/avif" -> "avif"
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/gif" -> "gif"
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
