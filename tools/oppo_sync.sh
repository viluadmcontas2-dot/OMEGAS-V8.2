#!/bin/sh
set -eu
DIRECTION=${1:-}
case "$DIRECTION" in 'S20>OPPO'|'OPPO>S20') ;; *) echo 'FALHA direção inválida' >&2; exit 2;; esac
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
SRC=${OPPO_SYNC_SOURCE:-$ROOT/estudo-2026-11-29}
DST=${OPPO_SYNC_DEST:-/sdcard/Documents/OMEGAS-ESTUDO-2026-11-29}
ADB=${OPPO_ADB:-oppo-adb}
[ "$DIRECTION" = 'S20>OPPO' ] || { echo 'FALHA OPPO->S20 indisponível neste escopo' >&2; exit 2; }
[ -d "$SRC" ] || { echo 'FALHA origem ausente' >&2; exit 1; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT HUP INT TERM
mkdir -p "$TMP/files"
find "$SRC" -type f ! -name MANIFESTO.sha256 -print > "$TMP/list"
while IFS= read -r FILE; do
  REL=${FILE#"$SRC"/}; CLEAN="$TMP/files/$REL"
  mkdir -p "$(dirname "$CLEAN")"
  sed '/VIN[[:space:]]*:/Id' "$FILE" > "$CLEAN"
done < "$TMP/list"
(cd "$TMP/files" && find . -type f -exec sha256sum '{}' \; | sed 's#  ./#  #' > "$TMP/MANIFESTO.sha256")
(cd "$TMP/files" && sha256sum -c "$TMP/MANIFESTO.sha256" >/dev/null) || { echo 'FALHA manifesto local' >&2; exit 1; }
"$ADB" shell "mkdir -p '$DST'" >/dev/null || { echo 'FALHA Oppo inacessível' >&2; exit 1; }
COUNT=0
find "$TMP/files" -type f -print > "$TMP/clean-list"
while IFS= read -r FILE; do
  REL=${FILE#"$TMP/files"/}; TARGET="$DST/$REL"
  REMOTE_MTIME=$("$ADB" shell "stat -c %Y '$TARGET' 2>/dev/null || echo 0" | tr -d '\r')
  LOCAL_MTIME=$(stat -c %Y "$FILE")
  case "$REMOTE_MTIME" in ''|*[!0-9]*) REMOTE_MTIME=0;; esac
  [ ! -e "$TARGET" ] || [ "$LOCAL_MTIME" -gt "$REMOTE_MTIME" ] || continue
  "$ADB" shell "mkdir -p '$(dirname "$TARGET")'" >/dev/null
  "$ADB" push "$FILE" "$TARGET" >/dev/null || { echo 'FALHA ao copiar' >&2; exit 1; }
  COUNT=$((COUNT+1))
done < "$TMP/clean-list"
"$ADB" push "$TMP/MANIFESTO.sha256" "$DST/MANIFESTO.sha256" >/dev/null || { echo 'FALHA manifesto' >&2; exit 1; }
printf 'OK n=%s\n' "$COUNT"
