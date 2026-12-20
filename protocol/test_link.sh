#!/usr/bin/env bash
# Interoperabilitaetstest der Kotlin-AX.25-Verbindungsschicht (Ax25Station)
# gegen die echte Python-Implementierung (gnos_ng.link.Ax25Link und
# gnos_ng.hamnet.HamnetServer) ueber 127.0.0.1.
#
# Keine Build-Artefakte im Arbeitsverzeichnis: alles landet in einem
# temporaeren Verzeichnis.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/src/main/kotlin/de/gnos/mobile/protocol"
KOTLINC="${KOTLINC:-$HOME/.cache/gnos-mobile-tools/kotlinc/bin/kotlinc}"
PYTHONPATH_EXPORT="${GNOS_SRC:-$HOME/gnos/gnos-ng}"

if [ ! -x "$KOTLINC" ]; then
  echo "FEHLER: kotlinc nicht gefunden unter $KOTLINC" >&2
  exit 2
fi

TDIR="$(mktemp -d "${TMPDIR:-/tmp}/gnos-link-test.XXXXXX")"
trap 'rm -rf "$TDIR"' EXIT

echo "Temporaeres Verzeichnis: $TDIR"

# ---------------------------------------------------------------------------
# Kotlin-Testtreiber erzeugen
# ---------------------------------------------------------------------------
cat > "$TDIR/LinkInteropTest.kt" <<'KTEOF'
package de.gnos.mobile.protocol.link

import de.gnos.mobile.protocol.*
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Random
import kotlin.system.exitProcess

private fun makeTestBytes(seed: Long, size: Int): ByteArray {
    val rnd = Random(seed)
    val out = ByteArray(size)
    rnd.nextBytes(out)
    return out
}

private class KissTcpPeer(
    host: String,
    port: Int,
    private val call: String,
    private val secret: String,
) : AutoCloseable {
    private val sock = Socket(host, port).apply {
        tcpNoDelay = true
        soTimeout = 50
    }
    private val inp = sock.getInputStream()
    private val out = sock.getOutputStream()
    private val dec = KissDecoder()

    fun login() {
        var greetingDone = false
        val deadline = System.currentTimeMillis() + 5000
        val buf = ByteArray(4096)
        while (System.currentTimeMillis() < deadline) {
            val n = try {
                inp.read(buf)
            } catch (_: SocketTimeoutException) {
                continue
            }
            if (n < 0) error("Server hat waehrend Anmeldung geschlossen")
            dec.feed(buf.copyOfRange(0, n))
            for (line in dec.completeLines()) {
                if (!greetingDone && isGreetingLine(line)) {
                    greetingDone = true
                    val nonce = parseNonce(line)
                    val auth = authCode(secret, nonce, call)
                    val kiss = encodeKiss(idFrame(call, "0.1.0", auth))
                    out.write(kiss)
                    out.flush()
                } else if (isOkLine(line)) {
                    return
                } else if (isErrLine(line)) {
                    error("Anmeldung abgelehnt: $line")
                }
            }
        }
        error("Zeitueberschreitung bei HAMNET-Anmeldung")
    }

    fun sendFrames(frames: List<Frame>) {
        if (frames.isEmpty()) return
        val batch = ByteArrayOutputStream()
        for (f in frames) {
            batch.write(encodeKiss(f.toBytes()))
        }
        out.write(batch.toByteArray())
        out.flush()
    }

    fun pollFrames(): List<Frame> {
        val buf = ByteArray(8192)
        val n = try {
            inp.read(buf)
        } catch (_: SocketTimeoutException) {
            return emptyList()
        }
        if (n < 0) return emptyList()
        val res = mutableListOf<Frame>()
        for ((_, cmd, payload) in dec.feed(buf.copyOfRange(0, n))) {
            if (cmd != CMD_DATA || payload.isEmpty()) continue
            try {
                res.add(Frame.fromBytes(payload))
            } catch (_: Exception) {
            }
        }
        return res
    }

    override fun close() {
        sock.close()
    }
}

