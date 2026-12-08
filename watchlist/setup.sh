#!/bin/zsh
# Configura y despliega el backend del watchlist en TU proyecto de Supabase.
# Las llaves se piden aquí, se guardan en el Llavero de macOS y se mandan solo a Supabase:
# nunca quedan en archivos del repo ni en el chat.
#
#   ./setup.sh keys     guarda TMDB y Anthropic en el Llavero (pide cada una, sin mostrarla)
#   ./setup.sh deploy   enlaza el proyecto, sube la base, los secretos y las 3 funciones
#   ./setup.sh undo     borra las llaves del Llavero (el proyecto en Supabase se borra desde su web)
set -e
cd "${0:A:h}"
SVC=firetv-watchlist

ask() { # nombre, descripción
  local v; print -n "$2: "; read -rs v; print
  [[ -z "$v" ]] && { print "  (vacío, no guardé nada)"; return; }
  security add-generic-password -U -s $SVC -a "$1" -w "$v" && print "  ✓ $1 guardada en el Llavero"
}
get() { security find-generic-password -s $SVC -a "$1" -w 2>/dev/null; }
# CLI de Supabase: la instalada si existe; si no, la oficial vía npm (npx la descarga la primera vez).
sb() { if command -v supabase >/dev/null; then supabase "$@"; else npx -y supabase@latest "$@"; fi; }

case "$1" in
  keys)
    ask TMDB_TOKEN "TMDB · API Read Access Token (el largo, empieza con eyJ)"
    ask ANTHROPIC_API_KEY "Anthropic · API key (empieza con sk-ant-)"
    ;;
  deploy)
    command -v supabase >/dev/null || command -v npx >/dev/null || { print "Falta Node.js (https://nodejs.org) o la CLI de Supabase"; exit 1; }
    [[ -n "$(get TMDB_TOKEN)" && -n "$(get ANTHROPIC_API_KEY)" ]] || { print "Primero: ./setup.sh keys"; exit 1; }
    # Lo ya hecho se salta: sesión iniciada y proyecto enlazado.
    if [[ -f supabase/.temp/project-ref ]]; then REF=$(<supabase/.temp/project-ref); print "Proyecto enlazado: $REF"
    else
      print -n "Project ref de Supabase (Settings → General, p. ej. abcd1234efgh): "; read -r REF
      sb projects list >/dev/null 2>&1 || sb login   # abre el navegador; tú inicias sesión
      sb link --project-ref "$REF"                   # puede pedir la contraseña de la base (la escribes tú)
    fi
    sb db push --remote                              # crea las tablas en tu proyecto (pide la contraseña de la base)
    sb secrets set TMDB_TOKEN="$(get TMDB_TOKEN)" ANTHROPIC_API_KEY="$(get ANTHROPIC_API_KEY)"
    sb functions deploy tmdb --use-api               # --use-api: se empaqueta en Supabase, sin Docker
    sb functions deploy recommend --use-api
    sb functions deploy tv --use-api --no-verify-jwt
    sb functions deploy refresh --use-api --no-verify-jwt
    print "\n✓ Listo. Ahora pon la URL y la anon key en docs/watchlist/config.js (Settings → API)."
    ;;
  undo)
    security delete-generic-password -s $SVC -a TMDB_TOKEN >/dev/null 2>&1 || true
    security delete-generic-password -s $SVC -a ANTHROPIC_API_KEY >/dev/null 2>&1 || true
    print "✓ Llaves borradas del Llavero"
    ;;
  *) sed -n '2,9p' "$0" ;;
esac
