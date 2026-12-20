#!/usr/bin/env bash
# Bytegenaue Kompatibilitaetstests der Kotlin-Protokollschicht gegen PC-gnos.
# Erzeugt Testvektoren live aus den Python-Modulen, uebersetzt die Kotlin-
# Quellen und prueft Kotlin gegen Python in beide Richtungen.
#
# Keine Build-Artefakte im Arbeitsverzeichnis: alles landet in einem
# temporaeren Verzeichnis.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PROTO="$HERE"
SRC="$PROTO/src/main/kotlin/de/gnos/mobile/protocol"
TEST="$PROTO/src/test/kotlin/de/gnos/mobile/protocol"

KOTLINC="${KOTLINC:-$HOME/.cache/gnos-mobile-tools/kotlinc/bin/kotlinc}"
PYTHONPATH_EXPORT="${GNOS_SRC:-$HOME/gnos/gnos-ng}"

if [ ! -x "$KOTLINC" ]; then
  echo "FEHLER: kotlinc nicht gefunden unter $KOTLINC" >&2
  exit 2
fi

TDIR="$(mktemp -d "${TMPDIR:-/tmp}/gnos-proto-test.XXXXXX")"
trap 'rm -rf "$TDIR"' EXIT

echo "Temporaeres Verzeichnis: $TDIR"

# ---------------------------------------------------------------------------
# Python: Vektorgenerator (Python -> Kotlin)
# ---------------------------------------------------------------------------
cat > "$TDIR/gen.py" <<'PYEOF'
import sys
import random
sys.stdout.reconfigure(encoding="utf-8")

from gnos_ng import ax25
from gnos_ng import hamnet
from gnos_ng import bccheck
from gnos_ng.kiss import encode_kiss, KissDecoder

DIGI_POOL = ["DL3MC", "DB0SEP", "DL4QB-2", "DL1ABC-7", "DL2XYZ-3"]


def callsign(rnd):
    base = random.choice(["DL1ABC", "DL2XYZ", "DL3MC", "DB0SEP", "DL4QB"])
    ssid = rnd.randint(0, 15)
    return base if ssid == 0 else f"{base}-{ssid}"


def hx(b):
    return b.hex() if b else "-"


def greeting_of(dec):
    raw = bytes(dec.preamble).split(b"\n", 1)[0]
    return raw.decode("ascii", "replace").strip()


def random_frame(rnd):
    src = ax25.parse_call(callsign(rnd))
    dst = ax25.parse_call(callsign(rnd))
    t = rnd.randint(0, 10)
    info = bytes(rnd.getrandbits(8) for _ in range(rnd.randint(0, 256)))
    digis = [ax25.parse_call(random.choice(DIGI_POOL)) for _ in range(rnd.randint(0, 3))]
    if t == 0:
        return ax25.ui(src, dst, info, ax25.PID_NO_L3, digis)
    if t == 1:
        return ax25.ui(src, dst, info, ax25.PID_IP if rnd.getrandbits(1) else ax25.PID_NO_L3, digis)
    if t == 2:
        return ax25.sabm(src, dst, bool(rnd.getrandbits(1)))
    if t == 3:
        return ax25.disc(src, dst, bool(rnd.getrandbits(1)))
    if t == 4:
        return ax25.ua(src, dst, bool(rnd.getrandbits(1)))
    if t == 5:
        return ax25.dm(src, dst, bool(rnd.getrandbits(1)))
    if t == 6:
        d = ax25.Address(dst.call, dst.ssid, False)
        s = ax25.Address(src.call, src.ssid, True)
        return ax25.Frame(dst=d, src=s,
                          control=ax25.CTRL_FRMR | (ax25.PF if rnd.getrandbits(1) else 0))
    if t == 7:
        return ax25.rr(src, dst, rnd.randint(0, 7), bool(rnd.getrandbits(1)), bool(rnd.getrandbits(1)))
    if t == 8:
        return ax25.rnr(src, dst, rnd.randint(0, 7), bool(rnd.getrandbits(1)), bool(rnd.getrandbits(1)))
    if t == 9:
        return ax25.rej(src, dst, rnd.randint(0, 7), bool(rnd.getrandbits(1)), bool(rnd.getrandbits(1)))
    return ax25.iframe(src, dst, rnd.randint(0, 7), rnd.randint(0, 7), info,
                       ax25.PID_NO_L3, bool(rnd.getrandbits(1)))


def addr_spec(a):
    return f"{a.call}:{a.ssid}:{1 if a.c_bit else 0}"


