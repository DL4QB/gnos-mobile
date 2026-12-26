## 1.3.41

- Doku: HAMNET ohne Zugangsschluessel nutzbar (Schluessel im Feld nur noch
  optional, falls ein Server einen verlangt); Relay-Tests fuer die
  4-Knoten-Kaskade ergaenzt (keine Funktionsaenderung gegenueber 1.3.40)

## 1.3.40

- Relay (Knotenkette) im 1:1-Chat jetzt standardmaessig aktiv: bekannte
  Mesh-Routen werden bevorzugt hop-by-hop ueber die Zwischenknoten aufgebaut;
  scheitert das oder ist ein Knoten alt, geht es automatisch ueber den
  bisherigen Digipeater-Weg weiter. In den Einstellungen abschaltbar.

## 1.3.39

- Chat 1:1: neues Relay-Verfahren (Knotenkette, wie gnos-ng 0.47.77) als Option
  in den Einstellungen (Standard aus): bekannte Mesh-Routen werden hop-by-hop
  ueber eigene AX.25-Verbindungen aufgebaut, Zwischenknoten bleiben unsichtbar,
  erst die Zielbestaetigung schaltet auf "Verbunden"; faellt das Relay aus oder
  ist ein Knoten alt, erfolgt automatisch der bisherige Digipeater-Weg
- Eingehende Relay-Verbindungen an der eigenen Dienst-Adresse (Basisruf-15)
  werden angenommen; Texte laufen ueber HELLO/CHAT/TYPING/NOTICE, Dateien und
  Convers bleiben in dieser Version auf den direkten/Digipeater-Weg beschraenkt
- Mesh-Routen behalten fuer Relay den vollen Zwischenknotenpfad auch ueber
  mehr als zwei Hops (HELLO und DSR-RREP); DSR-Suche fuer Chat mit TTL 6, wenn
  Relay eingeschaltet ist

## 1.3.38

- Media: Sprachnachrichten nur noch FreeDV/Codec2 3200 bps als Standard und
  einziger Modus (1600/2400 entfernt); maximal 10 KB inkl. Kopf ergeben
  ca. 25,6 s (1279 Frames); Live-Anzeige und Autostopp nutzen die 3200er-Werte

## 1.3.37

- Media: Die Schaltflaechen fuer Sprachnachricht (Aufnehmen, Abspielen/Stopp,
  Vorschau) sind jetzt farbig unterlegt wie "Bild auswaehlen"

## 1.3.36

- Media: Wiedergabe von Sprachnachrichten auf AudioTrack-Stream umgestellt
  (die statische Wiedergabe wurde auf dem Handy sofort wieder freigegeben);
  Fehler beim Dekodieren/Abspielen werden jetzt gemeldet
- Media: Sprachnachrichten sind in der Karte mit Mikrofon-Symbol (🎤) und
  Abspielen-/Stopp-Symbolen (▶/■) eindeutig als Audio gekennzeichnet

## 1.3.35

- Media: Sprachnachrichten aufnehmen und senden (FreeDV/Codec2, immer 2400 bps),
  max. 10 KB (ca. 34,1 s) inklusive 4-Byte-Kopf; waehrend der Aufnahme laufen
  Restzeit und Restgroesse live mit, am Limit stoppt die Aufnahme automatisch
- Media: Empfangene Sprachnachrichten (2400/1600 bps von gnos-ng/anderen
  Stationen) werden angezeigt, abgespielt, gespeichert (.c2) und wie Bilder
  geloescht; Wiedergabe bei USB-Audio ueber den Telefonlautsprecher
- Media: Abholen umfasst jetzt Bilder und Sprachnachrichten; Hinweise auf
  "Medium/Medien" umgestellt
- Codec2 (LGPL-2.1) ist nativ in `native/codec2/` eingebunden (Herkunft und
  Lizenztext liegen bei)

## 1.3.34

