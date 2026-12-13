#!/bin/bash
# Corre en la máquina compiladora como ubuntu, después de sincronizar.sh.
# Compila Android 16 TV x86_64 (los-tv-x86) con el traductor ARM (32 y 64 bits) y Widevine L3, y sube la ISO al bucket.
set -euo pipefail
export PATH=/snap/bin:$PATH
B=butake-tv-compilacion-$(aws sts get-caller-identity --query Account --output text)
cd /src
# Traductor ARM64 de Google para Android 16 QPR2 (la base de LineageOS 23.2), empaquetado por WayDroid-ATV: el mismo que
# usan sus imágenes Android TV 16. Las bibliotecas invitadas y los proxies se compilan desde AOSP (berberis y
# native_bridge_support del manifiesto). Reemplaza al juego armado a mano (vendor/google/emu-x86), que mezclaba piezas de
# otra versión y cerraba toda app ARM (berberis_HandleNoExec en strlen_stub). Google no publica traductor ARM de 32 bits
# para QPR2: Netflix para TV (solo armeabi-v7a) no se instala; se usa la app de teléfono de Netflix, que trae x86_64.
NDK=vendor/google/proprietary/ndk_translation-prebuilt
rm -rf vendor/google/emu-x86 "$NDK"
git clone -q -b 16arm64_qpr2 https://github.com/WayDroid-ATV/vendor_google_proprietary_ndk_translation-prebuilt.git "$NDK"
git -C "$NDK" checkout -q c5d945cd18afedbff11f972961afc7c8ccb13873
# Widevine L3 (AIDL, de Celadon) empaquetado por el equipo de Bliss OS: el que usa WayDroid-ATV en Android 16.
WV=vendor/google/proprietary/widevine-prebuilt
rm -rf "$WV"
git clone -q -b celadon https://github.com/supremegamers/vendor_google_proprietary_widevine-prebuilt.git "$WV"
git -C "$WV" checkout -q 47992c25673ed766155fc52d0e6ae81d9769a06c
# Su política nombra hdcpd, que solo existe en Celadon: esas dos reglas se quitan (si no, no compila la política)
sed -i '/hdcpd/d' "$WV/sepolicy/gen/gen_common/hal_drm_widevine.te"

# El árbol del dispositivo vuelve a su estado original antes de aplicar los parches (así no se acumulan)
git -C device/generic/x86_64_tablet checkout -q -- .

# Placa del traductor (el paquete no la trae): solo ARM de 64 bits, como WayDroid-ATV. BoardConfig.mk la incluye y arma
# TARGET_CPU_ABI_LIST con estas listas (ro.product.cpu.abilist debe quedar con arm64-v8a).
mkdir -p "$NDK/board"
cat > "$NDK/board/native_bridge_arm_on_x86.mk" <<'MK'
WITH_NATIVE_BRIDGE := true
BUILD_ARM_FOR_X86 := true
TARGET_NATIVE_BRIDGE_ARCH := arm64
TARGET_NATIVE_BRIDGE_ARCH_VARIANT := armv8-a
TARGET_NATIVE_BRIDGE_CPU_VARIANT := generic
TARGET_NATIVE_BRIDGE_ABI := arm64-v8a
NATIVE_BRIDGE_ABI_LIST_64_BIT := arm64-v8a
NATIVE_BRIDGE_ABI_LIST_32_BIT :=
MK
echo 'BOARD_VENDOR_SEPOLICY_DIRS += vendor/google/proprietary/widevine-prebuilt/sepolicy/gen/gen_common' >> device/generic/x86_64_tablet/BoardConfig.mk

# Parche: init.sh toma cualquier video= del kernel como resolución forzada (debug.drm.mode.force). Butake usa video= por
# conector (video=eDP-1:d, video=HDMI-A-1:e) para el modo TV: solo se acepta una resolución tipo 1920x1080 o 1920x1080@60.
python3 - device/generic/x86_64_tablet/init.sh <<'PY3'
import sys
p = sys.argv[1]; s = open(p).read()
viejo = '[ -n "$video" ] && drm_mode=$video'
nuevo = 'case "$video" in [0-9]*x[0-9]*) drm_mode=$video ;; esac  # Butake: video=<conector>:... no es una resolución'
assert s.count(viejo) == 1, "parche init.sh (video=) no aplica"
open(p, "w").write(s.replace(viejo, nuevo))
PY3

# Parche: system.img de 5,8 GB ya iba al 83 % con dos apps; con las apps preinstaladas de Butake (~750 MB, se suman al
# firmar) no cabe. En el HP /system es un archivo EROFS en el disco: el límite es solo de la compilación.
sed -i 's/printf "%.0f", 5.8 \* 1000 \* 1000 \* 1000/printf "%.0f", 8 * 1000 * 1000 * 1000/' device/generic/x86_64_tablet/BoardConfig.mk
grep -q '8 \* 1000 \* 1000 \* 1000' device/generic/x86_64_tablet/BoardConfig.mk || { echo "parche tamaño de system no aplicó"; exit 1; }

