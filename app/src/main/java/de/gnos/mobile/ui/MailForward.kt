package de.gnos.mobile.ui

import de.gnos.mobile.core.MailItem
import de.gnos.mobile.protocol.gnos.unpackAttachment

/** Betreff einer weitergeleiteten Mail; ein vorhandenes Fwd:/Wg: bleibt stehen. */
internal fun forwardSubject(subject: String): String {
    val clean = subject.replace("\r", " ").replace("\n", " ").trim()
    if (clean.isEmpty()) return "Fwd:"
    val lower = clean.lowercase()
    return if (lower.startsWith("fwd:") || lower.startsWith("wg:")) clean else "Fwd: $clean"
}

/** Text einer weitergeleiteten Mail mit Kopfzeilen; der Anhang bleibt separat. */
internal fun forwardBody(mail: MailItem): String {
    val (plainText, _) = unpackAttachment(mail.body)
    val trimmed = plainText.replace("\r\n", "\n").trimEnd()
    val originalSubject = mail.subject.replace("\r", " ").replace("\n", " ").trim()
    val header = buildString {
        append("\n\n----- Weitergeleitete Nachricht -----\n")
        append("Von: ${mail.from}\n")
        append("An: ${mail.to}\n")
        append("Datum: ${formatDateTime(mail.timeMs)}\n")
        append("Betreff: ${if (originalSubject.isEmpty()) "(kein Betreff)" else originalSubject}\n\n")
    }
    return header + trimmed
}
