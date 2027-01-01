# Änderungsprotokoll

Neue Einträge ab 26.12.2026. Ältere Versionen stehen in der Git-Historie.

## Unveröffentlicht

## 1.3.52 – 01.01.2027

- „GPS Position“ aus den MHeard-Einträgen in den Chat-Bereich verschoben (eigene Aktionszeile unter Chat/Rundruf/Convers/MeshCom), damit es nicht wie ein Senden an das jeweilige Rufzeichen wirkt. Die Reiter behalten ihre Größe; der Dialog mit optionalem DB0SEP-Rundruf bleibt unverändert.

## 1.3.51 – 01.01.2027

- APRS-Integration: In den Einstellungen APRS-Passcode für das eigene Rufzeichen und Schalter „GPS-Position alle 5 Minuten an APRS senden“ (nur APRS-IS, kein Rundruf). Manuelles Senden der Position jederzeit möglich.
- MHeard: dritter Button **„GPS Position“** je Station; Dialog sendet die Position fest an das APRS-Netz und optional zusätzlich als Rundruf an DB0SEP (nur ein aprs.fi-Link mit vorangestelltem „Meine aktuelle Position:“, kein GPS-Datensatz).
- Mehr-Menü: neuer Punkt **„Eigene Position“** öffnet aprs.fi im Browser mit der aktuellen Position und mindestens 10 km Umkreis (Zoom 12).
- Standortberechtigung (GPS/Netz) und APRS-IS-Upload mit Rückmeldung der Anmeldung; Fehler/Status werden angezeigt und protokolliert.

## 1.3.50 – 31.12.2026

- Einstellungen: Bei Icom-Geräten (IC-7100, IC-7300, IC-705, IC-9700) neue CI-V-Menüprüfung „DATA MOD / USB SEND prüfen“ mit modellbezogenen Menüpunkten; Warnung bei DATA MOD ≠ USB oder USB SEND = OFF, Knopf „Per CI-V auf USB stellen“ mit Rückleseprüfung. Für die CI-V-Tastung der App ist DATA MOD entscheidend; USB SEND wird nur bei OFF gesetzt.
- CI-V-Portauswahl in eine gemeinsame Hilfsfunktion ausgelagert; Verhalten der PTT-Tastung unverändert.

## 1.3.49 – 28.12.2026

- Mesh-Routing: Der Forwarder gilt auch dann als bevorzugt verfügbar, wenn zwar noch kein direktes HELLO von ihm vorliegt, aber bereits eine Zielroute mit ihm als erstem Hop existiert (z. B. direkt nach einem App-Neustart). Umwege wie `DD9QP-1,DL4QB-2` bzw. `DL1UDO-2,DL4QB-2` werden dann verworfen; fehlt jede Alternative, wird der Forwarder direkt als erster Hop genutzt.
- „Chat trennen“ baut keine neue Verbindung mehr auf: Ein absichtlich getrenntes Relay (auch während des Aufbaus oder im Fallback) löst keinen neuen Relay-/Via-Versuch mehr aus; auch eine laufende DSR-Suche bzw. ein DSR-Failover wird dabei abgebrochen.
- Umwege über den Forwarder werden auf den Pfad ab dem Forwarder gekürzt (Hops dahinter bleiben erhalten, z. B. `DL4QB-2,DL3QB-3`); das Hop-Limit der jeweiligen Kandidatenliste und deaktiviertes Chat-Relay werden berücksichtigt.

## 1.3.48 – 28.12.2026

- Mesh-Routing: Der eingetragene Forwarder (z. B. `DL4QB-2`) wird bei der Wegewahl immer bevorzugt, wenn er direkt bekannt ist. Routen, die den Forwarder erst später im Pfad enthalten (z. B. `DL1UDO-2 → DL4QB-2`), werden als Umweg verworfen.
- DSR-Routensuche sammelt kurz mehrere RREPs und wählt die kürzeste bzw. die Route über den Forwarder, statt die erste (eventuell längere) Antwort sofort zu übernehmen; Relay-Fallback versucht nicht mehr den Umweg über DL1UDO-2.
- Mesh-Routing-Grafik: Zwei-Finger-Zoom (1×–6×) und Verschieben für überlappende Routen/Kanten; „Ansicht zurücksetzen“ und Hinweis in der Legende.

## 1.3.47 – 28.12.2026

- Mesh-Routing liegt jetzt im **Mehr**-Menü (drei Punkte unten rechts) als eigener Menüpunkt parallel zu **Einstellungen**; der Mesh-Bereich in den Einstellungen wurde entfernt. „← Zurück“ führt in die App zurück.

## 1.3.46 – 28.12.2026

