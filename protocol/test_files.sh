#!/usr/bin/env bash
# Interoperabilitaetstests der Dateiuebertragung und des Mail-Anhangs (Kotlin)
# gegen PC-gnos (gnos_ng/files.py und gnos_ng/mail_attachment.py).
#
# Prueft (beide Richtungen, bytegenau):
#   - safe_filename, parse_start_ex, ack_line / parse_ack_phase
#   - FileSender: FILE-/FDATA-/FEND-Zeilen gegen Python FileSender
#   - Mail-Anhang: pack/unpack gegen mail_attachment.py
#   - komplette Uebertragung: Python-Sender -> Kotlin-Empfaenger und
#     Kotlin-Sender -> Python-Empfaenger, inklusive FACK und Inhalt
#
# Keine Build-Artefakte im Arbeitsverzeichnis: alles landet in einem
# temporaeren Verzeichnis.  test_gnos.sh bleibt unveraendert.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/src/main/kotlin/de/gnos/mobile/protocol"
GNS="$SRC/gnos"
TEST="$HERE/src/test/kotlin/de/gnos/mobile/protocol/gnos"

KOTLINC="${KOTLINC:-$HOME/.cache/gnos-mobile-tools/kotlinc/bin/kotlinc}"
PYTHONPATH_EXPORT="${GNOS_SRC:-$HOME/gnos/gnos-ng}"
export LC_ALL=C

if [ ! -x "$KOTLINC" ]; then
  echo "FEHLER: kotlinc nicht gefunden unter $KOTLINC" >&2
  exit 2
fi

TDIR="$(mktemp -d "${TMPDIR:-/tmp}/gnos-files-test.XXXXXX")"
trap 'rm -rf "$TDIR"' EXIT

echo "Temporaeres Verzeichnis: $TDIR"

# ---------------------------------------------------------------------------
# Kotlin uebersetzen
# ---------------------------------------------------------------------------
echo "1/3 Kotlin uebersetzen ..."
"$KOTLINC" \
  "$GNS/Mail.kt" "$GNS/MailResume.kt" "$GNS/FileTransfer.kt" "$GNS/MailAttachment.kt" \
  "$TEST/FilesTest.kt" \
  -include-runtime -d "$TDIR/test.jar"

# ---------------------------------------------------------------------------
# Kotlin-Selbsttests
# ---------------------------------------------------------------------------
echo "2/3 Kotlin-Selbsttests ..."
java -cp "$TDIR/test.jar" de.gnos.mobile.protocol.gnos.FilesTestKt

# ---------------------------------------------------------------------------
# Python-Interoperabilitaet
# ---------------------------------------------------------------------------
echo "3/3 Python-Interoperabilitaet ..."
cat > "$TDIR/driver.py" <<'PYEOF'
import base64
import hashlib
import os
import random
import subprocess
import sys
import types

sys.stdout.reconfigure(encoding="utf-8")

from gnos_ng.files import (
    FileReceiver as PyFileReceiver,
    FileSender as PyFileSender,
    ack_line,
    parse_ack_phase,
    safe_filename,
)
from gnos_ng import mail_attachment

JAR = sys.argv[1]
MAIN = "de.gnos.mobile.protocol.gnos.FilesTestKt"
TDIR = sys.argv[2]

fails = 0
checks = 0


def check(cond, msg):
    global fails, checks
    checks += 1
    if not cond:
        fails += 1
        print("FAIL:", msg)


def b64u(b):
    return base64.urlsafe_b64encode(b).decode("ascii").rstrip("=")


def b64ud(s):
    pad = "=" * ((4 - len(s) % 4) % 4)
    return base64.urlsafe_b64decode((s + pad).encode("ascii"))


def dec(s):
    return b64ud(s).decode("utf-8", "replace")


def decb(s):
    return b64ud(s)


def std_b64(data):
    return base64.b64encode(data).decode("ascii")


# ---------------------------------------------------------------------------
# Vektordatei erzeugen und Kotlin-Ausgabe verifizieren
# ---------------------------------------------------------------------------
records = []


def add(rec):
    records.append("\t".join(rec))


# safe_filename
for name in ["hello.txt", "a/b/c.txt", "a\\b\\c.txt", "../evil.txt", "CON",
             "COM1", "nul.txt", ".", "..", "", "  x.txt  ", "umlaut_äöü.bin",
             "a:b.txt", "a?b.txt", "pipe|name", "nul\u0000byte", ".hidden",
             "CON ", "trailing.dot."]:
    add(["SF", b64u(name.encode("utf-8"))])