- Routing: Antwortet eine bekannte Route nicht (z. B. weil der Forwarder fehlt),
  verwirft die App diese Route und startet automatisch eine neue DSR-Suche mit
  hoeherem TTL; gefundene Alternativrouten werden sofort verwendet
- Routing: Auch direkte, nicht mehr antwortende Routen werden verworfen und neu
  gesucht; pro Verbindungsaufbau hoechstens ein DSR-Neuversuch

## 1.3.33

- 1:1-Chat: Der Nachrichtentext ist so hell wie im Postfach (vorher gedämpft auf
  dunklem Blasen-Hintergrund)
- Media: Erst Bild auswählen und komprimieren, dann in einer Vorschau optional
  beschriften und mit "Senden" übertragen (oder "Abbrechen")
- Media: Bei vollständiger HAMNET-Liste entfernt die App auch lokale Bilder, die
  der Server nicht mehr führt (nicht nur gemeldete Löschungen); alte, auf dem
  Master gelöschte Bilder verschwinden damit beim Abholen
- Routing: Vor dem Verbindungsaufbau zu nicht direkt erreichbaren Zielen sendet
  die App eine DSR-Routensuche (RREQ), übernimmt die Antwort (RREP) als Route und
  bevorzugt dabei den Forwarder-Weg; Mesh-HELLOs werden auch auf Funk regelmäßig
  erneuert

# Aenderungen

## 1.3.32

- 1:1-Chat: Die Gegenstelle zeigt beim Tippen "✎ schreibt …"; gesendet wird
  hoechstens alle 10 s ein kurzes Signal, nur an Stationen mit typing-Cap
- Postfach: Mails lassen sich weiterleiten; der Betreff bekommt "Fwd:", der
  Originaltext steht mit Kopfzeilen in der neuen Mail, ein Anhang wird
  mit uebernommen

## 1.3.31

- Postfach: Mails lassen sich weiterleiten; der Betreff bekommt "Fwd:", der
  Originaltext steht mit Kopfzeilen in der neuen Mail, ein Anhang wird
  mit uebernommen

## 1.3.30

- Media-Upload sendet eine Vorschau (50 %, WebP) mit, sodass CSL und andere
  Stationen das Bild sofort als Vorschaubild anzeigen koennen
- Rundruf-Widerrufe (`GNOS/1 BCDEL`) werden geprueft und entfernen widerrufene
  Rundrufe; die Kennung wird 24 h gemerkt, damit sie auch beim Abgleich nicht
  wiederkommen
- Neue Ereignisse heben die Tabs Postfach, Chat, MHeard und Media orange
  hervor, bis der Tab bzw. das Ereignis angetippt wird
- Kopfzeile: Verbunden-Zustand (z. B. HAMNET) ist hellrot und kraeftig
  hervorgehoben

## 1.3.29

- 1:1-Chat auf HAMNET: Auto-Via ueber ein Gateway (z. B. HAMNET -> CSL -> UKW)
  wieder aktiv; Ziele, die direkt im HAMNET gehoeren, werden weiterhin ohne Via
  gerufen (auch ein manuell eingetragener Weg wird dort ignoriert)

## 1.3.28

- Versionssprung fuer einen weiteren Update-Test; keine funktionalen Aenderungen

## 1.3.27

- Eigene Fassung fuer Google Play: Updates ueber den Play Store, ohne
  In-App-Aktualisierung und ohne die dafuer nicht erlaubten Berechtigungen
- GitHub-Fassung unveraendert mit In-App-Aktualisierung

## 1.3.26

- Links in empfangenen Texten (Mails, Chat, Rundruf, Convers, Media-Beschriftung)
  sind antippbar und oeffnen den Browser
- Media-Bilder: EXIF-Ausrichtung wird beachtet, Hochformat bleibt Hochformat und
  Querformat bleibt Querformat; Vorschau passt sich dem Format an
