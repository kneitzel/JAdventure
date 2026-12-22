#!/bin/bash
# The example opens as a template. A path argument opens a world for editing.
set -euo pipefail
if [[ $# -gt 0 && "$1" != /* ]]; then set -- "$PWD/$1"; fi
cd "$(dirname "$0")"
app=client/target/app/JAdventure.app/Contents/MacOS/JAdventure
if [[ ! -x "$app" ]] || ! compgen -G "client/target/app/JAdventure.app/Contents/app/world-*.jar" >/dev/null; then
    ./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl client -am package
fi
exec "$app" --editor "--template=$PWD/docs/examples/muehlenweg.json" "$@"
