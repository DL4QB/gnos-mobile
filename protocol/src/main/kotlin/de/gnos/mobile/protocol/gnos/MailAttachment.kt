package de.gnos.mobile.protocol.gnos

import java.nio.charset.StandardCharsets

/**
 * Kleiner Dateianhang im weiterleitbaren Mailtext, bytegenau kompatibel zu
 * gnos_ng/mail_attachment.py.
 *
 * Base85 (wie Python ``base64.b85encode``) haelt auch 50 kB Binaerdaten unter
 * dem 64-KiB-Limit der Mail.  Alte Stationen speichern den Text unveraendert
 * und leiten ihn weiter.  Fehlerhafte oder fremde Anhangdaten bleiben beim
 * Entpacken als Originaltext sichtbar.
 */

const val MAX_ATTACHMENT = 50000
const val ATTACHMENT_MARKER = "\n\nGNOS-ATTACHMENT/1 "
const val ATTACHMENT_END = "\nGNOS-ATTACHMENT-END"

/** Entpackter Anhang. */
data class Attachment(
    val name: String,
    val size: Int,
    val data: ByteArray,
)

private const val B85_ALPHABET =
    "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz!#$%&()*+-;<=>?@^_`{|}~"

private val B85_DECODE: IntArray = run {
    val table = IntArray(128) { -1 }
    for ((i, c) in B85_ALPHABET.withIndex()) table[c.code] = i
    table
}

/**
 * Anhang-Dateiname wie gnos_ng/mail_attachment.py filename(): ohne
 * Pfadanteile, ohne Steuerzeichen, hoechstens 240 UTF-8-Byte.  Wirft bei
 * ungueltigem Namen.
 */
fun attachmentFilename(value: String): String {
    var name = value.replace("\\", "/").substringAfterLast('/')
    name = name.filter { it.code >= 32 && it.code != 127 }.trim()
    if (name.isEmpty() || name == "." || name == ".." ||
        name.toByteArray(StandardCharsets.UTF_8).size > 240
    ) {
        throw IllegalArgumentException("Invalid attachment filename.")
    }
    return name
}

/** Base85 kodieren (Python ``base64.b85encode``, ohne Padding). */
fun b85encode(data: ByteArray): String {
    val sb = StringBuilder()
    var i = 0
    while (i < data.size) {
        var word = 0L
        for (j in 0 until 4) {
            word = word * 256 + if (i < data.size) (data[i].toInt() and 0xFF) else 0
            i++
        }
        val digits = CharArray(5)
        var w = word
        for (k in 4 downTo 0) {
            digits[k] = B85_ALPHABET[(w % 85).toInt()]
            w /= 85
        }
        sb.append(digits)
    }
    val padding = (4 - data.size % 4) % 4
    return if (padding == 0) sb.toString() else sb.substring(0, sb.length - padding)
}

/** Base85 dekodieren (Python ``base64.b85decode``); null bei Fehler. */
fun b85decode(text: String): ByteArray? {
    val padding = (5 - text.length % 5) % 5
    val total = text.length + padding
    val out = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < total) {
        var acc = 0L
        for (j in 0 until 5) {
            val c = if (i + j < text.length) text[i + j].code else '~'.code
            val v = if (c < 128) B85_DECODE[c] else -1
            if (v < 0) return null
            acc = acc * 85 + v
        }
        if (acc > 0xFFFFFFFFL) return null
        for (k in 3 downTo 0) {
            out.write(((acc ushr (k * 8)) and 0xFF).toInt())
        }
        i += 5
    }
    val result = out.toByteArray()
    return if (padding == 0) result else result.copyOfRange(0, result.size - padding)
}

/**
 * Anhang an einen Mailtext anhaengen (mail_attachment.py pack).
 * [data] sind die Rohdaten (max. [MAX_ATTACHMENT] Byte).  Wirft bei zu
 * grossen Daten oder ungueltigem Namen.
 */
fun packAttachment(body: String, name: String, data: ByteArray): String {
    if (data.size > MAX_ATTACHMENT) {
        throw IllegalArgumentException("Attachment exceeds 50 kB (50,000 bytes).")
    }
    val safeName = attachmentFilename(name)
    val sha = sha256Hex(data)
    val meta = "{\"name\": ${jsonString(safeName)}, \"size\": ${data.size}, \"sha256\": \"$sha\"}"
    val payload = b85encode(data).chunked(100).joinToString("\n")
    return body + ATTACHMENT_MARKER + meta + "\n" + payload + ATTACHMENT_END
}

/**
 * Anhang aus einem Mailtext entnehmen (mail_attachment.py unpack).
 * Liefert (Text, Anhang); bei fehlerhaften oder fremden Daten bleibt der
 * Text unveraendert und der Anhang ist null.
 */
