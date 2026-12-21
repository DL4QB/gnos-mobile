package de.gnos.mobile.protocol.gnos

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater

/**
 * Rundruf-Abgleich (GNOS/1 BCSYNC GET/PART/END/OK) mit der Server-Mailbox.
 *
 * Entspricht gnos_ng/bcsync.py: Die Antwort ist eine zlib-komprimierte
 * JSON-Liste aus {"ts","call","text","rep","prio","uv"}, in Base64-Teilen
 * verteilt. Es wird nur der Client-Teil benoetigt (Abholen und Zusammenfuehren);
 * die lokale Ablage bleibt eine einfache Datei in der App.
 */
object Bcsync {

    const val SYNC_HOURS = 24
    const val TOLERANCE = 600.0
    const val MAX_ITEMS = 500
    const val MAX_TEXT = 300
    const val MAX_PARTS = 200
    const val MAX_UNPACKED = 1024 * 1024
    const val MAX_PART_CHARS = 8192

    /** Ein Rundruf im Abgleichformat (Zeitstempel in Sekunden). */
    data class Entry(
        val ts: Double,
        val call: String,
        val text: String,
        val rep: Boolean = false,
        val prio: Boolean = false,
        val uv: Boolean = false,
    )

    fun getLine(sinceSec: Long): String = "GNOS/1 BCSYNC GET $sinceSec"

    fun okLine(added: Int): String = "GNOS/1 BCSYNC OK $added"

    /**
     * Laufender Abgleich einer Antwort: sammelt PART-Zeilen bis END und
     * liefert danach die geprueften, nach Zeit sortierten Eintraege.
     */
    class Session(
        val sinceSec: Double,
        private val nowSec: () -> Double = { System.currentTimeMillis() / 1000.0 },
    ) {
        private val parts = HashMap<Int, String>()
        private var total = 0

        var done: Boolean = false
            private set
        var error: String? = null
            private set
        var entries: List<Entry> = emptyList()
            private set

        /** Eine Zeile nach "GNOS/1 BCSYNC " verarbeiten; true = fertig (ok oder Fehler). */
        fun onLine(arg: String): Boolean {
            if (done) return true
            val words = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return false
            val verb = words[0].uppercase()
            try {
                when (verb) {
                    "PART" -> {
                        if (words.size >= 4) {
                            val i = words[1].toInt()
                            val n = words[2].toInt()
                            if (i in 1..n && n <= MAX_PARTS) {
                                val data = words[3]
                                if (data.length > MAX_PART_CHARS) {
                                    error = "part too large"
                                    done = true
                                    return true
                                }
                                total = n
                                parts[i] = data
                            }
                        } else if (words.size == 3) {
                            val i = words[1].toInt()
                            val n = words[2].toInt()
                            if (i in 1..n && n <= MAX_PARTS) {
                                total = n
                                parts[i] = ""
                            }
                        }
                    }
                    "END" -> {
                        if (words.size < 2) return false
                        val n = words[1].toInt()
                        if (n != total || parts.size != n) {
                            error = "incomplete (${parts.size}/$n parts)"
                        } else {
                            val ordered = ArrayList<String>(n)
                            var ok = true
                            for (i in 1..n) {
                                val p = parts[i]
                                if (p == null) {
                                    ok = false
                                    break
                                }
                                ordered.add(p)
                            }
                            if (!ok) {
                                error = "incomplete (${parts.size}/$n parts)"
                            } else {
                                try {
                                    val items = decodeParts(ordered)
                                    entries = cleanRemote(items, sinceSec, nowSec())
                                } catch (e: Exception) {
                                    error = "bad data (${e.message ?: "error"})"
                                }
                            }
                        }
                        done = true
                    }
                    "ERR" -> {
                        error = words.drop(1).joinToString(" ").trim().take(80).ifEmpty { "refused" }
                        done = true
                    }
                    "OK" -> {
                        // Server ist fertig; wir sind selbst der Client.
                    }
                }
            } catch (_: NumberFormatException) {
                // unlesbare Zeile ignorieren
            }
            return done
        }
    }

    /** Teile zusammensetzen, entpacken und die JSON-Liste lesen. */
    fun decodeParts(parts: List<String>): List<Entry> {
        val joined = parts.joinToString("")
        val raw = Base64.getDecoder().decode(joined)
        val text = inflateLimited(raw).toString(Charsets.UTF_8)
        return parseJsonItems(text)
    }

