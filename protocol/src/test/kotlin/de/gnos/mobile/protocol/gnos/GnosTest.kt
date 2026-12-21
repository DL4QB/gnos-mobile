package de.gnos.mobile.protocol.gnos

import de.gnos.mobile.protocol.BcResult
import de.gnos.mobile.protocol.bcCheck
import de.gnos.mobile.protocol.bcSign
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.zip.Deflater
import kotlin.system.exitProcess

/**
 * Tests ohne JUnit fuer die GNOS-Anwendungsschicht.
 *
 * Aufruf:
 *   GnosTestKt                       - eingebaute Selbsttests
 *   GnosTestKt interop <ein> <aus>   - Vektordatei verarbeiten (Python <-> Kotlin)
 *   GnosTestKt smtp <call> <datei>   - SMTP-Lite-Server auf stdin/stdout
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

/** Sammelt gesendete Bytes und dekodiert sie als Textzeilen. */
private class Sender {
    val all = ArrayList<ByteArray>()
    val send: (ByteArray) -> Unit = { all.add(it) }
    fun lines(): List<String> = all.map { String(it, StandardCharsets.UTF_8).trimEnd('\r', '\n') }
    fun text(): String = all.joinToString("") { String(it, StandardCharsets.UTF_8) }
}

// ---------------------------------------------------------------------------
// Selbsttests
// ---------------------------------------------------------------------------

private fun selfTest() {
    testValidCall()
    testChatSession()
    testBroadcast()
    testMailSender()
    testMailReceiver()
    testMailQuery()
    testMercuryMail()
    testFileResumeStore()
    testMailSenderResume()
    testMailReceiverResume()
    testConvers()
    testBcsync()
}

private fun testValidCall() {
    check(validCall("DL1ABC"), "validCall DL1ABC")
    check(validCall("DL1ABC-7"), "validCall DL1ABC-7")
    check(validCall("dl1abc"), "validCall klein")
    check(!validCall("123456"), "validCall nur Ziffern")
    check(!validCall("DL"), "validCall zu kurz")
    check(validCall("DL1ABC-16"), "validCall ssid 2-stellig")
    check(!validCall("DL1ABC-100"), "validCall ssid 3-stellig")
    check(!validCall("DL1ABC-X"), "validCall ssid nicht numerisch")
    check(!validCall(""), "validCall leer")
    check(!validCall("DL1ABC@gnos"), "validCall mit @")
}

private fun testChatSession() {
    val s = Sender()
    var hello: ChatSession.Hello? = null
    var helloPeer = ""
    val chats = ArrayList<Pair<String, String>>()
    val cs = ChatSession("DL1ABC", "handy", "DL2XYZ", s.send)
    cs.onHello = { peer, h -> helloPeer = peer; hello = h }
    cs.onChat = { peer, text -> chats.add(Pair(peer, text)) }

    cs.sendHello()
    checkEq(s.lines().last(), "GNOS/1 HELLO DL1ABC handy caps=zlib,box", "HELLO senden")

    cs.sendChat("Hallo Welt")
    checkEq(s.lines().last(), "GNOS/1 CHAT Hallo Welt", "CHAT senden")

    // Empfang, auch zerstueckelt
    cs.onData(bytes("GNOS/1 HELLO DL2XYZ host caps=zlib,box\n"))
    checkEq(hello?.call, "DL2XYZ", "HELLO call")
    checkEq(hello?.host, "host", "HELLO host")
    checkEq(hello?.caps, setOf("zlib", "box"), "HELLO caps")
    checkEq(helloPeer, "DL2XYZ", "HELLO peer")

    cs.onData(bytes("GNOS/1 CHAT "))
    cs.onData(bytes("Grüße\n"))
    checkEq(chats.last(), Pair("DL2XYZ", "Grüße"), "CHAT empfangen")

    cs.onData(bytes("GNOS/1 NOTICE Wartung\n"))
    checkEq(chats.last(), Pair("DL2XYZ", "[note] Wartung"), "NOTICE empfangen")

    // unbekannte GNOS/1-Zeilen ignorieren
    val before = chats.size
    cs.onData(bytes("GNOS/1 MESH x\nGNOS/1 UKW y\nGNOS/1 FBIN a 0 4\nGNOS/1 BBSYNC BIN k 0 4\n"))
    checkEq(chats.size, before, "unbekannte GNOS/1-Zeilen ignoriert")

    // Klartext ohne GNOS/1 als Text
    cs.onData(bytes("Hallo direkt\r\n"))
    checkEq(chats.last(), Pair("DL2XYZ", "Hallo direkt"), "Klartext gemeldet")

    // CR als Zeilenende
    cs.onData(bytes("GNOS/1 CHAT eins\rzwei\n"))
    checkEq(chats.last(), Pair("DL2XYZ", "zwei"), "CR/LF Trennung")

    // MAIL-Zeile wird an onMail weitergereicht und mit MAILOK beantwortet
    var gotMail: Mail? = null
    cs.onMail = { gotMail = it }
    val mailEnv = "From: DL2XYZ\nTo: DL1ABC\nSubject: Betreff\nMsgid: m1\nDate: Thu, 01 Jan 1970 00:00:00 +0000\n\nHallo\n"
    cs.onData(bytes("GNOS/1 MAIL ${enc(mailEnv)}\n"))
    checkEq(gotMail?.from, "DL2XYZ", "ChatSession MAIL from")
    checkEq(gotMail?.to, "DL1ABC", "ChatSession MAIL to")
    checkEq(s.lines().last(), "GNOS/1 MAILOK ${enc("m1")}", "ChatSession MAILOK")
}

private fun testBroadcast() {
    val line = Broadcast.info("DL1ABC", "Hallo Rundruf", prio = false)
    val parsed = Broadcast.parse(line)
    checkEq(parsed?.call, "DL1ABC", "Broadcast call")
    checkEq(parsed?.text, "Hallo Rundruf", "Broadcast text")
    checkEq(parsed?.prio, false, "Broadcast prio")
    checkEq(parsed?.check, BcResult.OK, "Broadcast ok")

    // [PRIO]
    val prioLine = Broadcast.info("DL1ABC", "Wichtig", prio = true)
    val prio = Broadcast.parse(prioLine)
    checkEq(prio?.prio, true, "Broadcast prio gesetzt")
    checkEq(prio?.text, "Wichtig", "Broadcast prio text")

    // falsche Pruefziffer -> verwerfen
    val bad = Broadcast.parse("GNOS/1 BROADCAST DL1ABC Kaputt ~0000")
    checkEq(bad, null, "Broadcast falsche Pruefziffer verworfen")

    // ohne Pruefziffer -> unverifiziert
    val none = Broadcast.parse("GNOS/1 BROADCAST DL1ABC Ohne Ziffer")
    checkEq(none?.text, "Ohne Ziffer", "Broadcast ohne Ziffer")
    checkEq(none?.check, BcResult.NONE, "Broadcast none")

    // kein Rundruf
    checkEq(Broadcast.parse("GNOS/1 CHAT hallo"), null, "kein Broadcast")

    // leerer Text -> verwerfen
    checkEq(Broadcast.parse("GNOS/1 BROADCAST DL1ABC ${bcSign("DL1ABC", "")}"), null, "leerer Broadcast")
}

