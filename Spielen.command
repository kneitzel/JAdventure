#!/bin/bash
# Open one local world and stop it after the last game window closes.
set -euo pipefail
cd "$(dirname "$0")"
if [[ -n "${!JADV_DB_@}" || -n "${JADV_CONFIG+x}" || "${JADV_MODE-DEMO}" != DEMO ]]; then
    echo "Lokale Demo ohne JADV_DB_* und JADV_CONFIG starten. Betriebsart DEMO wählen." >&2
    exit 2
fi
. .mvn/temurin.sh
app=client/target/app/JAdventure.app/Contents/MacOS/JAdventure
jar=server/target/quarkus-app/quarkus-run.jar
notice=client/target/app/JAdventure.app/Contents/app/legal/client/Temurin-NOTICE.txt
if [[ ! -x "$app" || ! -f "$jar" ]] || ! cmp -s "$notice" "$JAVA_HOME/NOTICE"; then
    ./mvnw -B -ntp -Dquarkus.analytics.disabled=true package
fi
port=${JADV_PORT:-8787}
save=${JADV_SAVE:-saves}
mkdir -p "$save"
log=$(mktemp "${TMPDIR:-/tmp}/jadventure.XXXXXX")
echo "${JADV_LEVEL:-Drachenwiese} auf Port $port · Spielstand $save"
java "-Djadv.save=$save" "-Dquarkus.http.port=$port" -jar "$jar" >"$log" 2>&1 &
host=$!
children=()
finish() {
    for pid in "${children[@]:-}" "$host"; do
        if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" || true; fi
    done
    cat "$log"
    rm -f "$log"
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
for i in {1..150}; do
    if grep -q 'Listening on:' "$log"; then break; fi
    kill -0 "$host" 2>/dev/null || exit 1
    sleep .1
done
grep -q 'Listening on:' "$log" || exit 1
echo 'Das Terminal offen lassen. Zum Beenden alle Spielfenster schließen.'
if [[ ${1:-} == --two ]]; then
    for name in Robin Mira; do
        "$app" "--server=ws://127.0.0.1:$port" "--player=$name" --pair=true &
        children+=("$!")
    done
else
    "$app" --meadow "--server=ws://127.0.0.1:$port" &
    children+=("$!")
fi
for child in "${!children[@]}"; do
    wait "${children[$child]}" || true
    children[$child]=""
done
