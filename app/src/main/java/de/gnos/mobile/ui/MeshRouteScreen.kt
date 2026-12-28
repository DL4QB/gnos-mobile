package de.gnos.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gnos.mobile.core.MeshRouteGraph
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Dynamische Verbindungsgrafik des Mesh-Routings: eigene Station in der Mitte,
 * direkte Nachbarn auf Ring 1, bekannte Routenknoten auf Ring 2/3, Kanten nach
 * Medium/Farbe, gestrichelt fuer nur gehoert, rot fuer gestoerte Direktlinks.
 * Bewusst ohne Tabelle (Anzeige erfolgt nur grafisch).
 */
@Composable
fun MeshRouteScreen(
    graph: MeshRouteGraph,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val pulse by rememberInfiniteTransition(label = "station")
        .animateFloat(0.9f, 1.1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "pulse")
    val graphKey = Triple(
        graph.neighbors.map { it.call to it.bidir },
        graph.routes,
        graph.downLinks,
    )
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(graphKey) {
        alpha.snapTo(0.55f)
        alpha.animateTo(1f, tween(450))
    }
    // Zwei-Finger-Zoom und Verschieben fuer dicht ueberlappende Routen.
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by rememberSaveable { mutableFloatStateOf(0f) }
    var panY by rememberSaveable { mutableFloatStateOf(0f) }

    val own = graph.ownCall.ifBlank { "Eigene Station" }
    val mediumColor = if (graph.medium == "UKW") HudOk else HudAccent
    val rings = linkedMapOf<String, Int>()
    graph.neighbors.forEach { if (it.call != own) rings[it.call] = 1 }
    graph.routes.forEach { route ->
        route.path.forEachIndexed { index, call ->
            if (call != own) rings[call] = minOf(rings[call] ?: 3, (index + 1).coerceAtMost(3))
        }
    }
    graph.downLinks.forEach { link ->
        listOf(link.a, link.b).forEach { if (it != own && it !in rings) rings[it] = 3 }
    }
    val routeCount = graph.routes.count { it.path.size > 1 }
    val graphEmpty = graph.neighbors.isEmpty() && graph.routes.isEmpty()
    val statusText = when {
        !graph.enabled -> "Nicht verbunden"
        else -> buildString {
            if (graph.medium.isNotBlank()) append(graph.medium).append(" · ")
            append(graph.neighbors.size)
                .append(if (graph.neighbors.size == 1) " Nachbar" else " Nachbarn")
                .append(" · ")
                .append(routeCount)
                .append(if (routeCount == 1) " Route" else " Routen")
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(HudBg)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text("← Zurück", color = HudAccent)
            }
            if (zoom > 1.01f || panX != 0f || panY != 0f) {
                TextButton(
                    onClick = {
                        zoom = 1f
                        panX = 0f
                        panY = 0f
                    },
                ) {
                    Text("Ansicht zurücksetzen", color = HudAccent)
                }
            }
        }
        Text(
            text = "Mesh-Routing",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = HudText,
        )
        Text(text = statusText, color = HudMuted)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clipToBounds()
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, gestureZoom, _ ->
                            val result = applyZoomPan(
                                zoom = zoom,
                                panX = panX,
                                panY = panY,
                                centroidX = centroid.x,
                                centroidY = centroid.y,
                                panDeltaX = pan.x,
                                panDeltaY = pan.y,
                                gestureZoom = gestureZoom,
                                width = size.width.toFloat(),
                                height = size.height.toFloat(),
                            )
                            zoom = result.zoom
                            panX = result.panX
                            panY = result.panY
                        }
                    },
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                withTransform({
                    translate(panX, panY)
                    scale(zoom, zoom, pivot = center)
                }) {
                val maxRadius = min(size.width, size.height) * 0.42f
                fun ringRadius(level: Int): Float = maxRadius * when (level) {
                    1 -> 0.46f
                    2 -> 0.73f
                    else -> 1f
                }
                val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
                for (level in 1..3) {
                    drawCircle(
                        color = HudBorder,
                        radius = ringRadius(level),
                        center = center,
                        style = Stroke(width = 1.dp.toPx(), pathEffect = dash),
                    )
                }

                val positions = mutableMapOf(own to center)
                for (level in 1..3) {
                    val nodes = rings.filterValues { it == level }.keys.sorted()
                    if (nodes.isEmpty()) continue
                    // Ringwinkel je Ebene versetzen, damit Knoten nicht hintereinander liegen.
                    val offset = level * 0.55f
                    nodes.forEachIndexed { index, call ->
                        val angle = 2 * PI * index / nodes.size - PI / 2 + offset
                        positions[call] = center + Offset(
                            (cos(angle) * ringRadius(level)).toFloat(),
                            (sin(angle) * ringRadius(level)).toFloat(),
                        )
                    }
                }

                fun edgeKey(a: String, b: String): Pair<String, String> =
                    if (a <= b) a to b else b to a

                val down = graph.downLinks.map { edgeKey(it.a, it.b) }.toSet()
                val edges = linkedMapOf<Pair<String, String>, Boolean>()
                graph.routes.forEach { route ->
                    (listOf(own) + route.path).zipWithNext().forEach { (a, b) ->
                        edges[edgeKey(a, b)] = true
                    }
                }
                graph.neighbors.forEach { edges[edgeKey(own, it.call)] = it.bidir }
                down.forEach { edges[it] = true }

                val edgeAlpha = alpha.value
                edges.forEach { (edge, solid) ->
                    val a = positions[edge.first]
                    val b = positions[edge.second]
                    if (a != null && b != null) {
                        val blocked = edge in down
                        drawLine(
                            color = if (blocked) HudErr else mediumColor.copy(alpha = edgeAlpha),
                            start = a,
                            end = b,
                            strokeWidth = (if (blocked) 2.4f else 2f).dp.toPx(),
                            pathEffect = if (solid) null else dash,
                        )
                    }
                }

                // Knoten zeichnen
                positions.forEach { (call, point) ->
                    val self = call == own
                    val nodeColor = if (self) HudAccent else mediumColor.copy(alpha = edgeAlpha)
                    if (self) {
                        drawCircle(
                            color = HudAccent.copy(alpha = 0.24f),
                            radius = (13f * pulse).dp.toPx(),
                            center = point,
                            style = Stroke(width = 1.5.dp.toPx()),
                        )
                    }
                    drawCircle(
                        color = nodeColor,
                        radius = (if (self) 8f else 6f).dp.toPx(),
                        center = point,
                    )
                }

                // Beschriftungen zuletzt mit dunkler Hinterlegung, damit Kanten keine Texte kreuzen.
                val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                positions.forEach { (call, point) ->
                    val self = call == own
                    labelPaint.color = android.graphics.Color.rgb(234, 253, 255)
                    labelPaint.textSize = (if (self) 13.5f else 11.5f).sp.toPx()
                    labelPaint.textAlign = android.graphics.Paint.Align.CENTER
                    labelPaint.isFakeBoldText = self
                    val nodeRadius = (if (self) 8f else 6f).dp.toPx()
                    val textWidth = labelPaint.measureText(call)
                    val below = point.y <= center.y + maxRadius * 0.12f
                    val baselineY = if (below) {
                        point.y + nodeRadius + 14.dp.toPx()
                    } else {
                        point.y - nodeRadius - 6.dp.toPx()
                    }
                    val half = textWidth / 2f
                    val textX = point.x.coerceIn(half + 6.dp.toPx(), size.width - half - 6.dp.toPx())
                    val padX = 4.dp.toPx()
                    val padY = 2.dp.toPx()
                    val boxTop = baselineY - labelPaint.textSize + padY / 2f
                    val boxHeight = labelPaint.textSize + padY * 1.5f
                    drawRoundRect(
                        color = HudBg.copy(alpha = 0.82f),
                        topLeft = Offset(textX - half - padX, boxTop),
                        size = Size(textWidth + padX * 2f, boxHeight),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(call, textX, baselineY, labelPaint)
                    }
                }

                if (graphEmpty && graph.enabled) {
                    val hintPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.rgb(134, 175, 196)
                        textSize = 13.sp.toPx()
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            "Noch keine Mesh-Nachbarn bekannt",
                            center.x,
                            center.y + 62.dp.toPx(),
                            hintPaint,
                        )
                    }
                }
                }
            }
        }

        Surface(
            color = HudCardGlass,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("● HAMNET", color = HudAccent, style = MaterialTheme.typography.bodySmall)
                    Text("● UKW", color = HudOk, style = MaterialTheme.typography.bodySmall)
                    Text("Ringe = Hops", color = HudMuted, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("━━ bidirektional", color = HudText.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                    Text("┄┄ nur gehört", color = HudMuted, style = MaterialTheme.typography.bodySmall)
                    Text("━━ gesperrt", color = HudErr, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Zwei Finger: zoomen und verschieben",
                    color = HudMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** Ergebnis einer Zoom-/Verschiebe-Geste (reine Rechnung, testbar). */
internal data class ZoomPanResult(val zoom: Float, val panX: Float, val panY: Float)

/**
 * Wendet eine Zwei-Finger-Geste auf den Canvas-Zustand an.
 * Der vorhandene Pan wird beim Zoomen mit dem Faktor skaliert, der Punkt unter
 * dem Gestenmittelpunkt bleibt stehen; Zoom 1..6, Pan innerhalb des Inhalts.
 */
internal fun applyZoomPan(
    zoom: Float,
    panX: Float,
    panY: Float,
    centroidX: Float,
    centroidY: Float,
    panDeltaX: Float,
    panDeltaY: Float,
    gestureZoom: Float,
    width: Float,
    height: Float,
): ZoomPanResult {
    val oldZoom = zoom.coerceAtLeast(1f)
    val newZoom = (oldZoom * gestureZoom).coerceIn(1f, 6f)
    val ratio = newZoom / oldZoom
    val deltaX = centroidX - width / 2f
    val deltaY = centroidY - height / 2f
    var nextX = panX * ratio + panDeltaX + deltaX * (1f - ratio)
    var nextY = panY * ratio + panDeltaY + deltaY * (1f - ratio)
    val maxX = (newZoom - 1f) * width / 2f
    val maxY = (newZoom - 1f) * height / 2f
    nextX = nextX.coerceIn(-maxX, maxX)
    nextY = nextY.coerceIn(-maxY, maxY)
    return ZoomPanResult(newZoom, nextX, nextY)
}
