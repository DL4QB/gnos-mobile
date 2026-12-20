# gnos mobile: Projektregeln

Android-App, Paket `de.gnos.mobile`, Kotlin + Jetpack Compose, minSdk 26. Erweiterungen: `docs/ERWEITERUNGEN.md`. Protokolle: `docs/ANALYSE.md`.
Ziel (Betreiber): AX.25 ueber UKW mit 2400 Bd QPSK zum Master DL4QB. Aufwand immer gegen Nutzen pruefen, Vorhandenes (Direwolf) wiederverwenden.

## Grundregeln

- In GNOS_SRC wird **nichts** verändert, kein Commit, kein Build. Es dient nur als Referenz.
- Gearbeitet wird ausschließlich in APP_DIR. Lege dort `git init` an und committe nach jeder Phase.
- Die Einstellungen am Handy (Entwickleroptionen, USB-Debugging, kabelloses Debugging) macht der Nutzer selbst. Wo du etwas vom Nutzer brauchst, **halte an und frage** (markiert mit ⏸).
- **Senden (PTT) nur nach ausdrücklicher Freigabe** des Nutzers im Chat. Vor dem ersten Sendetest fragen, ob Dummyload oder kleine Leistung angeschlossen ist.
- `sudo`-Befehle: Wenn du kein sudo ausführen darfst, gib dem Nutzer den fertigen Befehl zum Kopieren und warte.
- Keine Funktionen ohne Auftrag des Betreibers bauen; Vorschlaege als Liste nennen.

## Funktionsumfang
Postfach (mit Anhaengen bis 50 kB), Chat 1:1 (mit Dateien), Rundruf, MHeard, Monitor, Bake,
Ausweichstation fuer Mail; Schnittstellen Digirig Lite, IC-7100, IC-7300, IC-705, HAMNET.
Nicht enthalten: Web-Oberflaeche, Bilder-Pinnwand, MeshCom, Mercury/KW, Mail-Internet-Gateway,
BBS-Admin, Sync.

## Delegierte Auftraege
Nur im zugewiesenen Verzeichnis arbeiten. Kein Netz, kein ssh, kein sudo, kein Commit, nichts ausserhalb dieses Verzeichnisses aendern. Codekommentare deutsch ohne Umlaute.

## Bauen und Installieren
    export ANDROID_HOME=$HOME/Android/Sdk
    # JDK 17: org.gradle.java.home in ~/.gradle/gradle.properties
    ./gradlew assembleDebug
    ./gradlew installDebug
    adb logcat -s gnosm

## Veroeffentlichen (https://github.com/DL4QB/gnos-mobile)
1. `versionName` und `versionCode` in `app/build.gradle.kts` erhoehen, Abschnitt `## <Version>` in `CHANGELOG.md`.
2. Bei Aenderungen an der Oberflaeche Bilder in `docs/img/` und die README anpassen. Bilder nur mit
   Platzhalter-Rufzeichen und ohne private Dateinamen, Netze oder Adressen.
3. Committen, dann `tools/release.sh`. Veroeffentlicht wird nur nach ausdruecklicher Freigabe.

Keystore (`~/.android-keys/`), Passwoerter, `keystore.properties`, `local.properties` und Tokens
kommen **nie** ins Repository. Das Passwort tippt nur der Betreiber selbst.
