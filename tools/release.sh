#!/usr/bin/env bash
# Baut die signierte APK, prueft sie und veroeffentlicht Stand und Release auf GitHub.
# Aufruf: tools/release.sh        (fragt vor dem Hochladen)
#         tools/release.sh --ja   (ohne Rueckfrage, nur nach Freigabe des Betreibers)
#         tools/release.sh --anleitung [--ja]   (nur README und docs/, keine neue Version)
# Das oeffentliche Repository bekommt je Version genau einen Commit; die lokale
# Historie bleibt privat.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="$HOME/.local/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

REPO=DL4QB/gnos-mobile
URL="https://github.com/$REPO.git"
AUTOR=DL4QB
MAIL=dl4qb@darc.de

fehler() { echo "Abbruch: $*" >&2; exit 1; }

NUR_ANLEITUNG=0
JA=0
OHNE_TESTS=0
for a in "$@"; do
    case "$a" in
        --anleitung) NUR_ANLEITUNG=1 ;;
        --ja) JA=1 ;;
        --ohne-tests) OHNE_TESTS=1 ;;
        *) fehler "unbekannte Option $a" ;;
    esac
done

command -v gh >/dev/null || fehler "GitHub-Werkzeug gh fehlt"
[ "$(gh api user -q .login 2>/dev/null)" = "$AUTOR" ] || fehler "nicht als $AUTOR angemeldet: gh auth login"
[ -z "$(git status --porcelain)" ] || fehler "Arbeitsverzeichnis nicht sauber, erst committen"
if git ls-files | grep -qE '(^|/)(keystore\.properties|local\.properties)$|\.(jks|keystore)$'; then
    fehler "Geheimnisdatei ist in Git erfasst"
fi
git_gh() { git -c credential.helper= -c 'credential.helper=!gh auth git-credential' "$@"; }
bestaetigen() {
    [ "$JA" = 1 ] && return
    [ -t 0 ] || fehler "keine Rueckfrage moeglich (--ja nur nach Freigabe)"
    read -r -p "Jetzt veroeffentlichen? (ja/nein) " a
    [ "$a" = "ja" ] || fehler "nicht bestaetigt"
}
oeffentlicher_commit() {   # $1 Meldung, weitere Argumente: Eltern
    # KI-/Agenten-Artefakte gehoeren nie in das oeffentliche Repository
    local tmpidx tree
    tmpidx=$(mktemp -u /tmp/gnos-mobile-index.XXXXXX)
    GIT_INDEX_FILE=$tmpidx git read-tree HEAD
    GIT_INDEX_FILE=$tmpidx git rm -r --cached --quiet --ignore-unmatch -- \
        CLAUDE.md AGENTS.md GEMINI.md .claude .opencode .codex .cursorrules \
        .aider.conf.yml .github/copilot-instructions.md >/dev/null 2>&1 || true
    # weitere KI-Dateien in Unterverzeichnissen entfernen
    while IFS= read -r path; do
        [ -n "$path" ] && GIT_INDEX_FILE=$tmpidx git rm --cached --quiet --ignore-unmatch -- "$path" >/dev/null 2>&1 || true
    done < <(GIT_INDEX_FILE=$tmpidx git ls-files | grep -Ei '(^|/)(CLAUDE|AGENTS|GEMINI)(\.[A-Za-z0-9]+)?$|(^|/)\.(claude|opencode|codex|aider)(/|$)|copilot-instructions\.md$' || true)
    tree=$(GIT_INDEX_FILE=$tmpidx git write-tree)
    rm -f "$tmpidx"
    GIT_AUTHOR_NAME=$AUTOR GIT_AUTHOR_EMAIL=$MAIL GIT_COMMITTER_NAME=$AUTOR GIT_COMMITTER_EMAIL=$MAIL \
        git commit-tree "$tree" "${@:2}" -m "$1"
}

if [ "$NUR_ANLEITUNG" = 1 ]; then
    git_gh fetch -q "$URL" main
    ALT=$(git rev-parse FETCH_HEAD)
    GEAENDERT=$(git diff --name-only "$ALT" HEAD)
    [ -n "$GEAENDERT" ] || fehler "nichts geaendert"
    if echo "$GEAENDERT" | grep -qvE '(\.md$|^docs/|^tools/release\.sh$|^HAMNET_auf_dem_Smartphone\.pdf$)'; then
        fehler "auch Programmteile geaendert: dafuer eine neue Version veroeffentlichen"
    fi
    echo "Ziel: https://github.com/$REPO (oeffentlich), nur Anleitung:"
    echo "$GEAENDERT"
    bestaetigen
    git_gh push "$URL" "$(oeffentlicher_commit "Anleitung ueberarbeitet" -p "$ALT"):refs/heads/main"
    exit 0
fi

[ -f keystore.properties ] || fehler "Signaturschluessel fehlt: zuerst tools/schluessel_anlegen.sh"
VERSION=$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts)
[ -n "$VERSION" ] || fehler "versionName nicht gefunden"
TAG="v$VERSION"

if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
    fehler "Release $TAG gibt es schon: versionName und versionCode erhoehen"
