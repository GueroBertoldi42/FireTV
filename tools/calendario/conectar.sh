#!/bin/bash
# Abre en tu navegador la página para conectar iCloud. El resultado queda en el llavero de la Mac.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; REPO="$(cd "$HERE/../.." && pwd)"
JAVA_HOME="${JAVA_HOME:-$(cd "$REPO/.." && pwd)/tools/jdk/Contents/Home}"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
SRC="$REPO/android/src/app/firetv/home"
"$JAVA_HOME/bin/javac" -nowarn -d "$OUT" "$SRC/CalDav.java" "$SRC/CalSetupServer.java" "$HERE/ConectarMac.java" 2>&1 | grep -v '^Note' || true
"$JAVA_HOME/bin/java" -cp "$OUT" ConectarMac