- Chat: kompakte Reiterleiste mit vier Reitern **Chat / Rundruf / Convers / MeshCom**. Neuer Reiter **MeshCom** (nur lesend, kein Senden) holt MeshCom Live der Gruppen `*` und `262` per `GNOS/1 MESHSYNC` von der Server-Mailbox: automatisch beim Verbinden und alle 5 Minuten, manuell per „Nachholen“, 3-h-Abruf, lokale Datei (keine Datenbank, 6 h Aufbewahrung), nachgeholte Einträge mit ↺.
- Einstellungen: eigener Abschnitt **Mesh** mit „Mesh-Routing anzeigen“; dynamische Verbindungsgrafik (eigene Station, Nachbarn auf Ring 1, Routenpfade auf Ring 2/3, Medium-Farben, gestrichelt = nur gehört, rot = gestörter Direktlink, Legende) statt Tabelle. Scrollposition und Eingaben der Einstellungen bleiben beim Zurückkehren erhalten.
- Mesh-Routing: Topologie-Snapshot liefert bidirektionale Nachbarn, vollständige Routenpfade und gestörte Direktlinks; Grafik aktualisiert nach Mesh-Frames, Routenänderungen, Linkwechseln und periodisch; Topologie wird beim Trennen/Medienwechsel zurückgesetzt.

## 1.3.45 – 27.12.2026

- Postfach: Nur ungelesene Mails sind dezent farbig hinterlegt (passend zur HUD-Palette in Cyan/Teal statt Lila); gelesene und gesendete Mails bleiben neutral dunkel.
- MHeard: Buttons „Chat“ und „Mail“ in Cyan; Rufzeichen mit Medium etwas größer (17 sp, fett); die Zeile „Weg: direkt / über …“ etwas heller dargestellt.
- Mail-Anhänge: Höchstgrenze von 50 kB auf 10 kB (10.000 Byte) gesenkt, inklusive Prüfung beim Packen/Entpacken, Oberflächenlabel und README.

## 1.3.44 – 27.12.2026

- Chat-Kopfzeile: „Chat trennen“ deutlich orange hervorgehoben, Zurück-Pfeil cyan; Postfach-Mails dezent je Gegenstelle eingefärbt; Monitor-Zeile („MONITOR“, Ein-/Ausklappen) in abgestimmtem Rot.
- Media: eingebaute Kamera als eigene Aktion im gleichmäßigen Raster Abholen/Bild/Kamera/Audio (Systemkamera, bestehende Bildkomprimierung).
- Chat-Dateianhänge: höchstens 10 kB und nur Textdateien (gültige .c2-Sprachnachrichten bleiben als interne Ausnahme erlaubt); Prüfung beim Senden, Empfangen und Auswählen.
- Relay-Verbindungen: Popup-Hinweis, dass Dateien und Sprachnachrichten nur bei direkter 1:1-Verbindung auf demselben Medium (HAMNET oder UKW) funktionieren; über Relay werden nur Textnachrichten übertragen.
- Kein Mail-Weg für Sprachnachrichten (Idee verworfen); Dateianhänge im Chat bleiben auf 10 kB/Text begrenzt.

## 1.3.43 – 27.12.2026

- Sprachnachrichten im privaten 1:1-Chat: Mikrofonsymbol in der Eingabezeile (wie bei WhatsApp), Aufnahme maximal 15 Sekunden mit Live-Restzeit und Fortschrittsbalken, automatischer Stopp und automatisches Senden als Codec2 3200 (C2-Kopf, `.c2`).
- Gesendete und empfangene Sprachnachrichten erscheinen als direkt anklickbare Sprachblasen (Play/Stopp, Dauer) und lassen sich empfangen speichern oder teilen; Übertragung über die bestehende Chat-Dateiübertragung, kompatibel zu gnos-ng 0.47.85.

## 1.3.42 – 27.12.2026

- Oberfläche an WhatsApp angelehnt: Marke „gnos mobile“ oben deutlich sichtbar, Rufzeichen/Status darunter (auf schmalen Displays mit Umbruch, Status bleibt lesbar), rechts nur Verbinden/Trennen; Einstellungen und App beenden im „Mehr“-Sheet unten.
- Feste untere Navigation (Postfach, Chat, MHeard, Media, Mehr) mit Icons, dauerhaften Labels, Ereignispunkten und 48-dp-Zielen; Monitor eingeklappt einzeilig darüber, ausgeklappt mit sichtbarer Navigation.
- Postfach mit Abholen/Eingang/Gesendet oben, „Neue Mail“ als beschrifteter FAB und Listenzeilen mit Avatar; Mail-Detail und -Compose mit klaren Aktionsleisten; Chat-Detail mit Zurück-Icon, „Chat verbinden/trennen“ und Eingabe mit Anhang-/Senden-Icon; Einstellungen mit fester Speichern/Abbrechen-Leiste; Media mit drei gleichwertigen Aktionen Abholen/Bild/Audio und konsistenten Hinweisen.
- Tab-Zustand über SaveableStateHolder, Mail-Anhang über Saver, laufende Medienaufnahme/-verarbeitung vor Tabwechsel geschützt; lokale Vector-Icons ohne neue Abhängigkeit.
- Chat-Menü: manueller Digipeater-Weg entfernt (Route übernimmt die automatische FlexNet-artige Wegsuche/Relay); Monitor während Medienverarbeitung gesperrt; Statuszeile bleibt auch auf 360 dp und bei großer Schrift lesbar; Media-Aktionen Abholen/Bild/Audio gleichwertig.
- Querformat/kurze Fenster: eingeklappte Monitorleiste nur als bedienbare Kopfzeile, damit Hinweise und Inhalt nicht abgeschnitten werden.