- Media-Bilder lassen sich antippen und oeffnen dann bildschirmfuellend
- Media-Bilder lassen sich ueber "Bild speichern" in einer Datei ablegen
- Eigene Media-Bilder lassen sich loeschen; die Loeschung wird als Tombstone an
  den Server uebertragen (sofort bei Verbindung, sonst beim naechsten Abgleich)
  und ohne Datenbank in einer Datei vorgemerkt
- Update-Hinweis: der Knopf "Aktualisieren" ist rot und deutlich hervorgehoben

## 1.3.25

- Mesh-HELLO: Endstation-Kennung (`c`) und keine Nachbarliste mehr; die App wird
  nie als Mail-Transit/alternativer Forwarder anderer Stationen genutzt
- Mail-Empfang: nur fuer das eigene Rufzeichen (Grundruf); fremde Empfaenger
  werden abgewiesen, auch bei direkter Zustellung ohne erreichbaren Forwarder
- 1:1-Chat-Autovia unveraendert

## 1.3.24

- Postfach: Knopf wechselt zwischen "Gesendet" und "Posteingang" (Tippen auf
  "Gesendet" fuehrte nicht zurueck); doppelter "Postfach"-Knopf entfernt
- 1:1-Chat: verbundene Stationen in der Liste deutlich cyan hervorgehoben
  (Farbverlauf, Rahmen, Farbkante, Statuspunkt)
- Convers: Ansicht "Zuletzt" scrollt jetzt ans Ende, automatisches Nach-unten-
  Scrollen auch bei geoeffneter Tastatur; Aktionen farbig wie Rundruf-Nachrichten;
  Knopf deaktiviert mit Hinweis, solange die Schnittstelle nicht verbunden ist;
  Log-Ausgaben unter [Convers]

## 1.3.23

- Oberflaeche im Design 01 "Quantum HUD": tiefer dunkler Hintergrund mit feinem
  Raster und Eckklammern, neue Kopfzeile mit kompakten Verbinden/Trennen-,
  Einstellungen- und Beenden-Knoepfen, eigene Tab-Leiste, Glas-Karten im Postfach
  mit Cyan-Kante und neu gestaltete Monitor-Leiste
- Das bisherige Design liegt gesichert unter `docs/design-alt-2026-12/`

## 1.3.22

- HAMNET: 1:1-Chat ruft immer direkt ohne Digipeater-Weg; eine gelernte Mesh-Route
  oder ein eingetragener Weg wird auf HAMNET ignoriert
- Postfach: Internet-Mail an E-Mail-Adressen wie `dl4qb@darc.de` (Kurzform
  `dl4qb@darc` wird zu `dl4qb@darc.de`) wird ueber den Mail-Forwarder an das
  Internet-Gateway geschickt (Betreff intern `[GATEWAY] Adresse: Betreff`)

## 1.3.21

- Hinweistoene laufen ueber die Medienlautstaerke statt ueber die
  Benachrichtigungslautstaerke; damit sind sie auch bei "Nicht stoeren" oder
  stummgeschaltetem Benachrichtigungs-Stream hoerbar
- Bei erkanntem USB-Audio bleiben die Toene weiterhin auf dem Telefonlautsprecher

## 1.3.20

- Convers: Bei offener Tastatur bleiben Eingabefeld und geschriebener Text sichtbar
  (die Umschalter Chat/Rundruf/Convers werden wie die Hauptumschalter ausgeblendet,
  damit das Eingabefeld nicht zusammengedrueckt wird)
- Dezente, gut wahrnehmbare Hinweistoene bei neuen Nachrichten: unterschiedliche
  Tonfolgen fuer Chat, Rundruf, Convers und Post; sie spielen auch bei geoeffneter App
- Bei erkanntem USB-Audio (Digirig/Funkgeraet) werden die Toene auf den
  Telefonlautsprecher umgeleitet; abschaltbar unter Einstellungen ->
  **Toene bei neuen Nachrichten**

## 1.3.18

- Rundruf und Convers: Nachrichten werden je Absender in eigener Farbe dargestellt
  (farbiger Hintergrund, linke Farbkante und farbiger Absender wie in gnos-ng)

