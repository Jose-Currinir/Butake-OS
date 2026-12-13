# Butake OS — estado del proyecto (2 de diciembre de 2026)

Documento de traspaso: qué es Butake OS, cómo se arma, qué se hizo, qué se descubrió con Google Play y qué falta.
Código: <https://github.com/Jose-Currinir/Butake-OS> (público, Apache 2.0, sin llaves ni software de Google).

---

## 1. Qué es

Android TV propio para PC/notebook x86_64, basado en **LineageOS 23.2 (Android 16, `BP4A.251205.006`)**, objetivo
`lineage_x86_64_tablet` con producto `vendor/butake`. Se instala desde un pendrive y arranca en **Butake Inicio**
(lanzador propio). Equipos de prueba:

| Equipo | Uso | Notas |
|---|---|---|
| HP ProBook 440 G5 (i5, 12 GB) | TV principal | SATA 224 GB con Butake, NVMe 238 GB con otro sistema. Red de casa. |
| HP ProBook 450 G5 (i7-8550U, 23 GB) | Pruebas por cable | SATA 512 GB con Butake; **NVMe con Ubuntu "butake-core": no borrar**. Cable al Mac con Compartir Internet. |

---

## 2. Cómo se arma una imagen

1. **Compilar en AWS** (`instalador/nube/crear-compilador.sh` + `compilar.sh`, máquina spot temporal, perfil
   `butake-admin`, cuenta en `instalador/nube/cuenta.local`). Entrega `target_files.zip`, `otatools.zip` y una ISO con
   llaves de prueba en S3. Borrar todo al terminar con `borrar-compilador.sh`.
2. **Bajar** con `instalador/nube/traer.sh` a `.build/nube/firma`.
3. **Firmar en el Mac** con `instalador/nube/firmar.sh` (Docker `linux/amd64`; el Mac es ARM). Las llaves viven en
   `~/.credenciales/butake-tv/os-llaves` y **nunca salen del Mac**. Hace, en orden:
   - aplica `parche-sistema/` (servicios de Butake) y quita lo listado en `parche-sistema.borrar`;
   - reemplaza Butake Inicio (`BUTAKE_INICIO=…apk`) y su lista de permisos privilegiados;
   - pone la huella `Butake/butake_tv/x86_64_tablet:16/BP4A.251205.006/<AAAAMMDDHH>:user/release-keys`, con fecha y
     hora de la firma (así Android re-analiza las apps al actualizar), y deja `version.txt`;
   - corrige coherencia: `build.type=user`, `first_api_level=36`;
   - **pone los certificados de Butake en `mac_permissions.xml`** (sign_target_files no lo hacía: las apps del
     sistema quedaban sin perfil SELinux);
   - firma APK y APEX (las APEX también: si no, `android.uid.networkstack` no calza y system_server entra en bucle);
   - genera `system.efs` (EROFS) y arma la ISO con el instalador y el menú de Butake (`/w/extras`).
   - Opcional: `BUTAKE_EXTRA=carpeta` suma archivos y un `_borrar.txt` (variantes de prueba).
   - **No editar `firmar.sh` mientras corre**: bash lee el script en vivo y las últimas líneas fallan.
4. **Instalar**: grabar la ISO en el pendrive (`dd` a `/dev/rdiskN`, verificar SHA-256) y usar «Instalar», o
   **actualizar por la red** sin borrar datos: arrancar el equipo en «Diagnóstico» del pendrive y correr
   `instalador/nube/actualizar-hp.sh --ip <IP> [ISO]` (copia a la ranura A, deja la anterior en B, borra
   `package_cache`, reinicia).

---

## 3. Lo que se hizo (resumen)

### Sistema
- **Pantalla automática** (`butake-pantalla`): con HDMI la TV es la principal y el panel se apaga; sin HDMI, panel a
  densidad 180 (ajustable con `persist.butake.densidad_panel` / `_tv`).
- **Tapa cerrada**: Android no se suspende (`LID_BEHAVIOR_NONE`); sin HDMI ahora se apaga la luz del panel y sigue
  funcionando.
- **Arranque**: ADB temprano (solo llave del Mac), red temprana, registro de arranque en `/data/misc/butake`,
  equipo configurado sin asistente (`butake-configurado`), sin «mantener encendida al cargar».
- **SELinux**: las apps del sistema ya reciben su perfil. Sigue en *permissive* por defecto; *enforcing* necesita
  reglas nuevas en la compilación (GPU de surfaceflinger, servicios en dominio init, etc.).
- **GSF ID sin cuenta** (`butake-gsf`): lo lee de `Checkin.xml` de Play Services apenas el equipo se reporta a Google y
  lo deja en `debug.butake.gsf` para Inicio.
- **Actualizaciones A/B** (`butake-ota` + Inicio + `publicar-ota.sh`): manifiesto firmado con releasekey, descarga
  retomable, verificación SHA-256, copia a la otra ranura, vuelta atrás automática si no arranca dos veces.
  **Falta el servidor** (el usuario quiere algo gratis; propuesta: Cloudflare R2, 10 GB y descargas gratis).

### Butake Inicio (3.8)
Guía en orden (red → registro del GSF ID → espera de 30 min con reloj → cuenta → Play, con Play bloqueado sin cuenta),
tarjeta de Ajustes con texto, buscador con atajos/recientes/sin tildes, perfiles (centrados, modo editar, vista previa),
fondos con **galería por perfil, subida por QR desde el teléfono con encuadre táctil, encuadre con el mando y
rotación**, salvapantallas con la galería y la hora, panel Sistema (versión, equipo, red, memoria, ranura, GSF ID),
Centro de control, fila principal que asoma al bajar, y la arquitectura de actualizaciones.

