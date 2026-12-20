package de.gnos.mobile.protocol

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.util.HexFormat
import java.util.Random
import kotlin.system.exitProcess

/**
 * Eigene Tests ohne JUnit: main() mit Pruefungen, Exit 1 bei Fehler.
 *
 * Aufruf:  ProtocolTestKt <eingabe-vektoren> <ausgabe-vektoren>
 *   - <eingabe-vektoren> : von Python erzeugte Vektoren (Python -> Kotlin)
 *   - <ausgabe-vektoren> : von Kotlin erzeugte Vektoren (Kotlin -> Python)
 * Beide Argumente sind optional; ohne Argumente laufen nur die eingebauten
 * Selbsttests.
 */

private val HEX = HexFormat.of()

private var failures = 0
private var checks = 0

private fun check(cond: Boolean, msg: String) {
    checks++
    if (!cond) {
        failures++
        println("FAIL: $msg")
    }
}

private fun checkEq(actual: Any?, expected: Any?, msg: String) {
    check(actual == expected, "$msg (erwartet=$expected, erhalten=$actual)")
}

private fun toHex(b: ByteArray): String = HEX.formatHex(b)
private fun fromHex(s: String): ByteArray = HEX.parseHex(s)
private fun hexOrEmpty(s: String): ByteArray = if (s == "-") ByteArray(0) else fromHex(s)
private fun strOrEmpty(s: String): String = if (s == "-") "" else s

// ---------------------------------------------------------------------------
// Eingebaute Selbsttests (ohne Python)
// ---------------------------------------------------------------------------

private fun selfTest() {
    // parseCall und Address
    val a = parseCall("dl1abc")
    checkEq(a.call, "DL1ABC", "parseCall gross")
    checkEq(a.ssid, 0, "parseCall ssid")
    val a2 = parseCall("DL1ABC-7")
    checkEq(a2.call, "DL1ABC", "parseCall basis")
    checkEq(a2.ssid, 7, "parseCall ssid7")
    checkEq(a2.toString(), "DL1ABC-7", "Address.toString")

    // kaputte Eingaben -> IllegalArgumentException
    var threw = false
    try { parseCall("DL1ABCDEF") } catch (e: IllegalArgumentException) { threw = true }
    check(threw, "parseCall zu lang wirft")
    threw = false
    try { parseCall("DL1ABC-16") } catch (e: IllegalArgumentException) { threw = true }
    check(threw, "parseCall ssid>15 wirft")
    threw = false
    try { parseCall("") } catch (e: IllegalArgumentException) { threw = true }
    check(threw, "parseCall leer wirft")

    // Frame.fromBytes zu kurz
    threw = false
    try { Frame.fromBytes(ByteArray(14)) } catch (e: IllegalArgumentException) { threw = true }
    check(threw, "fromBytes zu kurz wirft")

    // fehlendes Adressende (Last-Bit nie gesetzt) -> IllegalArgumentException
    threw = false
    try {
        // 11 Adressen ohne gesetztes Last-Bit (Adressende fehlt)
        val addr = fromHex("88986282848660")
        val buf = ByteArray(addr.size * 11) { addr[it % addr.size] }
        Frame.fromBytes(buf)
    } catch (e: IllegalArgumentException) { threw = true }
    check(threw, "fehlendes Adressende wirft")

    // Zufallsbytes: NUR IllegalArgumentException (keine andere Exception)
    val rnd = Random(1)
    var bad = 0
    for (i in 0 until 1000) {
        val b = ByteArray(rnd.nextInt(40))
        rnd.nextBytes(b)
        try {
            Frame.fromBytes(b)
        } catch (e: IllegalArgumentException) {
            bad++
        } catch (e: Exception) {
            check(false, "Zufallsbytes werfen ${e.javaClass.simpleName} statt IllegalArgumentException")
        }
    }
    check(bad > 0, "Zufallsbytes werfen IllegalArgumentException")

    // KISS-Decoder wirft nicht auf Zufallsbytes
    val kd = KissDecoder()
    val junk = ByteArray(64)
    Random(2).nextBytes(junk)
    kd.feed(junk) // darf nicht werfen
    check(true, "KISS verwerfen ohne Exception")

    // encode/decode roundtrip einer Adresse
    val enc = a2.encode(last = true)
    checkEq(enc.size, 7, "Address.encode Laenge")
    val dec = Address.decode(enc, true)
    checkEq(dec.call, "DL1ABC", "Address roundtrip call")
    checkEq(dec.ssid, 7, "Address roundtrip ssid")
}

