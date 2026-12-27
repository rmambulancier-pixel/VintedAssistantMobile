#!/usr/bin/env bash
# Livraison locale d'Étal, sans minute GitHub Actions : tests, APK non débogable, contrôle de la signature et de la
# version, empreinte SHA-256. Usage : scripts/livrer.sh [dossier de sortie]
set -euo pipefail
cd "$(dirname "$0")/.."
CERT=2d2ccbde97aea0b61fbab26c09cafaa6878e9581a0fd1f90fa58382c625517d2
OUT="${1:-build/livraison}"
: "${ANDROID_HOME:?ANDROID_HOME doit désigner le SDK Android}"
TOOLS="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"

./gradlew --no-daemon -q testDebugUnitTest compileDebugAndroidTestKotlin assembleRelease
APK=app/build/outputs/apk/release/app-release.apk

GOT="$("$TOOLS/apksigner" verify --print-certs "$APK" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
[ "$GOT" = "$CERT" ] || { echo "Signature inattendue : $GOT" >&2; exit 1; }
BADGING="$("$TOOLS/aapt2" dump badging "$APK")"
if grep -q '^application-debuggable' <<<"$BADGING"; then echo "APK débogable : refusée" >&2; exit 1; fi
VERSION="$(sed -n "s/^package:.* versionName='\([^']*\)'.*/\1/p" <<<"$BADGING")"
CODE="$(sed -n "s/^package:.* versionCode='\([^']*\)'.*/\1/p" <<<"$BADGING")"

mkdir -p "$OUT"
cp "$APK" "$OUT/Etal-$VERSION.apk"
echo "Etal-$VERSION.apk (code $CODE)"
sha256sum "$OUT/Etal-$VERSION.apk"
