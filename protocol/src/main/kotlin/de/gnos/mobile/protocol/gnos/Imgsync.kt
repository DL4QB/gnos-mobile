package de.gnos.mobile.protocol.gnos

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Media-Abgleich (Bilder-Pinnwand, GNOS/1 IMGSYNC) - schlanker Client-Teil.
 *
 * Unterstuetzt das Holen des letzten Bildes (LIST/GET) und das Hochladen eines
 * Bildes (BUNDLE push + BUNDLE img:<id>). Buendel laufen als komprimierte
 * Bytes in Base64url-Teilen (wie gnos_ng/mailbox_box/sync.py).
 */
object Imgsync {

    const val CAP = "imgsync"
    const val HELLO_CAPS = "caps=zlib,imgsync"
    const val MAX_BUNDLE = 2 * 1024 * 1024
    const val MAX_UNPACKED = 8 * 1024 * 1024
    const val MAX_TEXT = 240
    const val ALLOWED_MIME = "image/webp"
    const val AUDIO_MIME = Codec2Audio.MIME
    val ALLOWED_MIMES: Set<String> = setOf(ALLOWED_MIME, AUDIO_MIME)

    private val ID_RE = Regex("^[0-9a-f]{16,64}$")
    private val SHA_RE = Regex("^[0-9a-fA-F]{64}$")
    private val KEY_RE = Regex("^[A-Za-z0-9:._-]{1,64}$")

    data class BundleMeta(val key: String, val total: Int, val sha256: String)

    data class Header(
        val id: String,
        val sender: String,
        val created: Double,
        val text: String,
        val priority: String,
        val size: Int,
        val mime: String,
        val duration: Double,
        val hasBody: Boolean,
    )

    fun b64Encode(data: ByteArray): String =
        Base64.getEncoder().encodeToString(data)

    fun b64UrlEncode(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    fun b64UrlDecode(text: String): ByteArray {
        val pad = "=".repeat((4 - text.length % 4) % 4)
        return Base64.getUrlDecoder().decode(text + pad)
    }

    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }

    fun imageId(data: ByteArray): String = sha256Hex(data).take(32)

    fun zlibCompress(data: ByteArray): ByteArray {
        val def = Deflater(9)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            def.setInput(data)
            def.finish()
            while (!def.finished()) {
                val n = def.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            def.end()
        }
    }

