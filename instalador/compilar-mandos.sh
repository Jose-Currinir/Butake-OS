#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
sdk=${ANDROID_SDK_ROOT:-"$HOME/Library/Android/sdk"}
tools="$sdk/build-tools/36.0.0"
android="$sdk/platforms/android-36/android.jar"
source=instalador/mandos
output=.build/mandos
mkdir -p "$output"
work=$(mktemp -d "$output/build.XXXXXX")
trap 'rm -r "$work"' EXIT
mkdir "$work/classes" "$work/dex"

case "${1:-}" in
    --preview)
        sed 's/package="cl.butake.remote"/package="cl.butake.remote.preview"/' \
            "$source/AndroidManifest.xml" > "$work/AndroidManifest.xml"
        key="$HOME/.android/debug.keystore"
        alias=androiddebugkey
        export BUTAKE_REMOTE_BUILD_PASS=android
        result="$output/ButakeRemote-Preview.apk"
        ;;
    '')
        cp "$source/AndroidManifest.xml" "$work/AndroidManifest.xml"
        # Llave de Mandos en su hogar; la contraseña vive en el Llavero de macOS (nunca junto al archivo).
        key=${BUTAKE_REMOTE_KEYSTORE:-$HOME/.credenciales/butake-tv/mandos-firma.p12}
        alias=${BUTAKE_REMOTE_KEY_ALIAS:-mandos}
        export BUTAKE_REMOTE_BUILD_PASS=${BUTAKE_REMOTE_KEY_PASS:-$(security find-generic-password -s butake-tv-mandos-firma -w)}
        result="$output/ButakeRemote.apk"
        ;;
    *) printf '%s\n' 'Uso: compilar-mandos.sh [--preview]' >&2; exit 1 ;;
esac

"$tools/aapt2" compile --dir "$source/res" -o "$work/resources.zip"
"$tools/aapt2" link -I "$android" --manifest "$work/AndroidManifest.xml" \
    -o "$work/base.apk" "$work/resources.zip"
"$JAVA_HOME/bin/javac" --release 8 -classpath "$android" -d "$work/classes" "$source/RemoteActivity.java"
"$tools/d8" --lib "$android" --min-api 26 --output "$work/dex" \
    "$work"/classes/cl/butake/remote/*.class
zip -q -j "$work/base.apk" "$work/dex/classes.dex"
"$tools/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$key" --ks-key-alias "$alias" --ks-pass env:BUTAKE_REMOTE_BUILD_PASS \
    --out "$work/signed.apk" "$work/aligned.apk"
cert=$("$tools/apksigner" verify --print-certs "$work/signed.apk")
if [[ ${1:-} != --preview ]]; then
    # Llave nueva (2026-11-30); la original 1b1dc448… se perdió y requiere reemplazo vía imagen del sistema.
    expected='2ac9a6cecc61059248dc4e14a6e17ef4f910b897319457cc591d91b6b7d33daf'
    if ! grep -Fxq "Signer #1 certificate SHA-256 digest: $expected" <<< "$cert"; then
        printf '%s\n' 'El certificado no coincide con la llave de Mandos (~/.credenciales/butake-tv/mandos-firma.p12).' >&2
        exit 1
    fi
fi
mv "$work/signed.apk" "$result"
printf '%s\n' "$result"
