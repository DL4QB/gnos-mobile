package de.gnos.mobile.protocol.gnos

import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.system.exitProcess

/**
 * Tests ohne JUnit fuer die Dateiuebertragung und den Mail-Anhang.
 *
 * Aufruf:
 *   FilesTestKt                        - eingebaute Selbsttests
 *   FilesTestKt interop <ein> <aus>    - Vektordatei verarbeiten (Python <-> Kotlin)
 *   FilesTestKt send <req> <aus>       - Frames aus Daten erzeugen (Kotlin -> Python)
 *   FilesTestKt receive <frames> <aus> - Frames empfangen (Python -> Kotlin)
 */

private var failures = 0
private var checks = 0

private fun check(cond: Boolean, msg: String) {
    checks++
    if (!cond) {
        failures++
        println("FAIL: $msg")
    }
}

private fun checkEq(actual: Any?, expected: Any?, msg: String) =
    check(actual == expected, "$msg (erwartet=$expected, erhalten=$actual)")

private fun enc(s: String): String = b64e(s.toByteArray(StandardCharsets.UTF_8))
private fun dec(s: String): String = String(b64d(s), StandardCharsets.UTF_8)
private fun bytes(s: String): ByteArray = s.toByteArray(StandardCharsets.UTF_8)

/** Sammelt gesendete Byte und dekodiert sie als Textzeilen. */
private class Sender {
    val all = ArrayList<ByteArray>()
    val send: (ByteArray) -> Unit = { all.add(it) }
    fun lines(): List<String> = all.map { String(it, StandardCharsets.UTF_8).trimEnd('\r', '\n') }
}

// ---------------------------------------------------------------------------
// Selbsttests
// ---------------------------------------------------------------------------

private fun selfTest() {
    testSafeFilename()
    testParseStart()
    testAck()
    testFileSender()
    testFileReceiver()
    testFileSendSession()
    testBase85()
    testAttachment()
}

private fun testSafeFilename() {
    val cases = mapOf(
        "hello.txt" to "hello.txt",
        "a/b/c.txt" to "c.txt",
        "a\\b\\c.txt" to "a_b_c.txt",
        "../evil.txt" to "evil.txt",
        "CON" to "transfer.bin",
        "con.txt" to "transfer.bin",
        "COM1" to "transfer.bin",
        "nul.txt" to "transfer.bin",
        "." to "transfer.bin",
        ".." to "transfer.bin",
        "" to "transfer.bin",
        "  spaces.txt  " to "spaces.txt",
        "trailing.dot." to "trailing.dot",
        "name with space.txt" to "name with space.txt",
        "umlaut_äöü.bin" to "umlaut_äöü.bin",
        "a:b.txt" to "a_b.txt",
        "a?b.txt" to "a_b.txt",
        "a*b.txt" to "a_b.txt",
        "pipe|name" to "pipe_name",
        "nul\u0000byte" to "nulbyte",
        "  " to "transfer.bin",
        "CON " to "transfer.bin",
        ".hidden" to ".hidden",
        "normal.txt " to "normal.txt",
    )
    for ((input, expected) in cases) {
        checkEq(safeFilename(input), expected, "safeFilename ${input.toByteArray().joinToString("")}")
    }
}

private fun testParseStart() {
    // 4 Felder (unkomprimiert)
    val p1 = parseStartEx("abcdef12 100 ${"a".repeat(64)} ${enc("datei.txt")}")
    checkEq(p1?.transferId, "abcdef12", "parseStart tid")
    checkEq(p1?.size, 100, "parseStart size")
    checkEq(p1?.filename, "datei.txt", "parseStart name")
    checkEq(p1?.wireSize, -1, "parseStart roh")
    checkEq(p1?.sha256, "a".repeat(64), "parseStart sha")

    // 5 Felder mit zlib
    val p2 = parseStartEx("abcdef12 100 ${"b".repeat(64)} ${enc("d.bin")} zlib:90")
    checkEq(p2?.wireSize, 90, "parseStart zlib")

    // kaputte Eingaben
    checkEq(parseStartEx(""), null, "parseStart leer")
    checkEq(parseStartEx("xyz 100 ${"a".repeat(64)} ${enc("d")}"), null, "parseStart tid ungueltig")
    checkEq(parseStartEx("abcdef12 -1 ${"a".repeat(64)} ${enc("d")}"), null, "parseStart size negativ")
    checkEq(parseStartEx("abcdef12 100 ${"a".repeat(64)} ${enc("d")} gzip:90"), null, "parseStart falsche Kodierung")
    checkEq(parseStartEx("abcdef12 100 ${"a".repeat(64)} ${enc("d")} zlib:-1"), null, "parseStart zlib negativ")
    checkEq(parseStartEx("abcdef12 100 ${"a".repeat(64)} ${enc("d")} extra"), null, "parseStart 5. Feld kaputt")
    checkEq(parseStartEx("abcdef12 100 ${"a".repeat(64)} ${enc("d")} zlib:90 x"), null, "parseStart 6 Felder")
}

