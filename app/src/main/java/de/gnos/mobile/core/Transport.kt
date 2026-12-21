package de.gnos.mobile.core

import android.util.Log
import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.Frame
import de.gnos.mobile.protocol.link.Ax25Connection
import de.gnos.mobile.protocol.link.Ax25Listener
import de.gnos.mobile.protocol.link.Ax25Params
import de.gnos.mobile.protocol.link.Ax25Station
import de.gnos.mobile.protocol.ui
import de.gnos.mobile.radio.LinkState
import de.gnos.mobile.radio.RadioLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "gnosm"
private const val TICK_MS = 100L

/** Hoechstens so viele Rahmen je Tastung (bleibt weit unter der Sendezeitgrenze). */
private const val MAX_FRAMES_PER_TX = 8
private const val CLOSE_WAIT_MS = 6_000L

/** Ereignisse der Transportschicht; alle Aufrufe kommen auf dem Kern-Dispatcher. */
interface TransportEvents : Ax25Listener {
    fun monitor(entry: MonitorEntry)

    /** Jeder gueltig dekodierte Empfangsrahmen (RX). */
    fun rxFrame(frame: Frame) {}

    /** Gemessener NF-Empfangspegel eines dekodierten Rahmens (Direwolf-Skala). */
    fun rxAudioLevel(level: Int) {}

    /** Empfangene UI-Rahmen aller Ziele (Rundruf, MAILQA). */
    fun uiFrame(frame: Frame)
    fun linkState(state: LinkState)
}

/**
 * Verbindet eine Funkstrecke mit der AX.25-Schicht.
 *
 * Nicht threadsicher: alle Methoden muessen auf dem (einfaedigen) Dispatcher
 * von [scope] aufgerufen werden.
 *
 * @param maySend false = reiner Empfang: es wird nichts gesendet und auf
 * Verbindungen anderer Stationen nicht geantwortet.
 */
