package de.gnos.mobile.protocol

import java.io.ByteArrayOutputStream

/**
 * AX.25 Layer 2: Adressen, Frames, Steuerfelder.
 *
 * Reine JDK-Implementierung, bytegenau kompatibel zu gnos_ng/ax25.py.
 * Deckt den Teil ab, den die App fuer verbindungsorientierte Chat-Sessions
 * und UI-Beacons braucht: UI, SABM, DISC, UA, DM, FRMR, RR, RNR, REJ und
 * I-Frames sowie PID (0xCC = IP, 0xF0 = keine Layer 3).
 *
 * Digipeater-Adressen werden geparst und wieder ausgegeben, aber nicht
 * aktiv benutzt (wie im Python-Vorbild).
 */

// Steuerfeld-Basiswerte (ohne P/F-Bit 0x10)
const val CTRL_UI = 0x03
const val CTRL_SABM = 0x2F
const val CTRL_DISC = 0x43
const val CTRL_UA = 0x63
const val CTRL_DM = 0x0F
const val CTRL_FRMR = 0x87
const val CTRL_RR = 0x01
const val CTRL_RNR = 0x05
const val CTRL_REJ = 0x09
const val CTRL_XID = 0xAF
const val CTRL_TEST = 0xE3

const val PF = 0x10

const val PID_IP = 0xCC
const val PID_ARP = 0xCD
const val PID_NETROM = 0xCF

// Mail ueber AX.25 laeuft immer ueber <Grundrufzeichen>-7 (Vorgabe Betreiber).
const val SMTP_SSID = 7

const val PID_NO_L3 = 0xF0
const val PID_SEG = 0x08

private val PID_NAMES = mapOf(
    PID_IP to "IP",
    PID_ARP to "ARP",
    PID_NETROM to "NETROM",
    PID_NO_L3 to "NO-L3",
    PID_SEG to "SEG",
)

// Nach dem Zurueckschieben duerfen nur diese Zeichen in einem Rufzeichen stehen.
private val CALL_BYTES = setOf(
    'A'.code, 'B'.code, 'C'.code, 'D'.code, 'E'.code, 'F'.code, 'G'.code,
    'H'.code, 'I'.code, 'J'.code, 'K'.code, 'L'.code, 'M'.code, 'N'.code,
    'O'.code, 'P'.code, 'Q'.code, 'R'.code, 'S'.code, 'T'.code, 'U'.code,
    'V'.code, 'W'.code, 'X'.code, 'Y'.code, 'Z'.code,
    '0'.code, '1'.code, '2'.code, '3'.code, '4'.code, '5'.code, '6'.code,
    '7'.code, '8'.code, '9'.code,
    ' '.code,
)

// Nutzlast einer Monitorzeile: rund 200 Zeichen reichen fuer eine Zeile.
const val MONITOR_TEXT_LIMIT = 200

// Groesstes Info-Feld eines Datenrahmens auf UKW-AX.25.
const val MAX_FRAME_INFO = 200

/** Rufzeichen auf 6 Bytes maskieren (gross, ASCII, rechts mit Leerzeichen). */
private fun maskCall(call: String): ByteArray {
    val raw = call.uppercase()
    val sb = StringBuilder()
    for (ch in raw) {
        sb.append(if (ch.code < 0x80) ch else '?')
    }
    var s = sb.toString()
    if (s.length > 6) s = s.substring(0, 6)
    val padded = s.padEnd(6, ' ')
    val out = ByteArray(6)
    for (i in 0 until 6) out[i] = padded[i].code.toByte()
    return out
}

/** Standardform: Adresszeichen um 1 Bit nach links (0x20 -> 0x40). */
private fun shiftCall(raw: ByteArray): ByteArray =
    ByteArray(raw.size) { ((raw[it].toInt() and 0xFF) shl 1).toByte() }

/** Zurueck aus der Standardform (0x40 -> 0x20). */
private fun unshiftCall(raw: ByteArray): ByteArray =
    ByteArray(raw.size) { ((raw[it].toInt() and 0xFF) shr 1).toByte() }

