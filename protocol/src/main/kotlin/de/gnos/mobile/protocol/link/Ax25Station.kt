package de.gnos.mobile.protocol.link

import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.PID_NO_L3
import de.gnos.mobile.protocol.disc
import de.gnos.mobile.protocol.dm
import de.gnos.mobile.protocol.iframe
import de.gnos.mobile.protocol.rej
import de.gnos.mobile.protocol.rnr
import de.gnos.mobile.protocol.rr
import de.gnos.mobile.protocol.sabm
import de.gnos.mobile.protocol.ua

/** Hoechstens zwei Digipeater im Adressfeld (AX.25 2.2). */
const val MAX_DIGIS = 2

/** FX.25-Blockgroesse (255 Byte + 8 Byte Kennung) fuer T2-Sendezeitberechnung. */
private const val FX25_FRAME = 263

/** Mindestabstand zwischen zwei DM-Antworten auf unverlangte I-Frames (ms). */
private const val DM_THROTTLE_MS = 2000L

/** Solange DCD aktiv ist, verzoegerte T2-Quittung kurz zurueckhalten (ms). */
private const val DCD_HOLD_MS = 150L

/** Kennzeichnung noch nicht an die uebergebene Uhr gebundener Zeitstempel. */
private const val UNSET_TIME = Long.MIN_VALUE

/**
 * Parameter der AX.25-Verbindungsschicht (Vorgaben wie CSL).
 */
data class Ax25Params(
    val paclen: Int = 200,
    val maxframe: Int = 4,
    val retry: Int = 8,
    val t1Ms: Long = 8_000L,
    val t2Ms: Long = 1_500L,
    val t3Ms: Long = 180_000L,
    val baud: Int = 2400,
    val txOverheadMs: Long = 1_000L,
    val acceptIncoming: Boolean = true,
) {
    val effectivePaclen: Int = paclen.coerceIn(32, 200)
    val effectiveMaxframe: Int = maxframe.coerceIn(1, 7)
    val effectiveRetry: Int = retry.coerceAtLeast(1)
    val effectiveT1Ms: Long = t1Ms.coerceAtLeast(100L)
    val effectiveT2Ms: Long = t2Ms.coerceAtLeast(0L)
    val effectiveT3Ms: Long = t3Ms.coerceAtLeast(0L)
    val effectiveBaud: Int = baud.coerceAtLeast(0)
    val effectiveTxOverheadMs: Long = txOverheadMs.coerceAtLeast(0L)

    companion object {
        /** Vorgaben fuer 2400-Bd-UKW-Halbduplex mit FX.25 (wie CSL gnos-ng). */
        val UKW = Ax25Params()

        /** Vorgaben fuer HAMNET-TCP-Tunnel (wie CSL gnos-ng). */
        val HAMNET = Ax25Params(
            paclen = 200,
            maxframe = 7,
            retry = 10,
            t1Ms = 3_000L,
            t2Ms = 50L,
            t3Ms = 60_000L,
            baud = 0,
            txOverheadMs = 0L,
        )
    }
}

/**
 * Kennung einer AX.25-Verbindung innerhalb einer [Ax25Station].
 */
data class Ax25Connection(
    val id: Long,
    val local: Address,
    val remote: Address,
    val via: List<Address> = emptyList(),
)

/**
 * Rueckrufe der AX.25-Verbindungsschicht an die Anwendung.
 */
interface Ax25Listener {
    fun connected(conn: Ax25Connection, incoming: Boolean)
    fun data(conn: Ax25Connection, bytes: ByteArray)
    fun disconnected(conn: Ax25Connection, reason: String)
    fun onUi(frame: Frame) {}
}

/**
 * Zustand einer einzelnen virtuellen AX.25-Verbindung.
 */
private enum class ConnState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
}

private class UnackedFrame(
    val ns: Int,
    val data: ByteArray,
    var sentMs: Long,
)

private class ConnSlot(
    val conn: Ax25Connection,
    val incoming: Boolean,
    var state: ConnState,
    var maxframe: Int,
    var path: List<Address>,
    val connectRetry: Int = 0,
) {
    var vs: Int = 0
    var va: Int = 0
    var vr: Int = 0
    val sendq = ArrayDeque<ByteArray>()
    val unacked = mutableListOf<UnackedFrame>()
    var cleanAcks: Int = 0
    var retries: Int = 0
    var timerStartMs: Long = UNSET_TIME
    var lastTxMs: Long = UNSET_TIME
    var lastRxMs: Long = UNSET_TIME
    var pollSentMs: Long = 0L
    var ackDueMs: Long = 0L
    var timerRecovery: Boolean = false
    var rejectException: Boolean = false
    var peerBusy: Boolean = false
    var sessionUsed: Boolean = false
}

