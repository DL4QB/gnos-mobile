# Vorgemerkte Erweiterungen

Stand 21.12.2026: **Alle vorgemerkten Punkte und die Erweiterungen 1.3.0 sind umgesetzt**
(Dateiuebertragung 1:1-Chat, Mail-Anhaenge bis 10 kB, In-App-Update mit APK-Aufraeumen,
Rundruf-Nachholen, Convers direkt Kanal 262, Media letztes Bild/6-KB-Kompression, Yaesu FT-991A,
1:1-Verbindungsliste mit DL4QB-2-Weg, Postfach Gesendet, Benachrichtigungen fuer Post/Chat/Rundruf,
Bake immer aktiv).

Reihenfolge nach Aufwand gegen Nutzen:

| Nr. | Erweiterung | Aufwand | Nutzen | Stand |
|---|---|---|---|---|
| 1 | Fehlgeschlagene Mail erneut senden | klein | hoch | umgesetzt |
| 2 | Benachrichtigung bei neuer Post | klein | hoch | umgesetzt |
| 3 | Eigenes App-Symbol | klein | Aussehen | umgesetzt |
| 4 | Digipeater-Wege | mittel | hoch | umgesetzt |
| 5 | Abgebrochene Mail fortsetzen | groß | mittel | umgesetzt |
| 6 | Dateien im 1:1-Chat und Mail-Anhaenge (bis 10 kB) | mittel | hoch | umgesetzt |
| 7 | Mail ueber die naechste gehoerte Station | mittel | hoch | umgesetzt |
| 8 | Rundrufe von der Server-Mailbox nachholen (BCSYNC, ohne Datenbank) | mittel | hoch | umgesetzt 21.12.2026 |
| 9 | Convers-Modus (Kanal, Einladung/Zustimmung, Mitglieder, Thema) | mittel | hoch | umgesetzt 21.12.2026 |

Pfade unten: `app/…/` steht für `app/src/main/java/de/gnos/mobile/`,
`protocol/…/` für `protocol/src/main/kotlin/de/gnos/mobile/protocol/`.

## 1. Fehlgeschlagene Mail erneut senden

**Heute:** Eine Mail mit Status „Fehlgeschlagen“ muss neu geschrieben werden.

**Zu tun**
- `app/…/core/Api.kt`: neue Funktion, z. B. `resendMail(id)`.
- `app/…/core/RealCore.kt`: nur bei `FAILED`; Status auf `SENDING`, ID in
  `outbox`, dann `pumpOutbox()`.
- `app/…/ui/MailboxScreen.kt`: Knopf in der Mail-Ansicht.
- Test in `app/src/test`.

**Beachten:** dieselbe `MailItem.id` (= msgid) weiterverwenden. GNOS erkennt
daran, dass die Mail schon angekommen ist, etwa wenn nur das `MAILOK` verloren
ging. Am PC-gnos mit `tools/e2e.sh` gegenprüfen.

## 2. Benachrichtigung bei neuer Post

**Heute:** Neue Mail, Chat-Nachricht oder Rundruf sieht man nur in der App. Die
Berechtigung `POST_NOTIFICATIONS` wird bereits abgefragt.

**Zu tun**
- Eigener Kanal neben dem vorhandenen „Funkstrecke“ (`app/…/radio/RadioService.kt`).
- Auslösen in `app/…/core/RealCore.kt` bei eingehender Mail und Nachricht, nur
  wenn die App nicht im Vordergrund ist. Antippen öffnet die App.
- Rundrufe höchstens abschaltbar, sonst wird es schnell zu viel.

**Beachten:** **Der Kanal darf keinen Ton abspielen.** Mit dem Digirig Lite
landet der Ton auf dem USB-Audio und kann den Sender tasten. Nur Anzeige und
Vibration.

## 3. Eigenes App-Symbol

**Heute:** Im Manifest steht kein `android:icon`, das Handy zeigt das
Standardsymbol.

**Zu tun:** adaptives Symbol als Vektorgrafik unter `app/src/main/res/`
(minSdk 26, es genügt `mipmap-anydpi-v26`), im Manifest eintragen. Eigener
Entwurf, keine fremden Logos.