/**
 * Erkennt die Standardform gegenueber der alten unverschobenen gnos-Form.
 * Standard, wenn mindestens ein Zeichenbyte >= 0x80 ist oder wenn alle sechs
 * Bytes gerade sind und verschoben nur A-Z, 0-9 und Leerzeichen ergeben.
 */
private fun isShiftedAddress(raw: ByteArray): Boolean {
    val vals = raw.map { it.toInt() and 0xFF }
    if (vals.any { it >= 0x80 }) return true
    if (!vals.all { it % 2 == 0 }) return false
    return vals.all { (it shr 1) in CALL_BYTES }
}

/** ASCII-Dekodierung mit Ersetzung (Python: decode("ascii", "replace")). */
private fun decodeAsciiReplace(raw: ByteArray): String {
    val sb = StringBuilder(raw.size)
    for (b in raw) {
        val v = b.toInt() and 0xFF
        sb.append(if (v < 0x80) v.toChar() else '?')
    }
    return sb.toString()
}

/**
 * UTF-8-Dekodierung mit Ersetzung, exakt wie CPythons ``decode("utf-8",
 * "replace")``.  Wichtig fuer bytegenau identisches ``describe()``: CPython
 * ersetzt ueberlange, Surrogat- und Bereichsfehler byteweise (ein U+FFFD je
 * Byte), waehrend z. B. die JVM bei Surrogaten nur ein einziges U+FFFD setzt.
 */
private fun decodeUtf8Replace(raw: ByteArray): String {
    val sb = StringBuilder()
    val n = raw.size
    var i = 0
    fun byteAt(idx: Int): Int = raw[idx].toInt() and 0xFF
    while (i < n) {
        val l = byteAt(i)
        when {
            l < 0x80 -> {
                sb.append(l.toChar())
                i++
            }
            l in 0xC2..0xDF -> {
                if (i + 1 >= n || byteAt(i + 1) !in 0x80..0xBF) {
                    sb.append('\uFFFD')
                    i++
                } else {
                    val cp = ((l and 0x1F) shl 6) or (byteAt(i + 1) and 0x3F)
                    sb.append(cp.toChar())
                    i += 2
                }
            }
            l in 0xE0..0xEF -> {
                if (i + 1 >= n || byteAt(i + 1) !in 0x80..0xBF) {
                    sb.append('\uFFFD')
                    i++
                } else if ((l == 0xE0 && byteAt(i + 1) < 0xA0) ||
                    (l == 0xED && byteAt(i + 1) > 0x9F)
                ) {
                    // ueberlang bzw. Surrogat: byteweise, 2 Byte verbrauchen.
                    sb.append('\uFFFD').append('\uFFFD')
                    i += 2
                } else if (i + 2 >= n || byteAt(i + 2) !in 0x80..0xBF) {
                    sb.append('\uFFFD')
                    i += 2
                } else {
                    val cp = ((l and 0x0F) shl 12) or
                        ((byteAt(i + 1) and 0x3F) shl 6) or (byteAt(i + 2) and 0x3F)
                    sb.append(cp.toChar())
                    i += 3
                }
            }
            l in 0xF0..0xF4 -> {
                if (i + 1 >= n || byteAt(i + 1) !in 0x80..0xBF) {
                    sb.append('\uFFFD')
                    i++
                } else if ((l == 0xF0 && byteAt(i + 1) < 0x90) ||
                    (l == 0xF4 && byteAt(i + 1) > 0x8F)
                ) {
                    // ueberlang bzw. ausserhalb U+10FFFF: byteweise.
                    sb.append('\uFFFD').append('\uFFFD')
                    i += 2
                } else if (i + 2 >= n || byteAt(i + 2) !in 0x80..0xBF) {
                    sb.append('\uFFFD')
                    i += 2
                } else if (i + 3 >= n || byteAt(i + 3) !in 0x80..0xBF) {
                    sb.append('\uFFFD')
                    i += 3
                } else {
                    val cp = ((l and 0x07) shl 18) or
                        ((byteAt(i + 1) and 0x3F) shl 12) or
                        ((byteAt(i + 2) and 0x3F) shl 6) or (byteAt(i + 3) and 0x3F)
                    sb.appendCodePoint(cp)
                    i += 4
                }
            }
            else -> {
                sb.append('\uFFFD')
                i++
            }
        }
    }
    return sb.toString()
}

