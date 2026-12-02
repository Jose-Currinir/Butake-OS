#!/bin/bash
# Descarga clang y Rust de la receta (download_toolchain.sh). Si Google corta la descarga, borra la carpeta vacía y reintenta.
# Rust 1.93.1 (el que pide device/generic/x86_64_tablet/build/tasks/kernel.mk) ya no está en main-kernel-2026:
# se baja 1.91.1.p4 de esa rama y se enlaza con el nombre 1.93.1. El kernel 6.6 acepta Rust >= 1.73.
cd /src
R=prebuilts/rust-toolchain/linux-x86
for i in 1 2 3 4 5; do
  for d in prebuilts/clang/host/linux-x86/clang-r584948b $R/1.93.1 $R/1.91.1.p4; do
    [ -d "$d" ] && [ ! -L "$d" ] && [ -z "$(ls -A "$d")" ] && rmdir "$d"
  done
  if [ ! -x $R/1.91.1.p4/bin/rustc ]; then
    mkdir -p $R/1.91.1.p4
    curl -sfL "https://android.googlesource.com/platform/prebuilts/rust-toolchain/linux-x86/+archive/main-kernel-2026/1.91.1.p4.tar.gz" | tar -xz -C $R/1.91.1.p4
  fi
  [ -x $R/1.91.1.p4/bin/rustc ] && [ ! -e $R/1.93.1 ] && ln -s 1.91.1.p4 $R/1.93.1
  bash device/generic/x86_64_tablet/download_toolchain.sh
  if [ -x prebuilts/clang/host/linux-x86/clang-r584948b/bin/clang ] && [ -x $R/1.93.1/bin/rustc ]; then
    echo "HERRAMIENTAS OK"; exit 0
  fi
  echo "intento $i incompleto, espero"; sleep $((i*120))
done
echo "HERRAMIENTAS FALLARON"; exit 1
