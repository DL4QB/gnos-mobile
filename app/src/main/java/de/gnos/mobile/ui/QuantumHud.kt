package de.gnos.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design 01 "Quantum HUD": Hintergrund mit feinem Raster, Lichtschein oben
 * rechts und Eckklammern. Wird auf die Wurzel der App gelegt.
 */
fun Modifier.hudBackground(): Modifier = drawBehind {
    val w = size.width
    val h = size.height
    drawRect(HudBg)
    // Lichtschein oben rechts und dezenter Schein unten links
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x382BE3FF), Color.Transparent),
            center = Offset(w * 0.82f, h * 0.08f),
            radius = w * 0.95f,
        ),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x22206C8A), Color.Transparent),
            center = Offset(w * 0.10f, h * 0.95f),
            radius = w * 0.85f,
        ),
    )
    // Feines HUD-Raster
    val step = 46.dp.toPx()
    var x = 0f
    while (x <= w) {
        drawLine(HudGridLine, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        x += step
    }
    var y = 0f
    while (y <= h) {
        drawLine(HudGridLine, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        y += step
    }
    // Eckklammern wie am Geraeterahmen im Entwurf
    val inset = 6.dp.toPx()
    val len = 18.dp.toPx()
    val stroke = 2.dp.toPx()
    val bracket = Color(0x802BE3FF)
    // oben links
    drawLine(bracket, Offset(inset, inset + len), Offset(inset, inset), stroke, StrokeCap.Round)
    drawLine(bracket, Offset(inset, inset), Offset(inset + len, inset), stroke, StrokeCap.Round)
    // oben rechts
    drawLine(bracket, Offset(w - inset - len, inset), Offset(w - inset, inset), stroke, StrokeCap.Round)
    drawLine(bracket, Offset(w - inset, inset), Offset(w - inset, inset + len), stroke, StrokeCap.Round)
    // unten links
    drawLine(bracket, Offset(inset, h - inset - len), Offset(inset, h - inset), stroke, StrokeCap.Round)
    drawLine(bracket, Offset(inset, h - inset), Offset(inset + len, h - inset), stroke, StrokeCap.Round)
    // unten rechts
    drawLine(bracket, Offset(w - inset - len, h - inset), Offset(w - inset, h - inset), stroke, StrokeCap.Round)
    drawLine(bracket, Offset(w - inset, h - inset), Offset(w - inset, h - inset - len), stroke, StrokeCap.Round)
}

/** Quadratisches Markenzeichen mit Cyan-Rahmen (statt des bisherigen Logos). */
@Composable
fun HudLogoBadge(size: Dp = 34.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x142BE3FF))
            .border(1.dp, HudAccent, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "G",
            color = HudAccent,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 15.sp,
        )
    }
}

/** Tab-Leiste im Stil der Design-Vorlage (Pille mit Cyan-Schimmer). */
@Composable
fun HudTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    alerts: Set<Int> = emptySet(),
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(HudCardGlass)
            .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            val alerted = !active && index in alerts
            val shape = RoundedCornerShape(9.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .then(
                        when {
                            active -> Modifier
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0x382BE3FF), Color(0x1A2BE3FF)),
                                    ),
                                    shape,
                                )
                                .border(1.dp, HudAccentLine, shape)
                            alerted -> Modifier
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0x4DFF8A2B), Color(0x1FFF8A2B)),
                                    ),
                                    shape,
                                )
                                .border(1.dp, HudAlertLine, shape)
                            else -> Modifier
                        },
                    )
                    .clickable { onSelect(index) }
                    .heightIn(min = 44.dp)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = when {
                        active -> HudAccent
                        alerted -> HudAlert
                        else -> HudMuted
                    },
                    fontSize = 12.sp,
                    fontWeight = if (active || alerted) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