fun unpackAttachment(body: String): Pair<String, Attachment?> {
    val idx = body.lastIndexOf(ATTACHMENT_MARKER)
    if (idx < 0) return Pair(body, null)
    val tail = body.substring(idx + ATTACHMENT_MARKER.length)
    val trimmed = trimCrLf(tail)
    if (!trimmed.endsWith(ATTACHMENT_END)) return Pair(body, null)
    val inner = trimmed.substring(0, trimmed.length - ATTACHMENT_END.length)
    val nl = inner.indexOf('\n')
    if (nl < 0) return Pair(body, null)
    val header = inner.substring(0, nl)
    val payload = inner.substring(nl + 1)
    if (header.length > 1600 || payload.length > 65000) return Pair(body, null)
    val meta = parseMetaJson(header) ?: return Pair(body, null)
    val name = try {
        attachmentFilename(meta.first)
    } catch (_: Exception) {
        return Pair(body, null)
    }
    val encoded = payload.replace("\r", "").replace("\n", "")
    if (!encoded.all { it.code in 0x21..0x7E }) return Pair(body, null)
    val data = b85decode(encoded) ?: return Pair(body, null)
    if (data.size > MAX_ATTACHMENT || data.size.toLong() != meta.second ||
        sha256Hex(data) != meta.third
    ) {
        return Pair(body, null)
    }
    return Pair(body.substring(0, idx), Attachment(name, data.size, data))
}

private fun trimCrLf(s: String): String {
    var end = s.length
    while (end > 0 && (s[end - 1] == '\r' || s[end - 1] == '\n')) end--
    return s.substring(0, end)
}

/** JSON-String wie ``json.dumps(..., ensure_ascii=True)``. */
private fun jsonString(s: String): String {
    val sb = StringBuilder("\"")
    for (c in s) {
        when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\b' -> sb.append("\\b")
            c == '\u000C' -> sb.append("\\f")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c.code < 0x20 || c.code >= 0x7F -> sb.append("\\u").append(hex4(c.code))
            else -> sb.append(c)
        }
    }
    sb.append("\"")
    return sb.toString()
}

private fun hex4(n: Int): String {
    val hex = "0123456789abcdef"
    val sb = StringBuilder(4)
    for (shift in 12 downTo 0 step 4) sb.append(hex[(n ushr shift) and 0xF])
    return sb.toString()
}

/** Minimaler JSON-Parser fuer das Meta-Objekt (name, size, sha256). */
private fun parseMetaJson(header: String): Triple<String, Long, String>? {
    val obj = JsonParser(header).parseObject() ?: return null
    val name = obj["name"] as? String ?: return null
    val size = obj["size"] as? Long ?: return null
    val sha = obj["sha256"] as? String ?: return null
    return Triple(name, size, sha)
}

private class JsonParser(private val s: String) {
    private var i = 0

    fun parseObject(): Map<String, Any>? {
        ws()
        if (i >= s.length || s[i] != '{') return null
        i++
        val map = LinkedHashMap<String, Any>()
        ws()
        if (i < s.length && s[i] == '}') {
            i++
            return map
        }
        while (true) {
            ws()
            val key = string() ?: return null
            ws()
            if (i >= s.length || s[i] != ':') return null
            i++
            ws()
            val value = value() ?: return null
            map[key] = value
            ws()
            if (i >= s.length) return null
            when (s[i]) {
                ',' -> i++
                '}' -> {
                    i++
                    return map
                }
                else -> return null
            }
        }
    }

    private fun value(): Any? {
        if (i >= s.length) return null
        return when {
            s[i] == '"' -> string()
            s[i] == '-' || s[i].isDigit() -> number()
            else -> null
        }
    }

    private fun number(): Any? {
        val start = i
        if (i < s.length && s[i] == '-') i++
        if (i >= s.length || !s[i].isDigit()) return null
        while (i < s.length && s[i].isDigit()) i++
        return s.substring(start, i).toLongOrNull()
    }

    private fun string(): String? {
        if (i >= s.length || s[i] != '"') return null
        i++
        val sb = StringBuilder()
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> {
                    i++
                    return sb.toString()
                }
                c == '\\' -> {
                    i++
                    if (i >= s.length) return null
                    when (val e = s[i]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 >= s.length) return null
                            val hex = s.substring(i + 1, i + 5).toIntOrNull(16) ?: return null
                            sb.append(hex.toChar())
                            i += 4
                        }
                        else -> return null
                    }
                    i++
                }
                c.code < 0x20 -> return null
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return null
    }

    private fun ws() {
        while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\r' || s[i] == '\n')) i++
    }
}
