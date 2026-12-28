package de.gnos.mobile.protocol.gnos

import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.parseCall

/** Eine passiv aus HELLO gelernte Mesh-Route. */
data class MeshRoute(
    val dest: String,
    val via: List<Address>,
    val hops: Int,
    val quality: Int,
    val seenMs: Long,
)

/** Ein direkt gehoertes Gateway fuer die eigene HELLO-Nachbarliste. */
data class MeshNeighbor(val call: String, val quality: Int)

data class MeshTopologyNeighbor(val call: String, val quality: Int, val bidir: Boolean, val seenMs: Long, val ttlMs: Long)
data class MeshTopologyPath(val dest: String, val path: List<String>, val hops: Int, val quality: Int, val seenMs: Long)
data class MeshTopologyDownLink(val a: String, val b: String, val expiresMs: Long)
data class MeshTopologyView(val neighbors: List<MeshTopologyNeighbor>, val routes: List<MeshTopologyPath>, val downLinks: List<MeshTopologyDownLink>)

/**
 * Passiver RIP-Client und schlanker DSR-Client der GNOS-Mesh-HELLOs
 * (`GNOS/1 MESH H1`) bzw. der Routensuche (`Q1`/`P1`/`E1`).
 *
 * Die App ist nur Client: sie leitet keine Mesh-Rahmen weiter. Aus den HELLOs
 * eines direkt gehoerten Gateways lernt sie 2-Hop-Routen (Gateway + Ziel) und
 * daraus den Digipeater-Weg (`via = [Gateway]`). Zusaetzlich kann sie eine
 * Routensuche (RREQ) senden und die Antwort (RREP) als Route uebernehmen.
 * Direkte Nachbarn brauchen keinen Digipeater; ein direkter Eintrag unterdrueckt
 * den automatischen Weg.
 */
class MeshRoutes(private val clockMs: () -> Long = { System.currentTimeMillis() }) {

    private class PendingSearch(
        val target: String,
        val rid: Int,
        val startedMs: Long,
    )

    private val pending = HashMap<Int, PendingSearch>()
    private var ridSeq: Int = ((clockMs() / 1000L) and 0xFFFFL).toInt()

    private class Entry(
        val dest: String,
        val via: List<Address>,
        val relayHops: List<Address>,
        val hops: Int,
        var quality: Int,
        var seenMs: Long,
        var ttlMs: Long,
    )

    private val routes = HashMap<String, MutableList<Entry>>()
    private val neighborInfo = HashMap<String, MeshTopologyNeighbor>()
    private val downLinks = HashMap<Pair<String, String>, MeshTopologyDownLink>()

    companion object {
        const val PREFIX = "GNOS/1 MESH "
        const val DEFAULT_TTL_MS = 700_000L
        const val DOWN_LINK_TTL_MS = 900_000L
        const val DSR_TTL_MS = 900_000L
        const val DSR_SEARCH_TTL_MS = 30_000L
        const val MAX_ALTERNATIVES = 5
        private val CALL_RE = Regex("^[A-Z0-9]{1,6}(-([0-9]|1[0-5]))?$")
        private val SEQ_RE = Regex("^[0-9]{1,5}$")
        private val FLAGS_RE = Regex("^[a-z]+$")
        private val INTERVAL_CLASSES = IntArray(26) {
            Math.round(100.0 * Math.pow(1.2, it.toDouble())).toInt()
        }

        private fun normalize(call: String?): String? {
            val text = call?.trim()?.uppercase() ?: return null
            if (text.isEmpty()) return null
            var clean = text
            if (clean.endsWith("-0")) clean = clean.dropLast(2)
            if (!CALL_RE.matches(clean)) return null
            return clean
        }

        private fun parseIntervalSeconds(flags: String): Double? {
            if (flags == "-") return null
            var i = 0
            while (i < flags.length) {
                if (flags[i] == 'v' && i + 1 < flags.length && flags[i + 1] in 'a'..'z') {
                    val idx = flags[i + 1] - 'a'
                    if (idx in INTERVAL_CLASSES.indices) {
                        return INTERVAL_CLASSES[idx].toDouble()
                    }
                    i += 2
                    continue
                }
                i += 1
            }
            return null
        }
    }

