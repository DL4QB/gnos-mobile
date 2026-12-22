package de.gnos.mobile.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.gnos.mobile.core.MAX_MEDIA_BYTES
import de.gnos.mobile.core.MediaImage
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
    onFetch: () -> Unit,
    onUpload: (bytes: ByteArray, mime: String, text: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var caption by rememberSaveable { mutableStateOf("") }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var compressing by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        compressing = true
        localStatus = "Bild wird komprimiert …"
        val text = caption
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                compressImageForMedia(context, uri, MAX_MEDIA_BYTES)
            }
            compressing = false
            result.onSuccess { img ->
                localStatus = null
                caption = ""
                onUpload(img.bytes, img.mime, text)
            }.onFailure { err ->
                localStatus = "Bild nicht sendbar: ${err.message ?: "Fehler"}"
            }
        }
    }

    val busy = media.busy || compressing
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
                        Text("Bild senden")
                    }
                }
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it.take(240) },
                    label = { Text("Beschriftung (optional)") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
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
            items(media.items, key = { it.info.id }) { entry ->
                MediaCard(entry)
            }
        }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun MediaCard(entry: MediaImage) {
    val item = entry.info
    val imageBitmap = remember(item.id, entry.data) {
        runCatching { BitmapFactory.decodeByteArray(entry.data, 0, entry.data.size) }.getOrNull()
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
                Text(item.text, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                text = "${item.mime} • ${formatBytes(item.size)} (max. ${MAX_MEDIA_BYTES / 1024} KB)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap.asImageBitmap(),
                    contentDescription = "Bild aus Media",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .height(220.dp),
                )
            } else {
                Text(
                    text = "Bild kann auf diesem Gerät nicht angezeigt werden (${item.mime}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