private fun testMailSender() {
    val s = Sender()
    val ms = MailSender("DL1ABC", s.send)

    // Umschlag-Format
    val mail = Mail("DL1ABC", "DL2XYZ", "Betreff", "Zeile1\nZeile2", "m1")
    val env = ms.buildEnvelope(mail, "", 0)
    check(env.startsWith("From: DL1ABC\nTo: DL2XYZ\nSubject: Betreff\nMsgid: m1\nDate: "), "Umschlag Kopf")
    check(env.endsWith("\nZeile1\nZeile2\n"), "Umschlag Body")

    // kleine Mail -> einzelne MAIL-Zeile
    var result: Pair<Boolean, String>? = null
    ms.onResult = { ok, d -> result = Pair(ok, d) }
    check(ms.sendMail(mail, created = 0), "kleine Mail gesendet")
    checkEq(s.lines().size, 1, "eine MAIL-Zeile")
    check(s.lines()[0].startsWith("GNOS/1 MAIL "), "MAIL Praefix")
    val sent = s.lines()[0].removePrefix("GNOS/1 MAIL ")
    checkEq(String(b64d(sent), StandardCharsets.UTF_8), env, "MAIL Payload = Umschlag")

    // grosse Mail -> MAILB/MAILEND
    val s2 = Sender()
    val ms2 = MailSender("DL1ABC", s2.send)
    val bigBody = StringBuilder()
    while (bigBody.length < 6000) bigBody.append("Inhalt mit Umlauten äöüß.\n")
    val big = Mail("DL1ABC", "DL2XYZ", "Gross", bigBody.toString(), "m2")
    check(ms2.sendMail(big, created = 0), "grosse Mail gesendet")
    val lines = s2.lines()
    check(lines.last().startsWith("GNOS/1 MAILEND m2 "), "MAILEND am Ende")
    val parts = lines.filter { it.startsWith("GNOS/1 MAILB ") }
    check(parts.isNotEmpty(), "MAILB Bloecke vorhanden")
    checkEq(parts.first().removePrefix("GNOS/1 MAILB ").split(' ')[2], parts.size.toString(), "Bloecke Anzahl")
    // zusammenbauen
    val sb = StringBuilder()
    for (l in parts) {
        val f = l.removePrefix("GNOS/1 MAILB ").split(' ')
        sb.append(String(b64d(f[3]), StandardCharsets.UTF_8))
    }
    checkEq(sb.toString(), ms2.buildEnvelope(big, "", 0), "MAILB Reassembly = Umschlag")

    // MAILOK
    ms.onData(bytes("GNOS/1 MAILOK ${enc("m1")}\n"))
    checkEq(result, Pair(true, "delivered"), "MAILOK ok")

    // MAILERR
    ms.onData(bytes("GNOS/1 MAILERR ${enc("Speicher voll")}\n"))
    checkEq(result, Pair(false, "Speicher voll"), "MAILERR Grund")

    // MAILOK mit fremder ID -> ignorieren
    ms.onData(bytes("GNOS/1 MAILOK ${enc("fremd")}\n"))
    checkEq(result, Pair(false, "Speicher voll"), "fremde MAILOK ignoriert")

    // zu grosse Mail -> nicht senden
    val s3 = Sender()
    val ms3 = MailSender("DL1ABC", s3.send)
    val hugeBody = "x".repeat(70000)
    check(!ms3.sendMail(Mail("DL1ABC", "DL2XYZ", "Riesig", hugeBody, "m3")), "zu grosse Mail abgelehnt")
    checkEq(s3.lines().size, 0, "nichts gesendet")
}

private fun testMailReceiver() {
    testSmtpData()
    testSmtpZdata()
    testSmtpBroken()
}

private fun testSmtpData() {
    val s = Sender()
    var got: Mail? = null
    val rc = MailReceiver("DL1ABC", s.send)
    rc.onMail = { got = it }
    rc.start()

    fun feed(cmd: String) = rc.onData(bytes("$cmd\r\n"))

    feed("EHLO gnos")
    feed("MAIL FROM:<DL2XYZ>")
    feed("RCPT TO:<DL1ABC>")
    feed("DATA")
    feed("From: DL2XYZ <dl2xyz@gnos>")
    feed("To: DL1ABC <dl1abc@gnos>")
    feed("Subject: Grüße aus München")
    feed("Message-ID: <m1>")
    feed("")
    feed("Zeile eins")
    feed("..punkt")
    feed("...doppelp")
    feed(".")
    feed("QUIT")

    checkEq(s.lines()[0], "220 DL1ABC gnos-ng SMTP ready", "SMTP Begruessung")
    checkEq(s.lines()[1], "250 DL1ABC gnos-ng XZLIB", "SMTP EHLO")
    checkEq(s.lines()[2], "250 sender ok", "SMTP MAIL FROM")
    checkEq(s.lines()[3], "250 recipient ok", "SMTP RCPT TO")
    checkEq(s.lines()[4], "354 end with <CRLF>.<CRLF>", "SMTP DATA")
    checkEq(s.lines()[5], "250 message accepted", "SMTP accepted")
    checkEq(s.lines()[6], "221 bye", "SMTP QUIT")

    checkEq(got?.from, "DL2XYZ", "Mail from")
    checkEq(got?.to, "DL1ABC", "Mail to")
    checkEq(got?.subject, "Grüße aus München", "Mail subject")
    checkEq(got?.msgid, "m1", "Mail msgid")
    checkEq(got?.body, "Zeile eins\n.punkt\n..doppelp", "Mail body (Punkt-Entstuffing)")
}