## 1.3.17

- 1:1-Chat: Nachrichtenfeld jetzt ueber die volle Breite und mehrzeilig (bis 5 Zeilen,
  waechst mit dem Text); Datei- und Senden-Knopf stehen darunter

## 1.3.16

- **Beenden**-Knopf in der Kopfzeile leicht rot hinterlegt und rot umrandet, damit er
  deutlicher von Verbinden/Trennen unterscheidbar ist

## 1.3.15

- Mesh-HELLO auf HAMNET nennt jetzt direkt gehoerte Gateways als bidirektionale Nachbarn
  (z. B. `+DL4QB-2/9`) und wird waehrend der Verbindung alle 200 s erneuert; dadurch
  erscheint die App im Mesh-Routing der Gegenstelle und andere Stationen lernen die Route
  ueber das Gateway. Auf Funk bleibt das minimale HELLO ohne Tastliste.

## 1.3.14

- **Chat aus MHeard** verbindet jetzt immer den Basisruf (SSID 0), auch wenn die gehoerte
  Station mit einer anderen SSID (z. B. `DL1ABC-7`) in der Liste steht; damit keine
  Fehlverbindungen zu einer nicht erreichbaren SSID

## 1.3.13

- Update wieder direkt in der App: Download mit Fortschritt, Pruefung von Groesse, SHA-256,
  Paketname und Version sowie Installation ueber PackageInstaller im Hintergrund (kein
  Browser-Download); einmalige Freigaben fuer "Unbekannte Apps installieren" und "Alle
  Dateien lesen und schreiben" werden bei Bedarf abgefragt, Browser nur noch als Rueckfall
- **App beenden** jetzt direkt in der Kopfzeile neben Verbinden/Trennen (statt unten in den
  Einstellungen)
- Dauerhaftes Debug-Protokoll fuer Fehlersuche (Start, Verbindung, Update-Ablauf,
  unerwartete Ausnahmen) mit Rotation; Teilen ueber Zahnrad -> Programm ->
  **Debug-Protokoll teilen**

## 1.3.12

- Mesh-HELLO auf HAMNET mit Takt-Hinweis (`v`-Flag), damit gnos-ng die App nicht als
  Altstation ohne Taktangabe einstuft und den gemeinsamen HAMNET-Takt nicht dauerhaft
  auf 200 s festhaelt; auf Funk bleibt das minimale HELLO ohne Takt-Hinweis

## 1.3.11

- 1:1-Chat: Der Basisruf (SSID 0) wird zusaetzlich zur eigenen SSID als Chat-Adresse
  angenommen; `c DL4ABC` ohne SSID erreicht die Station ueber ihren Basisruf
- Automatischer Digipeater-Weg aus passiv gehoerten Mesh-HELLO-Routen (auch zwischen
  UKW und HAMNET); ein manuell eingetragener Weg hat weiter Vorrang
- Hinweis im Chat, wenn eine Mesh-Route genutzt wird; ohne Antwort probiert die App
  die naechste bekannte Route und meldet das

## 1.3.10

- **App beenden** beendet jetzt auch den App-Prozess endgueltig (zusaetzlich zu sauberem Trennen
  der Funkverbindung, Stoppen des Dienstes, Entfernen der Benachrichtigungen und des Tasks)

## 1.3.9

- Neuer Knopf **App beenden** in den Einstellungen unter **Programm**: trennt eine bestehende
  Funkverbindung sauber (PTT loesen, Sitzungen und Dienst schliessen) und beendet gnos mobile
  vollstaendig samt Benachrichtigungen und Eintrag in der Uebersicht

## 1.3.8

- Update wieder ueber Browser-Download und Android-Paketinstallation: die Selbst-Installer-Rechte
  (`REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`) wurden entfernt, damit Google
  Play Protect die App nicht mehr als schaedliche App einstuft; alte APK-Dateien werden weiterhin
  vorher aufgeraeumt
