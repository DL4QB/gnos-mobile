#!/usr/bin/env bash
# Interoperabilitaetstests der GNOS-Anwendungsschicht (Kotlin) gegen PC-gnos.
#
# Prueft:
#   - Broadcast gegen gnos_ng/bccheck.py (beide Richtungen)
#   - Mail-Umschlag von Kotlin gegen gnos_ng/app.py _build_mail_envelope /
#     _parse_mail_envelope (identische Logik) sowie MAIL/MAILB/MAILEND-Reassembly
#   - SmtpClient aus gnos_ng/smtp.py gegen MailReceiver (Kotlin) ueber Pipes
#   - eingebaute Kotlin-Selbsttests (Umlaute, Punktzeilen, 20 KB, kaputte Eingaben)
#
# Keine Build-Artefakte im Arbeitsverzeichnis: alles landet in einem
# temporaeren Verzeichnis.  protocol/test.sh bleibt unveraendert.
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

TDIR="$(mktemp -d "${TMPDIR:-/tmp}/gnos-gnos-test.XXXXXX")"
trap 'rm -rf "$TDIR"' EXIT

echo "Temporaeres Verzeichnis: $TDIR"

# ---------------------------------------------------------------------------
# Kotlin uebersetzen
# ---------------------------------------------------------------------------
echo "1/4 Kotlin uebersetzen ..."
"$KOTLINC" \
  "$SRC/Ax25.kt" "$SRC/BcCheck.kt" \
  "$GNS/Mail.kt" "$GNS/ChatSession.kt" "$GNS/Broadcast.kt" \
  "$GNS/Bcsync.kt" "$GNS/Convers.kt" "$GNS/MiniJson.kt" "$GNS/Imgsync.kt" \
  "$GNS/MailSender.kt" "$GNS/MailReceiver.kt" "$GNS/MailQuery.kt" \
  "$GNS/MercuryMailReceiver.kt" "$GNS/MailResume.kt" \
  "$TEST/GnosTest.kt" \
  -include-runtime -d "$TDIR/test.jar"

# ---------------------------------------------------------------------------
# Kotlin-Selbsttests
# ---------------------------------------------------------------------------
echo "2/4 Kotlin-Selbsttests ..."
java -cp "$TDIR/test.jar" de.gnos.mobile.protocol.gnos.GnosTestKt

# ---------------------------------------------------------------------------
# Python-Treiber: Broadcast, Mail-Umschlag, MailQuery und SMTP
# ---------------------------------------------------------------------------
echo "3/4 Python-Interoperabilitaet ..."
cat > "$TDIR/driver.py" <<'PYEOF'
import base64
import hashlib
import os
import random
import sqlite3
import subprocess
import sys
import threading
import time
import types
import zlib

sys.stdout.reconfigure(encoding="utf-8")

from gnos_ng import bccheck
from gnos_ng import bcsync as bcsyncmod
from gnos_ng import convers as conversmod
from gnos_ng.mailbox_box import sync as boxsync
from gnos_ng.app import GnosApp
from gnos_ng.mail_transfer import MailTransferCache
from gnos_ng.smtp import SmtpClient

JAR = sys.argv[1]
MAIN = "de.gnos.mobile.protocol.gnos.GnosTestKt"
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


def b64u_d(s):
    return b64ud(s)


def broadcast_info(call, text, prio):
    msg = text.strip()
    p = prio
    if msg[:7].lower() == "[prio] ":
        p = True
        msg = msg[7:].lstrip()
    wire = bccheck.sign(call, "[PRIO] " + msg if p else msg)
    return "GNOS/1 BROADCAST %s %s" % (call, wire)


def broadcast_parse(line, fallback):
    t = line.strip()
    if not t.startswith("GNOS/1 BROADCAST"):
        return None
    rest = t[16:].strip()
    sp = rest.find(" ")
    call = rest if sp < 0 else rest[:sp]
    rawmsg = "" if sp < 0 else rest[sp + 1:]
    if not call:
        call = fallback
    call = call.upper()
    res, msg = bccheck.check(call, rawmsg)
    if res == "bad":
        return None
    prio = msg[:7].lower() == "[prio] "
    clean = msg[7:].lstrip() if prio else msg
    if not clean:
        return None
    return (call, clean, prio, res)


def reassemble(frames):
    single = None
    parts = {}
    for fr in frames:
        fr = fr.rstrip("\r\n")
        if fr.startswith("GNOS/1 MAIL "):
            single = b64ud(fr[len("GNOS/1 MAIL "):])
        elif fr.startswith("GNOS/1 MAILB "):
            tok = fr.split()
            parts[int(tok[3])] = b64ud(tok[5])
        elif fr.startswith("GNOS/1 MAILEND "):
            pass
    if single is not None:
        return single
    return b"".join(parts[k] for k in sorted(parts))