private fun testAck() {
    checkEq(ackLine("ab12", true, "name (5 bytes)", "START"),
        "GNOS/1 FACK ab12 OK ${enc("name (5 bytes)")} START", "ackLine OK START")
    checkEq(ackLine("ab12", true, "", "START"),
        "GNOS/1 FACK ab12 OK ${enc("ok")} START", "ackLine leere Meldung -> ok")
    checkEq(ackLine("ab12", true, "pfad/x.txt", "END"),
        "GNOS/1 FACK ab12 OK ${enc("pfad/x.txt")} END", "ackLine OK END")
    checkEq(ackLine("ab12", false, "zu gross"),
        "GNOS/1 FACK ab12 ERR ${enc("zu gross")}", "ackLine ERR")
    checkEq(ackLine("ab12", false, "x", "END"),
        "GNOS/1 FACK ab12 ERR ${enc("x")}", "ackLine ERR ignoriert Phase")

    val a = parseAckPhase("ab12 OK ${enc("name (5 bytes)")} START")
    checkEq(a?.transferId, "ab12", "parseAckPhase tid")
    checkEq(a?.ok, true, "parseAckPhase ok")
    checkEq(a?.message, "name (5 bytes)", "parseAckPhase msg")
    checkEq(a?.phase, "START", "parseAckPhase phase")

    val b = parseAckPhase("ab12 ERR ${enc("kaputt")}")
    checkEq(b?.ok, false, "parseAckPhase ERR")
    checkEq(b?.phase, null, "parseAckPhase ERR keine Phase")

    val c = parseAckPhase("ab12 OK abcde")
    checkEq(c?.message, "abcde", "parseAckPhase kaputte b64 bleibt Text")

    checkEq(parseAckPhase("ab12"), null, "parseAckPhase zu kurz")
    checkEq(parseAckPhase(""), null, "parseAckPhase leer")
}

private fun testFileSender() {
    val data = "Hallo Datei mit Umlauten äöüß.\n".repeat(100).toByteArray(StandardCharsets.UTF_8)
    val fs = FileSender(data, "test ä.txt", transferId = "cafe1234", chunkSize = 200, compress = true)
    checkEq(fs.size, data.size, "FileSender size")
    check(fs.compressed, "FileSender komprimiert")
    checkEq(fs.sha256, sha256Hex(data), "FileSender sha")
    // zlib-Roundtrip
    checkEq(zlibDecompressExact(fs.payload, data.size)!!.toList(), data.toList(), "FileSender zlib roundtrip")
    // Kopfzeile
    val head = fs.startLine()
    check(head.startsWith("GNOS/1 FILE cafe1234 ${data.size} ${fs.sha256} ${enc("test ä.txt")} zlib:"), "FileSender Kopf")
    // Bloecke + Ende
    val chunks = (0 until fs.totalChunks).map { fs.dataLine(it) }
    checkEq(chunks.first().substringBefore(' '), "GNOS/1", "FileSender FDATA Praefix")
    checkEq(fs.endLine(), "GNOS/1 FEND cafe1234", "FileSender FEND")
    // alle Bloecke zusammen = Payload
    val re = java.io.ByteArrayOutputStream()
    for (seq in 0 until fs.totalChunks) re.write(fs.chunk(seq))
    checkEq(re.toByteArray().toList(), fs.payload.toList(), "FileSender Bloecke = Payload")
    // unkomprimiert
    val fs2 = FileSender(data, "x.bin", transferId = "cafe1234", compress = false)
    check(!fs2.compressed, "FileSender unkomprimiert")
    check(!fs2.startLine().endsWith("zlib:${fs2.wireSize}"), "FileSender Kopf ohne zlib")
    checkEq(fs2.payload.toList(), data.toList(), "FileSender payload = Daten")
}