/**
 * Reine Kotlin-Zustandsmaschine fuer AX.25-Verbindungen (Modulo 8) ohne
 * eigene Threads oder Coroutinen.
 *
 * Unterstuetzt mehrere gleichzeitige Verbindungen ueber eine oder mehrere
 * eigene Adressen (z. B. DL1ABC-5 und DL1ABC-7). Alle Rahmen einer
 * Aussendung (z. B. ein komplettes Sendefenster) werden in einem einzigen
 * [transmit]-Aufruf uebergeben.
 */
class Ax25Station(
    localAddresses: List<Address>,
    private val params: Ax25Params = Ax25Params(),
    private val transmit: (List<Frame>) -> Unit,
    private val listener: Ax25Listener,
) {
    init {
        require(localAddresses.isNotEmpty()) { "Mindestens eine lokale Adresse erforderlich" }
    }

    private val localAddrs: List<Address> = localAddresses.map { Address(it.call, it.ssid) }.distinct()
    private val slots = mutableListOf<ConnSlot>()
    private var nextConnId = 1L

    private var hasClock = false
    private var lastNowMs = 0L
    private var airBusyUntilMs = 0L
    private var lastDcdBusyMs = UNSET_TIME
    private val lastDmByKey = mutableMapOf<Pair<Address, Address>, Long>()

    /**
     * Baut eine ausgehende Verbindung zu [remote] von der lokalen Adresse [local]
     * (optional ueber Digipeater [via]) auf. Mit [connectRetry] laesst sich die
     * Zahl der SABM-Wiederholungen fuer diesen Verbindungsaufbau begrenzen.
     */
    fun connect(
        remote: Address,
        local: Address = localAddrs.first(),
        via: List<Address> = emptyList(),
        connectRetry: Int? = null,
    ): Ax25Connection {
        val cleanLocal = Address(local.call, local.ssid)
        val cleanRemote = Address(remote.call, remote.ssid)
        require(cleanLocal in localAddrs) { "Unbekannte lokale Adresse: $cleanLocal" }
        require(via.size <= MAX_DIGIS) { "Hoechstens $MAX_DIGIS Digipeater erlaubt" }
        require(findSlot(cleanLocal, cleanRemote) == null) {
            "Verbindung $cleanLocal -> $cleanRemote bereits aktiv"
        }

        val cleanVia = via.map { Address(it.call, it.ssid) }
        val conn = Ax25Connection(nextConnId++, cleanLocal, cleanRemote, cleanVia)
        val now = if (hasClock) lastNowMs else UNSET_TIME
        val slot = ConnSlot(
            conn = conn,
            incoming = false,
            state = ConnState.CONNECTING,
            maxframe = params.effectiveMaxframe,
            path = cleanVia,
            connectRetry = connectRetry?.coerceAtLeast(0) ?: params.effectiveRetry,
        ).apply {
            timerStartMs = now
            lastTxMs = now
            lastRxMs = now
        }
        slots.add(slot)

        val out = mutableListOf<Frame>()
        queueFrame(out, sabm(cleanLocal, cleanRemote, poll = true), cleanVia)
        flushTransmit(out)
        return conn
    }

    /**
     * Stellt Nutzdaten in die Sendeschlange von [conn] und sendet sofort ein
     * moegliches Fenster in einer einzigen Aussendung.
     */
    fun send(conn: Ax25Connection, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        val slot = slots.firstOrNull { it.conn.id == conn.id } ?: return false
        if (slot.state != ConnState.CONNECTED) return false

        val paclen = params.effectivePaclen
        var offset = 0
        if (slot.sendq.isNotEmpty()) {
            val tail = slot.sendq.last()
            if (tail.size < paclen) {
                val take = minOf(paclen - tail.size, bytes.size)
                val merged = ByteArray(tail.size + take)
                System.arraycopy(tail, 0, merged, 0, tail.size)
                System.arraycopy(bytes, 0, merged, tail.size, take)
                slot.sendq.removeLast()
                slot.sendq.addLast(merged)
                offset = take
            }
        }
        while (offset < bytes.size) {
            val end = minOf(offset + paclen, bytes.size)
            slot.sendq.addLast(bytes.copyOfRange(offset, end))
            offset = end
        }
        val out = mutableListOf<Frame>()
        pumpSlot(slot, out)
        flushTransmit(out)
        return true
    }

    /**
     * Trennt eine bestehende oder im Aufbau befindliche Verbindung.
     */
    fun disconnect(conn: Ax25Connection) {
        val slot = slots.firstOrNull { it.conn.id == conn.id } ?: return
        val out = mutableListOf<Frame>()
        var notifyReason: String? = null

        when (slot.state) {
            ConnState.DISCONNECTED -> return
            ConnState.CONNECTING -> {
                slots.remove(slot)
                slot.state = ConnState.DISCONNECTED
                slot.sendq.clear()
                slot.unacked.clear()
                notifyReason = "aborted"
            }
            ConnState.DISCONNECTING -> return
            ConnState.CONNECTED -> {
                slot.state = ConnState.DISCONNECTING
                slot.unacked.clear()
                slot.sendq.clear()
                slot.retries = 0
                slot.pollSentMs = 0L
                slot.ackDueMs = 0L
                slot.peerBusy = false
                slot.timerRecovery = false
                slot.rejectException = false
                slot.timerStartMs = if (hasClock) lastNowMs else UNSET_TIME
                queueFrame(out, disc(slot.conn.local, slot.conn.remote, poll = true), slot.path)
            }
        }

        flushTransmit(out)
        if (notifyReason != null) {
            listener.disconnected(slot.conn, notifyReason)
        }
    }

    /**
     * Verarbeitet einen empfangenen AX.25-Rahmen zum Zeitpunkt [nowMs].
     */
    fun onFrame(frame: Frame, nowMs: Long) {
        updateClock(nowMs)
        val rxEstBytes = frame.info.size + 16
        noteRxAirtime(rxEstBytes)

        // AX.25 2.2: Nur vollstaendig ueber Digipeater gelaufene Rahmen annehmen.
        if (frame.digis.any { !it.cBit }) return

        // Fremde Zieladressen ignorieren.
        val dstClean = Address(frame.dst.call, frame.dst.ssid)
        if (dstClean !in localAddrs) return

        if (frame.type == "UI") {
            listener.onUi(frame)
            return
        }

        val srcClean = Address(frame.src.call, frame.src.ssid)
        val out = mutableListOf<Frame>()
        val events = mutableListOf<() -> Unit>()

        val existing = findSlot(dstClean, srcClean)
        if (existing == null) {
            handleNoSlot(frame, dstClean, srcClean, out, events)
        } else {
            // Reconnect derselben Gegenstelle waehrend einer bereits benutzten Verbindung.
            if (frame.type == "SABM" && existing.state == ConnState.CONNECTED && existing.sessionUsed) {
                slots.remove(existing)
                existing.state = ConnState.DISCONNECTED
                existing.sendq.clear()
                existing.unacked.clear()
                val oldConn = existing.conn
                events.add { listener.disconnected(oldConn, "peer reconnected") }
                handleNoSlot(frame, dstClean, srcClean, out, events)
            } else {
                processSlotFrame(existing, frame, out, events)
            }
        }

        flushTransmit(out)
        for (ev in events) ev()
    }

    /**
     * Prueft Timer (T1, T2, T3) aller aktiven Verbindungen zum Zeitpunkt [nowMs].
     */
    fun tick(nowMs: Long) {
        updateClock(nowMs)
        val out = mutableListOf<Frame>()
        val events = mutableListOf<() -> Unit>()

        for (slot in slots.toList()) {
            when (slot.state) {
                ConnState.DISCONNECTED -> slots.remove(slot)
                ConnState.CONNECTING -> {
                    if (t1Expired(slot, nowMs)) {
                        slot.retries += 1
                        if (slot.retries > slot.connectRetry) {
                            slots.remove(slot)
                            slot.state = ConnState.DISCONNECTED
                            events.add { listener.disconnected(slot.conn, "no answer (T1)") }
                        } else {
                            queueFrame(out, sabm(slot.conn.local, slot.conn.remote, poll = true), slot.path)
                            slot.timerStartMs = nowMs
                        }
                    }
                }
                ConnState.DISCONNECTING -> {
                    if (t1Expired(slot, nowMs)) {
                        slot.retries += 1
                        if (slot.retries > params.effectiveRetry) {
                            slots.remove(slot)
                            slot.state = ConnState.DISCONNECTED
                            events.add { listener.disconnected(slot.conn, "disconnected (no UA)") }
                        } else {
                            queueFrame(out, disc(slot.conn.local, slot.conn.remote, poll = true), slot.path)
                            slot.timerStartMs = nowMs
                        }
                    }
                }
                ConnState.CONNECTED -> {
                    tickConnectedSlot(slot, nowMs, out, events)
                }
            }
        }

        flushTransmit(out)
        for (ev in events) ev()
    }

    /**
     * Nach dem tatsaechlichen Ende einer eigenen Aussendung aufrufen: T1 laeuft
     * ab hier (die Aussendung kann lange auf den freien Kanal gewartet haben).
     */
    fun transmitFinished(nowMs: Long) {
        updateClock(nowMs)
        airBusyUntilMs = nowMs
        for (slot in slots) {
            val waiting = slot.state == ConnState.CONNECTING ||
                slot.state == ConnState.DISCONNECTING ||
                slot.unacked.isNotEmpty() ||
                slot.pollSentMs > 0L
            if (waiting) slot.timerStartMs = nowMs
            if (slot.pollSentMs > 0L) slot.pollSentMs = nowMs
            slot.lastTxMs = nowMs
        }
    }

    /** Solange der Kanal belegt ist (DCD), regelmaessig aufrufen: verzoegert T1 und T2. */
    fun channelBusy(nowMs: Long) {
        updateClock(nowMs)
        lastDcdBusyMs = nowMs
        airBusyUntilMs = maxOf(airBusyUntilMs, nowMs)
    }

    /** Anzahl aktuell aktiver Verbindungen. */
    fun activeCount(): Int = slots.count { it.state != ConnState.DISCONNECTED }

    /** Noch nicht gesendete bzw. unquittierte I-Frames einer Verbindung. */
    fun pendingCount(conn: Ax25Connection): Int {
        val slot = slots.firstOrNull { it.conn.id == conn.id } ?: return 0
        return slot.sendq.size + slot.unacked.size
    }

    // -----------------------------------------------------------------------
    // Interne Verarbeitung
    // -----------------------------------------------------------------------

    private fun updateClock(nowMs: Long) {
        lastNowMs = nowMs
        if (!hasClock) {
            hasClock = true
            for (slot in slots) {
                if (slot.timerStartMs == UNSET_TIME) slot.timerStartMs = nowMs
                if (slot.lastTxMs == UNSET_TIME) slot.lastTxMs = nowMs
                if (slot.lastRxMs == UNSET_TIME) slot.lastRxMs = nowMs
            }
        }
    }

    private fun findSlot(local: Address, remote: Address): ConnSlot? =
        slots.firstOrNull {
            it.state != ConnState.DISCONNECTED &&
                it.conn.local == local &&
                it.conn.remote == remote
        }

    private fun pathBack(frame: Frame): List<Address> =
        frame.digis.reversed().take(MAX_DIGIS).map { Address(it.call, it.ssid) }

    private fun handleNoSlot(
        frame: Frame,
        local: Address,
        remote: Address,
        out: MutableList<Frame>,
        events: MutableList<() -> Unit>,
    ) {
        val replyPath = pathBack(frame)
        when (frame.type) {
            "SABM" -> {
                if (params.acceptIncoming) {
                    val conn = Ax25Connection(nextConnId++, local, remote, replyPath)
                    val slot = ConnSlot(
                        conn = conn,
                        incoming = true,
                        state = ConnState.CONNECTED,
                        maxframe = params.effectiveMaxframe,
                        path = replyPath,
                    ).apply {
                        lastRxMs = lastNowMs
                        lastTxMs = lastNowMs
                        timerStartMs = lastNowMs
                    }
                    slots.add(slot)
                    queueFrame(out, ua(local, remote, final = frame.poll), replyPath)
                    events.add { listener.connected(conn, true) }
                } else {
                    queueFrame(out, dm(local, remote, final = frame.poll), replyPath)
                }
            }
            "DISC" -> {
                queueFrame(out, dm(local, remote, final = true), replyPath)
            }
            "I" -> {
                val key = local to remote
                val last = lastDmByKey[key]
                if (last == null || lastNowMs - last >= DM_THROTTLE_MS) {
                    lastDmByKey[key] = lastNowMs
                    queueFrame(out, dm(local, remote, final = frame.poll), replyPath)
                }
            }
            "RR", "RNR", "REJ" -> {
                if (frame.poll) {
                    queueFrame(out, dm(local, remote, final = true), replyPath)
                }
            }
        }
    }

    private fun processSlotFrame(
        slot: ConnSlot,
        frame: Frame,
        out: MutableList<Frame>,
        events: MutableList<() -> Unit>,
    ) {
        slot.lastRxMs = lastNowMs
        val local = slot.conn.local
        val remote = slot.conn.remote

        when (frame.type) {
            "SABM" -> {
                if (slot.state == ConnState.DISCONNECTING) {
                    queueFrame(out, dm(local, remote, final = frame.poll), slot.path)
                    return
                }
                if (slot.state == ConnState.CONNECTING) {
                    slot.state = ConnState.CONNECTED
                    resetWindow(slot)
                    slot.vs = 0
                    slot.va = 0
                    slot.vr = 0
                    slot.retries = 0
                    slot.pollSentMs = 0L
                    slot.timerRecovery = false
                    slot.rejectException = false
                    slot.peerBusy = false
                    slot.ackDueMs = 0L
                    slot.timerStartMs = 0L
                    queueFrame(out, ua(local, remote, final = frame.poll), slot.path)
                    pumpSlot(slot, out)
                    events.add { listener.connected(slot.conn, false) }
                    return
                }
                if (slot.unacked.isNotEmpty()) {
                    val requeue = slot.unacked.map { it.data }
                    slot.unacked.clear()
                    for (item in requeue.asReversed()) {
                        slot.sendq.addFirst(item)
                    }
                }
                slot.vs = 0
                slot.va = 0
                slot.vr = 0
                slot.retries = 0
                slot.pollSentMs = 0L
                slot.timerRecovery = false
                slot.rejectException = false
                slot.peerBusy = false
                slot.ackDueMs = 0L
                slot.timerStartMs = 0L
                queueFrame(out, ua(local, remote, final = frame.poll), slot.path)
                pumpSlot(slot, out)
            }

            "UA" -> {
                if (slot.state == ConnState.CONNECTING) {
                    slot.state = ConnState.CONNECTED
                    resetWindow(slot)
                    slot.retries = 0
                    slot.timerRecovery = false
                    slot.rejectException = false
                    slot.timerStartMs = lastNowMs
                    events.add { listener.connected(slot.conn, false) }
                } else if (slot.state == ConnState.DISCONNECTING) {
                    slots.remove(slot)
                    slot.state = ConnState.DISCONNECTED
                    slot.unacked.clear()
                    slot.sendq.clear()
                    slot.timerRecovery = false
                    slot.rejectException = false
                    events.add { listener.disconnected(slot.conn, "disconnected") }
                }
            }

            "DM" -> {
                val reason = if (slot.state == ConnState.CONNECTING) {
                    "peer refuses"
                } else {
                    "connection closed by peer"
                }
                slots.remove(slot)
                slot.state = ConnState.DISCONNECTED
                slot.unacked.clear()
                slot.sendq.clear()
                slot.pollSentMs = 0L
                slot.timerRecovery = false
                slot.rejectException = false
                events.add { listener.disconnected(slot.conn, reason) }
            }

            "DISC" -> {
                if (slot.state == ConnState.CONNECTING) {
                    queueFrame(out, dm(local, remote, final = true), slot.path)
                } else {
                    queueFrame(out, ua(local, remote, final = true), slot.path)
                }
                slots.remove(slot)
                slot.state = ConnState.DISCONNECTED
                slot.retries = 0
                slot.pollSentMs = 0L
                slot.timerRecovery = false
                slot.rejectException = false
                slot.unacked.clear()
                slot.sendq.clear()
                events.add { listener.disconnected(slot.conn, "peer disconnected") }
            }

            "I" -> {
                if (slot.state != ConnState.CONNECTED) return
                val kind = pfKind(slot, frame)
                val wasRecovery = slot.timerRecovery
                if (kind == "final") {
                    slot.timerRecovery = false
                }
                val inRecovery = wasRecovery && kind != "final"
                if (!inRecovery) {
                    slot.retries = 0
                    slot.pollSentMs = 0L
                }
                if (kind == "final" && wasRecovery) {
                    val nrOk = nrValid(slot, frame.nr)
                    ackUpTo(slot, frame.nr, pump = false, out = out)
                    if (nrOk && !slot.peerBusy) {
                        retransmit(slot, out)
                        pumpSlot(slot, out)
                    }
                } else if (inRecovery) {
                    ackUpTo(slot, frame.nr, pump = false, out = out)
                } else {
                    ackUpTo(slot, frame.nr, pump = true, out = out)
                }
                if (slot.peerBusy && slot.unacked.isNotEmpty()) {
                    slot.timerStartMs = lastNowMs
                }
                val answerF = kind == "poll"
                if (frame.ns == slot.vr) {
                    slot.rejectException = false
                    val payload = frame.info.copyOf()
                    slot.sessionUsed = true
                    slot.vr = (slot.vr + 1) % 8
                    if (answerF || params.effectiveT2Ms <= 0L) {
                        queueFrame(out, rr(local, remote, slot.vr, final = answerF, command = false), slot.path)
                        slot.ackDueMs = 0L
                    } else {
                        slot.ackDueMs = lastNowMs + t2EffectiveMs()
                    }
                    events.add { listener.data(slot.conn, payload) }
                } else if (frame.ns == (slot.vr + 7) % 8) {
                    queueFrame(out, rr(local, remote, slot.vr, final = answerF, command = false), slot.path)
                    slot.ackDueMs = 0L
                } else if (!slot.rejectException) {
                    queueFrame(out, rej(local, remote, slot.vr, final = answerF, command = false), slot.path)
                    slot.ackDueMs = 0L
                    slot.rejectException = true
                } else if (answerF) {
                    queueFrame(out, rr(local, remote, slot.vr, final = true, command = false), slot.path)
                    slot.ackDueMs = 0L
                }
            }

            "RR", "RNR", "REJ" -> {
                if (slot.state != ConnState.CONNECTED) return
                slot.peerBusy = frame.type == "RNR"
                val kind = pfKind(slot, frame)
                val wasRecovery = slot.timerRecovery
                if (kind == "final") {
                    slot.timerRecovery = false
                }
                val inRecovery = wasRecovery && kind != "final"
                if (!inRecovery) {
                    slot.retries = 0
                    slot.pollSentMs = 0L
                }
                val nrOk = nrValid(slot, frame.nr)
                val doRetransmit = nrOk && !slot.peerBusy &&
                    ((kind == "final" && wasRecovery) || frame.type == "REJ")
                if (doRetransmit) {
                    shrinkWindow(slot)
                    ackUpTo(slot, frame.nr, pump = false, out = out)
                    retransmit(slot, out)
                    if (!inRecovery) {
                        pumpSlot(slot, out)
                    }
                } else if (inRecovery) {
                    ackUpTo(slot, frame.nr, pump = false, out = out)
                } else {
                    ackUpTo(slot, frame.nr, pump = true, out = out)
                }
                if (slot.peerBusy && slot.unacked.isNotEmpty()) {
                    slot.timerStartMs = lastNowMs
                }
                if (kind == "poll") {
                    queueFrame(out, rr(local, remote, slot.vr, final = true, command = false), slot.path)
                    slot.ackDueMs = 0L
                }
            }
        }
    }

    private fun tickConnectedSlot(
        slot: ConnSlot,
        nowMs: Long,
        out: MutableList<Frame>,
        events: MutableList<() -> Unit>,
    ) {
        val local = slot.conn.local
        val remote = slot.conn.remote

        val dcdActive = lastDcdBusyMs != UNSET_TIME && nowMs - lastDcdBusyMs <= DCD_HOLD_MS
        if (slot.ackDueMs > 0L && nowMs >= slot.ackDueMs && !dcdActive) {
            queueFrame(out, rr(local, remote, slot.vr, final = false, command = false), slot.path)
            slot.ackDueMs = 0L
        }

        if (slot.peerBusy && t1Expired(slot, nowMs)) {
            if (slot.pollSentMs > 0L) {
                slot.retries += 1
                slot.pollSentMs = 0L
            }
            if (slot.retries > params.effectiveRetry) {
                queueFrame(out, disc(local, remote, poll = true), slot.path)
                slots.remove(slot)
                slot.state = ConnState.DISCONNECTED
                val reason = if (slot.unacked.isNotEmpty()) "timeout (no ack)" else "timeout (keepalive)"
                slot.unacked.clear()
                slot.sendq.clear()
                slot.timerRecovery = false
                slot.rejectException = false
                events.add { listener.disconnected(slot.conn, reason) }
                return
            } else {
                queueFrame(out, rr(local, remote, slot.vr, final = true, command = true), slot.path)
                slot.ackDueMs = 0L
                slot.pollSentMs = nowMs
                slot.timerStartMs = nowMs
            }
        } else if (slot.unacked.isNotEmpty() && t1Expired(slot, nowMs)) {
            slot.retries += 1
            if (slot.retries > params.effectiveRetry) {
                queueFrame(out, disc(local, remote, poll = true), slot.path)
                slots.remove(slot)
                slot.state = ConnState.DISCONNECTED
                slot.unacked.clear()
                slot.sendq.clear()
                slot.timerRecovery = false
                slot.rejectException = false
                events.add { listener.disconnected(slot.conn, "timeout (no ack)") }
                return
            } else {
                shrinkWindow(slot)
                slot.timerRecovery = true
                queueFrame(out, rr(local, remote, slot.vr, final = true, command = true), slot.path)
                slot.ackDueMs = 0L
                slot.timerStartMs = nowMs
            }
        } else if (slot.unacked.isEmpty()) {
            slot.timerRecovery = false
            if (slot.pollSentMs > 0L && t1Expired(slot, nowMs)) {
                slot.retries += 1
                slot.pollSentMs = 0L
                if (slot.retries > params.effectiveRetry) {
                    queueFrame(out, disc(local, remote, poll = true), slot.path)
                    slots.remove(slot)
                    slot.state = ConnState.DISCONNECTED
                    slot.unacked.clear()
                    slot.sendq.clear()
                    slot.rejectException = false
                    events.add { listener.disconnected(slot.conn, "timeout (keepalive)") }
                    return
                } else {
                    queueFrame(out, rr(local, remote, slot.vr, final = true, command = true), slot.path)
                    slot.ackDueMs = 0L
                    slot.pollSentMs = nowMs
                    slot.timerStartMs = nowMs
                }
            } else if (params.effectiveT3Ms > 0L && slot.pollSentMs == 0L &&
                nowMs - slot.lastTxMs >= params.effectiveT3Ms
            ) {
                queueFrame(out, rr(local, remote, slot.vr, final = true, command = true), slot.path)
                slot.ackDueMs = 0L
                slot.pollSentMs = nowMs
                slot.timerStartMs = nowMs
            }
        }

        if (slot.sendq.isNotEmpty() && slot.state == ConnState.CONNECTED) {
            pumpSlot(slot, out)
        }
    }

    private fun pfKind(slot: ConnSlot, frame: Frame): String {
        if (!frame.poll) return "none"
        return when (frame.cr) {
            "command" -> "poll"
            "response" -> "final"
            else -> if (slot.timerRecovery || slot.pollSentMs > 0L) "final" else "poll"
        }
    }

    private fun nrValid(slot: ConnSlot, nr: Int): Boolean =
        ((nr - slot.va + 8) % 8) <= ((slot.vs - slot.va + 8) % 8)

    private fun resetWindow(slot: ConnSlot) {
        slot.maxframe = params.effectiveMaxframe
        slot.cleanAcks = 0
    }

    private fun shrinkWindow(slot: ConnSlot) {
        slot.cleanAcks = 0
        val floor = if (params.effectiveMaxframe >= 2) 2 else 1
        if (slot.maxframe > floor) {
            slot.maxframe = maxOf(floor, slot.maxframe / 2)
        }
    }

    private fun growWindow(slot: ConnSlot, count: Int) {
        if (slot.maxframe >= params.effectiveMaxframe || count <= 0) return
        slot.cleanAcks += count
        val need = maxOf(4, slot.maxframe * 2)
        if (slot.cleanAcks >= need) {
            slot.maxframe = minOf(params.effectiveMaxframe, slot.maxframe + 1)
            slot.cleanAcks = 0
        }
    }

    private fun ackUpTo(
        slot: ConnSlot,
        nr: Int,
        pump: Boolean,
        out: MutableList<Frame>,
    ) {
        if (!nrValid(slot, nr)) {
            if (pump) pumpSlot(slot, out)
            return
        }
        var acked = 0
        while (slot.va != nr) {
            val idx = slot.unacked.indexOfFirst { it.ns == slot.va }
            if (idx < 0) {
                slot.va = nr
                break
            }
            slot.unacked.removeAt(idx)
            slot.va = (slot.va + 1) % 8
            acked += 1
            slot.sessionUsed = true
        }
        if (acked > 0 && slot.unacked.isNotEmpty()) {
            slot.timerStartMs = lastNowMs
        }
        if (acked > 0 && pump && !slot.timerRecovery) {
            growWindow(slot, acked)
        }
        if (pump) {
            pumpSlot(slot, out)
        }
    }

    private fun pumpSlot(slot: ConnSlot, out: MutableList<Frame>) {
        if (slot.state != ConnState.CONNECTED || slot.peerBusy) return
        val wasEmpty = slot.unacked.isEmpty()
        val burst = mutableListOf<ByteArray>()
        while (slot.sendq.isNotEmpty() && (slot.unacked.size + burst.size) < slot.maxframe) {
            burst.add(slot.sendq.removeFirst())
        }
        if (burst.isEmpty()) return

        val pollLast = activeCount() > 1 && burst.size >= 2
        for (i in burst.indices) {
            val data = burst[i]
            val ns = slot.vs
            val isLast = i == burst.size - 1
            val f = iframe(
                src = slot.conn.local,
                dst = slot.conn.remote,
                ns = ns,
                nr = slot.vr,
                info = data,
                pid = PID_NO_L3,
                poll = pollLast && isLast,
            )
            queueFrame(out, f, slot.path)
            slot.unacked.add(UnackedFrame(ns, data, lastNowMs))
            slot.vs = (slot.vs + 1) % 8
        }
        slot.ackDueMs = 0L
        if (wasEmpty || slot.timerStartMs <= 0L) {
            slot.timerStartMs = lastNowMs
        }
    }

    private fun retransmit(slot: ConnSlot, out: MutableList<Frame>) {
        if (slot.state != ConnState.CONNECTED || slot.peerBusy) return
        for (entry in slot.unacked) {
            val f = iframe(
                src = slot.conn.local,
                dst = slot.conn.remote,
                ns = entry.ns,
                nr = slot.vr,
                info = entry.data,
                pid = PID_NO_L3,
            )
            queueFrame(out, f, slot.path)
            entry.sentMs = lastNowMs
        }
        if (slot.unacked.isNotEmpty()) {
            slot.ackDueMs = 0L
            slot.timerStartMs = lastNowMs
        }
    }

    private fun t1EffectiveMs(slot: ConnSlot): Long {
        val base = params.effectiveT1Ms * (1L + 2L * slot.path.size)
        val shared = maxOf(1, activeCount())
        if (params.effectiveBaud > 0 && shared > 1 && slot.path.isEmpty()) {
            val extended = base + (shared - 1) * 3500L
            return minOf((base * 2.5).toLong(), extended)
        }
        return base
    }

    private fun t2EffectiveMs(): Long {
        val baud = params.effectiveBaud
        if (baud <= 0) return params.effectiveT2Ms
        val airtimeMs = (maxOf(params.effectivePaclen + 20, FX25_FRAME) * 8.0 / baud * 1.43 * 1000.0).toLong()
        return maxOf(params.effectiveT2Ms, airtimeMs)
    }

    private fun t1Expired(slot: ConnSlot, nowMs: Long): Boolean {
        val base = slot.timerStartMs
        if (base == UNSET_TIME) return false
        val t1 = t1EffectiveMs(slot)
        var limit = t1
        val baud = params.effectiveBaud
        if (baud > 0) {
            val windowMs = slot.unacked.sumOf {
                ((it.data.size + 26) * 8.0 / baud * 1.1 * 1000.0).toLong()
            }
            limit = maxOf(limit, params.effectiveTxOverheadMs + (1.5 * windowMs).toLong())
        }
        val effectiveStart = maxOf(base, minOf(airBusyUntilMs, base + limit))
        return nowMs - effectiveStart >= t1
    }

    private fun queueFrame(
        out: MutableList<Frame>,
        frame: Frame,
        path: List<Address>,
    ) {
        val withPath = if (frame.digis.isEmpty() && path.isNotEmpty()) {
            Frame(
                dst = frame.dst,
                src = frame.src,
                control = frame.control,
                pid = frame.pid,
                info = frame.info,
                digis = path.map { Address(it.call, it.ssid) },
            )
        } else {
            frame
        }
        if (frame.type == "I" || frame.type == "RR" || frame.type == "RNR" || frame.type == "REJ") {
            findSlot(
                Address(frame.src.call, frame.src.ssid),
                Address(frame.dst.call, frame.dst.ssid),
            )?.ackDueMs = 0L
        }
        out.add(withPath)
    }

    private fun flushTransmit(out: List<Frame>) {
        if (out.isEmpty()) return
        for (f in out) {
            val rawLen = f.toBytes().size
            noteTxAirtime(rawLen)
        }
        for (slot in slots) {
            slot.lastTxMs = lastNowMs
        }
        transmit(out)
    }

    private fun noteTxAirtime(nbytes: Int) {
        val baud = params.effectiveBaud
        if (baud <= 0) return
        val durationMs = ((nbytes + 10) * 8.0 / baud * 1.1 * 1000.0).toLong()
        val start = if (airBusyUntilMs < lastNowMs) {
            lastNowMs + params.effectiveTxOverheadMs
        } else {
            airBusyUntilMs
        }
        airBusyUntilMs = start + durationMs
    }

    private fun noteRxAirtime(nbytes: Int) {
        val baud = params.effectiveBaud
        if (baud <= 0) return
        val durationMs = ((maxOf(0, nbytes) + 10) * 8.0 / baud * 1.1 * 1000.0).toLong()
        val base = maxOf(lastNowMs, airBusyUntilMs)
        airBusyUntilMs = base + durationMs
    }
}