def resume_respond(peer, maillines):
    """Empfaengerseite der Mercury-Fortsetzung (wie gnos_ng/app.py on_mail_resume)
    gegen die echte MailTransferCache; liefert (Antworten, entschluesselter Text)."""
    conn = sqlite3.connect(":memory:")
    cache = MailTransferCache(conn, threading.Lock())
    replies = []
    mail = None
    digest = ""
    for line in maillines:
        if not line.startswith("GNOS/1 MAILX "):
            continue
        parts = line[len("GNOS/1 MAILX "):].split()
        try:
            if len(parts) == 4 and parts[0] == "BEGIN":
                digest = parts[1]
                offset = cache.begin("gnos:" + peer, digest, int(parts[2]), parts[3], 65536)
                replies.append("354 RESUME %s %d" % (digest, offset))
            elif len(parts) == 4 and parts[0] == "BLOCK" and parts[1] == digest:
                offset = cache.append("gnos:" + peer, parts[1], int(parts[2]), parts[3])
                replies.append("250 BLOCK %s %d" % (parts[1], offset))
            elif len(parts) == 2 and parts[0] == "END" and parts[1] == digest:
                mail = cache.finish("gnos:" + peer, parts[1], 65536).decode("utf-8", "replace")
                cache.completed("gnos:" + peer, parts[1])
            else:
                replies.append("451 invalid mail resume command")
        except Exception as exc:  # noqa: BLE001
            replies.append("451 %s" % exc)
    return replies, mail


# --- Interop-Vektoren erzeugen --------------------------------------------
records = []

bc_cases = [
    ("DL1ABC", "Hallo Rundruf mit Umlauten äöüß", False),
    ("DL1ABC", "Wichtiger Hinweis", True),
    ("DL2XYZ", "", False),
    ("DL1ABC", "[prio] Praefix im Text", False),
    ("DL1ABC", "Zeile mit . Punkt am Anfang", False),
]
for call, text, prio in bc_cases:
    records.append("BI\t%s\t%s\t%d" % (call, b64u(text.encode()), 1 if prio else 0))

# Empfang: gueltig, mit [prio], falsche Ziffer, ohne Ziffer, kein Broadcast, leer
bp_lines = []
for call, text, prio in bc_cases:
    bp_lines.append(broadcast_info(call, text, prio))
bp_lines.append("GNOS/1 BROADCAST DL1ABC Kaputt ~0000")
bp_lines.append("GNOS/1 BROADCAST DL1ABC Ohne Ziffer")
bp_lines.append("GNOS/1 CHAT das ist kein Rundruf")
for ln in bp_lines:
    records.append("BP\t%s\t%s" % (b64u(b"DL1ABC"), b64u(ln.encode())))

# Mail-Umschlag: klein mit Umlauten/Punktzeilen, 20 KB, leerer Body, mit Path
env_cases = []
env_cases.append(("DL1ABC", "DL2XYZ", "Grüße aus München", "Zeile eins\n.punkt\n..doppelp", "m1", "", 0))
big_body = "".join("Zeile %d mit Umlauten äöüß und einem Punkt .\n" % i for i in range(400))
while len(big_body.encode()) < 20000:
    big_body += "Fuelltext äöüß.\n"
env_cases.append(("DL1ABC", "DL2XYZ", "Groß", big_body, "m2", "", 1234567890))
env_cases.append(("DL2XYZ", "DL1ABC", "Leer", "", "m3", "", 0))
env_cases.append(("DL1ABC", "DL2XYZ", "Mit Path", "Hallo", "m4", "DL1ABC,DB0SEP", 0))
for frm, to, subj, body, mid, path, created in env_cases:
    records.append("ENV\t%s\t%s\t%s\t%s\t%s\t%s\t%d" % (
        frm, to, b64u(subj.encode()), mid, b64u(body.encode()), b64u(path.encode()), created))

# MailQuery
mq_lines = ["GNOS/1 MAILQA 3", "GNOS/1 MAILQA 0", "GNOS/1 MAILQA kaputt", "GNOS/1 CHAT hi"]
for ln in mq_lines:
    records.append("MQ\t%s" % b64u(ln.encode()))

# Mail-Fortsetzung Senden: Kotlin MAILX gegen Python MailTransferCache
for frm, to, subj, body, mid, path, created in env_cases:
    records.append("RSND\t%s\t%s\t%s\t%s\t%s\t%s\t%d" % (
        frm, to, b64u(subj.encode()), mid, b64u(body.encode()), b64u(path.encode()), created))

