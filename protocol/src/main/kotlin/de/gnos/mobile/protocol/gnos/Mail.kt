package de.gnos.mobile.protocol.gnos

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Gemeinsame Datentypen und Hilfsfunktionen der GNOS-Anwendungsschicht.
 *
 * Reine JDK-Implementierung, bytegenau kompatibel zu gnos_ng (app.py, smtp.py,
 * files.py, meshcom.py).  Keine Coroutinen, kein Bezug zur Verbindungsschicht.
 */

/** Eine Mail: die Felder, die die App kennt (gnos_ng/mail.py Message, gekuerzt). */
data class Mail(
    val from: String,
    val to: String,
    val subject: String,
    val body: String,
    val msgid: String? = null,
)

// Groessen wie in gnos_ng/app.py und gnos_ng/smtp.py.
const val MAIL_CHUNK = 2048
const val MAX_MAIL_SIZE = 65536
const val MAX_MAIL_FRAME = 4096
const val MAX_COMMAND_LINE = 16 * 1024
const val MAX_ZDATA = 256 * 1024
const val MAX_ZPLAIN = 1024 * 1024
const val ZCAP = "XZLIB"

// Faehigkeiten im HELLO: nur was die App wirklich unterstuetzt.
const val HELLO_CAPS = "caps=zlib,box,typing"

// Rufzeichen-Regel wie gnos_ng/meshcom.py _CALL_RE.
private val CALL_RE = Regex("^(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[0-9])[A-Z0-9]{2,7}(-[0-9]{1,2})?$")

/** Gueltiges Rufzeichen (mit oder ohne SSID) nach der MeshCom-Regel. */
fun validCall(call: String): Boolean = CALL_RE.matches(call.uppercase())

private const val MAX_EMAIL_ADDRESS = 254
private val EMAIL_LOCAL_RE = Regex(
    """^[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*$""",
)
private val EMAIL_LABEL_RE = Regex("""^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$""")
private val EMAIL_TLD_RE = Regex("""^[A-Za-z]{2,63}$""")

/**
 * Empfaenger normalisieren: Rufzeichen gross, E-Mail-Adressen klein.
 * Die Kurzform `rufzeichen@darc` wird zu `rufzeichen@darc.de` ergaenzt.
 */
fun normalizeMailRecipient(input: String): String {
    val text = input.trim()
    if ('@' !in text) return text.uppercase()
    val at = text.indexOf('@')
    val local = text.substring(0, at).lowercase()
    var domain = text.substring(at + 1).lowercase().trimEnd('.')
    if (domain == "darc") domain = "darc.de"
    return "$local@$domain"
}

/** Plausible E-Mail-Adresse (wie gnos-ng mailgw/address.py); nie Leerzeichen oder Steuerzeichen. */
fun isEmailAddress(text: String): Boolean {
    val addr = text.trim().lowercase()
    if (addr.isEmpty() || addr.length > MAX_EMAIL_ADDRESS) return false
    if (addr.any { it.code < 32 || it.code == 127 || it.isWhitespace() }) return false
    val at = addr.indexOf('@')
    if (at <= 0 || at != addr.lastIndexOf('@') || at == addr.length - 1) return false
    val local = addr.substring(0, at)
    val domain = addr.substring(at + 1)
    if (!EMAIL_LOCAL_RE.matches(local)) return false
    val labels = domain.split('.')
    if (labels.size < 2 || labels.any { !EMAIL_LABEL_RE.matches(it) }) return false
    return EMAIL_TLD_RE.matches(labels.last())
}

/** Gueltiger Mail-Empfaenger: Rufzeichen oder E-Mail-Adresse. */
fun validMailRecipient(input: String): Boolean {
    val norm = normalizeMailRecipient(input)
    return if ('@' in norm) isEmailAddress(norm) else validCall(norm)
}

/** Betreff einer Funk-Mail an das Internet-Gateway, wie gnos-ng mailgw.forward_subject. */
fun gatewayForwardSubject(address: String, subject: String): String =
    "[GATEWAY] $address: ${subject.trim().ifBlank { "(no subject)" }}"

/** base64url ohne Padding (gnos_ng/files.py b64e). */
fun b64e(data: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(data)

/** base64url mit Padding-Ergaenzung (gnos_ng/files.py b64d). */
fun b64d(text: String): ByteArray {
    val pad = "=".repeat((4 - text.length % 4) % 4)
    return Base64.getUrlDecoder().decode(text + pad)
}

private val UTF8_DECODER = StandardCharsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPLACE)
    .onUnmappableCharacter(CodingErrorAction.REPLACE)

/** UTF-8-Dekodierung mit Ersetzung (Python decode("utf-8", "replace")). */
fun decodeUtf8Replace(bytes: ByteArray): String =
    UTF8_DECODER.decode(ByteBuffer.wrap(bytes)).toString()

/** UTF-8-Kodierung. */
fun encodeUtf8(text: String): ByteArray = text.toByteArray(StandardCharsets.UTF_8)

/**
 * Wachsender Byte-Puffer zum Sammeln eines eingehenden Datenstroms.
 */
internal class ByteBuf(initial: Int = 1024) {
    private var buf = ByteArray(initial)
    var size = 0
        private set

    val isEmpty: Boolean get() = size == 0

    fun write(data: ByteArray) {
        if (size + data.size > buf.size) {
            var cap = buf.size
            while (cap < size + data.size) cap = cap * 2
            buf = buf.copyOf(cap)
        }
        System.arraycopy(data, 0, buf, size, data.size)
        size += data.size
    }

    operator fun get(i: Int): Byte = buf[i]

    fun indexOf(b: Int, from: Int = 0): Int {
        for (i in from until size) if (buf[i].toInt() and 0xFF == b) return i
        return -1
    }

    fun copyRange(from: Int, to: Int): ByteArray = buf.copyOfRange(from, to)

    fun consume(n: Int) {
        if (n >= size) {
            size = 0
            return
        }
        System.arraycopy(buf, n, buf, 0, size - n)
        size -= n
    }

    fun reset() {
        size = 0
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/**
 * Zerlegt einen beliebig gestueckelten Bytestrom in Textzeilen.
 *
 * Zeilenenden: LF, CR+LF oder einzelnes CR (wie ChatProtocol.feed in app.py).
 * Ein CR am Pufferende merkt sich das zugehoerige LF fuer den naechsten Block.
 */
internal class LineFeeder {
    private val buf = ByteBuf()
    private var skipLf = false

    fun feed(data: ByteArray, onLine: (String) -> Unit) {
        buf.write(data)
        while (true) {
            if (skipLf) {
                if (buf.isEmpty) break
                skipLf = false
                if (buf[0].toInt() == '\n'.code) {
                    buf.consume(1)
                    continue
                }
            }
            val iLf = buf.indexOf('\n'.code)
            val iCr = buf.indexOf('\r'.code)
            val end = when {
                iLf < 0 -> iCr
                iCr < 0 -> iLf
                else -> minOf(iLf, iCr)
            }
            if (end < 0) break
            val lineBytes = buf.copyRange(0, end)
            val sep = buf[end].toInt()
            buf.consume(end + 1)
            if (sep == '\r'.code) {
                if (buf.isEmpty) skipLf = true
                else if (buf[0].toInt() == '\n'.code) buf.consume(1)
            }
            onLine(decodeUtf8Replace(lineBytes))
        }
        if (buf.size > 8192) buf.reset()
    }
}