private fun testSmtpZdata() {
    val s = Sender()
    var got: Mail? = null
    val rc = MailReceiver("DL1ABC", s.send)
    rc.onMail = { got = it }
    rc.start()

    val chunk = "Grüße aus München – Zeile mit Umlauten äöüß, Punkt . und Strich.\n"
    val sb = StringBuilder()
    while (sb.length < 20000) sb.append(chunk)
    val body = sb.toString()
    val plain = (
        "From: DL2XYZ <dl2xyz@gnos>\n" +
        "To: DL1ABC <dl1abc@gnos>\n" +
        "Subject: Groß\n" +
        "Message-ID: <m2>\n" +
        "\n" +
        body
        ).toByteArray(StandardCharsets.UTF_8)
    val packed = zlibCompress(plain)

    fun feed(cmd: String) = rc.onData(bytes("$cmd\r\n"))

    feed("EHLO gnos")
    feed("MAIL FROM:<DL2XYZ>")
    feed("RCPT TO:<DL1ABC>")
    feed("ZDATA ${packed.size}")
    rc.onData(packed)
    feed("QUIT")

    checkEq(s.lines()[4], "354 send ${packed.size} bytes", "SMTP ZDATA")
    checkEq(s.lines()[5], "250 message accepted", "SMTP ZDATA accepted")
    checkEq(got?.subject, "Groß", "ZDATA subject")
    checkEq(got?.msgid, "m2", "ZDATA msgid")
    checkEq(got?.body, body, "ZDATA body (20 KB)")
}

private fun testSmtpBroken() {
    // kaputtes ZDATA
    val s1 = Sender()
    val r1 = MailReceiver("DL1ABC", s1.send)
    fun feed1(cmd: String) = r1.onData(bytes("$cmd\r\n"))
    feed1("EHLO gnos")
    feed1("MAIL FROM:<DL2XYZ>")
    feed1("RCPT TO:<DL1ABC>")
    feed1("ZDATA 10")
    r1.onData(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))
    checkEq(s1.lines().last(), "451 bad compressed data", "kaputtes ZDATA")

    // unbekannter Befehl
    val s2 = Sender()
    val r2 = MailReceiver("DL1ABC", s2.send)
    r2.onData(bytes("FUBAR\r\n"))
    checkEq(s2.lines().last(), "500 command not recognized", "unbekannter Befehl")

    // fremder Empfaenger
    val s3 = Sender()
    val r3 = MailReceiver("DL1ABC", s3.send)
    r3.onData(bytes("EHLO gnos\r\n"))
    r3.onData(bytes("MAIL FROM:<DL2XYZ>\r\n"))
    r3.onData(bytes("RCPT TO:<DL2XYZ>\r\n"))
    checkEq(s3.lines().last(), "550 no such user here", "fremder Empfaenger")

    // RCPT vor MAIL
    val s4 = Sender()
    val r4 = MailReceiver("DL1ABC", s4.send)
    r4.onData(bytes("RCPT TO:<DL1ABC>\r\n"))
    checkEq(s4.lines().last(), "503 MAIL FROM first", "RCPT vor MAIL")

    // ungueltiges Rufzeichen
    val s5 = Sender()
    val r5 = MailReceiver("DL1ABC", s5.send)
    r5.onData(bytes("EHLO gnos\r\n"))
    r5.onData(bytes("MAIL FROM:<DL2XYZ>\r\n"))
    r5.onData(bytes("RCPT TO:<x>\r\n"))
    checkEq(s5.lines().last(), "550 invalid recipient", "ungueltiger Empfaenger")

    // zu grosse DATA-Zeile -> Abbruch
    val s6 = Sender()
    var fin = false
    val r6 = MailReceiver("DL1ABC", s6.send)
    r6.onFinish = { fin = true }
    r6.onData(bytes("EHLO gnos\r\n"))
    r6.onData(bytes("MAIL FROM:<DL2XYZ>\r\n"))
    r6.onData(bytes("RCPT TO:<DL1ABC>\r\n"))
    r6.onData(bytes("DATA\r\n"))
    r6.onData(ByteArray(MAX_MAIL_SIZE + 10) { 'a'.code.toByte() })
    checkEq(s6.lines().last(), "552 line too large", "zu grosse DATA-Zeile")
    check(fin, "onFinish nach Abbruch")
}

private fun testMailQuery() {
    checkEq(MailQuery.query("DL1ABC"), "GNOS/1 MAILQ DL1ABC", "MAILQ bauen")
    checkEq(MailQuery.parse("GNOS/1 MAILQA 3"), 3, "MAILQA lesen")
    checkEq(MailQuery.parse("GNOS/1 MAILQA 0"), 0, "MAILQA null")
    checkEq(MailQuery.parse("GNOS/1 MAILQA kaputt"), 0, "MAILQA kaputt -> 0")
    checkEq(MailQuery.parse("GNOS/1 CHAT hallo"), null, "keine MAILQA")
}

