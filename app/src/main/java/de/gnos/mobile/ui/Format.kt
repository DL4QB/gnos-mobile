package de.gnos.mobile.ui

import de.gnos.mobile.core.InterfaceType
import de.gnos.mobile.core.MailItem
import de.gnos.mobile.core.MailState
import de.gnos.mobile.core.PeerState
import de.gnos.mobile.radio.LinkState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM. HH:mm")

fun normalizeCallsign(input: String): String = input.trim().uppercase()

/**
 * Prueft ein Amateurfunk-Rufzeichen: 3 bis 6 Zeichen (A-Z, 0-9) und optionale SSID 0..15.
 */
fun isValidCallsign(input: String): Boolean {
    val norm = normalizeCallsign(input)
    if (norm.isEmpty()) return false
    val dashIdx = norm.indexOf('-')
    if (dashIdx < 0) {
        return isValidBaseCall(norm)
    }
    if (norm.indexOf('-', dashIdx + 1) >= 0) return false
    val base = norm.substring(0, dashIdx)
    val ssidStr = norm.substring(dashIdx + 1)
    if (!isValidBaseCall(base)) return false
    if (ssidStr.isEmpty() || !ssidStr.all { it in '0'..'9' }) return false
    val ssid = ssidStr.toIntOrNull() ?: return false
    return ssid in 0..15
}

private fun isValidBaseCall(base: String): Boolean {
    if (base.length !in 3..6) return false
    return base.all { it in 'A'..'Z' || it in '0'..'9' }
}

/**
 * Zerlegt einen Digipeater-Weg (0 bis 2 Rufzeichen, getrennt durch Komma oder Leerzeichen).
 * Liefert null bei ungueltigen Rufzeichen oder mehr als 2 Eintraegen.
 */
fun parseDigiPath(input: String): List<String>? {
    val tokens = input.split(',', ' ', '\t', '\r', '\n')
        .map { normalizeCallsign(it) }
        .filter { it.isNotEmpty() }
    if (tokens.size > 2) return null
    if (tokens.any { !isValidCallsign(it) }) return null
    return tokens
}

fun formatTime(timeMs: Long): String {
    return Instant.ofEpochMilli(timeMs)
        .atZone(ZoneId.systemDefault())
        .format(timeFormatter)
}

fun formatDateTime(timeMs: Long): String {
    return Instant.ofEpochMilli(timeMs)
        .atZone(ZoneId.systemDefault())
        .format(dateTimeFormatter)
}

fun interfaceLabel(type: InterfaceType): String = when (type) {
    InterfaceType.DIGIRIG -> "Digirig Lite"
    InterfaceType.IC7100 -> "IC-7100"
    InterfaceType.IC7300 -> "IC-7300"
    InterfaceType.IC705 -> "IC-705"
    InterfaceType.IC9700 -> "IC-9700"
    InterfaceType.YAESU991A -> "Yaesu FT-991A"
    InterfaceType.HAMNET -> "HAMNET"
}

fun linkStateLabel(state: LinkState): String = when (state) {
    is LinkState.Closed -> "Getrennt"
    is LinkState.Opening -> "Verbindet…"
    is LinkState.Ready -> "Verbunden"
    is LinkState.Error -> "Fehler: ${state.text}"
}

fun peerStateLabel(state: PeerState): String = when (state) {
    PeerState.DISCONNECTED -> "Getrennt"
    PeerState.CONNECTING -> "Verbindet…"
    PeerState.CONNECTED -> "Verbunden"
}

fun mailStateLabel(state: MailState): String = when (state) {
    MailState.RECEIVED -> "Empfangen"
    MailState.SENDING -> "Sendet…"
    MailState.SENT -> "Gesendet"
    MailState.FAILED -> "Fehlgeschlagen"
}

fun mailStateLabel(mail: MailItem): String =
    if (mail.state == MailState.SENT && mail.forwardedVia.isNotBlank()) {
        "an ${mail.forwardedVia} zur Weiterleitung übergeben"
    } else {
        mailStateLabel(mail.state)
    }
