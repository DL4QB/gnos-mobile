package de.gnos.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gnos.mobile.core.AppSettings
import de.gnos.mobile.radio.LinkState

/**
 * Kopfzeile im Design 01 "Quantum HUD": Marke "gnos mobile" oben deutlich
 * sichtbar, darunter Rufzeichen und Status. Rechts nur die globale
 * Verbinden/Trennen-Aktion; Einstellungen und Beenden liegen im "Mehr"-Sheet.
 */
@Composable
fun HeaderBar(
    settings: AppSettings,
    linkState: LinkState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
    connectBlocked: Boolean = false,
) {
    val hasCallsign = settings.callsign.isNotBlank()
    val errColor = GnosTheme.colors.err
    val isConnectedOrOpening = linkState !is LinkState.Closed
    val statusColor = when (linkState) {
        is LinkState.Ready -> HudConnected
        is LinkState.Opening -> GnosTheme.colors.warn
        is LinkState.Error -> errColor
        is LinkState.Closed -> HudMuted
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.Transparent,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 8.dp, end = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudLogoBadge(size = 38.dp)
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "gnos mobile",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        color = HudAccent,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(statusColor, CircleShape),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = buildAnnotatedString {
                                withStyle(
                                    SpanStyle(color = HudText, fontWeight = FontWeight.Bold),
                                ) {
                                    append(if (hasCallsign) settings.callsign else "Kein Rufzeichen")
                                }
                                withStyle(
                                    SpanStyle(color = statusColor, fontWeight = FontWeight.SemiBold),
                                ) {
                                    append(" · ${linkStateLabel(linkState)}")
                                }
                                withStyle(
                                    SpanStyle(color = HudMuted, fontWeight = FontWeight.Normal),
                                ) {
                                    append(" · ${interfaceLabel(settings.interfaceType)}")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 12.5.sp,
                            lineHeight = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                val pillShape = RoundedCornerShape(50)
                val pillPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                if (isConnectedOrOpening) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = pillShape,
                        contentPadding = pillPadding,
                        border = BorderStroke(1.dp, HudAccentLine),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0x142BE3FF),
                            contentColor = HudAccent,
                        ),
                    ) {
                        Text("Trennen", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                } else {
                    Button(
                        onClick = onConnect,
                        // Waehrend eines Updates gesperrt: die App wird gleich beendet
                        enabled = hasCallsign && !connectBlocked,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = pillShape,
                        contentPadding = pillPadding,
                    ) {
                        Text("Verbinden", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
            HorizontalDivider(color = HudBorder.copy(alpha = 0.65f))
        }
    }
}
