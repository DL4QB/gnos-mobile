package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Imgsync
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaClientTest {

    private fun feedBundle(
        client: MediaClient,
        sent: MutableList<String>,
        key: String,
        payload: ByteArray,
    ) {
        val sha = Imgsync.sha256Hex(payload)
        client.onLine("BUNDLE $key ${payload.size} $sha")
        assertTrue(sent.last().startsWith("GNOS/1 IMGSYNC RESUME $key "))
        var pos = 0
        while (pos < payload.size) {
            val end = minOf(payload.size, pos + 700)
            val chunk = payload.copyOfRange(pos, end)
            client.onLine("CHUNK $key $pos ${Imgsync.b64UrlEncode(chunk)}")
            pos = end
        }
        client.onLine("BEND $key")
    }

    @Test
    fun fetchLatestImageFromListAndBundle() {
        val body = ByteArray(600) { ((it * 31 + 7) and 0xFF).toByte() }
        val id = Imgsync.imageId(body)
        val headers = listOf(
            mapOf(
                "id" to "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "sender" to "DL2AAA",
                "created" to 900.0,
                "text" to "Alt",
                "priority" to "normal",
                "size" to 100,
                "mime" to "image/webp",
                "duration" to 0.0,
                "has_body" to true,
            ),
            mapOf(
                "id" to id,
                "sender" to "DL3BBB",
                "created" to 1000.0,
                "text" to "Neu",
                "priority" to "normal",
                "size" to body.size,
                "mime" to "image/webp",
                "duration" to 0.0,
                "has_body" to true,
            ),
            mapOf(
                "id" to "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                "sender" to "DL4CCC",
                "created" to 1200.0,
                "text" to "Ton",
                "priority" to "urgent",
                "size" to 50,
                "mime" to "audio/codec2",
                "duration" to 3.0,
                "has_body" to true,
            ),
        )
        val listPayload = Imgsync.packJson(
            mapOf("headers" to headers, "tombstones" to emptyList<Any?>(), "digest" to "d"),
        )
        val sent = mutableListOf<String>()
        val client = MediaClient(null, "DL1ABC-1", 1000.0) { sent.add(it) }
        client.start()
        assertEquals("GNOS/1 IMGSYNC LIST 0 1", sent.last())
        feedBundle(client, sent, "list", listPayload)
        assertTrue(sent.any { it == "GNOS/1 IMGSYNC ACK list OK" })
        assertEquals("GNOS/1 IMGSYNC GET $id", sent.last())

        val imgPayload = body
        val sha = Imgsync.sha256Hex(imgPayload)
        client.onLine("BUNDLE img:$id ${imgPayload.size} $sha")
        assertEquals("GNOS/1 IMGSYNC RESUME img:$id 0", sent.last())
        var pos = 0
        while (pos < imgPayload.size) {
            val end = minOf(imgPayload.size, pos + 500)
            client.onLine("CHUNK img:$id $pos ${Imgsync.b64UrlEncode(imgPayload.copyOfRange(pos, end))}")
            pos = end
        }
        val result = client.onLine("BEND img:$id")
        assertNotNull(result)
        assertTrue(result!!.ok)
        assertEquals(id, result.info?.id)
        assertEquals("DL3BBB", result.info?.sender)
        assertEquals("Neu", result.info?.text)
        assertFalse(result.info?.outgoing ?: true)
        assertArrayEquals(body, result.data)
        assertTrue(sent.contains("GNOS/1 IMGSYNC ACK img:$id OK"))
    }

    @Test
    fun uploadPushesHeaderThenBody() {
        val body = ByteArray(800) { ((it * 17 + 3) and 0xFF).toByte() }
        val id = Imgsync.imageId(body)
        val sent = mutableListOf<String>()
        val client = MediaClient(
            MediaClient.UploadRequest(body, "image/webp", "Testbild"),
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
        assertEquals(id, result.info?.id)
        assertTrue(result.info?.outgoing == true)
        assertEquals("Testbild", result.info?.text)
        assertArrayEquals(body, result.data)
    }

    @Test
    fun rejectsWrongChecksumAndEmptyList() {
        val body = ByteArray(100) { 1 }
        val id = Imgsync.imageId(body)
        val sent = mutableListOf<String>()
        val client = MediaClient(null, "DL1ABC-1", 1000.0) { sent.add(it) }
        val emptyList = Imgsync.packJson(mapOf("headers" to emptyList<Any?>(), "tombstones" to emptyList<Any?>()))
        client.start()
        client.onLine("BUNDLE list ${emptyList.size} ${Imgsync.sha256Hex(emptyList)}")
        client.onLine("CHUNK list 0 ${Imgsync.b64UrlEncode(emptyList)}")
        val empty = client.onLine("BEND list") ?: client.takeResult()
        assertNotNull(empty)
        assertTrue(empty!!.ok)
        assertEquals(null, empty.info)

        val c2 = MediaClient(null, "DL1ABC-1", 1000.0) { sent.add(it) }
        val payload = Imgsync.packJson(
            mapOf(
                "headers" to listOf(
                    mapOf(
                        "id" to id, "sender" to "DL2AAA", "created" to 1000.0, "text" to "",
                        "priority" to "normal", "size" to body.size, "mime" to "image/webp",
                        "duration" to 0.0, "has_body" to true,
                    ),
                ),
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
}
