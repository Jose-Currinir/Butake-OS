#!/bin/bash
# Compila la capa (RRO) que pone la marca Butake OS en el asistente de configuración.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
export PATH="$JAVA_HOME/bin:$PATH"
sdk=${ANDROID_SDK_ROOT:-"$HOME/Library/Android/sdk"}
tools="$sdk/build-tools/36.0.0"
source=instalador/asistente-overlay
out=.build/asistente-overlay
mkdir -p "$out"
"$tools/aapt2" compile --dir "$source/res" -o "$out/res.zip"
"$tools/aapt2" link -I "$sdk/platforms/android-36/android.jar" --manifest "$source/AndroidManifest.xml" \
    -o "$out/base.apk" "$out/res.zip"
"$tools/zipalign" -f 4 "$out/base.apk" "$out/alineado.apk"
"$tools/apksigner" sign --ks "$HOME/.credenciales/butake-tv/inicio-firma.keystore" --ks-key-alias androiddebugkey \
    --ks-pass "pass:$(security find-generic-password -s butake-tv-inicio-firma -w)" \
    --out "$out/ButakeSetupWizardOverlay.apk" "$out/alineado.apk"
echo "$out/ButakeSetupWizardOverlay.apk"

# Segunda capa: estadísticas de LineageOS apagadas de fábrica.
source=instalador/ajustes-lineage-overlay
"$tools/aapt2" compile --dir "$source/res" -o "$out/ajustes-res.zip"
"$tools/aapt2" link -I "$sdk/platforms/android-36/android.jar" --manifest "$source/AndroidManifest.xml" \
    -o "$out/ajustes-base.apk" "$out/ajustes-res.zip"
"$tools/zipalign" -f 4 "$out/ajustes-base.apk" "$out/ajustes-alineado.apk"
"$tools/apksigner" sign --ks "$HOME/.credenciales/butake-tv/inicio-firma.keystore" --ks-key-alias androiddebugkey \
    --ks-pass "pass:$(security find-generic-password -s butake-tv-inicio-firma -w)" \
    --out "$out/ButakeLineageSettingsOverlay.apk" "$out/ajustes-alineado.apk"
echo "$out/ButakeLineageSettingsOverlay.apk"
