# Butake OS

Butake OS convierte un notebook o PC x86_64 en una TV con Android: se conecta por HDMI (o usa su propia pantalla), se
maneja con el control remoto, el teléfono o el teclado, y arranca directo en **Butake Inicio**, un lanzador hecho para
la TV.

Está basado en **LineageOS 23.2 (Android 16)** para x86_64 y se instala desde un pendrive.

## Qué incluye este repositorio

| Carpeta | Qué es |
|---|---|
| `instalador/inicio/` | **Butake Inicio**: lanzador (filas de apps, buscador, perfiles, fondos con galería y subida por QR desde el teléfono, salvapantallas, guía de primer uso, Centro de control, actualizaciones). Java sin dependencias. |
| `instalador/mandos/`, `instalador/puente-homekit/` | **Mandos**: control desde el iPhone o Android y puente con Casa (HomeKit). |
| `instalador/asistente.c`, `instalador/disco`, `instalador/grub/` | Instalador del pendrive (GTK) y menús de arranque A/B con vuelta atrás automática. |
| `instalador/remoto.sh`, `instalador/diagnostico.sh` | Acceso remoto (SSH con llave) y diagnóstico desde el pendrive. |
| `instalador/nube/` | Compilación en una máquina temporal de AWS (`crear-compilador.sh`, `compilar.sh`) y firma en el equipo propio (`firmar.sh`, `armar-iso.sh`). |
| `instalador/nube/parche-sistema/` | Servicios de Butake dentro de Android: pantalla automática (HDMI/tapa), red temprana, registro de arranque, GSF ID, actualizaciones. |
| `instalador/publicar-ota.sh`, `instalador/nube/parche-sistema/bin/butake-ota` | Actualizaciones A/B por internet con manifiesto firmado. |

## Cómo se arma una imagen

1. `instalador/nube/crear-compilador.sh` crea la máquina de compilación (AWS, spot) y `compilar.sh` compila LineageOS
   con el producto `vendor/butake`. Entrega `target_files`, `otatools` y una ISO con llaves de prueba.
2. `instalador/nube/traer.sh` los baja y `instalador/nube/firmar.sh` firma todo con **tus** llaves (nunca salen de tu
   equipo; ver «Llaves») y arma la ISO con el instalador.
3. Se graba en un pendrive y se instala con el asistente (o se actualiza un equipo por la red con `actualizar-hp.sh`).
4. `instalador/borrar-compilador.sh` borra la máquina y el bucket al terminar.

La cuenta AWS se indica en `instalador/nube/cuenta.local` (no se sube): `BUTAKE_CUENTA=123456789012`.

## Llaves

Las llaves de firma de la plataforma, de las apps y de las APEX **no están en este repositorio** y nunca deben
estarlo. `firmar.sh` las lee de `~/.credenciales/butake-tv/os-llaves`. Lo único público aquí son certificados
(`instalador/inicio/assets/ota-cert.pem`) y llaves públicas SSH/ADB del equipo de desarrollo.

## Apps de Google

Butake OS puede llevar Google Play y Google TV, pero **ese software es de Google y no se distribuye aquí**: no está en
este repositorio ni en sus versiones publicadas. Redistribuirlo requiere un acuerdo con Google (programa de socios de
Android TV / Google TV). Para uso propio, las apps se obtienen aparte y equipos así deben registrarse en
<https://www.google.com/android/uncertified>; Butake Inicio guía ese registro paso a paso.

## Licencia

Código de Butake: [Apache 2.0](LICENSE). LineageOS, AOSP y las herramientas usadas conservan sus licencias. Binarios de
terceros incluidos: `butake-busybox` es BusyBox (GPL-2.0; fuente en <https://busybox.net> y en el paquete
`busybox-static` de Debian) y `libberberis_exec_region.so` viene de AOSP (Apache 2.0). La foto
del Valle de la Luna es de Diego Delso (CC BY-SA 4.0, ver `instalador/inicio/assets/Fotografia.md`).
