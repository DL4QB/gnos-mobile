package de.gnos.mobile.protocol.gnos

import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Dateiuebertragung im 1:1-Chat, bytegenau kompatibel zu gnos_ng/files.py und
 * dem Dateiteil von gnos_ng/app.py.
 *
 * Zeilenprotokoll (wie Chat/SMTP):
 *
 *     GNOS/1 FILE  <id> <size> <sha256> <name_b64> [zlib:<csize>]
 *     GNOS/1 FDATA <id> <seq> <chunk_b64>
 *     GNOS/1 FEND  <id>
 *     GNOS/1 FACK  <id> OK|ERR <meldung_b64> [START|END]
 *
 * Das optionale fuenfte Feld ``zlib:<csize>`` kennzeichnet einen zlib-
 * komprimierten Strom: die FDATA-Bloecke enthalten dann csize komprimierte
 * Byte, size/sha256 beziehen sich auf das Original.  Die App meldet ``zlib``
 * (nicht ``fbin``), sendet also immer komprimiert und Base64-gepackt; FBIN
 * (binaere Bloecke) wird hier nicht unterstuetzt.
 *
 * Es gibt keine Threads und keine internen Timer: Wiederholung und
 * Zeitgrenzen steuert der Aufrufer, indem er [FileSendSession.tick] mit der
 * aktuellen Zeit aufruft.  Der Empfaenger [FileReceiver] ist eine reine
 * Zustandsmaschine, die Zeilen verarbeitet und FACK-Antworten erzeugt; die
 * empfangenen Dateidaten werden im Speicher gesammelt und ueber einen
 * Rueckruf geliefert (die App legt sie selbst ab).
 *
 * Kaputte oder unvollstaendige Eingaben fuehren nie zu einem Absturz.
 */

// Groessen wie gnos_ng/files.py.
const val MAX_FILE_CHUNK = 512
const val FILE_MAX_SIZE = 1024 * 1024

/** Von Windows reservierte Namen (gnos_ng/files.py WIN_RESERVED). */
val WIN_RESERVED: Set<String> = setOf(
    "CON", "PRN", "AUX", "NUL",
    "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
    "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
)

/** Transfer-Kennung: 8 bis 32 Hex-Ziffern (gnos_ng/files.py TRANSFER_RE). */
private val TRANSFER_RE = Regex("[0-9a-f]{8,32}")

/** Erlaubte FACK-Phasen (gnos_ng/files.py ACK_PHASES). */
val ACK_PHASES: Set<String> = setOf("START", "END")

/**
 * Sicherer Dateiname ohne Pfadanteile und ohne ADS-/Geraetenamen
 * (gnos_ng/files.py safe_filename).  Auf POSIX trennt ``Path(name).name`` nur
 * an ``/``; ein Rueckschlag ``\`` wird wie ein ungueltiges Zeichen ersetzt.
 */
fun safeFilename(name: String): String {
    var n = name.trimEnd('/').substringAfterLast('/')   // Path(name).name
    n = n.replace("\u0000", "")
    n = stripWhitespace(n)
    n = n.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_")
    n = n.trimEnd(' ', '.')
    val stem = n.split(".")[0].uppercase()
    if (n.isEmpty() || n == "." || n == ".." || stem in WIN_RESERVED) {
        n = "transfer.bin"
    }
    return n
}

/** Python-kompatibles ``str.strip()`` (entfernt Unicode-Whitespace). */
private fun stripWhitespace(s: String): String {
    var start = 0
    var end = s.length
    while (start < end && isPySpace(s[start])) start++
    while (end > start && isPySpace(s[end - 1])) end--
    return s.substring(start, end)
}

/** Whitespace wie Python ``str.isspace()``. */
private fun isPySpace(c: Char): Boolean = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ', '\u0085', '\u00A0', '\u1680',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000' -> true
    in '\u001C'..'\u001F' -> true
    in '\u2000'..'\u200A' -> true
    else -> false
}

/** Geparster FILE-Kopf ohne Kompressionslaenge (gnos_ng/files.py parse_start). */
data class FileStart(
    val transferId: String,
    val size: Int,
    val sha256: String,
    val filename: String,
)

/** Geparster FILE-Kopf inklusive Kompressionslaenge (parse_start_ex). */
data class FileStartEx(
    val transferId: String,
    val size: Int,
    val sha256: String,
    val filename: String,
    val wireSize: Int,      // -1 = unkomprimiert
)

