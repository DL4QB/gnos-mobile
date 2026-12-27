# Änderungsprotokoll

Neue Einträge ab 26.12.2026. Ältere Versionen stehen in der Git-Historie.

## Unveröffentlicht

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
