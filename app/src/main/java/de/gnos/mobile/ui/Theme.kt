package de.gnos.mobile.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Design 01 "Quantum HUD": Tiefschwarz mit Cyan, Radar-Orb und Glasflaechen.
// Bisherige Palette und Oberflaeche liegen in docs/design-alt-2026-12/.
val HudNavBg = Color(0xFF050B12)
val HudNavActive = Color(0xFF0C2233)
val HudNavText = Color(0xFFB8E6F5)
val HudNavHead = Color(0xFF5E8CA3)
val HudBg = Color(0xFF030B12)
val HudCard = Color(0xFF07121B)
val HudBorder = Color(0xFF12405A)
val HudText = Color(0xFFEAFDFF)
val HudMuted = Color(0xFF86AFC4)
val HudAccent = Color(0xFF2BE3FF)
val HudAccentText = Color(0xFF021015)
val HudAccentSoft = Color(0xFF0A2635)
// Zusaetzliche Flaechen fuer Karten und Tab-Leiste (Design 01)
val HudCardGlass = Color(0xB807121B)
val HudAccentLine = Color(0x522BE3FF)
val HudGridLine = Color(0x0D2BE3FF)
val HudOk = Color(0xFF3DFFA0)
val HudOkBg = Color(0xFF062419)
// Hervorgehobener Verbunden-Zustand (Lichtrot, passend zum HUD)
val HudConnected = Color(0xFFFF6B6B)
val HudConnectedText = Color(0xFFFFA6A6)
val HudConnectedBg = Color(0x30FF5C6C)
val HudConnectedLine = Color(0xB8FF6B6B)
// Neue Ereignisse in der Tab-Leiste (Signalorange, abweichend vom Cyan)
val HudAlert = Color(0xFFFF9F43)
val HudAlertBg = Color(0x40FF8A2B)
val HudAlertLine = Color(0xB8FF9F43)
val HudWarn = Color(0xFFFFC94A)
val HudWarnBg = Color(0xFF261C05)
val HudErr = Color(0xFFFF5C7A)
val HudErrBg = Color(0xFF2A0812)
val HudOnErr = Color(0xFF190308)
val HudNeutral = Color(0xFFA9C4D3)
val HudNeutralBg = Color(0xFF0D1C27)
val HudInputBg = Color(0xFF040C13)

// Monitorfarben aus gnos-ng app.css ([data-theme="dark"]) und hud.css (--mon-bg)
val HudMonBg = Color(0xFF02070B)
val HudMonTx = Color(0xFF5FD7FF)
val HudMonCtl = Color(0xFFFFD75F)
val HudMonData = Color(0xFF87D787)
val HudMonUi = Color(0xFFF0F0F0)
val HudMonSys = Color(0xFF9A9A9A)
val HudMonMesh = Color(0xFFE08CFF)
val HudMonMeshErr = Color(0xFFFF8787)
val HudMonErr = Color(0xFFFF8787)
val HudMonBroadcast = Color(0xFFFFD75F)
val HudMonBeacon = Color(0xFFE0C080)
val HudMonFake = Color(0xFF8FB2E8)

@Immutable
data class GnosExtraColors(
    val border: Color = HudBorder,
    val inputBg: Color = HudInputBg,
    val ok: Color = HudOk,
    val okBg: Color = HudOkBg,
    val warn: Color = HudWarn,
    val warnBg: Color = HudWarnBg,
    val err: Color = HudErr,
    val errBg: Color = HudErrBg,
    val neutral: Color = HudNeutral,
    val neutralBg: Color = HudNeutralBg,
    val monBg: Color = HudMonBg,
    val monTx: Color = HudMonTx,
    val monCtl: Color = HudMonCtl,
    val monData: Color = HudMonData,
    val monUi: Color = HudMonUi,
    val monSys: Color = HudMonSys,
    val monMesh: Color = HudMonMesh,
    val monMeshErr: Color = HudMonMeshErr,
    val monErr: Color = HudMonErr,
    val monBroadcast: Color = HudMonBroadcast,
    val monBeacon: Color = HudMonBeacon,
    val monFake: Color = HudMonFake,
)