/** FILE-Kopf auswerten; null bei kaputter Zeile. */
fun parseStart(arg: String): FileStart? {
    val ex = parseStartEx(arg) ?: return null
    return FileStart(ex.transferId, ex.size, ex.sha256, ex.filename)
}

/** FILE-Kopf auswerten inklusive ``zlib:<csize>`` (parse_start_ex). */
fun parseStartEx(arg: String): FileStartEx? {
    val parts = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.size != 4 && parts.size != 5) return null
    var wire = -1
    if (parts.size == 5) {
        val idx = parts[4].indexOf(':')
        val enc = if (idx < 0) parts[4] else parts[4].substring(0, idx)
        val csizeS = if (idx < 0) "" else parts[4].substring(idx + 1)
        if (enc.lowercase() != "zlib") return null
        wire = csizeS.toIntOrNull() ?: return null
        if (wire < 0) return null
    }
    val tid = parts[0]
    val size = parts[1].toIntOrNull() ?: return null
    val sha = parts[2].lowercase()
    val name = try {
        decodeUtf8Replace(b64d(parts[3]))
    } catch (_: Exception) {
        return null
    }
    if (!TRANSFER_RE.matches(tid)) return null
    if (size < 0) return null
    return FileStartEx(tid, size, sha, name, wire)
}

/** Geparste FACK-Zeile (gnos_ng/files.py parse_ack_phase). */
data class FileAck(
    val transferId: String,
    val ok: Boolean,
    val message: String,
    val phase: String?,      // START, END oder null
)

/** FACK-Zeile auswerten; null bei kaputter Zeile. */
fun parseAckPhase(arg: String): FileAck? {
    val parts = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.size < 2) return null
    val tid = parts[0]
    val status = parts[1].uppercase()
    var message = ""
    var phase: String? = null
    if (parts.size >= 3) {
        message = try {
            decodeUtf8Replace(b64d(parts[2]))
        } catch (_: Exception) {
            parts[2]
        }
    }
    if (parts.size >= 4 && parts[3].uppercase() in ACK_PHASES) {
        phase = parts[3].uppercase()
    }
    return FileAck(tid, status == "OK", message, phase)
}

/** FACK-Zeile ohne Phase auswerten. */
fun parseAck(arg: String): FileAck? {
    val ack = parseAckPhase(arg) ?: return null
    return FileAck(ack.transferId, ack.ok, ack.message, null)
}

/** FACK-Antwort bauen (gnos_ng/files.py ack_line). */
fun ackLine(tid: String, ok: Boolean, message: String = "", phase: String? = null): String {
    val status = if (ok) "OK" else "ERR"
    if (ok && phase in ACK_PHASES) {
        val text = b64e(encodeUtf8(message.ifEmpty { "ok" }))
        return "GNOS/1 FACK $tid $status $text $phase"
    }
    return "GNOS/1 FACK $tid $status ${b64e(encodeUtf8(message))}"
}

/**
 * Sende-Seite: eine Datei zerlegen und die Zeilen erzeugen (files.py
 * FileSender).  Liest die Daten aus dem Speicher (die App hat die Datei
 * bereits geladen), komprimiert und bildet FILE-/FDATA-/FEND-Zeilen.
 */
class FileSender(
    val data: ByteArray,
    val filename: String,
    val transferId: String = randomTransferId(),
    chunkSize: Int = 200,
    val compress: Boolean = true,
    val maxSize: Int = FILE_MAX_SIZE,
) {
    val size: Int
    val sha256: String
    val payload: ByteArray
    val compressed: Boolean
    val wireSize: Int
    val totalChunks: Int
    private val blockSize: Int

    init {
        if (data.size > maxSize) {
            throw IllegalArgumentException("file too large (${data.size} > $maxSize bytes)")
        }
        size = data.size
        sha256 = sha256Hex(data)
        compressed = compress
        payload = if (compress) zlibCompressLevel(data, 9) else data
        wireSize = payload.size
        blockSize = maxOf(16, minOf(MAX_FILE_CHUNK, chunkSize))
        totalChunks = (wireSize + blockSize - 1) / blockSize
    }

    /** GNOS/1 FILE-Kopfzeile. */
    fun startLine(): String {
        val line = "GNOS/1 FILE $transferId $size $sha256 ${b64e(encodeUtf8(filename))}"
        return if (compressed) "$line zlib:$wireSize" else line
    }

    /** Rohdaten des Blocks [seq] (komprimierter Strom). */
    fun chunk(seq: Int): ByteArray {
        val from = seq * blockSize
        val to = minOf(wireSize, from + blockSize)
        return payload.copyOfRange(from, to)
    }

    /** GNOS/1 FDATA-Zeile fuer Block [seq]. */
    fun dataLine(seq: Int): String = "GNOS/1 FDATA $transferId $seq ${b64e(chunk(seq))}"

    /** GNOS/1 FEND-Zeile. */
    fun endLine(): String = "GNOS/1 FEND $transferId"
}

