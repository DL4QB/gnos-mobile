# Phase B: Analyse PC-gnos (Referenz gnos-ng, https://github.com/DL4QB/gnos-ng, Stand 0.47.37, 20.12.2026)

## Schichten
Alle drei Schnittstellen tragen AX.25-Rahmen. HAMNET = AX.25 in KISS ueber TCP, Funk = AX.25 ueber Modem.

## HAMNET (gnos_ng/hamnet.py, ports.py:2408)
- Vorgabe dl4qb.ikev2.hamnet.cloud:8093. Server sendet Kennzeile `GNOS-HAMNET <call> <ver> nonce=<hex>`.
- Anmeldung: UI-Rahmen an `ID` mit auth=HMAC-SHA256(key, "<nonce>|<Grundrufzeichen>"), 32 Hex. Antwort GNOS-HAMNET-OK / -ERR.

## Modem UKW (radios.py:_direwolf_text)
- Direwolf, MODEM 2400 (V.26 B, auch 1200 moeglich), FX25TX 16, TXDELAY 60 (600 ms), TXTAIL 10, SLOTTIME 20, PERSIST 35, DWAIT 45.
- Windows-Paket: Direwolf 1.8.1 (GPL-2.0-or-later).

## AX.25 (ax25.py, link.py)
- Verbunden: SABM/UA/DM/DISC, I, RR/RNR/REJ; paclen 256, maxframe 4. Adressen standardkonform verschoben.
- SSID 7 = Mail (fest, nie Stationsrufzeichen).

## Chat / Rundruf (app.py)
- 1:1: Connect, `GNOS/1 HELLO <call> <host> caps=...`, `GNOS/1 CHAT <text>` je Zeile.
- Rundruf: UI an BEACON, `GNOS/1 BROADCAST <call> <text> ~NNNN` (Pruefziffer: bccheck.py).
- `GNOS/1 UKW ...` (Drosselung) kann die App ignorieren.

## Postfach
- Senden: Connect zum Forwarder (DB0SEP-2 bzw. HF DL4QB-2), HELLO, `GNOS/1 MAIL <b64>` oder MAILB/MAILEND, Antwort MAILOK/MAILERR (app.py:_mercury_send_mail).
- Abholen: UI `GNOS/1 MAILQ <call>` an den Forwarder, Antwort `GNOS/1 MAILQA <n>`; danach ruft der Forwarder <Grundruf>-7 an und spricht SMTP-Lite (smtp.py). App braucht also eingehende Verbindungen und SMTP-Server auf -7.
- Forwarder behandelt das eigene Grundrufzeichen als eigene Post: App mit gleichem Grundruf wie der Forwarder kann keine Mail abholen.

## Monitor
- Zeit, RX/TX, `SRC>DST [via ..] TYP P/F N(S)/N(R) PID : Text` (ax25.Frame.describe).

## PTT
- Digirig Lite (0d8c:0012): CM108-HID, GPIO 3, Report `00 00 <mask> <mask> 00` (hwdetect.cm108_report); kein CP2102/RTS. Android: USB-HID ueber UsbManager, USB-Berechtigung fuer Audiogeraet braucht RECORD_AUDIO.
- IC-7100: CI-V Adresse 0x88, `FE FE 88 E0 1C 00 01/00 FD` (CP210x, usb-serial-for-android).

## Entscheidung Modem (20.12.2026, Betreiber: Aufwand gegen Nutzen pruefen)
- Direwolf 1.8.1 per NDK, kein Eigenbau: gleiche Implementierung wie beim Master, FX.25 enthalten, atest/gen_packets zeigen, dass der Kern ohne Soundkarte laeuft.
- QPSK 2400: V.26 B (Direwolf-Vorgabe bei MODEM 2400), Traeger 1800 Hz, 1200 Symbole/s.
- App damit GPL-2.0-or-later (wie GNOS). Rest (KISS, AX.25, Mail, Chat, UI) in Kotlin.

## Referenzprojekte (Hinweis des Nutzers, 20.12.2026)
- FT8CN (github N0BOY/FT8CN, MIT): IC-7100 CI-V 0x88, 19200 Bd; eigene Kopie der usb-serial-Treiber (CP21xx).
- codec2_talkie (sh123, GPL-2): usb-serial-for-android, setPreferredDevice fuer USB-Audio, PTT ueber DTR/RTS.
- APRSdroid (ge0rg, GPL-2): AFSK ueber AudioTrack; CM108-HID-PTT fehlt (Issue #376 offen).
- qFT8 (lquesada): Quellcode nicht veroeffentlicht.
- Digirig Lite (digirig.net/product/digirig-lite): PTT per CM108 GPIO3 oder per Ton auf dem rechten Kanal (VOX, ab Rev. 1.2 verbessert).
  Vorschlag: Ton-PTT als Vorgabe (keine USB-Berechtigung), HID nur bei Bedarf. Kein Referenzprojekt macht CM108-HID unter Android.
- Risiko: Systemtoene des Handys koennen bei VOX den Sender tasten.
- Berichte: Pixel 8 Pro erkennt das Lite teils nur ueber einen USB-Hub.

## Live-Befund CSL (20.12.2026, nur gelesen; GNOS 0.47.36, Direwolf 1.7)
- Funkport: MODEM 2400 = QPSK V.26 B ("compatible with MFJ-2400", 44100 Hz), FX25TX 16, TXDELAY 60, TXTAIL 10, DWAIT 35, PERSIST 96, SLOTTIME 12, paclen 200, maxframe 4.
- Senden Client -> DL4QB-2: SABM/UA, beidseitig GNOS/1 HELLO, GNOS/1 MAILX/MAILRES (mailresume1; ohne die Faehigkeit MAIL/MAILB), MAILOK, DISC.
- Abholen: MAILQ/MAILQA, dann DL4QB-2 -> <Client>-7: SABM/UA, SMTP-Lite 220/EHLO/250/MAIL/250/RCPT/250/XMAIL.../354 ...
- Haeufig auf Funk, fuer die App nur zu ignorieren: GNOS/1 MESH, UKW, BBSYNC, IMGSYNC. Verbindungen auch ueber Digipeater (via-Pfad).
