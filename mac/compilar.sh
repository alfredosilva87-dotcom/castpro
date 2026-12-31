#!/bin/zsh
# Monta o "CastPro Legendas.app" nesta pasta
set -e
cd "$(dirname "$0")"
NOME="CastPro Legendas.app"
# montado a parte e trocado no fim: o que estiver aberto continua funcionando
TMP="$(mktemp -d)"; APP="$TMP/$NOME"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" "$TMP/i.iconset"
for n in 16 32 128 256; do
  sips -z $n $n ../app/src/main/res/drawable-nodpi/app_icon.png --out "$TMP/i.iconset/icon_${n}x${n}.png" >/dev/null
  sips -z $((n*2)) $((n*2)) ../app/src/main/res/drawable-nodpi/app_icon.png --out "$TMP/i.iconset/icon_${n}x${n}@2x.png" >/dev/null
done
iconutil -c icns "$TMP/i.iconset" -o "$APP/Contents/Resources/CastPro.icns"
# o mesmo numero do app da TV: saem juntos e o Atualizar compara com a pagina
VERSAO="${CASTPRO_VERSAO:-$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' ../app/build.gradle.kts)}"
# CASTPRO_BASE=http://127.0.0.1:porta monta uma copia de teste que procura versoes nesse endereco
EXTRA="${CASTPRO_BASE:+-D TESTE}"
swiftc -O -parse-as-library -swift-version 5 Legendas.swift Biblioteca.swift Janela.swift Sinopses.swift Falas.swift Atualizar.swift ${=EXTRA} -o "$APP/Contents/MacOS/Legendas"
cat > "$APP/Contents/Info.plist" <<'P'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>app.castpro.legendas</string>
<key>CFBundleName</key><string>CastPro Legendas</string>
<key>CFBundleExecutable</key><string>Legendas</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1.3</string>
<key>LSMinimumSystemVersion</key><string>26.0</string>
<key>CFBundleIconFile</key><string>CastPro</string>
<key>NSBonjourServices</key><array><string>_castpro-cc._tcp</string></array>
<key>NSLocalNetworkUsageDescription</key><string>Para receber o som da TV e devolver a legenda.</string>
</dict></plist>
P
plutil -replace CFBundleShortVersionString -string "$VERSAO" "$APP/Contents/Info.plist"
if [ -n "$CASTPRO_BASE" ]; then
  plutil -insert CastProBase -string "$CASTPRO_BASE" "$APP/Contents/Info.plist"
  plutil -insert NSAppTransportSecurity -json '{"NSAllowsLocalNetworking":true}' "$APP/Contents/Info.plist"
fi
codesign --force --sign - "$APP" 2>/dev/null
DEST="${1:-$PWD}"
[ -e "$DEST/$NOME" ] && mv "$DEST/$NOME" "$TMP/anterior.app"
mv "$APP" "$DEST/$NOME"
echo "Pronto: $DEST/$NOME"
