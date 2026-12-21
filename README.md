# gnos mobile

**Nachrichten über Funk, direkt vom Handy.** Mit gnos mobile schreiben Funkamateure Mails, chatten
im 1:1-Gespräch, im Rundruf oder im Convers-Kanal (direkt bis Kanal 262) und verschicken Dateien
und einzelne Bilder über ihr Funkgerät – ganz ohne Internet und Mobilfunknetz. Rundrufe lassen sich
von der Server-Mailbox nachholen, damit auch verpasste Meldungen der letzten 24 Stunden ankommen.
Die App ist der kleine Bruder von [gnos-ng](https://github.com/DL4QB/gnos-ng) für den PC.

<img src="docs/img/gnos-mobile-ic705-portable.jpg" width="760" alt="gnos mobile mit Icom IC-705 im Portabelbetrieb auf 144.950 MHz">

<img src="docs/img/start-postfach.png" width="320" alt="Postfach in gnos mobile">

> ## ⬇ [App herunterladen (gnos-mobile.apk)](https://github.com/DL4QB/gnos-mobile/releases/latest/download/gnos-mobile.apk)
>
> Sie sitzen am PC? Dann scannen Sie dieses Bild mit der Kamera Ihres Handys:
>
> <img src="docs/img/qr-download.png" width="200" alt="QR-Code zum Download">
>
> **So geht es:** 1. [Installieren](#installation-schritt-für-schritt) → 2. [Funkgerät anschließen](#funkgerät-anschließen)
> → 3. [Einrichten](#erste-einrichtung). Sie brauchen keinen Play Store, nur ein Android-Handy ab Android 8.
>
> Schon installiert? [Neue Version einspielen](#updates-installieren)

## Installation, Schritt für Schritt

Die Bilder stammen von einem Samsung-Handy mit Android 13. Auf anderen Handys sehen die Fenster
etwas anders aus, die Reihenfolge ist dieselbe. Tippen Sie immer auf das, was **rot eingerahmt** ist.

### 1. Datei herunterladen

Tippen Sie auf dem Handy auf
[**App herunterladen**](https://github.com/DL4QB/gnos-mobile/releases/latest/download/gnos-mobile.apk).
Oder öffnen Sie die **Kamera**, halten Sie sie auf den QR-Code oben und tippen Sie auf den Link, der
erscheint.

Chrome fragt: **„Die Datei könnte schädlich sein“**. Tippen Sie auf **„Trotzdem herunterladen“**.
Diese Frage kommt bei jeder App, die nicht aus dem Play Store stammt.

<img src="docs/img/install-01-trotzdem-laden.png" width="320">

### 2. Die heruntergeladene Datei antippen

Oben erscheint kurz **„Datei heruntergeladen“**. Tippen Sie dort auf **„Öffnen“**.

Schon verschwunden? Tippen Sie in Chrome oben rechts auf die **drei Punkte**, dann auf
**„Downloads“** und dort auf **gnos-mobile.apk**.

<img src="docs/img/install-02-datei-antippen.png" width="320">

### 3. Liste „Öffnen mit“: Paketinstallation

Jetzt fragt das Handy, womit es die Datei öffnen soll. Nehmen Sie **„Paketinstallation“** **(1)**,
das ist das Bild mit dem **Android-Männchen**. Tippen Sie danach auf **„Nur diesmal“** **(2)**.
Kommt schon nach dem ersten Tippen das nächste Fenster, ist das auch richtig.

<img src="docs/img/install-03-oeffnen-mit.png" width="320">

In Ihrer Liste stehen vielleicht andere Apps (im Bild grau). **Nehmen Sie keine davon.** Erscheint
gar keine Liste, machen Sie einfach mit Schritt 4 weiter.

### 4. Meldung von Chrome: „Einstellungen“

Chrome darf noch keine Apps installieren. Tippen Sie auf **„Einstellungen“**.

<img src="docs/img/install-04-blockiert.png" width="320">

### 5. Lange Liste: bei „Chrome“ einschalten

Es erscheint eine lange Liste mit vielen Apps. Suchen Sie **„Chrome“** (die Liste ist nach dem
Alphabet sortiert). Tippen Sie **nur** auf den Schalter rechts neben **Chrome**.

<img src="docs/img/install-05-chrome-einschalten.png" width="320">

> Stand in der Meldung aus Schritt 4 oben ein anderer Name, zum Beispiel „Samsung Internet“ oder
> „Eigene Dateien“? Dann schalten Sie **diese** App ein.

### 6. „Installieren“ antippen

Das Fenster erscheint von selbst. Tippen Sie auf **„Installieren“**.

<img src="docs/img/install-06-installieren.png" width="320">

Erscheint es nicht, drücken Sie die **Zurück-Taste** und tippen Sie noch einmal auf die Datei
(Schritt 2).

### 7. Google Play Protect: „App scannen“

Google kennt die App noch nicht. Das ist **keine** Virusmeldung. Tippen Sie auf **„App scannen“**
und warten Sie kurz.

<img src="docs/img/install-07-play-protect.png" width="320">

### 8. Noch einmal „Installieren“

Es steht dort **„Diese App ist anscheinend sicher“**. Tippen Sie auf **„Installieren“**.

<img src="docs/img/install-07b-sicher.png" width="320">

### 9. Fertig: „Öffnen“

**„App wurde installiert.“** Tippen Sie auf **„Öffnen“**. Die App hat ein Bild mit einem
**Funkmast** und heißt **gnos mobile**.

<img src="docs/img/install-08-fertig.png" width="320">

### 10. Zur Sicherheit: Chrome wieder sperren

Öffnen Sie **Einstellungen → Apps**, tippen Sie oben rechts auf die **drei Punkte**, dann auf
**„Spezieller Zugriff“** und **„Unbekannte Apps installieren“**. Schalten Sie den Schalter bei
**Chrome** wieder aus.

Die Android-**Entwickleroptionen** und **USB-Debugging** brauchen Sie weder für die Installation
noch für Updates. Sie können beides ausgeschaltet lassen.

Weiter geht es mit [Funkgerät anschließen](#funkgerät-anschließen) und
[Erste Einrichtung](#erste-einrichtung).

> **Ab 2027:** Google führt weltweit eine
> [Prüfung der Entwickler](https://developer.android.com/developer-verification) ein. Apps wie
> diese verlangen dann möglicherweise eine zusätzliche Freigabe auf dem Handy, nach
> Presseberichten mit Neustart und einem Tag Wartezeit. Folgen Sie in diesem Fall den Hinweisen auf
> Ihrem Handy.

## Was Sie brauchen

- [ ] **Ein Android-Handy ab Android 8.**
  So prüfen Sie das: *Einstellungen → Telefoninfo (oder „Über das Telefon“) → Softwareinformationen
  → Android-Version*.
- [ ] **Ein Funkgerät**, eines davon:

  | Funkgerät | Zusätzlich nötig |
  |---|---|
  | **fast jedes FM-Funkgerät (UKW)** | Digirig Lite und das passende Funkkabel |
  | **Icom IC-7100** | USB-Kabel und OTG-Adapter |
  | **Icom IC-705** | USB-Kabel und OTG-Adapter. **Noch nicht am Gerät erprobt** |
  | **Icom IC-7300** | USB-Kabel und OTG-Adapter. **Noch nicht erprobt**, nur Kurzwelle/6 m/4 m, **kein 2 m** |
  | **Yaesu FT-991A** | USB-Kabel und OTG-Adapter. **Noch nicht am Gerät erprobt**; CAT 4800 Bd, PTT über USB-Standard-Port |

- [ ] **Ein Handy mit USB-OTG.** Das heißt: Sie können Geräte an die Ladebuchse anschließen.
  Test: USB-Stick mit Adapter einstecken. Zeigt das Handy den Stick an, kann es OTG.
- [ ] **Ein Datenkabel.** **Ein reines Ladekabel funktioniert nicht.** Ein Kabel, mit dem das
  Funkgerät schon einmal am PC funktioniert hat, ist das richtige.
- [ ] **Eine Amateurfunkgenehmigung zum Senden.** Ohne Genehmigung dürfen Sie nicht senden.

> **Ohne Funkgerät?** Dann geht die App auch **nur über HAMNET**, siehe
> [HAMNET (freiwillig)](#hamnet-freiwillig).

## Begriffe kurz erklärt

| Begriff | Bedeutung |
|---|---|
| **APK** | Die Installationsdatei einer Android-App, hier `gnos-mobile.apk`. |
| **USB-OTG** | Das Handy kann selbst USB-Geräte betreiben, etwa ein Funkgerät. |
| **OTG-Adapter** | Kleines Zwischenstück: passt in die Ladebuchse und hat eine normale USB-Buchse. |
| **Rufzeichen mit SSID** | Ihr Rufzeichen plus eine Zahl, z. B. `DL0XYZ-5`. So lassen sich mehrere Geräte unterscheiden. |
| **Forwarder** | Die Station, die Ihre Mail annimmt und weiterleitet. Voreingestellt ist `DL4QB-2`. |
| **HAMNET** | Das Datennetz der Funkamateure. Für die App **nicht nötig**. |
| **Convers** | Konferenz-Kanal; die App verbindet sich über `DL4QB-2` direkt zum Convers-Raum und Kanal 262. |
| **Media** | Bilder-Pinnwand: auf Funk die letzten 2 Bilder, per HAMNET alle – nur auf Knopfdruck. |
| **Nachholen** | Rundrufe der letzten 24 Stunden von der Server-Mailbox abholen. |

## Funkgerät anschließen

**Zuerst alles zusammenstecken, dann die App einrichten.** Die Bilder hier sind Zeichnungen.

### Icom IC-7100

<img src="docs/img/kabel-ic7100.png" width="320">

1. **OTG-Adapter** in die Ladebuchse des Handys stecken.
2. **USB-Kabel** in den Adapter stecken. Es ist dasselbe Kabel, mit dem man das Funkgerät an einen
   PC anschließt.
3. Das andere Ende in die Buchse **„USB“** am Funkgerät stecken.
4. Funkgerät einschalten.

Jetzt am Funkgerät einstellen. Öffnen Sie dort das Menü **SET** und darin **Connectors**. Ändern Sie
nur diese Punkte:

| Menüpunkt am Funkgerät | Einstellen auf |
|---|---|
| DATA MOD | **USB** |
| DATA OFF MOD | MIC,ACC |
| USB MOD Level | 20 % |
| ACC/USB Output Select | **AF** |
| ACC/USB AF Level | 50 % |
| CI-V Baud Rate | **19200** |
| CI-V Address | **88h** (Werkseinstellung) |

Außerdem:

- Betriebsart **FM-D**: zuerst **FM** wählen, dann **DATA** antippen. Im Display steht dann **FM-D**.
- **Sendezeitbegrenzung (Time-Out Timer) einschalten.**
- **Kleine Sendeleistung** einstellen.
- Die **Frequenz Ihrer Gegenstelle** einstellen.

### Digirig Lite (für fast jedes FM-Funkgerät)

<img src="docs/img/kabel-digirig.png" width="320">

1. **Digirig Lite** in die Ladebuchse des Handys stecken. Hat Ihr Handy keine USB-C-Buchse,
   brauchen Sie einen Adapter.
2. Das **Funkkabel** in den Digirig stecken. Das ist ein eigenes Kabel, nicht das USB-Kabel. Es gibt
   es passend zu vielen Funkgeräten: Nennen Sie beim Kauf Ihr Gerät.
3. Das andere Ende in die **Mikrofon- oder Datenbuchse** des Funkgeräts stecken. Welche es ist, steht
   in der Anleitung Ihres Funkgeräts.
4. Funkgerät einschalten, **FM**, **kleine Sendeleistung**, Frequenz Ihrer Gegenstelle,
   Sendezeitbegrenzung ein.
5. Am Handy **„Nicht stören“ einschalten**: mit dem Finger vom oberen Rand nach unten ziehen und
   **„Nicht stören“** antippen. Sonst kann ein Klingelton das Funkgerät auf Sendung
   schalten.

### Icom IC-705 und IC-7300

Angeschlossen wie der IC-7100, mit dem USB-Kabel des jeweiligen Geräts. Die CI-V-Adresse ist beim
**IC-705 A4h**, beim **IC-7300 94h**. Beide wurden **noch nicht an einem Gerät erprobt**.

### Yaesu FT-991A

Das Funkgerät per USB-Kabel mit dem Handy verbinden (OTG-Adapter). Es erscheint als USB-Audiogerät
und als zwei serielle Anschlüsse (CP2105). In gnos mobile unter „Schnittstelle“ **Yaesu FT-991A**
wählen; die **CAT-Baudrate 4800** ist voreingestellt. Die App sucht den CAT-Anschluss über `ID;`
(Enhanced-Port) und tastet über den zweiten Anschluss (Standard-Port) mit DTR oder RTS. Am Gerät
einen Datenmodus (z. B. DATA-USB) wählen. Wie bei den anderen Geräten gilt: **noch nicht am Gerät
erprobt**.

## Erste Einrichtung

Das machen Sie **nur einmal**. Immer nur **ein Schritt**, dann der nächste. Tippen Sie auf das, was
im Bild **rot eingerahmt** ist.

### Schritt 1: App öffnen

Suchen Sie das Bild mit dem **Funkmast** mit dem Namen **gnos mobile**. Tippen Sie einmal darauf.

### Schritt 2: Benachrichtigungen erlauben

Wenn Android fragt, ob gnos mobile Benachrichtigungen senden darf, tippen Sie auf **„Erlauben“**,
wenn Sie Hinweise auf neue Post erhalten möchten. Erscheint keine Abfrage, gehen Sie zu Schritt 3.

<img src="docs/img/start-01-benachrichtigungen.png" width="320">

### Schritt 3: Ihr Rufzeichen eintippen

Tippen Sie in das **oberste Feld**. Unten erscheint die Tastatur.

<img src="docs/img/setup-02-rufzeichen-antippen.png" width="320">

Tippen Sie nun: **Ihr Rufzeichen**, dann einen **Bindestrich**, dann eine **Zahl**.

- Beispiel: `DL0XYZ-5`. Nehmen Sie **Ihr eigenes** Rufzeichen, nicht das aus dem Beispiel.
- Die Zahl darf 0 bis 15 sein, **aber nicht 7**. Die 7 braucht die App für die Post.
- Fertig? Drücken Sie einmal die **Zurück-Taste** des Handys. Die Tastatur verschwindet.

### Schritt 4: Mail-Forwarder und Funkweg prüfen

Im zweiten Feld **(2)** steht schon **`DL4QB-2`**. Das ist richtig so. Lassen Sie es stehen.

Nur wenn Ihre Post über eine andere Station laufen soll, ändern Sie **„Mail-Forwarder“**.
Bei einer direkten Verbindung lassen Sie **„Weg zum Forwarder“** leer. Wenn Sie den Forwarder
über Digipeater erreichen, tragen Sie hier deren Rufzeichen in der Reihenfolge des Funkwegs ein.
Erlaubt sind bis zu zwei Rufzeichen, getrennt durch ein Komma oder Leerzeichen, zum Beispiel
`DL1ABC-1, DL2XYZ-2`. Verwenden Sie die Rufzeichen für Ihren tatsächlichen Funkweg.
Der Digipeater-Weg für den **1:1-Chat** (Vorgabe `DL4QB-2`) wird separat im Chat-Bereich gesetzt
und kann dort jederzeit überschrieben werden.

<img src="docs/img/setup-03-forwarder-steht-schon.png" width="320">

### Schritt 5: Ihr Funkgerät antippen

Legen Sie den Finger auf den Bildschirm und schieben Sie ihn nach oben. So kommt der untere Teil zum
Vorschein. Bei **„Schnittstelle“** tippen Sie auf den Kreis vor Ihrem Funkgerät: **IC-7100**, **Digirig Lite**, IC-705, IC-7300 oder **Yaesu FT-991A**.

(Am Anfang ist HAMNET angekreuzt. Das ändern Sie damit.)

<img src="docs/img/setup-04-funkgeraet.png" width="320">

### Schritt 6: Senden erlauben

„Senden über Funk erlauben“ ist **standardmäßig eingeschaltet** (blau). Nur wenn Sie ausschließlich
zuhören möchten, schalten Sie den Schalter aus. **Senden nur mit Amateurfunkgenehmigung!**

<img src="docs/img/setup-05-senden-erlauben.png" width="320">

#### Weitere Einstellungen

| Einstellung | Bedeutung und Vorgabe |
| --- | --- |
| **Bake** | Ist immer aktiv: Bei aktiver Verbindung meldet die App alle 15 Minuten Ihr Rufzeichen mit „QRV mobil“ (über Funk nur, wenn Senden erlaubt ist). |
| **Benachrichtigungen (Post, Chat, Rundruf)** | Meldet neue Post, neue 1:1-Chat-Nachrichten, Convers-Nachrichten und Rundrufe, während die App im Hintergrund ist. Vorgabe **Ein**; erlauben Sie GNOS Mobile Benachrichtigungen in Android. |
| **NF-Sendepegel** | Regelt die Lautstärke des Datensignals, das das Handy ans Funkgerät ausgibt. Beginnen Sie mit der Vorgabe **50 %**. |
| **TX-Delay (ms)** | Bestimmt den Vorlauf des Sendesignals vor dem Datenpaket. Damit hat das Funkgerät Zeit, auf Sendung umzuschalten. Beginnen Sie mit der Vorgabe **600 ms**. |
| **CI-V-/CAT-Baudrate und Adresse** | Bei Icom: CI-V-Baudrate (Vorgabe 19200) und Hex-Adresse (**88** IC-7100, **94** IC-7300, **A4** IC-705). Bei **Yaesu FT-991A**: CAT-Baudrate (Vorgabe **4800**), keine Adresse. |

### Schritt 7: Akku-Knopf antippen

Wischen Sie nach oben, bis Sie den Knopf **„Akku-Optimierung abschalten“** sehen. Tippen Sie darauf. Sonst schläft die App ein und hört nichts mehr.

<img src="docs/img/setup-06-akku-knopf.png" width="320">

### Schritt 8: „Zulassen“ antippen

<img src="docs/img/setup-07-akku-zulassen.png" width="320">

### Schritt 9: „Speichern“ antippen

Ganz unten rechts.

<img src="docs/img/setup-08-speichern.png" width="320">

### Schritt 10: „Verbinden“ antippen

Ist das Funkgerät angesteckt und eingeschaltet? Dann tippen Sie oben auf **„Verbinden“**.

<img src="docs/img/setup-09-verbinden.png" width="320">

### Schritt 11: Mikrofon erlauben

Die App **hört** das Funkgerät über den Mikrofon-Eingang. Tippen Sie auf **„Bei Nutzung der App“**.

<img src="docs/img/setup-10-mikrofon.png" width="320">

### Schritt 12: USB erlauben

Fragt das Handy, ob gnos mobile das **USB-Gerät** benutzen darf, tippen Sie auf **„OK“**.

### Geschafft!

Oben steht jetzt Ihr Gerät und dahinter **„Verbunden“**. Empfängt die App etwas, erscheinen unten im
Monitor Zeilen mit **RX**.

> **Steht dort rot „Fehler: Kein USB-Audiogeraet gefunden“?** Dann merkt das Handy nichts vom
> Funkgerät. Prüfen Sie: Funkgerät eingeschaltet? Alle Stecker fest? Datenkabel statt Ladekabel?
> Danach oben auf „Trennen“ und wieder auf „Verbinden“ tippen.

<img src="docs/img/hilfe-kein-usbgeraet.png" width="320">

Etwas ändern? Oben rechts auf das **Zahnrad** tippen.

## Bedienung

Die Bilder zeigen oben „HAMNET“. Mit Funkgerät steht dort zum Beispiel „IC-7100“, sonst ist alles
gleich. Die Rufzeichen in den Bildern sind Beispiele. Einige Bilder zeigen die Oberfläche älterer
Versionen; die neueren Schaltflächen und Bereiche (z. B. **Gesendet**, **Convers**, **Media**,
Verbindungsliste mit farblicher Hervorhebung) sind im Text beschrieben.

### Monitor

Die Leiste ganz unten zeigt das letzte Paket. Mit **„Ausklappen“** sehen Sie alles, mit
**„Einklappen“** wird sie wieder klein. **RX** heißt empfangen, **TX** gesendet.

<img src="docs/img/bedienung-09-monitor.png" width="320">

### Postfach

<img src="docs/img/bedienung-01-postfach.png" width="320">

- **(1) Abholen:** fragt beim Forwarder nach neuer Post.
- **(2) Neue Mail:** neue Nachricht schreiben.
- **(3) Gesendet:** zeigt die gesendeten Mails (Status „Gesendet“); mit **Postfach** zurück zur
  Hauptliste, die empfangene und fehlgeschlagene Mails enthält.
- **(4)** Eine Mail antippen, um sie zu lesen.
- **(5)** Der Monitor.

Eine Mail mit Anhang:

<img src="docs/img/bedienung-02-mail-anhang.png" width="320">

**(1)** Speichern unter, **(2)** Teilen, **(3)** Löschen.

Eine Mail schreiben:

<img src="docs/img/bedienung-03-neue-mail.png" width="320">

**(1)** Empfänger, **(2)** Betreff, **(3)** Text, **(4)** Anhang (höchstens 50 kB),
**(5)** Senden.

### Chat 1:1, Rundruf, Convers und Media

Oben stehen vier Hauptbereiche: **Postfach**, **Chat**, **MHeard** und **Media**. Im Bereich
**Chat** gibt es die Unterreiter **Chat**, **Rundruf** und **Convers**.

#### Chat (1:1)

<img src="docs/img/bedienung-05-chat-oeffnen.png" width="320">

**(1)** Rufzeichen der Gegenstelle eintragen, **(2)** „Öffnen“. Das Feld **Digipeater-Weg** ist mit
**`DL4QB-2`** vorbelegt und wird auf Funk immer benutzt; Sie können es durch ein anderes
Rufzeichen (oder Komma-getrennt zwei) überschreiben. Darunter stehen unter **„Verbindungen“**
alle bisherigen und laufenden Gegenstellen: **verbundene sind farblich hervorgehoben** (● und
kräftige Farbe), getrennte bleiben sichtbar.

<img src="docs/img/bedienung-06-chat.png" width="320">

**(1)** Datei senden, **(2)** Nachricht schreiben, **(3)** absenden, **(4)** die Schnittstelle
trennen, **(5)** eine empfangene Datei speichern.

Wird der Chat aus **MHeard** geöffnet, verbindet sich die App sofort – auf Funk ebenfalls über
den Standardweg `DL4QB-2`.

#### Rundruf

<img src="docs/img/bedienung-07-rundruf.png" width="320">

**(1)** Text schreiben, **(2)** senden. Die neueste Zeile steht **immer sofort unten** sichtbar,
ohne dass Sie scrollen müssen. Ein Rundruf über HAMNET kann von der Gegenstation **auch auf Funk
ausgesendet** werden.

> Dateien über Funk brauchen Zeit: Rechnen Sie mit etwa **100 Byte pro Sekunde**. Die App fragt
> vorher nach.

#### Rundrufe nachholen

Eine Station, die nicht immer eingeschaltet ist, verpasst Rundrufe. **gnos mobile** holt deshalb
beim Verbinden der Schnittstelle – kurz nachdem oben **„Verbunden“** steht, als erster
Verbindungsversuch – die Rundrufe der letzten **24 Stunden** von der Mailbox der Server-Station
(`Grundruf Ihres Forwarders` + `-10`, bei `DL4QB-2` also `DL4QB-10`) und ergänzt die eigene Liste.
Vorhandene Rundrufe werden nie überschrieben oder gelöscht. Nachgeholte Einträge tragen ein **↺**
vor dem Rufzeichen.

Im Reiter **„Rundruf“** können Sie den Abgleich jederzeit mit **„Nachholen“** wiederholen; daneben
steht der Status (z. B. „2 Rundruf(e) von DL4QB-10 nachgeholt“ oder „Keine neuen Rundrufe“). Die
Rundrufe liegen wie bisher in einer einfachen Datei auf dem Handy – dafür ist keine Datenbank
nötig.

#### Convers (direkt Kanal 262)

Der Reiter **„Convers“** verbindet sich – wie die Weboberfläche am PC – **direkt** über den Weg
`DL4QB-2` mit dem Convers-Raum (`DL4QB-11`) und meldet sich automatisch im Ping-Pong-Kanal
**262** an. Sobald die Schnittstelle verbunden ist, startet die Verbindung beim Öffnen des Reiters
von selbst; der Knopf **„Convers verbinden (Kanal 262)“** startet sie erneut.

Die Zeilen des Raums/Kanals erscheinen in der Ansicht; schreiben Sie einfach in die Eingabezeile.
Mit **„Verlassen“** oder `/quit` beenden Sie die Convers-Verbindung. Übliche Befehle (werden
direkt an den Convers-Raum weitergegeben):

| Befehl | Wirkung |
|---|---|
| `/join 262` | in den Ping-Pong-Kanal 262 wechseln |
| `/pp` | Standardkanal (262) |
| `/gnos` oder `/join #gnos` | zurück in den lokalen Raum |
| `/list` | Kanäle und Teilnehmer anzeigen |
| `/who` | wer ist im Raum |
| `/me <Text>` | Aktion |
| `/msg <Name> <Text>` | private Nachricht |
| `/quit` | Raum verlassen |

Zusätzlich erscheint eine Convers-Einladung von einer anderen Station weiterhin als Fenster mit
**„Annehmen“** und **„Ablehnen“**.

#### Media (Bilder)

Der Hauptbereich **„Media“** zeigt Bilder aus der Media-Pinnwand der Server-Mailbox. Es wird
**nicht automatisch** übertragen:

- **„Abholen“** (auf Funk: **„Abholen (2 Bilder)“**) holt die **zwei neuesten Bilder** – nur auf
  Knopfdruck. Schon vorhandene Bilder werden nicht erneut geladen; lokal bleiben auf Funk die
  letzten 2 Bilder erhalten (Dateiablage, keine Datenbank).
- **Per HAMNET verbunden:** Der Knopf heißt **„Alle abholen“**; dann dürfen **alle** Bilder aus
  Media geholt werden (auch hier nur auf Knopfdruck, vorhandene werden übersprungen).
- **Gelöschte Bilder:** Wurde ein Bild auf CSL/der Server-Mailbox gelöscht, entfernt der nächste
  Druck auf „Abholen“/„Alle abholen“ es auch auf dem Handy (die Löschmarkierungen der Media-Liste
  werden dabei mit ausgewertet).
- **„Bild senden“** wählt ein Bild vom Handy, komprimiert es **lokal auf höchstens 6 KB** (WebP,
  max. 640×480, bei Bedarf kleiner) und überträgt es in die Media-Pinnwand. Eine optionale
  Beschriftung wird mitgesendet.
- Jedes gespeicherte Bild steht als Karte untereinander mit Vorschau, Absender, Zeit,
  Beschriftung und Größe.

### MHeard

<img src="docs/img/bedienung-08-mheard.png" width="320">

Jede Station, die Ihr Handy gehört hat. **(1)** Chat öffnen, **(2)** Mail schreiben,
**(3)** Liste leeren.

## Meine erste Nachricht

1. Verbinden Sie die App (oben **„Verbinden“**), bis **„Verbunden“** erscheint. Beim Funkbetrieb muss
   das Funkgerät auf der Frequenz Ihres Forwarders stehen.
2. Tippen Sie auf **„Postfach“** und dann auf **„Neue Mail“**.
3. Bei **„An“** tragen Sie das Rufzeichen der Gegenstelle ein, für den ersten Versuch Ihren
   Forwarder (z. B. `DL4QB-2`). Das Feld ist leer; als grauer Hinweis steht dort nur das
   Grundrufzeichen ohne SSID (z. B. `DL4QB`).
4. Betreff: `test Meine erste Nachricht`
5. Text: `Hallo, das ist mein erster Versuch. 73`
6. Tippen Sie auf **„Senden“**.

**Das sehen Sie danach:** Am Eintrag steht **„Gesendet“**.

<img src="docs/img/bedienung-04-mail-gesendet.png" width="320">

> **Klappt nicht?** Steht dort **„Fehlgeschlagen“**, tippen Sie die Mail an und wählen Sie
> **„Erneut senden“**. Prüfen Sie vorher, ob oben „Verbunden“ steht und – beim Funkbetrieb – ob
> „Senden über Funk erlauben“ eingeschaltet ist.

## HAMNET (freiwillig)

**Sie brauchen HAMNET nicht.** Arbeiten Sie nur über Funk, müssen Sie **nichts** davon ausfüllen:
Sobald ein Funkgerät angekreuzt ist, sind die HAMNET-Felder gar nicht zu sehen.

**Oder umgekehrt:** Sie benutzen die App **nur mit HAMNET**, ganz ohne Funkgerät und Kabel. Das
Handy braucht dafür eine Verbindung ins HAMNET (über WLAN oder HAMNET-VPN). Die App nutzt immer nur
**eines**: Funk **oder** HAMNET. Ist die App per HAMNET verbunden, dürfen im Bereich **Media**
mit **„Alle abholen“** alle Bilder der Media-Pinnwand geholt werden (auf Funk nur die letzten 2).

So richten Sie HAMNET ein (Zahnrad oben rechts):

- Bei „Schnittstelle“ **HAMNET** antippen.
- **(1)** Host und **(2)** Port sind schon eingetragen.
- **(3)** Den Schlüssel bekommen Sie vom Betreiber der Station für Ihr Rufzeichen.
- **(4)** **„Speichern“** antippen.

<img src="docs/img/start-04-hamnet.png" width="320">

Dann oben auf **„Verbinden“**.

<img src="docs/img/start-05-verbinden.png" width="320">

## Was die App kann

| Funktion | So sieht es aus |
|---|---|
| **Postfach:** Mail schreiben, senden, abholen. Anhänge bis 50 kB. | <img src="docs/img/bedienung-01-postfach.png" width="160"> |
| **Chat 1:1:** schreiben und Dateien bis 50 kB senden und empfangen. | <img src="docs/img/bedienung-06-chat.png" width="160"> |
| **Rundruf:** Nachricht an alle, die zuhören; verpasste Rundrufe der letzten 24 h von der Server-Mailbox nachholen. | <img src="docs/img/bedienung-07-rundruf.png" width="160"> |
| **Convers:** direkte Verbindung über `DL4QB-2` zum Convers-Raum mit Kanal 262. | – |
| **Media:** auf Funk die letzten 2 Bilder, per HAMNET alle Bilder der Media-Pinnwand nur auf Knopfdruck abholen oder ein Bild (max. 6 KB) senden. | – |
| **MHeard:** Liste der Stationen, die Ihr Handy selbst gehört hat. | <img src="docs/img/bedienung-08-mheard.png" width="160"> |
| **Monitor:** alles, was gesendet und empfangen wird. | <img src="docs/img/bedienung-09-monitor.png" width="160"> |

Außerdem:

- **Bake:** Die App meldet sich alle 15 Minuten mit Ihrem Rufzeichen und dem Zusatz „QRV mobil“
  (abschaltbar).
- **Ausweichstation:** Antwortet Ihr Mail-Forwarder nicht, gibt die App die Mail an die zuletzt
  gehörte andere gnos-Station, die sie weiterleitet.
- **Abgebrochene Mails** werden beim nächsten Versuch fortgesetzt, und fehlgeschlagene können Sie
  mit „Erneut senden“ noch einmal schicken.
- **Benachrichtigungen** bei neuer Post, absichtlich ohne Ton (ein Ton könnte das Funkgerät auf
  Sendung schalten).
- **Digipeater-Wege** mit bis zu zwei Digipeatern.
- **Rundruf nachholen:** Beim Verbinden und per Knopf „Nachholen“ werden verpasste Rundrufe der
  letzten 24 Stunden von der Server-Mailbox ergänzt (ohne Datenbank, nur Datei); die neueste Zeile
  steht immer sofort unten.
- **Convers direkt:** Reiter verbindet sich über `DL4QB-2` mit dem Convers-Raum und Kanal 262.
- **Media:** auf Knopfdruck die letzten 2 Bilder (per HAMNET alle) abholen oder ein auf 6 KB
  komprimiertes Bild senden; Ablage als Dateien ohne Datenbank.
- **1:1-Chat:** Weg `DL4QB-2` vorbelegt und änderbar; Verbindungsliste hebt laufende Verbindungen
  farblich hervor.
- **Bake** ist immer aktiv (alle 15 Minuten); **Senden über Funk** ist standardmäßig erlaubt;
  Benachrichtigungen gelten für Post, 1:1-Chat, Convers und Rundruf.
- **Yaesu FT-991A** wird als Funkgerät unterstützt (CAT 4800 Bd, PTT über USB-Standard-Port).
- **Updates:** Die App sucht automatisch nach neuen Versionen und installiert sie direkt in der
  App ([Anleitung](#updates-installieren)).

**Was die App nicht kann:** keine automatische Bilder-Pinnwand (nur auf Knopfdruck, auf Funk die
letzten 2 Bilder, per HAMNET alle), keine BBS-Verwaltung, kein MeshCom, keine Kurzwelle über
Mercury. Dafür gibt es das vollständige [gnos am PC](https://github.com/DL4QB/gnos-ng).

## Updates installieren

Diese Anleitung gilt ab Version 1.1.15 (In-App-Update). Welche Version verfügbar ist, steht in
den [GitHub-Releases](https://github.com/DL4QB/gnos-mobile/releases/latest). Die Suche braucht
eine Internetverbindung. Wenn die App eine neuere Version findet, erscheint oben ein Hinweis.
Ältere Versionen bis 1.1.14 öffnen beim Aktualisieren noch den Browser – folgen Sie dann
[Schritt 4](#4-wenn-es-nicht-klappt-browser-als-rückfall).

<img src="docs/img/update-01-hinweis.png" width="320" alt="Hinweis auf eine neue Version">

### 1. „Aktualisieren“ antippen

Ist eine Funk- oder Netzschnittstelle aktiv, fragt die App kurz nach und trennt sie, damit Ihr
Funkgerät nicht auf Sendung bleibt. Danach lädt **gnos mobile** die neue Version selbst im
Hintergrund herunter (mit Fortschritt im Hinweisstreifen) und prüft Größe und Prüfsumme.
Ein Browser ist dafür nicht nötig.

Vor dem Download räumt die App alte gnos-APK-Dateien auf: App-eigene Reste werden sofort
gelöscht, ältere APK-Dateien im öffentlichen **Downloads**-Ordner werden entfernt (siehe
Schritt 2). Während des Updates bleibt nur die gerade geladene neue APK erhalten.

### 2. Einmalig freigeben

Die App braucht auf Android zwei einmalige Freigaben. Beide gelten dauerhaft für künftige
Updates dieser Installation; nach einer Neuinstallation sind sie wieder einmal nötig.

**a) „Unbekannte Apps installieren“:** Steht im Hinweisstreifen **„Bitte erlauben Sie gnos
mobile, Updates zu installieren.“**, tippen Sie auf **„Erlauben“**, schalten Sie in der Liste
den Schalter bei **„gnos mobile“** ein und gehen Sie mit der **Zurück-Taste** in die App zurück.

**b) „Alle Dateien lesen und schreiben“:** Steht dort **„Bitte erlauben Sie gnos mobile, alte
Update-Dateien zu löschen.“**, tippen Sie auf **„Erlauben“**, schalten Sie auf der Seite für
**gnos mobile** den Schalter für **alle Dateien** ein und gehen Sie mit der **Zurück-Taste**
zurück. Damit entfernt die App vor jedem Update alte gnos-APK-Dateien aus dem
**Downloads**-Ordner. (Auf Android 8–10 entfällt diese Freigabe.)

Nach jeder Freigabe läuft das Update automatisch weiter. **Entwickleroptionen** und
**USB-Debugging** sind nicht nötig.

### 3. Warten, bis Android installiert

Im Hinweisstreifen steht **„Android installiert …“**. Das kann **bis zu einer Minute** dauern,
weil Android die Datei prüft. Schließen Sie die App in dieser Zeit nicht. Danach startet die
neue Version; Ihre Einstellungen und Nachrichten bleiben erhalten.

**Wenn Google Play Protect nachfragt:** Tippen Sie auf **App scannen** — Play Protect meldet
**„Diese App ist anscheinend sicher“** — und anschließend auf **Installieren**.

### 4. Wenn es nicht klappt: Browser als Rückfall

Meldet die App einen Fehler, tippen Sie auf **„Browser“**. Dann öffnet sich wie früher der
offizielle Download auf GitHub im Browser. Tippen Sie nach dem Download auf die Datei, wählen Sie
**Paketinstallation** und bestätigen Sie **Aktualisieren**. Falls Chrome fragt, erlauben Sie
**„Unbekannte Apps installieren“** für Chrome.

### Sie haben noch Version 1.0.0?

In Version 1.0.0 erfolgt das Update über die Download-Datei. Sobald 1.1.0 oder eine neuere
Version verfügbar ist, laden Sie die APK **einmal** wie bei der ersten Installation herunter
und installieren sie **über die alte Version**. **Deinstallieren Sie die App vorher nicht**,
sonst gehen Ihre Einstellungen und Nachrichten verloren.

### Nicht nachfragen lassen

Die App fragt beim Öffnen höchstens alle 6 Stunden bei github.com nach. Abschalten: **Einstellungen**
(Zahnrad) → ganz unten **Programm** → Schalter aus → **Speichern**. Mit **„Nach neuer Version
suchen“** können Sie dann selbst nachsehen.

## Hilfe, wenn etwas nicht klappt

**Die Datei lässt sich nicht installieren.**
Beim Update: Haben Sie im Hinweisstreifen auf **„Erlauben“** getippt und den Schalter bei
**„gnos mobile“** eingeschaltet ([Schritt 2](#2-einmalig-freigeben))?
Beim Browser-Weg: Haben Sie in [Schritt 5](#5-lange-liste-bei-chrome-einschalten) den Schalter
bei **Chrome** eingeschaltet? Ist der Download vollständig? Hat Ihr Handy mindestens Android 8?
Laden Sie die Datei sonst noch einmal.

**Das Update scheint zu hängen.**
Im Hinweisstreifen steht „Android installiert …“. Android prüft die Datei; auf manchen Handys
dauert das bis zu einer Minute. Bitte so lange warten, die App nicht schließen.

**Es kommt eine Warnung. Ist das gefährlich?**
Die Warnung erscheint bei Apps, die nicht aus dem Play Store stammen. Laden Sie die Datei nur von
dieser Seite.

**Das Gerät wird beim Einstecken nicht erkannt.**
Meist ist es ein reines Ladekabel, ein fehlender OTG-Adapter oder ein ausgeschaltetes Funkgerät.
Die App meldet das oben in der Kopfzeile:

<img src="docs/img/hilfe-kein-usbgeraet.png" width="320">

**Kein Empfang / kein Ton.**
Stimmt die Frequenz? Ist die Rauschsperre offen genug? Haben Sie der App das Mikrofon erlaubt?

**Der Empfang hört nach einiger Zeit auf.**
Schalten Sie die Akku-Optimierung aus ([Schritt 7](#schritt-7-akku-knopf-antippen)). Bei Samsung zusätzlich:
*Einstellungen → Apps → gnos mobile → Akku → Nicht eingeschränkt*.

**Die Sendetaste bleibt hängen.**
Ziehen Sie das USB-Kabel ab oder schalten Sie das Funkgerät aus. Prüfen Sie, ob die
Sendezeitbegrenzung (TOT) am Funkgerät eingeschaltet ist.

**Störungen beim Senden (Gerät trennt sich).**
Oft strahlt die eigene Sendung in die Kabel ein. Verringern Sie die Leistung, verwenden Sie kurze
geschirmte Kabel und Klappferrite.

**Wo melde ich einen Fehler?**
Unter [Issues](https://github.com/DL4QB/gnos-mobile/issues): „New issue“ antippen, kurz beschreiben,
was Sie getan haben und was passiert ist. Bitte **keine Schlüssel oder Passwörter** hineinschreiben.

## Für Entwickler

Bauen aus dem Quellcode und Tests: [docs/ENTWICKLUNG.md](docs/ENTWICKLUNG.md). Gegenstelle am PC:
[gnos-ng](https://github.com/DL4QB/gnos-ng).

## Lizenz und Kontakt

GPL-3.0, siehe [LICENSE](LICENSE). Das Modem in `native/direwolf/` stammt aus
[Dire Wolf](https://github.com/wb2osz/direwolf) von John Langner, WB2OSZ (GPL-2.0-or-later).

Kontakt: **DL4QB**
