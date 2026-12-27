#!/bin/bash
# Instala o CastPro no Fire TV pelo Wi-Fi.  Uso: ./instalar.sh 192.168.x.x
set -e
cd "$(dirname "$0")"
ADB=/opt/homebrew/share/android-commandlinetools/platform-tools/adb
APK=app/build/outputs/apk/release/app-release.apk
PKG=app.castpro.tv
[ -n "$1" ] || { echo "Uso: ./instalar.sh IP-DO-FIRE-TV"; exit 1; }
TV="$1:5555"
$ADB connect "$TV"
echo "Se aparecer um aviso na TV, marque 'Sempre permitir' e confirme."
for i in $(seq 30); do [ "$($ADB -s "$TV" get-state 2>/dev/null)" = device ] && break; sleep 2; done
[ "$($ADB -s "$TV" get-state 2>/dev/null)" = device ] || { echo "A TV nao autorizou a conexao."; exit 1; }
$ADB -s "$TV" install -r "$APK"
# sem isto o app nao consegue abrir sozinho quando o iPhone conecta
$ADB -s "$TV" shell appops set $PKG SYSTEM_ALERT_WINDOW allow
$ADB -s "$TV" shell am start -n $PKG/io.github.jqssun.airplay.MainActivity
echo "Pronto: CastPro instalado e aberto na TV."
