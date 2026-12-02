#!/system/bin/sh

case "$1" in
    bound|renew)
        [ -n "$interface" ] && [ -n "$ip" ] && [ -n "$mask" ] || exit 1
        /system/bin/ip address replace "$ip/$mask" dev "$interface"
        ;;
esac