private fun testFileReceiver() {
    // gueltiger Empfang (komprimiert)
    val data = "Empfang mit Umlauten äöüß und mehr Text.\n".repeat(80).toByteArray(StandardCharsets.UTF_8)
    val s = Sender()
    var got: FileReceiver.ReceivedFile? = null
    var acceptedName = ""
    var progressCount = 0
    val rc = FileReceiver(s.send)
    rc.onAccepted = { n, _ -> acceptedName = n }
    rc.onProgress = { _, _, _ -> progressCount++ }
    rc.onFinished = { got = it }
    val fs = FileSender(data, "../böse/datei.bin", transferId = "deadbeef", chunkSize = 96)
    rc.start(fs.startLine().substringAfter("FILE "))
    checkEq(s.lines().last(), "GNOS/1 FACK deadbeef OK ${enc("datei.bin (${data.size} bytes, compressed ${fs.wireSize} bytes)")} START",
        "Receiver START FACK")
    checkEq(acceptedName, "datei.bin", "Receiver Name bereinigt")
    for (seq in 0 until fs.totalChunks) rc.data(fs.dataLine(seq).substringAfter("FDATA "))
    check(progressCount > 0, "Receiver Fortschritt gemeldet")
    rc.end(fs.endLine().substringAfter("FEND "))
    checkEq(got?.filename, "datei.bin", "Receiver Ergebnis Name")
    checkEq(got?.size, data.size, "Receiver Ergebnis Groesse")
    checkEq(got?.sha256, sha256Hex(data), "Receiver Ergebnis sha")
    checkEq(got?.data?.toList(), data.toList(), "Receiver Ergebnis Daten")
    checkEq(s.lines().last(), "GNOS/1 FACK deadbeef OK ${enc("datei.bin")} END", "Receiver END FACK")

    // zu gross -> Ablehnung
    val s2 = Sender()
    val rc2 = FileReceiver(s2.send, maxSize = 100)
    rc2.start("cafe0001 200 ${"a".repeat(64)} ${enc("gross.bin")}")
    checkEq(s2.lines().last(), "GNOS/1 FACK cafe0001 ERR ${enc("file too large (200 > 100)")}", "Receiver zu gross")

    // ungueltiger Kopf -> keine Antwort
    val s3 = Sender()
    val rc3 = FileReceiver(s3.send)
    rc3.start("kaputt")
    checkEq(s3.lines().size, 0, "Receiver ungueltiger Kopf ohne FACK")

    // autoAccept aus
    val s4 = Sender()
    val rc4 = FileReceiver(s4.send, autoAccept = false)
    rc4.start("cafe0001 10 ${"a".repeat(64)} ${enc("a.bin")}")
    checkEq(s4.lines().last(), "GNOS/1 FACK cafe0001 ERR ${enc("automatic acceptance disabled")}", "Receiver autoAccept aus")

    // acceptFilter lehnt ab
    val s5 = Sender()
    val rc5 = FileReceiver(s5.send)
    rc5.acceptFilter = { if (it.filename.endsWith(".exe")) "verboten" else null }
    rc5.start("cafe0001 10 ${"a".repeat(64)} ${enc("b.exe")}")
    checkEq(s5.lines().last(), "GNOS/1 FACK cafe0001 ERR ${enc("verboten")}", "Receiver acceptFilter")

    // falsche Blockfolge -> Abbruch
    val s6 = Sender()
    val rc6 = FileReceiver(s6.send)
    rc6.start("cafe0001 4 ${sha256Hex(bytes("abcd"))} ${enc("c.bin")}")
    rc6.data("cafe0001 1 ${enc("xx")}")
    checkEq(s6.lines().last(), "GNOS/1 FACK cafe0001 ERR ${enc("sequence 1 expected 0")}", "Receiver Sequenz")

    // falsche SHA -> Abbruch
    val s7 = Sender()
    val rc7 = FileReceiver(s7.send)
    rc7.start("cafe0001 4 ${"f".repeat(64)} ${enc("d.bin")}")
    rc7.data("cafe0001 0 ${enc("abcd")}")
    rc7.end("cafe0001")
    checkEq(s7.lines().last(), "GNOS/1 FACK cafe0001 ERR ${enc("SHA-256 does not match")}", "Receiver SHA")

    // abgeschnittene Groesse -> Abbruch
    val s8 = Sender()
    val rc8 = FileReceiver(s8.send)
    rc8.start("cafe0001 5 ${sha256Hex(bytes("abcd"))} ${enc("e.bin")}")
    rc8.data("cafe0001 0 ${enc("abcd")}")
    rc8.end("cafe0001")
    checkEq(s8.lines().last(), "GNOS/1 FACK cafe0001 ERR ${enc("wrong size (4 != 5)")}", "Receiver Groesse")

    // unkomprimiert empfangen
    val s9 = Sender()
    var got9: FileReceiver.ReceivedFile? = null
    val rc9 = FileReceiver(s9.send)
    rc9.onFinished = { got9 = it }
    val raw = bytes("roh ohne kompression")
    val fs9 = FileSender(raw, "roh.bin", transferId = "cafe0009", compress = false)
    rc9.start(fs9.startLine().substringAfter("FILE "))
    for (seq in 0 until fs9.totalChunks) rc9.data(fs9.dataLine(seq).substringAfter("FDATA "))
    rc9.end(fs9.endLine().substringAfter("FEND "))
    checkEq(got9?.data?.toList(), raw.toList(), "Receiver unkomprimiert")
}

