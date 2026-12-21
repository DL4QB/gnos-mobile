package de.gnos.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.gnos.mobile.core.MonitorEntry

@Composable
fun MonitorBar(
    entries: List<MonitorEntry>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (expanded) {
        BackHandler(onBack = onToggleExpand)
    }

    val listState = rememberLazyListState()
    val lastEntry = entries.lastOrNull()

    // Auch nach Erreichen von 500 Eintraegen (entries.size bleibt konstant)
    // auf den jeweils neuesten Eintrag scrollen.
    LaunchedEffect(expanded, entries.size, lastEntry) {
        if (expanded && entries.isNotEmpty()) {
            listState.scrollToItem(entries.lastIndex, Int.MAX_VALUE)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = GnosTheme.colors.monBg,
        tonalElevation = 3.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Monitor (${entries.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onToggleExpand) {
                    Text(if (expanded) "Einklappen" else "Ausklappen")
                }
            }

            if (!expanded) {
                val recent = entries.takeLast(COLLAPSED_LINES)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (recent.isEmpty()) {
                        Text(
                            text = "Kein Funkverkehr",
                            color = GnosTheme.colors.monSys,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        repeat(COLLAPSED_LINES - 1) {
                            Text(
                                text = "",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 1,
                            )
                        }
                    } else {
                        recent.forEach { entry ->
                            Text(
                                text = formatMonitorLine(entry),
                                color = monitorColorFor(entry),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        repeat(COLLAPSED_LINES - recent.size) {
                            Text(
                                text = "",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 1,
                            )
                        }
                    }
                }
            } else {
                if (entries.isEmpty()) {
                    Text(
                        text = "Kein Funkverkehr",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(12.dp),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(entries) { entry ->
                            MonitorLineRow(entry)
                        }
                    }
                }
            }
        }
    }
}

private const val COLLAPSED_LINES = 3

@Composable
private fun MonitorLineRow(entry: MonitorEntry) {
    Text(
        text = formatMonitorLine(entry),
        color = monitorColorFor(entry),
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
    )
}

@Composable
private fun monitorColorFor(entry: MonitorEntry) = when (classifyMonitorEntry(entry)) {
    MonitorLineKind.TX -> GnosTheme.colors.monTx
    MonitorLineKind.RX_CTL -> GnosTheme.colors.monCtl
    MonitorLineKind.RX_DATA -> GnosTheme.colors.monData
    MonitorLineKind.RX_UI -> GnosTheme.colors.monUi
    MonitorLineKind.RX_SYS -> GnosTheme.colors.monSys
    MonitorLineKind.BROADCAST -> GnosTheme.colors.monBroadcast
    MonitorLineKind.BEACON -> GnosTheme.colors.monBeacon
    MonitorLineKind.MESH -> GnosTheme.colors.monMesh
    MonitorLineKind.MESH_ERR -> GnosTheme.colors.monMeshErr
    MonitorLineKind.ERR -> GnosTheme.colors.monErr
}

internal enum class MonitorLineKind {
    TX,
    RX_CTL,
    RX_DATA,
    RX_UI,
    RX_SYS,
    BROADCAST,
    BEACON,
    MESH,
    MESH_ERR,
    ERR,
}

private val CTL_FRAME_TYPES = setOf("SABM", "SABME", "DISC", "UA", "DM", "FRMR")
private val ERR_TEXT_REGEX = Regex(
    "\\b(error|errors|fail|failed|failure|timeout|timed out|lost|undeliverable|not delivered|refused|unreachable|giving up)\\b",
    RegexOption.IGNORE_CASE,
)

// Rahmenart fuer die Monitorfarbe bestimmen (wie in gnos-ng ui.py / monitor-view.js).
internal fun classifyMonitorEntry(entry: MonitorEntry): MonitorLineKind {
    val text = entry.text.trim()
    val frameType = text.substringBefore(' ').uppercase()
    val destBase = entry.destination.substringBefore(" via ").trim().uppercase()
    val srcBase = entry.source.trim().uppercase()
    val isMesh = destBase == "MESH" || srcBase == "MESH"

    if (text.startsWith("NICHT GESENDET")) {
        return if (isMesh) MonitorLineKind.MESH_ERR else MonitorLineKind.ERR
    }
    if ("GNOS/1 BROADCAST" in text || text.startsWith("BROADCAST", ignoreCase = true) ||
        (frameType == "UI" && (destBase == "BROADCAST" || destBase == "CQ"))
    ) {
        return MonitorLineKind.BROADCAST
    }
    if (text.startsWith("BEACON", ignoreCase = true) ||
        (frameType == "UI" && destBase == "BEACON")
    ) {
        return MonitorLineKind.BEACON
    }
    if (isMesh) {
        return if (ERR_TEXT_REGEX.containsMatchIn(text)) MonitorLineKind.MESH_ERR else MonitorLineKind.MESH
    }
    if (entry.tx) {
        return MonitorLineKind.TX
    }
    return when (frameType) {
        in CTL_FRAME_TYPES -> MonitorLineKind.RX_CTL
        "I" -> MonitorLineKind.RX_DATA
        "UI" -> MonitorLineKind.RX_UI
        else -> if (ERR_TEXT_REGEX.containsMatchIn(text)) MonitorLineKind.ERR else MonitorLineKind.RX_SYS
    }
}

private fun formatMonitorLine(entry: MonitorEntry): String {
    val dir = if (entry.tx) "TX" else "RX"
    val time = formatTime(entry.timeMs)
    return "$dir $time ${entry.source}>${entry.destination}: ${entry.text}"
}
