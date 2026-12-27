package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Codec2Audio
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Groesste Dateigroesse im 1:1-Chat (10 kB). */
const val MAX_CHAT_FILE_BYTES = 10 * 1024

/** Erlaubte Endungen fuer Textdateien im 1:1-Chat (Sprachnachrichten .c2 separat). */
val CHAT_TEXT_EXTENSIONS = setOf(
    "txt", "text", "md", "markdown", "csv", "tsv", "log", "json", "xml",
    "ini", "cfg", "conf", "yaml", "yml", "nmea", "htm", "html",
)

fun chatTextExtension(name: String): String =
    name.trim().substringAfterLast('.', "").lowercase()

fun isTextChatFileName(name: String): Boolean =
    chatTextExtension(name) in CHAT_TEXT_EXTENSIONS

/** Prueft, ob der Inhalt plausibel UTF-8-Text ohne Binaerzeichen ist. */
fun isTextChatBytes(data: ByteArray): Boolean {
    if (data.isEmpty()) return false
    val text = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data))
            .toString()
    } catch (_: Exception) {
        return false
    }
    return text.codePoints().allMatch { cp ->
        cp == 9 || cp == 10 || cp == 12 || cp == 13 ||
            (cp >= 32 && cp != 127 && cp !in 128..159)
    }
}

/** Nur Textdateien bis 10 kB oder gueltige Codec2-Sprachnachrichten (.c2). */
fun isAllowedChatFile(name: String, data: ByteArray): Boolean {
    if (data.isEmpty() || data.size > MAX_CHAT_FILE_BYTES) return false
    if (Codec2Audio.isChatVoice(name, data)) return true
    return isTextChatFileName(name) && isTextChatBytes(data)
}

fun chatFileRejectReason(name: String, data: ByteArray): String? = when {
    data.isEmpty() -> "Datei ist leer"
    data.size > MAX_CHAT_FILE_BYTES -> "Datei zu gross (${data.size} > $MAX_CHAT_FILE_BYTES Byte)"
    !isAllowedChatFile(name, data) -> "Nur Textdateien (max. 10 kB) sind im Chat erlaubt"
    else -> null
}
