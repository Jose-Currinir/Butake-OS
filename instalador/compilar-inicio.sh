#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
export PATH="$JAVA_HOME/bin:$PATH"
sdk=${ANDROID_SDK_ROOT:-"$HOME/Library/Android/sdk"}
build_tools="$sdk/build-tools/36.0.0"
android_jar="$sdk/platforms/android-36/android.jar"
source=instalador/inicio
output=.build/inicio
mkdir -p "$output/classes" "$output/dex"
"$build_tools/aapt2" compile --dir "$source/res" -o "$output/recursos.zip"
"$build_tools/aapt2" link -I "$android_jar" --manifest "$source/AndroidManifest.xml" \
    --java "$output" -A "$source/assets" -o "$output/base.apk" "$output/recursos.zip"
javac --release 8 -classpath "$android_jar" -d "$output/classes" \
    "$output/cl/butake/tv/inicio/R.java" "$source"/*.java
"$build_tools/d8" --lib "$android_jar" --min-api 30 --output "$output/dex" \
    "$output"/classes/cl/butake/tv/inicio/*.class
# Sin comprimir: Butake Inicio va como priv-app y Android 16 exige su dex sin comprimir en la imagen
zip -j -0 "$output/base.apk" "$output/dex/classes.dex"
"$build_tools/zipalign" -f 4 "$output/base.apk" "$output/alineado.apk"

# Usa keystore de lanzamiento externo (Bóveda/hogar) si está definido; debug.keystore solo en pruebas locales.
# La llave del lanzador vive en ~/.credenciales/butake-tv/ (respaldo de la debug.keystore con la que se firmó
# la imagen del sistema); su contraseña está en el Llavero. Si no existe, se usa la de depuración del Mac.
home_key="$HOME/.credenciales/butake-tv/inicio-firma.keystore"
if [[ -z ${BUTAKE_KEYSTORE:-} && -f $home_key ]]; then
    keystore=$home_key
    key_pass=${BUTAKE_KEY_PASS:-"pass:$(security find-generic-password -s butake-tv-inicio-firma -w)"}
else
    keystore=${BUTAKE_KEYSTORE:-"$HOME/.android/debug.keystore"}
    key_pass=${BUTAKE_KEY_PASS:-pass:android}
fi
key_alias=${BUTAKE_KEY_ALIAS:-androiddebugkey}
"$build_tools/apksigner" sign --ks "$keystore" --ks-key-alias "$key_alias" \
    --ks-pass "$key_pass" --out "$output/ButakeInicio.apk" "$output/alineado.apk"
"$build_tools/apksigner" verify "$output/ButakeInicio.apk"
