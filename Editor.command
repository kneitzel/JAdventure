#!/bin/bash
# The example opens as a template. A path argument opens a world for editing.
set -euo pipefail
if [[ $# -gt 0 && "$1" != /* ]]; then set -- "$PWD/$1"; fi
cd "$(dirname "$0")"
app=editor/target/app/JAdventureEditor.app/Contents/MacOS/JAdventureEditor
input=editor/target/app/JAdventureEditor.app/Contents/app
if [[ ! -x "$app" ]] || ! compgen -G "$input/world-*.jar" >/dev/null ||
        ! cmp -s "$input/legal/client/Temurin-NOTICE.txt" legal/client/Temurin-NOTICE.txt; then
    ./mvnw -B -ntp -Dquarkus.analytics.disabled=true -pl editor -am package
fi
exec "$app" "--template=$PWD/docs/examples/muehlenweg.json" "$@"
