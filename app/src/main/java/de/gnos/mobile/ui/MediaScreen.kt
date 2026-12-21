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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import de.gnos.mobile.core.MediaUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Media (Bilder-Pinnwand): zeigt hoechstens das letzte Bild und holt bzw.
 * sendet ein Bild nur auf Knopfdruck.  Keine automatische Uebertragung.
 */
@Composable
fun MediaScreen(
    media: MediaUiState,
    hasCallsign: Boolean,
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
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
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
                Text("Abholen")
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

        val status = localStatus ?: media.status
        if (status.isNotBlank()) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val item = media.item
        val imageBitmap = remember(media.image) {
            media.image?.let { bytes ->
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            }
        }
        if (item != null) {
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
                }
            }
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap.asImageBitmap(),
                    contentDescription = "Letztes Bild aus Media",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .height(240.dp),
                )
            } else if (media.image != null) {
                Text(
                    text = "Bild kann auf diesem Gerät nicht angezeigt werden (${item.mime}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        } else {
            Text(
                text = "Noch kein Bild. Mit „Abholen“ wird das letzte Bild aus Media geholt.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}
