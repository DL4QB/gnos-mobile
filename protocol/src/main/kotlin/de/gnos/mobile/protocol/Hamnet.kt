package de.gnos.mobile.protocol

import java.security.MessageDigest

/**
 * HAMNET-Anmeldung (bytegenau kompatibel zu gnos_ng/hamnet.py).
 *
 * Client-Seite: Nonce aus der Kennzeile lesen, HMAC-Code bilden und als
 * UI-Rahmen an ``ID`` melden; Antwortzeilen ``GNOS-HAMNET-OK``/``-ERR`` erkennen.
 */

const val HAMNET_DEFAULT_PORT = 8093
const val GREETING_PREFIX = "GNOS-HAMNET"
const val ID_DEST = "ID"
const val OK_PREFIX = "GNOS-HAMNET-OK"
const val ERR_PREFIX = "GNOS-HAMNET-ERR"

/** Nonce aus der Kennzeile (``nonce=<hex>``), sonst leer. */
fun parseNonce(text: String?): String {
    for (part in (text ?: "").split(' ', '\t', '\r', '\n')) {
        if (part.startsWith("nonce=")) return part.substring(6)
    }
    return ""
}

/**
 * HMAC-SHA256 ueber ``<nonce>|<Grundrufzeichen>``, 32 Hex-Zeichen.
 * Der Schluessel wird als UTF-8 interpretiert, der Text als ASCII (ersetzt).
 */
fun authCode(secret: String, nonce: String, call: String?): String {
    val base = (call ?: "").uppercase().substringBefore("-")
    val msg = asciiReplace("$nonce|$base")
    val digest = hmacSha256(secret.toByteArray(Charsets.UTF_8), msg)
    val hex = toHex(digest)
    return hex.substring(0, 32)
}

/**
 * HMAC-SHA256 (RFC 2104), auch mit leerem Schluessel gueltig.  Die JVM-
 * SecretKeySpec lehnt leere Schluessel ab, Python ``hmac.new(b"", ...)``
 * nicht; daher hier eine eigene, bytegenau passende Implementierung.
 */
private fun hmacSha256(key: ByteArray, msg: ByteArray): ByteArray {
    val blockSize = 64
    var k = key
    if (k.size > blockSize) k = MessageDigest.getInstance("SHA-256").digest(k)
    val padded = ByteArray(blockSize)
    System.arraycopy(k, 0, padded, 0, k.size)
    val ipad = ByteArray(blockSize)
    val opad = ByteArray(blockSize)
    for (i in 0 until blockSize) {
        ipad[i] = (padded[i].toInt() xor 0x36).toByte()
        opad[i] = (padded[i].toInt() xor 0x5C).toByte()
    }
    val md = MessageDigest.getInstance("SHA-256")
    val inner = md.digest(ipad + msg)
    return md.digest(opad + inner)
}

/**
 * UI-Rahmen, mit dem sich ein Client beim Server anmeldet
 * (``gnos <version> hamnet [auth=<code>]`` an Ziel ``ID``).
 */
fun idFrame(localCall: String, version: String = "", auth: String = ""): ByteArray {
    var text = "gnos $version hamnet".replace("  ", " ")
    if (auth.isNotEmpty()) text += " auth=$auth"
    val bytes = asciiReplace(text)
    return ui(parseCall(localCall), Address(ID_DEST), bytes).toBytes()
}

/** Erkennt eine ``GNOS-HAMNET-OK ...``-Zeile. */
fun isOkLine(line: String): Boolean = line.startsWith(OK_PREFIX)

/** Erkennt eine ``GNOS-HAMNET-ERR ...``-Zeile. */
fun isErrLine(line: String): Boolean = line.startsWith(ERR_PREFIX)

/** Erkennt die Kennzeile ``GNOS-HAMNET <call> ...``. */
fun isGreetingLine(line: String): Boolean = line.startsWith(GREETING_PREFIX)

/** ASCII-Kodierung mit Ersetzung (Python: encode("ascii", "replace")). */
private fun asciiReplace(s: String): ByteArray {
    val out = ByteArray(s.length)
    for (i in s.indices) {
        val c = s[i]
        out[i] = (if (c.code < 0x80) c.code else '?'.code).toByte()
    }
    return out
}

private fun toHex(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) sb.append(String.format("%02x", b.toInt() and 0xFF))
    return sb.toString()
}
