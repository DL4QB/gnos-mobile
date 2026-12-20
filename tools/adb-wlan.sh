#!/usr/bin/env bash
# Kabelloses Debugging: koppeln und verbinden.
#   tools/adb-wlan.sh IP:Kopplungsport Code IP:Verbindungsport   (erstes Mal)
#   tools/adb-wlan.sh IP:Verbindungsport                         (schon gekoppelt)
set -euo pipefail
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"
case $# in
    1) "$ADB" connect "$1" ;;
    3) "$ADB" pair "$1" "$2"; "$ADB" connect "$3" ;;
    *) sed -n '2,4p' "$0" >&2; exit 2 ;;
esac
"$ADB" devices -l