- 1:1-Chat: kein fest vorbelegter Digipeater-Weg mehr; `DL4QB-2` steht nur noch als grauer Hinweis
  im leeren Feld und wird nur genutzt, wenn der Nutzer ihn eintraegt
- Update-Anzeige: nach dem Start des Browser-Downloads fuehrt der Hinweis durch die Installation
  (Datei oeffnen, Paketinstallation, Aktualisieren)

## 1.3.7

- Testversion zur erneuten Pruefung des Browser-Updatewegs ohne schaedliche-App-Meldung
  (Funktionsumfang wie 1.3.6).

## 1.3.6

- Update wieder ueber Browser-Download und System-Paketinstallation: Selbst-Installer-Rechte
  (`REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`) entfernt, damit Google Play
  Protect die App nicht mehr als schaedliche App einstuft; alte APK-Dateien werden weiterhin
  vorher aufgeraeumt
- 1:1-Chat: kein fest vorbelegter Digipeater-Weg mehr (`DL4QB-2` nur noch als grauer Hinweis);
  der Nutzer kann ihn bei Bedarf selbst eintragen

## 1.3.5

- Icom IC-9700 als Funkgeraet ergaenzt: CI-V-Adresse A2, 19200 Bd, CP210x CAT-Port A,
  USB-Audio, PTT ueber CI-V; Hinweis auf DATA MOD = USB und USB SEND = USB (B) DTR

## 1.3.4

- Neue Mail: Empfaengerfeld ist leer (kein vorbelegtes `DL4QB-2`); als grauer Hinweis steht nur
  das Grundrufzeichen ohne SSID

## 1.3.3

- **Media:** Auf CSL/Server geloeschte Bilder werden beim naechsten "Abholen"/"Alle abholen"
  auch auf dem Handy entfernt (Tombstones der IMGSYNC-Liste)
- **Kopfbereich:** gnos-ng-Logo und Schriftzug deutlich groesser und praesenter

## 1.3.2

- **Media auf Funk:** "Abholen" holt die letzten 2 Bilder statt nur eines (nur auf Knopfdruck,
  bereits vorhandene werden uebersprungen); lokal werden bis zu 2 Bilder in Dateien gehalten
- **Media per HAMNET:** "Alle abholen" holt alle Bilder der Media-Pinnwand (nur auf Knopfdruck);
  lokale Ablage als `media/index.dat` + `media/<id>.bin`, weiterhin ohne Datenbank
- Media-Ansicht zeigt alle gespeicherten Bilder untereinander mit Vorschau und Beschriftung

## 1.3.1

- Convers-Ansicht und Rundruf scrollen jetzt zuverlaessig zur neuesten Zeile unten
  (umgekehrte Liste mit fester Verankerung am Ende); kein manuelles Scrollen mehr noetig

## 1.3.0

- **Convers direkt:** Reiter verbindet sich automatisch (und per Knopf) ueber DL4QB-2 mit dem
  Convers-Raum DL4QB-11 und meldet sich im Ping-Pong-Kanal 262 an (wie Weboberflaeche am PC);
  Raum-/Ping-Pong-Zeilen werden angezeigt, Senden und /quit ueber die offene Raumverbindung
- **gnos-ng-Logo** oben im Kopfbereich sichtbar
- **1:1-Chat:** Digipeater-Weg mit DL4QB-2 vorbelegt und auf Funk standardmaessig genutzt
  (ueberschreibbar); Liste "Verbindungen" mit farblicher Hervorhebung verbundener Stationen;
  MHeard-Chat verbindet sofort ueber DL4QB-2
- **Media:** neuer Reiter mit "Abholen" (nur letztes Bild, nur auf Knopfdruck, max. eines lokal),
  "Bild senden" (lokale Kompression auf max. 6 KB WebP, 640x480 adaptiv) und Vorschau; Ablage in
  Dateien (media_last.bin/media_last.dat), keine Datenbank; GNOS/1 IMGSYNC (LIST/GET, Push-Bundle)
