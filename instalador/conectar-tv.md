# Conectar Butake TV al Mac

Claude, Antigravity y Codex pueden compartir la conexión ADB cuando se ejecutan localmente en el Mac. Abre la carpeta de Butake TV como proyecto. Para Antigravity puedes indicar en el chat que siga `AGENTS.md` y use `instalador/butake-tv`.

## Vincular la TV por Wi-Fi

1. Conecta el Mac y la TV a la misma red. En la TV, abre **Opciones para desarrolladores → Depuración inalámbrica**.
2. Selecciona **Vincular dispositivo con código**. Ejecuta `instalador/butake-tv vincular IP:PUERTO` con la dirección de ese diálogo. Escribe el código directamente en la terminal cuando ADB lo solicite.
3. Si la TV no aparece en `instalador/butake-tv dispositivos`, usa `instalador/butake-tv conectar IP:PUERTO` con la dirección de la pantalla principal de **Depuración inalámbrica**. El puerto de conexión puede ser distinto del de vinculación.

El Mac queda vinculado hasta que se revoque su autorización en la TV. El puerto de conexión puede cambiar al reiniciar. [Guía oficial de ADB](https://developer.android.com/tools/adb?hl=es-419)

## Copiar fotos e instalar aplicaciones

```bash
instalador/butake-tv dispositivos
instalador/butake-tv --tv IP:PUERTO estado
instalador/butake-tv --tv IP:PUERTO foto "/ruta/Valle de la Luna.jpg"
instalador/butake-tv --tv IP:PUERTO instalar "/ruta/Mi app.apk"
```

- **Fotos.** Aparecen en `Pictures/Butake-TV`. Para usar una como fondo, abre **Cambiar fondo → Elegir foto propia** en Butake Inicio 1.2. Puedes copiar varias fotos en un solo comando.
- **Aplicaciones.** El mismo comando instala una app nueva o actualiza la ya instalada conservando sus datos. Para actualizarla, el APK debe tener una firma compatible y una versión aceptada por Android.
- **Destino.** Puedes configurar `BUTAKE_TV_SERIAL` para evitar escribir `--tv` en cada comando. Con un solo dispositivo autorizado también puedes omitirlo.

Ejemplo para cualquiera de los asistentes. «Usa el comando de Butake TV para copiar esta foto a mi televisor. Identifica la TV antes de enviar el archivo».
