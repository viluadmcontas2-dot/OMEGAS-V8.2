#!/data/data/com.termux/files/usr/bin/bash
# Instala o APK local por cima (mesma assinatura), concede o Bluetooth e reabre o app. Uso: build.sh && deploy.sh
set -Eeuo pipefail
export RISH_APPLICATION_ID=com.termux
R="$HOME/.cache/omegas-live-shizuku/rish"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
PKG=com.omegas.v7.test
mkdir -p /sdcard/Download/Omegas/Lab; cp "$APK" /sdcard/Download/Omegas/Lab/omegas-lab.apk
timeout 150 "$R" -c "
am force-stop com.ovz.carscanner; am force-stop com.omegas.dyno.lab
cp /sdcard/Download/Omegas/Lab/omegas-lab.apk /data/local/tmp/omegas-lab.apk
pm install -r -d --user 0 /data/local/tmp/omegas-lab.apk
pm grant --user 0 $PKG android.permission.BLUETOOTH_CONNECT
cmd deviceidle whitelist +$PKG
if [ "${NOLAUNCH:-0}" = 1 ]; then am broadcast --user 0 -a com.omegas.lab.START -n $PKG/com.omegas.prohub.obd.AutoStart; else am start --user 0 -n $PKG/com.omegas.prohub.MainActivity >/dev/null; fi
"