### Instalador del pendrive
Diseño oscuro como Inicio, «Paso X de 3», textos claros, trackpad con toque para hacer clic, instalación automática con
10 s para cancelar solo si hay un disco interno, acceso remoto SSH y modo Diagnóstico. Entra en la próxima grabación.

### Medidas (HP 440 G5)
Pantalla de Android a ~20 s del arranque; Inicio sin tirones (cuadros de 7–10 ms); 10 de 12 GB libres.

---

## 4. Google Play: qué se descubrió

Síntoma: Play Store dice «Se produjo un error». En el registro, el servidor de cuentas de Google responde
`INVALID_SCOPE` a todos los permisos (Play, sincronización…), aun con:
- GSF ID registrado en <https://www.google.com/android/uncertified> **antes** de iniciar sesión, y 30+ min de espera;
- apps de Google con su firma oficial, checkin correcto, huella y propiedades coherentes, instalación limpia.

Prueba de control con las tres combinaciones (mismo equipo, misma cuenta, mismo GSF ID):

| Play Services | Play Store | Respuesta de Google | Resultado |
|---|---|---|---|
| Google TV (Pano, x86_64 del emulador de TV) | Google TV | `INVALID_SCOPE` | Bloqueado |
| Tablet (emulador API 36.1 x86_64) | Tablet | Acepta | La Play Store de tablet no abre en un equipo marcado TV |
| Tablet | Google TV | `NeedRemoteConsent` | La Play Store de TV no muestra la confirmación: error |

**Conclusión:** Google no autoriza su paquete de Google TV en un equipo no certificado, aunque esté registrado; el
paquete de teléfono/tablet sí. (Hipótesis no confirmada por Google: el paquete Google TV x86 solo se autoriza en el
emulador o en equipos certificados.)

Nota de licencias: las apps de Google (incluidas las sacadas del emulador del SDK) **no se pueden redistribuir**; sirven
solo para pruebas propias. Compartir una imagen con ellas requiere el acuerdo de Google.

---

## 5. Cómo lo hacen otras distribuciones

1. **Equipos certificados** (Chromecast con Google TV, NVIDIA Shield, Mi Box, TV Sony/TCL…): pasan las pruebas de
   Google (CTS/GTS) y firman el contrato de socios de Android TV / Google TV. Su huella está aprobada y Google TV
   funciona completo. Es el único camino en regla para un producto que se comparte con Google TV.
2. **Se hacen pasar por un equipo certificado**: muchas cajas baratas y ROMs copian la huella de un modelo certificado
   y agregan módulos que alteran las revisiones de integridad de Google. Es saltarse el control de Google, va contra
   sus términos y Google lo detecta y bloquea con frecuencia. La base anterior de Butake se presentaba como Nexus
   Player (`google/fugu`). **No se implementó ni se documenta aquí.**
3. **Usan las apps de Google de teléfono/tablet** (BlissOS, Android-x86, Waydroid en PC): el equipo se declara tablet
   y basta el registro del GSF ID. Play funciona, con el catálogo de teléfono/tablet.
4. **ROMs Google TV en ARM** (p. ej. LineageOS ATV para Raspberry Pi con MindTheGapps ATV): usan registro sin
   certificación y reportan Play funcionando (sin Chromecast). No existe ese paquete para x86_64.

---

## 6. Caminos para Butake OS

| Camino | Play Store | Experiencia | En regla para compartir |
|---|---|---|---|
| **Modo tablet** (apps de Google de tablet; el equipo no se declara TV ante Play) | Funciona con registro | Catálogo de teléfono/tablet; Butake Inicio sigue de TV; sin Chromecast integrado | No, si la imagen lleva las apps de Google |
| **Google TV sin Play** (como está) | No | TV completa; apps por APK desde Inicio | Solo sin apps de Google |
| **Sin apps de Google** (AOSP + F-Droid / APK) | No | Libre de distribuir | Sí |
| **Programa de socios de Google TV** | Sí | Google TV completo | Sí (trámite con Google) |

Lista para hacer ya: la imagen **todo tablet** (`.build/nube/prueba-gapps-tablet.iso`) más el ajuste de no declararse
TV ante Play (quitar `android.software.leanback` y la característica `tv`): ~40 min de firma + actualización por red.

---

## 7. Estado actual y pendientes

- El HP 440 G5 tiene la **imagen de prueba mixta** (Play Services tablet + Play Store TV). Volver a la normal:
  firmar sin `BUTAKE_EXTRA` y `actualizar-hp.sh`. Ojo: con Play Services de tablet, «Agregar cuenta» de Ajustes de TV
  se cae; se abre con `AddAccountWithTypeActivity --es accountType com.google` (Inicio debe hacer lo mismo).
- **Imagen definitiva** por firmar con todo lo de hoy (Inicio 3.8, OTA, tapa, pantalla 180, GSF automático) y
  **pendrive** por grabar (instalador nuevo).
- **Probar el flujo completo** desde el pendrive en el PC del cable.
- **Servidor de actualizaciones** (gratis: Cloudflare R2 propuesto) y probar una actualización real.
- Apps preinstaladas (sacar APK oficiales de Play cuando funcione) y **Widevine** (Netflix, Disney+, Prime Video, Max,
  Apple TV no reproducen sin él).
- SELinux *enforcing* (reglas en la compilación de AWS).
- Pruebas físicas: control remoto Google TV / Mandos / Casa (Siri), HDMI en la TV real.
- Respaldo de las llaves en la Bóveda (paso del usuario).