class Transport(
    private val scope: CoroutineScope,
    private val link: RadioLink,
    localAddresses: List<Address>,
    private val maySend: () -> Boolean,
    private val events: TransportEvents,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    ax25Params: Ax25Params = Ax25Params(),
) {
    private val txQueue = Channel<ByteArray>(Channel.UNLIMITED)
    private var txPending = 0
    private val jobs = mutableListOf<Job>()
    private val open = mutableSetOf<Ax25Connection>()

    private val listener = object : Ax25Listener {
        override fun connected(conn: Ax25Connection, incoming: Boolean) {
            open.add(conn)
            events.connected(conn, incoming)
        }

        override fun data(conn: Ax25Connection, bytes: ByteArray) = events.data(conn, bytes)

        override fun disconnected(conn: Ax25Connection, reason: String) {
            open.remove(conn)
            events.disconnected(conn, reason)
        }
    }

    private val station = Ax25Station(localAddresses, params = ax25Params, transmit = ::enqueue, listener = listener)

    fun start() {
        jobs += scope.launch { link.state.collect { events.linkState(it) } }
        jobs += scope.launch { link.received.collect { onReceived(it) } }
        jobs += scope.launch { link.rxLevels.collect { events.rxAudioLevel(it) } }
        jobs += scope.launch { sendLoop() }
        jobs += scope.launch { tickLoop() }
        jobs += scope.launch { link.open() }
    }

    /** Trennt offene Verbindungen (soweit moeglich) und schliesst die Funkstrecke. */
    suspend fun stop() {
        open.toList().forEach { station.disconnect(it) }
        if (link.state.value == LinkState.Ready) {
            withTimeoutOrNull(CLOSE_WAIT_MS) {
                while (txPending > 0) delay(TICK_MS)
            }
        }
        jobs.forEach { it.cancel() }
        jobs.clear()
        open.clear()
        link.close()
        events.linkState(LinkState.Closed)
    }

    val isReady: Boolean get() = link.state.value == LinkState.Ready
    val mayTransmit: Boolean get() = maySend()

    /** Liefert null, wenn nicht gesendet werden darf. */
    fun connect(
        remote: Address,
        local: Address,
        via: List<Address> = emptyList(),
        connectRetry: Int? = null,
    ): Ax25Connection? {
        if (!maySend() || !isReady) return null
        station.tick(clock())
        return station.connect(remote, local, via, connectRetry)
    }

    fun send(conn: Ax25Connection, bytes: ByteArray): Boolean {
        if (!maySend()) return false
        return station.send(conn, bytes)
    }

    fun disconnect(conn: Ax25Connection) = station.disconnect(conn)

    /** Noch nicht quittierte oder nicht gesendete Rahmen einer Verbindung. */
    fun pendingFrames(conn: Ax25Connection): Int = station.pendingCount(conn)

    fun sendUi(
        source: Address,
        destination: Address,
        info: ByteArray,
        digis: List<Address> = emptyList(),
    ): Boolean {
        if (!maySend() || !isReady) return false
        enqueue(listOf(ui(source, destination, info, digis = digis)))
        return true
    }

    private fun enqueue(frames: List<Frame>) {
        val allowed = maySend()
        for (frame in frames) {
            events.monitor(monitorEntry(frame, tx = true, blocked = !allowed))
            if (!allowed) continue
            txPending++
            txQueue.trySend(frame.toBytes())
        }
    }

    /** Ein Rahmen aus der Luft darf die App nie beenden. */
    private fun onReceived(raw: ByteArray) {
        try {
            handleReceived(raw)
        } catch (e: Exception) {
            Log.e(TAG, "Fehler bei der Verarbeitung eines Rahmens", e)
        }
    }

    private fun handleReceived(raw: ByteArray) {
        val frame = try {
            Frame.fromBytes(raw)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Unlesbarer Rahmen (${raw.size} Byte): ${e.message}")
            return
        }
        events.monitor(monitorEntry(frame, tx = false, blocked = false))
        events.rxFrame(frame)
        if (frame.type == "UI") events.uiFrame(frame)
        if (maySend()) station.onFrame(frame, clock())
    }

    private suspend fun sendLoop() {
        while (scope.isActive) {
            val batch = mutableListOf(txQueue.receive())
            // Alles, was schon wartet, in derselben Tastung mitnehmen
            while (batch.size < MAX_FRAMES_PER_TX) {
                batch.add(txQueue.tryReceive().getOrNull() ?: break)
            }
            // Die Sperre kann sich seit dem Einreihen geaendert haben
            val sent = try {
                maySend() && link.send(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Die Sendeschleife muss weiterlaufen, sonst bliebe alles liegen
                Log.e(TAG, "Fehler beim Senden", e)
                false
            }
            if (!sent) Log.w(TAG, "${batch.size} Rahmen nicht gesendet")
            txPending -= batch.size
            if (txPending == 0) station.transmitFinished(clock())
        }
    }

    private suspend fun tickLoop() {
        while (scope.isActive) {
            delay(TICK_MS)
            val now = clock()
            if (link.channelBusy) station.channelBusy(now)
            // Solange eigene Rahmen noch warten, laeuft kein Wiederholungstimer
            if (txPending == 0 && maySend()) station.tick(now)
        }
    }

    private fun monitorEntry(frame: Frame, tx: Boolean, blocked: Boolean): MonitorEntry {
        val via = if (frame.digis.isEmpty()) "" else " via " + frame.digis.joinToString(",")
        val route = "${frame.src}>${frame.dst}$via"
        val text = frame.describe(200).removePrefix(route).trim()
        return MonitorEntry(
            timeMs = System.currentTimeMillis(),
            tx = tx,
            source = frame.src.toString(),
            destination = "${frame.dst}$via",
            text = if (blocked) "NICHT GESENDET (Senden gesperrt) $text" else text,
        )
    }
}