/**
 * Sende-Zustandsmaschine ohne Threads.  Der Aufrufer
 *
 *  1. ruft [start] (sendet den FILE-Kopf),
 *  2. ruft periodisch [tick] mit der aktuellen Zeit auf,
 *  3. reicht eingehende FACK-Zeilen an [onAck] weiter.
 *
 * Zeitgrenzen: der Kopf wird nach Ablauf von [startTimeoutMs] hoechstens
 * [maxStartAttempts] mal wiederholt; nach dem FEND wartet die Maschine
 * [endTimeoutMs] auf die END-Bestaetigung.  Fortschritt und Ergebnis kommen
 * ueber [onProgress] bzw. [onDone].
 */
class FileSendSession(
    val sender: FileSender,
    private val send: (ByteArray) -> Unit,
    private val startTimeoutMs: Long = 120_000L,
    private val endTimeoutMs: Long = 900_000L,
    private val maxStartAttempts: Int = 2,
) {
    enum class Phase { IDLE, WAIT_START, SENDING, WAIT_END, DONE }

    var phase: Phase = Phase.IDLE
        private set

    /** Fortschritt in komprimierten Byte (gesendet, gesamt). */
    var onProgress: ((sent: Int, total: Int) -> Unit)? = null

    /** Abschluss: ok = true bei Erfolg, sonst Fehlergrund. */
    var onDone: ((ok: Boolean, detail: String) -> Unit)? = null

    private var attempt = 0
    private var deadlineMs = 0L
    private var deadlinePending = false

    val transferId: String get() = sender.transferId

    /** Kopf senden und auf Annahme warten. */
    fun start(nowMs: Long) {
        if (phase != Phase.IDLE) return
        attempt = 1
        deadlineMs = nowMs + startTimeoutMs
        deadlinePending = false
        phase = Phase.WAIT_START
        send(encodeUtf8(sender.startLine() + "\n"))
    }

    /** Eingehende GNOS/1 FACK-Zeile (nur das Argument nach "FACK "). */
    fun onAck(arg: String) {
        val ack = parseAckPhase(arg) ?: return
        if (ack.transferId != transferId) return
        when (phase) {
            Phase.WAIT_START -> {
                if (!ack.ok) {
                    finish(false, ack.message.ifEmpty { "peer refused the file" })
                    return
                }
                if (ack.phase == "END") return // gehoert nicht hierher
                accept()
            }
            Phase.WAIT_END -> {
                if (ack.ok && ack.phase == "END") {
                    finish(true, ack.message.ifEmpty { "sent" })
                } else if (!ack.ok) {
                    finish(false, ack.message.ifEmpty { "peer reports an error" })
                }
                // OK ohne END-Phase: verspaetete Annahme, ignorieren.
            }
            else -> { /* ignorieren */ }
        }
    }

    /** Zeitgetakteter Schritt: Wiederholung und Zeitgrenzen. */
    fun tick(nowMs: Long) {
        if (deadlinePending) {
            deadlineMs = nowMs + endTimeoutMs
            deadlinePending = false
        }
        when (phase) {
            Phase.WAIT_START -> {
                if (nowMs >= deadlineMs) {
                    if (attempt < maxStartAttempts) {
                        attempt++
                        deadlineMs = nowMs + startTimeoutMs
                        send(encodeUtf8(sender.startLine() + "\n"))
                    } else {
                        finish(false, "timeout waiting for the file to be accepted")
                    }
                }
            }
            Phase.WAIT_END -> {
                if (nowMs >= deadlineMs) {
                    finish(false, "timeout waiting for the final confirmation")
                }
            }
            else -> { /* nichts */ }
        }
    }

    /** Es warten noch Rahmen auf den Versand: Zeitgrenze erst danach laufen lassen. */
    fun hold(nowMs: Long) {
        if (phase != Phase.WAIT_END) return
        deadlineMs = nowMs + endTimeoutMs
        deadlinePending = false
    }

    /** Uebertragung vorzeitig abbrechen. */
    fun cancel(reason: String = "aborted") = finish(false, reason)

    private fun accept() {
        phase = Phase.SENDING
        var sent = 0
        val total = sender.wireSize
        for (seq in 0 until sender.totalChunks) {
            send(encodeUtf8(sender.dataLine(seq) + "\n"))
            sent = minOf(total, sent + sender.chunk(seq).size)
            onProgress?.invoke(sent, total)
        }
        send(encodeUtf8(sender.endLine() + "\n"))
        phase = Phase.WAIT_END
        deadlinePending = true
    }

    private fun finish(ok: Boolean, detail: String) {
        if (phase == Phase.DONE) return
        phase = Phase.DONE
        onDone?.invoke(ok, detail)
    }
}

