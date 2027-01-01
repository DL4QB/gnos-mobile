package de.gnos.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import de.gnos.mobile.core.AprsPosition
import de.gnos.mobile.core.MHeardEntry

/**
 * Ein Chat aus MHeard geht immer an den Basisruf (SSID 0), auch wenn die
 * gehoerte Station mit einer anderen SSID erschienen ist.
 */
internal fun chatPeerFromMHeard(call: String): String =
    call.trim().uppercase().substringBefore('-')

@Composable
fun MHeardScreen(
    entries: List<MHeardEntry>,
    aprsStatus: String = "",
    onSendAprsPosition: (alsoBroadcast: Boolean, position: AprsPosition) -> Unit = { _, _ -> },
    onOpenChat: (peer: String) -> Unit,
    onComposeMail: (baseCall: String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val fetchLocation = rememberLocationFetcher()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var showGpsDialog by rememberSaveable { mutableStateOf(false) }
    var sendBroadcastToo by rememberSaveable { mutableStateOf(false) }
    var gpsBusy by rememberSaveable { mutableStateOf(false) }
    val openGpsDialog = {
        sendBroadcastToo = false
        showGpsDialog = true
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Liste leeren?") },
            text = { Text("Möchtest du die gesamte MHeard-Liste wirklich leeren?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClear()
                        confirmClear = false
                    },
                ) {
                    Text("Leeren")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Abbrechen")
                }
            },
        )
    }

    if (showGpsDialog) {
        AlertDialog(
            onDismissRequest = { showGpsDialog = false },
            title = { Text("GPS Position senden") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Die aktuelle Position wird an das APRS-Netz gesendet.")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { sendBroadcastToo = !sendBroadcastToo },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = sendBroadcastToo,
                            onCheckedChange = null,
                        )
                        Text(
                            text = "Zusätzlich als Rundruf an DB0SEP (Link zu aprs.fi)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                    Text(
                        text = "Der Rundruf enthält keinen GPS-Datensatz, sondern nur den aprs.fi-Link zur Position.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val broadcast = sendBroadcastToo
                        showGpsDialog = false
                        gpsBusy = true
                        fetchLocation { result ->
                            gpsBusy = false
                            when (result) {
                                is LocationResult.Found -> onSendAprsPosition(broadcast, result.position)
                                is LocationResult.Failed -> {
                                    val msg = if (result.reason == LocationFailure.DENIED) {
                                        "Standortberechtigung fehlt."
                                    } else {
                                        "Standort nicht verfuegbar (GPS/Netz aktiv?)."
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                ) {
                    Text("Senden")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGpsDialog = false }) {
                    Text("Abbrechen")
                }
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
            Text(
                text = "Gehört: ${entries.size}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { confirmClear = true },
                enabled = entries.isNotEmpty(),
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    disabledContentColor = HudMuted.copy(alpha = 0.7f),
                ),
            ) {
                Text("Liste leeren")
            }
        }

        if (gpsBusy || aprsStatus.isNotBlank()) {
            Text(
                text = if (gpsBusy) "Standort wird ermittelt …" else aprsStatus,
                style = MaterialTheme.typography.bodySmall,
                color = HudMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        if (entries.isEmpty()) {
            Text(
                text = "Noch keine Stationen gehört. Sobald die Schnittstelle läuft, erscheinen hier direkt empfangene Stationen.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            OutlinedButton(
                onClick = openGpsDialog,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = HudAccent),
                border = BorderStroke(1.dp, HudAccentLine),
            ) {
                Text("GPS Position")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(entries, key = { "${it.call}:${it.medium.name}" }) { entry ->
                    MHeardListItem(
                        entry = entry,
                        // Chat und Mail gehen an den Basisruf (SSID 0) ohne gehoerte SSID
                        onOpenChat = { onOpenChat(chatPeerFromMHeard(entry.call)) },
                        onComposeMail = { onComposeMail(entry.call.substringBefore('-')) },
                        onGpsPosition = openGpsDialog,
                    )
                }
            }
        }
    }
}

@Composable
private fun MHeardListItem(
    entry: MHeardEntry,
    onOpenChat: () -> Unit,
    onComposeMail: () -> Unit,
    onGpsPosition: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${entry.call} • ${entry.medium.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${formatDateTime(entry.timeMs)} • ${entry.count}×",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (entry.path.isEmpty()) "Weg: direkt" else "Weg: über ${entry.path}",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFA8C8DA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.beaconText.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = entry.beaconText,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            val actionColors = ButtonDefaults.outlinedButtonColors(contentColor = HudAccent)
            val actionBorder = BorderStroke(1.dp, HudAccentLine)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val compactPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                OutlinedButton(
                    onClick = onOpenChat,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = actionColors,
                    border = actionBorder,
                    contentPadding = compactPadding,
                ) {
                    Text("Chat", maxLines = 1, softWrap = false, fontSize = 13.sp, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onComposeMail,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = actionColors,
                    border = actionBorder,
                    contentPadding = compactPadding,
                ) {
                    Text("Mail", maxLines = 1, softWrap = false, fontSize = 13.sp, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onGpsPosition,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    colors = actionColors,
                    border = actionBorder,
                    contentPadding = compactPadding,
                ) {
                    Text("GPS Position", maxLines = 1, softWrap = false, fontSize = 12.sp, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
