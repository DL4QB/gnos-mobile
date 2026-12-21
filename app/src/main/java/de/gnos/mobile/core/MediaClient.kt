package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Imgsync

/**
 * Zustandsmaschine fuer einen Media-Abgleich (Bilder holen oder Bild
 * hochladen) auf einer bestehenden AX.25-Verbindung.
 *
 * Laeuft rein ueber Zeilen-Callbacks (kein eigener Thread) und wird vom
 * RealCore auf dem einfachen Dispatcher angetrieben.
 */
internal class MediaClient(
    private val upload: UploadRequest?,
    private val fetchMax: Int?,
    private val existingIds: Set<String>,
    private val sender: String,
    private val createdSec: Double,
    private val send: (String) -> Unit,
) {
    data class UploadRequest(val data: ByteArray, val mime: String, val text: String)

    data class Item(val info: MediaItemInfo, val data: ByteArray)

    data class Result(
        val ok: Boolean,
        val items: List<Item>,
        val message: String,
        val deletedIds: Set<String> = emptySet(),
    )

    private enum class Phase {
        IDLE,
        WAIT_LIST,
        WAIT_BODY,
        WAIT_RESUME,
        WAIT_ACK,
        DONE,
    }

    private class Outgoing(val key: String, val payload: ByteArray) {
        val sha: String = Imgsync.sha256Hex(payload)
    }

    private var phase = Phase.IDLE
    private var receiver: Imgsync.BundleReceiver? = null
    private var outgoing: Outgoing? = null
    private var pendingHeaders: ArrayDeque<Imgsync.Header> = ArrayDeque()
    private var waitingHeader: Imgsync.Header? = null
    private var tombstones: Set<String> = emptySet()
    private val fetched = ArrayList<Item>()
    private var lastResult: Result? = null

    fun start() {
        if (upload != null) {
            val id = Imgsync.imageId(upload.data)
            val header = Imgsync.uploadHeader(
                id = id,
                sender = sender,
                createdSec = createdSec,
                text = upload.text,
                size = upload.data.size,
                mime = upload.mime,
            )
            val payload = Imgsync.pushPayload(header)
            startOutgoing("push", payload)
        } else {
            phase = Phase.WAIT_LIST
            send("GNOS/1 IMGSYNC LIST 0 1")
        }
    }

    private fun startOutgoing(key: String, payload: ByteArray) {
        val out = Outgoing(key, payload)
        outgoing = out
        phase = Phase.WAIT_RESUME
        send("GNOS/1 IMGSYNC BUNDLE ${out.key} ${payload.size} ${out.sha}")
    }

    private fun sendChunks(out: Outgoing, offset: Int) {
        val total = out.payload.size
        var pos = offset.coerceIn(0, total)
        val chunkSize = 300
        while (pos < total) {
            val end = minOf(total, pos + chunkSize)
            val chunk = out.payload.copyOfRange(pos, end)
            send("GNOS/1 IMGSYNC CHUNK ${out.key} $pos ${Imgsync.b64UrlEncode(chunk)}")
            pos = end
        }
        send("GNOS/1 IMGSYNC BEND ${out.key}")
        phase = Phase.WAIT_ACK
    }

    /** Verarbeitet eine Zeile nach "GNOS/1 IMGSYNC "; liefert am Ende das Ergebnis. */
    fun onLine(arg: String): Result? {
        if (phase == Phase.DONE) return null
        val words = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val sub = words[0].uppercase()
        return when (sub) {
            "BUNDLE" -> handleBundle(arg)
            "CHUNK" -> {
                val rec = receiver
                if (rec != null && words.size >= 4 && words[1] == rec.meta.key) {
                    val off = words[2].toIntOrNull()
                    if (off == null) {
                        fail("unlesbarer Block")
                    } else {
                        try {
                            rec.write(off, Imgsync.b64UrlDecode(words[3]))
                        } catch (_: Exception) {
                            return fail("Block unlesbar")
                        }
                        rec.error?.let { return fail(it) }
                    }
                }
                null
            }
            "BEND" -> handleBend(words)
            "RESUME" -> {
                if (words.size >= 3) {
                    val key = words[1]
                    val off = words[2].toIntOrNull() ?: 0
                    val out = outgoing
                    if (out != null && out.key == key) {
                        sendChunks(out, off)
                    }
                }
                null
            }
            "ACK" -> {
                if (words.size >= 3) {
                    val key = words[1]
                    val ok = words[2].uppercase() == "OK"
                    val out = outgoing
                    if (out != null && out.key == key) {
                        if (!ok) {
                            fail("Server lehnt ab: ${words.drop(3).joinToString(" ")}")
                        } else {
                            onOutgoingAck(key)
                        }
                    }
                }
                null
            }
            "ERR" -> fail(words.drop(1).joinToString(" ").trim().ifEmpty { "Fehler" })
            "NOOP", "PUSHOK" -> null
            else -> null
        }
    }

    private fun handleBundle(arg: String): Result? {
        val meta = Imgsync.parseBundle(arg) ?: return fail("Ungueltiges Paket")
        receiver = Imgsync.BundleReceiver(meta)
        send("GNOS/1 IMGSYNC RESUME ${meta.key} 0")
        return null
    }

    private fun handleBend(words: List<String>): Result? {
        val rec = receiver ?: return null
        val key = words.getOrNull(1) ?: return null
        if (key != rec.meta.key) return null
        val payload = rec.finish()
        receiver = null
        if (payload == null) {
            return fail(rec.error ?: "Paket unvollstaendig")
        }
        send("GNOS/1 IMGSYNC ACK $key OK")
        return when {
            key == "list" -> handleList(payload)
            key.startsWith("img:") -> {
                val id = key.removePrefix("img:")
                val header = waitingHeader
                if (header != null && header.id != id) {
                    return fail("Falsches Bild empfangen")
                }
                if (Imgsync.imageId(payload) != id) {
                    return fail("Prüfsumme des Bildes stimmt nicht")
                }
                val h = header ?: Imgsync.Header(id, "", createdSec, "", "normal", payload.size, "image/webp", 0.0, true)
                fetched.add(
                    Item(
                        MediaItemInfo(
                            id = id,
                            sender = h.sender.uppercase(),
                            timeMs = (h.created * 1000.0).toLong(),
                            text = h.text,
                            mime = h.mime,
                            size = payload.size,
                            outgoing = false,
                        ),
                        payload,
                    )
                )
                waitingHeader = null
                requestNextOrFinish()
            }
            else -> null
        }
    }

    private fun handleList(payload: ByteArray): Result? {
        val headers = try {
            Imgsync.parseHeaders(payload)
        } catch (e: Exception) {
            return fail("Bildliste unlesbar: ${e.message ?: "Fehler"}")
        }
        tombstones = try {
            Imgsync.parseTombstoneIds(payload)
        } catch (_: Exception) {
            emptySet()
        }
        val images = headers.filter { it.hasBody && it.mime.startsWith("image/") && it.size > 0 }
            .sortedByDescending { it.created }
        val limited = if (fetchMax != null) images.take(fetchMax) else images
        val todo = limited.filter { it.id !in existingIds && it.id !in tombstones }
        if (todo.isEmpty()) {
            phase = Phase.DONE
            val msg = when {
                tombstones.isNotEmpty() -> "Keine neuen Bilder."
                images.isEmpty() -> "Kein Bild in Media vorhanden."
                else -> "Keine neuen Bilder."
            }
            return Result(true, emptyList(), msg, tombstones)
        }
        pendingHeaders = ArrayDeque(todo)
        return requestNextOrFinish()
    }

    private fun requestNextOrFinish(): Result? {
        val next = pendingHeaders.removeFirstOrNull()
        if (next == null) {
            phase = Phase.DONE
            return Result(
                true,
                fetched.toList(),
                if (fetched.isEmpty()) "Keine neuen Bilder." else "${fetched.size} Bild(er) abgeholt.",
                tombstones,
            )
        }
        waitingHeader = next
        phase = Phase.WAIT_BODY
        send("GNOS/1 IMGSYNC GET ${next.id}")
        return null
    }

    private fun onOutgoingAck(key: String) {
        if (key == "push" && upload != null) {
            outgoing = null
            val id = Imgsync.imageId(upload.data)
            startOutgoing("img:$id", upload.data)
            return
        }
        if (key.startsWith("img:") && upload != null) {
            val id = key.removePrefix("img:")
            val info = MediaItemInfo(
                id = id,
                sender = sender.uppercase(),
                timeMs = (createdSec * 1000.0).toLong(),
                text = upload.text,
                mime = upload.mime,
                size = upload.data.size,
                outgoing = true,
            )
            outgoing = null
            phase = Phase.DONE
            lastResult = Result(true, listOf(Item(info, upload.data)), "Bild in Media uebertragen.")
            return
        }
    }

    /** Nach onLine pruefen, ob ein Ergebnis vorliegt (Upload-ACK). */
    fun takeResult(): Result? {
        val r = lastResult
        lastResult = null
        return r
    }

    private fun fail(message: String): Result {
        phase = Phase.DONE
        return Result(false, emptyList(), message)
    }
}
