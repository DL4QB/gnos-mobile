package de.gnos.mobile.radio

import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.CMD_DATA
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.KissDecoder
import de.gnos.mobile.protocol.PID_NO_L3
import de.gnos.mobile.protocol.authCode
import de.gnos.mobile.protocol.encodeKiss
import de.gnos.mobile.protocol.ui
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class HamnetLinkTest {

    @Test
    fun loginAcceptedAndFramesExchanged() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val nonce = "0123456789abcdef"
        val secret = "geheim123"
        val receivedOnServer = mutableListOf<ByteArray>()
        val serverDone = CompletableDeferred<Unit>()
        val rxOnClient = CompletableDeferred<ByteArray>()

        val srvThread = thread(isDaemon = true) {
            server.use { srv ->
                srv.accept().use { sock ->
                    sock.soTimeout = 5000
                    val out = sock.getOutputStream()
                    val inp = sock.getInputStream()
                    out.write("GNOS-HAMNET DL2XYZ 0.47.37 nonce=$nonce\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()

                    val dec = KissDecoder()
                    val buf = ByteArray(4096)
                    var loggedIn = false
                    while (receivedOnServer.size < 2) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        for ((_, cmd, payload) in dec.feed(buf.copyOfRange(0, n))) {
                            if (cmd != CMD_DATA) continue
                            if (!loggedIn) {
                                val f = Frame.fromBytes(payload)
                                val info = String(f.info, Charsets.US_ASCII)
                                val expectedAuth = authCode(secret, nonce, "DL1ABC")
                                assertEquals("DL1ABC", f.src.toString())
                                assertEquals("ID", f.dst.toString())
                                assertTrue("auth fehlt: $info", info.contains("auth=$expectedAuth"))
                                out.write("GNOS-HAMNET-OK DL1ABC\r\n".toByteArray(Charsets.US_ASCII))
                                out.flush()
                                loggedIn = true
                            } else {
                                receivedOnServer.add(payload)
                            }
                        }
                    }

                    val reply = ui(Address("DL2XYZ"), Address("DL1ABC"), "hallo".toByteArray(), PID_NO_L3).toBytes()
                    out.write(encodeKiss(reply))
                    out.flush()
                    serverDone.complete(Unit)
                    Thread.sleep(200)
                }
            }
        }

        val link = HamnetLink(
            host = "127.0.0.1",
            port = server.localPort,
            call = "DL1ABC",
            secret = secret,
            reconnectDelayMs = 100L,
        )
        val collectJob = launch {
            rxOnClient.complete(link.received.first())
        }

        try {
            link.open()
            withTimeout(5000) {
                link.state.first { it == LinkState.Ready }
            }

            val f1 = ui(Address("DL1ABC"), Address("DL2XYZ"), "eins".toByteArray(), PID_NO_L3).toBytes()
            val f2 = ui(Address("DL1ABC"), Address("DL2XYZ"), "zwei".toByteArray(), PID_NO_L3).toBytes()
            assertTrue(link.send(listOf(f1, f2)))

            withTimeout(5000) { serverDone.await() }
            assertEquals(2, receivedOnServer.size)
            assertArrayEquals(f1, receivedOnServer[0])
            assertArrayEquals(f2, receivedOnServer[1])

            val clientGot = withTimeout(5000) { rxOnClient.await() }
            val parsed = Frame.fromBytes(clientGot)
            assertEquals("DL2XYZ", parsed.src.toString())
            assertEquals("hallo", String(parsed.info, Charsets.US_ASCII))
        } finally {
            collectJob.cancel()
            link.close()
            srvThread.join(2000)
        }
    }

    @Test
    fun loginRejectedSetsErrorText() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val srvThread = thread(isDaemon = true) {
            server.use { srv ->
                srv.accept().use { sock ->
                    val out = sock.getOutputStream()
                    val inp = sock.getInputStream()
                    out.write("GNOS-HAMNET DL2XYZ 0.47.37 nonce=deadbeef\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()

                    val dec = KissDecoder()
                    val buf = ByteArray(1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        if (dec.feed(buf.copyOfRange(0, n)).isNotEmpty()) break
                    }
                    out.write("GNOS-HAMNET-ERR authentication failed\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                }
            }
        }

        val link = HamnetLink(
            host = "127.0.0.1",
            port = server.localPort,
            call = "DL1ABC",
            secret = "falsch",
            reconnectDelayMs = 2_000L,
        )
        try {
            link.open()
            val err = withTimeout(5000) {
                link.state.first { it is LinkState.Error } as LinkState.Error
            }
            assertEquals("authentication failed", err.text)
        } finally {
            link.close()
            srvThread.join(2000)
        }
    }

    @Test
    fun reconnectsAfterDisconnect() = runBlocking {
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        val secondConnected = CompletableDeferred<Unit>()

        val srvThread = thread(isDaemon = true) {
            server.use { srv ->
                // Erste Verbindung annehmen und sofort wieder schliessen.
                srv.accept().use { sock ->
                    val out = sock.getOutputStream()
                    val inp = sock.getInputStream()
                    out.write("GNOS-HAMNET DL2XYZ 0.47.37 nonce=1111\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                    val dec = KissDecoder()
                    val buf = ByteArray(1024)
                    while (dec.feed(buf.copyOfRange(0, inp.read(buf).coerceAtLeast(0))).isEmpty()) {
                        // warten auf ID-Frame
                    }
                    out.write("GNOS-HAMNET-OK DL1ABC\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                    Thread.sleep(100)
                }

                // Zweite Verbindung annehmen.
                srv.accept().use { sock ->
                    val out = sock.getOutputStream()
                    val inp = sock.getInputStream()
                    out.write("GNOS-HAMNET DL2XYZ 0.47.37 nonce=2222\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                    val dec = KissDecoder()
                    val buf = ByteArray(1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        if (dec.feed(buf.copyOfRange(0, n)).isNotEmpty()) break
                    }
                    out.write("GNOS-HAMNET-OK DL1ABC\r\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                    secondConnected.complete(Unit)
                    Thread.sleep(300)
                }
            }
        }

        val link = HamnetLink(
            host = "127.0.0.1",
            port = server.localPort,
            call = "DL1ABC",
            reconnectDelayMs = 100L,
        )
        try {
            link.open()
            withTimeout(5000) { secondConnected.await() }
            withTimeout(5000) {
                link.state.first { it == LinkState.Ready }
            }
            assertEquals(LinkState.Ready, link.state.value)
        } finally {
            link.close()
            srvThread.join(2000)
        }
    }
}
