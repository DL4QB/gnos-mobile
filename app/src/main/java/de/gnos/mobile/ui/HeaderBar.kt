package de.gnos.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gnos.mobile.core.AppSettings
import de.gnos.mobile.radio.LinkState

/**
 * Kopfzeile im Design 01 "Quantum HUD": Markenzeichen, Rufzeichen mit
 * statusfarbenem Punkt, kompakte Verbinden/Trennen-Pille, Einstellungen
 * und Beenden als runde Symbole.
 */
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
    val errColor = GnosTheme.colors.err
    val isConnectedOrOpening = linkState !is LinkState.Closed
    val statusColor = when (linkState) {
        is LinkState.Ready -> HudConnected
        is LinkState.Opening -> GnosTheme.colors.warn
        is LinkState.Error -> errColor
        is LinkState.Closed -> HudMuted
    }
    val ready = linkState is LinkState.Ready
    val statusShape = RoundedCornerShape(50)
    val statusModifier = if (ready) {
        Modifier
            .clip(statusShape)
            .background(HudConnectedBg)
            .border(1.dp, HudConnectedLine, statusShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    } else {
        Modifier
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.Transparent,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 8.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudLogoBadge()
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasCallsign) settings.callsign else "Kein Rufzeichen",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = HudText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = statusModifier,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (ready) 8.dp else 7.dp)
                                .background(statusColor, CircleShape),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "${interfaceLabel(settings.interfaceType)} · ${linkStateLabel(linkState)}",
                            color = if (ready) HudConnectedText else statusColor,
                            fontSize = if (ready) 12.5.sp else 11.5.sp,
                            fontWeight = if (ready) FontWeight.ExtraBold else null,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pillShape = RoundedCornerShape(50)
                    val pillPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    if (isConnectedOrOpening) {
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier.height(34.dp),
                            shape = pillShape,
                            contentPadding = pillPadding,
                            border = BorderStroke(1.dp, HudAccentLine),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color(0x142BE3FF),
                                contentColor = HudAccent,
                            ),
                        ) {
                            Text("Trennen", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    } else {
                        Button(
                            onClick = onConnect,
                            // Waehrend eines Updates gesperrt: die App wird gleich beendet
                            enabled = hasCallsign && !connectBlocked,
                            modifier = Modifier.height(34.dp),
                            shape = pillShape,
                            contentPadding = pillPadding,
                        ) {
                            Text("Verbinden", fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    // Runde Symbolknoepfe als eigene Boxen, damit sie exakt 34 dp bleiben
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(HudCardGlass)
                            .border(1.dp, HudBorder, CircleShape)
                            .clickable(onClick = onOpenSettings)
                            .semantics { contentDescription = "Einstellungen" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("\u2699\uFE0E", color = Color(0xFF9CD2E6), fontSize = 15.sp)
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(errColor.copy(alpha = 0.16f))
                            .border(1.dp, errColor.copy(alpha = 0.55f), CircleShape)
                            .clickable(onClick = onExit)
                            .semantics { contentDescription = "Beenden" },
                        contentAlignment = Alignment.Center,
                    ) {
                        // Netz-Symbol gezeichnet, weil das Unicode-Zeichen nicht auf jedem Geraet existiert
                        Canvas(modifier = Modifier.size(15.dp)) {
                            val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(
                                color = errColor,
                                startAngle = -50f,
                                sweepAngle = 280f,
                                useCenter = false,
                                style = stroke,
                            )
                            drawLine(
                                color = errColor,
                                start = Offset(size.width / 2f, 0f),
                                end = Offset(size.width / 2f, size.height * 0.48f),
                                strokeWidth = 1.7.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = HudBorder.copy(alpha = 0.65f))
        }
    }
}