private fun testMercuryMail() {
    // Umschlag wie MailSender (gleiches Format wie app.py _build_mail_envelope).
    fun envelope(from: String, to: String, subject: String, body: String, msgid: String): String =
        MailSender(from) {}.buildEnvelope(Mail(from, to, subject, body, msgid), "", 0)

    // einzelne kleine Mail an eigene Station
    val s = Sender()
    var got: Mail? = null
    val mr = MercuryMailReceiver("DL1ABC", s.send)
    mr.onMail = { got = it }
    mr.mail(enc(envelope("DL2XYZ", "DL1ABC", "Betreff", "Hallo\n", "m1")))
    checkEq(s.lines().last(), "GNOS/1 MAILOK ${enc("m1")}", "Mercury MAILOK")
    checkEq(got?.from, "DL2XYZ", "Mercury from")
    checkEq(got?.to, "DL1ABC", "Mercury to")
    checkEq(got?.subject, "Betreff", "Mercury subject")
    checkEq(got?.msgid, "m1", "Mercury msgid")
    checkEq(got?.body, "Hallo\n", "Mercury body")

    // fremder Empfaenger -> MAILERR not for this station
    val s2 = Sender()
    val mr2 = MercuryMailReceiver("DL1ABC", s2.send)
    mr2.mail(enc(envelope("DL2XYZ", "DL5ZZZ", "Betreff", "Hallo\n", "m2")))
    checkEq(s2.lines().last(), "GNOS/1 MAILERR ${enc("not for this station")}", "Mercury fremd")

    // ungueltiger Empfaenger -> MAILERR invalid recipient
    val s3 = Sender()
    val mr3 = MercuryMailReceiver("DL1ABC", s3.send)
    mr3.mail(enc(envelope("DL2XYZ", "x", "Betreff", "Hallo\n", "m3")))
    checkEq(s3.lines().last(), "GNOS/1 MAILERR ${enc("invalid recipient")}", "Mercury ungueltig")

    // ohne From -> MAILERR invalid envelope
    val s4 = Sender()
    val mr4 = MercuryMailReceiver("DL1ABC", s4.send)
    mr4.mail(enc("To: DL1ABC\nSubject: x\n\nbody\n"))
    checkEq(s4.lines().last(), "GNOS/1 MAILERR ${enc("invalid envelope")}", "Mercury ohne From")

    // kaputte base64 -> MAILERR invalid encoding
    val s5 = Sender()
    val mr5 = MercuryMailReceiver("DL1ABC", s5.send)
    mr5.mail("!!!nicht base64!!!")
    checkEq(s5.lines().last(), "GNOS/1 MAILERR ${enc("invalid encoding")}", "Mercury encoding")

    // MAILB/MAILEND zusammensetzen
    val s6 = Sender()
    var got6: Mail? = null
    val mr6 = MercuryMailReceiver("DL1ABC", s6.send)
    mr6.onMail = { got6 = it }
    val big = envelope("DL2XYZ", "DL1ABC", "Gross", "a".repeat(5000) + "\n", "m6")
    val raw = bytes(big)
    val total = (raw.size + MAIL_CHUNK - 1) / MAIL_CHUNK
    for (seq in 0 until total) {
        val from = seq * MAIL_CHUNK
        val to = minOf(raw.size, from + MAIL_CHUNK)
        mr6.mailPart("m6 $seq $total ${b64e(raw.copyOfRange(from, to))}")
    }
    mr6.mailEnd("m6 $total")
    checkEq(s6.lines().last(), "GNOS/1 MAILOK ${enc("m6")}", "Mercury MAILB OK")
    checkEq(got6?.body, "a".repeat(5000) + "\n", "Mercury MAILB body")

    // kaputter Block (falsche Felderzahl)
    val s7 = Sender()
    val mr7 = MercuryMailReceiver("DL1ABC", s7.send)
    mr7.mailPart("m7 0 2")
    checkEq(s7.lines().last(), "GNOS/1 MAILERR ${enc("invalid mail block")}", "Mercury kaputter Block")

    // ungueltige Blocknummer
    val s7b = Sender()
    val mr7b = MercuryMailReceiver("DL1ABC", s7b.send)
    mr7b.mailPart("m7 5 2 abc")
    checkEq(s7b.lines().last(), "GNOS/1 MAILERR ${enc("invalid block number")}", "Mercury Blocknummer")

    // MAILEND ohne vollstaendige Bloecke -> mail incomplete
    val s8 = Sender()
    val mr8 = MercuryMailReceiver("DL1ABC", s8.send)
    mr8.mailPart("m8 0 2 ${b64e(bytes("xxxx"))}")
    mr8.mailEnd("m8 2")
    checkEq(s8.lines().last(), "GNOS/1 MAILERR ${enc("mail incomplete")}", "Mercury unvollstaendig")

    // Groessengrenze (kleines maxMailSize erzwungen)
    val s9 = Sender()
    val mr9 = MercuryMailReceiver("DL1ABC", s9.send, maxMailSize = 50)
    mr9.mail(enc(envelope("DL2XYZ", "DL1ABC", "Betreff", "Hallo\n", "m9")))
    checkEq(s9.lines().last(), "GNOS/1 MAILERR ${enc("mail too large")}", "Mercury zu gross")

    // doppelte msgid -> erneut MAILOK und erneut geliefert (Dedup macht receiveMail)
    val s10 = Sender()
    var count = 0
    val mr10 = MercuryMailReceiver("DL1ABC", s10.send)
    mr10.onMail = { count++ }
    val envDup = envelope("DL2XYZ", "DL1ABC", "Betreff", "Hallo\n", "m1")
    mr10.mail(enc(envDup))
    mr10.mail(enc(envDup))
    checkEq(s10.lines().last(), "GNOS/1 MAILOK ${enc("m1")}", "Mercury duplikat MAILOK")
    checkEq(count, 2, "Mercury duplikat geliefert")
}

private fun testFileResumeStore() {
    val dir = Files.createTempDirectory("gnos-resume").toFile()
    val file = File(dir, "transfers.dat")
    val scope = "smtp:DL4QB-2:DL4QB-2:DL1ABC-7"
    val data = "Hallo Welt mit Umlauten äöüß.\n".repeat(60).toByteArray(StandardCharsets.UTF_8)
    val digest = sha256Hex(data)

    // begin/append/finish im Klartext
    val store = FileResumeStore(file)
    checkEq(store.begin(scope, digest, data.size, "plain", 65536), 0, "begin leer")
    var off = 0
    while (off < data.size) {
        val end = minOf(data.size, off + RESUME_CHUNK)
        off = store.append(scope, digest, off, b64std(data.copyOfRange(off, end)))
    }
    checkEq(off, data.size, "append vollstaendig")
    checkEq(store.append(scope, digest, 0, b64std(data.copyOfRange(0, RESUME_CHUNK))), data.size, "append idempotent")
    check(store.finish(scope, digest, 65536).contentEquals(data), "finish Inhalt")
    store.completed(scope, digest)

    // gleiche Datei, neue Instanz (Neustart): Zustand bleibt erhalten
    val store2 = FileResumeStore(file)
    checkEq(store2.begin(scope, digest, data.size, "plain", 65536), data.size, "Neustart Laenge")

    // zlib-Codec: gespeichert wird der komprimierte Strom, geliefert der entpackte
    val plain = "Komprimierte Mail äöüß.\n".repeat(120).toByteArray(StandardCharsets.UTF_8)
    val packed = zlibCompress(plain)
    val zdigest = sha256Hex(packed)
    checkEq(store2.begin(scope, zdigest, packed.size, "zlib", 65536), 0, "zlib begin")
    var zoff = 0
    while (zoff < packed.size) {
        val end = minOf(packed.size, zoff + RESUME_CHUNK)
        zoff = store2.append(scope, zdigest, zoff, b64std(packed.copyOfRange(zoff, end)))
    }
    check(store2.finish(scope, zdigest, 65536).contentEquals(plain), "zlib entpackt")

    // Fehlerfaelle
    var failed = false
    try { store2.begin(scope, "nicht-hex", 1, "plain", 65536) } catch (e: IllegalArgumentException) { failed = true }
    check(failed, "ungueltiger Hash abgelehnt")
    failed = false
    try { store2.begin(scope, sha256Hex(byteArrayOf(1)), 999999, "plain", 65536) } catch (e: IllegalArgumentException) { failed = true }
    check(failed, "zu grosse Mail abgelehnt")
    failed = false
    try { store2.begin(scope, sha256Hex(byteArrayOf(1)), 1, "gzip", 65536) } catch (e: IllegalArgumentException) { failed = true }
    check(failed, "ungueltiger Codec abgelehnt")
    failed = false
    val wrongDigest = sha256Hex("anderer Inhalt".toByteArray(StandardCharsets.UTF_8))
    val wrongData = "ganz andere Daten".toByteArray(StandardCharsets.UTF_8)
    store2.begin(scope, wrongDigest, wrongData.size, "plain", 65536)
    store2.append(scope, wrongDigest, 0, b64std(wrongData))
    try { store2.finish(scope, wrongDigest, 65536) } catch (e: IllegalArgumentException) { failed = true }
    check(failed, "Checksumme falsch erkannt")
    checkEq(store2.begin(scope, wrongDigest, wrongData.size, "plain", 65536), 0, "nach Fehler von vorn")
    dir.deleteRecursively()
}

