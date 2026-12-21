package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Imgsync
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaClientTest {

    private fun header(id: String, sender: String, created: Double, text: String, size: Int, mime: String = "image/webp") =
        mapOf(
            "id" to id,
            "sender" to sender,
            "created" to created,
            "text" to text,
            "priority" to "normal",
            "size" to size,
            "mime" to mime,
            "duration" to 0.0,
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
    fun fetchLatestTwoSkipsExistingAndAudio() {
        val bodyNew = ByteArray(600) { ((it * 31 + 7) and 0xFF).toByte() }
        val bodyOld = ByteArray(500) { ((it * 13 + 1) and 0xFF).toByte() }
        val idNew = Imgsync.imageId(bodyNew)
        val idOld = Imgsync.imageId(bodyOld)
        val headers = listOf(
            header("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "DL2AAA", 800.0, "Alt", 100),
            header(idOld, "DL2BBB", 900.0, "Zweites", bodyOld.size),
            header(idNew, "DL3CCC", 1000.0, "Neuestes", bodyNew.size),
            header("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "DL4DDD", 1200.0, "Ton", 50, "audio/codec2"),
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
        assertEquals("GNOS/1 IMGSYNC GET $idNew", sent.last())
        val r1 = serveImage(client, sent, idNew, bodyNew)
        assertEquals(null, r1) // weiter mit dem zweiten Bild
        assertEquals("GNOS/1 IMGSYNC GET $idOld", sent.last())
        val result = serveImage(client, sent, idOld, bodyOld)
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(2, result.items.size)
        assertEquals(idNew, result.items[0].info.id)
        assertEquals("Neuestes", result.items[0].info.text)
        assertEquals(idOld, result.items[1].info.id)
        assertArrayEquals(bodyNew, result.items[0].data)
        assertArrayEquals(bodyOld, result.items[1].data)
        assertFalse(result.items[0].info.outgoing)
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
}
