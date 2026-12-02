#!/system/bin/sh

# This service runs only in the live diagnostic image.
ip=/system/bin/ip
ensure_route_rule() {
    "$ip" -4 rule show | grep -Fq "to $1 lookup main" ||
        "$ip" -4 rule add pref 11020 to "$1" lookup main
}

while :; do
    for path in /sys/class/net/eth* /sys/class/net/en*; do
        [ -e "$path" ] || continue
        iface=${path##*/}
        "$ip" link set dev "$iface" up || continue
        [ "$(cat "$path/carrier" 2>/dev/null)" = 1 ] || continue

        # Keep an address usable on a direct Ethernet link if DHCP is unavailable.
        "$ip" -o -4 addr show dev "$iface" | grep -Fq '169.254.100.42/24' ||
            "$ip" addr replace 169.254.100.42/24 dev "$iface"
        ensure_route_rule 169.254.100.0/24

        if ! "$ip" -o -4 addr show dev "$iface" scope global | grep -vq '169\.254\.100\.42/'; then
            /system/etc/butake/busybox udhcpc -n -q -t 5 -T 3 -i "$iface" -s /system/bin/butake-diag-dhcp
        fi

        "$ip" -4 route show table main dev "$iface" scope link | while read -r subnet rest; do
            case "$subnet" in
                */*) ensure_route_rule "$subnet" ;;
            esac
        done
        break
    done
    sleep 5
done