private fun testMailSenderResume() {
    val bigBody = StringBuilder()
    while (bigBody.length < 6000) bigBody.append("Inhalt mit Umlauten äöüß und Fortsetzung.\n")
    val mail = Mail("DL1ABC", "DL2XYZ", "Fortsetzung", bigBody.toString(), "mr1")

    val s = Sender()
    var result: Pair<Boolean, String>? = null
    val ms = MailSender("DL1ABC", s.send)
    ms.onResult = { ok, d -> result = Pair(ok, d) }
    check(ms.sendMail(mail, created = 0, resume = true), "Resume-Mail gesendet")

    val begin = s.lines().first()
    check(begin.startsWith("GNOS/1 MAILX BEGIN "), "MAILX BEGIN Praefix")
    val bp = begin.removePrefix("GNOS/1 MAILX BEGIN ").split(' ')
    checkEq(bp.size, 3, "BEGIN Felder")
    val digest = bp[0]
    val total = bp[1].toInt()
    check(bp[2] == "zlib" || bp[2] == "plain", "BEGIN codec")
    checkEq(digest.length, 64, "Digest 64 Hex")

    // 354 RESUME 0 -> erster BLOCK
    ms.onData(bytes("GNOS/1 MAILRES ${enc("354 RESUME $digest 0")}\n"))
    check(s.lines().last().startsWith("GNOS/1 MAILX BLOCK $digest 0 "), "erster BLOCK")

    // alle Bloecke bestaetigen und die Nutzdaten mitsammeln
    var offset = 0
    val out = java.io.ByteArrayOutputStream()
    while (true) {
        val last = s.lines().last()
        when {
            last.startsWith("GNOS/1 MAILX BLOCK ") -> {
                val p = last.removePrefix("GNOS/1 MAILX BLOCK ").split(' ')
                checkEq(p[0], digest, "BLOCK digest")
                checkEq(p[1].toInt(), offset, "BLOCK offset")
                val chunk = b64stdDecode(p[2])
                out.write(chunk)
                offset += chunk.size
                ms.onData(bytes("GNOS/1 MAILRES ${enc("250 BLOCK $digest $offset")}\n"))
            }
            last.startsWith("GNOS/1 MAILX END ") -> break
            else -> {
                check(false, "unerwartete Zeile: $last")
                break
            }
        }
    }
    checkEq(offset, total, "alle Bytes gesendet")
    checkEq(sha256Hex(out.toByteArray()), digest, "SHA-256 stimmt")
    check(s.lines().last().startsWith("GNOS/1 MAILX END $digest"), "MAILX END")

    ms.onData(bytes("GNOS/1 MAILOK ${enc("mr1")}\n"))
    checkEq(result, Pair(true, "delivered"), "Resume MAILOK")

    // Fortsetzung mit vorhandenem Offset (kein Nullstart)
    val s2 = Sender()
    val ms2 = MailSender("DL1ABC", s2.send)
    ms2.sendMail(mail, created = 0, resume = true)
    val d2 = s2.lines().first().removePrefix("GNOS/1 MAILX BEGIN ").split(' ')[0]
    ms2.onData(bytes("GNOS/1 MAILRES ${enc("354 RESUME $d2 7")}\n"))
    check(s2.lines().last().startsWith("GNOS/1 MAILX BLOCK $d2 7 "), "Resume-Offset uebernommen")

    // 451 -> Fehler
    val s3 = Sender()
    var r3: Pair<Boolean, String>? = null
    val ms3 = MailSender("DL1ABC", s3.send)
    ms3.onResult = { ok, d -> r3 = Pair(ok, d) }
    ms3.sendMail(mail, created = 0, resume = true)
    ms3.onData(bytes("GNOS/1 MAILRES ${enc("451 mail resume cache full")}\n"))
    checkEq(r3, Pair(false, "mail resume cache full"), "Resume 451 Fehler")
}

