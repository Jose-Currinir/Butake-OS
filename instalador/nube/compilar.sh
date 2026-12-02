#!/bin/bash
# Corre en la máquina compiladora como ubuntu, después de sincronizar.sh.
# Compila Android 16 TV x86_64 (los-tv-x86) con el traductor ARM64 activado y sube la ISO al bucket.
set -euo pipefail
export PATH=/snap/bin:$PATH
B=butake-tv-compilacion-$(aws sts get-caller-identity --query Account --output text)
cd /src
# Pieza del traductor: configuración de Butake + archivos de Google
rm -rf vendor/google/emu-x86 && mkdir -p vendor/google/emu-x86/proprietary
aws s3 cp --only-show-errors s3://$B/entrada/emu-x86.tar.gz /tmp/emu-x86.tar.gz
tar -xzf /tmp/emu-x86.tar.gz -C vendor/google/emu-x86
aws s3 cp --only-show-errors s3://$B/entrada/google-traductor-arm64-api36.tar.gz /tmp/nb.tar.gz
echo "99de1ae06fc9a9aff9820ab070e8c336d4301dd05664f555a87cb176b6e134bf  /tmp/nb.tar.gz" | sha256sum -c -
tar -xzf /tmp/nb.tar.gz -C vendor/google/emu-x86/proprietary
(cd vendor/google/emu-x86/proprietary && find . -type f | sort | xargs sha256sum > SHA256SUMS)

# El árbol del dispositivo vuelve a su estado original antes de aplicar los parches (así no se acumulan)
git -C device/generic/x86_64_tablet checkout -q -- .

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

# Se borran las bibliotecas ARM64 invitadas de la compilación anterior en out/, para que no quede ninguna suelta
rm -rf out/target/product/x86_64_tablet/system/lib64/arm64 out/target/product/x86_64_tablet/system/bin/arm64

export USE_TV_BUILD=true USE_LIBNDK_TRANSLATION_NB=true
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