    fun clear() {
        routes.clear()
        pending.clear()
        neighborInfo.clear()
        downLinks.clear()
    }

    fun prune(now: Long = clockMs()) {
        neighborInfo.entries.removeAll { now - it.value.seenMs > it.value.ttlMs }
        downLinks.entries.removeAll { now >= it.value.expiresMs }
        val it = routes.entries.iterator()
        while (it.hasNext()) {
            val list = it.next().value
            list.removeAll { now - it.seenMs > it.ttlMs }
            if (list.isEmpty()) it.remove()
        }
        val pit = pending.entries.iterator()
        while (pit.hasNext()) {
            if (now - pit.next().value.startedMs > DSR_SEARCH_TTL_MS) pit.remove()
        }
    }

    /**
     * Baut einen RREQ-Text fuer [target] und merkt die Suche bis zum RREP.
     * Liefert null bei ungueltigem Rufzeichen oder wenn schon eine Suche laeuft.
     */
    fun startSearch(
        target: String,
        ownCall: String,
        ttl: Int = 3,
        now: Long = clockMs(),
        force: Boolean = false,
    ): String? {
        val dest = normalize(target) ?: return null
        val own = normalize(ownCall) ?: return null
        if (dest == own) return null
        prune(now)
        // Liegt bereits eine gueltige Route (auch direkt) vor, ist keine Suche noetig.
        // force = true sucht auch dann neu (z. B. wenn die alte Route nicht antwortet).
        if (!force && matching(dest, now).isNotEmpty()) return null
        val destBase = dest.substringBefore('-')
        val busy = pending.values.any {
            it.target.substringBefore('-') == destBase && now - it.startedMs < 5_000L
        }
        if (busy) return null
        val hopLimit = ttl.coerceIn(1, 32)
        var rid = 0
        do {
            rid = (ridSeq + 1) and 0xFFFF
            ridSeq = rid
        } while (rid in pending)
        pending[rid] = PendingSearch(dest, rid, now)
        return "${PREFIX}Q1 $own $rid $dest $hopLimit -"
    }

    /**
     * Entfernt Routen zu [peer], die ueber genau den Weg [via] laufen
     * (leere Liste = direkte Route). Liefert die Zahl der entfernten Eintraege.
     */
    fun removeRoute(peer: String, via: List<Address>, ownCall: String? = null): Int {
        val norm = normalize(peer) ?: return 0
        val base = norm.substringBefore('-')
        val allowBase = '-' !in peer.trim() || norm == base
        val targetVia = via.map { Address(it.call, it.ssid) }
        var removed = 0
        val it = routes.entries.iterator()
        while (it.hasNext()) {
            val (dest, list) = it.next()
            if (dest != norm && !(allowBase && dest.substringBefore('-') == base)) continue
            val before = list.size
            list.removeAll { entry ->
                if (entry.relayHops != targetVia) false else {
                    // Nur ein direkter Link (1 Hop) belegt eindeutig, welche Strecke ausgefallen ist.
                    val own = normalize(ownCall)
                    if (own != null && entry.hops <= 1 && entry.relayHops.isEmpty()) {
                        val key = if (own <= entry.dest) own to entry.dest else entry.dest to own
                        downLinks[key] = MeshTopologyDownLink(key.first, key.second, clockMs() + DOWN_LINK_TTL_MS)
                    }
                    true
                }
            }
            removed += before - list.size
            if (list.isEmpty()) it.remove()
        }
        return removed
    }

    /**
     * Wertet einen Mesh-Frame aus (HELLO, RREP; RREQ/RERR werden ignoriert).
     * Liefert true, wenn der Text ein Mesh-Frame war (auch ein nicht direkt
     * empfangener); solche Rahmen werden nicht als Chat/Rundruf behandelt.
     */
    fun onMeshText(
        text: String,
        source: String,
        direct: Boolean,
        ownCall: String? = null,
        now: Long = clockMs(),
    ): Boolean {
        if (!text.startsWith(PREFIX)) return false
        if (!direct) return true
        val clean = text.trim()
        if (clean.length > 300) return true
        val rest = clean.removePrefix(PREFIX)
        val parts = rest.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return true
        return when (parts[0]) {
            "H1" -> onHello(clean, source, true, ownCall, now)
            "P1" -> handleRrep(parts, source, ownCall, now)
            else -> true
        }
    }