private fun testMailReceiverResume() {
    val dir = Files.createTempDirectory("gnos-resume-rx").toFile()
    val file = File(dir, "transfers.dat")
    val envelope = (
        "From: DL2XYZ <dl2xyz@gnos>\nTo: DL1ABC <dl1abc@gnos>\n" +
            "Subject: Fortsetzung\nMessage-ID: <mr1>\n\n" +
            "Zeile eins\n.punkt\n..doppelp"
        ).toByteArray(StandardCharsets.UTF_8)
    val digest = sha256Hex(envelope)

    // Teil 1: Abbruch mitten in der Uebertragung (kein END)
    val s1 = Sender()
    val r1 = MailReceiver("DL1ABC", s1.send, resumeStore = FileResumeStore(file), resumePeer = "DL2XYZ")
    fun feed1(cmd: String) = r1.onData(bytes("$cmd\r\n"))
    feed1("EHLO gnos")
    check(s1.lines().last().endsWith(" XMAILRESUME1"), "EHLO nennt XMAILRESUME1")
    feed1("MAIL FROM:<DL2XYZ>")
    feed1("RCPT TO:<DL1ABC>")
    feed1("XMAIL BEGIN $digest ${envelope.size} plain")
    checkEq(s1.lines().last(), "354 RESUME $digest 0", "BEGIN 0")
    val half = envelope.size / 2
    feed1("XMAIL BLOCK $digest 0 ${b64std(envelope.copyOfRange(0, half))}")
    check(s1.lines().last().startsWith("250 BLOCK $digest $half"), "BLOCK bestaetigt")

    // Teil 2: Fortsetzen nach Neustart (neue Instanz, gleiche Datei)
    val s2 = Sender()
    var got: Mail? = null
    val r2 = MailReceiver("DL1ABC", s2.send, resumeStore = FileResumeStore(file), resumePeer = "DL2XYZ")
    r2.onMail = { got = it }
    fun feed2(cmd: String) = r2.onData(bytes("$cmd\r\n"))
    feed2("EHLO gnos")
    feed2("MAIL FROM:<DL2XYZ>")
    feed2("RCPT TO:<DL1ABC>")
    feed2("XMAIL BEGIN $digest ${envelope.size} plain")
    checkEq(s2.lines().last(), "354 RESUME $digest $half", "Fortsetzung Offset")
    feed2("XMAIL BLOCK $digest $half ${b64std(envelope.copyOfRange(half, envelope.size))}")
    check(s2.lines().last().startsWith("250 BLOCK $digest ${envelope.size}"), "Rest bestaetigt")
    feed2("XMAIL END $digest")
    checkEq(s2.lines().last(), "250 message accepted", "END angenommen")
    checkEq(got?.from, "DL2XYZ", "Resume from")
    checkEq(got?.subject, "Fortsetzung", "Resume subject")
    checkEq(got?.msgid, "mr1", "Resume msgid")
    checkEq(got?.body, "Zeile eins\n.punkt\n..doppelp", "Resume body")
    feed2("QUIT")

    // kaputte Checksumme -> 451 und von vorn
    val s3 = Sender()
    val r3 = MailReceiver("DL1ABC", s3.send, resumeStore = FileResumeStore(file), resumePeer = "DL2XYZ")
    fun feed3(cmd: String) = r3.onData(bytes("$cmd\r\n"))
    feed3("EHLO gnos")
    feed3("MAIL FROM:<DL2XYZ>")
    feed3("RCPT TO:<DL1ABC>")
    val badDigest = sha256Hex("anderer Inhalt".toByteArray(StandardCharsets.UTF_8))
    feed3("XMAIL BEGIN $badDigest ${envelope.size} plain")
    feed3("XMAIL BLOCK $badDigest 0 ${b64std(envelope)}")
    feed3("XMAIL END $badDigest")
    check(s3.lines().last().startsWith("451 "), "kaputte Checksumme 451")
    dir.deleteRecursively()
}

private fun testConvers() {
    checkEq(Convers.normalizeChannel(""), "#gnos", "Channel leer -> Standard")
    checkEq(Convers.normalizeChannel("Runde"), "#runde", "Channel Praefix und klein")
    checkEq(Convers.normalizeChannel("&Test-1"), "&test-1", "Channel &")
    checkEq(Convers.normalizeChannel("#a b"), null, "Channel ungueltig")
    checkEq(Convers.normalizeNick(""), "N0CALL", "Nick leer")
    checkEq(Convers.normalizeNick("DL1ABC-1"), "DL1ABC-1", "Nick gueltig")
    checkEq(Convers.normalizeNick("A!B C", "X"), "ABC", "Nick bereinigt")

    checkEq(Convers.inviteLine("12-1", "#gnos", "DL1ABC", "Thema"), "GNOS/1 CONVERS INVITE 12-1 #gnos DL1ABC Thema", "INVITE")
    checkEq(Convers.inviteLine("12-1", "#gnos", "DL1ABC"), "GNOS/1 CONVERS INVITE 12-1 #gnos DL1ABC", "INVITE ohne Thema")
    checkEq(Convers.acceptLine("12-1", "#gnos", "DL1ABC"), "GNOS/1 CONVERS ACCEPT 12-1 #gnos DL1ABC", "ACCEPT")
    checkEq(Convers.declineLine("12-1", "busy"), "GNOS/1 CONVERS DECLINE 12-1 busy", "DECLINE")
    checkEq(Convers.joinLine("#gnos", "DL1ABC-1"), "GNOS/1 CONVERS JOIN #gnos DL1ABC-1", "JOIN")
    checkEq(Convers.msgLine("#gnos", "DL1ABC", "Hallo\nWelt"), "GNOS/1 CONVERS MSG #gnos DL1ABC Hallo Welt", "MSG")
    checkEq(Convers.actionLine("#gnos", "DL1ABC", "winkt"), "GNOS/1 CONVERS ACTION #gnos DL1ABC winkt", "ACTION")
    checkEq(Convers.privLine("#gnos", "DL1ABC", "DL2XYZ", "leise"), "GNOS/1 CONVERS PRIV #gnos DL1ABC DL2XYZ leise", "PRIV")
    checkEq(Convers.topicLine("#gnos", "Runde"), "GNOS/1 CONVERS TOPIC #gnos Runde", "TOPIC")
    checkEq(Convers.leaveLine("#gnos", "DL1ABC"), "GNOS/1 CONVERS LEAVE #gnos DL1ABC", "LEAVE")
    checkEq(Convers.whoLine("#gnos"), "GNOS/1 CONVERS WHO #gnos", "WHO")
    checkEq(Convers.namesLine("#gnos", listOf("DL2XYZ", "DL1ABC")), "GNOS/1 CONVERS NAMES #gnos DL1ABC,DL2XYZ", "NAMES")

    val ev = Convers.parse("msg #gnos DL1ABC Hallo Welt")
    checkEq(ev?.verb, "MSG", "parse Verb")
    checkEq(ev?.parts, listOf("#gnos", "DL1ABC", "Hallo", "Welt"), "parse Teile")
    checkEq(Convers.parse(""), null, "parse leer")
}

