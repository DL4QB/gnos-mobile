package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.packAttachment
import de.gnos.mobile.protocol.gnos.sha256Hex
import de.gnos.mobile.protocol.gnos.unpackAttachment
import de.gnos.mobile.radio.HamnetLink
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.ui.mailStateLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Base64

/**
 * Gesamttest gegen ein echtes PC-gnos (tools/e2e_gnos.py). Laeuft nur ueber
 * tools/e2e.sh (GNOS_SRC gesetzt); sonst uebersprungen.
 */
class E2eTest {

    private class Peer(src: String, tmp: File, port: Int, callsign: String = "DL2XYZ-2") {
        private val process = ProcessBuilder(
            "python3", "-u", File("../tools/e2e_gnos.py").canonicalPath, tmp.path, port.toString(), callsign,
        ).apply {
            environment()["PYTHONPATH"] = src
            environment()["PYTHONDONTWRITEBYTECODE"] = "1"
            environment()["HOME"] = tmp.path
            environment()["GNOS_HOME"] = tmp.path
            directory(tmp)
            redirectError(File(tmp, "stderr.txt"))
        }.start()
        private val input = process.outputStream.bufferedWriter(Charsets.UTF_8)
        private val output = process.inputStream.bufferedReader(Charsets.UTF_8)
        private val errors = File(tmp, "stderr.txt")

        fun readLine(): String = output.readLine() ?: error("PC-gnos beendet: ${errors.readText().takeLast(2000)}")

        fun command(line: String): String {
            input.write(line + "\n")
            input.flush()
            return readLine()
        }

        fun stop() {
            runCatching { command("quit") }
            if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
        }
    }

    private var peer: Peer? = null
    private lateinit var core: RealCore

