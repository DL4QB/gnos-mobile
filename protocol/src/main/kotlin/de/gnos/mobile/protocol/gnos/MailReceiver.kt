package de.gnos.mobile.protocol.gnos

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * SMTP-Lite-Server (gnos_ng/smtp.py SmtpServer).
 *
 * Nimmt eine Nachricht je Verbindung entgegen: HELO/EHLO, MAIL FROM, RCPT TO,
 * DATA bzw. ZDATA (zlib, Groessen wie smtp.py).  Nur Empfaenger mit eigenem
 * Grundrufzeichen werden angenommen.  Die Nachricht wird als [Mail] geliefert.
 *
 * Mit [resumeStore] und [resumePeer] wird die Fortsetzung XMAILRESUME1
 * angeboten (EHLO-Antwort) und XMAIL BEGIN/BLOCK/END verarbeitet; Teilstaende
 * bleiben in [resumeStore] erhalten (gnos_ng/smtp.py _resume_command und
 * mail_transfer.py MailTransferCache).
 */
class MailReceiver(
    private val localCall: String,
    private val send: (ByteArray) -> Unit,
    baseCalls: Set<String> = emptySet(),
    private val maxMailSize: Int = MAX_MAIL_SIZE,
    private val resumeStore: ResumeStore? = null,
    private val resumePeer: String = "",
) {
    /** Empfangene Mail. */
    var onMail: ((Mail) -> Unit)? = null

    /** Hinweis nach Annahme ("Mail from X for Y: Betreff"). */
    var onNotice: ((String) -> Unit)? = null

    /** Verbindung abgeschlossen (nach QUIT oder Fehler). */
    var onFinish: (() -> Unit)? = null

    private val local = localCall.uppercase()
    private val localBase = local.substringBefore('-')
    private val localBases: Set<String> = buildSet {
        add(localBase)
        for (b in baseCalls) {
            val base = b.trim().uppercase().substringBefore('-')
            if (base.isNotEmpty()) add(base)
        }
    }

    private var state = "init"
    private var mailFrom = ""
    private var rcptTo = ""
    private var headers = mutableListOf<String>()
    private var body = mutableListOf<String>()
    private var inData = false
    private var headerDone = false
    private var dataBytes = 0
    private var dataRejected = false
    private var finished = false
    private var sentGreeting = false

    // Fortsetzung (XMAILRESUME1).
    private val resumePeerUpper = resumePeer.trim().uppercase()
    private val resumeEnabled: Boolean get() = resumeStore != null && resumePeerUpper.isNotEmpty()
    private var resumeDigest = ""

    private val buf = ByteBuf()
    private var zleft = 0
    private var zdata = ByteBuf()

    private var lastReply = ""

    /** Begruessung senden (einmal). */
    fun start() {
        if (sentGreeting) return
        sentGreeting = true
        reply("220 $local gnos-ng SMTP ready")
    }

    private fun reply(text: String) {
        lastReply = text
        send(encodeUtf8("$text\r\n"))
    }

    /** Eingehende Bytes verarbeiten (wie SmtpServer.feed). */
    fun onData(data: ByteArray) {
        var offset = 0
        while (offset < data.size && !finished) {
            if (zleft > 0) {
                val take = minOf(zleft, data.size - offset)
                zdata.write(data.copyOfRange(offset, offset + take))
                offset += take
                zleft -= take
                if (zleft == 0) finishCompressed()
                continue
            }
            val idx = indexOfByte(data, '\n'.code.toByte(), offset)
            val end = if (idx < 0) data.size else idx
            val limit = if (inData) maxMailSize + 2 else MAX_COMMAND_LINE
            if (buf.size + (end - offset) > limit) {
                buf.reset()
                headers.clear()
                body.clear()
                reply(if (inData) "552 line too large" else "500 line too long")
                finished = true
                onFinish?.invoke()
                return
            }
            buf.write(data.copyOfRange(offset, end))
            if (idx < 0) return
            var raw = buf.toByteArray()
            buf.reset()
            var rawEnd = raw.size
            while (rawEnd > 0 && raw[rawEnd - 1] == '\r'.code.toByte()) rawEnd--
            offset = idx + 1
            handleLine(decodeUtf8Replace(raw.copyOfRange(0, rawEnd)))
        }
    }

    private fun finishCompressed() {
        val packed = zdata.toByteArray()
        zdata.reset()
        val limit = minOf(MAX_ZPLAIN, maxMailSize)
        val plain: ByteArray
        try {
            plain = zlibInflate(packed, limit)
        } catch (_: Exception) {
            state = "helo"
            reply("451 bad compressed data")
            return
        }
        val lines = decodeUtf8Replace(plain).split("\n")
        val cut = lines.indexOf("")
        headers = (if (cut >= 0) lines.subList(0, cut) else lines).toMutableList()
        body = (if (cut >= 0) lines.subList(cut + 1, lines.size) else emptyList()).toMutableList()
        finishMessage()
    }

    private fun handleLine(line: String) {
        if (finished) return
        if (inData) {
            if (line == ".") {
                if (dataRejected) {
                    inData = false
                    state = "helo"
                    reply("552 message too large")
                } else {
                    finishMessage()
                }
                return
            }
            if (dataRejected) return
            var l = line
            if (l.startsWith("..")) l = l.substring(1)
            dataBytes += l.toByteArray().size + 1
            if (dataBytes > maxMailSize) {
                dataRejected = true
                headers.clear()
                body.clear()
            } else if (!headerDone) {
                if (l == "") headerDone = true else headers.add(l)
            } else {
                body.add(l)
            }
            return
        }

        val upper = line.uppercase()
        when {
            upper.startsWith("HELO") || upper.startsWith("EHLO") -> {
                state = "helo"
                val cap = if (resumeEnabled) " $SMTP_RESUME_CAP" else ""
                reply("250 $local gnos-ng $ZCAP$cap")
            }
            upper.startsWith("MAIL FROM:") -> {
                if (state != "helo" && state != "mail") {
                    reply("503 HELO first")
                    return
                }
                mailFrom = parseMailFrom(line)
                state = "mail"
                reply("250 sender ok")
            }
            upper.startsWith("RCPT TO:") -> {
                if (state != "mail") {
                    reply("503 MAIL FROM first")
                    return
                }
                rcptTo = parseRcpt(line)
                if (!validCall(rcptTo)) {
                    reply("550 invalid recipient")
                    state = "helo"
                    return
                }
                val base = rcptTo.substringBefore('-')
                if (base !in localBases) {
                    reply("550 no such user here")
                    state = "helo"
                    return
                }
                state = "rcpt"
                reply("250 recipient ok")
            }
            upper == "DATA" -> {
                if (state != "rcpt") {
                    reply("503 RCPT TO first")
                    return
                }
                state = "data"
                inData = true
                headerDone = false
                dataBytes = 0
                dataRejected = false
                headers = mutableListOf()
                body = mutableListOf()
                reply("354 end with <CRLF>.<CRLF>")
            }
            upper.startsWith("ZDATA ") -> {
                if (state != "rcpt") {
                    reply("503 RCPT TO first")
                    return
                }
                val size = upper.substring(6).trim().toIntOrNull()
                if (size == null || size !in 1..MAX_ZDATA) {
                    reply("501 bad size")
                    return
                }
                state = "data"
                zdata.reset()
                zleft = size
                reply("354 send $size bytes")
            }
            upper == "RSET" -> {
                state = "helo"
                mailFrom = ""
                rcptTo = ""
                reply("250 reset")
            }
            upper.startsWith("XMAIL ") -> {
                if (!resumeEnabled) reply("500 command not recognized")
                else resumeCommand(line.substring(6))
            }
            upper == "NOOP" -> reply("250 ok")
            upper == "QUIT" -> {
                reply("221 bye")
                finished = true
                onFinish?.invoke()
            }
            else -> reply("500 command not recognized")
        }
    }

    private fun finishMessage() {
        inData = false
        var subject = ""
        var msgid: String? = null
        var headerFrom = ""
        var path = ""
        for (header in headers) {
            val key = header.substringBefore(':').trim().lowercase()
            val value = if (':' in header) header.substringAfter(':') else ""
            when (key) {
                "subject" -> subject = value.trim()
                "message-id" -> msgid = value.trim().trim('<', '>')
                "from" -> headerFrom = headerCall(value)
                "path" -> path = value.split(",").filter { it.trim().isNotEmpty() }
                    .joinToString(",") { it.trim().uppercase() }
            }
        }
        val sender = when {
            headerFrom.isNotEmpty() -> headerFrom
            mailFrom.isNotEmpty() -> mailFrom
            else -> "UNKNOWN"
        }
        val bodyText = body.joinToString("\n")
        if (rcptTo.isEmpty()) {
            reply("550 no recipient")
            state = "helo"
            return
        }
        if (!validCall(rcptTo)) {
            reply("550 invalid recipient")
            state = "helo"
            return
        }
        reply("250 message accepted")
        onNotice?.invoke("Mail from $sender for $rcptTo: ${subject.ifEmpty { "(no subject)" }}")
        onMail?.invoke(Mail(from = sender, to = rcptTo, subject = subject, body = bodyText, msgid = msgid))
        state = "done"
        body.clear()
        headers.clear()
    }

    private fun indexOfByte(data: ByteArray, b: Byte, from: Int): Int {
        for (i in from until data.size) if (data[i] == b) return i
        return -1
    }

    /** Fortsetzung: XMAIL BEGIN/BLOCK/END (gnos_ng/smtp.py _resume_command). */
    private fun resumeCommand(command: String) {
        if (state != "rcpt" && state != "rdata") {
            reply("503 RCPT TO first")
            return
        }
        val store = resumeStore ?: return
        val scope = "smtp:$resumePeerUpper:$mailFrom:$rcptTo"
        val parts = command.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        try {
            when {
                parts.size == 4 && parts[0] == "BEGIN" -> {
                    val digest = parts[1]
                    val total = parts[2].toIntOrNull()
                        ?: throw IllegalArgumentException("invalid mail resume command")
                    val offset = store.begin(scope, digest, total, parts[3], maxMailSize)
                    resumeDigest = digest
                    state = "rdata"
                    reply("354 RESUME $digest $offset")
                }
                parts.size == 4 && parts[0] == "BLOCK" && parts[1] == resumeDigest -> {
                    val offset = parts[2].toIntOrNull()
                        ?: throw IllegalArgumentException("invalid mail resume command")
                    val newLen = store.append(scope, parts[1], offset, parts[3])
                    reply("250 BLOCK ${parts[1]} $newLen")
                }
                parts.size == 2 && parts[0] == "END" && parts[1] == resumeDigest -> {
                    val plain = store.finish(scope, parts[1], maxMailSize)
                    val lines = decodeUtf8Replace(plain).split("\n")
                    val cut = lines.indexOf("")
                    headers = (if (cut >= 0) lines.subList(0, cut) else lines).toMutableList()
                    body = (if (cut >= 0) lines.subList(cut + 1, lines.size) else emptyList()).toMutableList()
                    finishMessage()
                    if (lastReply.startsWith("250")) store.completed(scope, parts[1])
                }
                else -> throw IllegalArgumentException("invalid mail resume command")
            }
        } catch (e: IllegalArgumentException) {
            reply("451 ${e.message ?: "invalid mail resume command"}")
        } catch (e: Exception) {
            reply("451 mail transfer storage failed")
        }
    }

    private fun parseMailFrom(line: String): String =
        line.substringAfter(':').trim().trim('<', '>').substringBefore('@').uppercase()

    private fun parseRcpt(line: String): String =
        line.substringAfter(':').trim().trim('<', '>').uppercase()

    private fun headerCall(value: String): String {
        var token = value.trim().substringBefore(' ').trim('<', '>')
        token = token.substringBefore('@').uppercase()
        return if (validCall(token)) token else ""
    }

    /**
     * zlib-Entpackung mit Groessenbegrenzung (gnos_ng/smtp.py _finish_compressed).
     * Wirft bei abgeschnittenem oder zu grossem Ergebnis.
     */
    private fun zlibInflate(data: ByteArray, maxOut: Int): ByteArray {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = inflater.inflate(buffer)
            if (n == 0) {
                if (inflater.finished()) break
                if (inflater.needsInput()) throw DataFormatException("truncated")
                if (inflater.needsDictionary()) throw DataFormatException("needs dictionary")
                break
            }
            out.write(buffer, 0, n)
            total += n
            if (total > maxOut) throw DataFormatException("too large")
        }
        if (!inflater.finished()) throw DataFormatException("truncated")
        inflater.end()
        return out.toByteArray()
    }
}