private fun testFileSendSession() {
    val data = bytes("Senden mit Umlauten äöüß.")
    val s = Sender()
    var done: Pair<Boolean, String>? = null
    var progressTotal = 0
    val sender = FileSender(data, "send.bin", transferId = "f00dbeef")
    val session = FileSendSession(sender, s.send)
    session.onDone = { ok, d -> done = Pair(ok, d) }
    session.onProgress = { sent, _ -> progressTotal = sent }

    var now = 1000L
    session.start(now)
    checkEq(session.phase, FileSendSession.Phase.WAIT_START, "Session wartet auf Start")
    checkEq(s.lines().last(), sender.startLine(), "Session Kopf gesendet")

    // Annahme
    session.onAck("f00dbeef OK ${enc("send.bin (${data.size} bytes, compressed ${sender.wireSize} bytes)")} START")
    checkEq(session.phase, FileSendSession.Phase.WAIT_END, "Session wartet auf Ende")
    check(s.lines().last().startsWith("GNOS/1 FEND f00dbeef"), "Session FEND gesendet")
    checkEq(progressTotal, sender.wireSize, "Session Fortschritt")

    // Ende
    session.onAck("f00dbeef OK ${enc("send.bin")} END")
    checkEq(session.phase, FileSendSession.Phase.DONE, "Session fertig")
    checkEq(done, Pair(true, "send.bin"), "Session Ergebnis ok")

    // Timeout beim Kopf -> Wiederholung, dann Abbruch
    val s2 = Sender()
    var done2: Pair<Boolean, String>? = null
    val session2 = FileSendSession(FileSender(data, "t.bin", transferId = "abcd0001"), s2.send,
        startTimeoutMs = 1000, maxStartAttempts = 2)
    session2.onDone = { ok, d -> done2 = Pair(ok, d) }
    var now2 = 0L
    session2.start(now2)
    now2 += 1001
    session2.tick(now2)
    checkEq(s2.lines().size, 2, "Session Kopf wiederholt")
    now2 += 1001
    session2.tick(now2)
    checkEq(done2, Pair(false, "timeout waiting for the file to be accepted"), "Session Kopf-Timeout")

    // ERR beim Start -> Ablehnung
    val s3 = Sender()
    var done3: Pair<Boolean, String>? = null
    val session3 = FileSendSession(FileSender(data, "r.bin", transferId = "abcd0002"), s3.send)
    session3.onDone = { ok, d -> done3 = Pair(ok, d) }
    session3.start(0)
    session3.onAck("abcd0002 ERR ${enc("peer refused")}")
    checkEq(done3, Pair(false, "peer refused"), "Session ERR Ablehnung")

    // End-Timeout
    val s4 = Sender()
    var done4: Pair<Boolean, String>? = null
    val session4 = FileSendSession(FileSender(data, "e.bin", transferId = "abcd0003"), s4.send,
        endTimeoutMs = 1000)
    session4.onDone = { ok, d -> done4 = Pair(ok, d) }
    session4.start(0)
    session4.onAck("abcd0003 OK ${enc("ok")} START")
    var now4 = 0L
    session4.tick(now4) // setzt End-Deadline
    now4 += 1001
    session4.tick(now4)
    checkEq(done4, Pair(false, "timeout waiting for the final confirmation"), "Session End-Timeout")
}