def write_frame_records(out, frame):
    enc = frame.to_bytes().hex()
    desc = frame.describe()
    pid = "-" if frame.pid is None else f"{frame.pid:02X}"
    info = "-" if not frame.info else frame.info.hex()
    digis = "-" if not frame.digis else ",".join(addr_spec(d) for d in frame.digis)
    out.append("\t".join([
        "F", frame.dst.call, str(frame.dst.ssid), "1" if frame.dst.c_bit else "0",
        frame.src.call, str(frame.src.ssid), "1" if frame.src.c_bit else "0",
        str(frame.control), pid, info, digis, enc, desc,
    ]))
    out.append(f"D\t{enc}\t{desc}")


def main():
    out = []
    rnd = random.Random(12345)
    for _ in range(250):
        write_frame_records(out, random_frame(rnd))

    def fa(name, args, frame):
        out.append("\t".join(["FA", name] + args + [frame.to_bytes().hex(), frame.describe()]))

    s1 = ax25.parse_call("DL1ABC"); d1 = ax25.parse_call("DL2XYZ")
    s2 = ax25.parse_call("DL3MC-4"); d2 = ax25.parse_call("DB0SEP")
    for poll in (False, True):
        fa("sabm", ["DL1ABC", "DL2XYZ", "1" if poll else "0"], ax25.sabm(s1, d1, poll))
        fa("disc", ["DL1ABC", "DL2XYZ", "1" if poll else "0"], ax25.disc(s1, d1, poll))
    for fin in (False, True):
        fa("ua", ["DL1ABC", "DL2XYZ", "1" if fin else "0"], ax25.ua(s1, d1, fin))
        fa("dm", ["DL1ABC", "DL2XYZ", "1" if fin else "0"], ax25.dm(s1, d1, fin))
    for nr in range(8):
        fa("rr", ["DL1ABC", "DL2XYZ", str(nr), "0", "1"], ax25.rr(s1, d1, nr, False, True))
        fa("rnr", ["DL1ABC", "DL2XYZ", str(nr), "1", "1"], ax25.rnr(s1, d1, nr, True, True))
        fa("rej", ["DL1ABC", "DL2XYZ", str(nr), "0", "0"], ax25.rej(s1, d1, nr, False, False))
    for ns in range(8):
        fa("iframe", ["DL1ABC", "DL2XYZ", str(ns), "5", "616263", "240", "0"],
           ax25.iframe(s1, d1, ns, 5, b"abc", ax25.PID_NO_L3, False))
    fa("ui", ["DL1ABC", "DL2XYZ", "68656c6c6f", "240", "DL3MC,DB0SEP"],
       ax25.ui(s1, d1, b"hello", ax25.PID_NO_L3, [ax25.parse_call("DL3MC"), ax25.parse_call("DB0SEP")]))
    fa("ui", ["DL1ABC", "DL2XYZ", "-", "204", "-"], ax25.ui(s1, d1, b"", ax25.PID_IP, None))
    fa("ui", ["DL3MC-4", "DB0SEP", "-", "240", "-"], ax25.ui(s2, d2, b"", ax25.PID_NO_L3, None))

    kiss_payloads = [
        b"", b"\xc0", b"\xdb", b"\xc0\xdb\x00",
        bytes(rnd.getrandbits(8) for _ in range(32)),
        bytes(rnd.getrandbits(8) for _ in range(200)),
    ]
    for p in kiss_payloads:
        for port in range(4):
            for cmd in range(4):
                out.append(f"K\t{port}\t{cmd}\t{hx(p)}\t{encode_kiss(p, port=port, command=cmd).hex()}")

    for _ in range(60):
        parts = [bytes(rnd.getrandbits(8) for _ in range(rnd.randint(0, 19)))
                 for _ in range(1 + rnd.randint(0, 5))]
        preamble = b"GNOS-HAMNET DL4QB 0.47.37 nonce=0123456789abcdef\r\n"
        stream = preamble + b"".join(encode_kiss(part, port=rnd.randint(0, 3), command=0) for part in parts)
        dec = KissDecoder()
        frames = []
        for b in stream:
            frames.extend(dec.feed(bytes([b])))
        greeting = greeting_of(dec)
        framestr = "-" if not frames else ",".join(f"{p}:{c}:{hx(pay)}" for (p, c, pay) in frames)
        out.append(f"KD\t{stream.hex()}\t{greeting if greeting else '-'}\t{framestr}")

    for s in ("", "secret123", "key", "abc"):
        for n in ("", "0123456789abcdef", "deadbeef"):
            for c in ("DL1ABC", "DL2XYZ-3", "dl3mc"):
                out.append(f"H\t{s if s else '-'}\t{n if n else '-'}\t{c}\t{hamnet.auth_code(s, n, c)}")

    out.append("HN\tGNOS-HAMNET DL4QB 0.47.37 nonce=0123456789abcdef\t0123456789abcdef")
    out.append("HN\tGNOS-HAMNET DL4QB 0.47.37\t-")
    out.append("HN\t-\t-")
    out.append("HN\tnonce=deadbeef more\tdeadbeef")
    out.append(f"HI\tDL1ABC\t0.47.37\t-\t{hamnet.id_frame('DL1ABC', '0.47.37').hex()}")
    out.append(f"HI\tDL2XYZ\t0.47.37\tabcdef0123456789abcdef0123456789\t"
               f"{hamnet.id_frame('DL2XYZ', '0.47.37', 'abcdef0123456789abcdef0123456789').hex()}")
    out.append(f"HI\tDL1ABC\t-\t-\t{hamnet.id_frame('DL1ABC').hex()}")

    for nonce in range(bccheck.NONCES):
        out.append(f"B\tDL1ABC\tHallo Welt\t{nonce}\t{bccheck.sign('DL1ABC', 'Hallo Welt', nonce)}")
    out.append(f"B\tDL2XYZ\t-\t0\t{bccheck.sign('DL2XYZ', '', 0)}")
    signed_ok = bccheck.sign("DL1ABC", "Rundruf", 2)
    out.append(f"BC\tDL1ABC\t{signed_ok}\tok\tRundruf")
    out.append("BC\tDL1ABC\tRundruf ~0000\tbad\tRundruf")
    out.append("BC\tDL1ABC\tRundruf ohne\tnone\tRundruf ohne")

    sys.stdout.write("\n".join(out) + "\n")