    private fun handleRrep(
        parts: List<String>,
        source: String,
        ownCall: String?,
        now: Long,
    ): Boolean {
        if (parts.size != 6) return true
        val flags = parts[4]
        if (flags != "-" && flags != "c") return true
        val nh = normalize(parts[1]) ?: return true
        val orig = normalize(parts[2]) ?: return true
        val rid = parts[3].toIntOrNull() ?: return true
        if (rid !in 0..65535) return true
        val own = normalize(ownCall) ?: return true
        if (nh != own || orig != own) return true
        val pathToken = parts[5]
        if (pathToken == "-") return true
        val rawPath = pathToken.split(',')
        if (rawPath.isEmpty() || rawPath.size > 32) return true
        val path = ArrayList<String>(rawPath.size)
        for (token in rawPath) {
            val call = normalize(token) ?: return true
            if (call in path) return true
            path.add(call)
        }
        if (own in path) return true
        val src = normalize(source) ?: return true
        if (src != path.first()) return true
        // Suche nicht beim ersten RREP beenden: DL1UDO-2 kann schneller mit
        // einem laengeren Umweg antworten als der Forwarder mit der kuerzeren
        // Route.  Weitere RREPs zur selben Suche werden uebernommen und die
        // beste Route wird beim Sortieren der Kandidaten gewaehlt.
        val search = pending[rid] ?: return true
        val dest = path.last()
        if (dest != search.target) {
            val targetBase = search.target.substringBefore('-')
            if ('-' in search.target || dest.substringBefore('-') != targetBase) return true
        }
        val viaCalls = path.dropLast(1)
        if (viaCalls.size > 16) return true
        val via = ArrayList<Address>(viaCalls.size)
        for (call in viaCalls) {
            via.add(try {
                parseCall(call)
            } catch (_: IllegalArgumentException) {
                return true
            })
        }
        val quality = if (flags == "c") 8 else 9
        put(Entry(dest, if (via.size <= 2) via else emptyList(), via, path.size, quality, now, DSR_TTL_MS), now)
        return true
    }

    /**
     * Wertet einen empfangenen Mesh-Frame aus. Liefert true, wenn der Text ein
     * Mesh-Frame war (auch ein nicht auswertbarer oder nicht direkt
     * empfangener); solche Rahmen werden nicht als Chat/Rundruf behandelt.
     */
    fun onHello(
        text: String,
        source: String,
        direct: Boolean,
        ownCall: String? = null,
        now: Long = clockMs(),
    ): Boolean {
        if (!text.startsWith(PREFIX)) return false
        if (!direct) return true
        val cleanText = text.trim()
        if (cleanText.length > 300) return true
        val parts = cleanText.removePrefix(PREFIX).split(Regex("\\s+"))
        if (parts.size != 4 || parts[0] != "H1") return true
        if (!SEQ_RE.matches(parts[1])) return true
        val seq = parts[1].toIntOrNull() ?: return true
        if (seq !in 0..65535) return true
        val flags = parts[2]
        if (flags != "-" && !FLAGS_RE.matches(flags)) return true
        val src = normalize(source) ?: return true
        val own = normalize(ownCall)
        val ownBase = own?.substringBefore('-')
        val interval = parseIntervalSeconds(flags)
        val ttlMs = maxOf(DEFAULT_TTL_MS, ((interval ?: 0.0) * 3.5 * 1000.0).toLong())
        prune(now)
        put(Entry(src, emptyList(), emptyList(), 1, 9, now, ttlMs))

        val itemsText = parts[3]
        val ownItem = itemsText.split(',').take(32).mapNotNull { parseItem(it) }
            .firstOrNull { it.call == own && it.bidir }
        neighborInfo[src] = MeshTopologyNeighbor(src, ownItem?.quality ?: 0, ownItem != null, now, ttlMs)
        if (itemsText == "-") return true
        var count = 0
        for (token in itemsText.split(',')) {
            if (count >= 32) break
            val parsed = parseItem(token) ?: continue
            count += 1
            if (!parsed.bidir) continue
            val dest = parsed.call
            if (dest == src || dest == own) continue
            if (ownBase != null && dest.substringBefore('-') == ownBase) continue
            val viaCall = try {
                parseCall(src)
            } catch (_: IllegalArgumentException) {
                continue
            }
            put(Entry(dest, listOf(viaCall), listOf(viaCall), 2, parsed.quality, now, ttlMs))
        }
        return true
    }