private fun testBase85() {
    val cases = mapOf(
        "" to "",
        "a" to "VE",
        "ab" to "VPX",
        "abc" to "VPaz",
        "abcd" to "VPa!s",
        "abcde" to "VPa!sWd",
        "hello world" to "Xk~0{Zy<MXa%^M",
    )
    for ((input, expected) in cases) {
        checkEq(b85encode(input.toByteArray(StandardCharsets.US_ASCII)), expected, "b85encode($input)")
    }
    // alle Bytewerte roundtrip
    val all = ByteArray(256) { it.toByte() }
    checkEq(b85decode(b85encode(all))!!.toList(), all.toList(), "b85 roundtrip 256 Byte")
    checkEq(b85decode(b85encode(ByteArray(0)))!!.size, 0, "b85 roundtrip leer")
    // Dekodieren wie Python
    checkEq(b85decode("")!!.size, 0, "b85decode leer")
    checkEq(b85decode("z")!!.size, 0, "b85decode z")
    checkEq(b85decode("ab")!!.toList(), listOf<Byte>('q'.code.toByte()), "b85decode ab")
    // Ueberlauf -> null
    checkEq(b85decode("~~~~~"), null, "b85decode Ueberlauf")
    checkEq(b85decode("üüüüü"), null, "b85decode ungueltiges Zeichen")
}

private fun testAttachment() {
    val data = "Hallo äöü!".toByteArray(StandardCharsets.UTF_8)
    val body = "Betreff\nZeile eins\n"
    val packed = packAttachment(body, "test ä.txt", data)
    // bekannter Vektor (Python)
    checkEq(packed,
        "Betreff\nZeile eins\n\n\nGNOS-ATTACHMENT/1 {\"name\": \"test \\u00e4.txt\", \"size\": 13, \"sha256\": \"7da8ed18c99fe6c0fed44520ac9c6314612ac70998f68a3dde2624c59674e1bd\"}\nNMUSjZy>{@!?we`Ap\nGNOS-ATTACHMENT-END",
        "packAttachment Vektor")

    val (text, att) = unpackAttachment(packed)
    checkEq(text, body, "unpack Text")
    checkEq(att?.name, "test ä.txt", "unpack Name")
    checkEq(att?.size, data.size, "unpack Groesse")
    checkEq(att?.data?.toList(), data.toList(), "unpack Daten")

    // fehlerhafte Daten bleiben Text
    checkEq(unpackAttachment("nur Text ohne Anhang").second, null, "unpack ohne Anhang")
    val bad = "Text\n\nGNOS-ATTACHMENT/1 {\"name\":\"x\"}\n!!NICHTB85!!\nGNOS-ATTACHMENT-END"
    val (btext, batt) = unpackAttachment(bad)
    checkEq(btext, bad, "unpack kaputt bleibt Text")
    checkEq(batt, null, "unpack kaputt kein Anhang")

    // falsche SHA
    val fakesha = "Text\n\nGNOS-ATTACHMENT/1 {\"name\": \"x.txt\", \"size\": 4, \"sha256\": \"${"0".repeat(64)}\"}\n${b85encode(bytes("abcd"))}\nGNOS-ATTACHMENT-END"
    checkEq(unpackAttachment(fakesha).second, null, "unpack falsche SHA")

    // zu gross -> wirft
    var threw = false
    try {
        packAttachment("b", "x", ByteArray(MAX_ATTACHMENT + 1))
    } catch (e: IllegalArgumentException) {
        threw = true
    }
    check(threw, "packAttachment zu gross wirft")

    // ungueltiger Name -> wirft
    threw = false
    try {
        packAttachment("b", ".", bytes("x"))
    } catch (e: IllegalArgumentException) {
        threw = true
    }
    check(threw, "packAttachment ungueltiger Name wirft")
}

// ---------------------------------------------------------------------------
// Interop-Modi
// ---------------------------------------------------------------------------

