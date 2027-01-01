# gnos mobile

**Funk, der Spaß macht – direkt vom Handy.** Mit **gnos mobile** schreiben Sie Mails, chatten
privat oder mit allen zusammen, verschicken Bilder und Dateien – **ohne Internet und ohne
Mobilfunknetz**, einfach über Ihr Funkgerät. Die App ist der kleine, schlanke Bruder von
[gnos-ng](https://github.com/DL4QB/gnos-ng) für den PC.

> ## 📬 DB0SEP ist die Mailbox — gnos mobile ist dafür vorkonfiguriert
>
> **DB0SEP ist die zentrale Mailbox und der Mailserver im Netz.** gnos mobile ist ab Werk auf die Zusammenarbeit mit **DB0SEP** eingestellt: Der Mail-Forwarder **`DL4QB-2`** ist bereits voreingestellt.
>
> **Fast nichts manuell konfigurieren:** Im Wesentlichen nur das eigene **Rufzeichen** eintragen und verbinden — **Mailbox/Postfach, Mail-Abholung, Rundrufe, Medien-Pinnwand und Convers** arbeiten mit **DB0SEP** als eigentlicher Mailbox zusammen.

> ### ℹ️ Hinweis zu MeshCom
>
> gnos mobile ist kein weiterer MeshCom-Client, sondern Teil der netzübergreifenden GNOS-Kommunikations- und Experimentierplattform, in der MeshCom ein fester Bestandteil ist. Die reine MeshCom-Nutzung ist möglich, jedoch funktional eingeschränkt. In der Chat-Ansicht können Sie **MeshCom Live** der Server-Mailbox (Gruppen `*` und `262`) lesend mitlesen; gesendet wird über die GNOS-Station. Sein volles Potenzial entfaltet gnos mobile über regionale UKW-Verbindungen und insbesondere über HAMNET (auch via DARC-VPN).

> **🌐 HAMNET per VPN nutzen:** Du kannst das HAMNET auch ganz simpel per VPN nutzen — ohne eigene HAMNET-Richtfunkanbindung. Die Einrichtung unter **[vpn.hamnet.network/w/](https://vpn.hamnet.network/w/)** funktioniert ganz unkompliziert über deinen **DARC-Login**.
>
> **📄 HAMNET auf dem Smartphone – Einsteiger-Anleitung (PDF):** [Android und iPhone mit WireGuard und DARC-Zugang (PDF)](HAMNET_auf_dem_Smartphone.pdf)
>
> **🖥️ PC-Version:** [gnos-ng auf GitHub](https://github.com/DL4QB/gnos-ng) – der große Bruder für Linux, Raspberry Pi und Windows.

<img src="docs/img/gnos-mobile-ic705-portable.jpg" width="760" alt="gnos mobile mit Icom IC-705 im Portabelbetrieb auf 144.950 MHz">

> ## ⬇ [App herunterladen (gnos-mobile.apk)](https://github.com/DL4QB/gnos-mobile/releases/latest/download/gnos-mobile.apk)
>
> Sie sitzen am PC? Scannen Sie diesen Code mit der Handy-Kamera:
>
> <img src="docs/img/qr-download.png" width="200" alt="QR-Code zum Download">
>
> **Schon installiert?** [Neue Version einspielen](#updates-installieren)

---

## Alternative: Installation über Google Play

Wer die APK nicht installieren möchte, kann **gnos mobile** über Google Play beziehen –
dann kommen auch die Updates automatisch über den Play Store.

**So funktioniert es:**

1. **Als Tester anmelden:** [Formular ausfüllen](https://docs.google.com/forms/d/e/1FAIpQLSdz10thZ3gzvH5s0tJ1sdYovD3Pe9sszjsJ3JbDlKeNzIKZDQ/viewform)
   und dort die **Google-/Play-Store-E-Mail-Adresse** angeben.
2. **Auf Freischaltung warten:** Erst danach ist die App im Play Store sichtbar.
3. **Installieren:** [Play-Store-Link öffnen](https://play.google.com/apps/internaltest/4701569856188028058)
   oder diesen QR-Code scannen:

<img src="docs/img/qr-playstore.png" width="200" alt="QR-Code zur Play-Store-Installation (nur nach Freischaltung als Tester)">

> **Wichtig:** Der Play-Store-Weg funktioniert nur mit der E-Mail-Adresse, die über das
> Formular angemeldet und als Tester freigeschaltet wurde. Danach erhalten Sie die App
> inklusive Updates direkt über Google Play.

## Das kann die App

| | |
|---|---|
| **Postfach** | Mails schreiben, senden, abholen – mit Anhängen bis 10 kB; an E-Mail-Adressen wie `name@darc.de` auch über das Internet-Gateway. Gesendete Mails im eigenen Ordner. |
| **Chat 1:1** | Direkt mit einer Station schreiben, Textdateien (10 kB) und Sprachnachrichten (max. 15 s) austauschen. Die App sucht die Route automatisch per DSR und bevorzugt dabei den Forwarder; ein manueller Digipeater-Weg ist nicht mehr nötig. Standardmaessig nutzt sie dafuer **Relay (Knotenkette)** (abschaltbar in den Einstellungen): der Chat wird ueber mehrere Knoten hop-by-hop aufgebaut; faellt das aus, greift automatisch der bisherige Weg. |
| **Rundruf** | Eine Nachricht an alle, die zuhören. Verpasste Rundrufe holt die App auf Wunsch von der Server-Mailbox nach. |
| **MeshCom Live** | Lesend die MeshCom-Nachrichten der Gruppen `*` und `262` von der Server-Mailbox mitlesen – automatisch alle 5 Minuten und per „Nachholen“, ohne Senden und ohne Datenbank. |
| **Mesh-Routing** | Dynamische Verbindungsgrafik der bekannten Nachbarn, Routen und gestörten Links unter **Mehr → Mesh-Routing**. |
| **Convers** | Der Konferenz-Kanal: ein Tipp, und die App verbindet sich über `DL4QB-2` direkt in Kanal 262. |
| **Media** | Bilder und Sprachnachrichten anschauen, aufnehmen und senden: auf Funk die letzten 2 Medien, per HAMNET alle – immer nur auf Knopfdruck. |
| **MHeard & Monitor** | Wer ist zu hören? Und was geht gerade über den Äther? |

Dazu: **Bake** automatisch alle 15 Minuten, **Benachrichtigungen und dezente Hinweistöne** für
Post, Chat, Rundruf und Convers, **Ausweichstation** bei nicht erreichbarem Forwarder,
**fortsetzbare Mails** und ein **In-App-Update** ohne Browser.

## Was Sie brauchen

- Ein **Android-Handy ab Android 8** (z. B. Samsung, Xiaomi, Pixel …).
- Ein **Funkgerät** – eines davon:

  | Funkgerät | Zusätzlich nötig |
  |---|---|
  | **fast jedes FM-Funkgerät (UKW)** | Digirig Lite und das passende Funkkabel |
  | **Icom IC-7100** | USB-Kabel und OTG-Adapter |
  | **Icom IC-705** | USB-Kabel und OTG-Adapter · *noch nicht am Gerät erprobt* |
  | **Icom IC-7300** | USB-Kabel und OTG-Adapter · *noch nicht erprobt*, nur KW/6 m/4 m, kein 2 m |
  | **Icom IC-9700** | USB-Kabel und OTG-Adapter · *noch nicht am Gerät erprobt* |
  | **Yaesu FT-991A** | USB-Kabel und OTG-Adapter · *noch nicht am Gerät erprobt* |

- Ein **Kabel**, das Daten überträgt (kein reines Ladekabel), und ein **OTG-Adapter** für die
  Ladebuchse des Handys.
- Ihre **Amateurfunkgenehmigung** zum Senden. Ohne Genehmigung dürfen Sie nur zuhören.

> **Kein Funkgerät zur Hand?** Kein Problem – die App läuft auch **nur über HAMNET** im Internet
> bzw. Amateurfunknetz. Siehe [HAMNET (freiwillig)](#hamnet-freiwillig).

## In drei Schritten loslegen

1. **Installieren:** [App herunterladen](#installation-schritt-für-schritt) und die APK öffnen.
2. **Anschließen:** [Funkgerät mit dem Handy verbinden](#funkgerät-anschließen).
3. **Einrichten:** [Rufzeichen eintragen, Funkgerät wählen, „Verbinden“](#erste-einrichtung).

Fertig! Schon können Sie die erste Mail schreiben – oder einfach mal reinhören.

## Installation, Schritt für Schritt

Die Bilder stammen von einem Samsung-Handy mit Android 13. Auf anderen Handys sehen die Fenster
etwas anders aus, die Reihenfolge bleibt gleich. Tippen Sie immer auf das **rot Eingerahmte**.

### 1. Datei herunterladen

Tippen Sie auf
[**App herunterladen**](https://github.com/DL4QB/gnos-mobile/releases/latest/download/gnos-mobile.apk)
oder scannen Sie den APK-QR-Code oben. Chrome fragt **„Die Datei könnte schädlich sein“** – das ist bei
Apps außerhalb des Play Store normal. Tippen Sie auf **„Trotzdem herunterladen“**.

<img src="docs/img/install-01-trotzdem-laden.png" width="320">

### 2. Heruntergeladene Datei antippen

Tippen Sie oben auf **„Öffnen“**. Ist der Hinweis weg: Chrome → drei Punkte → **Downloads** →
`gnos-mobile.apk` antippen.

<img src="docs/img/install-02-datei-antippen.png" width="320">

### 3. „Öffnen mit“: Paketinstallation wählen

Nehmen Sie **„Paketinstallation“** (das Symbol mit dem Android-Männchen) und danach **„Nur diesmal“**.

<img src="docs/img/install-03-oeffnen-mit.png" width="320">

### 4. Chrome fragen lassen: „Einstellungen“

Chrome darf noch keine Apps installieren. Tippen Sie auf **„Einstellungen“**.

<img src="docs/img/install-04-blockiert.png" width="320">

### 5. Schalter bei „Chrome“ einschalten

Suchen Sie in der Liste **Chrome** und schalten Sie **nur** den Schalter rechts daneben ein.
Steht in Schritt 4 ein anderer Name (z. B. Samsung Internet), schalten Sie diesen ein.

<img src="docs/img/install-05-chrome-einschalten.png" width="320">

### 6. „Installieren“ antippen

<img src="docs/img/install-06-installieren.png" width="320">

### 7. Google Play Protect: „App scannen“

Google kennt die App noch nicht – das ist **keine** Virenwarnung. Tippen Sie auf **„App scannen“**,
warten Sie kurz und tippen Sie dann auf **„Installieren“**.

<p>
<img src="docs/img/install-07-play-protect.png" width="300">
<img src="docs/img/install-07b-sicher.png" width="300">
</p>

### 8. Fertig!

Tippen Sie auf **„Öffnen“**. Die App heißt **gnos mobile** und hat ein Funkmast-Symbol.

<img src="docs/img/install-08-fertig.png" width="320">

### 9. Zur Sicherheit: Chrome wieder sperren

**Einstellungen → Apps → drei Punkte → Spezieller Zugriff → Unbekannte Apps installieren** –
Schalter bei **Chrome** wieder aus.

> **Entwickleroptionen und USB-Debugging** brauchen Sie weder für die Installation noch für
> Updates. Beides kann ausgeschaltet bleiben.

## Funkgerät anschließen

**Zuerst alles zusammenstecken, dann die App einrichten.** Die Bilder dazu sind Zeichnungen.

### Icom IC-7100

<img src="docs/img/kabel-ic7100.png" width="320">

1. **OTG-Adapter** in die Ladebuchse des Handys, **USB-Kabel** hinein, anderes Ende in die
   **USB-Buchse** des Funkgeräts.
2. Funkgerät einschalten. Im Menü **SET → Connectors** nur diese Werte prüfen:

   | Menüpunkt | Einstellung |
   |---|---|
   | DATA MOD | **USB** |
   | DATA OFF MOD | MIC,ACC |
   | USB MOD Level | 20 % |
   | ACC/USB Output Select | **AF** |
   | ACC/USB AF Level | 50 % |
   | CI-V Baud Rate | **19200** |
   | CI-V Address | **88h** |

   Der IC-7100 hat keinen Menüpunkt „USB SEND“. In der App unter **Einstellungen** bei
   gewähltem IC-7100 auf **„DATA MOD / USB SEND prüfen“** tippen; die App liest DATA MOD per CI-V
   und setzt es auf Wunsch mit **„Per CI-V auf USB stellen“** zurück.

3. Am Gerät **FM-D** wählen (FM, dann DATA), **Time-Out Timer** einschalten, **kleine
   Sendeleistung** und die Frequenz der Gegenstelle einstellen.

### Digirig Lite (für fast jedes FM-Funkgerät)

<img src="docs/img/kabel-digirig.png" width="320">

1. **Digirig Lite** in die Ladebuchse stecken (bei Bedarf mit Adapter).
2. Das passende **Funkkabel** zwischen Digirig und **Mikrofon-/Datenbuchse** des Funkgeräts.
3. Funkgerät einschalten: **FM**, kleine Sendeleistung, Frequenz der Gegenstelle,
   Sendezeitbegrenzung an.
4. Am Handy **„Nicht stören“** einschalten – sonst könnte ein Klingelton das Funkgerät auf Sendung
   schalten.

### Icom IC-705, IC-7300 und IC-9700

Wie IC-7100 mit dem USB-Kabel des Geräts verbinden. CI-V-Adresse: **A4h** (IC-705), **94h**
(IC-7300), **A2h** (IC-9700, 19200 Bd). In der App unter **Einstellungen** bei gewähltem Gerät
**„DATA MOD / USB SEND prüfen“** antippen: Die App liest die Menüwerte per CI-V, warnt bei
**DATA MOD ≠ USB** oder **USB SEND = OFF** und kann beides per **„Per CI-V auf USB stellen“**
korrigieren (mit Rückleseprüfung). Bei IC-9700 und IC-705 ist **USB SEND = USB (B) DTR** sinnvoll,
beim IC-7300 **DTR**; für die CI-V-Tastung der App ist vor allem **DATA MOD = USB** wichtig.
Alle drei sind **noch nicht am Gerät erprobt**.

### Yaesu FT-991A

Per USB-Kabel mit dem Handy verbinden. Das Gerät erscheint als USB-Audio- und als zwei serielle
Anschlüsse (CP2105). In der App **Yaesu FT-991A** wählen; **4800 Bd** sind voreingestellt. Die App
sucht den CAT-Anschluss über `ID;` (Enhanced-Port) und tastet über den Standard-Port mit DTR/RTS.
Am Gerät einen Datenmodus (z. B. DATA-USB) wählen. **Noch nicht am Gerät erprobt.**

## Erste Einrichtung

Das machen Sie nur einmal – immer schön einen Schritt nach dem anderen.

### Schritt 1: App öffnen und Benachrichtigungen erlauben

Tippen Sie auf das Symbol **gnos mobile**. Fragt Android nach Benachrichtigungen, tippen Sie auf
**„Erlauben“** – so sehen Sie neue Post auch, wenn die App gerade nicht offen ist.

<img src="docs/img/start-01-benachrichtigungen.png" width="320">

### Schritt 2: Rufzeichen eintragen

Ins oberste Feld tippen und Ihr Rufzeichen mit Bindestrich und Zahl eingeben, z. B. `DL0XYZ-5`.
Die Zahl darf 0 bis 15 sein, **nicht 7** (die 7 ist für die Mail reserviert).

### Schritt 3: Mail-Forwarder und Funkweg

**`DL4QB-2`** ist schon eingetragen und passt für den Anfang. Nur wenn Ihre Post über eine andere
Station laufen soll, ändern Sie **„Mail-Forwarder“**. **„Weg zum Forwarder“** bleibt bei direkter
Verbindung leer; für Digipeater können Sie bis zu zwei Rufzeichen eintragen.

<img src="docs/img/setup-03-forwarder-steht-schon.png" width="320">

### Schritt 4: Funkgerät auswählen

Nach unten wischen und bei **„Schnittstelle“** Ihr Funkgerät antippen: **Digirig Lite**,
**IC-7100**, **IC-705**, **IC-7300**, **IC-9700** oder **Yaesu FT-991A**. (Anfangs ist HAMNET markiert.)

<img src="docs/img/setup-04-funkgeraet.png" width="320">

### Schritt 5: Einstellungen prüfen und speichern

- **„Senden über Funk erlauben“** ist schon **eingeschaltet**. Nur zum reinen Zuhören ausschalten.
  **Senden nur mit Amateurfunkgenehmigung!**
- **Bake:** läuft automatisch alle 15 Minuten.
- **Benachrichtigungen:** für Post, Chat, Convers und Rundruf – standardmäßig an.
- **Töne bei neuen Nachrichten:** dezente, unterschiedliche Tonfolgen für Chat, Rundruf,
  Convers und Post – standardmäßig an; sie laufen über die Medienlautstärke, damit sie auch
  bei „Nicht stören“ hörbar sind, und bei angeschlossenem USB-Audio über den
  Telefonlautsprecher.
- **NF-Sendepegel / TX-Delay:** Vorgaben **50 %** und **600 ms** passen meist.
- **CI-V/CAT:** bei Icom Baudrate (19200) und Adresse (88 IC-7100, 94 IC-7300, A4 IC-705,
  A2 IC-9700), bei Yaesu FT-991A **4800 Bd**. Bei Icom mit „DATA MOD / USB SEND prüfen“ die
  Menüwerte am Funkgerät prüfen und bei Bedarf per CI-V setzen lassen (Funkgerät per USB
  angeschlossen, Verbindung vorher trennen).

Danach auf **„Speichern“** tippen.

### Schritt 6: Akku-Optimierung abschalten

Wischen Sie zu **„Akku-Optimierung abschalten“**, tippen Sie darauf und erlauben Sie es im nächsten
Fenster (**„Zulassen“**). Sonst schläft die App im Hintergrund ein.

<p>
<img src="docs/img/setup-06-akku-knopf.png" width="300">
<img src="docs/img/setup-07-akku-zulassen.png" width="300">
</p>

### Schritt 7: Verbinden

Oben auf **„Verbinden“** tippen. Auf Nachfrage **Mikrofon** erlauben („Bei Nutzung der App“) und
die **USB-Gerätefreigabe** mit **„OK“** bestätigen.

Oben steht jetzt zum Beispiel **„IC-7100 • Verbunden“**. Fertig!

<img src="docs/img/start-05-verbinden.png" width="320">

> **Steht dort „Fehler: Kein USB-Audiogerät gefunden“?** Funkgerät an? Stecker fest? Datenkabel
> statt Ladekabel? Danach „Trennen“ und wieder „Verbinden“ tippen.

<img src="docs/img/hilfe-kein-usbgeraet.png" width="320">

## So bedienen Sie die App

Unten wechseln Sie zwischen vier Bereichen: **Postfach**, **Chat**, **MHeard** und **Media**;
der aktive Bereich ist cyan hervorgehoben. Der fünfte Punkt **Mehr** öffnet **Einstellungen** und
**App beenden**. Die Kopfzeile zeigt oben die Marke **gnos mobile**, darunter Rufzeichen und
Verbindungszustand (Punkt = verbunden), rechts **Verbinden/Trennen**. Über der Navigation zeigt
die Monitor-Leiste einzeilig das letzte Paket.

### Postfach

<img src="docs/img/bedienung-01-postfach.png" width="320">

- **Abholen:** fragt beim Forwarder nach neuer Post.
- **Neue Mail** (beschrifteter Knopf unten rechts): schreibt eine Mail. Das Feld **„An“** ist leer; als grauer Hinweis steht
  „Rufzeichen oder name@darc.de“. Eine Mail antippen, um sie zu lesen.
- **Internet-Mail:** Statt eines Rufzeichens eine E-Mail-Adresse eintragen, z. B.
  `dl1abc@darc.de` (die Kurzform `dl1abc@darc` wird zu `dl1abc@darc.de` ergänzt). Die App schickt die
  Mail über den Mail-Forwarder an das Internet-Gateway; Antworten aus dem Internet kommen als
  normale Mail im Postfach an.
- **Gesendet:** zeigt alle erfolgreich gesendeten Mails; mit **Eingang** zurück zur Hauptliste.
- Mails mit Anhang (bis 10 kB) lassen sich direkt öffnen, speichern und teilen.
- **Weiterleiten:** In einer geöffneten Mail den Knopf **Weiterleiten** tippen; Betreff
  (mit `Fwd:`) und Originaltext sind vorbelegt, ein Anhang wird mit übernommen. Nur der
  Empfänger wird neu eingetragen.
- **Links** in empfangenen Texten (Postfach, Chat, Rundruf, Convers und Media-Beschriftung)
  sind cyan unterstrichen und öffnen beim Antippen den Browser.
- **Chat:** Schreibt die Gegenstelle gerade, erscheint über dem Eingabefeld
  „✎ schreibt …“. Die App sendet dafür nur alle 10 Sekunden ein kurzes Signal.

Eine Mail schreiben:

<img src="docs/img/bedienung-03-neue-mail.png" width="320">

### Chat (1:1)

Im Bereich **Chat** oben **„Chat“** wählen, das Rufzeichen der Gegenstelle eintragen und
**„Öffnen“** tippen. Ein manueller Digipeater-Weg ist nicht mehr nötig: Die App wählt den Weg
automatisch aus den gehörten Mesh-Routen (FlexNet-artige Wegsuche), auch zwischen UKW und HAMNET.
Ist keine Route bekannt, fragt sie vor dem Verbindungsaufbau per DSR (RREQ) nach dem Weg und
bevorzugt die Antwort über den Forwarder; direkt im HAMNET gehörte Ziele werden weiterhin direkt
gerufen. Antwortet eine bekannte Route nicht (z. B. weil der Forwarder fehlt), verwirft die App
sie und sucht automatisch mit höherem TTL neu. Auf HAMNET meldet sie ihre direkt gehörten
Gateways im Mesh-HELLO und erneuert das HELLO während der Verbindung (auf Funk ebenfalls
regelmäßig), damit die Gegenstelle die Route kennt. Das Rufzeichen ohne SSID steht für den Basisruf
(SSID 0); die eigene SSID bleibt erhalten.

**Relay (Knotenkette)** ist standardmaessig aktiv (in den Einstellungen abschaltbar):
Dann versucht die App bei bekannten Mesh-Routen zuerst ein Relay ueber die
Zwischenknoten (jeder Abschnitt eine eigene AX.25-Verbindung, der Zielknoten
bestaetigt den Aufbau; der Nutzer sieht nur „Verbinden … Verbunden“). Scheitert
das oder unterstuetzt ein Knoten das Verfahren nicht, geht es automatisch mit dem
bisherigen Weg weiter. Dateien und Convers laufen in dieser Version nicht ueber Relay.

Darunter zeigen die **Verbindungen** alle bisherigen Gegenstellen. **Laufende Verbindungen sind
deutlich cyan hinterlegt** und mit einem grünen Punkt sowie **„Verbunden“** markiert, getrennte
bleiben sichtbar.

<img src="docs/img/bedienung-06-chat.png" width="320">

Im Chat können Sie schreiben, **Textdateien** (z. B. `.txt`, `.md`, `.csv`, `.log`; höchstens 10 kB) senden und empfangen (Papierklammer-Symbol)
sowie die Chat-Verbindung trennen (**Chat trennen**); der Pfeil sendet die Nachricht.
Bei einer Relay-Verbindung erscheint beim Antippen von Datei oder Mikrofon ein Hinweis, dass Dateien und Sprachnachrichten nur in einer direkten 1:1-Verbindung auf demselben Medium (HAMNET oder UKW) funktionieren; über Relay werden nur Textnachrichten übertragen.
Bei leerem Eingabefeld erscheint stattdessen ein **Mikrofonsymbol**: Damit nehmen Sie eine
**Sprachnachricht** von höchstens **15 Sekunden** auf (Restzeit und Fortschrittsbalken laufen mit,
am Limit wird automatisch gestoppt und gesendet; Codec2 3200 wie in Media). Gesendete und
empfangene Sprachnachrichten erscheinen als anklickbare Sprachblase mit Play/Stopp und Dauer; die
Übertragung nutzt die bestehende Chat-Dateiübertragung. Empfangene Sprachnachrichten lassen sich
weiterhin speichern oder teilen.

<img src="docs/img/bedienung-10-sprachnachricht.png" width="320"> Ein Tipp auf **Chat** bei einer Station in **MHeard** verbindet sofort (Route automatisch).

### Rundruf

<img src="docs/img/bedienung-07-rundruf.png" width="320">

Text schreiben und **Senden** – die neueste Zeile steht immer sofort unten sichtbar. Nachrichten
verschiedener Absender erscheinen in eigenen Farben (wie in der PC-Oberfläche). Über HAMNET
kann die Gegenstation einen Rundruf auch auf Funk aussenden.

**Rundrufe nachholen:** Beim Verbinden (kurz nachdem „Verbunden“ erscheint) und jederzeit per
**„Nachholen“** holt die App die Rundrufe der letzten **24 Stunden** von der Server-Mailbox
(`Grundruf des Forwarders` + `-10`, bei `DL4QB-2` also `DL4QB-10`). Vorhandene Einträge bleiben
unverändert, nachgeholte tragen ein **↺**. Alles liegt in einer einfachen Datei – keine Datenbank.

### MeshCom Live (nur lesen)

Im Bereich **Chat** stehen oben vier kompakte Reiter: **Chat**, **Rundruf**, **Convers** und **MeshCom**.
Der Reiter **MeshCom** zeigt die Nachrichten aus dem MeshCom-Live-Fenster der Server-Mailbox
(Gruppen `*` und `262`) – **nur lesend**, ohne Eingabefeld und ohne Senden-Knopf. Beim Verbinden
und danach automatisch **alle 5 Minuten** holt die App die letzten 3 Stunden von `DL4QB-10`
(`GNOS/1 MESHSYNC`, wie am PC); der Knopf **„Nachholen“** startet den Abgleich sofort. Nachgeholte
Zeilen tragen ein **↺**. Lokal bleiben die Einträge 6 Stunden in einer Datei – keine Datenbank.

<img src="docs/img/bedienung-12-meshcom.png" width="320">

### Convers (Kanal 262)

Der Reiter **„Convers“** verbindet sich – wie die Weboberfläche am PC – **direkt über `DL4QB-2`**
mit dem Convers-Raum (`DL4QB-11`) und meldet sich automatisch im Ping-Pong-Kanal **262** an.
Sobald die Schnittstelle verbunden ist, startet das beim Öffnen des Reiters von selbst; der Knopf
**„Convers verbinden (Kanal 262)“** startet erneut.

Einfach in die Eingabezeile schreiben. Nachrichten verschiedener Teilnehmer erscheinen in eigenen
Farben. Die neueste Zeile steht immer unten; **„Verlassen“** oder `/quit` beendet die Verbindung.
Nützliche Befehle:

| Befehl | Wirkung |
|---|---|
| `/join 262` | in Kanal 262 wechseln |
| `/pp` | Standardkanal (262) |
| `/gnos` | zurück in den lokalen Raum |
| `/list` | Kanäle und Teilnehmer anzeigen |
| `/who` | wer ist da |
| `/me <Text>` | Aktion |
| `/msg <Name> <Text>` | private Nachricht |
| `/quit` | Raum verlassen |

Eine Convers-Einladung einer anderen Station erscheint als Fenster mit **„Annehmen“** und
**„Ablehnen“**.

### Media (Bilder und Sprachnachrichten)

<img src="docs/img/bedienung-11-media.png" width="320">

Der Bereich **„Media“** holt Bilder und Sprachnachrichten aus der Media-Pinnwand der
Server-Mailbox – **nur auf Knopfdruck**, nie automatisch:

Die drei Aktionen **„Abholen“**, **„Bild“** und **„Audio“** stehen gleichwertig nebeneinander;
  der Hinweis darunter nennt die jeweilige Wirkung.

- **„Abholen“** holt auf Funk die **zwei neuesten Medien**, per **HAMNET** dürfen **alle** Medien
  geholt werden; auf dem Handy bleiben auf Funk die letzten 2 Medien gespeichert (Dateien, keine
  Datenbank). Bereits vorhandene Bilder werden nicht erneut geladen.
- **Gelöschte Bilder:** Wird ein Bild auf CSL/der Server-Mailbox gelöscht, entfernt der nächste
  Druck auf „Abholen“ es auch auf dem Handy. Bei HAMNET verschwinden auch Bilder, die der Server
  nicht mehr führt (auch wenn keine Löschmeldung mehr vorliegt).
- **„Kamera“** öffnet die eingebaute Kamera; das Foto wird wie ein ausgewähltes Bild **lokal auf höchstens 6 KB** komprimiert und vor dem Senden angezeigt.
- **„Bild“** öffnet die Galerie und komprimiert das Bild **lokal auf höchstens 6 KB**
  (WebP, max. 640×480). Danach zeigt die App eine Vorschau mit optionalem Beschriftungsfeld;
  erst **„Senden“** überträgt es in die Media-Pinnwand, **„Abbrechen“** verwirft es.
  Hochformat und Querformat bleiben dabei erhalten (die Kamera-Ausrichtung wird beachtet).
- **„Audio“** nimmt eine Sprachnachricht mit dem Mikrofon auf (max. 10 KB)
  (FreeDV/Codec2 3200 bps). Während der Aufnahme zeigen ein Countdown und ein Balken
  **„Noch X,X s“** und **„X,X KB frei“**; am Limit (ca. 25,6 s bzw. 10 KB inklusive Kopf)
  stoppt die Aufnahme automatisch. Danach kann man sie abspielen, optional beschriften und
  senden oder abbrechen.

Jedes Bild erscheint als Karte untereinander mit Vorschau, Absender, Zeit und Beschriftung.
Die Vorschau passt sich dem Hoch- oder Querformat an; ein Tipp auf das Bild öffnet es
**bildschirmfüllend**. Erneutes Tippen, **„Schließen“** oder die Zurück-Taste schließt die Ansicht.

**Sprachnachrichten:** Empfangene Nachrichten erscheinen als Karte mit **„Abspielen“**,
Dauer und Größe; sie werden als `.c2` gespeichert oder (bei eigenen) gelöscht. Bei
angeschlossenem USB-Audio läuft die Wiedergabe über den Telefonlautsprecher, damit kein
Ton in den Sender gelangt.

**Bild speichern:** **„Bild speichern“** auf der Karte öffnet die Dateiauswahl und legt das Bild
dort ab (WebP bzw. das empfangene Format).

**Eigene Bilder löschen:** Bei eigenen Bildern („Gesendet“ bzw. eigenem Rufzeichen als Absender)
steht **„Bild löschen“** auf der Karte. Nach Bestätigung verschwindet das Bild sofort vom Handy
und wird auch in Media auf dem Server gelöscht. Bei bestehender Verbindung wird die Löschung
sofort übertragen, sonst beim nächsten **„Abholen“** (oder zusammen mit dem nächsten **„Bild
auswählen“**). Die Vormerkung liegt in einer einfachen Datei auf dem Handy – keine Datenbank.

### MHeard und Monitor

**MHeard** listet alle Stationen, die Ihr Handy selbst gehört hat – mit **Chat** direkt starten,
**Mail** schreiben oder die Liste leeren. Chat und Mail gehen dabei immer an den **Basisruf
(SSID 0)**; eine gehörte SSID wie `DL1ABC-7` wird intern zu `DL1ABC`.

<img src="docs/img/bedienung-08-mheard.png" width="320">

Der **Monitor** unten zeigt das letzte Paket; mit **„Ausklappen“** sehen Sie den ganzen Verlauf
(RX = empfangen, TX = gesendet).

<img src="docs/img/bedienung-09-monitor.png" width="320">

### APRS (eigene Position)

Unter **Einstellungen** tragen Sie den **APRS-Passcode** für Ihr eigenes Rufzeichen ein (z. B. `16885` für `DF4QB`) und können **„GPS-Position alle 5 Minuten an APRS senden“** einschalten. Die automatische Meldung geht nur an die APRS-Server (APRS-IS), nicht als Rundruf. Dafür ist die Standortberechtigung nötig.

Im Reiter **Chat** gibt es unterhalb der Reiter Chat/Rundruf/Convers/MeshCom den Button **„GPS Position“**. Er sendet die aktuelle Position sofort an das APRS-Netz; optional kann zusätzlich ein Rundruf an **DB0SEP** abgesetzt werden. Der Rundruf enthält keinen GPS-Datensatz, sondern nur **„Meine aktuelle Position:“** mit einem **aprs.fi-Link** zur Position. Für den Rundruf muss die App mit HAMNET oder Funk verbunden sein; der APRS-Upload selbst läuft über das Internet.

Unter **Mehr → Eigene Position** öffnet sich aprs.fi im Browser mit Ihrer aktuellen Position und mindestens 10 km Umkreis. Die manuelle APRS-Meldung funktioniert auch bei ausgeschalteter 5-Minuten-Automatik.

### Mesh-Routing (Grafik)

Unter **Mehr (drei Punkte unten rechts) → Mesh-Routing** öffnet sich eine dynamische
Verbindungsgrafik (keine Tabelle): Die eigene Station steht in der Mitte, direkt gehörte Nachbarn
auf Ring 1, bekannte Routenpfade auf Ring 2 und 3. Kanten sind nach Medium gefärbt (HAMNET cyan,
UKW grün), gestrichelt = nur gehört, rot = gestörter Direktlink; die Legende erklärt Symbole und
Ringe (Hops). Die Grafik aktualisiert sich automatisch aus den Mesh-HELLOs, DSR-Antworten und
Routenänderungen; mit **zwei Fingern** lässt sich die Grafik zoomen (1×–6×) und verschieben,
**„Ansicht zurücksetzen“** stellt die Gesamtansicht wieder her; **„← Zurück“** führt in die App zurück.

<img src="docs/img/bedienung-13-mesh-routing.png" width="320">

## Meine erste Nachricht

1. Oben **„Verbinden“** tippen, bis **„Verbunden“** erscheint. Beim Funkbetrieb steht das Funkgerät
   auf der Frequenz Ihres Forwarders.
2. **Postfach → Neue Mail**.
3. Bei **„An“** das Rufzeichen eintragen, z. B. Ihren Forwarder `DL4QB-2`.
4. Betreff: `test Meine erste Nachricht`
5. Text: `Hallo, das ist mein erster Versuch. 73`
6. **Senden** tippen.

Danach erscheint die Mail unter **Gesendet**. Klappt es nicht? Mail antippen → **„Erneut senden“**
und prüfen, ob oben „Verbunden“ steht und Senden erlaubt ist.

## HAMNET (freiwillig)

**Sie brauchen HAMNET nicht** – mit Funkgerät sind die HAMNET-Felder gar nicht sichtbar.

Andersherum geht es auch **nur mit HAMNET**, ganz ohne Funkgerät: Das Handy braucht dafür WLAN
oder HAMNET-VPN. Unter **Mehr → Einstellungen** bei „Schnittstelle“ **HAMNET** wählen, Host/Port stehen schon da und
speichern. Danach oben **„Verbinden“**. Ein **Zugangsschlüssel ist in der Regel nicht nötig**;
nur falls der Server eines Betreibers einen verlangt, trägt man ihn im Feld „HAMNET-Schlüssel“ ein.

**Anleitung:** [HAMNET auf dem Smartphone – Einsteiger-Anleitung (PDF)](HAMNET_auf_dem_Smartphone.pdf)
mit WireGuard, DARC-Login, Android/iPhone und der Einrichtung von gnos mobile über HAMNET.

**Praktisch:** Per HAMNET können Sie in **Media** mit **„Abholen“** alle Bilder holen (auf
Funk nur die letzten 2).

<img src="docs/img/start-04-hamnet.png" width="320">

## Updates installieren

Die App sucht selbst nach neuen Versionen; oben erscheint dann ein Hinweis mit einem **roten,
deutlich hervorgehobenen Knopf „Aktualisieren“**. Der Download und die Installation laufen direkt
in der App – ein Browser ist nicht nötig.

1. **„Aktualisieren“** antippen. Ist eine Funkverbindung aktiv, wird sie vorher getrennt; alte
   gnos-APK-Dateien werden aufgeräumt.
2. **Einmalig freigeben:**
   - **„Unbekannte Apps installieren“:** im Hinweis auf **„Erlauben“** tippen, bei **gnos mobile**
     einschalten, mit **Zurück** in die App.
   - **„Alle Dateien lesen und schreiben“** (ab Android 11): auf **„Erlauben“** tippen, für
     **gnos mobile** einschalten, zurück. Damit werden alte gnos-APK-Dateien aufgeräumt.
3. **„Android installiert …“** abwarten – die Play-Protect-Prüfung kann bis zu zwei Minuten
   dauern. Die App nicht schließen; danach ist die neue Version aktiv. Einstellungen und
   Nachrichten bleiben erhalten.

Klappt etwas nicht, zeigt die App **„Browser“** als Rückfall: Dann die APK im Browser laden, in
Chrome antippen, **Paketinstallation** wählen und **Aktualisieren** bestätigen.

> **Ältere Versionen bis 1.1.14** öffnen beim Aktualisieren noch den Browser – dann einfach wie
> im Rückfall beschrieben vorgehen. **Version 1.0.0:** Die neue APK einmal wie bei der ersten
> Installation herunterladen und **über die alte Version** installieren; vorher **nicht**
> deinstallieren.

**Nicht automatisch nachfragen?** **Mehr → Einstellungen** → unten **Programm** → „Beim Öffnen nach neuen Versionen
suchen“ ausschalten. Mit **„Nach neuer Version suchen“** prüfen Sie dann selbst.

**App beenden:** Unten **Mehr** öffnen und **App beenden** antippen. Eine aktive Funkverbindung
wird vorher sauber getrennt; anschließend schließt die App vollständig, auch im Hintergrund und in
der Übersicht der zuletzt verwendeten Apps.

**Debug-Protokoll:** **Mehr → Einstellungen** → unten **Programm** → **„Debug-Protokoll teilen“**. Die App schreibt
fortlaufend ein kleines Protokoll zu Start, Verbindung und Update-Ablauf (auf dem Gerät, mit
Größenbegrenzung). Zum Analysieren von Problemen, etwa einem hängenden Update, können Sie es über
die Android-Teilen-Funktion weitergeben. Schlüssel und Passwörter stehen nicht im Protokoll.

## Hilfe, wenn etwas nicht klappt

**Die Datei lässt sich nicht installieren.** Beim Update die Freigaben aus
[Schritt 2](#updates-installieren) erteilt? Beim Browser-Weg den Schalter bei Chrome gesetzt? Ist
die Datei vollständig geladen? Hat das Handy Android 8 oder neuer?

**Das Update scheint zu hängen.** „Android installiert …“ kann bis zu zwei Minuten dauern – bitte
warten und die App nicht schließen. Bleibt es länger hängen, unter **Mehr → Einstellungen → Programm** →
**„Debug-Protokoll teilen“** das Protokoll zur Analyse weitergeben.

**Es kommt eine Warnung. Ist das gefährlich?** Die Warnung kommt bei allen Apps außerhalb des Play
Store. Laden Sie gnos mobile nur von dieser Seite.

**Das Gerät wird nicht erkannt.** Datenkabel statt Ladekabel? Stecker fest? Funkgerät an? Bei
Digirig OTG-Adapter prüfen.

**Kein Empfang / kein Ton.** Frequenz richtig? Rauschsperre offen? Mikrofon erlaubt?

**Der Empfang hört im Hintergrund auf.** Akku-Optimierung ausschalten; bei Samsung zusätzlich
*Einstellungen → Apps → gnos mobile → Akku → Nicht eingeschränkt*.

**Die Sendetaste bleibt hängen.** USB-Kabel ziehen oder Funkgerät ausschalten; Sendezeitbegrenzung
(TOT) am Gerät einschalten.

**Störungen beim Senden.** Kleine Leistung, kurze geschirmte Kabel, Klappferrite verwenden.

**Fehler melden:** [GitHub Issues](https://github.com/DL4QB/gnos-mobile/issues) – kurz beschreiben,
was passiert ist. Bitte **keine Schlüssel oder Passwörter** hineinschreiben.

## Für Entwickler

Bauen und Testen: [docs/ENTWICKLUNG.md](docs/ENTWICKLUNG.md). Gegenstelle am PC:
[gnos-ng](https://github.com/DL4QB/gnos-ng).

## Lizenz und Kontakt

GPL-3.0, siehe [LICENSE](LICENSE). Das Modem in `native/direwolf/` stammt von
[Dire Wolf](https://github.com/wb2osz/direwolf) (GPL-2.0-or-later). Der Sprachcodec in
`native/codec2/` stammt von [Codec2/FreeDV](https://github.com/drowe67/codec2)
(LGPL-2.1, siehe `native/codec2/COPYING`).

Kontakt: **DL4QB**