## 4. Digipeater-Wege

**Heute:** Die Gegenstelle muss direkt erreichbar sein. `protocol/…/link/Ax25Station.kt`
kann bereits einen Weg mit bis zu zwei Digipeatern (`connect(…, via)`) und
dreht ihn für Antworten auf eingehende Rahmen um. Die App nutzt das nicht.

**Zu tun**
- Einstellung „Weg zum Forwarder“, für Chat bei Bedarf je Gegenstelle.
- `app/…/core/Transport.kt`: `connect` und `sendUi` um den Weg erweitern.
- `app/…/core/RealCore.kt`: Weg bei Chat, Mail-Verbindung, `MAILQ`-Anfrage und
  Rundruf mitgeben.
- Tests mit Weg gegen `link.py` ergänzen.

**Vorher klären:** ob überhaupt ein Digipeater gebraucht wird, und wie der
Forwarder den Rückweg findet, wenn er selbst die App (`-7`) anruft. Letzteres
ist noch nicht geprüft.

## 5. Abgebrochene Mail fortsetzen

**Heute:** Die App meldet nur `caps=zlib,box`, eine abgebrochene Mail beginnt
von vorn.

**Zu tun** (zwei getrennte Richtungen, Vorlage in GNOS, nur lesen)
- Senden: Fähigkeit `mailresume1`, Ablauf in `gnos_ng/app.py` und
  `gnos_ng/mail_transfer.py`; in der App `protocol/…/gnos/MailSender.kt`.
- Empfangen: `XMAILRESUME1` in `gnos_ng/smtp.py`; in der App
  `protocol/…/gnos/MailReceiver.kt`, dazu Teilstände speichern.
- Vergleichstest in `protocol/test_gnos.sh` erweitern.

**Lohnt sich erst,** wenn im Betrieb Mails tatsächlich abbrechen oder größer
werden. Reine Textmails sind meist kurz genug, um sie neu zu senden.

## 6. Mail ueber die naechste gehoerte Station - umgesetzt 20.12.2026 (ersetzt das Mesh in der App)
Ist der Forwarder nicht erreichbar (3 SABM mit kurzen Pausen), geht die Mail an die zuletzt gehoerte andere
GNOS-Station aus der MHeard-Liste (gleiches Medium, max. 30 min alt, nicht eigenes Grundrufzeichen,
als `GNOS/1 `-Station erkannt, hoechstens 3 Kandidaten, je 3 SABM, ohne Forwarder-Digipeaterweg).
Sie leitet sie weiter.
Anzeige: „an X zur Weiterleitung übergeben“ (gespeichert, alte Eintraege bleiben lesbar).
Grenze: ob der Empfaenger sie bekommen hat, sieht die App nicht.

## 7. MHeard-Liste - gewuenscht 20.12.2026
Nur selbst Gehoertes (UKW und HAMNET), kein Abgleich mit anderen Stationen. Rufzeichen, Zeit, Weg
(direkt oder ueber Digipeater), letzter Bakentext; von dort Chat oder Mail starten.


## 8. Rundruf-Nachholen (BCSYNC) - umgesetzt 21.12.2026
Beim Verbinden der Schnittstelle (kurz nach "Verbunden", erster Verbindungsversuch) und per
Knopf "Nachholen" ruft die App die Server-Mailbox `<Grundruf Forwarder>-10` an, meldet
`caps=zlib,bcsync` und holt mit `GNOS/1 BCSYNC GET <seit>` die Rundrufe der letzten 24 h
(PART/END, zlib-komprimierte JSON-Liste). Fehlende Eintraege werden ergaenzt und mit "↺"
markiert; vorhandene nie ueberschrieben oder geloescht. Ablage bleibt die Datei
`broadcasts.dat` (keine Datenbank). Protokoll: `protocol/.../gnos/Bcsync.kt`, Kern:
`RealCore.kt` (`startBroadcastSync`, `syncBroadcasts`).