/** Vektordatei verarbeiten (Python erzeugt, Kotlin antwortet). */
private fun runInterop(inPath: String, outPath: String) {
    val out = ArrayList<String>()
    for (raw in File(inPath).readLines(StandardCharsets.UTF_8)) {
        val line = raw.trimEnd('\r')
        if (line.isEmpty() || line.startsWith("#")) continue
        val f = line.split('\t')
        try {
            when (f[0]) {
                "SF" -> out.add("SF\t${enc(safeFilename(dec(f[1])))}")
                "PS" -> {
                    val p = parseStartEx(dec(f[1]))
                    if (p == null) out.add("PS\tDROP\t-\t-\t-\t-")
                    else out.add("PS\t${p.transferId}\t${p.size}\t${p.sha256}\t${enc(p.filename)}\t${p.wireSize}")
                }
                "AL" -> {
                    val phase = if (f[4] == "-") null else f[4]
                    out.add("AL\t${enc(ackLine(f[1], f[2] == "1", dec(f[3]), phase))}")
                }
                "AP" -> {
                    val a = parseAckPhase(dec(f[1]))
                    if (a == null) out.add("AP\tDROP\t-\t-\t-")
                    else out.add("AP\t${a.transferId}\t${if (a.ok) 1 else 0}\t${enc(a.message)}\t${a.phase ?: "-"}")
                }
                "MA" -> {
                    val packed = packAttachment(dec(f[1]), dec(f[2]), b64d(f[3]))
                    out.add("MA\t${enc(packed)}")
                }
                "MU" -> {
                    val (text, att) = unpackAttachment(dec(f[1]))
                    if (att == null) out.add("MU\t${enc(text)}\t-")
                    else out.add("MU\t${enc(text)}\t${enc(att.name)}\t${att.size}\t${b64e(att.data)}")
                }
                "FS" -> {
                    val sender = FileSender(b64d(f[3]), dec(f[2]), transferId = f[1],
                        chunkSize = f[4].toInt(), compress = f[5] == "1")
                    val frames = ArrayList<String>()
                    frames.add(sender.startLine())
                    for (seq in 0 until sender.totalChunks) frames.add(sender.dataLine(seq))
                    frames.add(sender.endLine())
                    out.add("FS\t" + frames.joinToString("\t") { enc(it) })
                }
                else -> out.add("ERR\tunbekannter Typ ${f[0]}")
            }
        } catch (e: Exception) {
            out.add("ERR\t${e.javaClass.simpleName}: ${e.message}")
        }
    }
    File(outPath).writeText(out.joinToString("\n") + "\n", StandardCharsets.UTF_8)
}

/** Frames aus Daten erzeugen (Kotlin -> Python). */
private fun runSend(reqPath: String, outPath: String) {
    val f = File(reqPath).readLines(StandardCharsets.UTF_8).firstOrNull()?.split('\t') ?: emptyList()
    val sender = FileSender(b64d(f[2]), dec(f[1]), transferId = f[0],
        chunkSize = f[3].toInt(), compress = f[4] == "1")
    val frames = ArrayList<String>()
    frames.add(sender.startLine())
    for (seq in 0 until sender.totalChunks) frames.add(sender.dataLine(seq))
    frames.add(sender.endLine())
    File(outPath).writeText(frames.joinToString("\t") { enc(it) } + "\n", StandardCharsets.UTF_8)
}

/** Frames empfangen (Python -> Kotlin): FACK-Zeilen und Ergebnis ausgeben. */
private fun runReceive(framesPath: String, outPath: String, receiveDir: String) {
    val out = ArrayList<String>()
    val facks = ArrayList<String>()
    var received: FileReceiver.ReceivedFile? = null
    val rc = FileReceiver(send = { facks.add(String(it, StandardCharsets.UTF_8).trimEnd('\r', '\n')) },
        receiveDir = receiveDir)
    rc.onFinished = { received = it }

    fun dispatch(line: String) {
        if (!line.startsWith("GNOS/1 ")) return
        val rest = line.substring(7)
        val cmd = rest.substringBefore(' ').uppercase()
        val arg = if (' ' in rest) rest.substringAfter(' ') else ""
        when (cmd) {
            "FILE" -> rc.start(arg)
            "FDATA" -> rc.data(arg)
            "FEND" -> rc.end(arg)
            else -> { /* ignorieren */ }
        }
    }

    for (raw in File(framesPath).readLines(StandardCharsets.UTF_8)) {
        val line = raw.trimEnd('\r')
        if (line.isEmpty()) continue
        dispatch(dec(line))
    }
    for (fl in facks) out.add("F\t${enc(fl)}")
    if (received == null) {
        out.add("R\t-\t-\t-\t-")
    } else {
        out.add("R\t${enc(received.filename)}\t${received.size}\t${received.sha256}\t${b64e(received.data)}")
    }
    File(outPath).writeText(out.joinToString("\n") + "\n", StandardCharsets.UTF_8)
}

// ---------------------------------------------------------------------------

fun main(args: Array<String>) {
    when (args.getOrNull(0)) {
        "interop" -> runInterop(args[1], args[2])
        "send" -> runSend(args[1], args[2])
        "receive" -> runReceive(args[1], args[2], args.getOrNull(3) ?: "")
        else -> {
            selfTest()
            println("Files-Tests: $checks Pruefungen, $failures Fehler")
            if (failures > 0) exitProcess(1)
        }
    }
}
