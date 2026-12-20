# Vorgemerkte Erweiterungen

Stand 20.12.2026: **Punkte 1 bis 6 sowie Dateiuebertragung (1:1-Chat) und
Mail-Anhaenge (bis 50.000 Byte) sind umgesetzt.** Sie wurden nach Freigabe
umgesetzt und mit Unit- und E2E-Tests (`tools/e2e.sh`) geprueft.

Reihenfolge nach Aufwand gegen Nutzen:

| Nr. | Erweiterung | Aufwand | Nutzen | Stand |
|---|---|---|---|---|
| 1 | Fehlgeschlagene Mail erneut senden | klein | hoch | umgesetzt |
| 2 | Benachrichtigung bei neuer Post | klein | hoch | umgesetzt |
| 3 | Eigenes App-Symbol | klein | Aussehen | umgesetzt |
| 4 | Digipeater-Wege | mittel | hoch | umgesetzt |
| 5 | Abgebrochene Mail fortsetzen | groß | mittel | umgesetzt |
| 6 | Dateien im 1:1-Chat und Mail-Anhaenge (bis 50 kB) | mittel | hoch | umgesetzt |
| 7 | Mail ueber die naechste gehoerte Station | mittel | hoch | umgesetzt |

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
