#!/bin/bash
# Genera la imagen de producto de Butake OS para el HP ProBook y su USB instalador.
#
# Parte de la misma base que la ISO de diagnóstico "red" que funciona hoy en el HP (marca-os/system.efs
# + red, ADB por llave y busybox) y agrega:
#   - Butake Inicio como app privilegiada (apps abiertas, música sin permisos, barra del mouse de fábrica)
#   - Mandos Butake firmada con su llave nueva (~/.credenciales/butake-tv/mandos-firma.p12)
#
# Uso (desde el Mac, necesita Docker): instalador/generar-producto.sh
# Resultado: .build/producto/system.efs y .build/producto/Butake-OS-16-HP-x86_64.iso
set -euo pipefail
cd "$(dirname "$0")/.."

out=${BUTAKE_PRODUCT_OUT:-.build/producto}
red=.build/diagnostico-ethernet-red
source_iso=${BUTAKE_SOURCE_ISO:-$red/Butake-OS-Diagnostico-HP-Ethernet-x86_64.iso}
base_efs=${BUTAKE_BASE_EFS:-.build/marca-os/system.efs}
iso=$out/Butake-OS-16-HP-x86_64.iso

bash instalador/compilar-asistente.sh >/dev/null
for f in "$base_efs" "$source_iso" "$red/adb_keys" "$red/busybox" .build/butake-install.sfs \
         .build/inicio/ButakeInicio.apk .build/mandos/ButakeRemote.apk \
         .build/asistente-overlay/ButakeSetupWizardOverlay.apk .build/asistente-overlay/ButakeLineageSettingsOverlay.apk \
         .build/puente-homekit/butake-remote instalador/traductor-arm/libberberis_exec_region.so .build/waydroid-audit/system.img; do
    test -s "$f" || { echo "Falta $f" >&2; exit 1; }
done

# Los permisos privilegiados del APK deben coincidir exactamente con el XML, o el sistema no arranca.
tools=${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}/build-tools/36.0.0
privileged="REAL_GET_TASKS PACKAGE_USAGE_STATS MEDIA_CONTENT_CONTROL WRITE_SECURE_SETTINGS com.android.providers.tv.permission.ACCESS_ALL_EPG_DATA GET_ACCOUNTS_PRIVILEGED DUMP"
ordinary="REQUEST_INSTALL_PACKAGES REORDER_TASKS KILL_BACKGROUND_PROCESSES REQUEST_DELETE_PACKAGES WRITE_SETTINGS INTERNET ACCESS_NETWORK_STATE"
ordinary_google="com.google.android.providers.gsf.permission.READ_GSERVICES"
ordinary_tv="com.android.providers.tv.permission.READ_EPG_DATA"
# Los nombres cortos son de android.permission; los que traen punto ya van completos.
full_names() { for name in "$@"; do if [[ $name == *.* ]]; then echo "$name"; else echo "android.permission.$name"; fi; done; }
requested=$("$tools/aapt2" dump permissions .build/inicio/ButakeInicio.apk | sed -n "s/^uses-permission: name='\([^']*\)'.*$/\1/p" | sort)
"$tools/aapt2" dump permissions .build/inicio/ButakeInicio.apk | grep -q "name='$ordinary_google'" || { echo "Falta $ordinary_google" >&2; exit 1; }
expected=$(full_names $privileged $ordinary $ordinary_google $ordinary_tv | sort)
if [[ $requested != "$expected" ]]; then
    echo "Los permisos de Butake Inicio no coinciden con la lista privilegiada:" >&2
    diff <(echo "$expected") <(echo "$requested") >&2 || true
    exit 1
fi

mkdir -p "$out"
{
    echo '<?xml version="1.0" encoding="utf-8"?>'
    echo '<permissions>'
    echo '    <privapp-permissions package="cl.butake.tv.inicio">'
    for name in $(full_names $privileged); do echo "        <permission name=\"$name\"/>"; done
    echo '    </privapp-permissions>'
    echo '</permissions>'
} > "$out/privapp-permissions-butake-inicio.xml"

