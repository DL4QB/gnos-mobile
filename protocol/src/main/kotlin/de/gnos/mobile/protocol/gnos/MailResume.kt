package de.gnos.mobile.protocol.gnos

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Abgebrochene Mail fortsetzen (Erweiterung 5 in docs/ERWEITERUNGEN.md).
 *
 * Entspricht gnos_ng/mail_transfer.py:
 *  - Senden  : MAILX/MAILRES ueber die Mercury-Verbindung, Faehigkeit
 *              "mailresume1" im HELLO (gnos_ng/app.py _mercury_send_mail_inner).
 *  - Empfangen: XMAIL BEGIN/BLOCK/END im SMTP-Lite-Server, Faehigkeit
 *              "XMAILRESUME1" in der EHLO-Antwort (gnos_ng/smtp.py).
 *
 * Blockgroesse, Cache-Grenzen, Pruefsumme und Ablauf sind byte- bzw.
 * verhaltensgleich zum Python-Vorbild.  Die base64-Kodierung der Bloecke ist
 * Standard-base64 MIT Padding (mail_transfer.py), nicht das urlsafe b64e aus
 * files.py.  Die MAILRES-Antwort wird dagegen wie jede GNOS/1-Antwort mit dem
 * urlsafe b64e verpackt (siehe MailSender).
 */

/** Blockgroesse der Fortsetzung (mail_transfer.py CHUNK), nicht MAIL_CHUNK. */
const val RESUME_CHUNK = 1024

/** Faehigkeit im HELLO fuer das Senden mit Fortsetzung. */
const val MAIL_RESUME_CAP = "mailresume1"

/** Faehigkeit in der EHLO-Antwort fuer das Empfangen mit Fortsetzung. */
const val SMTP_RESUME_CAP = "XMAILRESUME1"

// Cache-Grenzen wie mail_transfer.py.
private const val CACHE_DAYS = 7
private const val CACHE_ENTRIES = 64
private const val MAX_ACTIVE = 8
private const val MAX_BLOCK_B64 = ((RESUME_CHUNK + 2) / 3) * 4

/** Standard-base64 mit Padding (mail_transfer.py base64.b64encode). */
internal fun b64std(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

/** Standard-base64 mit Padding (mail_transfer.py base64.b64decode validate). */
internal fun b64stdDecode(text: String): ByteArray = Base64.getDecoder().decode(text)

/** SHA-256 als Kleinbuchstaben-Hex (mail_transfer.py hashlib.sha256). */
internal fun sha256Hex(data: ByteArray): String {
    val md = MessageDigest.getInstance("SHA-256")
    return md.digest(data).joinToString("") { "%02x".format(it) }
}

/** zlib-Kompression Stufe 9 (mail_transfer.py zlib.compress(data, 9)). */
internal fun zlibCompress(data: ByteArray): ByteArray {
    val def = Deflater(9)
    def.setInput(data)
    def.finish()
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    while (!def.finished()) {
        val n = def.deflate(buf)
        if (n > 0) out.write(buf, 0, n)
    }
    def.end()
    return out.toByteArray()
}

/**
 * zlib-Entpackung mit Groessenbegrenzung und Ablehnung von Restbytes
 * (mail_transfer.py finish: decompressobj, eof und unused_data geprueft).
 * Wirft [DataFormatException] bei abgeschnittenem, zu grossem oder
 * mehrfach verwendbarem Strom.
 */
internal fun zlibDecompressStrict(data: ByteArray, limit: Int): ByteArray {
    val inflater = Inflater()
    inflater.setInput(data)
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val n = inflater.inflate(buf)
        if (n > 0) {
            out.write(buf, 0, n)
            total += n
            if (total > limit) throw DataFormatException("invalid compressed mail")
        } else {
            if (inflater.finished()) break
            if (inflater.needsInput()) throw DataFormatException("invalid compressed mail")
            if (inflater.needsDictionary()) throw DataFormatException("invalid compressed mail")
            break
        }
    }
    if (inflater.getRemaining() > 0) throw DataFormatException("invalid compressed mail")
    inflater.end()
    return out.toByteArray()
}

/**
 * Persistente Teilablage einer Fortsetzung (mail_transfer.py MailTransferCache).
 *
 * Der Aufrufer ([MailReceiver]) haelt die Ablage ueber App-Neustarts hinweg,
 * damit eine abgebrochene Mail an genau dem Offset fortgesetzt wird, an dem
 * sie stehen blieb.  Pro Scope und SHA-256 bleibt nur ein zusammenhaengender
 * Praefix erhalten; die Bestaetigung erfolgt erst nach dem Zurueckschreiben.
 */
interface ResumeStore {
    /** Neuen bzw. bekannten Transfer beginnen; liefert die vorhandene Laenge. */
    fun begin(scope: String, digest: String, total: Int, codec: String, limit: Int): Int

    /** Block einfuegen (idempotent bei Wiederholung); liefert die neue Laenge. */
    fun append(scope: String, digest: String, offset: Int, encoded: String): Int

    /** Transfer abschliessen und den entschluesselten Inhalt liefern. */
    fun finish(scope: String, digest: String, limit: Int): ByteArray

    /** Transfer als vollstaendig markieren (erst nach Annahme der Mail). */
    fun completed(scope: String, digest: String)
}

/**
 * Dateigebundene Umsetzung von [ResumeStore], reine JDK-Implementierung.
 *
 * Ein Eintrag je Zeile, tab-getrennt; die Daten liegen als Standard-base64
 * dahinter.  Scope und Digest enthalten nur Rufzeichen, ':' und Hexziffern
 * und damit keine Tabs oder Zeilenumbrueche.
 */
