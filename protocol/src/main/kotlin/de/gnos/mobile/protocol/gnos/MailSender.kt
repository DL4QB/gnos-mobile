package de.gnos.mobile.protocol.gnos

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Versendet eine Mail als GNOS/1 MAIL bzw. MAILB/MAILEND ueber die bestehende
 * Chat-Verbindung und wertet die Antworten MAILOK/MAILERR aus.
 *
 * Entspricht gnos_ng/app.py _build_mail_envelope und _mercury_send_mail_inner.
 * Die base64-Kodierung der MAIL/MAILB-Nutzlast ist urlsafe ohne Padding
 * (files.py b64e).  Zusaetzlich kann mit [sendMail] (resume=true) der Weg mit
 * Fortsetzung gewaehlt werden: MAILX BEGIN/BLOCK/END mit Standard-base64 und
 * SHA-256 (mail_transfer.py send_blocks), sobald die Gegenstelle die
 * Faehigkeit "mailresume1" gemeldet hat.
 */
class MailSender(
    private val localCall: String,
    private val send: (ByteArray) -> Unit,
) {
    /** Ergebnis der Zustellung: MAILOK (true) bzw. MAILERR (false, Grund). */
    var onResult: ((ok: Boolean, detail: String) -> Unit)? = null

    private val lines = LineFeeder()
    private var expectedMsgId: String? = null

    // Fortsetzung (mailresume1): MAILX/MAILRES.
    private var resumeActive = false
    private var resumeWire = ByteArray(0)
    private var resumeDigest = ""
    private var resumeOffset = 0
    private var resumeExpect = 0

    /**
     * Mail senden.  Liefert false, wenn die Mail zu gross ist (nicht gesendet).
     * Das Ergebnis kommt asynchron ueber [onResult], sobald MAILOK/MAILERR
     * eingeht.  Mit [resume]=true wird der Weg mit Fortsetzung benutzt; die
     * Gegenstelle muss die Faehigkeit "mailresume1" gemeldet haben.
     */
    fun sendMail(
        mail: Mail,
        path: String = "",
        created: Long = System.currentTimeMillis() / 1000,
        resume: Boolean = false,
    ): Boolean {
        val raw = encodeUtf8(buildEnvelope(mail, path, created))
        if (raw.size > MAX_MAIL_SIZE) {
            onResult?.invoke(false, "mail too large (${raw.size} > $MAX_MAIL_SIZE bytes)")
            return false
        }
        expectedMsgId = mail.msgid
        if (resume) return startResume(raw)
        if (raw.size <= MAIL_CHUNK) {
            send(encodeUtf8("GNOS/1 MAIL ${b64e(raw)}\n"))
        } else {
            val mid = (mail.msgid ?: UUID.randomUUID().toString().replace("-", "")).replace(" ", "")
            val total = (raw.size + MAIL_CHUNK - 1) / MAIL_CHUNK
            for (seq in 0 until total) {
                val from = seq * MAIL_CHUNK
                val to = minOf(raw.size, from + MAIL_CHUNK)
                val frame = encodeUtf8("GNOS/1 MAILB $mid $seq $total ${b64e(raw.copyOfRange(from, to))}\n")
                if (frame.size > MAX_MAIL_FRAME) {
                    onResult?.invoke(false, "mail block too large for the transport")
                    return false
                }
                send(frame)
            }
            send(encodeUtf8("GNOS/1 MAILEND $mid $total\n"))
        }
        return true
    }

    /** Fortsetzung beginnen: BEGIN senden und auf 354 RESUME warten. */
    private fun startResume(raw: ByteArray): Boolean {
        val packed = zlibCompress(raw)
        val codec = if (packed.size + 16 < raw.size) "zlib" else "plain"
        val wire = if (codec == "zlib") packed else raw
        resumeWire = wire
        resumeDigest = sha256Hex(wire)
        resumeOffset = 0
        resumeExpect = 0
        resumeActive = true
        send(encodeUtf8("GNOS/1 MAILX BEGIN $resumeDigest ${wire.size} $codec\n"))
        return true
    }

    /** Eingehende Bytes verarbeiten; erkennt GNOS/1 MAILRES, MAILOK und MAILERR. */
    fun onData(data: ByteArray) {
        lines.feed(data) { line ->
            if (!line.startsWith("GNOS/1 ")) return@feed
            val rest = line.substring(7)
            val cmd = rest.substringBefore(' ').uppercase()
            val arg = if (' ' in rest) rest.substringAfter(' ') else ""
            when (cmd) {
                "MAILRES" -> if (resumeActive) handleResumeReply(arg)
                "MAILOK" -> handleOk(arg)
                "MAILERR" -> handleErr(arg)
                else -> { /* andere Zeilen ignorieren */ }
            }
        }
    }

    /** MAILRES-Antwort (urlsafe b64, Inhalt "354 RESUME ..." bzw. "250 BLOCK ..."). */
    private fun handleResumeReply(arg: String) {
        val text = try {
            decodeUtf8Replace(b64d(arg.trim()))
        } catch (_: Exception) {
            return
        }
        val parts = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size == 4 && parts[0] == "354" && parts[1] == "RESUME" -> {
                if (parts[2] != resumeDigest) return
                val offset = parts[3].toIntOrNull()
                if (offset == null || offset !in 0..resumeWire.size) {
                    onResult?.invoke(false, "invalid mail resume offset")
                    return
                }
                resumeOffset = offset
                sendNextBlock()
            }
            parts.size == 4 && parts[0] == "250" && parts[1] == "BLOCK" -> {
                if (parts[2] != resumeDigest) return
                val ack = parts[3].toIntOrNull()
                if (ack == null || ack != resumeExpect) {
                    onResult?.invoke(false, "invalid mail block acknowledgement")
                    return
                }
                resumeOffset = ack
                sendNextBlock()
            }
            parts.isNotEmpty() && (parts[0] == "451" || parts[0] == "554" || parts[0] == "550") -> {
                onResult?.invoke(false, text.substringAfter(' ').ifEmpty { text })
            }
        }
    }

    /** Einen Block senden oder, wenn alles bestaetigt ist, mit END abschliessen. */
    private fun sendNextBlock() {
        if (resumeOffset >= resumeWire.size) {
            send(encodeUtf8("GNOS/1 MAILX END $resumeDigest\n"))
            return
        }
        val from = resumeOffset
        val to = minOf(resumeWire.size, from + RESUME_CHUNK)
        val block = resumeWire.copyOfRange(from, to)
        resumeExpect = to
        send(encodeUtf8("GNOS/1 MAILX BLOCK $resumeDigest $from ${b64std(block)}\n"))
    }

    /** Mail-Umschlag bauen (gnos_ng/app.py _build_mail_envelope). */
    fun buildEnvelope(mail: Mail, path: String = "", created: Long = System.currentTimeMillis() / 1000): String {
        val subject = mail.subject.replace("\r", " ").replace("\n", " ")
        val date = formatDate(created)
        var body = mail.body.replace("\r\n", "\n")
        if (!body.endsWith("\n")) body += "\n"
        val extra = if (path.isNotEmpty()) "Path: $path\n" else ""
        return "From: ${mail.from}\nTo: ${mail.to}\nSubject: $subject\nMsgid: ${mail.msgid ?: ""}\nDate: $date\n$extra\n$body"
    }

    private fun handleOk(arg: String) {
        resumeActive = false
        var replyId = ""
        try {
            replyId = decodeUtf8Replace(b64d(arg.trim()))
        } catch (_: Exception) {
            replyId = ""
        }
        val expected = expectedMsgId
        if (expected != null && replyId.isNotEmpty() && replyId != expected) {
            val stripped = replyId.trim().trimStart('-')
            if (!(stripped.isNotEmpty() && stripped.all { it.isDigit() })) return
        }
        onResult?.invoke(true, "delivered")
    }

    private fun handleErr(arg: String) {
        resumeActive = false
        var reason = "delivery error"
        try {
            reason = decodeUtf8Replace(b64d(arg.trim()))
        } catch (_: Exception) {
            reason = "delivery error"
        }
        onResult?.invoke(false, reason)
    }

    private fun formatDate(created: Long): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss +0000", Locale.ENGLISH)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(created * 1000))
    }
}