private fun runUnitChecks() {
    // 1) Fenster in einem einzigen transmit-Aufruf, paclen max 200
    val txBatches = mutableListOf<List<Frame>>()
    val events = mutableListOf<String>()
    val station = Ax25Station(
        localAddresses = listOf(Address("DL1ABC", 5), Address("DL1ABC", 7)),
        params = Ax25Params(paclen = 256, maxframe = 4, t1Ms = 4000L, baud = 2400, txOverheadMs = 600L, retry = 3),
        transmit = { frames -> txBatches.add(frames) },
        listener = object : Ax25Listener {
            override fun connected(conn: Ax25Connection, incoming: Boolean) {
                events.add("connected:${conn.local}:${conn.remote}:$incoming")
            }
            override fun data(conn: Ax25Connection, bytes: ByteArray) {
                events.add("data:${conn.local}:${bytes.size}")
            }
            override fun disconnected(conn: Ax25Connection, reason: String) {
                events.add("disconnected:${conn.local}:$reason")
            }
        },
    )

    // Fremde Zieladresse ignorieren
    station.onFrame(sabm(Address("DL2XYZ"), Address("DL3MC"), poll = true), 100L)
    check(txBatches.isEmpty()) { "Fremde Adresse haette ignoriert werden muessen" }

    // Zwei gleichzeitige Verbindungen auf DL1ABC-5 und DL1ABC-7
    val c1 = station.connect(Address("DL2XYZ"), Address("DL1ABC", 5))
    check(txBatches.size == 1 && txBatches[0].size == 1 && txBatches[0][0].type == "SABM")
    station.onFrame(ua(Address("DL2XYZ"), Address("DL1ABC", 5), final = true), 200L)
    station.onFrame(sabm(Address("DL2XYZ", 2), Address("DL1ABC", 7), poll = true), 250L)
    check(station.activeCount() == 2)

    // 800 Byte -> 4 I-Frames mit je 200 Byte in EINEM transmit-Aufruf
    txBatches.clear()
    station.send(c1, ByteArray(800) { (it and 0xFF).toByte() })
    check(txBatches.size == 1) { "Erwartet 1 transmit-Aufruf, war ${txBatches.size}" }
    check(txBatches[0].size == 4) { "Erwartet 4 Rahmen im Fenster, war ${txBatches[0].size}" }
    check(txBatches[0].all { it.type == "I" && it.info.size == 200 }) { "paclen muss auf 200 begrenzt sein" }

    // T1 bei 2400 Bd halbduplex darf waehrend der Sendezeit (~3,9 s) noch nicht feuern
    txBatches.clear()
    station.tick(4500L)
    check(txBatches.isEmpty()) { "T1 hat waehrend 2400-Bd-Sendezeit zu frueh gefeuert" }

    // Nichtantwort (N2) auf neuer Verbindung pruefen
    val c3 = station.connect(Address("DL9ZZZ"), Address("DL1ABC", 5))
    var t = 5000L
    var n2Seen = false
    for (step in 1..40) {
        t += 1500L
        station.tick(t)
        if (events.any { it.startsWith("disconnected:DL1ABC-5:no answer") }) {
            n2Seen = true
            break
        }
    }
    check(n2Seen) { "N2-Abbruch bei Nichtantwort erwartet, events=$events" }
    station.disconnect(c1)
    println("Kotlin-Zustandsmaschinen-Pruefungen: OK")
}

