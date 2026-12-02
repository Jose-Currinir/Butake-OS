#!/bin/bash
# Modo diagnóstico del USB de Butake OS (BUTAKE_DIAG=1): no instala ni modifica nada.
# Monta el disco de Butake OS en solo lectura, empaqueta los registros que Android dejó en /data
# (cierres del sistema, tombstones, ANR) y los entrega por la red local en el puerto 9000 para el Mac.
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
clear
echo "Butake OS · Modo diagnóstico (no se modifica nada del disco)"
echo
# La red y el SSH los levanta butake-remoto (perfil.sh); aquí solo se espera la dirección
for _ in $(seq 1 30); do ip -4 -o addr show scope global | grep -q inet && break; sleep 2; done
mkdir -p /mnt/hp /tmp/diag
disco=$(blkid -L BUTAKE_TV)
if [ -n "$disco" ] && mount -o ro "$disco" /mnt/hp; then
    sello=$(date +%F_%H%M)
    echo "Disco de Butake OS: $disco"
    tar -czf /tmp/diag/disco.tgz -C /mnt/hp --ignore-failed-read \
        data/system/dropbox data/tombstones data/anr data/bootlog.txt data/misc/logd data/misc/butake \
        data/system/packages.xml boot/grub/grubenv boot/slots/a/fstab.android boot/slots/a/version.json 2>/dev/null
    ls -la /mnt/hp/data /mnt/hp/data/system 2>&1 | head -60 > /tmp/diag/listado.txt
    # Por si no hay red: el último cierre del sistema, en pantalla para una foto
    ultimo=$(ls -t /mnt/hp/data/system/dropbox/system_server_* /mnt/hp/data/system/dropbox/SYSTEM_* 2>/dev/null | head -1)
    if [ -n "$ultimo" ]; then
        echo "Último error guardado: ${ultimo##*/}"
        case "$ultimo" in *.gz) zcat "$ultimo" ;; *) cat "$ultimo" ;; esac 2>/dev/null | grep -v "^\s*at android\.\|^\s*at com\.android\.internal\.os" | head -25
    else
        echo "No hay cierres del sistema guardados en el disco."
    fi
    umount /mnt/hp
    # Historial: el resultado queda en /registros del disco (lo único que se escribe; el sistema no se toca)
    if mount "$disco" /mnt/hp 2>/dev/null; then
        mkdir -p "/mnt/hp/registros/$sello-diagnostico"
        cp /tmp/diag/* /tmp/butake-remoto.log "/mnt/hp/registros/$sello-diagnostico/" 2>/dev/null
        dmesg > "/mnt/hp/registros/$sello-diagnostico/dmesg.txt" 2>&1
        sync; umount /mnt/hp
        echo "Historial guardado en el disco: /registros/$sello-diagnostico"
    fi
else
    echo "No encontré el disco de Butake OS (etiqueta BUTAKE_TV)."
fi
dmesg > /tmp/diag/dmesg-instalador.txt 2>&1
lsblk -o NAME,SIZE,LABEL,FSTYPE > /tmp/diag/discos.txt 2>&1
ip -4 addr > /tmp/diag/red.txt 2>&1
tar -czf /tmp/diagnostico.tgz -C /tmp diag
echo
echo "Listo. Dirección de este equipo:"
ip -4 -o addr show scope global | awk '{print "   " $4}'
echo
echo "Registros disponibles en el puerto 9000. Puedes apagar el equipo cuando el Mac los haya recibido."
while true; do busybox nc -l -p 9000 < /tmp/diagnostico.tgz >/dev/null 2>&1 || sleep 2; done