cat > "$out/dentro.sh" <<'INSIDE'
#!/bin/bash
set -euo pipefail
cd /workspace
apt-get update -qq >/dev/null && apt-get install -y -qq erofs-utils e2fsprogs >/dev/null
out=/workspace/$PRODUCT_OUT
red=/workspace/.build/diagnostico-ethernet-red
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
echo "[1/4] Extrayendo la base…"
fsck.erofs --extract="$work" "/workspace/$BASE_EFS"
img=$work/system.img
debugfs -R 'cat /system/build.prop' "$img" > "$work/build-antes.prop" 2>/dev/null
awk '!/^(ro\.(adb\.secure|secure)|persist\.sys\.usb\.config)=/' "$work/build-antes.prop" > "$work/build.prop"
printf '\nro.adb.secure=1\nro.secure=1\npersist.sys.usb.config=adb\npersist.sys.timezone=America/Santiago\n' >> "$work/build.prop"
# Sin ARM de 32 bits declarado: su traductor se cae en este hardware; Play entrega x86 o arm64, que sí funcionan.
sed -i -E '/cpu\.abilist/ s/,armeabi-v7a,armeabi//' "$work/build.prop"
debugfs -R 'cat /system/vendor/build.prop' "$img" > "$work/vendor-antes.prop" 2>/dev/null
test -s "$work/vendor-antes.prop"
sed -E '/cpu\.abilist/ s/,armeabi-v7a,armeabi//; /^ro\.dalvik\.vm\.isa\.arm=/d' "$work/vendor-antes.prop" > "$work/vendor.prop"
# Prueba del traductor ARM: BERBERIS_FLAGS=sin quita ro.berberis.flags (accurate-sigsegv).
if [ "${BERBERIS_FLAGS:-}" = "sin" ]; then sed -i '/^ro\.berberis\.flags=/d' "$work/vendor.prop"; fi
printf 'u:object_r:vendor_file:s0\0' > "$work/ctx-vendor"
# Idioma y hora de fábrica: español de Chile y Santiago. product/etc/build.prop se carga después y manda.
debugfs -R 'cat /system/product/etc/build.prop' "$img" > "$work/product-antes.prop" 2>/dev/null
test -s "$work/product-antes.prop"
awk '!/^(ro\.product\.locale|persist\.sys\.timezone|persist\.sys\.locale)=/' "$work/product-antes.prop" > "$work/product.prop"
printf '\nro.product.locale=es-CL\npersist.sys.timezone=America/Santiago\n' >> "$work/product.prop"
printf 'u:object_r:system_file:s0\0' > "$work/ctx-system"
printf 'u:object_r:adb_keys_file:s0\0' > "$work/ctx-adb"
file() { # origen destino modo contexto
    echo "rm $2"
    echo "write $1 $2"
    echo "set_inode_field $2 mode $3"
    echo "ea_set -f $4 $2 security.selinux"
}
dir() {
    echo "mkdir $1"
    echo "set_inode_field $1 mode 040755"
    echo "ea_set -f $work/ctx-system $1 security.selinux"
}
# Programas del traductor ARM que faltaban (sin ellos toda app ARM de 32 o 64 bits se cae al abrir)
mkdir -p "$work/arm"
for f in arm/app_process arm/linker arm64/app_process64 arm64/linker64; do
    debugfs -R "dump /system/bin/$f $work/arm/$(basename $f)" /workspace/.build/waydroid-audit/system.img >/dev/null 2>&1
    test -s "$work/arm/$(basename $f)"
done
# Prueba de kernel: KERNEL_MODULOS=<carpeta con lib/modules/VERSION> agrega esos módulos a /system/lib/modules.
if [ -n "${KERNEL_MODULOS:-}" ]; then
    truncate -s +700M "$img"; e2fsck -fy "$img" >/dev/null 2>&1 || true; resize2fs "$img" >/dev/null 2>&1
    ( cd "/workspace/$KERNEL_MODULOS"
      find . -type d | sed 's#^\./##' | grep -v '^\.$' | while read -r d; do
          echo "mkdir /system/lib/modules/$d"; echo "set_inode_field /system/lib/modules/$d mode 040755"
          echo "ea_set -f $work/ctx-system /system/lib/modules/$d security.selinux"; done
      find . -type f | sed 's#^\./##' | while read -r f; do
          echo "write /workspace/$KERNEL_MODULOS/$f /system/lib/modules/$f"; echo "set_inode_field /system/lib/modules/$f mode 0100644"
          echo "ea_set -f $work/ctx-system /system/lib/modules/$f security.selinux"; done ) > "$work/modulos.debugfs"
