#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
OUT=$($ROOT/tools/estado_curto.sh)
[ "$(printf '%s\n' "$OUT" | wc -l | tr -d ' ')" = 5 ]
! printf '%s\n' "$OUT" | grep -qi TODO
printf 'PASS test_estado_curto\n'
