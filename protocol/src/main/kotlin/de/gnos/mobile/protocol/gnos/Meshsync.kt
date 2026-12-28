package de.gnos.mobile.protocol.gnos

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Locale
import java.util.zip.Inflater

/**
 * MeshCom-Live-Abgleich (GNOS/1 MESHSYNC GET/PART/END/NOOP/OK) mit der Server-Mailbox.
 *
 * Entspricht gnos_ng/meshsync.py: Die Antwort ist eine zlib-komprimierte
 * JSON-Liste aus {"ts","src","dst","text", optional "msgnum"}, in Base64-Teilen
 * verteilt. Die App ist nur Client (lesendes Nachholen).
 */
object Meshsync {

    const val SYNC_HOURS = 3
    const val TOLERANCE = 600.0
    const val MAX_ITEMS = 10
    const val MAX_TEXT = 500
    const val MAX_PARTS = 200
    const val MAX_UNPACKED = 1024 * 1024
    const val MAX_PART_CHARS = 8192

    private val GROUP_REGEX = Regex("^[A-Z0-9-]{1,9}$")

    /** Ein MeshCom-Eintrag im Abgleichformat (Zeitstempel in Sekunden). */
    data class Entry(
        val ts: Double,
        val src: String,
        val dst: String,
        val text: String,
        val msgnum: String? = null,
    )

    fun getLine(sinceSec: Long, groups: String = "*,262", latestSec: Double? = null): String {
        val base = "GNOS/1 MESHSYNC GET since=$sinceSec groups=$groups"
        return if (latestSec != null) {
            base + String.format(Locale.US, " latest=%.1f", latestSec)
        } else {
            base
        }
    }

    fun okLine(added: Int): String = "GNOS/1 MESHSYNC OK $added"

    /**
     * Laufender Abgleich einer Antwort: sammelt PART-Zeilen bis END oder NOOP
     * und liefert danach die geprueften, nach Zeit sortierten Eintraege.
     */
    class Session(
        val sinceSec: Double,
        private val nowSec: () -> Double = { System.currentTimeMillis() / 1000.0 },
    ) {
        private val parts = HashMap<Int, String>()
        private var total = 0

        var done: Boolean = false
            private set
        var noop: Boolean = false
            private set
        var error: String? = null
            private set
        var entries: List<Entry> = emptyList()
            private set

        /** Eine Zeile nach "GNOS/1 MESHSYNC " verarbeiten; true = fertig (ok, noop oder Fehler). */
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
                    "NOOP" -> {
                        noop = true
                        entries = emptyList()
                        error = null
                        done = true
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

    private fun parseJsonItems(text: String): List<Entry> {
        val parsed = MiniJson.parse(text)
        if (parsed !is List<*>) throw IllegalArgumentException("not a list")
        val out = ArrayList<Entry>(parsed.size)
        for (rawItem in parsed) {
            val item = rawItem as? Map<*, *> ?: continue
            val ts = (item["ts"] as? Number)?.toDouble() ?: continue
            val src = (item["src"] as? String) ?: continue
            val dst = (item["dst"] as? String) ?: continue
            val body = (item["text"] as? String) ?: continue
            val msgnum = cleanMsgnum(item["msgnum"])
            out.add(
                Entry(
                    ts = ts,
                    src = src,
                    dst = dst,
                    text = body,
                    msgnum = msgnum,
                )
            )
        }
        return out
    }

    private fun cleanMsgnum(value: Any?): String? {
        if (value == null || value is Boolean) return null
        val s = value.toString().trim().take(32)
        return s.ifEmpty { null }
    }

    private fun isPrintable(ch: Char): Boolean {
        if (ch.isISOControl()) return false
        val t = Character.getType(ch)
        return t != Character.UNASSIGNED.toInt() &&
            t != Character.FORMAT.toInt() &&
            t != Character.PRIVATE_USE.toInt() &&
            t != Character.SURROGATE.toInt()
    }

    /** Eintraege von aussen pruefen, bereinigen und begrenzen (wie clean_remote). */
    fun cleanRemote(items: List<Entry>, sinceSec: Double, nowSec: Double): List<Entry> {
        val cutoff = maxOf(sinceSec, nowSec - SYNC_HOURS * 3600.0)
        val out = ArrayList<Entry>()
        for (item in items.takeLast(MAX_ITEMS)) {
            val ts = item.ts
            if (ts.isNaN() || ts.isInfinite()) continue
            if (ts < cutoff - TOLERANCE || ts > nowSec + TOLERANCE) continue
            val src = item.src.filter { isPrintable(it) }.trim().uppercase(Locale.US).take(16)
            val dst = item.dst.trim().uppercase(Locale.US).take(9)
            val text = item.text.filter { isPrintable(it) }.trim().take(MAX_TEXT)
            if (src.isEmpty() || dst.isEmpty() || text.isEmpty()) continue
            if (dst != "*" && !GROUP_REGEX.matches(dst)) continue
            out.add(
                Entry(
                    ts = ts,
                    src = src,
                    dst = dst,
                    text = text,
                    msgnum = cleanMsgnum(item.msgnum),
                )
            )
        }
        out.sortBy { it.ts }
        return out
    }

    private fun normText(text: String): String =
        text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    private fun srcKey(src: String, ownUp: String): String {
        val s = src.trim().uppercase(Locale.US)
        return if (s == "ME" && ownUp.isNotEmpty()) ownUp else s
    }

    /**
     * Liefert die Eintraege aus [remote], die in [local] fehlen.
     * Gleich ist: gleiche msgnum (falls beidseitig vorhanden), sonst Schluessel
     * (src mit ME -> ownCall, dst, normalisierter Text) mit Zeitabstand <= tolerance;
     * gezaehlt wird paarweise (wie merge in gnos_ng/meshsync.py).
     */
    fun merge(
        local: List<Entry>,
        remote: List<Entry>,
        ownCall: String = "",
        tolerance: Double = TOLERANCE,
    ): List<Entry> {
        val ownUp = ownCall.trim().uppercase(Locale.US)
        val seenNums = HashSet<String>()
        val pool = HashMap<Triple<String, String, String>, MutableList<Double>>()

        for (e in local) {
            val num = cleanMsgnum(e.msgnum)
            if (num != null) seenNums.add(num)
            val key = Triple(
                srcKey(e.src, ownUp),
                e.dst.trim().uppercase(Locale.US),
                normText(e.text),
            )
            pool.getOrPut(key) { ArrayList() }.add(e.ts)
        }

        val missing = ArrayList<Entry>()
        for (r in remote) {
            val num = cleanMsgnum(r.msgnum)
            if (num != null && num in seenNums) continue
            val key = Triple(
                srcKey(r.src, ownUp),
                r.dst.trim().uppercase(Locale.US),
                normText(r.text),
            )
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
                if (num != null) seenNums.add(num)
                continue
            }
            if (num != null) seenNums.add(num)
            missing.add(r)
        }
        return missing
    }
}
