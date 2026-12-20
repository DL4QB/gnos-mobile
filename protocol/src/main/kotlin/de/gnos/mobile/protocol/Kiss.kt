package de.gnos.mobile.protocol

import java.io.ByteArrayOutputStream

/**
 * KISS-Framing (bytegenau kompatibel zu gnos_ng/kiss.py).
 *
 * Der KISS-Rahmen ist: FEND cmd payload(escaped) FEND, wobei
 * cmd = (port << 4) | typ (typ 0 = AX.25-Daten).  Sonderzeichen im Payload
 * werden mit FESC/TFEND/TFESC maskiert.
 */

const val FEND = 0xC0
const val FESC = 0xDB
const val TFEND = 0xDC
const val TFESC = 0xDD

const val CMD_DATA = 0x00

// KISS-Parameterbefehle (TXDELAY, PERSIST, SLOTTIME).
const val CMD_TXDELAY = 0x01
const val CMD_PERSIST = 0x02
const val CMD_SLOTTIME = 0x03

/** Vollstaendiger KISS-Rahmen (FEND ... FEND) fuer beliebige Kommandos. */
fun makeFrame(payload: ByteArray, port: Int = 0, command: Int = CMD_DATA): ByteArray =
    encodeKiss(payload, port, command)

/** Erzeugt einen vollstaendigen KISS-Rahmen inkl. FEND-Begrenzung. */
fun encodeKiss(payload: ByteArray, port: Int = 0, command: Int = CMD_DATA): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(FEND)
    out.write(((port and 0x0F) shl 4) or (command and 0x0F))
    for (b in payload) {
        val v = b.toInt() and 0xFF
        when (v) {
            FEND -> {
                out.write(FESC)
                out.write(TFEND)
            }
            FESC -> {
                out.write(FESC)
                out.write(TFESC)
            }
            else -> out.write(v)
        }
    }
    out.write(FEND)
    return out.toByteArray()
}

/**
 * Inkrementeller KISS-Parser fuer einen Bytestrom (beliebig zerstueckelt).
 *
 * Text vor dem ersten FEND (z. B. die Kennzeile eines HAMNET-Servers) wird
 * nicht als Rahmen gewertet, sondern in [preamble] gesammelt und kann ueber
 * [greeting] bzw. [completeLines] als Zeile(n) gemeldet werden.
 */
class KissDecoder {

    private val buf = ByteArrayOutputStream()
    private var escape = false
    private var inFrame = false

    /** Text vor dem ersten FEND (Kennzeile), begrenzt auf 512 Byte. */
    var preamble = ByteArray(0)
        private set

    var frames = 0
        private set

    var errors = 0
        private set

    private var linesSeen = 0

    fun reset() {
        buf.reset()
        escape = false
        inFrame = false
        preamble = ByteArray(0)
        linesSeen = 0
    }

    /** Erste Textzeile vor dem ersten KISS-Rahmen, sonst leer. */
    val greeting: String
        get() {
            val nl = preamble.indexOf('\n'.code.toByte())
            val first = if (nl >= 0) preamble.copyOfRange(0, nl) else preamble
            return decodeAscii(first).trim()
        }

    /** Neue vollstaendige Vorrede-Zeilen seit dem letzten Aufruf (ohne Rest).
     *
     *  Entspricht Python ``bytes(preamble).split(b"\n")[:-1]``: die letzte
     *  (moeglicherweise unvollstaendige) Zeile wird nicht gemeldet.
     */
    fun completeLines(): List<String> {
        val raw = decodeAscii(preamble)
        val parts = splitLines(raw)
        val complete = parts.dropLast(1)
        val out = mutableListOf<String>()
        while (linesSeen < complete.size) {
            val line = complete[linesSeen].trim()
            linesSeen += 1
            if (line.isNotEmpty()) out.add(line)
        }
        return out
    }

    /** Split an "\n" inkl. leerer Endteile (wie Python ``bytes.split``). */
    private fun splitLines(s: String): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        var idx = s.indexOf('\n', start)
        while (idx >= 0) {
            out.add(s.substring(start, idx))
            start = idx + 1
            idx = s.indexOf('\n', start)
        }
        out.add(s.substring(start))
        return out
    }

    /**
     * Bytes einspeisen und vollstaendige Rahmen als (port, command, payload)
     * zurueckgeben. Kaputte Eingaben werden verworfen (zaehlen als Fehler),
     * geworfen wird nicht.
     */
    fun feed(data: ByteArray): List<Triple<Int, Int, ByteArray>> {
        val result = mutableListOf<Triple<Int, Int, ByteArray>>()
        for (raw in data) {
            val b = raw.toInt() and 0xFF
            if (b == FEND) {
                val current = buf.toByteArray()
                if (inFrame && current.isNotEmpty()) {
                    frames += 1
                    val cmd = current[0].toInt() and 0xFF
                    val payload = current.copyOfRange(1, current.size)
                    result.add(Triple((cmd shr 4) and 0x0F, cmd and 0x0F, payload))
                } else if (inFrame) {
                    errors += 1
                }
                buf.reset()
                escape = false
                inFrame = true
                continue
            }
            if (!inFrame) {
                if (preamble.size < 512) {
                    preamble = preamble + byteArrayOf(b.toByte())
                }
                continue
            }
            if (escape) {
                when (b) {
                    TFEND -> buf.write(FEND)
                    TFESC -> buf.write(FESC)
                    else -> buf.write(b)
                }
                escape = false
            } else if (b == FESC) {
                escape = true
            } else {
                buf.write(b)
            }
            if (buf.size() > 4096) {
                errors += 1
                buf.reset()
                inFrame = false
            }
        }
        return result
    }

    private fun decodeAscii(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(if (v < 0x80) v.toChar() else '?')
        }
        return sb.toString()
    }
}