fi
# Die App erkennt ein Update nur am hoeheren versionCode
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
[ -n "$CODE" ] || fehler "versionCode nicht gefunden"
ALT_CODE=$(curl -fsSL --max-time 20 "https://github.com/$REPO/releases/latest/download/update.properties" 2>/dev/null \
    | sed -n 's/^versionCode=//p' || true)
[ -z "$ALT_CODE" ] || [ "$CODE" -gt "$ALT_CODE" ] || fehler "versionCode $CODE nicht hoeher als veroeffentlicht ($ALT_CODE)"
NOTIZ=$(awk -v v="## $VERSION" 'index($0, v) == 1 {an=1; next} /^## / {an=0} an' CHANGELOG.md)
[ -n "$NOTIZ" ] || fehler "kein Abschnitt '## $VERSION' in CHANGELOG.md"

if [ "$OHNE_TESTS" = 1 ]; then
    ./gradlew assembleGithubRelease
else
    ./gradlew testGithubDebugUnitTest assembleGithubRelease
fi
APK=app/build/outputs/apk/github/release/app-github-release.apk
[ -f "$APK" ] || fehler "signierte APK fehlt: $APK"
APKSIGNER=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
"$APKSIGNER" verify --print-certs "$APK"
PDF=HAMNET_auf_dem_Smartphone.pdf
[ -f "$PDF" ] || fehler "HAMNET-Anleitung fehlt im Root: $PDF"

AUS=dist/release
rm -rf "$AUS" && mkdir -p "$AUS"
cp "$APK" "$AUS/gnos-mobile.apk"            # fester Name fuer releases/latest/download
cp "$APK" "$AUS/gnos-mobile-$VERSION.apk"
cp "$PDF" "$AUS/$PDF"
(cd "$AUS" && for f in *.apk; do sha256sum "$f" > "$f.sha256"; done)
# Diese Datei fragt die App ab (In-App-Update)
printf 'versionCode=%s\nversionName=%s\nsha256=%s\nsize=%s\n' "$CODE" "$VERSION" \
    "$(sha256sum "$AUS/gnos-mobile.apk" | cut -d' ' -f1)" "$(stat -c %s "$AUS/gnos-mobile.apk")" > "$AUS/update.properties"

{
    echo "$NOTIZ"
    echo
    echo "Neu hier? Die bebilderte Anleitung finden Sie hier:"
    echo "https://github.com/$REPO#installation-schritt-für-schritt"
    echo
    echo "HAMNET auf dem Smartphone – Einsteiger-Anleitung (PDF):"
    echo "https://github.com/$REPO/blob/main/$PDF"
} > "$AUS/notizen.md"

echo
echo "Ziel: https://github.com/$REPO (oeffentlich), Release $TAG"
echo "Hochgeladen werden $(git ls-files | wc -l) Dateien Quellcode und Anleitung sowie:"
ls -l "$AUS"/*.apk "$AUS"/*.sha256 "$AUS/update.properties" "$AUS/$PDF"
bestaetigen

if ! gh repo view "$REPO" >/dev/null 2>&1; then
    gh repo create "$REPO" --public --disable-wiki \
        --description "gnos mobile – schlanker Android-Ableger von gnos: Monitor, Postfach, Funk-Chat"
fi
ELTERN=()
if git_gh fetch -q "$URL" main 2>/dev/null; then
    ELTERN=(-p "$(git rev-parse FETCH_HEAD)")
fi
COMMIT=$(oeffentlicher_commit "gnos mobile $VERSION" "${ELTERN[@]}")
git_gh push "$URL" "$COMMIT:refs/heads/main"

for t in amateur-radio ham-radio packet-radio ax25 android hamnet; do
    gh repo edit "$REPO" --add-topic "$t"
done

gh release create "$TAG" -R "$REPO" --target main --title "gnos mobile $VERSION" \
    --notes-file "$AUS/notizen.md" \
    "$AUS/gnos-mobile.apk" "$AUS/gnos-mobile.apk.sha256" \
    "$AUS/gnos-mobile-$VERSION.apk" "$AUS/gnos-mobile-$VERSION.apk.sha256" "$AUS/update.properties" \
    "$AUS/$PDF"

# Gegenprobe: der feste Link liefert genau die gebaute Datei
# (GitHub liefert releases/latest/download/ kurz ueber den CDN-Cache noch aus der Vorversion)
TMP=$(mktemp)
OK=0
for i in $(seq 1 20); do
    if curl -fsSL --max-time 60 -o "$TMP" "https://github.com/$REPO/releases/latest/download/gnos-mobile.apk" \
        && cmp -s "$TMP" "$AUS/gnos-mobile.apk"; then OK=1; break; fi
    sleep 8
done
rm -f "$TMP"
[ "$OK" = 1 ] || fehler "Download weicht von der gebauten APK ab"
# GitHub liefert releases/latest/download/ kurz ueber den CDN-Cache noch aus der Vorversion
OK=0
for i in $(seq 1 20); do
    if curl -fsSL --max-time 30 "https://github.com/$REPO/releases/latest/download/update.properties" \
        | cmp -s - "$AUS/update.properties"; then OK=1; break; fi
    sleep 8
done
[ "$OK" = 1 ] || fehler "update.properties auf GitHub weicht ab"
echo "Fertig: https://github.com/$REPO/releases/tag/$TAG"