## 9. Convers-Modus - umgesetzt 21.12.2026
Dritter Reiter im Chat-Bereich. Einladung an eine Gegenstelle (INVITE/ACCEPT/DECLINE),
Kanal `#gnos` (aenderbar), Mitglieder, Thema, Nachrichten, Aktionen, private Nachrichten,
Befehle `/me`, `/topic`, `/who`, `/msg`, `/join`, `/nick`, `/help`, `/leave`. Protokoll wie
`gnos_ng/convers.py` (`protocol/.../gnos/Convers.kt`); Verlauf in `convers.dat`.


## 10. Convers direkt zum Kanal 262 - umgesetzt 21.12.2026
Der Reiter Convers verbindet sich ueber den Weg DL4QB-2 direkt mit dem Convers-Raum
DL4QB-11 und sendet automatisch `/join 262` (Ping-Pong-Converd, wie Weboberflaeche).
Eingehende Raumzeilen werden als System-/Chat-/Privatzeilen dargestellt; Senden geht roh
in den Kanal, `/quit` verlaesst den Raum.

## 11. Media (letztes Bild) - umgesetzt 21.12.2026
Neuer Reiter "Media": "Abholen" ruft von der Server-Mailbox (`<Forwarder-Grundruf>-10`) per
`GNOS/1 IMGSYNC LIST 0 1` die Liste, waehlt auf Funk die zwei neuesten Bilder (per HAMNET alle)
und holt fehlende mit `GET <id>` (Bundle mit Pruefsumme). "Bild senden" komprimiert lokal auf
hoechstens 6144 Byte WebP (640x480, adaptiv 480x360/320x240/..., Qualitaets-Binaersuche) und
schiebt Header und Rumpf per `IMGSYNC BUNDLE push`/`img:<id>`. Lokal liegen die Bilder in
`media/index.dat` + `media/<id>.bin` (auf Funk hoechstens die letzten 2, per HAMNET alle; keine
Datenbank), keine automatische Uebertragung. Beim Abholen werden auch die Tombstones der
Server-Liste ausgewertet und lokal geloeschte Bilder auf dem Handy entfernt.

## 12. Weitere Aenderungen 1.3.0
- gnos-ng-Logo im Kopfbereich.
- 1:1-Chat: DL4QB-2 als vorbelegter/standardmaessiger Digipeater-Weg, Verbindungsliste mit
  Hervorhebung verbundener Stationen, MHeard-Chat sofort verbindet.
- Rundruf springt bei neuen Zeilen sofort ans Listenende.
- Einstellungen: Bake immer aktiv (Schalter entfernt), Benachrichtigungen fuer Post/Chat/Rundruf
  (Standard an), Senden ueber Funk standardmaessig an, Yaesu FT-991A (CAT 4800 Bd / PTT ueber
  Standard-Port DTR/RTS) ergaenzt.
- Postfach: Reiter/Knopf "Gesendet".

## 13. Aenderungen 1.3.33
- 1:1-Chat: Nachrichtentext in Blasen auf `HudText` (wie Postfach) statt gedämpft.
- Media-Ablauf: "Bild auswaehlen" -> Kompression -> Dialog mit Vorschau und optionaler
  Beschriftung -> "Senden" oder "Abbrechen".
- Media-Abgleich: Bei vollstaendiger Liste (`fetchMax == null`, HAMNET) liefert `MediaClient`
  `authoritativeIds`; `finishMedia` entfernt lokale Bilder, die nicht mehr in der Serverliste
  stehen. Damit verschwinden auch aeltere Geloeschte ohne verfuegbaren Tombstone.
- DSR/Routing: `MeshRoutes` erzeugt RREQ (`startSearch`) und verarbeitet RREP (`P1`);
  `RealCore.ensureSessionAuto` sendet vor dem Verbindungsaufbau eine Routensuche,
  wartet kurz auf RREP und bevorzugt den Forwarder (`viaCandidates(preferVia=...)`).
  Mesh-HELLO wird auch auf Funk alle 10 min erneuert.

## 14. Aenderung 1.3.34
- DSR-Failover: `MeshRoutes.removeRoute(peer, via)` verwirft eine nicht antwortende Route;
  `startSearch(..., force = true)` startet eine neue Suche mit TTL 6 (`DSR_FAILOVER_TTL_HOPS`).