private fun runTcpInterop(port: Int) {
    val dropRnd = Random(4242L)
    var connected = false
    var disconnectedReason: String? = null
    val rxBuf = ByteArrayOutputStream()
    var activeConn: Ax25Connection? = null
    var dropEnabled = false
    var digiSimEnabled = false
    var droppedCount = 0

    lateinit var tcp: KissTcpPeer
    val station = Ax25Station(
        localAddresses = listOf(Address("DL1ABC"), Address("DL1ABC", 7)),
        params = Ax25Params(paclen = 200, maxframe = 4, retry = 6, t1Ms = 350L, t2Ms = 0L, t3Ms = 30_000L, baud = 0, txOverheadMs = 0L),
        transmit = { frames ->
            val pass = if (!dropEnabled) {
                frames
            } else {
                frames.filter { f ->
                    if (f.type == "I" && dropRnd.nextInt(10) == 0) {
                        droppedCount++
                        false
                    } else {
                        true
                    }
                }
            }
            tcp.sendFrames(pass)
        },
        listener = object : Ax25Listener {
            override fun connected(conn: Ax25Connection, incoming: Boolean) {
                activeConn = conn
                connected = true
            }
            override fun data(conn: Ax25Connection, bytes: ByteArray) {
                rxBuf.write(bytes)
            }
            override fun disconnected(conn: Ax25Connection, reason: String) {
                disconnectedReason = reason
                connected = false
            }
        },
    )

    fun stepUntil(timeoutMs: Long, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > deadline) {
                error("Zeitueberschreitung im Interop-Test (rx=${rxBuf.size()}, connected=$connected, disc=$disconnectedReason)")
            }
            val now = System.currentTimeMillis()
            val frames = tcp.pollFrames()
            for (f in frames) {
                if (dropEnabled && f.type == "I" && dropRnd.nextInt(10) == 0) {
                    droppedCount++
                    continue
                }
                val delivered = if (digiSimEnabled && f.digis.isNotEmpty()) {
                    Frame(
                        f.dst,
                        f.src,
                        f.control,
                        f.pid,
                        f.info,
                        f.digis.map { Address(it.call, it.ssid, cBit = true) },
                    )
                } else {
                    f
                }
                station.onFrame(delivered, now)
            }
            station.tick(System.currentTimeMillis())
            if (frames.isEmpty()) Thread.sleep(5)
        }
    }

    tcp = KissTcpPeer("127.0.0.1", port, "DL1ABC", "testkey123")
    tcp.use {
        tcp.login()
        val payload20k = makeTestBytes(1234L, 20 * 1024)
        val expectedFromPy = makeTestBytes(5678L, 20 * 1024)

        // Phase 1: Kotlin -> Python (20 KB hin und zurueck mit 10 % Verlust, dann Trennen)
        dropEnabled = true
        val conn = station.connect(Address("DL2XYZ"), Address("DL1ABC"))
        stepUntil(5000) { connected }
        station.send(conn, payload20k)
        stepUntil(45000) { rxBuf.size() >= expectedFromPy.size && station.pendingCount(conn) == 0 }
        check(rxBuf.toByteArray().contentEquals(expectedFromPy)) {
            "Phase 1: 20 KB Python->Kotlin nicht bytegleich"
        }
        dropEnabled = false
        station.disconnect(conn)
        stepUntil(5000) { disconnectedReason != null }
        println("Phase 1 (Kotlin -> Python, 20 KB beidseitig, 10% Verlust, Trennen): OK (verworfene TX-I-Frames=$droppedCount)")

        // Phase 2: Python -> Kotlin auf DL1ABC-7 (20 KB hin und zurueck, Python trennt)
        rxBuf.reset()
        disconnectedReason = null
        activeConn = null
        dropEnabled = true
        // Signal an Python via UI-Frame, dass Phase 2 starten kann
        tcp.sendFrames(listOf(ui(Address("DL1ABC"), Address("DL2XYZ"), "START_PHASE2".toByteArray())))
        stepUntil(5000) { connected && activeConn != null }
        check(activeConn!!.local == Address("DL1ABC", 7)) {
            "Erwartet eingehende Verbindung auf DL1ABC-7, war ${activeConn!!.local}"
        }
        station.send(activeConn!!, payload20k)
        stepUntil(45000) {
            rxBuf.size() >= expectedFromPy.size &&
                station.pendingCount(activeConn!!) == 0 &&
                disconnectedReason != null
        }
        check(rxBuf.toByteArray().contentEquals(expectedFromPy)) {
            "Phase 2: 20 KB Python->Kotlin nicht bytegleich"
        }
        println("Phase 2 (Python -> Kotlin auf DL1ABC-7, 20 KB beidseitig, Trennen): OK")

        // Phase 3: DM bei Ablehnung
        disconnectedReason = null
        dropEnabled = false
        tcp.sendFrames(listOf(ui(Address("DL1ABC"), Address("DL2XYZ"), "START_PHASE3".toByteArray())))
        Thread.sleep(150)
        station.connect(Address("DL2XYZ"), Address("DL1ABC"))
        stepUntil(5000) { disconnectedReason != null }
        check(disconnectedReason == "peer refuses") {
            "Erwartet 'peer refuses' bei DM, war '$disconnectedReason'"
        }
        println("Phase 3 (DM bei Ablehnung): OK")

        // Phase 4: Digipeater-Weg (2 Hops) in beide Richtungen gegen link.py
        rxBuf.reset()
        disconnectedReason = null
        activeConn = null
        digiSimEnabled = true
        tcp.sendFrames(listOf(ui(Address("DL1ABC"), Address("DL2XYZ"), "START_PHASE4".toByteArray())))
        Thread.sleep(150)
        val viaPath = listOf(Address("DB0AAA"), Address("DB0BBB", 1))
        val digiConn = station.connect(Address("DL2XYZ"), Address("DL1ABC"), via = viaPath)
        stepUntil(5000) { connected }
        val digiOut = "DIGI-KT->PY".toByteArray()
        station.send(digiConn, digiOut)
        stepUntil(10000) { rxBuf.size() >= expectedFromPy.size && station.pendingCount(digiConn) == 0 }
        check(rxBuf.toByteArray().contentEquals(expectedFromPy)) {
            "Phase 4: Python->Kotlin ueber Digipeater nicht bytegleich"
        }
        station.disconnect(digiConn)
        stepUntil(5000) { disconnectedReason != null }
        println("Phase 4 (Digipeater-Weg Kotlin -> Python): OK")
    }
}

