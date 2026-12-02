#!/bin/bash
set -euo pipefail
cd /workspace
work=$(mktemp -d /tmp/butake-installer.XXXXXX)
trap 'rm -rf "$work"' EXIT
unsquashfs -processors 4 -d "$work/root" .build/install.sfs
install -Dm755 "${BUTAKE_ASISTENTE:-.build/butake-asistente}" "$work/root/usr/local/bin/butake-asistente"
install -Dm755 instalador/disco "$work/root/usr/local/sbin/butake-disco"
install -Dm755 instalador/diagnostico.sh "$work/root/usr/local/bin/butake-diagnostico"
install -Dm755 instalador/remoto.sh "$work/root/usr/local/bin/butake-remoto"
install -Dm644 instalador/mac-ssh.pub "$work/root/usr/share/butake/mac-ssh.pub"
# SSH (dropbear) de los repositorios oficiales de Debian, con sus bibliotecas
(cd /tmp && apt-get download -qq dropbear-bin libtomcrypt1 libtommath1 ethtool libmnl0 >/dev/null 2>&1)
for deb in /tmp/dropbear-bin_*.deb /tmp/libtomcrypt1_*.deb /tmp/libtommath1_*.deb /tmp/ethtool_*.deb /tmp/libmnl0_*.deb; do dpkg -x "$deb" /tmp/dropbear; done
install -Dm755 /tmp/dropbear/usr/sbin/dropbear "$work/root/usr/local/sbin/dropbear"
install -Dm755 /tmp/dropbear/usr/bin/dropbearkey "$work/root/usr/local/bin/dropbearkey"
cp -a /tmp/dropbear/usr/lib/x86_64-linux-gnu/libtom* "$work/root/usr/lib/x86_64-linux-gnu/"
install -Dm755 "$(find /tmp/dropbear -name ethtool -type f -perm -u+x | head -1)" "$work/root/usr/local/sbin/ethtool"
cp -an /tmp/dropbear/usr/lib/x86_64-linux-gnu/libmnl* "$work/root/usr/lib/x86_64-linux-gnu/"
install -Dm755 instalador/sesion.sh "$work/root/usr/local/bin/butake-sesion"
install -Dm644 instalador/xorg-touchpad.conf "$work/root/etc/X11/xorg.conf.d/40-butake-touchpad.conf"
install -Dm644 instalador/perfil.sh "$work/root/root/.bash_profile"
install -Dm644 instalador/logo.png "$work/root/usr/share/butake/logo.png"
mksquashfs "$work/root" "${BUTAKE_INSTALL_OUT:-.build/butake-install.sfs}" -noappend -comp zstd -processors 4