- `RealCore.startDsrFailover` laeuft bei "no answer"/"peer refuses" auf automatisch gerouteten
  Verbindungen (Chat, Datei, Convers-Einladung), hoechstens einmal je Verbindungsaufbau;
  wartet bis 6 s auf RREP und baut dann die Verbindung mit der neuen Route (oder direkt) auf.

## 15. Sprachnachrichten in Media - umgesetzt 24.12.2026
Media unterstuetzt FreeDV/Codec2 wie gnos-ng (`audio/codec2`, C2-Kopf + Bitrate,
8 kHz Mono). Die App kodiert immer mit 2400 bps (48 Bit je 20-ms-Frame = 6 Byte,
160 Samples) und dekodiert zusaetzlich 1600 bps. Maximale Groesse 10240 Byte
inklusive 4-Byte-Kopf = 1706 Frames = 34,12 s. Aufnahme (16 kHz -> 8 kHz)
laeuft mit Live-Anzeige von Restzeit und Restgroesse und stoppt am Limit
automatisch. Vorschau/Abspielen, optionale Beschriftung, Senden/Abbrechen;
empfangene Nachrichten werden dekodiert, abgespielt, gespeichert (.c2) und
geloescht. Nativ in `native/codec2/` (Codec2 2.0.0, LGPL-2.1) mit JNI
(`NativeCodec2`), Host-Bitstrom byte-identisch zum gnos-ng-WASM (2400/1600).

## 16. Nachtrag 1.3.36 (Sprachnachrichten-Wiedergabe)
Die Wiedergabe nutzt jetzt AudioTrack im Stream-Modus mit blockierenden
Schreibvorgaengen und Restpuffer-Wartezeit; der statische Modus wurde auf dem
Handy sofort beendet. Karten zeigen 🎤 Sprachnachricht und ▶ Abspielen/■ Stopp,
Wiedergabefehler erscheinen als Hinweis/Toast. Geprueft am Handy-Log: alter
Stand erzeugte und verwarf den AudioTrack innerhalb von ~12 ms; neuer Build:
Unit-Tests und Debug-Build OK.

## 17. Umstellung auf Codec2 3200 bps - umgesetzt 24.12.2026
Sprachnachrichten nutzen ausschliesslich Codec2 3200 bps (64 Bit = 8 Byte je
20-ms-Frame, 160 Samples bei 8 kHz); 1600 und 2400 werden nicht mehr
unterstuetzt (alte C2-Koepfe werden abgelehnt). Bei 10240 Byte inklusive
4-Byte-Kopf bleiben 1279 Frames = 25,58 s. Aufnahme-Live-Anzeige, Autostopp
und Wiedergabe sind auf 3200 umgestellt; native Bibliothek nur noch mit
CODEC2_MODE_3200_EN gebaut.

## 18. 1:1-Chat ueber Knotenketten (Relay) - umgesetzt 26.12.2026
Mobil ist Endpunkt (Anrufer und Ziel): Relay-Dienst auf `Basisruf-15`,
Protokoll `OPEN`/`OK`/`DATA`/`CLOSE` wie gnos-ng 0.47.77 (nur Text
`HELLO`/`CHAT`/`TYPING`/`NOTICE`, keine Dateien und kein Convers). Die Route
stammt aus `MeshRoutes` (HELLO 2-Hop sowie DSR-RREP auch ueber mehr als zwei
Zwischenknoten); bei Fehler oder alten Gegenstellen greift automatisch der
Via-Fallback ueber den bisherigen Digipeater-Weg. Die Einstellung `chatRelay`
ist standardmaessig aktiv; als Ziel akzeptiert die App eingehende
Relay-Verbindungen an der eigenen `Basis-15` automatisch.

## 19. MeshCom Live (nur lesend) und Mesh-Routing-Grafik - umgesetzt 28.12.2026
- Chat-Reiter kompakt auf vier Buttons umgestellt (Chat, Rundruf, Convers, MeshCom) mit
  ausreichender Touchflaeche; neuer Reiter MeshCom ist reine Lese-Ansicht (kein Senden).