class FileResumeStore(private val file: File) : ResumeStore {

    private class Entry(
        val scope: String,
        val digest: String,
        val total: Int,
        val codec: String,
        var data: ByteArray,
        var updated: Double,
        var complete: Boolean,
    )

    private val entries = LinkedHashMap<String, Entry>()

    init {
        load()
    }

    private fun key(scope: String, digest: String) = "$scope\u0000$digest"

    private fun now(): Double = System.currentTimeMillis() / 1000.0

    private fun validateDigest(digest: String) {
        if (!digest.matches(Regex("[0-9a-f]{64}"))) {
            throw IllegalArgumentException("invalid mail transfer hash")
        }
    }

    override fun begin(scope: String, digest: String, total: Int, codec: String, limit: Int): Int {
        validateDigest(digest)
        if (scope.isEmpty() || (codec != "plain" && codec != "zlib") ||
            total <= 0 || total > limit
        ) {
            throw IllegalArgumentException("invalid mail transfer size or codec")
        }
        val now = now()
        entries.values.removeIf { now - it.updated > CACHE_DAYS * 86400 }
        val existing = entries[key(scope, digest)]
        if (existing != null) {
            if (existing.total != total || existing.codec != codec) {
                throw IllegalArgumentException("inconsistent mail transfer")
            }
            existing.updated = now
            persist()
            return existing.data.size
        }
        val active = entries.values.count { it.scope == scope && !it.complete }
        if (active >= MAX_ACTIVE) {
            throw IllegalArgumentException("too many incomplete mails from this peer")
        }
        if (entries.size >= CACHE_ENTRIES) {
            val oldest = entries.values.filter { it.complete }.minByOrNull { it.updated }
            if (oldest != null) entries.remove(key(oldest.scope, oldest.digest))
        }
        if (entries.size >= CACHE_ENTRIES) {
            throw IllegalArgumentException("mail resume cache full")
        }
        entries[key(scope, digest)] = Entry(scope, digest, total, codec, ByteArray(0), now, false)
        persist()
        return 0
    }

    override fun append(scope: String, digest: String, offset: Int, encoded: String): Int {
        validateDigest(digest)
        if (encoded.length > MAX_BLOCK_B64) {
            throw IllegalArgumentException("mail block too large")
        }
        val block = try {
            b64stdDecode(encoded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("invalid mail block")
        }
        if (block.isEmpty() || block.size > RESUME_CHUNK || offset < 0) {
            throw IllegalArgumentException("invalid mail block")
        }
        val entry = entries[key(scope, digest)] ?: throw IllegalArgumentException("mail transfer not started")
        val data = entry.data
        if (offset < data.size && rangeEquals(data, offset, block)) {
            return data.size
        }
        if (offset != data.size || offset + block.size > entry.total) {
            throw IllegalArgumentException("unexpected mail block offset")
        }
        val grown = data.copyOf(data.size + block.size)
        System.arraycopy(block, 0, grown, data.size, block.size)
        entry.data = grown
        entry.updated = now()
        persist()
        return grown.size
    }

    override fun finish(scope: String, digest: String, limit: Int): ByteArray {
        validateDigest(digest)
        val entry = entries[key(scope, digest)] ?: throw IllegalArgumentException("mail incomplete")
        if (entry.data.size != entry.total) throw IllegalArgumentException("mail incomplete")
        if (sha256Hex(entry.data) != digest) {
            // Defekte Daten duerfen nicht bei jedem Neuversuch denselben Offset liefern.
            entries.remove(key(scope, digest))
            persist()
            throw IllegalArgumentException("mail checksum mismatch")
        }
        var data = entry.data
        if (entry.codec == "zlib") {
            data = try {
                zlibDecompressStrict(data, limit)
            } catch (_: DataFormatException) {
                throw IllegalArgumentException("invalid compressed mail")
            }
        }
        if (data.size > limit) throw IllegalArgumentException("mail too large")
        return data
    }

    override fun completed(scope: String, digest: String) {
        val entry = entries[key(scope, digest)] ?: return
        entry.complete = true
        entry.updated = now()
        persist()
    }

    private fun rangeEquals(data: ByteArray, from: Int, other: ByteArray): Boolean {
        if (from < 0 || from + other.size > data.size) return false
        for (i in other.indices) if (data[from + i] != other[i]) return false
        return true
    }

    private fun load() {
        if (!file.isFile) return
        val lines = try {
            file.readLines(Charsets.UTF_8)
        } catch (_: Exception) {
            return
        }
        for (line in lines) {
            if (line.isEmpty()) continue
            val p = line.split('\t')
            if (p.size != 7) continue
            val total = p[2].toIntOrNull() ?: continue
            val updated = p[4].toDoubleOrNull() ?: continue
            val data = try {
                b64stdDecode(p[6])
            } catch (_: IllegalArgumentException) {
                ByteArray(0)
            }
            entries[key(p[0], p[1])] = Entry(p[0], p[1], total, p[3], data, updated, p[5] == "1")
        }
    }

    private fun persist() {
        val parent = file.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()
        val sb = StringBuilder()
        for (e in entries.values) {
            sb.append(e.scope).append('\t')
            sb.append(e.digest).append('\t')
            sb.append(e.total).append('\t')
            sb.append(e.codec).append('\t')
            sb.append(e.updated).append('\t')
            sb.append(if (e.complete) '1' else '0').append('\t')
            sb.append(b64std(e.data)).append('\n')
        }
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(sb.toString(), Charsets.UTF_8)
        try {
            Files.move(
                tmp.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                tmp.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
