package de.gnos.mobile.protocol.gnos

import java.util.UUID

/**
 * Empfaengt eine GNOS/1 MAIL bzw. MAILB/MAILEND ueber eine bestehende
 * Chat-Verbindung (gnos_ng/app.py on_mercury_mail, on_mercury_mail_part,
 * on_mercury_mail_end, _accept_mercury_mail, _send_mercury_mail_reply).
 *
 * Nur Empfaenger mit eigenem Grundrufzeichen werden angenommen; die App
 * leitet nicht weiter.  Die Nachricht wird als [Mail] geliefert, die Antwort
 * MAILOK msgid bzw. MAILERR grund entspricht exakt app.py.  Doppelte msgid
 * bleibt dem Aufrufer ueberlassen (RealCore.receiveMail speichert nicht
 * doppelt).  Kaputte oder unvollstaendige Bloecke fuehren nie zu einem
 * Absturz.
 */
class MercuryMailReceiver(
    private val localCall: String,
    private val send: (ByteArray) -> Unit,
    baseCalls: Set<String> = emptySet(),
    private val maxMailSize: Int = MAX_MAIL_SIZE,
) {
    /** Empfangene, gueltige Mail. */
    var onMail: ((Mail) -> Unit)? = null

    private val localBases: Set<String> = buildSet {
        add(localCall.trim().uppercase().substringBefore('-'))
        for (b in baseCalls) {
            val base = b.trim().uppercase().substringBefore('-')
            if (base.isNotEmpty()) add(base)
        }
    }

    /** Unvollstaendige Block-Mail, je msgid gesammelt. */
    private class Parts(val total: Int) {
        val chunks = HashMap<Int, ByteArray>()
        var size = 0
    }

    private val parts = HashMap<String, Parts>()

    /** GNOS/1 MAIL <b64> (einzelne, kleine Mail). */
    fun mail(arg: String) {
        val raw = try {
            b64d(arg.trim())
        } catch (_: Exception) {
            replyErr("invalid encoding")
            return
        }
        if (raw.size > maxMailSize) {
            replyErr("mail too large")
            return
        }
        accept(decodeUtf8Replace(raw))
    }

    /** GNOS/1 MAILB <mid> <seq> <total> <b64>. */
    fun mailPart(arg: String) {
        val toks = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (toks.size != 4) {
            replyErr("invalid mail block")
            return
        }
        val mid = toks[0]
        val seq: Int
        val total: Int
        val chunk: ByteArray
        try {
            seq = toks[1].toInt()
            total = toks[2].toInt()
            chunk = b64d(toks[3])
        } catch (_: Exception) {
            replyErr("invalid mail block")
            return
        }
        if (total <= 0 || total > 1024 || seq !in 0 until total) {
            replyErr("invalid block number")
            return
        }
        if (mid !in parts && parts.size >= MAX_MAIL_PARTS) {
            replyErr("too many incomplete mails")
            return
        }
        val entry = parts.getOrPut(mid) { Parts(total) }
        if (entry.total != total) {
            parts.remove(mid)
            replyErr("inconsistent block count")
            return
        }
        val old = entry.chunks[seq]
        entry.size = entry.size - (old?.size ?: 0) + chunk.size
        if (entry.size > maxMailSize) {
            parts.remove(mid)
            replyErr("mail too large")
            return
        }
        entry.chunks[seq] = chunk
        if (entry.chunks.size != total) return

        val data = ByteArray(entry.size)
        var off = 0
        for (i in 0 until total) {
            val c = entry.chunks[i] ?: return // bei validierten Bloecken ausgeschlossen
            System.arraycopy(c, 0, data, off, c.size)
            off += c.size
        }
        parts.remove(mid)
        if (data.size > maxMailSize) {
            replyErr("mail too large")
            return
        }
        accept(decodeUtf8Replace(data))
    }

    /** GNOS/1 MAILEND <mid> <total>. */
    fun mailEnd(arg: String) {
        val mid = arg.trim().split(Regex("\\s+")).firstOrNull { it.isNotEmpty() } ?: ""
        if (parts.remove(mid) != null) replyErr("mail incomplete")
    }

    private fun accept(text: String) {
        val parsed = parseEnvelope(text)
        if (parsed == null) {
            replyErr("invalid envelope")
            return
        }
        val to = parsed.to
        if (to.isNotEmpty() && !validCall(to)) {
            replyErr("invalid recipient")
            return
        }
        if (to.isNotEmpty() && to.substringBefore('-') !in localBases) {
            replyErr("not for this station")
            return
        }
        val msgid = parsed.msgid.ifEmpty { null }
        onMail?.invoke(Mail(parsed.from, to, parsed.subject, parsed.body, msgid))
        replyOk(msgid ?: UUID.randomUUID().toString().replace("-", ""))
    }

    private fun replyOk(text: String) = reply("MAILOK", text)

    private fun replyErr(text: String) = reply("MAILERR", text)

    /** Antwort wie app.py _send_mercury_mail_reply. */
    private fun reply(kind: String, text: String) {
        send(encodeUtf8("GNOS/1 $kind ${b64e(encodeUtf8(text))}\n"))
    }

    private data class Envelope(
        val from: String,
        val to: String,
        val subject: String,
        val msgid: String,
        val body: String,
    )

    /** Umschlag wie gnos_ng/app.py _parse_mail_envelope. */
    private fun parseEnvelope(text: String): Envelope? {
        val idx = text.indexOf("\n\n")
        val head = if (idx < 0) text else text.substring(0, idx)
        val body = if (idx < 0) "" else text.substring(idx + 2)
        val headers = HashMap<String, String>()
        for (line in head.split('\n')) {
            val sep = line.indexOf(':')
            if (sep < 0) continue
            headers[line.substring(0, sep).trim().lowercase()] = line.substring(sep + 1).trim()
        }
        val from = headers["from"]?.uppercase() ?: ""
        if (from.isEmpty()) return null
        return Envelope(
            from,
            headers["to"]?.uppercase() ?: "",
            headers["subject"] ?: "",
            headers["msgid"] ?: "",
            body,
        )
    }

}

/** Gleichzeitig unvollstaendige Blockmails je Verbindung (app.py). */
private const val MAX_MAIL_PARTS = 4