/**
 * Nicht druckbare Zeichen fuer Monitor/Chat entschaerfen. \r und \n werden
 * als Text gezeigt, alle uebrigen Steuerzeichen als \xNN.
 */
fun sanitizeText(text: String, limit: Int = 0): String {
    val sb = StringBuilder()
    for (ch in text) {
        when {
            ch == '\r' -> sb.append("\\r")
            ch == '\n' -> sb.append("\\n")
            ch.code < 0x20 || ch.code in 0x7F..0x9F ->
                sb.append("\\x").append(String.format("%02x", ch.code))
            else -> sb.append(ch)
        }
    }
    var clean = sb.toString()
    if (limit != 0 && clean.length > limit) {
        clean = clean.substring(0, maxOf(0, limit - 1)) + "\u2026"
    }
    return clean
}

/**
 * "CALL-SSID" (oder "CALL") in eine [Address] umwandeln.
 */
fun parseCall(text: String, ssid: Int? = null): Address {
    var t = text.trim().uppercase()
    var s = ssid
    if ('-' in t) {
        val idx = t.indexOf('-')
        val base = t.substring(0, idx)
        val tail = t.substring(idx + 1)
        s = try {
            tail.toInt()
        } catch (e: NumberFormatException) {
            throw IllegalArgumentException("Invalid SSID in '$text'")
        }
        t = base
    }
    if (t.isEmpty() || t.length > 6) {
        throw IllegalArgumentException("Invalid callsign: '$text'")
    }
    val finalSsid = s ?: 0
    if (finalSsid !in 0..15) {
        throw IllegalArgumentException("SSID outside 0..15: $finalSsid")
    }
    return Address(t, finalSsid)
}

/** Eine AX.25-Adresse (Rufzeichen, SSID, C-Bit). */
class Address(callIn: String, val ssid: Int = 0, val cBit: Boolean = false) {

    val call: String = callIn.uppercase().trim()

    init {
        if (call.length > 6) throw IllegalArgumentException("Callsign too long: $call")
        if (ssid !in 0..15) throw IllegalArgumentException("SSID outside 0..15: $ssid")
    }

    val base: String get() = call

    override fun toString(): String = if (ssid != 0) "$call-$ssid" else call

    /** Vergleich ohne C-Bit (wie Python __eq__). */
    override fun equals(other: Any?): Boolean =
        other is Address && other.call == call && other.ssid == ssid

    override fun hashCode(): Int = 31 * call.hashCode() + ssid

    /** Vergleich ohne SSID (fuer MHeard und Zielstationen). */
    fun sameStation(other: Address): Boolean = call == other.call

    /**
     * Adressfeld kodieren. [legacy]=false (Standard) erzeugt die AX.25-2.2-Form
     * mit um 1 Bit verschobenen Zeichen, true die alte unverschobene gnos-Form.
     */
    fun encode(last: Boolean, legacy: Boolean = false): ByteArray {
        var raw = maskCall(call)
        if (!legacy) raw = shiftCall(raw)
        var ssidByte = 0x60 or ((ssid and 0x0F) shl 1)
        if (last) ssidByte = ssidByte or 0x01
        if (cBit) ssidByte = ssidByte or 0x80
        return raw + byteArrayOf(ssidByte.toByte())
    }

    companion object {
        /** Adressfeld dekodieren. [last] wird nur der Form halber mitgegeben. */
        fun decode(raw: ByteArray, last: Boolean = false): Address {
            if (raw.size != 7) throw IllegalArgumentException("AX.25 address must be 7 bytes")
            val callsign = raw.copyOfRange(0, 6)
            val text = if (isShiftedAddress(callsign)) {
                decodeAsciiReplace(unshiftCall(callsign))
            } else {
                decodeAsciiReplace(callsign)
            }
            val call = text.replace("\u0000", " ").trim()
            val ssid = ((raw[6].toInt() and 0xFF) shr 1) and 0x0F
            val cBit = (raw[6].toInt() and 0x80) != 0
            return Address(call, ssid, cBit)
        }
    }
}