# Parche: en modo TV, lineage_x86_64_tablet.mk incluye $(LOCAL_PATH)/../device.mk, que no existe;
# el device.mk del dispositivo ya se incluye más abajo en el mismo archivo.
sed -i '/inherit-product,\$(LOCAL_PATH)\/\.\.\/device\.mk/d' device/generic/x86_64_tablet/lineage_x86_64_tablet.mk

# Parche: Android 16 (soong fsgen) no acepta PRODUCT_AAPT_PREF_CONFIG := tvdpi; las imágenes de Google TV 1080p usan xhdpi.
sed -i 's/^PRODUCT_AAPT_PREF_CONFIG := tvdpi$/PRODUCT_AAPT_PREF_CONFIG := xhdpi/' device/generic/x86_64_tablet/device.mk

# Parche: prebuilts/misc (fijado a un cambio de AOSP) y hardware/lineage/compat definen los mismos
# módulos libprotobuf-*-vendorcompat. Se deja la copia de LineageOS 23.2.
[ -f prebuilts/misc/protobuf_vendorcompat/Android.bp ] && mv prebuilts/misc/protobuf_vendorcompat/Android.bp prebuilts/misc/protobuf_vendorcompat/Android.bp.duplicado

# Parche: las plataformas Qualcomm (hardware/qcom-caf/msm*, sdm*, sm*) dependen de libvmmem, que no está en este
# manifiesto. En x86 no se usan: se ocultan a soong con .find-ignore (common, bootctrl, wlan, etc. quedan).
for d in hardware/qcom-caf/msm* hardware/qcom-caf/sdm* hardware/qcom-caf/sm*; do [ -d "$d" ] && touch "$d/.find-ignore"; done

# Parche: el Vulkan de NVIDIA (nouveau/NVK) exige Rust con destinos Android; el HP usa Intel, así que se omite.
sed -i 's/^BOARD_MESA3D_VULKAN_DRIVERS := amd intel intel_hasvk virtio swrast nouveau$/BOARD_MESA3D_VULKAN_DRIVERS := amd intel intel_hasvk virtio swrast/' device/generic/x86_64_tablet/BoardConfig.mk
sed -i '/^    vulkan\.nouveau \\$/d' device/generic/x86_64_tablet/gpu/gpu_mesa.mk

# Parche: el kernel zenith incluye KernelSU (root) como submódulo, que no se descarga. Butake OS no lleva root:
# se quita del Kconfig y CONFIG_KSU=y del defconfig queda sin efecto.
sed -i '/^source "drivers\/kernelsu\/Kconfig"$/d' kernel/x86/zenith/drivers/Kconfig

# Parche: el frameworks/base de los-tv-x86 no tiene el arreglo de seguridad de SQLiteTokenizer (OPTION_CHECK_BRACKETS)
# que ya usa ContactsProvider de LineageOS 23.2. Se toma el archivo de LineageOS/android_frameworks_base lineage-23.2.
aws s3 cp --only-show-errors s3://$B/entrada/parches/SQLiteTokenizer.java frameworks/base/core/java/android/database/sqlite/SQLiteTokenizer.java

# Butake: producto vendor/butake (ADB de fábrica solo con la llave del Mac, Butake Inicio, Mandos, puente HomeKit,
# resolución automática, Google TV de la imagen oficial API 36, hora de Santiago). Ver instalador/nube/butake.
rm -rf vendor/butake && mkdir -p vendor/butake
aws s3 cp --only-show-errors s3://$B/entrada/butake.tar.gz - | tar -xz -C vendor/butake
aws s3 cp --only-show-errors s3://$B/entrada/google-tv-api36.tar.gz - | tar -xz -C vendor/butake
(cd vendor/butake/google && grep -v " ./SHA256SUMS$" SHA256SUMS | sha256sum -c --quiet -)
cat >> device/generic/x86_64_tablet/lineage_x86_64_tablet.mk <<'MK'

# Butake OS (al final, para que mande sobre lo heredado): producto Butake y español de Chile como idioma de fábrica
$(call inherit-product, vendor/butake/butake.mk)
PRODUCT_LOCALES := es_CL $(filter-out es_CL,$(PRODUCT_LOCALES))
MK

# Butake: el paso Bluetooth del asistente de LineageOS espera un control remoto y no se puede saltar con teclado
# ni mouse. En el HP se usa mouse, teclado y la app Google TV del iPhone: ese paso se omite siempre.
sed -i 's/if (!SetupWizardUtils.hasLeanback(this) || SetupWizardUtils.isBluetoothDisabled()) {/if (true) { \/\/ Butake: se omite el paso Bluetooth/' packages/apps/SetupWizard/src/org/lineageos/setupwizard/BluetoothSetupActivity.java
grep -q "Butake: se omite" packages/apps/SetupWizard/src/org/lineageos/setupwizard/BluetoothSetupActivity.java || { echo "parche Bluetooth no aplicó"; exit 1; }