# parse_start_ex (gueltig und kaputt)
sha64 = "a" * 64
add(["PS", b64u(("abcdef12 100 " + sha64 + " " + b64u(b"d.bin")).encode())])
add(["PS", b64u(("abcdef12 100 " + sha64 + " " + b64u("grüße.bin".encode()) +
                 " zlib:80").encode())])
add(["PS", b64u(b"")])
add(["PS", b64u(b"xyz 100 aaaa bbbb")])
add(["PS", b64u(("abcdef12 -1 " + sha64 + " " + b64u(b"d")).encode())])
add(["PS", b64u(("abcdef12 100 " + sha64 + " " + b64u(b"d") + " gzip:9").encode())])
add(["PS", b64u(("abcdef12 100 " + sha64 + " " + b64u(b"d") + " zlib:-1").encode())])

# ack_line / parse_ack_phase
add(["AL", "ab12", "1", b64u(b"name (5 bytes)"), "START"])
add(["AL", "ab12", "1", b64u(b""), "START"])
add(["AL", "ab12", "1", b64u(b"rx/x.txt"), "END"])
add(["AL", "ab12", "0", b64u("zu groß".encode()), "-"])
add(["AL", "ab12", "0", b64u(b"x"), "END"])
add(["AP", b64u(("ab12 OK " + b64u(b"name (5 bytes)") + " START").encode())])
add(["AP", b64u(("ab12 ERR " + b64u("kaputt".encode())).encode())])
add(["AP", b64u(b"ab12 OK abcde")])
add(["AP", b64u(b"ab12")])
add(["AP", b64u(b"")])

# Mail-Anhang pack/unpack
att1 = "Hallo äöü!".encode("utf-8")
add(["MA", b64u(b"Betreff\nZeile eins\n"), b64u("test ä.txt".encode()), b64u(att1)])
add(["MA", b64u(b""), b64u(b"leer.bin"), b64u(b"")])
big = bytes(range(256)) * 100
add(["MA", b64u(b"Body"), b64u(b"gross.bin"), b64u(big)])
add(["MU", b64u(("Text\n\n" + mail_attachment.pack("", {"name": "a.txt", "data": std_b64(att1)})).encode("utf-8"))])
add(["MU", b64u(b"nur Text ohne Anhang")])
add(["MU", b64u(b"Text\n\nGNOS-ATTACHMENT/1 {\"name\":\"x\"}\n!!NICHTB85!!\nGNOS-ATTACHMENT-END")])

in_path = os.path.join(TDIR, "interop_in.txt")
out_path = os.path.join(TDIR, "interop_out.txt")
with open(in_path, "w", encoding="utf-8") as fh:
    fh.write("\n".join(records) + "\n")

subprocess.run(["java", "-cp", JAR, MAIN, "interop", in_path, out_path], check=True)

sf_idx = 0
ps_idx = 0
al_idx = 0
ap_idx = 0
ma_idx = 0
mu_idx = 0

sf_cases = ["hello.txt", "a/b/c.txt", "a\\b\\c.txt", "../evil.txt", "CON",
            "COM1", "nul.txt", ".", "..", "", "  x.txt  ", "umlaut_äöü.bin",
            "a:b.txt", "a?b.txt", "pipe|name", "nul\u0000byte", ".hidden",
            "CON ", "trailing.dot."]
ps_cases = [
    ("abcdef12 100 " + sha64 + " " + b64u(b"d.bin")),
    ("abcdef12 100 " + sha64 + " " + b64u("grüße.bin".encode()) + " zlib:80"),
    "",
    "xyz 100 aaaa bbbb",
    ("abcdef12 -1 " + sha64 + " " + b64u(b"d")),
    ("abcdef12 100 " + sha64 + " " + b64u(b"d") + " gzip:9"),
    ("abcdef12 100 " + sha64 + " " + b64u(b"d") + " zlib:-1"),
]
al_cases = [("ab12", True, "name (5 bytes)", "START"),
            ("ab12", True, "", "START"),
            ("ab12", True, "rx/x.txt", "END"),
            ("ab12", False, "zu groß", None),
            ("ab12", False, "x", "END")]