main()
PYEOF

# ---------------------------------------------------------------------------
# Python: Verifikator (Kotlin -> Python)
# ---------------------------------------------------------------------------
cat > "$TDIR/verify.py" <<'PYEOF'
import sys
sys.stdin.reconfigure(encoding="utf-8")

from gnos_ng import ax25
from gnos_ng import hamnet
from gnos_ng import bccheck
from gnos_ng.kiss import encode_kiss, KissDecoder


def hx(s):
    return b"" if s == "-" else bytes.fromhex(s)


def st(s):
    return "" if s == "-" else s


def parse_addr(spec):
    c, ss, cb = spec.split(":")
    return ax25.Address(c, int(ss), cb == "1")


def greeting_of(dec):
    raw = bytes(dec.preamble).split(b"\n", 1)[0]
    return raw.decode("ascii", "replace").strip()


fails = 0
checks = 0


def check(cond, msg):
    global fails, checks
    checks += 1
    if not cond:
        fails += 1
        print("FAIL:", msg)


def verify(path):
    for idx, raw in enumerate(open(path, encoding="utf-8")):
        line = raw.rstrip("\n").rstrip("\r")
        if not line or line.startswith("#"):
            continue
        f = line.split("\t")
        try:
            t = f[0]
            if t == "F":
                dst = ax25.Address(f[1], int(f[2]), f[3] == "1")
                src = ax25.Address(f[4], int(f[5]), f[6] == "1")
                frame = ax25.Frame(dst=dst, src=src, control=int(f[7]),
                                   pid=None if f[8] == "-" else int(f[8], 16),
                                   info=hx(f[9]),
                                   digis=[] if f[10] == "-" else [parse_addr(x) for x in f[10].split(",")])
                check(frame.to_bytes().hex() == f[11], f"F[{idx}] encode")
                check(frame.describe() == f[12], f"F[{idx}] describe")
            elif t == "D":
                frame = ax25.Frame.from_bytes(bytes.fromhex(f[1]))
                check(frame.describe() == f[2], f"D[{idx}] describe")
                check(frame.to_bytes().hex() == f[1], f"D[{idx}] re-encode")
            elif t == "K":
                check(encode_kiss(hx(f[3]), port=int(f[1]), command=int(f[2])).hex() == f[4], f"K[{idx}]")
            elif t == "KD":
                dec = KissDecoder()
                frames = []
                for b in bytes.fromhex(f[1]):
                    frames.extend(dec.feed(bytes([b])))
                check(greeting_of(dec) == st(f[2]), f"KD[{idx}] greeting")
                exp = [] if f[3] == "-" else f[3].split(",")
                check(len(frames) == len(exp), f"KD[{idx}] count")
                for i, e in enumerate(exp):
                    p, c, pay = e.split(":")
                    check(frames[i][0] == int(p) and frames[i][1] == int(c)
                          and frames[i][2] == hx(pay), f"KD[{idx}] frame {i}")
                dec2 = KissDecoder()
                frames2 = dec2.feed(bytes.fromhex(f[1]))
                check(frames2 == frames, f"KD[{idx}] whole feed equal")
            elif t == "H":
                check(hamnet.auth_code(st(f[1]), st(f[2]), st(f[3])) == f[4], f"H[{idx}]")
            elif t == "HN":
                check(hamnet.parse_nonce(f[1]) == st(f[2]), f"HN[{idx}]")
            elif t == "HI":
                check(hamnet.id_frame(f[1], st(f[2]), st(f[3])).hex() == f[4], f"HI[{idx}]")
            elif t == "B":
                check(bccheck.sign(f[1], st(f[2]), int(f[3])) == f[4], f"B[{idx}]")
            elif t == "BC":
                res, text = bccheck.check(f[1], st(f[2]))
                check(res == f[3], f"BC[{idx}] result")
                check(text == st(f[4]), f"BC[{idx}] text")
            elif t == "FA":
                name = f[1]
                src = ax25.parse_call(f[2])
                dst = ax25.parse_call(f[3])
                if name == "ui":
                    frame = ax25.ui(src, dst, hx(f[4]), int(f[5]),
                                    None if f[6] == "-" else [ax25.parse_call(x) for x in f[6].split(",")])
                elif name == "sabm":
                    frame = ax25.sabm(src, dst, f[4] == "1")
                elif name == "ua":
                    frame = ax25.ua(src, dst, f[4] == "1")
                elif name == "dm":
                    frame = ax25.dm(src, dst, f[4] == "1")
                elif name == "disc":
                    frame = ax25.disc(src, dst, f[4] == "1")
                elif name == "rr":
                    frame = ax25.rr(src, dst, int(f[4]), f[5] == "1", f[6] == "1")
                elif name == "rnr":
                    frame = ax25.rnr(src, dst, int(f[4]), f[5] == "1", f[6] == "1")
                elif name == "rej":
                    frame = ax25.rej(src, dst, int(f[4]), f[5] == "1", f[6] == "1")
                elif name == "iframe":
                    frame = ax25.iframe(src, dst, int(f[4]), int(f[5]), hx(f[6]), int(f[7]), f[8] == "1")
                else:
                    raise ValueError(name)
                check(frame.to_bytes().hex() == f[-2], f"FA[{idx}] {name} encode")
                check(frame.describe() == f[-1], f"FA[{idx}] {name} describe")
            else:
                check(False, f"Zeile {idx}: unbekannter Typ {t}")
        except Exception as e:  # noqa: BLE001
            check(False, f"Zeile {idx}: {type(e).__name__}: {e}")
    print(f"Python-Verifikation: {checks} Pruefungen, {fails} Fehler")
    return 1 if fails else 0