private fun testBcsync() {
    val json = """[{"ts":1000.5,"call":"DL1ABC","text":"Hallo äöü\nZeile","rep":false,"prio":true,"uv":false},""" +
        """{"ts":900.0,"call":"dl2xyz-3","text":"Gruß","rep":true,"prio":false,"uv":true}]"""
    val def = Deflater(9)
    def.setInput(json.toByteArray(StandardCharsets.UTF_8))
    def.finish()
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(1024)
    while (!def.finished()) {
        val n = def.deflate(buf)
        if (n > 0) out.write(buf, 0, n)
    }
    def.end()
    val b64 = Base64.getEncoder().encodeToString(out.toByteArray())
    val parts = b64.chunked(5)
    val session = Bcsync.Session(0.0) { 2000.0 }
    parts.forEachIndexed { idx, p ->
        check(!session.done, "Session noch offen")
        session.onLine("PART ${idx + 1} ${parts.size} $p")
    }
    check(session.onLine("END ${parts.size} 2"), "Session END")
    checkEq(session.error, null, "Bcsync kein Fehler")
    checkEq(session.entries.size, 2, "Bcsync 2 Eintraege")
    checkEq(session.entries[0].call, "DL2XYZ-3", "Bcsync sortiert und gross")
    checkEq(session.entries[0].rep, true, "Bcsync rep")
    checkEq(session.entries[0].uv, true, "Bcsync uv")
    checkEq(session.entries[1].text, "Hallo äöüZeile", "Bcsync Text (Steuerzeichen entfernt)")
    checkEq(session.entries[1].prio, true, "Bcsync prio")

    // Fehlerhafte Teile
    val bad = Bcsync.Session(0.0) { 2000.0 }
    bad.onLine("PART 1 2 xxx")
    check(bad.onLine("END 2 1"), "unvollstaendig fertig")
    check(bad.error != null, "unvollstaendig Fehler")

    val unfinished = Bcsync.Session(0.0) { 2000.0 }
    unfinished.onLine("PART 1 1 !!!kaputt!!!")
    unfinished.onLine("END 1 0")
    check(unfinished.error != null, "kaputte Daten Fehler")

    // cleanRemote: ungueltige/zu alte/zu neue Eintraege verwerfen
    val now = 10_000.0
    val raw = listOf(
        Bcsync.Entry(now - 100, "DL1ABC", "Ok"),
        Bcsync.Entry(now - 1000, "1234", "Bad Call"),
        Bcsync.Entry(now - 1000, "DL1ABC", ""),
        Bcsync.Entry(now - 5000, "DL1ABC", "Zu alt"),
        Bcsync.Entry(now + 5000, "DL1ABC", "Zu neu"),
        Bcsync.Entry(now - 50, "DL1ABC", "x".repeat(400)),
    )
    val clean = Bcsync.cleanRemote(raw, now - 3600, now)
    checkEq(clean.size, 2, "cleanRemote Anzahl")
    checkEq(clean[1].text.length, Bcsync.MAX_TEXT, "cleanRemote Text begrenzt")

    // merge: Grundrufzeichen, normalisierter Text, Toleranz, paarweise
    val local = listOf(
        Bcsync.Entry(1000.0, "DL1ABC-1", "Hallo   Welt"),
        Bcsync.Entry(2000.0, "DL2XYZ", "Doppelt"),
    )
    val remote = listOf(
        Bcsync.Entry(1500.0, "dl1abc-9", "Hallo Welt"),
        Bcsync.Entry(2100.0, "DL2XYZ", "Doppelt"),
        Bcsync.Entry(2500.0, "DL2XYZ", "Doppelt"),
        Bcsync.Entry(5000.0, "DL1ABC", "Hallo Welt"),
    )
    val missing = Bcsync.merge(local, remote)
    checkEq(missing.size, 2, "merge fehlende Anzahl")
    checkEq(missing[0].ts, 2500.0, "merge zweiter gleicher Text fehlt")
    checkEq(missing[1].ts, 5000.0, "merge ausserhalb Toleranz fehlt")
}

// ---------------------------------------------------------------------------
// Interop (Vektordatei, Python <-> Kotlin)
// ---------------------------------------------------------------------------

private fun runInterop(inPath: String, outPath: String) {
    val out = ArrayList<String>()
    for (raw in File(inPath).readLines(StandardCharsets.UTF_8)) {
        val line = raw.trimEnd('\r')
        if (line.isEmpty() || line.startsWith("#")) continue
        val f = line.split('\t')
        try {
            when (f[0]) {
                "BI" -> {
                    val info = Broadcast.info(f[1], dec(f[2]), f[3] == "1")
                    out.add("BI\t${enc(info)}")
                }
                "BP" -> {
                    val r = Broadcast.parse(dec(f[2]), dec(f[1]))
                    if (r == null) out.add("BP\tDROP\t-\t-\t-")
                    else out.add("BP\t${r.check.name}\t${r.call}\t${enc(r.text)}\t${if (r.prio) 1 else 0}")
                }
                "ENV" -> {
                    val mail = Mail(f[1], f[2], dec(f[3]), dec(f[5]), f[4])
                    val path = dec(f[6])
                    val created = f[7].toLong()
                    val frames = ArrayList<ByteArray>()
                    val ms = MailSender(f[1]) { frames.add(it) }
                    ms.sendMail(mail, path = path, created = created)
                    val env = ms.buildEnvelope(mail, path, created)
                    val parts = ArrayList<String>()
                    parts.add(enc(env))
                    for (fr in frames) parts.add(enc(String(fr, StandardCharsets.UTF_8)))
                    out.add("ENV\t" + parts.joinToString("\t"))
                }
                "MQ" -> {
                    val n = MailQuery.parse(dec(f[1]))
                    out.add("MQ\t${n ?: "-"}")
                }
                "BCP" -> {
                    val session = Bcsync.Session(f[1].toDouble()) { f[2].toDouble() }
                    for (i in 3 until f.size) {
                        val words = dec(f[i]).split(' ', limit = 2)
                        if (words.size == 2) {
                            session.onLine("${words[0]} ${words[1]}")
                        }
                    }
                    val entries = session.entries
                    val parts = ArrayList<String>()
                    parts.add("BCS")
                    parts.add((session.error ?: "-"))
                    parts.add(entries.size.toString())
                    for (e in entries) {
                        val row = listOf(
                            e.ts.toString(), e.call, e.text,
                            if (e.rep) "1" else "0",
                            if (e.prio) "1" else "0",
                            if (e.uv) "1" else "0",
                        ).joinToString("\t")
                        parts.add(enc(row))
                    }
                    out.add(parts.joinToString("\t"))
                }
                "CVP" -> {
                    val ev = Convers.parse(dec(f[1]))
                    if (ev == null) out.add("CVP\t-")
                    else {
                        val parts = ArrayList<String>()
                        parts.add("CVP")
                        parts.add(ev.verb)
                        parts.add(ev.parts.size.toString())
                        for (p in ev.parts) parts.add(enc(p))
                        out.add(parts.joinToString("\t"))
                    }
                }
                "IML" -> {
                    val payload = Imgsync.b64UrlDecode(f[1])
                    val headers = Imgsync.parseHeaders(payload)
                    val latest = Imgsync.chooseLatestImage(headers)
                    out.add(
                        "IML\t${headers.size}\t${latest?.id ?: "-"}\t${latest?.sender ?: ""}\t" +
                            enc(latest?.text ?: "")
                    )
                }
                "IMU" -> {
                    val body = Imgsync.b64UrlDecode(f[1])
                    val header = Imgsync.uploadHeader(
                        id = Imgsync.imageId(body),
                        sender = f[2],
                        createdSec = f[3].toDouble(),
                        text = dec(f[4]),
                        size = body.size,
                        mime = Imgsync.ALLOWED_MIME,
                    )
                    val payload = Imgsync.pushPayload(header)
                    out.add("IMU\t${Imgsync.b64UrlEncode(payload)}")
                }
                "CVB" -> {
                    val kind = f[1]
                    val a = (2 until f.size).map { dec(f[it]) }
                    val line = when (kind) {
                        "invite" -> Convers.inviteLine(a[0], a[1], a[2], a.getOrElse(3) { "" })
                        "accept" -> Convers.acceptLine(a[0], a[1], a[2])
                        "decline" -> Convers.declineLine(a[0], a[1])
                        "join" -> Convers.joinLine(a[0], a[1])
                        "msg" -> Convers.msgLine(a[0], a[1], a[2])
                        "action" -> Convers.actionLine(a[0], a[1], a[2])
                        "priv" -> Convers.privLine(a[0], a[1], a[2], a[3])
                        "topic" -> Convers.topicLine(a[0], a[1])
                        "leave" -> Convers.leaveLine(a[0], a[1])
                        "who" -> Convers.whoLine(a[0])
                        "names" -> Convers.namesLine(a[0], a.drop(1))
                        else -> error("unbekannt")
                    }
                    out.add("CVB\t${enc(line + "\n")}")
                }
                "RSND" -> {
                    val mail = Mail(f[1], f[2], dec(f[3]), dec(f[5]), f[4])
                    val path = dec(f[6])
                    val created = f[7].toLong()
                    val frames = ArrayList<ByteArray>()
                    var result: Pair<Boolean, String>? = null
                    val ms = MailSender(f[1]) { frames.add(it) }
                    ms.onResult = { ok, d -> result = Pair(ok, d) }
                    ms.sendMail(mail, path = path, created = created, resume = true)
                    // Zustandsmaschine lokal mit "ab 0" antreiben; die Python-Seite
                    // prueft die erzeugten MAILX-Zeilen gegen MailTransferCache.
                    var guard = 0
                    while (result == null && guard++ < 100000) {
                        val last = String(frames.last(), StandardCharsets.UTF_8).trimEnd('\r', '\n')
                        when {
                            last.startsWith("GNOS/1 MAILX BEGIN ") -> {
                                val digest = last.substringAfter("BEGIN ").split(' ')[0]
                                ms.onData(bytes("GNOS/1 MAILRES ${enc("354 RESUME $digest 0")}\n"))
                            }
                            last.startsWith("GNOS/1 MAILX BLOCK ") -> {
                                val p = last.substringAfter("BLOCK ").split(' ')
                                val offset = p[1].toInt() + b64stdDecode(p[2]).size
                                ms.onData(bytes("GNOS/1 MAILRES ${enc("250 BLOCK ${p[0]} $offset")}\n"))
                            }
                            last.startsWith("GNOS/1 MAILX END ") -> {
                                ms.onData(bytes("GNOS/1 MAILOK ${enc(f[4])}\n"))
                            }
                            else -> break
                        }
                    }
                    val parts = ArrayList<String>()
                    parts.add(enc(ms.buildEnvelope(mail, path, created)))
                    for (fr in frames) parts.add(enc(String(fr, StandardCharsets.UTF_8)))
                    parts.add(if (result?.first == true) "OK" else "ERR")
                    out.add("RSND\t" + parts.joinToString("\t"))
                }
                else -> out.add("ERR\tunbekannter Typ ${f[0]}")
            }
        } catch (e: Exception) {
            out.add("ERR\t${e.javaClass.simpleName}: ${e.message}")
        }
    }
    File(outPath).writeText(out.joinToString("\n") + "\n", StandardCharsets.UTF_8)
}