ap_cases = [
    ("ab12 OK " + b64u(b"name (5 bytes)") + " START"),
    ("ab12 ERR " + b64u("kaputt".encode())),
    "ab12 OK abcde",
    "ab12",
    "",
]
ma_cases = [(b"Betreff\nZeile eins\n", "test ä.txt", att1),
            (b"", "leer.bin", b""),
            (b"Body", "gross.bin", big)]
mu_cases = [
    "Text\n\n" + mail_attachment.pack("", {"name": "a.txt", "data": std_b64(att1)}),
    "nur Text ohne Anhang",
    "Text\n\nGNOS-ATTACHMENT/1 {\"name\":\"x\"}\n!!NICHTB85!!\nGNOS-ATTACHMENT-END",
]

lines = open(out_path, encoding="utf-8").read().split("\n")
for idx, raw in enumerate(lines):
    if not raw:
        continue
    f = raw.split("\t")
    try:
        if f[0] == "SF":
            name = sf_cases[sf_idx]
            sf_idx += 1
            check(dec(f[1]) == safe_filename(name), "SF[%d] safe_filename" % idx)
        elif f[0] == "PS":
            arg = ps_cases[ps_idx]
            ps_idx += 1
            exp = PyFileReceiver.parse_start_ex(arg)
            if exp is None:
                check(f[1] == "DROP", "PS[%d] verworfen" % idx)
            else:
                tid, size, sha, name, wire = exp
                check(f[1] == tid, "PS[%d] tid" % idx)
                check(f[2] == str(size), "PS[%d] size" % idx)
                check(f[3] == sha, "PS[%d] sha" % idx)
                check(dec(f[4]) == name, "PS[%d] name" % idx)
                check(f[5] == str(wire), "PS[%d] wire" % idx)
        elif f[0] == "AL":
            tid, ok, msg, phase = al_cases[al_idx]
            al_idx += 1
            check(dec(f[1]) == ack_line(tid, ok, msg, phase), "AL[%d] ack_line" % idx)
        elif f[0] == "AP":
            arg = ap_cases[ap_idx]
            ap_idx += 1
            exp = parse_ack_phase(arg)
            if exp is None:
                check(f[1] == "DROP", "AP[%d] verworfen" % idx)
            else:
                tid, ok, msg, phase = exp
                check(f[1] == tid, "AP[%d] tid" % idx)
                check(f[2] == ("1" if ok else "0"), "AP[%d] ok" % idx)
                check(dec(f[3]) == msg, "AP[%d] msg" % idx)
                check(f[4] == (phase or "-"), "AP[%d] phase" % idx)
        elif f[0] == "MA":
            body, name, data = ma_cases[ma_idx]
            ma_idx += 1
            exp = mail_attachment.pack(body.decode("utf-8"),
                                       {"name": name, "data": std_b64(data)})
            check(dec(f[1]) == exp, "MA[%d] pack" % idx)
        elif f[0] == "MU":
            body = mu_cases[mu_idx]
            mu_idx += 1
            text, att = mail_attachment.unpack(body)
            check(dec(f[1]) == text, "MU[%d] text" % idx)
            if att is None:
                check(f[2] == "-", "MU[%d] kein Anhang" % idx)
            else:
                check(dec(f[2]) == att["name"], "MU[%d] name" % idx)
                check(f[3] == str(att["size"]), "MU[%d] size" % idx)
                check(decb(f[4]) == att["data"], "MU[%d] data" % idx)
        elif f[0] == "ERR":
            check(False, "Interop-Fehler bei %d: %s" % (idx, f[1]))
        else:
            check(False, "unbekannte Ausgabe %s" % f[0])
    except Exception as e:
        check(False, "Ausnahme bei %d: %s" % (idx, e))


# ---------------------------------------------------------------------------
# Komplette Uebertragung (beide Richtungen)
# ---------------------------------------------------------------------------
def py_frames(path, chunk_size, compress, tid):
    fs = PyFileSender(path=path, chunk_size=chunk_size, compress=compress,
                      transfer_id=tid)
    fs.prepare()
    frames = [fs.start_line()]
    frames += [line for _seq, line in fs.iter_chunks()]
    frames.append(fs.end_line())
    return frames


