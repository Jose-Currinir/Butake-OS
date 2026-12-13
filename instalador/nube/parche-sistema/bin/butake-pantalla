#!/system/bin/sh
# Butake OS: pantalla automática.
# - Modo TV (TV o monitor por HDMI/DisplayPort): la TV es la única pantalla, en su resolución; el panel del notebook
#   no existe para Android (funciona con la tapa cerrada). El conector de la TV queda forzado a encendido: apagar la TV
#   o cambiarla de entrada no cambia nada. La densidad deja el diseño en 960×540 puntos, el estándar de Android TV.
# - Modo panel: el panel del notebook, con densidad 180 (cómoda en 1366×768; la de fábrica, 227, se ve muy grande).
# Tamaño a gusto: persist.butake.densidad_panel y persist.butake.densidad_tv (0 o vacío = automático).
#
# Cómo se cambia: el modo lo fija el kernel desde el arranque (parámetros que GRUB agrega según grubenv; ver
# «butake-ota pantalla»). Este servicio solo detecta y pide (debug.butake.pantalla_pedida); butake-ota (root) anota
# grubenv y reinicia el equipo (~45 s). Nada se cambia en caliente: SurfaceFlinger se bloquea si pierde la pantalla
# principal (2026-12-02) y reiniciar solo la interfaz dejaba a system_server en bucle (2026-12-03).
# - En modo panel, al conectar una TV se pasa a modo TV (al arrancar, de inmediato; en marcha, si se mantiene ~9 s),
#   salvo que en Inicio se haya elegido «Pantalla del notebook» (pantalla_manual=interna en grubenv).
# - En modo TV se queda en TV. Solo vuelve al panel si al arrancar no hay ninguna TV conectada (sin EDID) o si se
#   elige en Inicio.
# Historial en logcat (etiqueta butake-pantalla).

GRUBENV=/boot/grub/grubenv
env_get() { grep -m1 "^$1=" "$GRUBENV" 2>/dev/null | cut -d= -f2-; }

if grep -q 'video=eDP-1:d' /proc/cmdline; then actual=externa; else actual=interna; fi
conector=$(tr ' ' '\n' < /proc/cmdline | sed -n 's/^video=\(HDMI-A-[0-9]*\|DP-[0-9]*\):e$/\1/p' | head -n 1)
log -t butake-pantalla "arranque con pantalla ${actual}${conector:+ ($conector)}"
# Para Inicio (Sistema › Pantalla): modo actual
setprop debug.butake.pantalla "$actual"

# Primer conector externo con una pantalla conectada (nombre sin el prefijo cardN-).
externa_conectada() {
    for c in /sys/class/drm/card*-HDMI-A-* /sys/class/drm/card*-DP-*; do
        [ -r "$c/status" ] || continue
        if [ "$(cat "$c/status")" = connected ] && [ -n "$(head -n 1 "$c/modes" 2>/dev/null)" ]; then
            basename "$c" | sed 's/^card[0-9]*-//'
            return
        fi
    done
}

# Densidad según la pantalla con la que arrancó Android.
if [ "$actual" = externa ]; then
    mode=$(head -n 1 /sys/class/drm/card*-"${conector:-HDMI-A-1}"/modes 2>/dev/null | head -n 1)
    w=${mode%%x*}
    [ "${w:-0}" -gt 0 ] 2>/dev/null || w=1920
    [ "$w" -gt 1920 ] && w=1920
    d=$(getprop persist.butake.densidad_tv)
    [ "${d:-0}" -gt 0 ] 2>/dev/null || d=$((w * 160 / 960))
else
    d=$(getprop persist.butake.densidad_panel)
    [ "${d:-0}" -gt 0 ] 2>/dev/null || d=180
fi
wm size reset
wm density "$d"
log -t butake-pantalla "pantalla ${actual}: densidad ${d}"

pedir() {
    log -t butake-pantalla "cambio a pantalla $1: reinicio del equipo"
    setprop debug.butake.pantalla_pedida "$1"
    sleep 60 # el equipo se reinicia; si no (cambio rechazado), se vuelve a revisar
}

primera=1
veces=0
revisado_tv=0
inicio=$(date +%s)
while true; do
    if [ "$actual" = interna ]; then
        tv=$(externa_conectada)
        if [ -n "$tv" ] && [ "$(env_get pantalla_manual)" != interna ]; then
            veces=$((veces + 1))
            if [ "$primera" = 1 ] || [ "$veces" -ge 3 ]; then pedir "externa:$tv"; veces=0; fi
        else
            veces=0
        fi
    elif [ "$revisado_tv" = 0 ] && [ $(( $(date +%s) - inicio )) -ge 60 ]; then
        # Modo TV sin ninguna TV que responda (sin EDID) un minuto después de arrancar: se vuelve al panel.
        revisado_tv=1
        edid=0
        for c in /sys/class/drm/card*-"${conector:-HDMI-A-1}"; do edid=$(wc -c < "$c/edid" 2>/dev/null); done
        if [ "${edid:-0}" -eq 0 ] && [ -z "$(externa_conectada)" ]; then
            log -t butake-pantalla "modo TV sin TV conectada: vuelvo al panel"
            pedir interna
        fi
    fi
    primera=0
    # Tapa cerrada en modo panel: Butake sigue funcionando (música, Chromecast, control remoto), pero la luz del panel
    # se apaga para no calentar ni gastar con la tapa cerrada. Al abrirla vuelve sola.
    lid=$(cat /proc/acpi/button/lid/*/state 2>/dev/null | head -n 1)
    case "$lid" in *closed*) cerrada=1 ;; *) cerrada=0 ;; esac
    if [ "$actual" = interna ] && [ "$cerrada" = 1 ]; then panel=apagado; else panel=encendido; fi
    if [ "$panel" != "$(getprop debug.butake.panel)" ]; then
        setprop debug.butake.panel "$panel"
        log -t butake-pantalla "tapa ${lid##* }: luz del panel ${panel}"
    fi
    sleep 3
done