// ---------------------------------------------------------------------------
// Vektor-Parsen und -Pruefen (Python -> Kotlin)
// ---------------------------------------------------------------------------

private fun parseAddressSpec(spec: String): Address {
    val p = spec.split(':')
    return Address(p[0], p[1].toInt(), p[2] == "1")
}

private fun verifyVectors(path: String) {
    for ((idx, rawLine) in File(path).readLines(StandardCharsets.UTF_8).withIndex()) {
        val line = rawLine.trimEnd('\r')
        if (line.isEmpty() || line.startsWith("#")) continue
        val f = line.split('\t')
        try {
            when (f[0]) {
                "F" -> verifyFrame(f, idx)
                "D" -> verifyDecode(f, idx)
                "K" -> verifyKiss(f, idx)
                "KD" -> verifyKissDecode(f, idx)
                "H" -> verifyHamnet(f, idx)
                "HN" -> verifyParseNonce(f, idx)
                "HI" -> verifyIdFrame(f, idx)
                "B" -> verifyBcSign(f, idx)
                "BC" -> verifyBcCheck(f, idx)
                "FA" -> verifyFactory(f, idx)
                else -> check(false, "Zeile $idx: unbekannter Typ ${f[0]}")
            }
        } catch (e: Exception) {
            check(false, "Zeile $idx: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}

private fun verifyFrame(f: List<String>, idx: Int) {
    // F dst_call dst_ssid dst_cbit src_call src_ssid src_cbit control pid info_hex digis encoded_hex describe
    val dst = Address(f[1], f[2].toInt(), f[3] == "1")
    val src = Address(f[4], f[5].toInt(), f[6] == "1")
    val control = f[7].toInt()
    val pid = if (f[8] == "-") null else f[8].toInt(16)
    val info = hexOrEmpty(f[9])
    val digis = if (f[10] == "-") emptyList() else f[10].split(',').map { parseAddressSpec(it) }
    val frame = Frame(dst, src, control, pid, info, digis)
    checkEq(toHex(frame.toBytes()), f[11], "F[$idx] encode")
    checkEq(frame.describe(), f[12], "F[$idx] describe")
}

private fun verifyDecode(f: List<String>, idx: Int) {
    val raw = fromHex(f[1])
    val frame = Frame.fromBytes(raw)
    checkEq(frame.describe(), f[2], "D[$idx] describe")
    checkEq(toHex(frame.toBytes()), f[1], "D[$idx] re-encode")
}

private fun verifyKiss(f: List<String>, idx: Int) {
    val payload = hexOrEmpty(f[3])
    val got = encodeKiss(payload, f[1].toInt(), f[2].toInt())
    checkEq(toHex(got), f[4], "K[$idx] encode")
}

private fun verifyKissDecode(f: List<String>, idx: Int) {
    val stream = fromHex(f[1])
    val dec = KissDecoder()
    val frames = mutableListOf<Triple<Int, Int, ByteArray>>()
    for (b in stream) frames.addAll(dec.feed(byteArrayOf(b)))
    val expectedGreeting = strOrEmpty(f[2])
    checkEq(dec.greeting, expectedGreeting, "KD[$idx] greeting")
    val expectedFrames = if (f[3] == "-") emptyList() else f[3].split(',')
    checkEq(frames.size, expectedFrames.size, "KD[$idx] frame count")
    for (i in expectedFrames.indices) {
        val p = expectedFrames[i].split(':')
        val port = p[0].toInt()
        val cmd = p[1].toInt()
        val payload = hexOrEmpty(p[2])
        checkEq(frames[i].first, port, "KD[$idx] port")
        checkEq(frames[i].second, cmd, "KD[$idx] cmd")
        checkEq(toHex(frames[i].third), toHex(payload), "KD[$idx] payload")
    }
    // auch am Stueck einspeisen (nicht zerstueckelt) muss identisch sein
    val dec2 = KissDecoder()
    val frames2 = dec2.feed(stream)
    checkEq(frames2.size, frames.size, "KD[$idx] whole feed count")
}

private fun verifyHamnet(f: List<String>, idx: Int) {
    val got = authCode(strOrEmpty(f[1]), strOrEmpty(f[2]), strOrEmpty(f[3]))
    checkEq(got, f[4], "H[$idx] authCode")
}

private fun verifyParseNonce(f: List<String>, idx: Int) {
    checkEq(parseNonce(f[1]), strOrEmpty(f[2]), "HN[$idx] parseNonce")
}

private fun verifyIdFrame(f: List<String>, idx: Int) {
    val got = idFrame(f[1], strOrEmpty(f[2]), strOrEmpty(f[3]))
    checkEq(toHex(got), f[4], "HI[$idx] idFrame")
}

private fun verifyBcSign(f: List<String>, idx: Int) {
    val got = bcSign(f[1], strOrEmpty(f[2]), f[3].toInt())
    checkEq(got, f[4], "B[$idx] bcSign")
}

private fun verifyBcCheck(f: List<String>, idx: Int) {
    val (res, text) = bcCheck(f[1], strOrEmpty(f[2]))
    checkEq(res.name.lowercase(), f[3], "BC[$idx] result")
    checkEq(text, strOrEmpty(f[4]), "BC[$idx] text")
}

private fun verifyFactory(f: List<String>, idx: Int) {
    val name = f[1]
    val src = parseCall(f[2])
    val dst = parseCall(f[3])
    val frame: Frame = when (name) {
        "ui" -> ui(src, dst, hexOrEmpty(f[4]), f[5].toInt(),
            if (f[6] == "-") null else f[6].split(',').map { parseCall(it) })
        "sabm" -> sabm(src, dst, f[4] == "1")
        "ua" -> ua(src, dst, f[4] == "1")
        "dm" -> dm(src, dst, f[4] == "1")
        "disc" -> disc(src, dst, f[4] == "1")
        "rr" -> rr(src, dst, f[4].toInt(), f[5] == "1", f[6] == "1")
        "rnr" -> rnr(src, dst, f[4].toInt(), f[5] == "1", f[6] == "1")
        "rej" -> rej(src, dst, f[4].toInt(), f[5] == "1", f[6] == "1")
        "iframe" -> iframe(src, dst, f[4].toInt(), f[5].toInt(), hexOrEmpty(f[6]), f[7].toInt(), f[8] == "1")
        else -> throw IllegalArgumentException("unbekannte Fabrik $name")
    }
    // encoded_hex steht an zweitletzter, describe an letzter Stelle
    val encoded = f[f.size - 2]
    val describe = f[f.size - 1]
    checkEq(toHex(frame.toBytes()), encoded, "FA[$idx] $name encode")
    checkEq(frame.describe(), describe, "FA[$idx] $name describe")
}

// ---------------------------------------------------------------------------
// Vektor-Erzeugung (Kotlin -> Python)
// ---------------------------------------------------------------------------

private val DIGI_POOL = listOf("DL3MC", "DB0SEP", "DL4QB-2", "DL1ABC-7", "DL2XYZ-3")

private fun randomCallsign(rnd: Random): String {
    val base = listOf("DL1ABC", "DL2XYZ", "DL3MC", "DB0SEP", "DL4QB")[rnd.nextInt(5)]
    val ssid = rnd.nextInt(16)
    return if (ssid == 0) base else "$base-$ssid"
}

private fun randomFrame(rnd: Random): Frame {
    val src = parseCall(randomCallsign(rnd))
    val dst = parseCall(randomCallsign(rnd))
    val type = rnd.nextInt(11)
    val infoLen = rnd.nextInt(257)
    val info = ByteArray(infoLen).also { rnd.nextBytes(it) }
    val digis = List(rnd.nextInt(4)) { parseCall(DIGI_POOL[rnd.nextInt(DIGI_POOL.size)]) }
    return when (type) {
        0 -> ui(src, dst, info, PID_NO_L3, digis)
        1 -> ui(src, dst, info, if (rnd.nextBoolean()) PID_IP else PID_NO_L3, digis)
        2 -> sabm(src, dst, rnd.nextBoolean())
        3 -> disc(src, dst, rnd.nextBoolean())
        4 -> ua(src, dst, rnd.nextBoolean())
        5 -> dm(src, dst, rnd.nextBoolean())
        6 -> Frame(Address(dst.call, dst.ssid, false), Address(src.call, src.ssid, true),
            CTRL_FRMR or (if (rnd.nextBoolean()) PF else 0))
        7 -> rr(src, dst, rnd.nextInt(8), rnd.nextBoolean(), rnd.nextBoolean())
        8 -> rnr(src, dst, rnd.nextInt(8), rnd.nextBoolean(), rnd.nextBoolean())
        9 -> rej(src, dst, rnd.nextInt(8), rnd.nextBoolean(), rnd.nextBoolean())
        else -> iframe(src, dst, rnd.nextInt(8), rnd.nextInt(8), info, PID_NO_L3, rnd.nextBoolean())
    }
}

private fun addressSpec(a: Address): String = "${a.call}:${a.ssid}:${if (a.cBit) 1 else 0}"

private fun writeFrameRecords(out: MutableList<String>, frame: Frame) {
    val enc = toHex(frame.toBytes())
    val describe = frame.describe()
    val pid = if (frame.pid == null) "-" else String.format("%02X", frame.pid)
    val infoHex = if (frame.info.isEmpty()) "-" else toHex(frame.info)
    val digis = if (frame.digis.isEmpty()) "-" else frame.digis.joinToString(",") { addressSpec(it) }
    out.add(listOf(
        "F", frame.dst.call, frame.dst.ssid.toString(), if (frame.dst.cBit) "1" else "0",
        frame.src.call, frame.src.ssid.toString(), if (frame.src.cBit) "1" else "0",
        frame.control.toString(), pid, infoHex, digis, enc, describe
    ).joinToString("\t"))
    out.add("D\t$enc\t$describe")
}

private fun generateVectors(path: String) {
    val out = mutableListOf<String>()
    val rnd = Random(12345)

    // 250 zufaellige Rahmen aller Typen (mit/ohne Digis, Info 0..256 Byte)
    repeat(250) { writeFrameRecords(out, randomFrame(rnd)) }

    // Fabrikfunktionen: deterministische Aufrufe (Kotlin -> Python prueft sie)
    fun fa(name: String, args: List<String>, frame: Frame) {
        out.add((listOf("FA", name) + args + listOf(toHex(frame.toBytes()), frame.describe())).joinToString("\t"))
    }
    val s1 = parseCall("DL1ABC")
    val d1 = parseCall("DL2XYZ")
    val s2 = parseCall("DL3MC-4")
    val d2 = parseCall("DB0SEP")
    for (poll in listOf(false, true)) {
        fa("sabm", listOf("DL1ABC", "DL2XYZ", if (poll) "1" else "0"), sabm(s1, d1, poll))
        fa("disc", listOf("DL1ABC", "DL2XYZ", if (poll) "1" else "0"), disc(s1, d1, poll))
    }
    for (fin in listOf(false, true)) {
        fa("ua", listOf("DL1ABC", "DL2XYZ", if (fin) "1" else "0"), ua(s1, d1, fin))
        fa("dm", listOf("DL1ABC", "DL2XYZ", if (fin) "1" else "0"), dm(s1, d1, fin))
    }
    for (nr in 0..7) {
        fa("rr", listOf("DL1ABC", "DL2XYZ", nr.toString(), "0", "1"), rr(s1, d1, nr, false, true))
        fa("rnr", listOf("DL1ABC", "DL2XYZ", nr.toString(), "1", "1"), rnr(s1, d1, nr, true, true))
        fa("rej", listOf("DL1ABC", "DL2XYZ", nr.toString(), "0", "0"), rej(s1, d1, nr, false, false))
    }
    for (ns in 0..7) {
        fa("iframe", listOf("DL1ABC", "DL2XYZ", ns.toString(), "5", "616263", "240", "0"),
            iframe(s1, d1, ns, 5, "abc".toByteArray(), PID_NO_L3, false))
    }
    fa("ui", listOf("DL1ABC", "DL2XYZ", "68656c6c6f", "240", "DL3MC,DB0SEP"),
        ui(s1, d1, "hello".toByteArray(), PID_NO_L3, listOf(parseCall("DL3MC"), parseCall("DB0SEP"))))
    fa("ui", listOf("DL1ABC", "DL2XYZ", "-", "204", "-"), ui(s1, d1, ByteArray(0), PID_IP, null))
    fa("ui", listOf("DL3MC-4", "DB0SEP", "-", "240", "-"), ui(s2, d2, ByteArray(0), PID_NO_L3, null))

    // KISS: Sonderbytes und Zufallspayloads
    val kissPayloads = listOf(
        ByteArray(0), byteArrayOf(0xC0.toByte()), byteArrayOf(0xDB.toByte()),
        byteArrayOf(0xC0.toByte(), 0xDB.toByte(), 0x00),
        ByteArray(32).also { rnd.nextBytes(it) },
        ByteArray(200).also { rnd.nextBytes(it) },
    )
    for (p in kissPayloads) {
        for (port in 0..3) {
            for (cmd in 0..3) {
                out.add("K\t$port\t$cmd\t${if (p.isEmpty()) "-" else toHex(p)}\t${toHex(encodeKiss(p, port, cmd))}")
            }
        }
    }

    // KISS-Dekodierung: Streams mit Sonderbytes, zerstueckelt in 1-Byte-Schritten.
    repeat(60) {
        val parts = mutableListOf<ByteArray>()
        val numParts = 1 + rnd.nextInt(6)
        repeat(numParts) {
            val len = rnd.nextInt(20)
            val b = ByteArray(len).also { rnd.nextBytes(it) }
            parts.add(b)
        }
        // Kennzeile vor dem ersten FEND
        val preamble = "GNOS-HAMNET DL4QB 0.47.37 nonce=0123456789abcdef\r\n"
        val stream = ByteArrayOutputStream()
        stream.write(preamble.toByteArray(StandardCharsets.UTF_8))
        for (part in parts) {
            stream.write(encodeKiss(part, rnd.nextInt(4), 0))
        }
        val streamBytes = stream.toByteArray()
        val dec = KissDecoder()
        val frames = mutableListOf<Triple<Int, Int, ByteArray>>()
        for (b in streamBytes) frames.addAll(dec.feed(byteArrayOf(b)))
        val greeting = dec.greeting
        val frameStr = if (frames.isEmpty()) "-" else frames.joinToString(",") {
            "${it.first}:${it.second}:${if (it.third.isEmpty()) "-" else toHex(it.third)}"
        }
        out.add("KD\t${toHex(streamBytes)}\t${if (greeting.isEmpty()) "-" else greeting}\t$frameStr")
    }

    // HAMNET
    val secrets = listOf("", "secret123", "key", "abc")
    val nonces = listOf("", "0123456789abcdef", "deadbeef")
    val calls = listOf("DL1ABC", "DL2XYZ-3", "dl3mc")
    for (s in secrets) for (n in nonces) for (c in calls) {
        out.add("H\t${if (s.isEmpty()) "-" else s}\t${if (n.isEmpty()) "-" else n}\t$c\t${authCode(s, n, c)}")
    }
    // parse_nonce
    out.add("HN\tGNOS-HAMNET DL4QB 0.47.37 nonce=0123456789abcdef\t0123456789abcdef")
    out.add("HN\tGNOS-HAMNET DL4QB 0.47.37\t-")
    out.add("HN\t-\t-")
    out.add("HN\tnonce=deadbeef more\tdeadbeef")
    // id_frame
    out.add("HI\tDL1ABC\t0.47.37\t-\t${toHex(idFrame("DL1ABC", "0.47.37"))}")
    out.add("HI\tDL2XYZ\t0.47.37\tabcdef0123456789abcdef0123456789\t${toHex(idFrame("DL2XYZ", "0.47.37", "abcdef0123456789abcdef0123456789"))}")
    out.add("HI\tDL1ABC\t-\t-\t${toHex(idFrame("DL1ABC"))}")

    // BcCheck
    for (nonce in 0 until NONCES) {
        out.add("B\tDL1ABC\tHallo Welt\t$nonce\t${bcSign("DL1ABC", "Hallo Welt", nonce)}")
    }
    out.add("B\tDL2XYZ\t-\t0\t${bcSign("DL2XYZ", "", 0)}")
    // korrekt signiert
    val signedOk = bcSign("DL1ABC", "Rundruf", 2)
    out.add("BC\tDL1ABC\t$signedOk\tok\tRundruf")
    // falsche Pruefziffer
    out.add("BC\tDL1ABC\tRundruf ~0000\tbad\tRundruf")
    // ohne Pruefziffer
    out.add("BC\tDL1ABC\tRundruf ohne\tnone\tRundruf ohne")

    Files.write(Paths.get(path), out, StandardCharsets.UTF_8)
}

private class ByteArrayOutputStream {
    private val buf = ArrayList<Byte>()
    fun write(b: Int) { buf.add(b.toByte()) }
    fun write(bytes: ByteArray) { for (b in bytes) buf.add(b) }
    fun toByteArray(): ByteArray = ByteArray(buf.size) { buf[it] }
}

// ---------------------------------------------------------------------------

fun main(args: Array<String>) {
    selfTest()

    if (args.isNotEmpty()) {
        verifyVectors(args[0])
    }
    if (args.size >= 2) {
        generateVectors(args[1])
    }

    println("Protokolltests: $checks Pruefungen, $failures Fehler")
    if (failures > 0) {
        exitProcess(1)
    }
}
