#!/system/bin/sh
# Butake OS: pantalla automática.
# - Con TV o monitor por HDMI/DisplayPort: el panel del notebook se marca como desconectado (lo hace init al ver
#   debug.butake.pantalla=externa), así la TV pasa a ser la pantalla principal en su resolución y el equipo funciona
#   con la tapa cerrada. La densidad deja el diseño en 960×540 puntos, el estándar de Android TV.
# - Sin pantalla externa: se vuelve al panel del notebook (debug.butake.pantalla=interna).
# Se revisa cada 3 segundos (conexión en caliente). Historial en logcat (etiqueta butake-pantalla).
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
            [ "$w" -gt 1920 ] && w=1920
            setprop debug.butake.pantalla externa
            sleep 2
            wm size reset
            wm density $((w * 160 / 960))
            log -t butake-pantalla "pantalla externa ${mode}: principal, densidad $((w * 160 / 960)); panel del notebook apagado"
        else
            setprop debug.butake.pantalla interna
            sleep 2
            wm size reset
            wm density reset
            log -t butake-pantalla "sin pantalla externa: panel del notebook"
        fi
        last=$mode
    fi
    sleep 3
done
