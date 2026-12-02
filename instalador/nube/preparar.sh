#!/bin/bash
# user-data: corre en el primer arranque de la máquina compiladora (cloud-init, como root).
# Deja un servicio que, en CADA arranque, la detiene sola a las 10 h, haya terminado o no.
cat > /etc/systemd/system/butake-apagado.service <<'UNIT'
[Unit]
Description=Apagado de seguridad Butake (10 h despues de arrancar)
[Service]
Type=oneshot
ExecStart=/usr/sbin/shutdown -h +600 "Apagado de seguridad Butake"
[Install]
WantedBy=multi-user.target
UNIT
systemctl daemon-reload
systemctl enable --now butake-apagado.service
if [ ! -f /var/lib/butake-preparado ]; then
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -q
  apt-get install -y -q git git-lfs gnupg flex bison build-essential zip unzip curl zlib1g-dev libc6-dev-i386 \
    x11proto-core-dev libx11-dev lib32z1-dev libgl1-mesa-dev libxml2-utils xsltproc fontconfig python3 \
    python-is-python3 python3-mako python3-pip rsync libssl-dev bc lz4 squashfs-tools mtools dosfstools xorriso \
    libelf-dev ccache cpio kmod nasm meson ninja-build glslang-tools pkg-config gettext erofs-utils e2fsprogs \
    libncurses-dev jq pigz p7zip-full squashfs-tools
  snap install aws-cli --classic
  curl -fsSL https://storage.googleapis.com/git-repo-downloads/repo -o /usr/local/bin/repo && chmod 755 /usr/local/bin/repo
  fallocate -l 32G /swapfile && chmod 600 /swapfile && mkswap /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
  mkdir -p /src && chown ubuntu:ubuntu /src
  sudo -u ubuntu git config --global user.name "Butake OS"
  sudo -u ubuntu git config --global user.email "build@butake.invalid"
  sudo -u ubuntu git config --global color.ui false
  sudo -u ubuntu git lfs install
  # Algunas herramientas precompiladas de AOSP (llvm*-tblgen) piden libncurses.so.5; Ubuntu 24.04 trae la 6.
  for l in libncurses libtinfo; do [ -e /usr/lib/x86_64-linux-gnu/$l.so.5 ] || ln -s /usr/lib/x86_64-linux-gnu/$l.so.6 /usr/lib/x86_64-linux-gnu/$l.so.5; done
  ldconfig
  # Mesa pide Meson >= 1.4 (Ubuntu 24.04 trae 1.3) y el módulo ply
  pip3 install -q --break-system-packages 'meson>=1.4,<1.8' ply
  touch /var/lib/butake-preparado
fi
swapon -a || true