def replay(frames, receive_dir):
    """FACK-Zeilen wie app.py on_file_start/on_file_data/on_file_end."""
    fr = PyFileReceiver(receive_dir, max_size=1024 * 1024)
    facks = []

    def send(line):
        facks.append(line.rstrip("\r\n"))

    for line in frames:
        if not line.startswith("GNOS/1 "):
            continue
        rest = line[7:]
        cmd, _, arg = rest.partition(" ")
        cmd = cmd.upper()
        if cmd == "FILE":
            parsed = PyFileReceiver.parse_start(arg)
            if not parsed:
                continue
            tid, _size, _sha, _name = parsed
            ok, message = fr.start(arg)
            send(ack_line(tid, ok, message, "START"))
        elif cmd == "FDATA":
            tid = arg.split()[0] if arg.split() else ""
            if fr.is_aborted(tid):
                continue
            ok, message = fr.data(arg)
            if not ok:
                fr.abort(tid)
                send(ack_line(tid, False, message))
        elif cmd == "FEND":
            tid = arg.strip()
            ok, message = fr.finish(tid)
            send(ack_line(tid, ok, message, "END"))
    return facks


rnd = random.Random(42)
cases = [
    ("grüße.bin", ("Hallo Datei mit Umlauten äöüß und etwas Länge.\n" * 40).encode(), 200, True),
    ("zufall.bin", rnd.randbytes(5000), 96, True),
    ("roh.txt", "Unkomprimiert mit Umlauten äöüß.\n".encode() * 30, 200, False),
    ("klein.bin", b"winzig", 512, True),
    ("gross.bin", rnd.randbytes(100000), 200, True),
]

for n, (name, data, chunk, compress) in enumerate(cases):
    tid = "%08x" % (0xC0FFEE00 + n)
    case_dir = os.path.join(TDIR, "case%d" % n)
    rx_dir = os.path.join(case_dir, "rx")
    os.makedirs(rx_dir, exist_ok=True)

    # Python-Sender erzeugt Frames
    fpath = os.path.join(case_dir, name)
    with open(fpath, "wb") as fh:
        fh.write(data)
    py = py_frames(fpath, chunk, compress, tid)

    # Kotlin-Sender erzeugt Frames aus denselben Daten
    req = os.path.join(case_dir, "req.txt")
    kot_frames_path = os.path.join(case_dir, "kot_frames.txt")
    with open(req, "w", encoding="utf-8") as fh:
        fh.write("\t".join([tid, b64u(name.encode()), b64u(data),
                            str(chunk), "1" if compress else "0"]) + "\n")
    subprocess.run(["java", "-cp", JAR, MAIN, "send", req, kot_frames_path], check=True)
    kot = [dec(x) for x in open(kot_frames_path, encoding="utf-8").read().strip().split("\t")]

    check(kot == py, "TRANSFER[%d] Frames bytegenau" % n)

    # Kotlin-Empfaenger
    frames_in = os.path.join(case_dir, "frames_in.txt")
    with open(frames_in, "w", encoding="utf-8") as fh:
        fh.write("\n".join(b64u(f.encode()) for f in py) + "\n")
    kot_out = os.path.join(case_dir, "kot_out.txt")
    subprocess.run(["java", "-cp", JAR, MAIN, "receive", frames_in, kot_out,
                    rx_dir], check=True)
    kot_lines = open(kot_out, encoding="utf-8").read().split("\n")
    kot_facks = [dec(x[2:]) for x in kot_lines if x.startswith("F\t")]
    kot_res = [x for x in kot_lines if x.startswith("R\t")]
    py_facks = replay(py, rx_dir)

    check(kot_facks == py_facks, "TRANSFER[%d] FACK bytegenau" % n)
    check(len(kot_res) == 1, "TRANSFER[%d] Ergebnis vorhanden" % n)
    f = kot_res[0].split("\t")
    check(f[0] == "R", "TRANSFER[%d] Ergebnis-Typ" % n)
    check(dec(f[1]) == safe_filename(name), "TRANSFER[%d] Name" % n)
    check(f[2] == str(len(data)), "TRANSFER[%d] Groesse" % n)
    check(f[3] == hashlib.sha256(data).hexdigest(), "TRANSFER[%d] sha256" % n)
    check(decb(f[4]) == data, "TRANSFER[%d] Inhalt" % n)

print("Python-Interoperabilitaet: %d Pruefungen, %d Fehler" % (checks, fails))
sys.exit(1 if fails else 0)
PYEOF

PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$PYTHONPATH_EXPORT" python3 "$TDIR/driver.py" "$TDIR/test.jar" "$TDIR"

echo "OK: alle Datei-/Anhang-Protokolltests bestanden."
