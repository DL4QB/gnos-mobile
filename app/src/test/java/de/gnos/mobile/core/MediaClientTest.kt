package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Imgsync
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MediaClientTest {

    private fun outgoingPayload(sent: List<String>, key: String): ByteArray {
        val parts = sortedMapOf<Int, ByteArray>()
        val pattern = Regex("^GNOS/1 IMGSYNC CHUNK ${Regex.escape(key)} (\\d+) (.*)$")
        for (line in sent) {
            val match = pattern.find(line) ?: continue
            parts[match.groupValues[1].toInt()] = Imgsync.b64UrlDecode(match.groupValues[2])
        }
        val out = ByteArrayOutputStream()
        for ((_, data) in parts) out.write(data)
        return out.toByteArray()
    }

    private fun header(
        id: String,
        sender: String,
        created: Double,
        text: String,
        size: Int,
        mime: String = "image/webp",
        duration: Double = 0.0,
    ) =
        mapOf(
            "id" to id,
            "sender" to sender,
            "created" to created,
            "text" to text,
            "priority" to "normal",
            "size" to size,
            "mime" to mime,
            "duration" to duration,
            "has_body" to true,
        )

    private fun feedIncomingBundle(client: MediaClient, sent: MutableList<String>, key: String, payload: ByteArray): MediaClient.Result? {
        val sha = Imgsync.sha256Hex(payload)
        client.onLine("BUNDLE $key ${payload.size} $sha")
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC RESUME $key "))
        var pos = 0
        while (pos < payload.size) {
            val end = minOf(payload.size, pos + 700)
            client.onLine("CHUNK $key $pos ${Imgsync.b64UrlEncode(payload.copyOfRange(pos, end))}")
            pos = end
        }
        return client.onLine("BEND $key")
    }

    private fun serveImage(client: MediaClient, sent: MutableList<String>, id: String, body: ByteArray): MediaClient.Result? {
        val sha = Imgsync.sha256Hex(body)
        client.onLine("BUNDLE img:$id ${body.size} $sha")
        assertEquals("GNOS/1 IMGSYNC RESUME img:$id 0", sent.last())
        var pos = 0
        while (pos < body.size) {
            val end = minOf(body.size, pos + 500)
            client.onLine("CHUNK img:$id $pos ${Imgsync.b64UrlEncode(body.copyOfRange(pos, end))}")
            pos = end
        }
        return client.onLine("BEND img:$id") ?: client.takeResult()
    }

    @Test
    fun fetchLatestTwoIncludesVoiceAndSkipsOlderMedia() {
        val bodyNew = ByteArray(600) { ((it * 31 + 7) and 0xFF).toByte() }
        val bodyOld = ByteArray(500) { ((it * 13 + 1) and 0xFF).toByte() }
        val bodyVoice = ByteArray(50) { ((it + 3) and 0xFF).toByte() }
        val idNew = Imgsync.imageId(bodyNew)
        val idOld = Imgsync.imageId(bodyOld)
        val idVoice = Imgsync.imageId(bodyVoice)
        val headers = listOf(
            header("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "DL2AAA", 800.0, "Alt", 100),
            header(idOld, "DL2BBB", 900.0, "Zweites", bodyOld.size),
            header(idNew, "DL3CCC", 1000.0, "Neuestes", bodyNew.size),
            header(idVoice, "DL4DDD", 1200.0, "Ton", bodyVoice.size, "audio/codec2", 7.5),
        )
        val listPayload = Imgsync.packJson(
            mapOf("headers" to headers, "tombstones" to emptyList<Any?>(), "digest" to "d"),
        )
        val sent = mutableListOf<String>()
        val client = MediaClient(null, 2, emptySet(), "DL1ABC-1", 1000.0) { sent.add(it) }
        client.start()
        assertEquals("GNOS/1 IMGSYNC LIST 0 1", sent.last())
        feedIncomingBundle(client, sent, "list", listPayload)
        assertTrue(sent.any { it == "GNOS/1 IMGSYNC ACK list OK" })
        assertEquals("GNOS/1 IMGSYNC GET $idVoice", sent.last())
        val r1 = serveImage(client, sent, idVoice, bodyVoice)
        assertEquals(null, r1) // weiter mit dem zweiten Medium
        assertEquals("GNOS/1 IMGSYNC GET $idNew", sent.last())
        val result = serveImage(client, sent, idNew, bodyNew)
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(2, result.items.size)
        assertEquals(idVoice, result.items[0].info.id)
        assertEquals("audio/codec2", result.items[0].info.mime)
        assertEquals(7.5, result.items[0].info.durationSec, 0.001)
        assertEquals(idNew, result.items[1].info.id)
        assertEquals("Neuestes", result.items[1].info.text)
        assertArrayEquals(bodyVoice, result.items[0].data)
        assertArrayEquals(bodyNew, result.items[1].data)
        assertFalse(result.items[0].info.outgoing)
    }

    @Test
    fun uploadVoicePushesAudioHeaderWithDuration() {
        val body = ByteArray(60) { ((it * 5 + 1) and 0xFF).toByte() }
        val id = Imgsync.imageId(body)
        val sent = mutableListOf<String>()
        val client = MediaClient(
            MediaClient.UploadRequest(
                body, "audio/codec2", "Spruch", durationSec = 12.3,
            ),
            null,
            emptySet(),
            "DL1ABC-1",
            1234.5,
        ) { sent.add(it) }
        client.start()
        client.onLine("RESUME push 0")
        val obj = Imgsync.unpackJson(outgoingPayload(sent, "push"))
        @Suppress("UNCHECKED_CAST")
        val items = obj["items"] as List<Map<String, Any?>>
        assertEquals("audio/codec2", items[0]["mime"])
        assertEquals(12.3, (items[0]["duration"] as Number).toDouble(), 0.001)
        client.onLine("ACK push OK")
        client.onLine("RESUME img:$id 0")
        val result = client.onLine("ACK img:$id OK") ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals("audio/codec2", result.items[0].info.mime)
        assertEquals(12.3, result.items[0].info.durationSec, 0.001)
    }

    @Test
    fun fetchAllOnHamnetSkipsAlreadyStored() {
        val b1 = ByteArray(100) { 1 }
        val b2 = ByteArray(100) { 2 }
        val b3 = ByteArray(100) { 3 }
        val id1 = Imgsync.imageId(b1)
        val id2 = Imgsync.imageId(b2)
        val id3 = Imgsync.imageId(b3)
        val headers = listOf(
            header(id1, "DL2AAA", 800.0, "Eins", 100),
            header(id2, "DL2BBB", 900.0, "Zwei", 100),
            header(id3, "DL2CCC", 1000.0, "Drei", 100),
        )
        val listPayload = Imgsync.packJson(
            mapOf("headers" to headers, "tombstones" to emptyList<Any?>(), "digest" to "d"),
        )
        val sent = mutableListOf<String>()
        val client = MediaClient(null, null, setOf(id2), "DL1ABC-1", 1000.0) { sent.add(it) }
        client.start()
        feedIncomingBundle(client, sent, "list", listPayload)
        assertEquals("GNOS/1 IMGSYNC GET $id3", sent.last())
        assertEquals(null, serveImage(client, sent, id3, b3))
        assertEquals("GNOS/1 IMGSYNC GET $id1", sent.last())
        val result = serveImage(client, sent, id1, b1)
        assertNotNull(result)
        assertEquals(listOf(id3, id1), result!!.items.map { it.info.id })
    }

    @Test
    fun uploadPushesHeaderThenBody() {
        val body = ByteArray(800) { ((it * 17 + 3) and 0xFF).toByte() }
        val id = Imgsync.imageId(body)
        val sent = mutableListOf<String>()
        val client = MediaClient(
            MediaClient.UploadRequest(body, "image/webp", "Testbild"),
            null,
            emptySet(),
            "DL1ABC-1",
            1234.5,
        ) { sent.add(it) }
        client.start()
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC BUNDLE push "))
        client.onLine("RESUME push 0")
        assertTrue(sent.any { it.startsWith("GNOS/1 IMGSYNC CHUNK push ") })
        assertTrue(sent.contains("GNOS/1 IMGSYNC BEND push"))
        client.onLine("ACK push OK")
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC BUNDLE img:$id "))
        client.onLine("RESUME img:$id 0")
        assertTrue(sent.any { it.startsWith("GNOS/1 IMGSYNC CHUNK img:$id ") })
        assertTrue(sent.contains("GNOS/1 IMGSYNC BEND img:$id"))
        val result = client.onLine("ACK img:$id OK") ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(1, result.items.size)
        assertEquals(id, result.items[0].info.id)
        assertTrue(result.items[0].info.outgoing)
        assertEquals("Testbild", result.items[0].info.text)
        assertArrayEquals(body, result.items[0].data)
    }

    @Test
    fun uploadPushesThumbnailInHeader() {
        val body = ByteArray(600) { ((it * 7 + 1) and 0xFF).toByte() }
        val thumb = ByteArray(90) { ((it * 5 + 2) and 0xFF).toByte() }
        val id = Imgsync.imageId(body)
        val sent = mutableListOf<String>()
        val client = MediaClient(
            MediaClient.UploadRequest(body, "image/webp", "Mit Vorschau", thumb, "image/webp"),
            null,
            emptySet(),
            "DL1ABC-1",
            1234.5,
        ) { sent.add(it) }
        client.start()
        val bundle = sent.last().substringAfter("GNOS/1 IMGSYNC BUNDLE push ").split(' ')
        client.onLine("RESUME push 0")
        val payload = outgoingPayload(sent, "push")
        assertEquals(bundle[0].toInt(), payload.size)
        @Suppress("UNCHECKED_CAST")
        val obj = Imgsync.unpackJson(payload)
        @Suppress("UNCHECKED_CAST")
        val items = obj["items"] as List<Map<String, Any?>>
        assertEquals(1, items.size)
        assertEquals(id, items[0]["id"])
        assertEquals(Imgsync.b64Encode(thumb), items[0]["thumb_b64"])
        assertEquals("image/webp", items[0]["thumb_mime"])
        client.onLine("ACK push OK")
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC BUNDLE img:$id "))
    }

    @Test
    fun uploadWithoutThumbOmitsThumbFields() {
        val body = ByteArray(400) { ((it * 9 + 3) and 0xFF).toByte() }
        val sent = mutableListOf<String>()
        val client = MediaClient(
            MediaClient.UploadRequest(body, "image/webp", "Ohne Vorschau"),
            null,
            emptySet(),
            "DL1ABC-1",
            1000.0,
        ) { sent.add(it) }
        client.start()
        client.onLine("RESUME push 0")
        @Suppress("UNCHECKED_CAST")
        val obj = Imgsync.unpackJson(outgoingPayload(sent, "push"))
        @Suppress("UNCHECKED_CAST")
        val items = obj["items"] as List<Map<String, Any?>>
        assertFalse(items[0].containsKey("thumb_b64"))
        assertFalse(items[0].containsKey("thumb_mime"))
    }

    @Test
    fun rejectsWrongChecksumAndEmptyList() {
        val body = ByteArray(100) { 1 }
        val id = Imgsync.imageId(body)
        val sent = mutableListOf<String>()
        val client = MediaClient(null, 1, emptySet(), "DL1ABC-1", 1000.0) { sent.add(it) }
        val emptyList = Imgsync.packJson(mapOf("headers" to emptyList<Any?>(), "tombstones" to emptyList<Any?>()))
        client.start()
        client.onLine("BUNDLE list ${emptyList.size} ${Imgsync.sha256Hex(emptyList)}")
        client.onLine("CHUNK list 0 ${Imgsync.b64UrlEncode(emptyList)}")
        val empty = client.onLine("BEND list") ?: client.takeResult()
        assertNotNull(empty)
        assertTrue(empty!!.ok)
        assertTrue(empty.items.isEmpty())

        val c2 = MediaClient(null, 1, emptySet(), "DL1ABC-1", 1000.0) { sent.add(it) }
        val payload = Imgsync.packJson(
            mapOf(
                "headers" to listOf(header(id, "DL2AAA", 1000.0, "", body.size)),
                "tombstones" to emptyList<Any?>(),
            ),
        )
        c2.start()
        c2.onLine("BUNDLE list ${payload.size} ${Imgsync.sha256Hex(payload)}")
        c2.onLine("CHUNK list 0 ${Imgsync.b64UrlEncode(payload)}")
        c2.onLine("BEND list")
        val wrong = ByteArray(100) { 9 }
        val badSha = Imgsync.sha256Hex(wrong)
        c2.onLine("BUNDLE img:$id ${wrong.size} $badSha")
        c2.onLine("CHUNK img:$id 0 ${Imgsync.b64UrlEncode(wrong)}")
        val res = c2.onLine("BEND img:$id")
        assertNotNull(res)
        assertFalse(res!!.ok)
    }

    @Test
    fun tombstonesAreReportedAndDeletedImagesAreNotFetched() {
        val gone = ByteArray(50) { 7 }
        val goneId = Imgsync.imageId(gone)
        val listPayload = Imgsync.packJson(
            mapOf(
                "headers" to listOf(header(goneId, "DL2AAA", 1000.0, "Geloescht", gone.size)),
                "tombstones" to listOf(mapOf("id" to goneId, "deleted_at" to 1001.0)),
            ),
        )
        val sent = mutableListOf<String>()
        val client = MediaClient(null, 2, emptySet(), "DL1ABC-1", 1000.0) { sent.add(it) }
        client.start()
        val result = feedIncomingBundle(client, sent, "list", listPayload) ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertTrue(result.items.isEmpty())
        assertEquals(setOf(goneId), result.deletedIds)
        assertTrue(sent.none { it.startsWith("GNOS/1 IMGSYNC GET ") })
    }

    @Test
    fun deleteOnlyPushesTombstoneAndReportsSuccess() {
        val id = "0123456789abcdef0123456789abcdef"
        val sent = mutableListOf<String>()
        val client = MediaClient(
            upload = null,
            fetchMax = null,
            existingIds = emptySet(),
            sender = "DL1ABC-1",
            createdSec = 1700000000.0,
            send = { sent.add(it) },
            pendingTombstones = listOf(MediaTombstone(id, 1700000000L, "DL1ABC-1")),
            pendingDeleteIds = setOf(id),
            deleteOnly = true,
        )
        client.start()
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC BUNDLE push "))
        client.onLine("RESUME push 0")
        assertTrue(sent.any { it.startsWith("GNOS/1 IMGSYNC CHUNK push ") })
        assertTrue(sent.contains("GNOS/1 IMGSYNC BEND push"))
        val payload = outgoingPayload(sent, "push")
        val obj = Imgsync.unpackJson(payload)
        assertTrue((obj["items"] as List<*>).isEmpty())
        val tombs = obj["tombstones"] as List<*>
        assertEquals(1, tombs.size)
        val tomb = tombs[0] as Map<*, *>
        assertEquals(id, tomb["id"])
        assertEquals("DL1ABC-1", tomb["deleted_by"])
        assertEquals(1700000000.0, (tomb["deleted_at"] as Number).toDouble(), 0.001)

        val result = client.onLine("ACK push OK") ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(setOf(id), result.pushedTombstoneIds)
        assertEquals("Medium gelöscht und synchronisiert.", result.message)
        assertTrue(sent.none { it.startsWith("GNOS/1 IMGSYNC LIST") })
    }

    @Test
    fun fetchPushesPendingTombstoneBeforeList() {
        val id = "0123456789abcdef0123456789abcdef"
        val sent = mutableListOf<String>()
        val client = MediaClient(
            upload = null,
            fetchMax = 2,
            existingIds = emptySet(),
            sender = "DL1ABC-1",
            createdSec = 1000.0,
            send = { sent.add(it) },
            pendingTombstones = listOf(MediaTombstone(id, 1000L, "DL1ABC-1")),
            pendingDeleteIds = setOf(id),
        )
        client.start()
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC BUNDLE push "))
        client.onLine("RESUME push 0")
        client.onLine("ACK push OK")
        assertEquals("GNOS/1 IMGSYNC LIST 0 1", sent.last())

        val listPayload = Imgsync.packJson(
            mapOf(
                "headers" to listOf(header(id, "DL1ABC", 900.0, "Meins", 50)),
                "tombstones" to emptyList<Any?>(),
            ),
        )
        val result = feedIncomingBundle(client, sent, "list", listPayload) ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertTrue(result.items.isEmpty())
        assertEquals(setOf(id), result.pushedTombstoneIds)
        assertTrue(sent.none { it.startsWith("GNOS/1 IMGSYNC GET ") })
    }

    @Test
    fun uploadCarriesPendingTombstones() {
        val body = ByteArray(400) { ((it * 7 + 1) and 0xFF).toByte() }
        val id = Imgsync.imageId(body)
        val deletedId = "11112222333344445555666677778888"
        val sent = mutableListOf<String>()
        val client = MediaClient(
            upload = MediaClient.UploadRequest(body, "image/webp", "Neu"),
            fetchMax = null,
            existingIds = emptySet(),
            sender = "DL1ABC-1",
            createdSec = 1000.0,
            send = { sent.add(it) },
            pendingTombstones = listOf(MediaTombstone(deletedId, 999L, "DL1ABC-1")),
        )
        client.start()
        client.onLine("RESUME push 0")
        val obj = Imgsync.unpackJson(outgoingPayload(sent, "push"))
        assertEquals(1, (obj["items"] as List<*>).size)
        val tombs = obj["tombstones"] as List<*>
        assertEquals(1, tombs.size)
        assertEquals(deletedId, (tombs[0] as Map<*, *>)["id"])

        client.onLine("ACK push OK")
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC BUNDLE img:$id "))
        client.onLine("RESUME img:$id 0")
        client.onLine("ACK img:$id OK")
        val result = client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(setOf(deletedId), result.pushedTombstoneIds)
        assertTrue(result.items.any { it.info.id == id && it.info.outgoing })
    }

    @Test
    fun failedUploadKeepsPushAckAndReportsTombstones() {
        val body = ByteArray(300) { 5 }
        val id = Imgsync.imageId(body)
        val deletedId = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val sent = mutableListOf<String>()
        val client = MediaClient(
            upload = MediaClient.UploadRequest(body, "image/webp", "Neu"),
            fetchMax = null,
            existingIds = emptySet(),
            sender = "DL1ABC-1",
            createdSec = 1000.0,
            send = { sent.add(it) },
            pendingTombstones = listOf(MediaTombstone(deletedId, 999L, "DL1ABC-1")),
        )
        client.start()
        client.onLine("RESUME push 0")
        client.onLine("ACK push OK")
        client.onLine("RESUME img:$id 0")
        val result = client.onLine("ACK img:$id ERR disk full") ?: client.takeResult()
        assertNotNull(result)
        assertFalse(result!!.ok)
        assertEquals(setOf(deletedId), result.pushedTombstoneIds)
    }

    @Test
    fun fullListReportsAuthoritativeIdsForReconciliation() {
        val b1 = ByteArray(100) { 1 }
        val id1 = Imgsync.imageId(b1)
        val missingId = "cccccccccccccccccccccccccccccccc"
        val headers = listOf(header(id1, "DL2AAA", 800.0, "Eins", b1.size))
        val listPayload = Imgsync.packJson(
            mapOf("headers" to headers, "tombstones" to emptyList<Any?>()),
        )
        val sent = mutableListOf<String>()
        val client = MediaClient(
            null, null, setOf(id1, missingId), "DL1ABC-1", 1000.0,
        ) { sent.add(it) }
        client.start()
        val result = feedIncomingBundle(client, sent, "list", listPayload) ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(setOf(id1), result.authoritativeIds)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun partialRadioListHasNoAuthoritativeIds() {
        val b1 = ByteArray(100) { 1 }
        val id1 = Imgsync.imageId(b1)
        val headers = listOf(header(id1, "DL2AAA", 800.0, "Eins", b1.size))
        val listPayload = Imgsync.packJson(
            mapOf("headers" to headers, "tombstones" to emptyList<Any?>()),
        )
        val sent = mutableListOf<String>()
        val client = MediaClient(
            null, 2, setOf(id1), "DL1ABC-1", 1000.0,
        ) { sent.add(it) }
        client.start()
        val result = feedIncomingBundle(client, sent, "list", listPayload) ?: client.takeResult()
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(null, result.authoritativeIds)
    }
}
