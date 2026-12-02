#!/system/bin/sh
# Butake OS: resolución automática según la pantalla conectada.
# Con TV o monitor (HDMI/DisplayPort): se dibuja a su resolución nativa (máximo 1920 de ancho para mantener la
# fluidez en gráficas integradas) y con la densidad que deja el diseño en 960×540 puntos, el estándar de Android TV.
# Sin pantalla externa: se vuelve a la resolución propia del equipo. Se revisa cada 3 segundos (conexión en caliente).
last=unset
while true; do
    mode=""
    for c in /sys/class/drm/card*-HDMI-A-* /sys/class/drm/card*-DP-*; do
        [ -r "$c/status" ] || continue
        if [ "$(cat "$c/status")" = "connected" ]; then
            mode=$(head -n 1 "$c/modes" 2>/dev/null)
            [ -n "$mode" ] && break
        fi
    done
    if [ "$mode" != "$last" ]; then
        if [ -n "$mode" ]; then
            w=${mode%%x*}
            h=${mode#*x}
            h=${h%%[!0-9]*}
            if [ "$w" -gt 1920 ]; then
                h=$((h * 1920 / w))
                w=1920
            fi
            d=$((w * 160 / 960))
            wm size "${w}x${h}" && wm density "$d" && log -t butake-pantalla "pantalla externa ${mode}: ${w}x${h}, densidad ${d}"
        else
            wm size reset && wm density reset && log -t butake-pantalla "sin pantalla externa: resolución del equipo"
        fi
        last=$mode
    fi
    sleep 3
done
