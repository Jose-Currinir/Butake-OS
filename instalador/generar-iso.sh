#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
xorriso=${XORRISO:-.build/xorriso-1.5.6/xorriso/xorriso}
source_iso=${BUTAKE_SOURCE_ISO:-Butake-TV-16-HP-x86_64.iso}
output_iso=${1:-Butake-OS-16-HP-GApps-AB-x86_64.iso}
system_image=${BUTAKE_SYSTEM:-.build/butake-gapps.efs}
install_image=${BUTAKE_INSTALL:-.build/butake-install.sfs}
version_file=${BUTAKE_VERSION_FILE:-.build/butake-version.env}
theme=.build/grub-theme
mkdir -p "$theme"
cp instalador/grub/theme.txt "$theme/"
cp .build/theme/*.png "$theme/"
test ! -e "$output_iso"
test -s "$system_image"
test -s "$install_image"
ver_args=()
if [[ -s "$version_file" ]]; then
    ver_args=(-map "$version_file" /butake-version.env)
fi
kernel_args=()
if [[ -n ${BUTAKE_KERNEL:-} ]]; then
    test -s "$BUTAKE_KERNEL"
    kernel_args=(-map "$BUTAKE_KERNEL" /kernel)
fi
initrd_args=()
if [[ -n ${BUTAKE_INITRD:-} ]]; then
    test -s "$BUTAKE_INITRD"
    initrd_args=(-map "$BUTAKE_INITRD" /initrd.img)
fi
"$xorriso" -indev "$source_iso" -outdev "$output_iso" -boot_image any replay \
    -overwrite on \
    -map instalador/grub/usb.cfg /boot/grub/grub.cfg \
    -map instalador/grub/butake-theme.cfg /boot/grub/butake-theme.cfg \
    -map "$theme" /boot/grub/themes/butake \
    -map "$install_image" /install.sfs \
    -map "$system_image" /system.efs \
    ${ver_args[@]+"${ver_args[@]}"} ${initrd_args[@]+"${initrd_args[@]}"} ${kernel_args[@]+"${kernel_args[@]}"} \
    -commit -end
