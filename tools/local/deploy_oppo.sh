#!/data/data/com.termux/files/usr/bin/bash
# Instala o mesmo APK do S20 no Oppo (por cima) e liga o serviço sem abrir tela.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
S=$(oppo-adb); [ -n "$S" ] || { echo "Oppo sem conexão"; exit 1; }
adb -s $S push "$ROOT/app/build/outputs/apk/debug/app-debug.apk" /data/local/tmp/omegas-lab.apk >/dev/null
adb -s $S shell 'pm install -r -d --user 0 /data/local/tmp/omegas-lab.apk; am broadcast --user 0 -a com.omegas.lab.START -n com.omegas.v7.test/com.omegas.prohub.obd.AutoStart | tail -1'