/** Ein AX.25-Rahmen. */
class Frame(
    val dst: Address,
    val src: Address,
    val control: Int,
    val pid: Int? = null,
    val info: ByteArray = ByteArray(0),
    val digis: List<Address> = emptyList(),
) {

    val type: String
        get() {
            val c = control
            if ((c and 0x01) == 0) return "I"
            if ((c and 0x03) == 0x01) {
                return when (c and 0x0F) {
                    CTRL_RR -> "RR"
                    CTRL_RNR -> "RNR"
                    CTRL_REJ -> "REJ"
                    else -> "0x" + String.format("%02X", c and 0x0F)
                }
            }
            val base = c and PF.inv()
            return when (base) {
                CTRL_UI -> "UI"
                CTRL_SABM -> "SABM"
                CTRL_DISC -> "DISC"
                CTRL_UA -> "UA"
                CTRL_DM -> "DM"
                CTRL_FRMR -> "FRMR"
                CTRL_XID -> "XID"
                CTRL_TEST -> "TEST"
                else -> "0x" + String.format("%02X", base)
            }
        }

    val poll: Boolean get() = (control and PF) != 0

    /**
     * Command/Response-Klasse aus den C-Bits: Command -> Ziel C=1/Quelle C=0,
     * Response -> Ziel C=0/Quelle C=1, sonst v1.
     */
    val cr: String
        get() = when {
            dst.cBit && !src.cBit -> "command"
            !dst.cBit && src.cBit -> "response"
            else -> "v1"
        }

    val isCommand: Boolean get() = cr == "command"
    val isResponse: Boolean get() = cr == "response"

    val ns: Int get() = (control shr 1) and 0x07
    val nr: Int get() = (control shr 5) and 0x07

    val pidName: String
        get() {
            if (pid == null) return ""
            return PID_NAMES[pid] ?: "0x" + String.format("%02X", pid)
        }

    fun text(limit: Int = 120): String {
        val s = decodeUtf8Replace(info)
        return sanitizeText(s, limit)
    }

    fun describe(limit: Int = 120): String {
        val t = type
        var extra = ""
        when (t) {
            "I" -> extra = " N(S)=$ns N(R)=$nr $pidName"
            "RR", "RNR", "REJ" -> extra = " N(R)=$nr"
            "UI" -> extra = " $pidName"
        }
        val pf = if (poll) {
            when (cr) {
                "command" -> " P"
                "response" -> " F"
                else -> " P/F"
            }
        } else {
            ""
        }
        var route = "$src>$dst"
        if (digis.isNotEmpty()) route += " via " + digis.joinToString(",") { it.toString() }
        val infoStr = if (info.isNotEmpty()) " : ${text(limit)}" else ""
        return "$route $t$pf$extra$infoStr"
    }

    /** Frame als AX.25-Bytes (legacy=true: alte unverschobene Adressform). */
    fun toBytes(legacy: Boolean = false): ByteArray {
        if (dst.call.length > 6 || src.call.length > 6) {
            throw IllegalArgumentException("AX.25 callsign max. 6 characters")
        }
        val out = ByteArrayOutputStream()
        val chain = listOf(dst, src) + digis
        for (i in chain.indices) {
            out.write(chain[i].encode(i == chain.size - 1, legacy))
        }
        out.write(control)
        if (pid != null) out.write(pid)
        out.write(info)
        return out.toByteArray()
    }

    companion object {
        fun fromBytes(raw: ByteArray): Frame {
            if (raw.size < 15) {
                throw IllegalArgumentException("AX.25 frame too short (${raw.size} Byte)")
            }
            var pos = 0
            val addresses = mutableListOf<Address>()
            var last = false
            while (!last) {
                if (pos + 7 > raw.size) {
                    throw IllegalArgumentException("AX.25 address field incomplete")
                }
                val chunk = raw.copyOfRange(pos, pos + 7)
                last = (chunk[6].toInt() and 0x01) != 0
                addresses.add(Address.decode(chunk, last))
                pos += 7
                if (addresses.size > 10) {
                    throw IllegalArgumentException("Too many AX.25 addresses")
                }
            }
            if (addresses.size < 2) {
                throw IllegalArgumentException("AX.25 frame without source/destination")
            }
            val dst = addresses[0]
            val src = addresses[1]
            val digis = addresses.drop(2)
            if (pos >= raw.size) {
                throw IllegalArgumentException("AX.25 frame without control field")
            }
            val control = raw[pos].toInt() and 0xFF
            pos += 1
            var pid: Int? = null
            var info = ByteArray(0)
            val isI = (control and 0x01) == 0
            val isUi = (control and PF.inv()) == CTRL_UI
            if (isI || isUi) {
                if (pos >= raw.size) {
                    throw IllegalArgumentException("AX.25 I/UI frame without PID")
                }
                pid = raw[pos].toInt() and 0xFF
                pos += 1
                info = raw.copyOfRange(pos, raw.size)
            } else {
                info = raw.copyOfRange(pos, raw.size)
            }
            return Frame(dst, src, control, pid, info, digis)
        }
    }
}