    private fun await(what: String, seconds: Int = 60, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            if (condition()) {
                println("OK: $what")
                return
            }
            Thread.sleep(200)
        }
        val state = peer?.command("state").orEmpty()
        val monitor = core.monitor.value.takeLast(30).joinToString("\n") {
            "${if (it.tx) "TX" else "RX"} ${it.source}>${it.destination} ${it.text.take(120)}"
        }
        error("Zeitueberschreitung: $what\nstatus=${core.mailStatus.value}\n$monitor\nPC: ${state.takeLast(3000)}")
    }

    private fun pc(): String = peer!!.command("state")

    @Test
    fun chatBroadcastAndMailAgainstPcGnos() {
        val src = System.getenv("GNOS_SRC")
        assumeTrue("nur ueber tools/e2e.sh", !src.isNullOrEmpty())
        val tmp = Files.createTempDirectory("gnosm-e2e").toFile()
        val port = ServerSocket(0).use { it.localPort }
        val server = Peer(src!!, tmp, port)
        peer = server
        try {
            assertTrue(server.readLine().contains("ready"))
            core = RealCore(
                Store(File(tmp, "app")),
                { s -> HamnetLink("127.0.0.1", s.hamnetPort, s.callsign, s.hamnetKey) },
                object : KeepAlive {
                    override fun start(microphone: Boolean, text: String) {}
                    override fun update(text: String) {}
                    override fun stop() {}
                },
                broadcastSyncInitialDelayMs = 60_000L,
            )
            core.saveSettings(
                AppSettings(
                    callsign = "DL1ABC", forwarder = "DL2XYZ-2", interfaceType = InterfaceType.HAMNET,
                    hamnetHost = "127.0.0.1", hamnetPort = port, hamnetKey = "testschluessel",
                    beaconEnabled = false,
                ),
            )
            // Fehlgeschlagene Mail vor dem Verbinden erzeugen und spaeter mit gleicher ID erneut senden
            core.sendMail("DL2XYZ-2", "test resend ü", "Inhalt fuer erneutes Senden")
            await("Mail vor Verbindung fehlgeschlagen") {
                core.mails.value.any { it.subject == "test resend ü" && it.state == MailState.FAILED }
            }
            val resendId = core.mails.value.first { it.subject == "test resend ü" }.id

            core.connectLink()
            await("HAMNET angemeldet") { core.link.value == LinkState.Ready }

            core.resendMail(resendId)
            await("Erneut gesendete Mail quittiert", 90) {
                core.mails.value.any { it.id == resendId && it.state == MailState.SENT }
            }
            await("Erneut gesendete Mail im PC-Postfach") { "test resend ü" in pc() }

            // Chat in beide Richtungen
            core.sendChat("DL2XYZ-2", "test hallo aus der App äöü")
            await("Chat beim PC angekommen") { "test hallo aus der App äöü" in pc() }
            server.command("say test antwort vom PC ß")
            await("Chat vom PC in der App") {
                core.messages.value.any { !it.outgoing && it.text == "test antwort vom PC ß" }
            }
            core.closeChat("DL2XYZ-2")
            await("Chat getrennt") {
                core.conversations.value.firstOrNull { it.peer == "DL2XYZ-2" }?.state == PeerState.DISCONNECTED
            }
            Thread.sleep(1500)

            // Rundruf in beide Richtungen
            core.sendBroadcast("test rundruf aus der App")
            await("Rundruf beim PC") { "DL1ABC|test rundruf aus der App" in pc() }
            server.command("broadcast test rundruf vom PC")
            await("Rundruf in der App") {
                core.broadcasts.value.any { !it.outgoing && it.text == "test rundruf vom PC" }
            }

            // Mail senden: ueber mehrere Bloecke, mit Punktzeile und Umlauten
            val long = "test Zeile mit Umlauten äöüß\n.Punkt am Anfang\n" + "abcdefghij ".repeat(300) + "\nENDE-APP"
            core.sendMail("DL2XYZ-2", "test von der App ü", long)
            await("Mail vom PC quittiert", 90) {
                core.mails.value.any { it.subject == "test von der App ü" && it.state == MailState.SENT }
            }
            await("Mail im PC-Postfach") { "test von der App ü" in pc() && "ENDE-APP" in pc() }
            Thread.sleep(3000)

            // Mail abholen
            server.command("mail test vom PC ö|test erste Zeile\\n.Punktzeile\\nENDE-PC")
            core.fetchMail()
            await("Mail vom PC in der App", 120) {
                core.mails.value.any {
                    it.state == MailState.RECEIVED && it.subject == "test vom PC ö" &&
                        ".Punktzeile" in it.body && "ENDE-PC" in it.body
                }
            }
            // Mail abholen bei offenem Chat: das PC-gnos nutzt dann diese Verbindung (MAILB)
            Thread.sleep(3000)
            core.sendChat("DL2XYZ-2", "test chat bleibt offen")
            await("Chat wieder verbunden") { "test chat bleibt offen" in pc() }
            fun dialIns() = core.monitor.value.count { it.destination.startsWith("DL1ABC-7") }
            val dialInsBefore = dialIns()
            server.command("mail test ueber chat|" + "test Zeile ".repeat(60) + "ENDE-CHAT")
            core.fetchMail()
            await("Mail ueber den offenen Chat in der App", 120) {
                core.mails.value.any {
                    it.state == MailState.RECEIVED && it.subject == "test ueber chat" && "ENDE-CHAT" in it.body
                }
            }
            check(dialIns() == dialInsBefore) { "Mail kam nicht ueber den offenen Chat" }

            // Chat-Datei App -> PC (mit sha256-Vergleich)
            val appChatBytes = ByteArray(4096) { i -> ((i * 37 + 13) and 0xFF).toByte() }
            val appChatSha = sha256Hex(appChatBytes)
            core.sendChatFile("DL2XYZ-2", "app-zu-pc.bin", appChatBytes)
            await("Chat-Datei App->PC abgeschlossen", 90) {
                core.messages.value.any {
                    it.outgoing && it.file?.name == "app-zu-pc.bin" &&
                        it.file?.state == FileTransferState.DONE
                }
            }
            await("Chat-Datei mit sha256 beim PC angekommen", 90) {
                val st = pc()
                "app-zu-pc.bin" in st && appChatSha in st
            }

            // Chat-Datei PC -> App (mit sha256-Vergleich)
            val pcChatBytes = ByteArray(4321) { i -> ((i * 53 + 7) and 0xFF).toByte() }
            val pcChatSha = sha256Hex(pcChatBytes)
            val pcSrcFile = File(tmp, "pc-zu-app.bin").apply { writeBytes(pcChatBytes) }
            server.command("sendfile ${pcSrcFile.absolutePath}")
            await("Chat-Datei PC->App in der App", 90) {
                core.messages.value.any {
                    !it.outgoing && it.file?.name == "pc-zu-app.bin" &&
                        it.file?.state == FileTransferState.DONE
                }
            }
            val recMsg = core.messages.value.last { !it.outgoing && it.file?.name == "pc-zu-app.bin" }
            val recBytes = core.readSharedFile(recMsg.file!!.storedName)
            assertNotNull("Empfangene Chat-Datei nicht lesbar", recBytes)
            assertEquals("Chat-Datei PC->App sha256", pcChatSha, sha256Hex(recBytes!!))

            // Mail-Anhang App -> PC (mit sha256-Vergleich)
            val appAttBytes = ByteArray(3500) { i -> ((i * 19 + 5) and 0xFF).toByte() }
            val appAttSha = sha256Hex(appAttBytes)
            val packedAppMail = packAttachment("Mailtext mit Anhang von App", "app-anhang.bin", appAttBytes)
            core.sendMail("DL2XYZ-2", "test anhang app", packedAppMail)
            await("Mail mit Anhang vom PC quittiert", 90) {
                core.mails.value.any { it.subject == "test anhang app" && it.state == MailState.SENT }
            }
            await("Mail mit Anhang und sha256 im PC-Postfach", 90) {
                val st = pc()
                "test anhang app" in st && "app-anhang.bin" in st && appAttSha in st
            }

            // Mail-Anhang PC -> App (mit sha256-Vergleich)
            Thread.sleep(2000)
            val pcAttBytes = ByteArray(3700) { i -> ((i * 29 + 11) and 0xFF).toByte() }
            val pcAttSha = sha256Hex(pcAttBytes)
            val pcAttB64 = Base64.getEncoder().encodeToString(pcAttBytes)
            server.command("mailattach test anhang pc|Text vom PC|pc-anhang.bin|$pcAttB64")
            core.fetchMail()
            await("Mail mit Anhang vom PC in der App", 90) {
                core.mails.value.any { it.state == MailState.RECEIVED && it.subject == "test anhang pc" }
            }
            val recMail = core.mails.value.first { it.state == MailState.RECEIVED && it.subject == "test anhang pc" }
            val (recText, recAtt) = unpackAttachment(recMail.body)
            assertEquals("Text vom PC", recText)
            assertNotNull("Anhang nicht entpackt", recAtt)
            assertEquals("pc-anhang.bin", recAtt!!.name)
            assertEquals("Mail-Anhang PC->App sha256", pcAttSha, sha256Hex(recAtt.data))

            core.disconnectLink()
            await("getrennt") { core.link.value == LinkState.Closed }
        } finally {
            server.stop()
            tmp.deleteRecursively()
        }
    }

    @Test
    fun mailFallbackToHeardStationWhenForwarderUnreachable() {
        val src = System.getenv("GNOS_SRC")
        assumeTrue("nur ueber tools/e2e.sh", !src.isNullOrEmpty())
        val tmp = Files.createTempDirectory("gnosm-e2e-fallback").toFile()
        val port = ServerSocket(0).use { it.localPort }
        val relay = Peer(src!!, tmp, port, callsign = "DL3XYZ-2")
        peer = relay
        try {
            assertTrue(relay.readLine().contains("ready"))
            core = RealCore(
                Store(File(tmp, "app")),
                { s -> HamnetLink("127.0.0.1", s.hamnetPort, s.callsign, s.hamnetKey) },
                object : KeepAlive {
                    override fun start(microphone: Boolean, text: String) {}
                    override fun update(text: String) {}
                    override fun stop() {}
                },
                broadcastSyncInitialDelayMs = 60_000L,
            )
            core.saveSettings(
                AppSettings(
                    callsign = "DL1ABC",
                    forwarder = "DL4QB-2",
                    interfaceType = InterfaceType.HAMNET,
                    hamnetHost = "127.0.0.1",
                    hamnetPort = port,
                    hamnetKey = "testschluessel",
                    beaconEnabled = false,
                ),
            )
            core.connectLink()
            await("HAMNET angemeldet") { core.link.value == LinkState.Ready }

            // Zweite gnos-Instanz (DL3XYZ-2) sendet Bake; DL4QB-2 ist nicht erreichbar
            relay.command("beacon QRV fuer Weiterleitung")
            await("Ersatzstation in MHeard als GNOS erkannt") {
                core.mheard.value.any { it.call == "DL3XYZ-2" && it.isGnos }
            }

            core.sendMail("DL9ZZZ", "test weiterleitung ü", "Inhalt ueber Ersatzstation")
            await("Mail ueber Ersatzstation uebergeben", 90) {
                core.mails.value.any { it.subject == "test weiterleitung ü" && it.state == MailState.SENT }
            }

            val sent = core.mails.value.first { it.subject == "test weiterleitung ü" }
            assertEquals("DL3XYZ-2", sent.forwardedVia)
            assertEquals("an DL3XYZ-2 zur Weiterleitung übergeben", mailStateLabel(sent))

            val forwarderSabms = core.monitor.value.count {
                it.tx && it.destination == "DL4QB-2" && it.text.startsWith("SABM")
            }
            assertEquals(3, forwarderSabms)

            await("Mail im Outbox-Speicher der Ersatzstation", 30) {
                val st = pc()
                "test weiterleitung ü" in st && "DL9ZZZ" in st && sent.id in st
            }

            core.disconnectLink()
            await("getrennt") { core.link.value == LinkState.Closed }
        } finally {
            relay.stop()
            tmp.deleteRecursively()
        }
    }
}
