#!/bin/bash
# Actualiza el sistema de Butake OS en el HP por la red, sin pendrive ni reinstalar.
# El HP tiene que estar en el Linux del USB (instalador o diagnóstico) con SSH (solo la llave del Mac).
#
# Uso: actualizar-hp.sh [--limpiar] [--ip 192.168.100.122] [ISO|system.efs]
#   --limpiar  borra /data (como recién instalado) antes de reiniciar
# Por defecto toma .build/nube/Butake-OS-16-TV-HP-x86_64.iso.
#
# Qué hace: copia system.efs a la ranura A y verifica su SHA-256 en el HP; la ranura B conserva el sistema anterior
# (rollback desde el menú del disco: "Recuperación: ranura alternativa"); deja historial en /registros; reinicia
# hacia el disco con disco_siguiente=normal.
set -euo pipefail
cd "$(dirname "$0")/../.."
ip=192.168.100.122 limpiar=0 origen=.build/nube/Butake-OS-16-TV-HP-x86_64.iso
while (($#)); do
    case "$1" in
        --limpiar) limpiar=1 ;;
        --ip) ip=$2; shift ;;
        *) origen=$1 ;;
    esac
    shift
done
hp() { ssh -o BatchMode=yes -o ConnectTimeout=8 -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR "root@$ip" "$@"; }
hp 'test "$(hostname)" = butake-installer' || { echo "El HP en $ip no está en el Linux del USB con SSH" >&2; exit 1; }

efs=$origen
if [[ $origen == *.iso ]]; then
    efs=.build/nube/firma/system.efs
    rm -f "$efs"
    docker run --rm --platform linux/amd64 -v "$PWD/.build/nube":/w ubuntu:24.04 bash -c \
        'apt-get update -qq >/dev/null; apt-get install -y -qq xorriso >/dev/null 2>&1; xorriso -osirrox on -indev "/w/'"${origen#.build/nube/}"'" -extract /system.efs /w/firma/system.efs >/dev/null 2>&1'
fi
test -s "$efs"
suma=$(shasum -a 256 "$efs" | cut -d' ' -f1)
echo "Enviando $(du -h "$efs" | cut -f1) al HP ($ip)…"
hp 'mkdir -p /mnt/b; mountpoint -q /mnt/b && mount -o remount,rw /mnt/b || mount "$(blkid -L BUTAKE_TV)" /mnt/b; test -d /mnt/b/boot/slots/a'
inicio=$(date +%s)
hp 'cat > /mnt/b/boot/slots/a/system.efs.nuevo' < "$efs"
echo "Enviado en $(( $(date +%s) - inicio )) s. Verificando en el HP…"
remota=$(hp 'sha256sum /mnt/b/boot/slots/a/system.efs.nuevo | cut -d" " -f1')
[[ $remota == "$suma" ]] || { echo "La suma no coincide en el HP ($remota)" >&2; exit 1; }
hp bash -s -- "$suma" "$limpiar" <<'REMOTO'
set -e
suma=$1 limpiar=$2
a=/mnt/b/boot/slots/a b=/mnt/b/boot/slots/b
sello=$(date +%F_%H%M)
registro=/mnt/b/registros/$sello-actualizacion
mkdir -p "$registro"
# La ranura B queda con el sistema anterior (rollback); la A recibe el nuevo
[ -e "$b/system.efs" ] && rm -f "$b/system.efs"
ln "$a/system.efs" "$b/system.efs"
mv "$a/system.efs.nuevo" "$a/system.efs"
sed -i "s/\"system_sha256\": \"[0-9a-f]*\"/\"system_sha256\": \"$suma\"/" "$a/version.json"
if [ "$limpiar" = 1 ]; then
    rm -rf /mnt/b/data && mkdir /mnt/b/data
    echo "datos borrados" >> "$registro/acciones.txt"
else
    # Android guarda las apps del sistema ya analizadas en package_cache, por ruta y fecha del archivo. En la imagen
    # todas las fechas son iguales: sin borrarla, una app cambiada (otra versión de Google) se seguiría leyendo vieja.
    rm -rf /mnt/b/data/system/package_cache
    echo "package_cache borrada" >> "$registro/acciones.txt"
fi
grub-editenv /mnt/b/boot/grub/grubenv set disco_siguiente=normal pending_slot= boot_tries=0 active_slot=a
echo "system.efs nuevo en la ranura A: $suma" >> "$registro/acciones.txt"
cp /tmp/butake-remoto.log "$registro/" 2>/dev/null || true
sync
umount /mnt/b
echo "Listo en el HP; reiniciando hacia el disco."
REMOTO
hp 'sleep 1; reboot -f' || true
echo "El HP está reiniciando. ADB debería responder en $ip:5555 en uno o dos minutos."
