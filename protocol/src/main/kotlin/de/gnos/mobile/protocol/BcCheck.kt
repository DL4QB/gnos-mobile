package de.gnos.mobile.protocol

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pruefziffer fuer Rundrufe (``GNOS/1 BROADCAST``), bytegenau kompatibel zu
 * gnos_ng/bccheck.py.
 *
 * ``check`` liefert ``ok``, ``none`` (aeltere Version) oder ``bad`` (verwerfen).
 */

private const val SALT = "gnos-ng/bc/1:4f1c9a"
const val NONCES = 10
private val TAIL = Regex(" ~(\\d{4})$")

private fun code(call: String, text: String, nonce: Int): String {
    val raw = "$SALT|$nonce|${call.trim().uppercase()}|$text".toByteArray(Charsets.UTF_8)
    val digest = MessageDigest.getInstance("SHA-256").digest(raw)
    val hex = toHex(digest).substring(0, 8)
    val value = hex.toLong(16) % 10000
    return String.format("%04d", value)
}

/** Text mit angehaengter Pruefziffer `` ~NNNN``. */
fun bcSign(call: String, text: String, nonce: Int? = null): String {
    val n = nonce ?: SecureRandom().nextInt(NONCES)
    return "$text ~${code(call, text, n)}"
}

/** Trennt die Pruefziffer ab: (Text, Ziffern oder null). */
fun bcSplit(msg: String): Pair<String, String?> {
    val m = TAIL.find(msg)
    if (m == null) return Pair(msg, null)
    return Pair(msg.substring(0, m.range.first), m.groupValues[1])
}

/** Ergebnis von [bcCheck]. */
enum class BcResult { OK, NONE, BAD }

/** Prueft einen empfangenen Rundruftext (nach dem Rufzeichen). */
fun bcCheck(call: String, msg: String): Pair<BcResult, String> {
    val (text, digits) = bcSplit(msg)
    if (digits == null) return Pair(BcResult.NONE, msg)
    for (n in 0 until NONCES) {
        if (code(call, text, n) == digits) return Pair(BcResult.OK, text)
    }
    return Pair(BcResult.BAD, text)
}

private fun toHex(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) sb.append(String.format("%02x", b.toInt() and 0xFF))
    return sb.toString()
}
