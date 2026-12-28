package de.gnos.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gnos.mobile.core.MeshComEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val meshTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun formatMeshTime(tsMs: Long): String =
    Instant.ofEpochMilli(tsMs)
        .atZone(ZoneId.systemDefault())
        .format(meshTimeFormatter)

/**
 * Reine Lese-Ansicht fuer MeshCom Live (Gruppen * und 262, Nachholen per GNOS/1 MESHSYNC).
 */
@Composable
fun MeshComLiveView(
    entries: List<MeshComEntry>,
    status: String,
    hasCallsign: Boolean,
    onSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size, entries.lastOrNull()?.tsMs) {
        if (entries.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = status.ifBlank { "MeshCom Live" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Nur lesend · alle 5 Min · Gruppen * und 262",
                    style = MaterialTheme.typography.labelSmall,
                    color = HudMuted,
                )
            }
            OutlinedButton(
                onClick = onSync,
                enabled = hasCallsign,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Nachholen")
            }
        }

        Spacer(Modifier.height(6.dp))

        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Noch keine MeshCom-Nachrichten.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HudText,
                    )
                    Text(
                        text = "Nur lesend · automatischer Abgleich alle 5 Minuten",
                        style = MaterialTheme.typography.bodySmall,
                        color = HudMuted,
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(
                    items = entries.asReversed(),
                    key = { index, e -> "${e.tsMs}|${e.src}|${e.dst}|${e.msgnum}|${e.text}|$index" },
                ) { _, entry ->
                    MeshComEntryCard(entry = entry)
                }
            }
        }
    }
}

@Composable
private fun MeshComEntryCard(entry: MeshComEntry) {
    val station = stationColor(entry.src)
    val shape = RoundedCornerShape(12.dp)
    Surface(
        color = station?.bg ?: HudCardGlass,
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HudBorder, shape),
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatMeshTime(entry.tsMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = HudMuted,
                    )
                    Text(
                        text = if (entry.synced) "↺ ${entry.src}" else entry.src,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = station?.fg ?: HudAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(HudAccentSoft)
                            .border(1.dp, HudAccentLine, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "an ${entry.dst}",
                            fontSize = 11.sp,
                            color = HudAccent,
                        )
                    }
                }
                LinkedText(
                    text = entry.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HudText,
                )
            }
        }
    }
}