// ---------------------------------------------------------------------------
// SMTP-Server-Modus (Interop mit Python SmtpClient ueber Pipes)
// ---------------------------------------------------------------------------

private fun runSmtp(localCall: String, mailFile: String?, resumePeer: String? = null, storeFile: String? = null) {
    var done = false
    val store = if (resumePeer != null && storeFile != null) FileResumeStore(File(storeFile)) else null
    val rc = MailReceiver(
        localCall,
        send = { data ->
            System.out.write(data)
            System.out.flush()
        },
        resumeStore = store,
        resumePeer = resumePeer ?: "",
    )
    if (mailFile != null) {
        rc.onMail = { mail ->
            val line = listOf(mail.from, mail.to, enc(mail.subject), enc(mail.msgid ?: ""), enc(mail.body))
                .joinToString("\t")
            File(mailFile).writeText(line + "\n", StandardCharsets.UTF_8)
        }
    }
    rc.onFinish = { done = true }
    rc.start()
    val buf = ByteArray(8192)
    val stdin = System.`in`
    while (!done) {
        val n = stdin.read(buf)
        if (n < 0) break
        rc.onData(buf.copyOfRange(0, n))
    }
    System.out.flush()
}

// ---------------------------------------------------------------------------
// Mercury-Server-Modus (Interop mit Python, Vergleich gegen app.py)
// ---------------------------------------------------------------------------

private fun runMercury(inPath: String, outPath: String) {
    val out = ArrayList<String>()
    for (raw in File(inPath).readLines(StandardCharsets.UTF_8)) {
        val line = raw.trimEnd('\r')
        if (line.isEmpty() || line.startsWith("#")) continue
        val f = line.split('\t')
        try {
            val s = Sender()
            var got: Mail? = null
            val cs = ChatSession(f[1], "handy", "DL2XYZ", s.send)
            cs.onMail = { got = it }
            for (i in 2 until f.size) {
                cs.onData(bytes(dec(f[i]) + "\n"))
            }
            val replies = s.lines()
            val mailTxt = if (got == null) "-" else
                enc(listOf(got.from, got.to, got.subject, got.msgid ?: "", got.body).joinToString("\t"))
            val parts = ArrayList<String>()
            parts.add("MG")
            parts.add(replies.size.toString())
            for (r in replies) parts.add(enc(r))
            parts.add(mailTxt)
            out.add(parts.joinToString("\t"))
        } catch (e: Exception) {
            out.add("ERR\t${e.javaClass.simpleName}: ${e.message}")
        }
    }
    File(outPath).writeText(out.joinToString("\n") + "\n", StandardCharsets.UTF_8)
}

// ---------------------------------------------------------------------------

fun main(args: Array<String>) {
    when (args.getOrNull(0)) {
        "interop" -> runInterop(args[1], args[2])
        "smtp" -> runSmtp(args[1], args.getOrNull(2), args.getOrNull(3), args.getOrNull(4))
        "mercury" -> runMercury(args[1], args[2])
        else -> {
            selfTest()
            println("GNOS-Tests: $checks Pruefungen, $failures Fehler")
            if (failures > 0) exitProcess(1)
        }
    }
}