- **Rundruf:** neueste Zeile steht sofort unten sichtbar
- **Einstellungen:** Bake-Schalter entfernt (Bake immer aktiv); Benachrichtigungen fuer Post,
  1:1-Chat, Convers und Rundruf mit einem Schalter (Standard an); "Senden ueber Funk erlauben"
  standardmaessig an; **Yaesu FT-991A** als Geraet (CAT 4800 Bd Enhanced, PTT Standard-Port
  DTR/RTS) hinzugefuegt
- **Postfach:** Knopf "Gesendet" mit eigener Ansicht der gesendeten Mails

## 1.2.0

- **Rundruf nachholen:** Beim Verbinden der Schnittstelle (kurz nach "Verbunden", erster
  Verbindungsversuch) und per Knopf "Nachholen" werden verpasste Rundrufe der letzten 24 Stunden
  von der Server-Mailbox (`<Grundruf Forwarder>-10`) abgeholt und ergaenzt (BCSYNC wie gnos-ng,
  nachgeholte Eintraege mit "↺" markiert, vorhandene bleiben unveraendert, Ablage weiter als
  Datei ohne Datenbank)
- **Convers-Modus:** eigener Reiter mit Einladung/Annehmen/Ablehnen, Kanal, Mitgliedern, Thema,
  Nachrichten, Aktionen, privaten Nachrichten und Befehlen (/me, /topic, /who, /msg, /join,
  /nick, /leave); Verlauf lokal in Datei
- Protokoll- und Unit-Tests fuer BCSYNC und Convers (auch Interop gegen gnos-ng)

## 1.1.25

- Abschlussversion der Update-Umstellung: In-App-Download und Installation ueber
  PackageInstaller, geduldiges Warten auf die Android-Pruefung (bis zu einer Minute),
  Aufraeumen alter gnos-APK-Dateien vor jedem Update und automatische Fortsetzung nach den
  einmaligen Freigaben; Anleitung entsprechend aktualisiert

## 1.1.24

- Testversion zur zweiten Pruefung des Update-Ablaufs mit Downloads-Cleanup und zwei
  Freigaben (Funktionsumfang wie 1.1.23).

## 1.1.23

- Testversion zur Pruefung des Update-Ablaufs mit Downloads-Cleanup und zwei Freigaben
  (Funktionsumfang wie 1.1.22).

## 1.1.22

- Nach der ersten einmaligen Freigabe wird nun zuverlaessig die zweite Freigabe
  ("Alle Dateien lesen und schreiben") angefragt und danach das Update fortgesetzt

## 1.1.21

- Testversion zur Pruefung des Update-Ablaufs mit Downloads-Cleanup (Funktionsumfang wie 1.1.20).

## 1.1.20

- Alte gnos-APK-Dateien im oeffentlichen Downloads-Ordner werden vor jedem Update
  tatsaechlich geloescht; dafuer einmalige Freigabe "Alle Dateien lesen und schreiben"
  ab Android 11 (Android 8-10 brauchen sie nicht); app-eigene APK-Reste werden immer entfernt,
  waehrend des Updates bleibt nur die gerade geladene APK erhalten
- Anleitung um die zweite einmalige Freigabe ergaenzt

## 1.1.19

- Testversion zur Pruefung des Update-Ablaufs auf dem Geraet (Funktionsumfang wie 1.1.18).

## 1.1.18

- Anleitung fuer das In-App-Update ohne Browser ueberarbeitet (einmalige Freigabe
  "Unbekannte Apps installieren", Wartezeit bei der Android-Pruefung, Browser als Rueckfall)
- Laufende Installation wird bei einem Konfigurationswechsel der App nicht mehr abgebrochen
- Alte gnos-APK-Dateien werden vor dem Update aufgeraeumt: app-eigene Bestaende sofort,
  alte Dateien im Downloads-Ordner ueber Androids einmalige Loeschbestaetigung; waehrend
  des Updates bleibt nur die gerade geladene APK erhalten