/**
 * Empfaengt eine Datei (files.py FileReceiver, im Speicher statt auf Platte).
 *
 * Zeilen: [start] (FILE), [data] (FDATA) und [end] (FEND).  FACK-Antworten
 * werden ueber den ``send``-Rueckruf verschickt.  Ablehnung ist ueber
 * [autoAccept] (pauschal) und [acceptFilter] (je Datei) moeglich; es wird
 * dann ein passendes ``FACK <id> ERR <grund>`` gesendet.
 */
class FileReceiver(
    private val send: (ByteArray) -> Unit,
    private val maxSize: Int = FILE_MAX_SIZE,
    private val autoAccept: Boolean = true,
    private val receiveDir: String = "",
    private val existing: (String) -> Boolean = { false },
    private val contentFilter: ((filename: String, data: ByteArray) -> String?)? = null,
) {
    /** Empfangene, gepruefte Datei. */
    data class ReceivedFile(
        val transferId: String,
        val filename: String,
        val size: Int,
        val sha256: String,
        val data: ByteArray,
    )

    /** Datei angenommen (Name, Originalgroesse). */
    var onAccepted: ((filename: String, size: Int) -> Unit)? = null

    /** Fortschritt (Name, empfangene Byte, erwartete Byte). */
    var onProgress: ((filename: String, received: Int, total: Int) -> Unit)? = null

    /** Datei vollstaendig empfangen und geprueft. */
    var onFinished: ((ReceivedFile) -> Unit)? = null

    /** Datei abgelehnt/abgebrochen (Name, Grund). */
    var onRefused: ((filename: String, reason: String) -> Unit)? = null

    /** Zusaetzliche Ablehnung je Datei: Rueckgabe = Grund, null = annehmen. */
    var acceptFilter: ((FileStartEx) -> String?)? = null

    private class Transfer(
        val transferId: String,
        val filename: String,
        val size: Int,
        val sha256: String,
        val wireSize: Int,
    ) {
        val buf = ByteBuf()
        var received = 0
        var expectedSeq = 0
        var lastActivityMs = System.currentTimeMillis()
        val expected: Int get() = if (wireSize >= 0) wireSize else size
    }

    private val transfers = HashMap<String, Transfer>()
    private val aborted = HashSet<String>()
    private val reserved = HashSet<String>()

    /** GNOS/1 FILE-Zeile verarbeiten (Argument nach "FILE "). */
    fun start(arg: String) {
        val parsed = parseStartEx(arg)
        if (parsed == null) {
            // Ungueltiger Kopf: keine Antwort (wie app.py on_file_start).
            return
        }
        val name = safeFilename(parsed.filename)
        if (!autoAccept) {
            sendAck(parsed.transferId, false, "automatic acceptance disabled")
            onRefused?.invoke(name, "automatic acceptance disabled")
            return
        }
        acceptFilter?.let { filter ->
            val reason = filter(parsed)
            if (reason != null) {
                sendAck(parsed.transferId, false, reason)
                onRefused?.invoke(name, reason)
                return
            }
        }
        val existingTr = transfers[parsed.transferId]
        if (existingTr != null) {
            if (existingTr.size == parsed.size && existingTr.sha256 == parsed.sha256 &&
                existingTr.filename == name && existingTr.wireSize == parsed.wireSize
            ) {
                sendAck(parsed.transferId, true, "transfer already active (idempotent)", "START")
            } else {
                sendAck(parsed.transferId, false, "transfer ID already active with other data")
            }
            return
        }
        if (parsed.size > maxSize || parsed.wireSize > maxSize) {
            sendAck(parsed.transferId, false, "file too large (${parsed.size} > $maxSize)")
            onRefused?.invoke(name, "file too large")
            return
        }
        aborted.remove(parsed.transferId)
        val finalName = reservePath(name)
        transfers[parsed.transferId] = Transfer(
            parsed.transferId, finalName, parsed.size, parsed.sha256, parsed.wireSize,
        )
        val msg = if (parsed.wireSize >= 0) {
            "$finalName (${parsed.size} bytes, compressed ${parsed.wireSize} bytes)"
        } else {
            "$finalName (${parsed.size} bytes)"
        }
        sendAck(parsed.transferId, true, msg, "START")
        onAccepted?.invoke(finalName, parsed.size)
    }

    /** GNOS/1 FDATA-Zeile verarbeiten (Argument nach "FDATA "). */
    fun data(arg: String) {
        val tid = arg.trim().split(Regex("\\s+")).firstOrNull { it.isNotEmpty() } ?: ""
        if (tid in aborted) return
        val ok = store(arg)
        if (!ok.second) {
            val name = progressName(tid)
            abort(tid)
            sendAck(tid, false, ok.first)
            onRefused?.invoke(name, ok.first)
            return
        }
        val p = progress(tid) ?: return
        onProgress?.invoke(p.first, p.second, p.third)
    }

    /** GNOS/1 FEND-Zeile verarbeiten (Argument nach "FEND "). */
    fun end(arg: String) {
        val tid = arg.trim()
        val name = progressName(tid)
        val (file, error) = finish(tid)
        if (file != null) {
            val reject = contentFilter?.invoke(file.filename, file.data)
            if (reject != null) {
                sendAck(tid, false, reject, "END")
                onRefused?.invoke(file.filename, reject)
                return
            }
            sendAck(tid, true, fullPath(file.filename), "END")
            onFinished?.invoke(file)
        } else {
            sendAck(tid, false, error, "END")
            onRefused?.invoke(name, error)
        }
    }

    /** Einzelnen FDATA-Block einordnen; (Grund, false) bei Fehler. */
    private fun store(arg: String): Pair<String, Boolean> {
        val parts = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size != 3) return Pair("invalid FDATA record", false)
        val tid = parts[0]
        val seq: Int
        val chunk: ByteArray
        try {
            seq = parts[1].toInt()
            chunk = b64d(parts[2])
        } catch (_: Exception) {
            return Pair("invalid FDATA data", false)
        }
        val tr = transfers[tid] ?: return Pair("unknown transfer ID", false)
        if (seq != tr.expectedSeq) {
            return Pair("sequence $seq expected ${tr.expectedSeq}", false)
        }
        if (tr.received + chunk.size > tr.expected) {
            return Pair("more data than announced", false)
        }
        tr.buf.write(chunk)
        tr.received += chunk.size
        tr.expectedSeq++
        tr.lastActivityMs = System.currentTimeMillis()
        return Pair("", true)
    }

    /** Abschluss: Groesse und SHA pruefen, ggf. zlib entpacken. */
    private fun finish(tid: String): Pair<ReceivedFile?, String> {
        val tr = transfers[tid] ?: return Pair(null, "unknown transfer ID")
        if (tr.received != tr.expected) {
            abort(tid)
            return Pair(null, "wrong size (${tr.received} != ${tr.expected})")
        }
        var content = tr.buf.toByteArray()
        if (tr.wireSize >= 0) {
            val dec = zlibDecompressExact(content, tr.size) ?: run {
                abort(tid)
                return Pair(null, "decompression failed")
            }
            content = dec
        }
        val digest = sha256Hex(content)
        if (digest != tr.sha256) {
            abort(tid)
            return Pair(null, "SHA-256 does not match")
        }
        transfers.remove(tid)
        reserved.remove(tr.filename)
        return Pair(
            ReceivedFile(tr.transferId, tr.filename, tr.size, tr.sha256, content),
            "",
        )
    }

    /** Fortschritt (Name, empfangen, erwartet) oder null. */
    fun progress(tid: String): Triple<String, Int, Int>? {
        val tr = transfers[tid] ?: return null
        return Triple(tr.filename, tr.received, tr.expected)
    }

    /** Laufenden Empfang abbrechen; liefert den Namen oder null. */
    fun abort(tid: String): String? {
        val tr = transfers.remove(tid) ?: return null
        aborted.add(tid)
        reserved.remove(tr.filename)
        return tr.filename
    }

    /** Alle laufenden Empfaenge abbrechen; liefert die Namen. */
    fun abortAll(): List<String> {
        val names = ArrayList<String>()
        for (tid in transfers.keys.toList()) {
            abort(tid)?.let { names.add(it) }
        }
        return names
    }

    /** Ist der Empfang [tid] abgebrochen? */
    fun isAborted(tid: String): Boolean = tid in aborted

    /** Laufende Transfer-Kennungen. */
    fun ids(): List<String> = transfers.keys.toList()

    /** Empfaenge abbrechen, von denen laenger als [timeoutMs] nichts kam. */
    fun abortStale(nowMs: Long, timeoutMs: Long): List<String> {
        if (timeoutMs <= 0) return emptyList()
        val names = ArrayList<String>()
        for (tid in transfers.keys.toList()) {
            val tr = transfers[tid] ?: continue
            if (nowMs - tr.lastActivityMs > timeoutMs) {
                abort(tid)?.let { names.add(it) }
            }
        }
        return names
    }

    private fun progressName(tid: String): String = transfers[tid]?.filename ?: ""

    private fun fullPath(name: String): String =
        if (receiveDir.isEmpty()) name else "$receiveDir/$name"

    private fun sendAck(tid: String, ok: Boolean, message: String, phase: String? = null) {
        send(encodeUtf8(ackLine(tid, ok, message, phase) + "\n"))
    }

    /**
     * Eindeutigen Zielnamen waehlen (files.py _reserve_path): prueft bereits
     * vergebene Namen und optional das Dateisystem ueber [existing].
     */
    private fun reservePath(name: String): String {
        fun taken(p: String) = p in reserved || existing(p)
        if (!taken(name)) {
            reserved.add(name)
            return name
        }
        val stem = name.substring(0, name.length - suffixLen(name))
        val suffix = name.substring(name.length - suffixLen(name))
        for (i in 1..999) {
            val alt = "$stem ($i)$suffix"
            if (!taken(alt)) {
                reserved.add(alt)
                return alt
            }
        }
        val alt = "$stem-${randomTransferId().take(6)}$suffix"
        reserved.add(alt)
        return alt
    }
}

