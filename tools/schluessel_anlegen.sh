#!/bin/bash
# Legt einmalig den Release-Signaturschluessel an. Das Passwort wird nur hier im
# Terminal eingegeben. Bitte in einem eigenen Terminalfenster ausfuehren.
set -euo pipefail
APP_DIR="$(cd "$(dirname "$0")/.." && pwd)"
KEY_DIR="${KEYSTORE_DIR:-$HOME/.android-keys}"
KEY_FILE="$KEY_DIR/gnos-mobile-release.jks"
PROPS="$APP_DIR/keystore.properties"
[ -t 0 ] || { echo "Bitte in einem eigenen Terminal ausfuehren."; exit 1; }
if [ -e "$KEY_FILE" ]; then echo "Schluessel existiert bereits: $KEY_FILE (nichts geaendert)"; exit 1; fi
read -rsp "Neues Passwort (mindestens 8 Zeichen): " p1; echo
read -rsp "Passwort wiederholen: " p2; echo
[ "$p1" = "$p2" ] || { echo "Die Eingaben sind verschieden."; exit 1; }
[ "${#p1}" -ge 8 ] || { echo "Zu kurz."; exit 1; }
case "$p1" in *\\*) echo "Bitte ohne Rueckstrich (\\)."; exit 1;; esac
umask 077
mkdir -p "$KEY_DIR"
GNOS_PASS="$p1" keytool -genkeypair -keystore "$KEY_FILE" -alias gnos-mobile -keyalg RSA \
    -keysize 4096 -validity 10000 -dname "CN=DL4QB, O=gnos mobile" \
    -storepass:env GNOS_PASS -keypass:env GNOS_PASS
printf 'storeFile=%s\nkeyAlias=gnos-mobile\nstorePassword=%s\nkeyPassword=%s\n' "$KEY_FILE" "$p1" "$p1" > "$PROPS"
echo
echo "Fertig. WICHTIG: $KEY_FILE und das Passwort an einem zweiten Ort sichern."
echo "Ohne diesen Schluessel laesst sich spaeter kein Update ueber die alte Version installieren."
