#!/bin/bash
# Pasa la cuenta guardada en el llavero a la app Inicio de la tele, por ADB, sin abrir nada en pantalla.
# Uso: a-la-tele.sh            (pasar)     a-la-tele.sh --borrar   (desconectar en la tele y borrar del llavero)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; REPO="$(cd "$HERE/../.." && pwd)"
ADB="${ADB:-$(cd "$REPO/.." && pwd)/tools/platform-tools/adb}"; DEV="${FT_IP:-192.168.68.110}:5555"
SERVICE="FireTV · calendario iCloud"
"$ADB" connect "$DEV" >/dev/null
if [ "${1:-}" = "--borrar" ]; then
  "$ADB" -s "$DEV" shell am broadcast -n app.firetv.home/.CalImportReceiver -a app.firetv.home.CAL_IMPORT --ez disconnect true | grep -o 'data="[^"]*"' || true
  security delete-generic-password -s "$SERVICE" -a firetv >/dev/null 2>&1 && echo "Borrado del llavero" || true
  exit 0
fi
BLOB="$(security find-generic-password -s "$SERVICE" -a firetv -w 2>/dev/null)" || { echo "No hay cuenta en el llavero. Corre primero conectar.sh"; exit 1; }
R="$("$ADB" -s "$DEV" shell am broadcast -n app.firetv.home/.CalImportReceiver -a app.firetv.home.CAL_IMPORT --es data "$BLOB" | grep -o 'data="[^"]*"' || true)"
unset BLOB
echo "Tele: ${R:-sin respuesta (¿está instalada la versión nueva de Inicio?)}"