    private data class ParsedItem(val call: String, val bidir: Boolean, val quality: Int)

    private fun parseItem(tokenIn: String): ParsedItem? {
        var token = tokenIn.trim()
        if (token.isEmpty()) return null
        var bidir = false
        if (token.startsWith("+")) {
            bidir = true
            token = token.substring(1)
        }
        var quality = 0
        if ('/' in token) {
            val idx = token.lastIndexOf('/')
            val tail = token.substring(idx + 1)
            if (tail.length != 1 || tail[0] !in '0'..'9') return null
            quality = tail[0] - '0'
            token = token.substring(0, idx)
        }
        val call = normalize(token) ?: return null
        return ParsedItem(call, bidir, quality)
    }

    private fun put(entry: Entry, now: Long = entry.seenMs) {
        val list = routes.getOrPut(entry.dest) { mutableListOf() }
        val existing = list.firstOrNull { it.relayHops == entry.relayHops && it.hops == entry.hops }
        if (existing != null) {
            existing.quality = entry.quality
            existing.seenMs = now
            existing.ttlMs = entry.ttlMs
            return
        }
        list.add(Entry(entry.dest, entry.via, entry.relayHops, entry.hops, entry.quality, now, entry.ttlMs))
        while (list.size > MAX_ALTERNATIVES) {
            val worst = list.minWithOrNull(
                compareBy<Entry> { it.seenMs }.thenByDescending { it.hops },
            ) ?: break
            list.remove(worst)
        }
    }

    /** Alle gueltigen Routen zum Ziel; Basisruf-Fallback bei Eingabe ohne SSID. */
    private fun matching(peer: String, now: Long): List<Entry> {
        prune(now)
        val norm = normalize(peer) ?: return emptyList()
        val base = norm.substringBefore('-')
        val allowBase = '-' !in peer.trim() || norm == base
        val out = mutableListOf<Entry>()
        for ((dest, list) in routes) {
            if (dest == norm || (allowBase && dest.substringBefore('-') == base)) {
                out.addAll(list)
            }
        }
        return out
    }

    /** True, wenn das Ziel direkt gehoert wurde (1 Hop ohne Digipeater). */
    fun isDirect(peer: String, now: Long = clockMs()): Boolean {
        val all = matching(peer, now)
        return all.any { it.hops <= 1 }
    }

    /**
     * Kandidaten-Digipeaterwege (ohne direkte Route); bester zuerst.
     * [preferVia] (z. B. der Forwarder) wird bevorzugt, wenn der erste
     * Digipeater dasselbe Grundrufzeichen hat.
     */
    fun viaCandidates(
        peer: String,
        preferVia: String? = null,
        now: Long = clockMs(),
    ): List<List<Address>> {
        return candidates(peer, preferVia, now, 2)
    }

    fun relayCandidates(
        peer: String,
        preferVia: String? = null,
        now: Long = clockMs(),
    ): List<List<Address>> = candidates(peer, preferVia, now, 16)