fi
echo "[2/4] Aplicando cambios…"
{
    # Igual que la ISO "red" que funciona en el HP
    file "$red/adb_keys" /adb_keys 0100644 "$work/ctx-adb"
    file "$work/build.prop" /system/build.prop 0100644 "$work/ctx-system"
    file /workspace/instalador/init.butake-diagnostico.rc /system/etc/init/init.butake-diagnostico.rc 0100644 "$work/ctx-system"
    file "$red/busybox" /system/etc/butake/busybox 0100755 "$work/ctx-system"
    file /workspace/instalador/butake-diagnostico-red.sh /system/bin/butake-diag-red 0100755 "$work/ctx-system"
    file /workspace/instalador/butake-diagnostico-dhcp.sh /system/bin/butake-diag-dhcp 0100755 "$work/ctx-system"
    # ADB por red de fábrica (solo la llave del Mac en /adb_keys)
    file /workspace/instalador/init.butake-adb.rc /system/etc/init/init.butake-adb.rc 0100644 "$work/ctx-system"
    # Butake Inicio pasa de app a priv-app, con su lista de permisos
    echo "rm /system/product/app/ButakeInicio/ButakeInicio.apk"
    echo "rmdir /system/product/app/ButakeInicio"
    dir /system/product/priv-app/ButakeInicio
    file /workspace/.build/inicio/ButakeInicio.apk /system/product/priv-app/ButakeInicio/ButakeInicio.apk 0100644 "$work/ctx-system"
    file "$out/privapp-permissions-butake-inicio.xml" /system/product/etc/permissions/privapp-permissions-butake-inicio.xml 0100644 "$work/ctx-system"
    # Traductor ARM completo: /system/bin/arm y /system/bin/arm64 (root:shell, como en Waydroid)
    for d in arm arm64; do
        dir /system/bin/$d
        echo "set_inode_field /system/bin/$d mode 040751"
        echo "set_inode_field /system/bin/$d gid 2000"
    done
    for f in arm/app_process arm/linker arm64/app_process64 arm64/linker64; do
        file "$work/arm/$(basename $f)" /system/bin/$f 0100755 "$work/ctx-system"
        echo "set_inode_field /system/bin/$f gid 2000"
    done
    # Traductor ARM: región de ejecución de Berberis igual a la de Google (la de Waydroid no calzaba)
    file /workspace/instalador/traductor-arm/libberberis_exec_region.so /system/lib64/libberberis_exec_region.so 0100644 "$work/ctx-system"
    # Prueba: ART_GOOGLE=1 cambia el módulo ART de LineageOS por el de Google (com.google.android.art).
    if [ "${ART_GOOGLE:-}" = "1" ]; then
        echo "rm /system/apex/com.android.art.apex"
        file /workspace/.build/art-google/com.google.android.art.apex /system/apex/com.google.android.art.apex 0100644 "$work/ctx-system"
    fi
    # Marca Butake OS en el asistente de configuración
    file /workspace/.build/asistente-overlay/ButakeSetupWizardOverlay.apk /system/product/overlay/ButakeSetupWizardOverlay.apk 0100644 "$work/ctx-system"
    # Idioma y hora de fábrica
    file "$work/product.prop" /system/product/etc/build.prop 0100644 "$work/ctx-system"
    # Arquitecturas del proveedor sin ARM de 32 bits
    file "$work/vendor.prop" /system/vendor/build.prop 0100644 "$work/ctx-vendor"
    # Teclado: fuera Gboard (solo ARM de 32 bits); queda LeanbackIME, nativo de Android TV
    echo "rm /system/product/app/LatinIMEGoogleTvPrebuilt/LatinIMEGoogleTvPrebuilt.apk"
    echo "rmdir /system/product/app/LatinIMEGoogleTvPrebuilt"
    # Estadísticas de LineageOS apagadas de fábrica
    file /workspace/.build/asistente-overlay/ButakeLineageSettingsOverlay.apk /system/product/overlay/ButakeLineageSettingsOverlay.apk 0100644 "$work/ctx-system"
    # Butake es la única pantalla de inicio: fuera Catapult (lanzador de LineageOS)
    echo "rm /system/system_ext/app/Catapult/Catapult.apk"
    echo "rmdir /system/system_ext/app/Catapult"
    # Puente HomeKit nuevo (televisor con teclas del control y volumen) y butake-ota con GSF ID para Android 16
    file /workspace/.build/puente-homekit/butake-remote /system/bin/butake-remote 0100755 "$work/ctx-system"
    file /workspace/instalador/ota/butake-ota /system/bin/butake-ota 0100755 "$work/ctx-system"
    file /workspace/instalador/ota/init.butake-ota.rc /system/etc/init/init.butake-ota.rc 0100644 "$work/ctx-system"
    # Resolución automática según la pantalla conectada (HDMI/DisplayPort)
    file /workspace/instalador/butake-pantalla.sh /system/bin/butake-pantalla 0100755 "$work/ctx-system"
    file /workspace/instalador/init.butake-pantalla.rc /system/etc/init/init.butake-pantalla.rc 0100644 "$work/ctx-system"
    # Mandos con su llave nueva
    file /workspace/.build/mandos/ButakeRemote.apk /system/product/app/ButakeRemote/ButakeRemote.apk 0100644 "$work/ctx-system"
} > "$out/cambios.debugfs"
debugfs -w -f "$out/cambios.debugfs" "$img" >/dev/null 2>&1
if [ -n "${KERNEL_MODULOS:-}" ]; then cp "$work/modulos.debugfs" "$out/"; debugfs -w -f "$work/modulos.debugfs" "$img" > "$out/modulos.log" 2>&1; echo "módulos de prueba: $(debugfs -R 'ls /system/lib/modules' "$img" 2>/dev/null | tr -s ' ' | head -c 200)"; fi
echo "[3/4] Verificando…"
check() { debugfs -R "dump $2 $work/verificado" "$img" >/dev/null 2>&1; cmp "$1" "$work/verificado"; }
check "$red/adb_keys" /adb_keys
check /workspace/instalador/init.butake-diagnostico.rc /system/etc/init/init.butake-diagnostico.rc
check /workspace/instalador/init.butake-adb.rc /system/etc/init/init.butake-adb.rc
check /workspace/.build/inicio/ButakeInicio.apk /system/product/priv-app/ButakeInicio/ButakeInicio.apk
check "$out/privapp-permissions-butake-inicio.xml" /system/product/etc/permissions/privapp-permissions-butake-inicio.xml
check /workspace/.build/mandos/ButakeRemote.apk /system/product/app/ButakeRemote/ButakeRemote.apk
check /workspace/.build/asistente-overlay/ButakeSetupWizardOverlay.apk /system/product/overlay/ButakeSetupWizardOverlay.apk
for f in arm/app_process arm/linker arm64/app_process64 arm64/linker64; do check "$work/arm/$(basename $f)" /system/bin/$f; done
check "$work/product.prop" /system/product/etc/build.prop
check "$work/vendor.prop" /system/vendor/build.prop
check /workspace/.build/puente-homekit/butake-remote /system/bin/butake-remote
check /workspace/instalador/ota/butake-ota /system/bin/butake-ota
check /workspace/instalador/traductor-arm/libberberis_exec_region.so /system/lib64/libberberis_exec_region.so
check /workspace/instalador/ota/init.butake-ota.rc /system/etc/init/init.butake-ota.rc
check /workspace/instalador/butake-pantalla.sh /system/bin/butake-pantalla
check /workspace/instalador/init.butake-pantalla.rc /system/etc/init/init.butake-pantalla.rc
check /workspace/.build/asistente-overlay/ButakeLineageSettingsOverlay.apk /system/product/overlay/ButakeLineageSettingsOverlay.apk
if debugfs -R "stat /system/product/app/LatinIMEGoogleTvPrebuilt/LatinIMEGoogleTvPrebuilt.apk" "$img" 2>/dev/null | grep -q Inode; then
    echo "Quedó Gboard" >&2; exit 1
