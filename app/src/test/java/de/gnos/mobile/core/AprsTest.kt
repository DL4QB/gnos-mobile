package de.gnos.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class AprsTest {
    @Test
    fun formatiertPositionUndPacket() {
        val pos = AprsPosition(50.1175, 8.5167, timeMs = 1L)
        assertEquals("!5007.05N/00831.00E>gnos mobile", AprsFormat.positionBody(pos))
        assertEquals(
            "DF4QB-1>APRS,TCPIP*:!5007.05N/00831.00E>gnos mobile\n",
            AprsFormat.packetLine("df4qb-1", pos),
        )
    }

    @Test
    fun formatiertSuedUndWestUndRundetMinuten() {
        val southWest = AprsPosition(-33.8688, -70.6693, timeMs = 1L)
        assertEquals("!3352.13S/07040.16W>gnos mobile", AprsFormat.positionBody(southWest))

        // 50.999999 Grad darf nicht als 5060.00N enden.
        val rounded = AprsPosition(50.999999, 8.0, timeMs = 1L)
        assertEquals("!5100.00N/00800.00E>gnos mobile", AprsFormat.positionBody(rounded))
    }

    @Test
    fun aprsFiLinkNichtZuTiefGezoomt() {
        val url = AprsFormat.aprsFiUrl(50.1175, 8.5167)
        assertEquals("https://aprs.fi/#!lat=50.11750&lng=8.51670&z=11", url)
        // Auch ein groesserer Zoomwunsch bleibt bei mindestens 10 km Umkreis.
        assertTrue(AprsFormat.aprsFiUrl(50.1175, 8.5167, zoom = 18).endsWith("&z=11"))
        assertEquals("https://aprs.fi/#!call=a%2FDF4QB-1&z=11", AprsFormat.aprsFiCallUrl("df4qb-1"))
    }

    @Test
    fun passcodePruefung() {
        assertTrue(AprsFormat.isValidPasscode("16885"))
        assertTrue(AprsFormat.isValidPasscode("0"))
        assertTrue(AprsFormat.isValidPasscode("32767"))
        assertFalse(AprsFormat.isValidPasscode("32768"))
        assertFalse(AprsFormat.isValidPasscode(""))
        assertFalse(AprsFormat.isValidPasscode("12a45"))
        assertFalse(AprsFormat.isValidPasscode("123456"))
    }

    @Test
    fun loginZeile() {
        assertEquals(
            "user DF4QB-1 pass 16885 vers gnosmobile 1.3.51\n",
            AprsFormat.loginLine(" df4qb-1 ", "16885", "1.3.51"),
        )
    }

    @Test
    fun uploadMeldetVerifiziertUndSendetPacket() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        var login = ""
        var packet = ""
        val worker = thread {
            server.accept().use { sock ->
                val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.US_ASCII))
                val input = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))
                out.write("# aprsc test\r\n")
                out.flush()
                login = input.readLine() ?: ""
                out.write("# logresp DF4QB-1 verified, server test\r\n")
                out.flush()
                packet = input.readLine() ?: ""
            }
        }
        val result = AprsIsClient.upload(
            callsign = "DF4QB-1",
            passcode = "16885",
            position = AprsPosition(50.1175, 8.5167),
            version = "test",
            hosts = listOf("127.0.0.1"),
            port = port,
            timeoutMs = 3_000,
        )
        worker.join(3_000)
        server.close()
        assertTrue(result is AprsUploadResult.Ok)
        assertEquals("user DF4QB-1 pass 16885 vers gnosmobile test", login)
        assertEquals("DF4QB-1>APRS,TCPIP*:!5007.05N/00831.00E>gnos mobile", packet)
    }

    @Test
    fun uploadLehntUnverifiedAb() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread {
            server.accept().use { sock ->
                val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.US_ASCII))
                val input = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))
                out.write("# aprsc test\r\n")
                out.flush()
                input.readLine()
                out.write("# logresp DF4QB-1 unverified\r\n")
                out.flush()
            }
        }
        val result = AprsIsClient.upload(
            callsign = "DF4QB-1",
            passcode = "16885",
            position = AprsPosition(50.1175, 8.5167),
            hosts = listOf("127.0.0.1"),
            port = server.localPort,
            timeoutMs = 3_000,
        )
        worker.join(3_000)
        server.close()
        assertEquals(AprsUploadResult.Error("APRS-Passcode ungueltig"), result)
    }
}
