package de.gnos.mobile.core

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/**
 * Minimaler APRS-IS-Upload (Port 14580): anmelden, Anmeldung pruefen und
 * eine Positionszeile senden. Kein Empfang, keine dauerhafte Verbindung.
 */
object AprsIsClient {
    val DEFAULT_HOSTS = listOf("euro.aprs2.net", "rotate.aprs2.net")
    const val DEFAULT_PORT = 14580
    const val VERSION = "1.3.51"

    fun upload(
        callsign: String,
        passcode: String,
        position: AprsPosition,
        version: String = VERSION,
        hosts: List<String> = DEFAULT_HOSTS,
        port: Int = DEFAULT_PORT,
        timeoutMs: Int = 8_000,
    ): AprsUploadResult {
        if (!AprsFormat.isValidPasscode(passcode)) {
            return AprsUploadResult.Error("APRS-Passcode fehlt oder ist ungueltig")
        }
        var lastError = "keine Verbindung zum APRS-Server"
        for (host in hosts) {
            try {
                connectIpv4First(host, port, timeoutMs).use { socket ->
                    socket.soTimeout = timeoutMs
                    val out = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.US_ASCII))
                    val input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))

                    // Begruessung lesen (erste Zeile beginnt normalerweise mit "# aprsc").
                    runCatching { input.readLine() }
                    out.write(AprsFormat.loginLine(callsign, passcode, version))
                    out.flush()

                    var logresp = ""
                    var lines = 0
                    while (lines < 12) {
                        val line = input.readLine() ?: break
                        lines++
                        if (line.startsWith("# logresp")) {
                            logresp = line
                            break
                        }
                    }
                    val lower = logresp.lowercase(Locale.US)
                    if (lower.contains("unverified")) {
                        return AprsUploadResult.Error("APRS-Passcode ungueltig")
                    }
                    if (logresp.isEmpty() || !lower.contains("verified")) {
                        // Keine gueltige Anmeldung von diesem Server: naechsten versuchen.
                        lastError = "APRS-Anmeldung fehlgeschlagen ($host)"
                        continue
                    }

                    out.write(AprsFormat.packetLine(callsign, position))
                    out.flush()
                    return AprsUploadResult.Ok(host)
                }
            } catch (e: Exception) {
                lastError = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            }
        }
        return AprsUploadResult.Error("APRS-Server nicht erreichbar: $lastError")
    }

    /**
     * Loest den Host auf und bevorzugt IPv4. Viele Mobilfunknetze haben zwar
     * eine IPv6-Adresse, aber keine Route zu IPv6-Servern (EHOSTUNREACH).
     */
    private fun connectIpv4First(host: String, port: Int, timeoutMs: Int): Socket {
        val addresses = InetAddress.getAllByName(host).sortedBy { if (it is Inet4Address) 0 else 1 }
        var lastError: Exception? = null
        for (address in addresses) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(address, port), timeoutMs)
                return socket
            } catch (e: Exception) {
                lastError = e
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
        }
        throw lastError ?: java.io.IOException("keine Adresse fuer $host")
    }
}