fi
debugfs -R 'cat /system/build.prop' "$img" 2>/dev/null | grep -q armeabi && { echo "Quedó ARM de 32 bits en build.prop" >&2; exit 1; }
if debugfs -R "stat /system/system_ext/app/Catapult/Catapult.apk" "$img" 2>/dev/null | grep -q Inode; then
    echo "Quedó Catapult" >&2; exit 1
fi
if debugfs -R "stat /system/product/app/ButakeInicio/ButakeInicio.apk" "$img" 2>/dev/null | grep -q Inode; then
    echo "Quedó la copia vieja del lanzador" >&2; exit 1
fi
e2fsck -fn "$img" >/dev/null
echo "[4/4] Empaquetando system.efs (EROFS LZ4)…"
rm -f "$out/system.efs"
mkfs.erofs -x-1 -zlz4 "$out/system.efs" "$work" >/dev/null
fsck.erofs "$out/system.efs" >/dev/null
echo "Imagen lista: $(du -h "$out/system.efs" | cut -f1)"
INSIDE

docker run --rm -e BASE_EFS="$base_efs" -e PRODUCT_OUT="$out" -e BERBERIS_FLAGS="${BERBERIS_FLAGS:-}" -e KERNEL_MODULOS="${KERNEL_MODULOS:-}" -e ART_GOOGLE="${ART_GOOGLE:-}" -v "$PWD":/workspace debian:bookworm-slim bash /workspace/$out/dentro.sh

echo "Generando el USB instalador…"
rm -f "$iso"
BUTAKE_SOURCE_ISO="$source_iso" BUTAKE_SYSTEM="$out/system.efs" BUTAKE_INSTALL=.build/butake-install.sfs BUTAKE_KERNEL="${BUTAKE_KERNEL:-}" \
    bash instalador/generar-iso.sh "$iso" > "$out/iso.log" 2>&1
shasum -a 256 "$iso" | tee "$iso.sha256"
ls -lh "$iso"
