#!/bin/bash
hostname butake-installer
udevadm trigger
# Acceso remoto desde el primer momento: red por cable y SSH solo con la llave del Mac
setsid /usr/local/bin/butake-remoto </dev/null >/dev/null 2>&1 &
# Modo diagnóstico: registros del disco por la red, sin interfaz gráfica ni instalación
grep -q "BUTAKE_DIAG=1" /proc/cmdline && exec /usr/local/bin/butake-diagnostico
export GTK_THEME=Adwaita:light
exec startx /usr/local/bin/butake-sesion -- -nolisten tcp >/tmp/butake-graficos.log 2>&1
