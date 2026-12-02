#!/bin/bash
# Rearma la ISO de Butake OS con las mismas opciones de arranque que la ISO original
# (BIOS + UEFI + MBR/GPT híbrido de aaropa). Corre dentro de un contenedor Linux con xorriso.
#
# Uso: armar-iso.sh base.iso system.efs|- salida.iso [extras]
#   system.efs  reemplaza el sistema ("-" deja el de la base)
#   extras      carpeta que se copia encima de la ISO (instalador, menú, tema). Si trae boot/grub/grub.cfg,
#               su @ROOT@ se reemplaza por el ROOT= del menú original de la base.
set -euo pipefail
base=$1 efs=$2 salida=$3 extras=${4:-}
arbol=$(mktemp -d)
xorriso -osirrox on -indev "$base" -extract / "$arbol" >/dev/null 2>&1
chmod -R u+w "$arbol"
rm -rf "$arbol/[BOOT]"
if [[ $efs != - ]]; then
    rm -f "$arbol/system.efs"
    cp "$efs" "$arbol/system.efs"
fi
if [[ -n $extras ]]; then
    root=$(sed -n 's/.*\(ROOT=LABEL=[^ "]*\).*/\1/p' "$arbol/boot/grub/grub.cfg" | head -1)
    [[ -n $root ]] || root=$(sed -n 's/.*ROOT=\(LABEL=[^ ]*\).*/ROOT=\1/p' "$arbol/boot/grub/grub.cfg" | head -1)
    [[ -n $root ]] || { echo "No encontré ROOT=LABEL= en el menú de la base" >&2; exit 1; }
    cp -R "$extras/." "$arbol/"
    if grep -q "@ROOT@" "$arbol/boot/grub/grub.cfg"; then
        sed -i "s#ROOT=@ROOT@#${root}#g" "$arbol/boot/grub/grub.cfg"
        echo "Menú de Butake con ${root}"
    fi
fi
volumen=$(xorriso -indev "$base" -report_el_torito as_mkisofs 2>/dev/null | sed -n "s/^-V '\(.*\)'$/\1/p")
xorriso -as mkisofs -o "$salida" -V "$volumen" \
    --grub2-mbr --interval:local_fs:0s-15s:zero_mbrpt,zero_gpt,zero_apm:"$base" \
    --protective-msdos-label -partition_cyl_align off -partition_offset 0 \
    -partition_hd_cyl 182 -partition_sec_hd 32 -apm-block-size 2048 -hfsplus \
    -efi-boot-part --efi-boot-image \
    -c boot.catalog -b boot/grub/i386-pc/eltorito.img -no-emul-boot -boot-load-size 4 -boot-info-table --grub2-boot-info \
    -eltorito-alt-boot -e efi.img -no-emul-boot \
    "$arbol" 2>&1 | grep -iE "failure|error" || true
rm -rf "$arbol"
test -s "$salida"
xorriso -indev "$salida" -report_system_area plain 2>/dev/null | grep -E "System area summary"
