#!/bin/bash
# Prueba de Butake OS en la máquina compiladora (sin KVM: QEMU por software, lento pero real).
# Corre como root en la máquina, vía SSM. Simula el HP lo más posible: UEFI, disco SATA interno, pendrive USB,
# red con DHCP y consola serie (console=ttyS0 ya va en el kernel). La GPU no es Intel: lo propio del HP (HDMI, i915,
# audio HDMI, fluidez de video) se prueba en el HP. CPU emulada tipo Skylake/Kaby Lake (como el i5-8250U), sin AVX-512:
# con -cpu max el dibujo por software (llvmpipe) genera instrucciones que QEMU ejecuta mal y las apps se cierran.
#
# Uso:
#   probar-qemu.sh instalar <iso>   pendrive + disco vacío; el instalador automático instala y la VM se apaga sola
#   probar-qemu.sh arrancar         arranca el disco instalado (en segundo plano); ADB en 127.0.0.1:5555
#   probar-qemu.sh arrancar-fg      igual, en primer plano (para systemd-run --unit=butake-qemu)
#   probar-qemu.sh captura <png>    captura de la pantalla de la VM
#   probar-qemu.sh apagar
# ADB se usa desde el Mac por un túnel de SSM (la llave ADB nunca sale del Mac).
set -euo pipefail
P=/src/prueba
mkdir -p $P
OVMF_CODE=/usr/share/OVMF/OVMF_CODE_4M.fd
base=(qemu-system-x86_64 -machine q35 -accel tcg,thread=multi -cpu Skylake-Client-v4 -smp 12 -m 10G
      -drive if=pflash,format=raw,readonly=on,file=$OVMF_CODE -drive if=pflash,format=raw,file=$P/vars.fd
      -device ahci,id=ahci -drive if=none,id=disco,file=$P/disco.qcow2,format=qcow2,cache=unsafe
      -device ide-hd,drive=disco,bus=ahci.0
      -netdev user,id=red,hostfwd=tcp:127.0.0.1:5555-:5555,hostfwd=tcp:127.0.0.1:2222-:22
      -device virtio-net-pci,netdev=red -device virtio-vga -device qemu-xhci -device usb-kbd -device usb-tablet
      -device intel-hda -device hda-duplex
      -display none -monitor unix:$P/monitor.sock,server,nowait -serial file:$P/serie-$(date +%H%M%S).log)

case "${1:-}" in
  instalar)
    iso=$2
    rm -f $P/disco.qcow2 $P/vars.fd
    qemu-img create -q -f qcow2 $P/disco.qcow2 64G
    cp /usr/share/OVMF/OVMF_VARS_4M.fd $P/vars.fd
    # El pendrive como USB extraíble (el instalador distingue internos de USB); al reiniciar tras instalar, QEMU sale.
    timeout 3h "${base[@]}" -no-reboot \
      -drive if=none,id=usb,file="$iso",format=raw,readonly=on -device usb-storage,drive=usb,removable=on,bootindex=0
    echo "INSTALACION TERMINADA (código $?)"
    ;;
  arrancar-fg)
    exec "${base[@]}"
    ;;
  arrancar)
    nohup "${base[@]}" > $P/qemu.out 2>&1 &
    echo "VM arrancando (pid $!)"
    ;;
  captura)
    # PNG directo (QEMU 7.1+): se sube al bucket y se mira en el Mac
    salida=${2:-$P/captura.png}
    echo "screendump $salida -f png" | socat - UNIX-CONNECT:$P/monitor.sock >/dev/null
    sleep 2
    ls -la "$salida"
    ;;
  apagar)
    echo "quit" | socat - UNIX-CONNECT:$P/monitor.sock >/dev/null 2>&1 || pkill -f "qemu-system-x86_64 -machine q35" || true
    ;;
  *) echo "Uso: $0 instalar <iso> | arrancar | captura [archivo] | apagar" >&2; exit 2 ;;
esac