## 1.1.17

- In-App-Update: Freigabe "Unbekannte Apps installieren" wird nach der Rueckkehr aus den
  Android-Einstellungen zuverlaessig erkannt und das Update automatisch fortgesetzt
- Release-Skript wartet bei der Gegenprobe auf den GitHub-CDN-Cache

## 1.1.16

- Testversion zur Pruefung des neuen In-App-Updates (Funktionsumfang wie 1.1.15).

## 1.1.15

- In-App-Update wieder direkt in der App: laedt die neue APK mit Fortschritt, prueft
  Groesse, SHA-256, Paketname und Version und installiert sie ueber eine
  PackageInstaller-Sitzung; vorher wird wie gewohnt die Funkverbindung getrennt
- Wartet geduldig auf Androids Play-Protect-Pruefung (kann auf Geraeten mit defektem
  Play-Protect-Dialog bis zu einer Minute dauern) und bricht nicht mehr vorzeitig ab;
  Status und Abbrechen-Knopf im Hinweisstreifen, Browser-Download bleibt als Rueckfall
- Einmalige Freigabe "Unbekannte Apps installieren" fuer gnos mobile wird bei Bedarf
  direkt aus dem Hinweisstreifen heraus geoeffnet und das Update danach automatisch
  fortgesetzt

## 1.1.14

- Testversion zur zweiten Prüfung des Update-Ablaufs (Funktionsumfang wie 1.1.13).

## 1.1.13

- Testversion zur erneuten Prüfung des Update-Ablaufs (Funktionsumfang wie 1.1.12).

## 1.1.12

- Testversion zur Prüfung der Aktualisierung von 1.1.11 auf 1.1.12.
  Funktionsumfang und Verhalten entsprechen 1.1.11.

## 1.1.11

- Update-Download verwendet den versionsbezogenen Dateinamen (`gnos-mobile-<version>.apk`) statt
  `gnos-mobile.apk`, damit keine Kollision oder Hänger mit einer bereits im Downloads-Ordner
  liegenden alten Datei entstehen; app-eigene APK-Reste werden vor dem Download bereinigt

## 1.1.10

- Monitor zeigt eingeklappt die letzten **3 Zeilen** (feste Höhe) und scrollt ausgeklappt bei jedem
  neuen Eintrag – auch über 500 Einträge hinaus – zuverlässig ans Ende
- Automatische Mail-Warteschlange: bei bereiter Schnittstelle prüft ein Timer alle **60 Sekunden**
  auf fehlgeschlagene ausgehende Mails und versucht bis zu **5 Mal** erneut (keine Versuche
  verbraucht ohne Verbindung/bei Sendesperre; neuer Zyklus bei manuellem **Erneut senden** oder
  App-Start)

## 1.1.9

- AX.25-Timer an PC/CSL angeglichen: UKW nutzt `T1=8 s`, `T2=1,5 s` (mit DCD-Wartezeit), `T3=180 s`
  und längeres TX-Overhead; HAMNET nutzt ein eigenes TCP-Profil (`T1=3 s`, `T2=50 ms`, `T3=60 s`,
  `maxframe=7`) – weniger unnötige Einzel-`RR`s und keine vorzeitige Fensterhalbierung mehr
- Paketfragmentierung reduziert: aufeinanderfolgende Sendungen (`HELLO`+Chat, `FDATA`+`FEND`,
  `MAILB`+`MAILEND`) werden gebündelt und offene Restpakete in der Sendeschlange bis `paclen`
  aufgefüllt
- Einstellbarer **NF-Empfangspegel** (`1..200 %`, Vorgabe `100 %`) unter **Einstellungen** für
  Funk-Schnittstellen mit Live-Wirkung ohne Verbindungsabbruch sowie Live-Pegelanzeige aus Direwolf
  (Median/Maximum der letzten 10 Pakete, Ziel `~50`)
