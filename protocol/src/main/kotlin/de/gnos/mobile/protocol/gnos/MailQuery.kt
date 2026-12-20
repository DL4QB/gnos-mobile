package de.gnos.mobile.protocol.gnos

/**
 * Postfrage an den Forwarder (gnos_ng/app.py MAILQ/MAILQA).
 *
 * Die App fragt mit "GNOS/1 MAILQ <eigenes Rufzeichen>" an und liest die
 * Antwort "GNOS/1 MAILQA <n>" (Anzahl wartender Mails).
 */
object MailQuery {

    const val MAILQ = "GNOS/1 MAILQ"
    const val MAILQA = "GNOS/1 MAILQA"

    /** Anfragezeile bauen ("GNOS/1 MAILQ <call>"). */
    fun query(call: String): String = "$MAILQ $call"

    /**
     * Antwort auswerten.  Liefert die Anzahl, oder null, wenn die Zeile keine
     * MAILQA-Antwort ist.  Eine unlesbare Anzahl ergibt 0 (wie app.py).
     */
    fun parse(line: String): Int? {
        val words = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < 2 || words[1] != "MAILQA") return null
        return try {
            words[2].toInt()
        } catch (_: Exception) {
            0
        }
    }
}