fun main(args: Array<String>) {
    val port = args[0].toInt()
    runUnitChecks()
    runTcpInterop(port)
    println("ALLE KOTLIN-INTEROP-TESTS BESTANDEN")
}
KTEOF

# ---------------------------------------------------------------------------
# Python-Gegenstelle (echter HamnetServer + Ax25Link)
# ---------------------------------------------------------------------------
cat > "$TDIR/py_peer.py" <<'PYEOF'
import os
import sys
import threading
import time

from gnos_ng import ax25
from gnos_ng.hamnet import HamnetServer
from gnos_ng.link import Ax25Link, LinkState


def make_bytes(seed: int, size: int) -> bytes:
    # Gleiche LCG-Folge wie java.util.Random? Nein, wir verwenden einen
    # identischen festen PRNG oder schreiben/lesen? Besser: Python erzeugt
    # eigene 20 KB mit festem Muster und Kotlin prueft nicht gegen Java Random,
    # sondern Kotlin-Payload wird ueber einen SHA/Länge geprueft - halt:
    # wir wollen bytegleich! Darum definieren wir in beiden exakt die gleiche
    # LCG-Funktion oder Java-Random-kompatiblen Generator!
    raise NotImplementedError


def main():
    port_file = sys.argv[1]
    done_event = threading.Event()
    phase = {"num": 1}
    rx_phase1 = bytearray()
    rx_phase2 = bytearray()
    rx_phase4 = bytearray()

    # Exakt kompatibel zu java.util.Random(seed).nextBytes(out):
    # einfacher machen wir es nicht ueber Random, sondern Python prueft
    # die von Kotlin gesendeten Bytes ueber einen zweiten Socket/Datei?
    # Noch besser: wir uebergeben die erwarteten Bytes als Datei in TDIR!
    expected_from_kt = open(sys.argv[2], "rb").read()
    reply_to_kt = open(sys.argv[3], "rb").read()

    link_holder = {}
    server_holder = {}

    def on_packet(_port, _cmd, payload):
        try:
            frame = ax25.Frame.from_bytes(payload)
        except Exception:
            return
        if frame.type == "UI":
            txt = bytes(frame.info).decode("ascii", "replace")
            if txt == "START_PHASE2":
                phase["num"] = 2
                link_holder["link"].connect("DL1ABC-7")
                return
            if txt == "START_PHASE3":
                phase["num"] = 3
                link_holder["link"].accept_incoming = False
                return
            if txt == "START_PHASE4":
                phase["num"] = 4
                link_holder["link"].accept_incoming = True
                return
        if phase["num"] == 4 and frame.digis:
            # Simuliert Digipeater: H-Bit setzen, nachdem der Pfad geprueft wurde
            assert len(frame.digis) == 2 and not all(d.c_bit for d in frame.digis)
            frame = ax25.Frame(
                frame.dst,
                frame.src,
                frame.control,
                frame.pid,
                frame.info,
                [ax25.Address(d.call, d.ssid, c_bit=True) for d in frame.digis],
            )
        link_holder["link"].handle_frame(frame)

    srv = HamnetServer(
        host="127.0.0.1",
        port=0,
        local_call="DL2XYZ",
        allow="DL1ABC, DL2XYZ",
        secrets="DL1ABC:testkey123",
        on_packet=on_packet,
    )
    server_holder["srv"] = srv

    def on_data(data: bytes):
        if phase["num"] == 1:
            rx_phase1.extend(data)
        elif phase["num"] == 2:
            rx_phase2.extend(data)
            if len(rx_phase2) >= len(expected_from_kt):
                # Kurz warten bis alle Quittungen durch sind, dann trennen
                threading.Timer(0.4, link_holder["link"].disconnect).start()
        elif phase["num"] == 4:
            rx_phase4.extend(data)

    def on_state(state: str, _info: dict):
        if state == LinkState.CONNECTED:
            link_holder["link"].send_data(reply_to_kt)

    link = Ax25Link(
        local_call="DL2XYZ",
        transport=srv,
        paclen=200,
        maxframe=4,
        retry=6,
        t1=0.35,
        t2=0.0,
        t3=30.0,
        baud=0,
        on_data=on_data,
        on_state=on_state,
    )
    link_holder["link"] = link
    link.start()
    srv.start()
    if not srv.wait_listening(timeout=5.0):
        sys.exit(2)

    with open(port_file, "w", encoding="utf-8") as f:
        f.write(str(srv.bound_port))

    # Warten bis Kotlin-Prozess fertig ist (stdin schliesst oder Signal)
    try:
        sys.stdin.read()
    finally:
        link.close()
        srv.stop()

    if bytes(rx_phase1) != expected_from_kt:
        print(f"FEHLER Phase 1 Python RX: {len(rx_phase1)} != {len(expected_from_kt)}", file=sys.stderr)
        sys.exit(3)
    if bytes(rx_phase2) != expected_from_kt:
        print(f"FEHLER Phase 2 Python RX: {len(rx_phase2)} != {len(expected_from_kt)}", file=sys.stderr)
        sys.exit(4)
    if bytes(rx_phase4) != b"DIGI-KT->PY":
        print(f"FEHLER Phase 4 Python RX: {rx_phase4!r}", file=sys.stderr)
        sys.exit(5)
    print("Python-Pruefung (20 KB Phase 1 + Phase 2 + Digipeater Phase 4): OK")


