#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT HUP INT TERM
mkdir -p "$TMP/source/nested" "$TMP/dest"
printf 'safe\n' > "$TMP/source/nested/a.txt"
printf 'VIN: XXXX\nkeep\n' > "$TMP/source/vin.txt"
printf 'newer-dest\n' > "$TMP/source/older.txt"
printf 'keep-newer-destination\n' > "$TMP/dest/older.txt"
touch -d '2035-01-01 00:00:00' "$TMP/dest/older.txt"
printf '#!/bin/sh\nset -eu\ncase "$1" in\n shell) shift; eval "$1";;\n push) cp "$2" "$3";;\n *) exit 2;;\nesac\n' > "$TMP/adb"
chmod +x "$TMP/adb"
OPPO_ADB="$TMP/adb" OPPO_SYNC_SOURCE="$TMP/source" OPPO_SYNC_DEST="$TMP/dest" "$ROOT/tools/oppo_sync.sh" 'S20>OPPO' | grep '^OK n='
grep -qx 'keep' "$TMP/dest/vin.txt"
[ "$(cat "$TMP/dest/older.txt")" = keep-newer-destination ]
test -f "$TMP/dest/nested/a.txt"
test -f "$TMP/dest/MANIFESTO.sha256"
sha256sum "$TMP/dest/nested/a.txt" | cut -d' ' -f1 | grep -qx "$(awk '$2=="nested/a.txt"{print $1}' "$TMP/dest/MANIFESTO.sha256")"
printf 'PASS test_oppo_sync\n'