# --- Rundruf-Abgleich (BCSYNC) und Convers ---------------------------------
bcp_cases = []
now_t = 1_700_000_000.0
since_t = now_t - 86400.0
bcsync_items = [
    {"ts": now_t - 3600.0, "call": "DL1ABC", "text": "Hallo Rundruf äöü",
     "rep": False, "prio": True, "uv": False},
    {"ts": now_t - 1800.0, "call": "DL2XYZ-3", "text": "Zeile \"Zitat\" und \\ slash",
     "rep": True, "prio": False, "uv": True},
    {"ts": now_t - 100.0, "call": "DL3AAA", "text": "x" * 400, "rep": False,
     "prio": False, "uv": False},
    {"ts": since_t - 100000.0, "call": "DL1ABC", "text": "zu alt",
     "rep": False, "prio": False, "uv": False},
    {"ts": now_t, "call": "1234", "text": "ungueltiges Rufzeichen",
     "rep": False, "prio": False, "uv": False},
]
bcs_parts = bcsyncmod.encode_parts(bcsync_items)
bcs_lines = ["PART %d %d %s" % (i, len(bcs_parts), part)
             for i, part in enumerate(bcs_parts, 1)]
bcs_lines.append("END %d %d" % (len(bcs_parts), len(bcsync_items)))
bcp_cases.append((since_t, now_t, bcsync_items))
records.append("BCP\t%.3f\t%.3f\t%s" % (
    since_t, now_t, "\t".join(b64u(l.encode("ascii")) for l in bcs_lines)))

cvp_cases = [
    "MSG #gnos DL1ABC Hallo Welt",
    "INVITE 12-1 #gnos DL1ABC Thema mit Leerzeichen",
    "DECLINE 12-1 busy",
    "JOIN #gnos DL1ABC-1",
    "ACTION #gnos DL1ABC winkt",
    "PRIV #gnos DL1ABC DL2XYZ leise",
    "TOPIC #gnos Runde am Abend",
    "LEAVE #gnos DL1ABC",
    "WHO #gnos",
    "NAMES #gnos DL1ABC,DL2XYZ",
    "unbekannt ohne teile",
]
for arg in cvp_cases:
    records.append("CVP\t%s" % b64u(arg.encode("utf-8")))
records.append("CVP\t%s" % b64u(b"   "))

cvb_cases = [
    ("invite", ["12-1", "#gnos", "DL1ABC", "Thema"],
     conversmod.invite_line("12-1", "#gnos", "DL1ABC", "Thema")),
    ("invite", ["12-1", "#gnos", "DL1ABC"], conversmod.invite_line("12-1", "#gnos", "DL1ABC")),
    ("accept", ["12-1", "#gnos", "DL1ABC"], conversmod.accept_line("12-1", "#gnos", "DL1ABC")),
    ("decline", ["12-1", "busy"], conversmod.decline_line("12-1", "busy")),
    ("join", ["#gnos", "DL1ABC-1"], conversmod.join_line("#gnos", "DL1ABC-1")),
    ("msg", ["#gnos", "DL1ABC", "Hallo\nWelt"], conversmod.msg_line("#gnos", "DL1ABC", "Hallo\nWelt")),
    ("action", ["#gnos", "DL1ABC", "winkt"], conversmod.action_line("#gnos", "DL1ABC", "winkt")),
    ("priv", ["#gnos", "DL1ABC", "DL2XYZ", "leise"],
     conversmod.priv_line("#gnos", "DL1ABC", "DL2XYZ", "leise")),
    ("topic", ["#gnos", "Runde"], conversmod.topic_line("#gnos", "Runde")),
    ("leave", ["#gnos", "DL1ABC"], conversmod.leave_line("#gnos", "DL1ABC")),
    ("who", ["#gnos"], conversmod.who_line("#gnos")),
    ("names", ["#gnos", "DL2XYZ", "DL1ABC"],
     conversmod.names_line("#gnos", {"DL2XYZ", "DL1ABC"})),
]
for kind, args, _exp in cvb_cases:
    records.append("CVB\t%s\t%s" % (kind, "\t".join(b64u(a.encode("utf-8")) for a in args)))

# --- Media (IMGSYNC Payload/Header) ----------------------------------------
img_headers = [
    {"id": "a" * 32, "sender": "DL2AAA", "created": now_t - 300, "text": "Alt",
     "priority": "normal", "size": 100, "mime": "image/webp", "duration": 0.0,
     "has_body": True},
    {"id": "b" * 32, "sender": "DL3BBB", "created": now_t - 100, "text": "Neu äöü",
     "priority": "normal", "size": 200, "mime": "image/webp", "duration": 0.0,
     "has_body": True},
    {"id": "c" * 32, "sender": "DL4CCC", "created": now_t, "text": "Ton",
     "priority": "urgent", "size": 50, "mime": "audio/codec2", "duration": 3.0,
     "has_body": True},
]
iml_payload = boxsync.pack_json({"headers": img_headers, "tombstones": [],
                                 "digest": "x"})
