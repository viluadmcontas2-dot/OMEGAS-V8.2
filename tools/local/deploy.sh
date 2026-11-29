#!/data/data/com.termux/files/usr/bin/bash
# Instala o APK local por cima (sem tocar na tela), concede o Bluetooth de forma permanente e liga o serviço.
set -Eeuo pipefail
export RISH_APPLICATION_ID=com.termux
R="$HOME/.cache/omegas-live-shizuku/rish"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
PKG=com.omegas.v7.test
mkdir -p /sdcard/Download/Omegas/Lab; cp "$APK" /sdcard/Download/Omegas/Lab/omegas-lab.apk
timeout 120 "$R" -c "
am force-stop com.omegas.dyno.lab
pm install -r -d --user 0 /sdcard/Download/Omegas/Lab/omegas-lab.apk
pm grant --user 0 $PKG android.permission.BLUETOOTH_CONNECT
cmd appops set $PKG RUN_IN_BACKGROUND allow
cmd deviceidle whitelist +$PKG
am start-foreground-service -n $PKG/com.omegas.prohub.service.TelemetryForegroundService
"
