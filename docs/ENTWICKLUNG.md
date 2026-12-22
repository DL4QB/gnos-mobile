# gnos mobile: fuer Entwickler

PC-Gegenstelle: https://github.com/DL4QB/gnos-ng

## Bauen

JDK 17, Android SDK (Plattform 37.2, NDK 29, CMake 3.31.6); `local.properties`
mit `sdk.dir`.

    ./gradlew assembleGithubDebug

Fertige APK: `dist/gnos-mobile-debug.apk` (von `tools/deploy.sh` erneuert).
Varianten: `github` (GitHub/APK mit Selbst-Update) und `play` (Google Play ohne
eingeschraenkte Berechtigungen und ohne In-App-Update); Play-Bundle:
`./gradlew bundlePlayRelease` -> `app/build/outputs/bundle/playRelease/app-play-release.aab`.
Android ab 8.0, fuer die Funk-Schnittstellen mit USB-OTG.

## Aufs Handy

1. Am Handy: Entwickleroptionen freischalten, USB-Debugging einschalten.
2. Per Kabel anschliessen, Rueckfrage am Handy bestaetigen.
3. `tools/deploy.sh` baut, installiert, startet und zeigt das Log (`gnosm`).

Ohne Kabel (noetig, sobald Funkgeraet oder Digirig am USB-Anschluss stecken):
"Kabelloses Debugging" einschalten, dann

    tools/adb-wlan.sh IP:Kopplungsport Code IP:Verbindungsport
    tools/deploy.sh IP:Verbindungsport

## Aufbau

    app/        Oberflaeche, Kern (core/), Funkstrecken (radio/)
    protocol/   AX.25, KISS, AX.25-Verbindungen, GNOS-Chat und -Mail (reines Kotlin)
    native/     Modem und FX.25 aus Direwolf 1.8.1, JNI
    docs/       Analyse des Protokolls und Entscheidungen

`core/Api.kt` ist die Grenze zwischen Oberflaeche und Funkteil, `core/RealCore.kt`
der Ablauf, `core/Transport.kt` Sendewarteschlange und AX.25.

## Tests

    ./gradlew testGithubDebugUnitTest   App, Funkstrecken, Ablage, Transport
    protocol/test.sh              Rahmen und Anmeldung gegen die Python-Module
    protocol/test_link.sh         AX.25-Verbindungen gegen link.py
    protocol/test_gnos.sh         Chat, Mail, Rundruf gegen app.py, smtp.py
    tools/e2e.sh                  Kern gegen ein echtes PC-gnos (127.0.0.1)
    native/test.sh                Modem gegen Direwolf-Werkzeuge

Die Vergleichstests lesen `~/gnos/gnos-ng`, aendern dort nichts und senden
nicht. `native/test.sh` und die `protocol/`-Skripte erwarten Werkzeuge in
`~/.cache/gnos-mobile-tools`.