    fun zlibDecompress(data: ByteArray, max: Int = MAX_UNPACKED): ByteArray {
        val inf = Inflater()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        try {
            inf.setInput(data)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                    if (out.size() > max) throw IllegalArgumentException("payload too large")
                } else if (inf.needsInput() || inf.needsDictionary()) {
                    throw IllegalArgumentException("payload damaged")
                }
            }
            return out.toByteArray()
        } finally {
            inf.end()
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun unpackJson(data: ByteArray): Map<String, Any?> {
        val raw = zlibDecompress(data).toString(Charsets.UTF_8)
        val parsed = MiniJson.parse(raw)
        return parsed as? Map<String, Any?> ?: throw IllegalArgumentException("sync data damaged")
    }

    fun packJson(value: Any?): ByteArray = zlibCompress(MiniJson.stringify(value).toByteArray(Charsets.UTF_8))

    /** BUNDLE-Zeile nach "IMGSYNC " auswerten. */
    fun parseBundle(arg: String): BundleMeta? {
        val words = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size < 4 || words[0].uppercase() != "BUNDLE") return null
        val key = words[1]
        val total = words[2].toIntOrNull() ?: return null
        val sha = words[3].lowercase()
        if (!KEY_RE.matches(key) || total !in 1..MAX_BUNDLE || !SHA_RE.matches(sha)) return null
        return BundleMeta(key, total, sha)
    }

    fun uploadHeader(
        id: String,
        sender: String,
        createdSec: Double,
        text: String,
        size: Int,
        mime: String = ALLOWED_MIME,
        thumbB64: String = "",
        thumbMime: String = "",
        duration: Double = 0.0,
    ): Map<String, Any?> {
        if (mime !in ALLOWED_MIMES) {
            throw IllegalArgumentException("Unsupported media mime: $mime")
        }
        val header = linkedMapOf<String, Any?>(
            "id" to id.lowercase(),
            "sender" to sender.uppercase(),
            "created" to createdSec,
            "text" to text.trim().take(MAX_TEXT),
            "priority" to "normal",
            "size" to size,
            "mime" to mime,
            "duration" to (Math.round(duration * 10.0) / 10.0),
            "has_body" to true,
        )
        if (thumbB64.isNotBlank() && thumbMime.isNotBlank()) {
            header["thumb_b64"] = thumbB64
            header["thumb_mime"] = thumbMime
        }
        return header
    }

    fun pushPayload(header: Map<String, Any?>): ByteArray = pushPayload(listOf(header), emptyList())

    /** Push-Buendel mit Bildkoepfen und/oder Loeschungen (Tombstones). */
    fun pushPayload(
        items: List<Map<String, Any?>>,
        tombstones: List<Map<String, Any?>>,
    ): ByteArray = packJson(mapOf("items" to items, "tombstones" to tombstones))

    /** Tombstone-Eintrag fuer eine geloeschte Bild-ID (Zeit in Sekunden). */
    fun tombstone(id: String, deletedAtSec: Long, deletedBy: String): Map<String, Any?> =
        linkedMapOf(
            "id" to id.lowercase(),
            "deleted_at" to deletedAtSec.toDouble(),
            "deleted_by" to deletedBy.trim().uppercase(),
        )

    @Suppress("UNCHECKED_CAST")
    fun parseHeaders(listPayload: ByteArray): List<Header> {
        val obj = unpackJson(listPayload)
        val raw = obj["headers"] as? List<Any?> ?: emptyList()
        val out = ArrayList<Header>()
        for (item in raw) {
            val map = item as? Map<String, Any?> ?: continue
            val id = (map["id"] as? String)?.lowercase() ?: continue
            if (!ID_RE.matches(id)) continue
            val mime = (map["mime"] as? String) ?: "image/avif"
            val sender = (map["sender"] as? String)?.uppercase() ?: ""
            val created = (map["created"] as? Number)?.toDouble() ?: continue
            val size = (map["size"] as? Number)?.toInt() ?: 0
            val duration = (map["duration"] as? Number)?.toDouble() ?: 0.0
            val priority = (map["priority"] as? String) ?: "normal"
            val text = (map["text"] as? String) ?: ""
            val hasBody = map["has_body"] as? Boolean ?: false
            out.add(Header(id, sender, created, text, priority, size, mime, duration, hasBody))
        }
        return out
    }


    /** Liefert die IDs der Tombstones aus einer Listen-Antwort. */
    @Suppress("UNCHECKED_CAST")
    fun parseTombstoneIds(listPayload: ByteArray): Set<String> {
        val obj = unpackJson(listPayload)
        val raw = obj["tombstones"] as? List<Any?> ?: return emptySet()
        val out = LinkedHashSet<String>()
        for (item in raw) {
            val map = item as? Map<String, Any?> ?: continue
            val id = (map["id"] as? String)?.lowercase() ?: continue
            if (ID_RE.matches(id)) out.add(id)
        }
        return out
    }

    fun chooseLatestImage(headers: List<Header>): Header? =
        headers.filter { it.hasBody && it.mime.startsWith("image/") && it.size > 0 }
            .maxByOrNull { it.created }

    fun isAllowedMime(mime: String): Boolean =
        mime.startsWith("image/") || mime in ALLOWED_MIMES

    class BundleReceiver(val meta: BundleMeta) {
        private val out = ByteArrayOutputStream(meta.total)
        var received: Int = 0
            private set
        var error: String? = null
            private set

        fun write(offset: Int, data: ByteArray) {
            if (error != null) return
            if (offset != received) {
                error = "offset $offset != $received"
                return
            }
            if (received + data.size > meta.total) {
                error = "bundle overflow"
                return
            }
            out.write(data)
            received += data.size
        }

        fun finish(): ByteArray? {
            if (error != null) return null
            if (received != meta.total) {
                error = "incomplete ($received/${meta.total})"
                return null
            }
            val raw = out.toByteArray()
            if (sha256Hex(raw) != meta.sha256) {
                error = "sha256 mismatch"
                return null
            }
            return raw
        }
    }
}
