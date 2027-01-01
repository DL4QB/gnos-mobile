package de.gnos.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Dialog fuer das manuelle Senden der eigenen GPS-Position: APRS-Netz ist fest,
 * der Rundruf an DB0SEP mit aprs.fi-Link ist freiwillig.
 */
@Composable
fun GpsPositionDialog(
    onDismiss: () -> Unit,
    onConfirm: (alsoBroadcast: Boolean) -> Unit,
) {
    var sendBroadcastToo by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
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
            TextButton(onClick = { onConfirm(sendBroadcastToo) }) {
                Text("Senden")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        },
    )
}