- Auf empfangene Mails kann im Postfach direkt über **Antworten** geantwortet werden (`Re:`-Betreff
  und zitierter Klartext ohne Anhang-Rohdaten)

## 1.1.8

- Update-Ablauf ohne Selbst-Installer-Berechtigungen (`REQUEST_INSTALL_PACKAGES`,
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION`) und ohne internen APK-Downloader: Google Play Protect
  bewertet die App dadurch als sicher (`SAFE`) statt als „Schädliche App blockiert“
- Ein Tipp auf **Aktualisieren** trennt bei Bedarf die Verbindung und öffnet direkt den
  offiziellen Download von GitHub im Browser; danach über die Datei → **Paketinstallation** →
  **Aktualisieren** einspielen (keine Sonderfreigabe für gnos mobile mehr nötig)

## 1.1.7

- Berechtigung `UPDATE_PACKAGES_WITHOUT_USER_ACTION` wieder aufgenommen, damit Google Play
  Protect die App beim lokalen Scan nicht fälschlich als schädlich einstuft (Verdict 0 statt 13)

## 1.1.6

- Start des System-Paketinstallers vereinfacht (ohne `<queries>`, `queryIntentActivities` und
  veraltetes `ACTION_INSTALL_PACKAGE`), damit Play Protect die App sauber bewertet

## 1.1.5

- In-App-Update startet direkt den Android-System-Paketinstaller statt einer eigenen
  Installationssitzung; dadurch stürzt der Google-Play-Protect-Dialog auf Android 13 nicht mehr
  ab und die App bleibt nicht hängen
- Nach Abbruch oder Rückkehr aus dem Systemdialog wird „Verbinden“ sofort wieder freigegeben
- Nicht mehr benötigte Berechtigung `UPDATE_PACKAGES_WITHOUT_USER_ACTION` entfernt

## 1.1.4

- Wenn Androids In-App-Installationsdialog beim Update hängen bleibt, erklärt die App den
  funktionierenden APK-Download und die Bestätigung im Paketinstaller; der Hinweis kommt nach
  30 statt 120 Sekunden

## 1.1.3

- Testversion zur Prüfung der In-App-Aktualisierung von 1.1.2 auf 1.1.3.
  Funktionsumfang und Verhalten entsprechen 1.1.2.

## 1.1.2

- Antwortet Android bei einem Update nicht, beendet gnos mobile seine Installationssitzung
  und bietet den Download der passenden APK im Browser an.

## 1.1.1

- Testversion zur Prüfung der In-App-Aktualisierung von 1.1.0 auf 1.1.1.
  Funktionsumfang und Verhalten entsprechen 1.1.0.

## 1.1.0

- Die App meldet eine neue Version auf GitHub und installiert sie mit einem Tipp; Groesse und
  SHA-256 des Downloads werden geprueft, vor der Installation wird die Verbindung getrennt
- Die Suche ist unter Einstellungen -> Programm abschaltbar
- Verbinden bleibt gesperrt, solange die Android-Installation offen ist. Eine ausstehende
  Bestätigung lässt sich in der App oder nach zwei Minuten automatisch abbrechen.

## 1.0.0 (erste Veroeffentlichung)

- Monitor des Verkehrs auf der Schnittstelle
- Postfach: Mail an den Forwarder senden und abholen, Anhaenge bis 50 kB, Fortsetzen abgebrochener
  Uebertragungen, erneut senden, Ausweichen auf die zuletzt gehoerte GNOS-Station
- Chat 1:1 mit Dateien bis 50 kB, Rundrufe, Digipeater-Wege
- MHeard-Liste (nur selbst Gehoertes), Bake "QRV mobil" alle 15 Minuten, stille Benachrichtigungen
- Schnittstellen: Digirig Lite, Icom IC-7100, HAMNET; IC-7300 und IC-705 vorbereitet, nicht am Geraet erprobt