// Stationsfarben .stn-c0 .. .stn-c9 aus gnos-ng (pages-extra.css, [data-ui="hud"])
@Immutable
data class StationColor(
    val fg: Color,
    val bg: Color,
    val border: Color,
)

private val StationPalette = listOf(
    StationColor(Color(0xFF5CE1FF), Color(0x172BE3FF), Color(0xFF2BE3FF)),
    StationColor(Color(0xFF48F0E0), Color(0x1748F0E0), Color(0xFF36D8C8)),
    StationColor(Color(0xFF7AA6FF), Color(0x177AA6FF), Color(0xFF5E8EF5)),
    StationColor(Color(0xFFBD93FF), Color(0x17BD93FF), Color(0xFFA675F5)),
    StationColor(Color(0xFFE58BFF), Color(0x17E58BFF), Color(0xFFCF6EEB)),
    StationColor(Color(0xFFFFC14D), Color(0x17FFC14D), Color(0xFFF0AC30)),
    StationColor(Color(0xFFFFAA5C), Color(0x17FFAA5C), Color(0xFFED9140)),
    StationColor(Color(0xFF66C7FF), Color(0x1766C7FF), Color(0xFF4BB5F2)),
    StationColor(Color(0xFF9E9EFF), Color(0x179E9EFF), Color(0xFF8080F5)),
    StationColor(Color(0xFF33E6CC), Color(0x1733E6CC), Color(0xFF25CCAE)),
)

/** Stabile Farbnummer aus dem Grundrufzeichen, gleiche FNV-1a-Zuordnung wie in gnos-ng. */
internal fun stationColorIndex(call: String?): Int? {
    val base = call?.trim()?.uppercase()?.substringBefore("-").orEmpty()
    if (base.isEmpty()) return null
    var h = 2166136261u
    for (ch in base) {
        h = (h xor ch.code.toUInt()) * 16777619u
    }
    return (h % 10u).toInt()
}

/** Stationsfarbe fuer einen Absender; null bei leerem Rufzeichen. */
fun stationColor(call: String?): StationColor? =
    stationColorIndex(call)?.let { StationPalette[it] }

val LocalGnosColors = staticCompositionLocalOf { GnosExtraColors() }

object GnosTheme {
    val colors: GnosExtraColors
        @Composable
        get() = LocalGnosColors.current
}

// HUD ist immer dunkel; es gibt kein helles Schema.
private val HudDarkColorScheme = darkColorScheme(
    primary = HudAccent,
    onPrimary = HudAccentText,
    primaryContainer = HudAccentSoft,
    onPrimaryContainer = HudText,
    secondary = HudNavText,
    onSecondary = HudAccentText,
    secondaryContainer = HudNavActive,
    onSecondaryContainer = HudAccent,
    tertiary = HudWarn,
    onTertiary = HudAccentText,
    tertiaryContainer = HudWarnBg,
    onTertiaryContainer = HudWarn,
    background = HudBg,
    onBackground = HudText,
    surface = HudCard,
    onSurface = HudText,
    surfaceVariant = HudNeutralBg,
    onSurfaceVariant = HudMuted,
    surfaceContainerLowest = HudMonBg,
    surfaceContainerLow = HudInputBg,
    surfaceContainer = HudNavBg,
    surfaceContainerHigh = HudCard,
    surfaceContainerHighest = HudNavActive,
    outline = HudBorder,
    outlineVariant = HudBorder,
    error = HudErr,
    onError = HudOnErr,
    errorContainer = HudErrBg,
    onErrorContainer = HudErr,
)

// Design 01: weiche, moderne Radien fuer Karten, Dialoge und Felder
private val HudShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(11.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun GnosHudTheme(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalGnosColors provides GnosExtraColors()) {
        MaterialTheme(
            colorScheme = HudDarkColorScheme,
            shapes = HudShapes,
            content = content,
        )
    }
}