records.append("IML\t%s" % b64u(iml_payload))
imu_body = bytes(range(256))
records.append("IMU\t%s\t%s\t%.1f\t%s" % (
    b64u(imu_body), "DL1ABC-1", now_t, b64u("Testbild".encode("utf-8"))))

in_path = os.path.join(TDIR, "interop_in.txt")
out_path = os.path.join(TDIR, "interop_out.txt")
with open(in_path, "w", encoding="utf-8") as fh:
    fh.write("\n".join(records) + "\n")

subprocess.run(["java", "-cp", JAR, MAIN, "interop", in_path, out_path], check=True)

# --- Interop-Ausgabe verifizieren -----------------------------------------
bc_idx = 0
bp_idx = 0
env_idx = 0
mq_idx = 0
rsnd_idx = 0
bcp_idx = 0
cvp_idx = 0
cvb_idx = 0
lines = open(out_path, encoding="utf-8").read().split("\n")
for idx, raw in enumerate(lines):
    if not raw:
        continue
    f = raw.split("\t")
    if f[0] == "BI":
        call, text, prio = bc_cases[bc_idx]
        bc_idx += 1
        # Zufallsnonce: nur das geparste Ergebnis vergleichen, nicht die Ziffern.
        got = broadcast_parse(dec(f[1]), "")
        exp = broadcast_parse(broadcast_info(call, text, prio), "")
        check(got == exp, "BI[%d] info (%s vs %s)" % (idx, got, exp))
    elif f[0] == "BP":
        line = bp_lines[bp_idx]
        bp_idx += 1
        exp = broadcast_parse(line, "DL1ABC")
        if exp is None:
            check(f[1] == "DROP", "BP[%d] verworfen" % idx)
        else:
            call, text, prio, res = exp
            check(f[1] == res.upper(), "BP[%d] status" % idx)
            check(f[2] == call, "BP[%d] call" % idx)
            check(dec(f[3]) == text, "BP[%d] text" % idx)
            check(f[4] == ("1" if prio else "0"), "BP[%d] prio" % idx)
    elif f[0] == "ENV":
        env_kotlin = dec(f[1])
        frames = [dec(x) for x in f[2:]]
        frm, to, subj, body, mid, path, created = env_cases[env_idx]
        env_idx += 1
        # gegen die echte Python-Auswertung parsen
        parsed = GnosApp._parse_mail_envelope(env_kotlin)
        check(parsed is not None, "ENV parst")
        if parsed is not None:
            check(parsed[0] == frm.upper(), "ENV from")
            check(parsed[1] == to.upper(), "ENV to")
            check(parsed[2] == subj, "ENV subject")
            check(parsed[3] == mid, "ENV msgid")
        # byte-genau gegen _build_mail_envelope
        src = types.SimpleNamespace(from_call=frm, to_call=to, subject=subj,
                                    body=body, msgid=mid, created=created)
        env_python = GnosApp._build_mail_envelope(src, path, "")
        check(env_kotlin == env_python, "ENV byte-genau")
        check(reassemble(frames).decode("utf-8", "replace") == env_kotlin, "ENV Reassembly")
    elif f[0] == "MQ":
        line = mq_lines[mq_idx]
        mq_idx += 1
        words = line.split()
        if len(words) >= 2 and words[1] == "MAILQA":
            try:
                exp = int(words[2])
            except (IndexError, ValueError):
                exp = 0
            check(f[1] == str(exp), "MQ[%d] Anzahl" % idx)
        else:
            check(f[1] == "-", "MQ[%d] keine MAILQA" % idx)
    elif f[0] == "RSND":
        frm, to, subj, body, mid, path, created = env_cases[rsnd_idx]
        rsnd_idx += 1
        env_kotlin = dec(f[1])
        maillines = [dec(x) for x in f[2:-1]]
        status = f[-1]
        check(status == "OK", "RSND[%d] Sender abgeschlossen" % idx)
        check(env_kotlin == GnosApp._build_mail_envelope(
            types.SimpleNamespace(from_call=frm, to_call=to, subject=subj,
                                  body=body, msgid=mid, created=created), path, ""),
              "RSND[%d] Umschlag byte-genau" % idx)
        replies, mail = resume_respond("DL2XYZ", maillines)
        check(len(replies) == len(maillines) - 1, "RSND[%d] Antwortanzahl (%d vs %d)"
              % (idx, len(replies), len(maillines) - 1))
        check(replies and replies[0].startswith("354 RESUME "), "RSND[%d] BEGIN-Antwort" % idx)
        check(all(r.startswith("250 BLOCK ") for r in replies[1:]), "RSND[%d] BLOCK-Antworten" % idx)
        check(maillines and maillines[-1].startswith("GNOS/1 MAILX END "), "RSND[%d] END" % idx)
        check(mail == env_kotlin, "RSND[%d] Inhalt byte-genau" % idx)
    elif f[0] == "BCS":
        since_c, now_c, items = bcp_cases[bcp_idx]
        bcp_idx += 1
        exp_err = f[1]
        check(exp_err == "-", "BCS[%d] kein Fehler (%s)" % (idx, exp_err))
        exp = bcsyncmod.clean_remote(items, since_c, now_c)
        check(int(f[2]) == len(exp), "BCS[%d] Anzahl (%s vs %d)" % (idx, f[2], len(exp)))
        for k, e in enumerate(exp[:int(f[2])] if int(f[2]) < len(exp) else exp):
            row = dec(f[3 + k]).split("\t")
            check(abs(float(row[0]) - e["ts"]) < 0.05, "BCS[%d] ts[%d]" % (idx, k))
            check(row[1] == e["call"], "BCS[%d] call[%d]" % (idx, k))
            check(row[2] == e["text"], "BCS[%d] text[%d]" % (idx, k))
            check(row[3] == ("1" if e["rep"] else "0"), "BCS[%d] rep[%d]" % (idx, k))
            check(row[4] == ("1" if e["prio"] else "0"), "BCS[%d] prio[%d]" % (idx, k))
            check(row[5] == ("1" if e["uv"] else "0"), "BCS[%d] uv[%d]" % (idx, k))
    elif f[0] == "CVP":
        arg = cvp_cases[cvp_idx] if cvp_idx < len(cvp_cases) else "   "
        cvp_idx += 1
        exp_verb, exp_parts = conversmod.parse(arg)
        if not exp_parts:
            check(f[1] == "-", "CVP[%d] leer" % idx)
        else:
            check(f[1] == exp_verb, "CVP[%d] verb (%s vs %s)" % (idx, f[1], exp_verb))
            check(int(f[2]) == len(exp_parts), "CVP[%d] Teileanzahl" % idx)
            got_parts = [dec(x) for x in f[3:]]
            check(got_parts == exp_parts, "CVP[%d] Teile (%s vs %s)" % (idx, got_parts, exp_parts))
    elif f[0] == "CVB":
        kind, _args, exp_line = cvb_cases[cvb_idx]
        cvb_idx += 1
        check(dec(f[1]) == exp_line, "CVB[%d] %s" % (idx, kind))
    elif f[0] == "IML":
        check(int(f[1]) == 3, "IML[%d] Headeranzahl" % idx)
        check(f[2] == "b" * 32, "IML[%d] neuestes Bild" % idx)
        check(f[3] == "DL3BBB", "IML[%d] Absender" % idx)
        check(dec(f[4]) == "Neu äöü", "IML[%d] Text" % idx)
    elif f[0] == "IMU":
        payload = boxsync.unpack_json(b64u_d(f[1]))
        items = payload.get("items") or []
        check(len(items) == 1, "IMU[%d] ein Eintrag" % idx)
        item = items[0]
        check(item.get("id") == hashlib.sha256(imu_body).hexdigest()[:32], "IMU[%d] id" % idx)
        check(item.get("sender") == "DL1ABC-1", "IMU[%d] sender" % idx)
        check(int(item.get("size")) == len(imu_body), "IMU[%d] size" % idx)
        check(item.get("mime") == "image/webp", "IMU[%d] mime" % idx)
        check(item.get("text") == "Testbild", "IMU[%d] text" % idx)
    elif f[0] == "ERR":
        check(False, "Interop-Fehler bei %d: %s" % (idx, f[1]))
    else:
        check(False, "unbekannte Ausgabe %s" % f[0])