    private fun candidates(peer: String, preferVia: String?, now: Long, limit: Int): List<List<Address>> {
        val all = matching(peer, now)
        if (all.any { it.hops <= 1 }) return emptyList()
        val preferredExact = preferVia?.trim()?.uppercase()
            ?.let { normalize(it) }
            ?.takeIf { it.isNotEmpty() }
        // Ist der Forwarder selbst direkt bekannt, sind Routen, bei denen er
        // erst spaeter im Pfad auftaucht (z. B. DL1UDO-2 -> DL4QB-2), ein
        // Umweg zurueck.  Ohne direkten Kontakt bleibt die Route nutzbar.
        val forwarderDirect = preferredExact != null && routes.entries.any { (dest, list) ->
            dest == preferredExact &&
                list.any { it.hops <= 1 && it.relayHops.isEmpty() && now - it.seenMs <= it.ttlMs }
        }
        fun isDetour(entry: Entry): Boolean =
            preferredExact != null && entry.relayHops.drop(1).any { it.toString() == preferredExact }
        fun sortEntries(list: List<Entry>): List<Entry> = list.sortedWith(
            compareBy<Entry> {
                val first = it.relayHops.firstOrNull()?.toString()
                if (preferredExact != null && first == preferredExact) 0 else 1
            }
                .thenBy { it.hops }
                .thenByDescending { it.quality }
                .thenByDescending { it.seenMs },
        )
        val usable = all.filter { it.relayHops.size in 1..limit }
        val normal = if (forwarderDirect) usable.filterNot(::isDetour) else usable
        val sorted = sortEntries(normal)
        val out = ArrayList<List<Address>>()
        val seen = HashSet<String>()
        for (entry in sorted) {
            val key = entry.relayHops.joinToString(",") { it.toString() }
            if (seen.add(key)) out.add(entry.relayHops)
        }
        if (out.isEmpty() && forwarderDirect && preferredExact != null &&
            usable.any(::isDetour)
        ) {
            // Die einzige bekannte Zielroute fuehrt ueber den Forwarder, der
            // selbst direkt erreichbar ist: dann diesen direkt als ersten Hop
            // nutzen statt des Umwegs ueber einen anderen Knoten.
            val forwarderAddr = try {
                parseCall(preferredExact)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (forwarderAddr != null) out.add(listOf(forwarderAddr))
        }
        return out
    }

    fun viaFor(
        peer: String,
        preferVia: String? = null,
        now: Long = clockMs(),
    ): List<Address> =
        viaCandidates(peer, preferVia, now).firstOrNull() ?: emptyList()

    /**
     * Direkt gehoerte Gateways (1-Hop) fuer die eigene HELLO-Nachbarliste.
     * Nur so erkennt das Gateway die Strecke als bidirektional und nimmt die
     * App in seine RIP-Angaben auf.
     */
    fun directNeighbors(now: Long = clockMs()): List<MeshNeighbor> {
        prune(now)
        val best = LinkedHashMap<String, MeshNeighbor>()
        for ((dest, list) in routes) {
            val direct = list.firstOrNull { it.hops <= 1 && it.via.isEmpty() } ?: continue
            best[dest] = MeshNeighbor(dest, direct.quality.coerceIn(0, 9))
        }
        return best.values.sortedBy { it.call }
    }

    fun topologySnapshot(now: Long = clockMs()): MeshTopologyView {
        prune(now)
        val paths = routes.values.flatten().map { e ->
            MeshTopologyPath(e.dest, e.relayHops.map { it.toString() } + e.dest, e.hops, e.quality, e.seenMs)
        }.sortedWith(compareBy<MeshTopologyPath> { it.hops }.thenBy { it.dest })
        return MeshTopologyView(neighborInfo.values.sortedBy { it.call }, paths, downLinks.values.sortedWith(compareBy({ it.a }, { it.b })))
    }

    /** Momentaufnahme fuer Anzeige/Tests. */
    fun snapshot(now: Long = clockMs()): List<MeshRoute> {
        prune(now)
        val out = ArrayList<MeshRoute>()
        for ((dest, list) in routes) {
            for (e in list) out.add(MeshRoute(dest, e.via, e.hops, e.quality, e.seenMs))
        }
        return out.sortedWith(
            compareBy<MeshRoute> { it.hops }.thenBy { it.dest },
        )
    }
}
