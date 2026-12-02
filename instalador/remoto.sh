#!/bin/bash
# Butake OS · acceso remoto del USB (instalador y diagnóstico): red por cable y SSH solo con la llave del Mac.
# Se lanza al iniciar la sesión del USB y queda en segundo plano. Registro: /tmp/butake-remoto.log
export PATH=/usr/local/sbin:/usr/sbin:/usr/bin:/sbin:/bin
exec >>/tmp/butake-remoto.log 2>&1
echo "== $(date) inicio del acceso remoto"
# Algunos Realtek llegan sin MAC y no se pueden activar: MAC fija, administrada localmente, derivada del equipo
mac_fija() {
    local base
    base=$(cat /sys/class/dmi/id/product_uuid /sys/class/dmi/id/product_serial 2>/dev/null | md5sum | cut -c1-10)
    echo "02:${base:0:2}:${base:2:2}:${base:4:2}:${base:6:2}:${base:8:2}"
}
cat > /tmp/dhcp.sh <<'S'
#!/bin/sh
case "$1" in bound|renew)
    ip address replace "$ip/$mask" dev "$interface"
    [ -n "$router" ] && ip route replace default via "${router%% *}" dev "$interface"
;; esac
S
chmod +x /tmp/dhcp.sh
mkdir -p /root/.ssh /etc/dropbear
install -m600 /usr/share/butake/mac-ssh.pub /root/.ssh/authorized_keys
chmod 700 /root/.ssh
# SSH: sin contraseñas (-s), solo llave; la llave del servidor se crea en cada arranque (-R)
dropbear -R -s -p 22 && echo "SSH escuchando en el puerto 22"
while :; do
    for i in /sys/class/net/eth* /sys/class/net/en*; do
        [ -e "$i" ] || continue
        iface=${i##*/}
        if [ "$(cat "$i/address")" = 00:00:00:00:00:00 ] || ! ip link set "$iface" up 2>/dev/null; then
            ip link set "$iface" address "$(mac_fija)" && ip link set "$iface" up
        fi
        # El Realtek sin firmware se cuelga con tráfico pesado: sin descargas de hardware y MTU algo menor
        ethtool -K "$iface" tso off gso off gro off sg off tx off rx off >/dev/null 2>&1 || true
        ip link set "$iface" mtu 1400 2>/dev/null || true
        [ "$(cat "$i/carrier" 2>/dev/null)" = 1 ] || continue
        # Si el router deja de responder 3 veces seguidas, se reinicia el enlace (se recupera solo)
        gw=$(ip route show default dev "$iface" 2>/dev/null | awk '{print $3; exit}')
        if [ -n "$gw" ]; then
            if ping -c1 -W2 "$gw" >/dev/null 2>&1; then fallos=0; else fallos=$((${fallos:-0} + 1)); fi
            if [ "${fallos:-0}" -ge 3 ]; then
                echo "$(date +%T) sin respuesta del router: reinicio del enlace $iface"
                ip link set "$iface" down; sleep 1
                ip link set "$iface" address "$(mac_fija)"; ip link set "$iface" up
                ip -4 addr flush dev "$iface"; fallos=0
            fi
        fi
        if ! ip -4 -o addr show dev "$iface" scope global | grep -q inet; then
            udhcpc -n -q -t 5 -T 3 -i "$iface" -s /tmp/dhcp.sh && echo "red: $(ip -4 -o addr show dev "$iface" scope global | awk '{print $4}')"
        fi
    done
    sleep 10
done