    private fun inflateLimited(raw: ByteArray): ByteArray {
        val inflater = Inflater()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        try {
            inflater.setInput(raw)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                    if (out.size() > MAX_UNPACKED) throw IllegalArgumentException("payload too large")
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    throw IllegalArgumentException("payload damaged")
                }
            }
            if (inflater.remaining > 0) throw IllegalArgumentException("payload damaged")
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private class JsonParser(private val s: String) {
        private var i = 0

        fun parseItems(): List<Map<String, Any?>> {
            skipWs()
            expect('[')
            skipWs()
            val list = ArrayList<Map<String, Any?>>()
            if (peek() == ']') {
                i++
                finish()
                return list
            }
            while (true) {
                skipWs()
                list.add(parseObject())
                skipWs()
                when (peek()) {
                    ',' -> { i++; continue }
                    ']' -> { i++; break }
                    else -> throw IllegalArgumentException("json syntax")
                }
            }
            finish()
            return list
        }

        private fun finish() {
            skipWs()
            if (i != s.length) throw IllegalArgumentException("json trailing data")
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            skipWs()
            val map = LinkedHashMap<String, Any?>()
            if (peek() == '}') {
                i++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                skipWs()
                map[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> { i++; continue }
                    '}' -> { i++; break }
                    else -> throw IllegalArgumentException("json object")
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            skipWs()
            val list = ArrayList<Any?>()
            if (peek() == ']') {
                i++
                return list
            }
            while (true) {
                skipWs()
                list.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> { i++; continue }
                    ']' -> { i++; break }
                    else -> throw IllegalArgumentException("json array")
                }
            }
            return list
        }

        private fun parseValue(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalArgumentException("json end")
            return when (val c = s[i]) {
                '"' -> parseString()
                '{' -> parseObject()
                '[' -> parseArray()
                't' -> { expectWord("true"); true }
                'f' -> { expectWord("false"); false }
                'n' -> { expectWord("null"); null }
                else -> {
                    if (c == '-' || c in '0'..'9') parseNumber() else throw IllegalArgumentException("json value")
                }
            }
        }

        private fun parseNumber(): Double {
            val start = i
            if (i < s.length && s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val token = s.substring(start, i)
            return token.toDoubleOrNull() ?: throw IllegalArgumentException("json number")
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw IllegalArgumentException("json string")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) throw IllegalArgumentException("json escape")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw IllegalArgumentException("json unicode")
                                val code = s.substring(i, i + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("json unicode")
                                i += 4
                                sb.append(code.toChar())
                            }
                            else -> throw IllegalArgumentException("json escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun expectWord(word: String) {
            if (!s.startsWith(word, i)) throw IllegalArgumentException("json word")
            i += word.length
        }

        private fun expect(ch: Char) {
            if (i >= s.length || s[i] != ch) throw IllegalArgumentException("json '$ch'")
            i++
        }

        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        private fun skipWs() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }
    }

    private fun parseJsonItems(text: String): List<Entry> {
        val raw = JsonParser(text).parseItems()
        val out = ArrayList<Entry>(raw.size)
        for (item in raw) {
            val ts = (item["ts"] as? Number)?.toDouble() ?: continue
            val call = (item["call"] as? String)?.trim()?.uppercase() ?: ""
            val body = (item["text"] as? String) ?: ""
            out.add(
                Entry(
                    ts = ts,
                    call = call,
                    text = body,
                    rep = item["rep"] as? Boolean ?: false,
                    prio = item["prio"] as? Boolean ?: false,
                    uv = item["uv"] as? Boolean ?: false,
                )
            )
        }
        return out
    }

    /** Eintraege von aussen pruefen und begrenzen (wie clean_remote). */
    fun cleanRemote(items: List<Entry>, sinceSec: Double, nowSec: Double): List<Entry> {
        val out = ArrayList<Entry>()
        for (item in items.take(MAX_ITEMS)) {
            val ts = item.ts
            if (ts.isNaN() || ts.isInfinite()) continue
            val call = item.call.trim().uppercase().take(12)
            val text = item.text.filter { !it.isISOControl() }.trim().take(MAX_TEXT)
            if (text.isEmpty() || !validCall(call)) continue
            if (ts < sinceSec - TOLERANCE || ts > nowSec + TOLERANCE) continue
            out.add(
                Entry(
                    ts = ts,
                    call = call,
                    text = text,
                    rep = item.rep,
                    prio = item.prio,
                    uv = item.uv,
                )
            )
        }
        out.sortBy { it.ts }
        return out
    }

    private fun baseCall(call: String): String = call.trim().uppercase().substringBefore('-')

    private fun normText(text: String): String =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Liefert die Eintraege aus [remote], die in [local] fehlen.
     * Gleich ist: gleiches Grundrufzeichen, gleicher Text, Zeitabstand
     * hoechstens [tolerance] Sekunden; gezaehlt wird paarweise (wie merge).
     */
    fun merge(local: List<Entry>, remote: List<Entry>, tolerance: Double = TOLERANCE): List<Entry> {
        val pool = HashMap<Pair<String, String>, MutableList<Double>>()
        for (e in local) {
            val key = Pair(baseCall(e.call), normText(e.text))
            pool.getOrPut(key) { ArrayList() }.add(e.ts)
        }
        val missing = ArrayList<Entry>()
        for (r in remote) {
            val key = Pair(baseCall(r.call), normText(r.text))
            val times = pool[key]
            var best = -1
            var bestGap = Double.MAX_VALUE
            if (times != null) {
                for (idx in times.indices) {
                    val gap = kotlin.math.abs(times[idx] - r.ts)
                    if (gap <= tolerance && gap < bestGap) {
                        bestGap = gap
                        best = idx
                    }
                }
            }
            if (best >= 0) {
                times!!.removeAt(best)
            } else {
                missing.add(r)
            }
        }
        return missing
    }
}
