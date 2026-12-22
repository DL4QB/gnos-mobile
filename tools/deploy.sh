#!/usr/bin/env bash
# Bauen, installieren, starten, Log zeigen.
#   tools/deploy.sh [Geraet]     Geraet = Seriennummer oder IP:Port aus "adb devices"
set -euo pipefail
cd "$(dirname "$0")/.."
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"
if [ $# -ge 1 ]; then export ANDROID_SERIAL="$1"; fi
./gradlew --offline assembleGithubDebug
mkdir -p dist
cp app/build/outputs/apk/github/debug/app-github-debug.apk dist/gnos-mobile-debug.apk
"$ADB" install -r dist/gnos-mobile-debug.apk
"$ADB" shell monkey -p de.gnos.mobile 1 >/dev/null
"$ADB" logcat -s gnosm