- Protokoll `GNOS/1 MESHSYNC` (Client wie `gnos_ng/meshsync.py`): HELLO `caps=zlib,meshsync`,
  `GET since=... groups=*,262 [latest=...]`, PART/END/NOOP, zlib+JSON, Merge ueber msgnum
  bzw. Absender+Ziel+Text mit 600-s-Toleranz. Abgleich automatisch beim Verbinden und alle
  5 Minuten, manuell per Knopf "Nachholen"; 3-h-Abruf, lokale Datei `meshcom_live.dat`
  (keine Datenbank), 6 h Aufbewahrung, nachgeholte Eintraege mit "↺". Auto-Abgleich wartet
  kurz, wenn der Rundruf-Abgleich dieselbe Mailbox noch belegt.
- Mehr-Menue (drei Punkte unten rechts): eigener Menuepunkt "Mesh-Routing" parallel zu
  "Einstellungen" (nicht in den Einstellungen). Neue Grafikseite
  `MeshRouteScreen` (Compose-Canvas, keine Tabelle): eigene Station mittig, Nachbarn auf
  Ring 1, Routenknoten auf Ring 2/3 (Winkel je Ring versetzt), Labels mit dunklem
  Hintergrund, Kanten nach Medium/Farbe, gestrichelt fuer nur gehoert, rot fuer gestoerten
  Direktlink, Legende inkl. "Ringe = Hops", dezente Puls-/Einblendanimation. Einstellungen
  bleiben unter der Grafik komponiert (Scrollposition/Eingaben bleiben erhalten).
- `MeshRoutes`: Topologie-Snapshot mit bidirektionaler Nachbar-Erkennung (eigenes
  Rufzeichen in HELLO-items), vollstaendigen Routenpfaden (auch DSR >2 Zwischenknoten) und
  gestoerten Direktlinks (nur 1-Hop-Ausfall wird eindeutig markiert, 15 min TTL);
  `RealCore` aktualisiert `MeshRouteGraph` nach Mesh-Frames, Routenentfernung,
  Linkwechsel, Einstellungen und alle 5 s und leert die Topologie bei Trennung/Medienwechsel.

## 20. Mesh-Routing: Forwarder bevorzugen, Mehrfach-RREP und Zoom - umgesetzt 28.12.2026
- `MeshRoutes`: DSR-Suche bleibt fuer kurz aufeinanderfolgende RREPs offen; Kandidaten werden
  nach bevorzugtem Forwarder (erster Hop) und Hop-Zahl sortiert. Routen, die den Forwarder
  erst spaeter im Pfad enthalten (Umweg z. B. DL1UDO-2 -> DL4QB-2), werden verworfen;
  eine vorhandene Route mit dem Forwarder als erstem Hop steht immer vorn.
- `RealCore`: Nach der ersten RREP kurze Wartezeit (1,5 s) auf bessere/Forwarder-Antwort,
  sofern nicht schon der Forwarder erster Hop ist; Relay-Fallback nutzt diese Kandidaten.
- `MeshRouteScreen`: Zwei-Finger-Zoom (1x-6x) mit Verschieben und "Ansicht zuruecksetzen",
  Hinweis in der Legende; Zoom um den Gestenmittelpunkt, Pan begrenzt.

## 21. Nachtrag 1.3.49
- Forwarder gilt auch ohne direktes HELLO als verfuegbar, sobald eine Zielroute mit ihm als
  erstem Hop existiert; Umwege, die erst spaeter ueber ihn fuehren, werden auch nach einem
  frischen App-Start verworfen. Bleibt nur ein solcher Umweg und der Forwarder ist direkt
  bekannt, wird der Forwarder direkt als erster Hop genutzt.
- "Chat trennen" (session.closing) loest bei Relay-Verbindungen keinen neuen Aufbau mehr aus:
  events.disconnected und handleRelayFailure brechen bei absichtlicher Trennung ab;
  closeChat erhöht peerEpoch und bricht so auch laufende DSR-Suchen/Failover-Warteschleifen ab.
- Umwege mit dem Forwarder an spaeterer Stelle werden auf den Pfad ab dem Forwarder gekuerzt
  (Hops dahinter bleiben erhalten); Hop-Limit und chatRelay werden beachtet.
