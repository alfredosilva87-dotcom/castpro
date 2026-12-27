#!/bin/zsh
# Monta em distribuir/ os arquivos para baixar: o app da TV e o do Mac
set -e
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}" ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
./gradlew assembleRelease --console=plain -q
mkdir -p distribuir
cp app/build/outputs/apk/release/app-release.apk distribuir/CastPro.apk
T="$(mktemp -d)"
zsh mac/compilar.sh "$T" >/dev/null 2>&1
ditto -c -k --keepParent "$T/CastPro Legendas.app" distribuir/CastPro-Mac.zip
(cd distribuir && shasum -a 256 CastPro.apk CastPro-Mac.zip > SHA256.txt)
ls -la distribuir
