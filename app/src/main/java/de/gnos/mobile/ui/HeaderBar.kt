package de.gnos.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.painterResource
import de.gnos.mobile.R
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.gnos.mobile.core.AppSettings
import de.gnos.mobile.radio.LinkState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HeaderBar(
    settings: AppSettings,
    linkState: LinkState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    connectBlocked: Boolean = false,
) {
    val hasCallsign = settings.callsign.isNotBlank()
    val isConnectedOrOpening = linkState !is LinkState.Closed
    val statusColor = when (linkState) {
        is LinkState.Ready -> GnosTheme.colors.ok
        is LinkState.Opening -> GnosTheme.colors.warn
        is LinkState.Error -> GnosTheme.colors.err
        is LinkState.Closed -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 6.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_gnos_ng_logo),
                    contentDescription = "gnos-ng Logo",
                    modifier = Modifier.size(36.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "gnos-ng",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "  mobile",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasCallsign) settings.callsign else "Kein Rufzeichen",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${interfaceLabel(settings.interfaceType)} • ${linkStateLabel(linkState)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isConnectedOrOpening) {
                        OutlinedButton(onClick = onDisconnect) {
                            Text("Trennen")
                        }
                    } else {
                        Button(
                            onClick = onConnect,
                            // Waehrend eines Updates gesperrt: die App wird gleich beendet
                            enabled = hasCallsign && !connectBlocked,
                        ) {
                            Text("Verbinden")
                        }
                    }
                    OutlinedButton(
                        onClick = onExit,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = GnosTheme.colors.err.copy(alpha = 0.22f),
                            contentColor = GnosTheme.colors.err,
                        ),
                        border = BorderStroke(1.dp, GnosTheme.colors.err.copy(alpha = 0.55f)),
                    ) {
                        Text("Beenden")
                    }
                    // Symbol statt Wort: daneben bleibt Platz fuer das Rufzeichen.
                    OutlinedIconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.semantics { contentDescription = "Einstellungen" },
                    ) {
                        Text("\u2699\uFE0E", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