/** Kurzform fuer [Frame.toBytes]. */
fun encode(frame: Frame, legacy: Boolean = false): ByteArray = frame.toBytes(legacy)

// ---------------------------------------------------------------------------
// Konstruktoren (wie ax25.py)
// ---------------------------------------------------------------------------

fun ui(src: Address, dst: Address, info: ByteArray = ByteArray(0),
       pid: Int = PID_NO_L3, digis: List<Address>? = null): Frame {
    val d = Address(dst.call, dst.ssid, true)
    val s = Address(src.call, src.ssid, false)
    return Frame(d, s, CTRL_UI, pid, info, digis ?: emptyList())
}

fun sabm(src: Address, dst: Address, poll: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, true)
    val s = Address(src.call, src.ssid, false)
    return Frame(d, s, CTRL_SABM or (if (poll) PF else 0))
}

fun ua(src: Address, dst: Address, final: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, false)
    val s = Address(src.call, src.ssid, true)
    return Frame(d, s, CTRL_UA or (if (final) PF else 0))
}

fun dm(src: Address, dst: Address, final: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, false)
    val s = Address(src.call, src.ssid, true)
    return Frame(d, s, CTRL_DM or (if (final) PF else 0))
}

fun disc(src: Address, dst: Address, poll: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, true)
    val s = Address(src.call, src.ssid, false)
    return Frame(d, s, CTRL_DISC or (if (poll) PF else 0))
}

fun rr(src: Address, dst: Address, nr: Int, final: Boolean = false,
       command: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, command)
    val s = Address(src.call, src.ssid, !command)
    return Frame(d, s, CTRL_RR or ((nr and 7) shl 5) or (if (final) PF else 0))
}

fun rnr(src: Address, dst: Address, nr: Int, final: Boolean = false,
        command: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, command)
    val s = Address(src.call, src.ssid, !command)
    return Frame(d, s, CTRL_RNR or ((nr and 7) shl 5) or (if (final) PF else 0))
}

fun rej(src: Address, dst: Address, nr: Int, final: Boolean = false,
        command: Boolean = true): Frame {
    val d = Address(dst.call, dst.ssid, command)
    val s = Address(src.call, src.ssid, !command)
    return Frame(d, s, CTRL_REJ or ((nr and 7) shl 5) or (if (final) PF else 0))
}

fun iframe(src: Address, dst: Address, ns: Int, nr: Int, info: ByteArray,
           pid: Int = PID_NO_L3, poll: Boolean = false): Frame {
    val d = Address(dst.call, dst.ssid, true)
    val s = Address(src.call, src.ssid, false)
    val ctrl = ((ns and 7) shl 1) or ((nr and 7) shl 5) or (if (poll) PF else 0)
    return Frame(d, s, ctrl, pid, info)
}