# --- SMTP: SmtpClient (Python) -> MailReceiver (Kotlin) --------------------
class PipeLink:
    def __init__(self, proc):
        self.connected = True
        self._proc = proc

    def send_data(self, data):
        self._proc.stdin.write(data)
        self._proc.stdin.flush()
        return True


def run_smtp(case_no, msg, local_call):
    mailfile = os.path.join(TDIR, "smtp_mail_%d.txt" % case_no)
    proc = subprocess.Popen(
        ["java", "-cp", JAR, MAIN, "smtp", local_call, mailfile],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    client = SmtpClient(PipeLink(proc), msg, local_call="DL2XYZ", timeout=30.0)
    t = threading.Thread(target=client.run, daemon=True)
    t.start()
    deadline = time.time() + 40.0
    while t.is_alive() and time.time() < deadline:
        line = proc.stdout.readline()
        if not line:
            break
        client.feed(line)
    t.join(timeout=5.0)
    if t.is_alive():
        proc.kill()
        check(False, "SMTP[%d] SmtpClient Timeout" % case_no)
        return
    proc.stdin.close()
    try:
        proc.wait(timeout=10.0)
    except subprocess.TimeoutExpired:
        proc.kill()
        check(False, "SMTP[%d] Kotlin-Prozess haengt" % case_no)
        return
    check(client.result.ok, "SMTP[%d] SmtpClient ok (%s)" % (case_no, client.result.detail))
    if not os.path.exists(mailfile):
        check(False, "SMTP[%d] keine Mail empfangen" % case_no)
        return
    fields = open(mailfile, encoding="utf-8").read().rstrip("\n").split("\t")
    check(fields[0] == msg.from_call.upper(), "SMTP[%d] from" % case_no)
    check(fields[1] == msg.to_call.upper(), "SMTP[%d] to" % case_no)
    check(dec(fields[2]) == msg.subject, "SMTP[%d] subject" % case_no)
    check(dec(fields[3]) == msg.msgid, "SMTP[%d] msgid" % case_no)
    check(dec(fields[4]) == "\n".join(msg.body.splitlines()), "SMTP[%d] body" % case_no)


def run_smtp_resume(case_no, msg, local_call, store_file):
    """SmtpClient (Python, nutzt XMAILRESUME1) gegen MailReceiver (Kotlin)."""
    mailfile = os.path.join(TDIR, "smtp_resume_%d.txt" % case_no)
    proc = subprocess.Popen(
        ["java", "-cp", JAR, MAIN, "smtp", local_call, mailfile, "DL2XYZ", store_file],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    client = SmtpClient(PipeLink(proc), msg, local_call="DL2XYZ", timeout=30.0)
    t = threading.Thread(target=client.run, daemon=True)
    t.start()
    deadline = time.time() + 40.0
    while t.is_alive() and time.time() < deadline:
        line = proc.stdout.readline()
        if not line:
            break
        client.feed(line)
    t.join(timeout=5.0)
    if t.is_alive():
        proc.kill()
        check(False, "SMTP-RESUME[%d] Timeout" % case_no)
        return
    proc.stdin.close()
    try:
        proc.wait(timeout=10.0)
    except subprocess.TimeoutExpired:
        proc.kill()
        check(False, "SMTP-RESUME[%d] haengt" % case_no)
        return
    check(client.result.ok, "SMTP-RESUME[%d] ok (%s)" % (case_no, client.result.detail))
    if not os.path.exists(mailfile):
        check(False, "SMTP-RESUME[%d] keine Mail empfangen" % case_no)
        return
    fields = open(mailfile, encoding="utf-8").read().rstrip("\n").split("\t")
    check(fields[0] == msg.from_call.upper(), "SMTP-RESUME[%d] from" % case_no)
    check(fields[1] == msg.to_call.upper(), "SMTP-RESUME[%d] to" % case_no)
    check(dec(fields[2]) == msg.subject, "SMTP-RESUME[%d] subject" % case_no)
    check(dec(fields[3]) == msg.msgid, "SMTP-RESUME[%d] msgid" % case_no)
    check(dec(fields[4]) == "\n".join(msg.body.splitlines()), "SMTP-RESUME[%d] body" % case_no)


def run_resume_abort(store_file):
    """Abbruch mitten in der Uebertragung, dann Fortsetzen in neuem Prozess."""
    mailfile = os.path.join(TDIR, "resume_abort_mail.txt")
    # Zufaelliger, kaum komprimierbarer Text, damit mehrere Bloecke entstehen.
    random.seed(42)
    abort_body = "".join(chr(0x21 + random.randrange(0x5E)) for _ in range(60000))
    plain = ("From: DL2XYZ <dl2xyz@gnos>\nTo: DL1ABC <dl1abc@gnos>\n"
             "Subject: Abbruch\nMessage-ID: <sm4>\n\n" + abort_body).encode("utf-8")
    packed = zlib.compress(plain, 9)
    codec = "zlib" if len(packed) + 16 < len(plain) else "plain"
    wire = packed if codec == "zlib" else plain
    digest = hashlib.sha256(wire).hexdigest()
    chunks = [wire[i:i + 1024] for i in range(0, len(wire), 1024)]
    check(len(chunks) >= 3, "Abort-Test braucht mehrere Bloecke")

    def spawn():
        return subprocess.Popen(
            ["java", "-cp", JAR, MAIN, "smtp", "DL1ABC", mailfile, "DL2XYZ", store_file],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)

    def send(p, line):
        p.stdin.write((line + "\r\n").encode("utf-8"))
        p.stdin.flush()

    def recv(p):
        line = p.stdout.readline()
        return line.decode("utf-8", "replace").strip() if line else None

    # Phase 1: BEGIN + erster Block, dann abbrechen (Prozess beenden).
    proc = spawn()
    check((recv(proc) or "").startswith("220 "), "Abort: Begruessung")
    send(proc, "EHLO gnos")
    ehlo = recv(proc)
    check("XMAILRESUME1" in (ehlo or ""), "Abort: EHLO nennt XMAILRESUME1")
    send(proc, "MAIL FROM:<DL2XYZ>"); recv(proc)
    send(proc, "RCPT TO:<DL1ABC>"); recv(proc)
    send(proc, "XMAIL BEGIN %s %d %s" % (digest, len(wire), codec))
    check(recv(proc) == "354 RESUME %s 0" % digest, "Abort: BEGIN 0")
    send(proc, "XMAIL BLOCK %s 0 %s" % (digest, base64.b64encode(chunks[0]).decode("ascii")))
    check(recv(proc) == "250 BLOCK %s %d" % (digest, len(chunks[0])), "Abort: erster Block")
    proc.kill()
    proc.wait()

    # Phase 2: Fortsetzen in neuem Prozess, gleiche Ablagedatei.
    proc2 = spawn()
    recv(proc2)
    send(proc2, "EHLO gnos"); recv(proc2)
    send(proc2, "MAIL FROM:<DL2XYZ>"); recv(proc2)
    send(proc2, "RCPT TO:<DL1ABC>"); recv(proc2)
    send(proc2, "XMAIL BEGIN %s %d %s" % (digest, len(wire), codec))
    check(recv(proc2) == "354 RESUME %s %d" % (digest, len(chunks[0])),
          "Fortsetzen: Offset %d" % len(chunks[0]))
    off = len(chunks[0])
    for i in range(1, len(chunks)):
        send(proc2, "XMAIL BLOCK %s %d %s" % (digest, off, base64.b64encode(chunks[i]).decode("ascii")))
        off += len(chunks[i])
        check(recv(proc2) == "250 BLOCK %s %d" % (digest, off), "Fortsetzen: Block %d" % i)
    send(proc2, "XMAIL END %s" % digest)
    check(recv(proc2) == "250 message accepted", "Fortsetzen: END")
    send(proc2, "QUIT"); recv(proc2)
    proc2.stdin.close()
    try:
        proc2.wait(timeout=10.0)
    except subprocess.TimeoutExpired:
        proc2.kill()
        check(False, "Fortsetzen: Kotlin-Prozess haengt")
        return
    if os.path.exists(mailfile):
        fields = open(mailfile, encoding="utf-8").read().rstrip("\n").split("\t")
        check(fields[0] == "DL2XYZ", "Fortsetzen: from")
        check(fields[1] == "DL1ABC", "Fortsetzen: to")
        check(dec(fields[2]) == "Abbruch", "Fortsetzen: subject")
        check(dec(fields[3]) == "sm4", "Fortsetzen: msgid")
        check(dec(fields[4]) == abort_body, "Fortsetzen: body")
    else:
        check(False, "Fortsetzen: keine Mail empfangen")


smtp1 = types.SimpleNamespace(
    from_call="DL2XYZ", to_call="DL1ABC", subject="Grüße aus München",
    body="Zeile eins\n.punkt\n..doppelp", msgid="sm1", created=0)
run_smtp(1, smtp1, "DL1ABC")

smtp2 = types.SimpleNamespace(
    from_call="DL2XYZ", to_call="DL1ABC", subject="Groß",
    body=big_body, msgid="sm2", created=1234567890)
run_smtp(2, smtp2, "DL1ABC")

# --- SMTP-Fortsetzung: SmtpClient (Python) -> MailReceiver (Kotlin) -------------
smtp_resume_store = os.path.join(TDIR, "smtp_resume_store.dat")
smtp3 = types.SimpleNamespace(
    from_call="DL2XYZ", to_call="DL1ABC", subject="Resume groß",
    body=big_body, msgid="sm3", created=1234567890)
run_smtp_resume(3, smtp3, "DL1ABC", smtp_resume_store)

# Abbruch mitten in der Uebertragung und Fortsetzen ueber einen Neustart
run_resume_abort(os.path.join(TDIR, "resume_abort_store.dat"))

# --- Mercury: GNOS/1 MAIL/MAILB/MAILEND (Kotlin) gegen app.py -----------------
MAIL_CHUNK = 2048


def b64s(s):
    return b64u(s.encode("utf-8"))


def build_env(from_call, to_call, subject, body, msgid, path=""):
    msg = types.SimpleNamespace(from_call=from_call, to_call=to_call,
                                subject=subject, body=body, msgid=msgid, created=0)
    return GnosApp._build_mail_envelope(msg, path, "")


mg_records = []


def mg(local, *lines):
    mg_records.append("MG\t%s\t%s" % (local, "\t".join(b64s(l) for l in lines)))


# 1 eigene Station, einzelne MAIL
env1 = build_env("DL2XYZ", "DL1ABC", "Grüße aus München", "Zeile eins\n.punkt\n", "mm1")
mg("DL1ABC", "GNOS/1 MAIL " + b64s(env1))
# 2 fremde Station
env2 = build_env("DL2XYZ", "DL5ZZZ", "Grüße", "Hallo\n", "mm2")
mg("DL1ABC", "GNOS/1 MAIL " + b64s(env2))
# 3 ungueltiger Empfaenger
env3 = build_env("DL2XYZ", "x", "Grüße", "Hallo\n", "mm3")
mg("DL1ABC", "GNOS/1 MAIL " + b64s(env3))
# 4 ohne From
mg("DL1ABC", "GNOS/1 MAIL " + b64s("To: DL1ABC\nSubject: x\n\nbody\n"))
# 5 kaputte Kodierung
mg("DL1ABC", "GNOS/1 MAIL !!!kaputt!!!")
# 6 MAILB/MAILEND gross
env6 = build_env("DL2XYZ", "DL1ABC", "Groß", big_body, "mm6")
raw6 = env6.encode("utf-8")
chunks6 = [raw6[i:i + MAIL_CHUNK] for i in range(0, len(raw6), MAIL_CHUNK)]
lines6 = ["GNOS/1 MAILB mm6 %d %d %s" % (seq, len(chunks6), b64u(ch))
          for seq, ch in enumerate(chunks6)]
lines6.append("GNOS/1 MAILEND mm6 %d" % len(chunks6))
mg("DL1ABC", *lines6)
# 7 kaputter Block
mg("DL1ABC", "GNOS/1 MAILB m7 0")
# 8 MAILEND unvollstaendig
mg("DL1ABC", "GNOS/1 MAILB m8 0 2 " + b64u(b"xxxx"), "GNOS/1 MAILEND m8 2")

mg_in = os.path.join(TDIR, "mercury_in.txt")
mg_out = os.path.join(TDIR, "mercury_out.txt")
with open(mg_in, "w", encoding="utf-8") as fh:
    fh.write("\n".join(mg_records) + "\n")

subprocess.run(["java", "-cp", JAR, MAIN, "mercury", mg_in, mg_out], check=True)

expected = [
    (["GNOS/1 MAILOK " + b64s("mm1")], GnosApp._parse_mail_envelope(env1)),
    (["GNOS/1 MAILERR " + b64s("not for this station")], None),
    (["GNOS/1 MAILERR " + b64s("invalid recipient")], None),
    (["GNOS/1 MAILERR " + b64s("invalid envelope")], None),
    (["GNOS/1 MAILERR " + b64s("invalid encoding")], None),
    (["GNOS/1 MAILOK " + b64s("mm6")], GnosApp._parse_mail_envelope(env6)),
    (["GNOS/1 MAILERR " + b64s("invalid mail block")], None),
    (["GNOS/1 MAILERR " + b64s("mail incomplete")], None),
]


def parse_mg(raw):
    f = raw.split("\t")
    n = int(f[1])
    replies = [dec(x) for x in f[2:2 + n]]
    mail = f[2 + n] if len(f) > 2 + n else "-"
    return replies, mail


out_lines = [ln for ln in open(mg_out, encoding="utf-8").read().split("\n") if ln]
for idx, raw in enumerate(out_lines):
    if raw.startswith("ERR\t"):
        check(False, "Mercury-Fehler bei %d: %s" % (idx, raw))
        continue
    got_replies, got_mail = parse_mg(raw)
    exp_replies, exp_mail = expected[idx]
    check(got_replies == exp_replies,
          "MG[%d] replies (%s vs %s)" % (idx, got_replies, exp_replies))
    if exp_mail is None:
        check(got_mail == "-", "MG[%d] keine Mail erwartet" % idx)
    else:
        check(got_mail != "-", "MG[%d] Mail erwartet" % idx)
        f = dec(got_mail).split("\t")
        check(f[0] == exp_mail[0], "MG[%d] from (%s vs %s)" % (idx, f[0], exp_mail[0]))
        check(f[1] == exp_mail[1], "MG[%d] to" % idx)
        check(f[2] == exp_mail[2], "MG[%d] subject" % idx)
        check(f[3] == exp_mail[3], "MG[%d] msgid" % idx)
        check(f[4] == exp_mail[4], "MG[%d] body" % idx)

print("Python-Interoperabilitaet: %d Pruefungen, %d Fehler" % (checks, fails))
sys.exit(1 if fails else 0)
PYEOF

PYTHONDONTWRITEBYTECODE=1 PYTHONPATH="$PYTHONPATH_EXPORT" python3 "$TDIR/driver.py" "$TDIR/test.jar" "$TDIR"

echo "OK: alle GNOS-Protokolltests bestanden."
