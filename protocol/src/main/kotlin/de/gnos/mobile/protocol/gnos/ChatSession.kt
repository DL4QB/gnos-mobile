package de.gnos.mobile.protocol.gnos

/**
 * Zeilenprotokoll der App-Schicht ueber einer bestehenden AX.25-Verbindung
 * (gnos_ng/app.py ChatProtocol, reduziert auf die benoetigten Befehle).
 *
 * HELLO wird gesendet und ausgewertet (Faehigkeiten), CHAT gesendet und
 * empfangen.  NOTICE wird wie in gnos-ng als Hinweis gemeldet.  MAIL bzw.
 * MAILB/MAILEND werden an [MercuryMailReceiver] weitergereicht und dort mit
 * MAILOK/MAILERR beantwortet.  Unbekannte GNOS/1-Zeilen (MESH, UKW, MAILX,
 * FBIN, BBSYNC, ...) werden ignoriert.  Klartext ohne GNOS/1-Praefix wird
 * als empfangener Text gemeldet.
 */
class ChatSession(
    private val localCall: String,
    private val host: String,
    private val peer: String,
    private val send: (ByteArray) -> Unit,
    private val helloCaps: String = HELLO_CAPS,
) {
    /** Empfangener HELLO: Gegenstelle, Rufzeichen, Host und Faehigkeiten. */
    data class Hello(val call: String, val host: String, val caps: Set<String>)

    /** Rueckruf bei GNOS/1 HELLO (peer ist die Gegenstelle der Verbindung). */
    var onHello: ((peer: String, hello: Hello) -> Unit)? = null

    /** Rueckruf bei CHAT bzw. NOTICE (NOTICE kommt als "[note] ..."). */
    var onChat: ((peer: String, text: String) -> Unit)? = null

    /** Rueckruf bei GNOS/1 TYPING (Gegenstelle schreibt gerade). */
    var onTyping: ((peer: String) -> Unit)? = null

    /** Rueckruf bei angenommener GNOS/1 MAIL (MAIL bzw. MAILB/MAILEND). */
    var onMail: ((Mail) -> Unit)? = null

    /** Rueckrufe fuer Dateiuebertragungen (FILE, FDATA, FEND, FACK). */
    var onFileStart: ((String) -> Unit)? = null
    var onFileData: ((String) -> Unit)? = null
    var onFileEnd: ((String) -> Unit)? = null
    var onFileAck: ((String) -> Unit)? = null

    /** Rueckruf bei GNOS/1 CONVERS (Argument nach "CONVERS "). */
    var onConvers: ((peer: String, arg: String) -> Unit)? = null

    /** Rueckruf bei GNOS/1 BCSYNC (Argument nach "BCSYNC "). */
    var onBcsync: ((peer: String, arg: String) -> Unit)? = null

    /** Rueckruf bei GNOS/1 IMGSYNC (Argument nach "IMGSYNC "). */
    var onImgsync: ((peer: String, arg: String) -> Unit)? = null

    /** Rueckruf bei GNOS/1 MESHSYNC (Argument nach "MESHSYNC "). */
    var onMeshsync: ((peer: String, arg: String) -> Unit)? = null

    private val mailReceiver = MercuryMailReceiver(localCall, send).also {
        it.onMail = { mail -> onMail?.invoke(mail) }
    }

    private val lines = LineFeeder()

    /** Eigenes HELLO senden (Standard caps=zlib,box). */
    fun sendHello() {
        send(encodeUtf8("GNOS/1 HELLO $localCall $host $helloCaps\n"))
    }

    /** Chatzeile an die Gegenstelle senden. */
    fun sendChat(text: String) {
        send(encodeUtf8("GNOS/1 CHAT $text\n"))
    }

    /** Kurzes Schreib-Signal (nur wenn Gegenstelle das Cap "typing" meldet). */
    fun sendTyping() {
        send(encodeUtf8("GNOS/1 TYPING\n"))
    }

    /** Fertige GNOS/1-Zeile (ohne Zeilenende) senden, z. B. CONVERS oder BCSYNC. */
    fun sendLine(line: String) {
        send(encodeUtf8("$line\n"))
    }

    /** Eingehende Bytes verarbeiten (beliebig gestueckelt). */
    fun onData(data: ByteArray) {
        lines.feed(data) { handle(it) }
    }

    private fun handle(line: String) {
        if (line.startsWith("GNOS/1 ")) {
            val rest = line.substring(7)
            val cmd = rest.substringBefore(' ').uppercase()
            val arg = if (' ' in rest) rest.substringAfter(' ') else ""
            when (cmd) {
                "HELLO" -> onHello?.invoke(peer, parseHello(arg))
                "CHAT" -> onChat?.invoke(peer, arg)
                "TYPING" -> onTyping?.invoke(peer)
                "NOTICE" -> onChat?.invoke(peer, "[note] $arg")
                "MAIL" -> mailReceiver.mail(arg)
                "MAILB" -> mailReceiver.mailPart(arg)
                "MAILEND" -> mailReceiver.mailEnd(arg)
                "FILE" -> onFileStart?.invoke(arg)
                "FDATA" -> onFileData?.invoke(arg)
                "FEND" -> onFileEnd?.invoke(arg)
                "FACK" -> onFileAck?.invoke(arg)
                "CONVERS" -> onConvers?.invoke(peer, arg)
                "BCSYNC" -> onBcsync?.invoke(peer, arg)
                "IMGSYNC" -> onImgsync?.invoke(peer, arg)
                "MESHSYNC" -> onMeshsync?.invoke(peer, arg)
                else -> { /* unbekannte GNOS/1-Zeile ignorieren */ }
            }
        } else {
            onChat?.invoke(peer, line)
        }
    }

    private fun parseHello(arg: String): Hello {
        val words = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        val caps = mutableSetOf<String>()
        val it = words.iterator()
        while (it.hasNext()) {
            val w = it.next()
            if (w.lowercase().startsWith("caps=")) {
                for (c in w.substring(5).lowercase().split(',')) {
                    if (c.isNotEmpty()) caps.add(c)
                }
                it.remove()
            }
        }
        val call = words.getOrNull(0) ?: ""
        val host = words.getOrNull(1) ?: ""
        return Hello(call, host, caps)
    }
}
