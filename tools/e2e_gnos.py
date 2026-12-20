#!/usr/bin/env python3
"""Echtes PC-gnos als Gegenstelle fuer den Gesamttest der App (E2eTest.kt).

Wegwerf-Instanz mit HAMNET-Server nur auf 127.0.0.1, ohne Funk, Web, MeshCom
und Update-Pruefung; alle Dateien im uebergebenen Temp-Ordner.  Befehle kommen
zeilenweise auf stdin, Antworten als JSON-Zeile auf stdout.

Aufruf: e2e_gnos.py <tempdir> <port>   (PYTHONPATH = gnos-ng-Quellordner)
"""

import hashlib
import json
import sys
import threading
import time
from pathlib import Path

from gnos_ng.app import GnosApp
from gnos_ng.config import Config
from gnos_ng.mail_attachment import pack as pack_attachment

SERVER_CALL = "DL2XYZ-2"
APP_BASE = "DL1ABC"
KEY = "testschluessel"


class Log:
    def __init__(self):
        self.lines = []

    def _add(self, msg, *args, **_kw):
        try:
            self.lines.append(msg % args if args else str(msg))
        except (TypeError, ValueError):
            self.lines.append(str(msg))

    info = warning = error = exception = debug = _add


def make_config(tmp: Path, port: int, server_call: str = SERVER_CALL) -> Config:
    cfg = Config(tmp / "gnos.ini")
    values = {
        "station": {"callsign": server_call, "ssid": "0", "hostname": "testmaster"},
        "ports": {"active": "hn", "default": "hn"},
        "port:hn": {"modem": "hamnet-server", "host": "127.0.0.1", "kiss_port": str(port),
                    "allow": APP_BASE, "secrets": f"{APP_BASE}:{KEY}",
                    "autostart": "no", "beacon_enabled": "no"},
        "mercury": {"transport": "none"},
        "ui": {"fake_traffic": "no", "monitor": "yes"},
        "web": {"enabled": "no"},
        "telnet": {"enabled": "no"},
        "meshcom": {"enabled": "no", "presence": "no"},
        "beacon": {"enabled": "no"},
        "update": {"enabled": "no"},
        "smtp": {"connect_timeout": "15", "send_timeout": "20", "retry_interval": "5",
                 "connect_jitter": "0", "mheard_max_age": "3600"},
        "paths": {"mailbox": str(tmp / "mailbox.db"), "mheard": str(tmp / "mheard.json"),
                  "log": str(tmp / "gnos.log"), "backup_dir": str(tmp / "backup"),
                  "backup_export_dir": str(tmp / "export")},
        "files": {"receive_dir": str(tmp / "received"), "auto_accept": "yes"},
    }
    for section, items in values.items():
        for key, value in items.items():
            cfg.set(section, key, value)
    return cfg


def main() -> None:
    tmp, port = Path(sys.argv[1]), int(sys.argv[2])
    server_call = sys.argv[3] if len(sys.argv) > 3 else SERVER_CALL
    sys.__stdout__.reconfigure(encoding="utf-8")
    sys.stdin.reconfigure(encoding="utf-8")
    log = Log()
    app = GnosApp(make_config(tmp, port, server_call), log)
    app.start()
    app.meshcom = None
    app._gm_first_poll = time.time() + 10 ** 9
    stop = threading.Event()

    def pump():
        while not stop.wait(1.0):
            try:
                app._check_pending_mail()
            except Exception as exc:           # nur Protokoll, Test laeuft weiter
                log.error("pending mail: %r", exc)

    threading.Thread(target=pump, daemon=True).start()

    def reply(data):
        sys.__stdout__.write(json.dumps(data, ensure_ascii=False) + "\n")
        sys.__stdout__.flush()

    reply({"ready": port})
    for line in sys.stdin:
        cmd, _, arg = line.strip().partition(" ")
        try:
            if cmd == "quit":
                break
            if cmd == "say":
                ok = bool(app.link and app.link.connected)
                if ok:
                    app.link.send_data(f"GNOS/1 CHAT {arg}\n".encode())
                reply({"ok": ok})
            elif cmd == "broadcast":
                app.cmd_broadcast(arg)
                reply({"ok": True})
            elif cmd == "beacon":
                app.cmd_beacon(arg or "QRV")
                reply({"ok": True})
            elif cmd == "mail":
                subject, _, body = arg.partition("|")
                app.store.queue_outgoing(app.cfg.base_call, APP_BASE, subject,
                                         body.replace("\\n", "\n"))
                reply({"ok": True})
            elif cmd == "mailattach":
                subject, body_text, fname, b64_data = arg.split("|", 3)
                packed = pack_attachment(body_text.replace("\\n", "\n"),
                                         {"name": fname, "data": b64_data})
                app.store.queue_outgoing(app.cfg.base_call, APP_BASE, subject, packed)
                reply({"ok": True})
            elif cmd == "sendfile":
                app.cmd_send(arg)
                reply({"ok": True})
            elif cmd == "state":
                rec_dir = tmp / "received"
                rec_files = []
                if rec_dir.is_dir():
                    for p in sorted(rec_dir.iterdir()):
                        if p.is_file():
                            raw = p.read_bytes()
                            rec_files.append({
                                "name": p.name,
                                "size": len(raw),
                                "sha256": hashlib.sha256(raw).hexdigest(),
                            })
                reply({
                    "chat": [t for win in app.windows for t, _ in win.lines],
                    "broadcasts": [f'{b["call"]}|{b["text"]}' for b in app.broadcasts],
                    "inbox": [{"from": m.from_call, "to": m.to_call, "subject": m.subject,
                               "body": m.body} for m in app.store.list_inbox()],
                    "outbox": [{"from": m.from_call, "to": m.to_call, "subject": m.subject,
                                "body": m.body, "msgid": getattr(m, "msgid", "")}
                               for m in app.store.list_outbox()],
                    "received_files": rec_files,
                    "log": log.lines[-60:],
                })
            else:
                reply({"ok": False, "error": "unbekannt"})
        except Exception as exc:
            reply({"ok": False, "error": repr(exc)})
    stop.set()
    app.stop()


if __name__ == "__main__":
    main()