sys.exit(verify(sys.argv[1]))
PYEOF

# ---------------------------------------------------------------------------
# Python-Vektoren erzeugen (Python -> Kotlin)
# ---------------------------------------------------------------------------
echo "1/4 Python-Vektoren erzeugen ..."
PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$PYTHONPATH_EXPORT" python3 "$TDIR/gen.py" > "$TDIR/vectors.txt"

# ---------------------------------------------------------------------------
# Kotlin uebersetzen
# ---------------------------------------------------------------------------
echo "2/4 Kotlin uebersetzen ..."
"$KOTLINC" \
  "$SRC/Ax25.kt" "$SRC/Kiss.kt" "$SRC/Hamnet.kt" "$SRC/BcCheck.kt" \
  "$TEST/ProtocolTest.kt" \
  -include-runtime -d "$TDIR/test.jar"

# ---------------------------------------------------------------------------
# Kotlin-Tests: Python-Vektoren pruefen und eigene Vektoren erzeugen
# ---------------------------------------------------------------------------
echo "3/4 Kotlin prueft Python-Vektoren und erzeugt eigene ..."
java -cp "$TDIR/test.jar" de.gnos.mobile.protocol.ProtocolTestKt \
  "$TDIR/vectors.txt" "$TDIR/kotlin_vectors.txt"

# ---------------------------------------------------------------------------
# Python prueft die von Kotlin erzeugten Vektoren (Kotlin -> Python)
# ---------------------------------------------------------------------------
echo "4/4 Python prueft Kotlin-Vektoren ..."
PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$PYTHONPATH_EXPORT" python3 "$TDIR/verify.py" "$TDIR/kotlin_vectors.txt"

echo "OK: alle Kompatibilitaetstests bestanden."