/** Laenge der Endung (pathlib ``PurePath.suffix``). */
private fun suffixLen(name: String): Int {
    val i = name.lastIndexOf('.')
    return if (i > 0 && i < name.length - 1) name.length - i else 0
}

/** 8-stellige Hex-Kennung wie uuid4().hex[:8]. */
private fun randomTransferId(): String =
    UUID.randomUUID().toString().replace("-", "").substring(0, 8)

/** zlib-Kompression wie Python ``zlib.compress(data, level)``. */
internal fun zlibCompressLevel(data: ByteArray, level: Int): ByteArray {
    val deflater = Deflater(level)
    deflater.setInput(data)
    deflater.finish()
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (!deflater.finished()) {
        val n = deflater.deflate(buf)
        out.write(buf, 0, n)
    }
    deflater.end()
    return out.toByteArray()
}

/**
 * zlib entpacken und auf exakt [expected] Byte pruefen.  Liefert null, wenn
 * der Strom mehr als [expected] Byte ergibt, abgeschnitten oder ungueltig ist
 * (gnos_ng/files.py finish: decompress(data, size + 1)).
 */
internal fun zlibDecompressExact(data: ByteArray, expected: Int): ByteArray? {
    val inflater = Inflater()
    inflater.setInput(data)
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    val cap = expected + 1
    while (true) {
        val n = inflater.inflate(buf, 0, buf.size)
        if (n == 0) {
            if (inflater.finished()) break
            inflater.end()
            return null
        }
        val take = minOf(n, cap - total)
        if (take <= 0) {
            inflater.end()
            return null
        }
        out.write(buf, 0, take)
        total += take
        if (take < n || total > expected) {
            inflater.end()
            return null
        }
    }
    val finished = inflater.finished()
    val remaining = inflater.remaining
    inflater.end()
    if (!finished || remaining != 0 || total != expected) return null
    return out.toByteArray()
}
