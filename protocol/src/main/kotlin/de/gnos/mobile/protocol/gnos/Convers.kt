package de.gnos.mobile.protocol.gnos

/**
 * Convers-Modus (GNOS/1 CONVERS ...): Zeilen bauen und auswerten.
 *
 * Entspricht gnos_ng/convers.py (gleiche Kanal-/Namensregeln und Zeilenformate).
 * Die Zeilen werden hier ohne Zeilenende geliefert; ChatSession.sendLine/
 * LineFeeder ergaenzen bzw. entfernen das Zeilenende.
 */
object Convers {

    const val DEFAULT_CHANNEL = "#gnos"

    private val CHANNEL_RE = Regex("^[#&][A-Za-z0-9_-]{1,23}$")
    private val NICK_RE = Regex("^[A-Za-z0-9_-]{1,16}$")

    /** Ausgewertete Zeile: Verb (gross) und Argumente. */
    data class Event(val verb: String, val parts: List<String>)

    /** Kanal normalisieren; null bei ungueltigem Namen (wie normalize_channel). */
    fun normalizeChannel(text: String, default: String = DEFAULT_CHANNEL): String? {
        var value = text.trim()
        if (value.isEmpty()) value = default
        if (!value.startsWith("#") && !value.startsWith("&")) value = "#$value"
        if (!CHANNEL_RE.matches(value)) return null
        return value.lowercase()
    }

    /** Namen normalisieren: ungueltige Zeichen entfernen, hoechstens 16 Zeichen. */
    fun normalizeNick(text: String, default: String = "N0CALL"): String {
        val value = text.trim()
        if (value.isEmpty()) return default
        if (NICK_RE.matches(value)) return value
        val cleaned = value.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            .take(16)
        return cleaned.ifEmpty { default }
    }

    private fun oneLine(text: String): String = text.replace("\n", " ")

    private fun line(verb: String, vararg parts: String): String {
        val list = listOf(verb.uppercase()) + parts.toList()
        return "GNOS/1 CONVERS ${list.joinToString(" ")}"
    }

    fun inviteLine(inviteId: String, channel: String, nick: String, topic: String = ""): String {
        val parts = ArrayList<String>()
        parts.add("INVITE")
        parts.add(inviteId)
        parts.add(channel)
        parts.add(nick)
        if (topic.isNotEmpty()) parts.add(oneLine(topic))
        return line(parts.removeAt(0), *parts.toTypedArray())
    }

    fun acceptLine(inviteId: String, channel: String, nick: String): String =
        line("ACCEPT", inviteId, channel, nick)

    fun declineLine(inviteId: String, reason: String = "declined"): String =
        line("DECLINE", inviteId, oneLine(reason))

    fun joinLine(channel: String, nick: String): String = line("JOIN", channel, nick)

    fun msgLine(channel: String, nick: String, text: String): String =
        line("MSG", channel, nick, oneLine(text))

    fun actionLine(channel: String, nick: String, text: String): String =
        line("ACTION", channel, nick, oneLine(text))

    fun privLine(channel: String, sender: String, target: String, text: String): String =
        line("PRIV", channel, sender, target, oneLine(text))

    fun topicLine(channel: String, topic: String): String =
        line("TOPIC", channel, oneLine(topic))

    fun leaveLine(channel: String, nick: String): String = line("LEAVE", channel, nick)

    fun whoLine(channel: String): String = line("WHO", channel)

    fun namesLine(channel: String, members: Collection<String>): String =
        line("NAMES", channel, members.sorted().joinToString(","))

    /** Zeile hinter "CONVERS " zerlegen (wie gnos_ng.convers.parse). */
    fun parse(arg: String): Event? {
        val parts = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return Event(parts[0].uppercase(), parts.drop(1))
    }
}
