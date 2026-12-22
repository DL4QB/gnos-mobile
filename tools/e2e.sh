#!/usr/bin/env bash
# Gesamttest: App-Kern gegen ein echtes PC-gnos (Wegwerf-Instanz auf 127.0.0.1, ohne Funk).
#   tools/e2e.sh [gnos-ng-Ordner]      (Vorgabe ~/gnos/gnos-ng, wird nur gelesen)
set -euo pipefail
cd "$(dirname "$0")/.."
export GNOS_SRC="${1:-$HOME/gnos/gnos-ng}"
./gradlew --offline --console=plain testGithubDebugUnitTest --tests de.gnos.mobile.core.E2eTest --rerun
