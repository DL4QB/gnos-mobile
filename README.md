# gnos mobile

**Packet-Radio-Post, Chat und Monitor auf dem Android-Handy** – der schlanke mobile Ableger von
[gnos-ng](https://github.com/DL4QB/gnos-ng), für Funkamateure.

<img src="docs/img/bedienung-06-chat.png" width="320" alt="Chat in gnos mobile">

> ## ⬇ [App herunterladen (gnos-mobile.apk)](https://github.com/DL4QB/gnos-mobile/releases/latest/download/gnos-mobile.apk)
>
> Sie sitzen am PC? Dann scannen Sie dieses Bild mit der Kamera Ihres Handys:
>
> <img src="docs/img/qr-download.png" width="200" alt="QR-Code zum Download">
>
> Zum ersten Mal? Dann folgen Sie einfach der Anleitung unten Schritt für Schritt.
> Sie brauchen keinen Play Store.

## Inhalt

1. [Was die App kann](#was-die-app-kann)
2. [Was Sie brauchen](#was-sie-brauchen)
3. [Begriffe kurz erklärt](#begriffe-kurz-erklärt)
4. [Installation, Schritt für Schritt](#installation-schritt-für-schritt)
5. [Erster Start und Einrichtung](#erster-start-und-einrichtung)
6. [Funkgerät anschließen](#funkgerät-anschließen)
7. [Bedienung](#bedienung)
8. [Meine erste Nachricht](#meine-erste-nachricht)
9. [Updates installieren](#updates-installieren)
10. [Hilfe, wenn etwas nicht klappt](#hilfe-wenn-etwas-nicht-klappt)
11. [Für Entwickler](#für-entwickler)
12. [Lizenz und Kontakt](#lizenz-und-kontakt)

## Was die App kann

| Funktion | So sieht es aus |
|---|---|
| **Postfach:** Mail schreiben, senden, abholen. Anhänge bis 50 kB. | <img src="docs/img/bedienung-01-postfach.png" width="160"> |
| **Chat 1:1:** schreiben und Dateien bis 50 kB senden und empfangen. | <img src="docs/img/bedienung-06-chat.png" width="160"> |
| **Rundruf:** Nachricht an alle, die zuhören. | <img src="docs/img/bedienung-07-rundruf.png" width="160"> |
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

**Was die App nicht kann:** keine Bilder-Pinnwand, keine BBS-Verwaltung, kein MeshCom, keine
Kurzwelle über Mercury. Dafür gibt es das vollständige [gnos am PC](https://github.com/DL4QB/gnos-ng).

## Was Sie brauchen

- [ ] **Ein Android-Handy ab Android 8.**
  So prüfen Sie das: *Einstellungen → Telefoninfo (oder „Über das Telefon“) → Softwareinformationen
  → Android-Version*.
- [ ] **Eine der folgenden Verbindungen:**

  | Verbindung | Wofür |
  |---|---|
  | **HAMNET** (über WLAN oder HAMNET-VPN) | ohne Funkgerät, zum Ausprobieren am einfachsten |
  | **Digirig Lite** an einem UKW-Funkgerät | Funkbetrieb mit fast jedem FM-Gerät |
  | **Icom IC-7100** über USB | Funkbetrieb |
  | **Icom IC-705** über USB | vorbereitet, **noch nicht am Gerät erprobt** |
  | **Icom IC-7300** über USB | vorbereitet, **noch nicht erprobt**; nur Kurzwelle/6 m/4 m, **kein 2 m** |

- [ ] **Für den Funkbetrieb: ein Handy mit USB-OTG.** Das heißt: Sie können Geräte an die
  Ladebuchse anschließen. Test: USB-Stick mit Adapter einstecken. Zeigt das Handy den Stick an,
  kann es OTG.
- [ ] **Für den Funkbetrieb: ein Datenkabel** passend zu Ihrem Gerät, je nach Handy mit
  OTG-Adapter. **Ein reines Ladekabel funktioniert nicht.**
- [ ] **Eine Amateurfunkgenehmigung zum Senden.** Ohne Genehmigung dürfen Sie nicht senden.

## Begriffe kurz erklärt

| Begriff | Bedeutung |
|---|---|
| **APK** | Die Installationsdatei einer Android-App, hier `gnos-mobile.apk`. |
| **USB-OTG** | Das Handy kann selbst USB-Geräte betreiben, etwa ein Funkgerät. |
| **Rufzeichen mit SSID** | Ihr Rufzeichen plus eine Zahl, z. B. `DL0XYZ-5`. So lassen sich mehrere Geräte unterscheiden. |
| **HAMNET** | Das Datennetz der Funkamateure. |
| **Forwarder** | Die Station, die Ihre Mail annimmt und weiterleitet. |

## Installation, Schritt für Schritt

Die Bilder stammen von einem Samsung-Handy mit Android 13. Auf anderen Handys sehen die Fenster
etwas anders aus, die Schritte sind dieselben.

### 1. Datei herunterladen

Tippen Sie auf dem Handy auf
[**App herunterladen**](https://github.com/DL4QB/gnos-mobile/releases/latest/download/gnos-mobile.apk)
(oder scannen Sie den QR-Code oben). Meldet der Browser, dass die Datei schädlich sein könnte,
tippen Sie auf **„Trotzdem herunterladen / Download anyway“**. Diese Meldung kommt bei Apps, die
nicht aus dem Play Store stammen.

**Das sehen Sie danach:** Der Download ist fertig.

### 2. Datei öffnen

Öffnen Sie die App **„Eigene Dateien“** (bei anderen Handys „Dateien“), dann **„Downloads“**, und
tippen Sie auf **gnos-mobile.apk**.

<img src="docs/img/install-03-datei-oeffnen.png" width="320">

> **Klappt nicht?** Fragt das Handy „Öffnen mit“, wählen Sie **„Paketinstallation“**.

**Das sehen Sie danach:** ein Fenster, das die Installation noch blockiert.

### 3. „Einstellungen“ antippen

Android erlaubt Apps von außerhalb des Play Stores erst, wenn Sie zustimmen. Tippen Sie auf
**„Einstellungen“**.

<img src="docs/img/install-04-blockiert.png" width="320">

**Das sehen Sie danach:** eine Liste mit Apps oder direkt ein Schalter.

### 4. Erlaubnis einschalten

Suchen Sie in der Liste **„Eigene Dateien“** (die App, mit der Sie die Datei geöffnet haben) und
schalten Sie den Schalter rechts ein.

<img src="docs/img/install-05-erlauben.png" width="320">

**Das sehen Sie danach:** Das Installationsfenster aus Schritt 5 erscheint von selbst. Falls nicht,
gehen Sie mit der Zurück-Taste zu „Downloads“ und tippen Sie noch einmal auf **gnos-mobile.apk**.

### 5. „Installieren“ antippen

<img src="docs/img/install-06-installieren.png" width="320">

### 6. Warnung von Google Play Protect

Play Protect kennt die App noch nicht, weil sie nicht aus dem Play Store kommt. Das ist **keine**
Virusmeldung. Tippen Sie auf **„App scannen“**. Google prüft dann die Datei.

<img src="docs/img/install-07-play-protect.png" width="320">

Nach kurzer Zeit steht dort **„Diese App ist anscheinend sicher“**. Tippen Sie auf
**„Installieren“**.

<img src="docs/img/install-07b-sicher.png" width="320">

**Das sehen Sie danach:** „App wurde installiert.“ Tippen Sie auf **„Öffnen“**. Das Symbol mit dem
Funkmast finden Sie außerdem in Ihrer App-Übersicht.

<img src="docs/img/install-08-fertig.png" width="320">

### 7. Zur Sicherheit: Erlaubnis wieder ausschalten

Gehen Sie noch einmal in dieselbe Liste (*Einstellungen → Apps → Spezieller Zugriff → Unbekannte
Apps installieren*) und schalten Sie den Schalter bei „Eigene Dateien“ wieder aus.

> **Ab 2027:** Google führt weltweit eine
> [Prüfung der Entwickler](https://developer.android.com/developer-verification) ein. Apps wie
> diese verlangen dann möglicherweise eine zusätzliche Freigabe auf dem Handy, nach
> Presseberichten mit Neustart und einem Tag Wartezeit. Folgen Sie in diesem Fall den Hinweisen auf
> Ihrem Handy.

## Erster Start und Einrichtung

### 1. Benachrichtigungen erlauben

Tippen Sie auf **„Erlauben“**. So erfahren Sie von neuer Post, auch wenn die App im Hintergrund
läuft.

<img src="docs/img/start-01-benachrichtigungen.png" width="320">

### 2. Rufzeichen und Forwarder eintragen

- **(1)** Ihr Rufzeichen mit SSID, z. B. `DL0XYZ-5`. Verwenden Sie Ihr eigenes.
- **(2)** Den Mail-Forwarder, also die Station, über die Ihre Mail läuft.

<img src="docs/img/start-02-rufzeichen.png" width="320">

> **Klappt nicht?** Die SSID **-7** ist für die Mail reserviert. Wählen Sie eine andere.

### 3. Akku-Optimierung ausschalten

Sonst legt Android die App schlafen und der Empfang hört auf. Wischen Sie in den Einstellungen nach
unten, tippen Sie auf **„Akku-Optimierung abschalten“** und dann auf **„Zulassen“**.

<img src="docs/img/start-03-akku.png" width="320"> <img src="docs/img/start-03b-akku-zulassen.png" width="320">

Bei Samsung zusätzlich, falls der Empfang trotzdem aussetzt: *Einstellungen → Apps → gnos mobile →
Akku → Nicht eingeschränkt*.

### 4. Schnittstelle wählen

Unter **„Schnittstelle“** wählen Sie aus, womit Sie arbeiten. Für HAMNET:

- **(1)** Host und **(2)** Port sind voreingestellt.
- **(3)** Den Schlüssel erhalten Sie vom Betreiber der Station für Ihr Rufzeichen.
- **(4)** Tippen Sie auf **„Speichern“**.

<img src="docs/img/start-04-hamnet.png" width="320">

Das Handy braucht dafür eine Verbindung ins HAMNET.

### 5. Verbinden

Tippen Sie oben auf **„Verbinden“**.

<img src="docs/img/start-05-verbinden.png" width="320">

**Das sehen Sie danach:** Oben steht **„Verbunden“**.

## Funkgerät anschließen

Für alle Funkgeräte gilt:

- In den Einstellungen ist **„Senden über Funk erlauben“ anfangs aus.** Dann empfängt die App nur.
- Beim ersten Verbinden fragt Android nach dem Mikrofon. Darüber hört die App das Funkgerät.
  Tippen Sie auf **„Bei Nutzung der App“**.

  <img src="docs/img/hardware-mikrofon.png" width="320">

- Beim Einstecken oder ersten Verbinden fragt Android, ob die App das USB-Gerät benutzen darf.
  Bestätigen Sie mit **„OK“**.
- Beginnen Sie mit **kleiner Sendeleistung** und schalten Sie am Funkgerät die
  **Sendezeitbegrenzung (TOT)** ein. Die App lässt die Sendetaste nach spätestens 30 Sekunden los,
  hilft aber nicht, wenn sie abstürzt oder das Kabel während des Sendens gezogen wird.

### Digirig Lite

Kabelweg: **Handy → (OTG-Adapter) → USB-Kabel → Digirig Lite → Funkgerät** (Mikrofon-/Datenbuchse).

1. Schalten Sie am Handy **„Nicht stören“** ein. Jeder Ton des Handys kann sonst das Funkgerät auf
   Sendung schalten.
2. Stecken Sie alles zusammen und wählen Sie in der App **„Digirig Lite“**.
3. Stellen Sie den **NF-Sendepegel** zuerst niedrig ein und erhöhen Sie ihn, bis die Gegenstelle
   Sie sauber empfängt. **TX-Delay** 600 ms ist die Vorgabe.

**So sieht es aus, wenn es funktioniert:** Im Monitor erscheinen Zeilen mit **RX**.

### Icom IC-7100

Einstellungen am Funkgerät:

| Einstellung am Funkgerät | Wert |
|---|---|
| CI-V-Adresse | 88h |
| CI-V Baudrate (USB) | 19200 |
| Modulationsquelle für den Datenbetrieb | USB |
| Sendezeitbegrenzung (TOT) | ein |

In der App wählen Sie **„IC-7100“**. Die Werte für CI-V stehen schon richtig.

<img src="docs/img/hardware-ic7100-einstellungen.png" width="320">

**(1)** Senden erlauben, **(2)** Sendepegel, **(3)** TX-Delay, **(4)** CI-V-Baudrate,
**(5)** CI-V-Adresse.

### Icom IC-705 und IC-7300

Wie beim IC-7100, mit anderer CI-V-Adresse: **IC-705: A4h**, **IC-7300: 94h**. Beide sind in der App
auswählbar, wurden aber **noch nicht an einem Gerät erprobt**. Der IC-7300 kann **kein 2 m**.

## Bedienung

### Monitor

Die Leiste ganz unten zeigt das letzte Paket. Mit **„Ausklappen“** sehen Sie alles, mit
**„Einklappen“** wird sie wieder klein. **RX** heißt empfangen, **TX** gesendet.

<img src="docs/img/bedienung-09-monitor.png" width="320">

### Postfach

<img src="docs/img/bedienung-01-postfach.png" width="320">

- **(1) Abholen:** fragt beim Forwarder nach neuer Post.
- **(2) Neue Mail:** neue Nachricht schreiben.
- **(3)** Eine Mail antippen, um sie zu lesen.
- **(4)** Der Monitor.

Eine Mail mit Anhang:

<img src="docs/img/bedienung-02-mail-anhang.png" width="320">

**(1)** Speichern unter, **(2)** Teilen, **(3)** Löschen.

Eine Mail schreiben:

<img src="docs/img/bedienung-03-neue-mail.png" width="320">

**(1)** Empfänger, **(2)** Betreff, **(3)** Text, **(4)** Anhang (höchstens 50 kB),
**(5)** Senden.

### Chat 1:1 und Rundruf

<img src="docs/img/bedienung-05-chat-oeffnen.png" width="320">

**(1)** Rufzeichen der Gegenstelle eintragen, **(2)** „Öffnen“, **(3)** zum Rundruf wechseln.

<img src="docs/img/bedienung-06-chat.png" width="320">

**(1)** Datei senden, **(2)** Nachricht schreiben, **(3)** absenden, **(4)** die Schnittstelle
trennen, **(5)** eine empfangene Datei speichern.

<img src="docs/img/bedienung-07-rundruf.png" width="320">

**Rundruf:** **(1)** Text schreiben, **(2)** senden. Ein Rundruf über HAMNET kann von der
Gegenstation **auch auf Funk ausgesendet** werden.

> Dateien über Funk brauchen Zeit: Rechnen Sie mit etwa **100 Byte pro Sekunde**. Die App fragt
> vorher nach.

### MHeard

<img src="docs/img/bedienung-08-mheard.png" width="320">

Jede Station, die Ihr Handy gehört hat. **(1)** Chat öffnen, **(2)** Mail schreiben,
**(3)** Liste leeren.

## Meine erste Nachricht

1. Verbinden Sie die App (oben **„Verbinden“**), bis **„Verbunden“** erscheint.
2. Tippen Sie auf **„Postfach“** und dann auf **„Neue Mail“**.
3. Bei **„An“** steht schon Ihr Forwarder. Für den ersten Versuch lassen Sie das so.
4. Betreff: `test Meine erste Nachricht`
5. Text: `Hallo, das ist mein erster Versuch. 73`
6. Tippen Sie auf **„Senden“**.

**Das sehen Sie danach:** Am Eintrag steht **„Gesendet“**.

<img src="docs/img/bedienung-04-mail-gesendet.png" width="320">

> **Klappt nicht?** Steht dort **„Fehlgeschlagen“**, tippen Sie die Mail an und wählen Sie
> **„Erneut senden“**. Prüfen Sie vorher, ob oben „Verbunden“ steht und – beim Funkbetrieb – ob
> „Senden über Funk erlauben“ eingeschaltet ist.

## Updates installieren

Laden Sie die neue Version über **denselben Link** und installieren Sie sie einfach **über die alte**.
Android fragt dann, ob Sie die App aktualisieren möchten. Ihre Einstellungen und Nachrichten bleiben
erhalten. **Deinstallieren Sie die App vorher nicht**, sonst gehen Ihre Daten verloren.

Wer automatisch nach neuen Versionen suchen möchte, kann die kostenlose App
[Obtainium](https://github.com/ImranR98/Obtainium) verwenden.

## Hilfe, wenn etwas nicht klappt

**Die Datei lässt sich nicht installieren.**
Haben Sie den Schalter aus Schritt 4 eingeschaltet? Ist der Download vollständig? Hat Ihr Handy
mindestens Android 8? Laden Sie die Datei sonst noch einmal.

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
Schalten Sie die [Akku-Optimierung](#3-akku-optimierung-ausschalten) aus.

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