if __name__ == "__main__":
    main()
PYEOF

# Testdaten erzeugen (exakt dieselben 20 KB, die LinkInteropTest.kt mit java.util.Random(1234/5678) erzeugt)
cat > "$TDIR/GenData.kt" <<'GDEOF'
import java.io.File
import java.util.Random

fun main(args: Array<String>) {
    val b1 = ByteArray(20 * 1024).also { Random(1234L).nextBytes(it) }
    val b2 = ByteArray(20 * 1024).also { Random(5678L).nextBytes(it) }
    File(args[0]).writeBytes(b1)
    File(args[1]).writeBytes(b2)
}
GDEOF

echo "1/3 Kotlin uebersetzen ..."
"$KOTLINC" \
  "$SRC/Ax25.kt" "$SRC/Kiss.kt" "$SRC/Hamnet.kt" "$SRC/link/Ax25Station.kt" \
  "$TDIR/LinkInteropTest.kt" \
  -include-runtime -d "$TDIR/linktest.jar"

"$KOTLINC" "$TDIR/GenData.kt" -include-runtime -d "$TDIR/gendata.jar"
java -cp "$TDIR/gendata.jar" GenDataKt "$TDIR/from_kt.bin" "$TDIR/from_py.bin"

echo "2/3 Python HamnetServer + Ax25Link starten ..."
mkfifo "$TDIR/py_ctl"
PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$PYTHONPATH_EXPORT" \
  python3 "$TDIR/py_peer.py" "$TDIR/port.txt" "$TDIR/from_kt.bin" "$TDIR/from_py.bin" < "$TDIR/py_ctl" &
PY_PID=$!
exec 3>"$TDIR/py_ctl"

for _ in $(seq 1 50); do
  if [ -s "$TDIR/port.txt" ]; then
    break
  fi
  sleep 0.1
done
PORT="$(cat "$TDIR/port.txt")"
echo "HamnetServer lauscht auf 127.0.0.1:$PORT"

echo "3/3 Kotlin Interoperabilitaetstest ausfuehren ..."
java -cp "$TDIR/linktest.jar" de.gnos.mobile.protocol.link.LinkInteropTestKt "$PORT"

exec 3>&-
wait "$PY_PID"
echo "OK: alle AX.25-Link-Interoperabilitaetstests bestanden."