# Parche: si system_server se reinicia sin reiniciar el equipo (p. ej. tras caerse SurfaceFlinger), carga los atajos de
# teclado antes de que exista el teclado virtual: KeyCharacterMap$UnavailableException sin capturar y bucle infinito en la
# animación de arranque (HP, 2026-12-03). Sin mapa todavía, los atajos de apps se omiten en vez de caerse.
F=frameworks/base/services/core/java/com/android/server/input/AppLaunchShortcutManager.java
git -C frameworks/base checkout -q -- services/core/java/com/android/server/input/AppLaunchShortcutManager.java
python3 - "$F" <<'PY2'
import sys
p = sys.argv[1]; s = open(p).read()
viejo = "KeyCharacterMap virtualKcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);"
nuevo = ("KeyCharacterMap virtualKcm;\n"
         "            try {\n"
         "                virtualKcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);\n"
         "            } catch (KeyCharacterMap.UnavailableException e) {\n"
         "                Log.w(TAG, \"Butake: teclado virtual aun no disponible; atajos de apps omitidos\", e);\n"
         "                return;\n"
         "            }")
assert s.count(viejo) == 1, "parche AppLaunchShortcutManager no aplica"
open(p, "w").write(s.replace(viejo, nuevo))
PY2

# Parche: la UHD 620 (y la mayoría de los Intel de 2016-2020) no decodifica AV1 por hardware; YouTube lo prefiere y cae a
# software (tirones y pantalla negra en WayDroid-ATV #29). Sin decodificadores AV1 anunciados, YouTube usa VP9 por VA-API.
git -C frameworks/av checkout -q -- media/libstagefright/data/media_codecs_google_c2_video.xml
for f in frameworks/av/media/libstagefright/data/media_codecs_google_c2_video.xml $(grep -rl 'c2.ffmpeg.av1.decoder' --include='*.xml' device/generic/x86_64_tablet external/stagefright-plugins hardware 2>/dev/null); do
  d=$(dirname "$f"); git -C "$d" checkout -q -- "$(basename "$f")" 2>/dev/null || true
  perl -0pi -e 's#[ \t]*<MediaCodec name="c2\.(android|ffmpeg)\.av1[^"]*decoder"[^>]*/>\n?##gs; s#[ \t]*<MediaCodec name="c2\.(android|ffmpeg)\.av1[^"]*decoder"[^>]*(?<!/)>.*?</MediaCodec>\n?##gs' "$f"
  ! grep -qE 'c2\.(android|ffmpeg)\.av1[^"]*decoder' "$f" || { echo "AV1 sigue en $f"; exit 1; }
  echo "AV1 quitado de $f"
done

# Se borran las bibliotecas ARM64 invitadas de la compilación anterior en out/, para que no quede ninguna suelta
rm -rf out/target/product/x86_64_tablet/system/lib64/arm64 out/target/product/x86_64_tablet/system/bin/arm64 \
       out/target/product/x86_64_tablet/system/lib/arm out/target/product/x86_64_tablet/system/bin/arm

export USE_TV_BUILD=true ANDROID_USE_NDK_TRANSLATION=true USE_WIDEVINE=true
export NINJA_HIGHMEM_NUM_JOBS=4
export USE_CCACHE=1 CCACHE_EXEC=/usr/bin/ccache CCACHE_DIR=/src/.ccache
ccache -M 60G >/dev/null
# vendorsetup.sh llama a bootable/newinstaller-ng/download.sh, que ya no está en el árbol: se tolera
set +eu
source build/envsetup.sh
lunch lineage_x86_64_tablet-bp4a-userdebug
set -eu
[ "${TARGET_PRODUCT:-}" = lineage_x86_64_tablet ] || { echo "lunch falló"; exit 1; }
# La ISO sale con llaves de prueba; target-files y otatools son para firmar en el Mac con las llaves de Butake.
m -j$(nproc) iso_img target-files-package otatools-package
iso=$(ls -t "$OUT"/*.iso | head -1)
tf=$(ls -t "$OUT"/obj/PACKAGING/target_files_intermediates/*-target_files*.zip | head -1)
# Soong deja otatools en out/host (sin extensión); se copia como otatools.zip
cp "$(ls -S out/host/linux-x86/obj/ETC/otatools-package*_intermediates/* | head -1)" out/otatools.zip
sha256sum "$iso" "$tf" out/otatools.zip | tee out/salida.sha256
for f in "$iso" "$tf" out/otatools.zip out/salida.sha256; do aws s3 cp --only-show-errors "$f" s3://$B/salida/; done
echo "COMPILADO $(basename "$iso")"
