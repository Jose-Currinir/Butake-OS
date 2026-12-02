# Rediseño del lanzador de Butake OS (estilo Apple TV)

Encargo para Codex. Pulir por completo el lanzador de Butake OS para que se sienta como tvOS: limpio, con profundidad, fluido y con animaciones con resorte. Además de la interfaz, hay que resolver tres cosas que **hoy no se pueden hacer**:

1. **Ver todas las apps instaladas.** Hoy las apps de teléfono no aparecen (§7.9).
2. **Entrar y salir entre apps:** un selector de apps abiertas como el de Apple TV (§7.10).
3. **Controlar la música** (pausar, siguiente, anterior) desde el inicio y sin perder la app que suena (§7.11).

La funcionalidad actual se mantiene entera.

---

## 1. Contexto

- **Producto:** Butake OS es un Android TV propio (base LineageOS / Android 16, x86_64) que corre en un PC HP conectado a la TV. Se maneja con control remoto D-pad, mando del teléfono (Apple TV Remote o Google TV) y, a veces, mouse o pantalla táctil.
- **App a rediseñar:** el lanzador `cl.butake.tv.inicio`. Es la pantalla HOME del sistema.
  - Código: `instalador/inicio/Inicio.java` (745 líneas en un solo archivo, toda la UI armada en código, sin XML de layouts).
  - Manifiesto: `instalador/inicio/AndroidManifest.xml` (minSdk 30, targetSdk 35, versión 1.3 / code 4).
  - Recursos: `instalador/inicio/res/drawable-nodpi/atacama.jpg` (fondo 1280×853), `butake.png` (logo 128×128).
  - Créditos del fondo: `instalador/inicio/assets/Fotografia.md` (CC BY-SA 4.0, **la atribución tiene que seguir visible**).
- **Compilación:** `instalador/compilar-inicio.sh`. Sin Gradle: `aapt2` → `javac --release 8` → `d8` → `zipalign` → `apksigner`. Toma el SDK de `~/Library/Android/sdk` (platform 36, build-tools 36.0.0). Salida: `.build/inicio/ButakeInicio.apk`.
- **App hermana (fuera de alcance en esta pasada):** `instalador/mandos/RemoteActivity.java` usa el mismo estilo verde. Ver Fase 3.

## 2. Restricciones duras

1. **Solo APIs del framework de Android.** No hay Gradle ni dependencias: nada de AndroidX, Compose, Leanback, RecyclerView, Material Components, DynamicAnimation/SpringAnimation, Glide, etc. Si hace falta algo así, se escribe a mano.
2. **Java 8** (`javac --release 8`). Se permiten lambdas (d8 las desazucara). No se permiten `var`, records, switch expressions ni text blocks.
3. Se puede dividir en varios archivos `.java` del mismo paquete `cl.butake.tv.inicio`. En ese caso hay que actualizar `compilar-inicio.sh` para compilar `"$source"/*.java` en lugar de `"$source/Inicio.java"`. El comodín de d8 ya incluye las clases internas.
4. Se pueden agregar recursos en `res/` (por ejemplo `res/values/styles.xml`) porque `aapt2 compile --dir` ya los toma.
5. No cambiar: nombre de paquete, firma, los intent-filters HOME y LEANBACK_LAUNCHER, `REQUEST_INSTALL_PACKAGES` ni la ruta `/data/misc/butake/status.env`. De los otros scripts de `instalador/`, **solo** se puede tocar `personalizar-sistema.sh` y solo en lo que indica §8.1 (instalar el lanzador como app privilegiada).
6. **"Inspirado en", no copia.** No usar íconos, fuentes (SF Pro), sonidos, nombres ni recursos de Apple. Se replica el lenguaje de diseño (profundidad, foco, vidrio, movimiento), no los recursos.
7. Hardware modesto (GPU integrada de PC, Android-x86). Todo tiene que andar a 60 fps. Nada de blur en vivo por cuadro (ver §6.4).

## 3. Diagnóstico de la UI actual (por qué se ve mal)

| Problema | Dónde |
|---|---|
| Todo es un `Dialog` modal con caja verde y borde menta: Mis apps, Sistema, Fondo, Mandos y Accesos rápidos. Aparecen de golpe, sin transición, y tapan el inicio. | `dialogContent`, `showPanel` |
| Paleta verde petróleo con bordes menta de 1–3 dp. Se ve a plantilla de Material de 2015, no a TV premium. | `styleTile`, `styleAction`, `panel` |
| Jerarquía rota: un título enorme "Butake OS" en medio de la pantalla que no aporta, y un botón "Cambiar fondo" en la esquina con el mismo peso que las acciones principales. | `showHome` |
| El inicio tiene solo 4 tiles fijos con íconos dibujados a mano en un `Canvas`. Las apps instaladas quedan escondidas en un diálogo. | `tile`, `Glyph`, `showApps` |
| "Mis apps" muestra íconos de 42 dp en una grilla dentro de un diálogo. No usa los **banners 16:9** que traen las apps de Android TV. | `showApps` |
| La única animación es una escala de 1.04 en 140 ms. No hay elevación real, brillo, parallax ni transición entre pantallas. | `styleTile` |
| Flechas "›" y "‹" visibles pegadas a los bordes: ruido visual. | `addEdgeHandle` |
| `DPAD_DOWN` en el inicio siempre abre "Mis apps", así que no se puede navegar hacia abajo con normalidad. | `dispatchKeyEvent` |
| La lista de apps no se actualiza al instalar o desinstalar. | `showApps` |
| El tema es `Theme.Material.Light`, lo que puede dar un destello blanco al arrancar. | Manifiesto |
| No hay reloj, ni estado, ni foco recordado al volver de una app. | — |
| **Apps invisibles:** solo se consulta `CATEGORY_LEANBACK_LAUNCHER`, así que una app de teléfono instalada por APK no aparece en ningún lado. Además, el `<queries>` del manifiesto solo declara LEANBACK_LAUNCHER, y desde Android 11 la visibilidad de paquetes también lo bloquea. | `showApps`, manifiesto |
| **No hay multitarea:** Butake quita TVLauncherX de la imagen, así que no queda ninguna pantalla de apps recientes. Para cambiar de app hay que volver al inicio y buscarla de nuevo. | `personalizar-sistema.sh` línea 159 |
| **No hay control de música:** no se ve qué está sonando y, sin una tecla multimedia en el mando, no hay forma de pausar ni de cambiar de canción. | — |
| No se puede ordenar, fijar ni desinstalar apps desde el inicio. | — |

## 4. Dirección de diseño

Referencia mental: la pantalla de inicio de tvOS.

- **Contenido primero, interfaz mínima.** El fondo (Top Shelf) ocupa la parte superior y cambia según la app enfocada. La UI es una fila de tarjetas y casi nada más.
- **El foco es el protagonista.** La tarjeta enfocada se levanta (escala y sombra), recibe un brillo especular y, con mouse o táctil, se inclina con parallax. Las demás se quedan quietas y planas.
- **Vidrio en lugar de cajas.** Menús y paneles son capas translúcidas sobre una versión desenfocada y oscurecida del fondo, sin bordes de color.
- **Movimiento físico.** Todo entra y sale con resorte o curvas de desaceleración. Nada aparece de golpe y nada rebota de más.
- **Neutro y monocromo.** Blanco con distintas opacidades sobre oscuro. Sin verde ni menta. Si hace falta un acento, uno solo y con moderación.

## 5. Sistema visual (tokens)

Crear `Theme.java` con estas constantes y no usar colores ni tamaños sueltos en el resto del código.

### 5.1 Color

| Token | Valor | Uso |
|---|---|---|
| `TEXT_PRIMARY` | `#FFFFFFFF` | Títulos y etiqueta enfocada |
| `TEXT_SECONDARY` | `#B3FFFFFF` (70 %) | Subtítulos y cuerpo |
| `TEXT_TERTIARY` | `#73FFFFFF` (45 %) | Metadatos y créditos |
| `GLASS_FILL` | `#33FFFFFF` sobre fondo desenfocado | Paneles y tarjetas en reposo |
| `GLASS_FILL_FOCUSED` | `#F2FFFFFF` | Fila o botón enfocado dentro de un panel (el texto pasa a `#FF111111`) |
| `SCRIM` | `#99000000` | Oscurecido detrás de paneles |
| `CARD_PLACEHOLDER` | degradado `#2A2D33 → #1A1C20` | Tarjeta de app sin banner |
| `SHADOW` | sombra negra ≈ 50 % | Tarjeta enfocada |

### 5.2 Tipografía

`sans-serif` (Roboto en el sistema). Pesos: `sans-serif-medium` para títulos y etiquetas, `sans-serif` para cuerpo. Tamaños en **sp**:

| Estilo | Tamaño | Peso |
|---|---|---|
| Hero (Top Shelf) | 44 | medium, sombra suave |
| Título de panel | 30 | medium |
| Subtítulo hero | 18 | regular, `TEXT_SECONDARY` |
| Etiqueta de tarjeta enfocada | 15 | medium |
| Fila de panel | 18 | medium |
| Cuerpo | 16 | regular |
| Reloj | 20 | medium |
| Crédito | 11 | regular, `TEXT_TERTIARY` |

### 5.3 Forma, espaciado y área segura

- Margen seguro de TV: **48 dp horizontal y 27 dp vertical** (≈5 % de overscan). Nada interactivo fuera de esa zona.
- Radios: tarjeta **14 dp**, panel **28 dp**, fila o botón dentro de un panel **14 dp**, pastilla **999**.
- Tarjeta de app **16:9**. En una TV de 960 dp de ancho: 5 columnas, **152 × 86 dp**, separación **28 dp**. Calcular a partir del ancho real, no fijar a mano.
- Escala de espaciado: 4, 8, 12, 16, 24, 32, 48.
- **Sin bordes de color.** La profundidad viene de la sombra (`setElevation` / `setTranslationZ` con `ViewOutlineProvider` redondeado) y del brillo.

## 6. Movimiento

Crear `Motion.java` con todas las duraciones, curvas y utilidades.

### 6.1 Curvas

- `EASE_OUT` = `PathInterpolator(0.2f, 0.9f, 0.25f, 1f)`: entradas.
- `EASE_IN_OUT` = `PathInterpolator(0.45f, 0f, 0.2f, 1f)`: cambios de capa.
- `EASE_IN` = `PathInterpolator(0.4f, 0f, 1f, 1f)`: salidas.
- `SPRING`: interpolador de resorte propio, porque no hay DynamicAnimation:
  ```java
  // amortiguamiento ζ≈0.72, sobrepaso ~3 %
  float getInterpolation(float t) {
      double z = 0.72, w = 12.0;               // ω ajustado para que t=1 quede en reposo
      double wd = w * Math.sqrt(1 - z * z);
      return (float) (1 - Math.exp(-z * w * t) * (Math.cos(wd * t) + (z * w / wd) * Math.sin(wd * t)));
  }
  ```

### 6.2 Tabla de animaciones

| Evento | Qué pasa | Duración | Curva |
|---|---|---|---|
| Tarjeta gana foco | escala 1.0 → **1.12**, `translationZ` 0 → 24 dp, la etiqueta aparece debajo (alpha 0→1, y +6→0) | 260 ms | `SPRING` |
| Tarjeta pierde foco | vuelve a 1.0, Z 0, la etiqueta se oculta | 180 ms | `EASE_OUT` |
| Brillo especular al enfocar | franja diagonal blanca al 18 % que cruza la tarjeta una vez | 650 ms, 80 ms de retraso | `EASE_IN_OUT` |
| Parallax (mouse o táctil sobre la tarjeta enfocada) | `rotationX/Y` hasta ±5°, el brillo sigue al puntero y el contenido se desplaza ±4 dp | seguimiento continuo con suavizado (lerp 0.2 por cuadro) | — |
| D-pad contra un borde sin destino | "rebote" horizontal o vertical de 8 dp y vuelta | 220 ms | `SPRING` |
| Cambio de app enfocada → Top Shelf | fundido cruzado del fondo hero + título y subtítulo (sale y −8 dp, entra desde y +8 dp) | 450 ms | `EASE_IN_OUT` |
| Top Shelf en reposo | Ken Burns lento: escala 1.00 → 1.06 y vuelta | 24 s ida y vuelta, lineal | — |
| Bajar a la grilla completa (ver §7.2) | el hero se desvanece y sube −40 dp, aparece el fondo desenfocado, la grilla sube a la zona de foco | 420 ms | `EASE_OUT` |
| Abrir panel (Sistema, Fondo, Mandos) | capa de desenfoque + scrim alpha 0→1, panel escala 0.94→1 con alpha 0→1 | 320 ms | `SPRING` |
| Cerrar panel | inverso | 200 ms | `EASE_IN` |
| Centro de control (lateral) | entra desde la derecha (translationX 100 % → 0) con scrim | 340 ms | `SPRING` |
| Abrir una app | la tarjeta sube a 1.18 y el resto de la UI baja a alpha 0.6, luego `startActivity` con `ActivityOptions.makeScaleUpAnimation` desde el rectángulo de la tarjeta | 160 ms antes del intent | `EASE_OUT` |
| Volver al inicio (`onResume`) | la UI aparece desde escala 1.03 y alpha 0 → 1, con el foco restaurado en la última tarjeta | 300 ms | `EASE_OUT` |
| Reloj (cambio de minuto) | fundido cruzado de dígitos | 250 ms | `EASE_IN_OUT` |
| Fila dentro de un panel gana foco | el relleno pasa de `GLASS_FILL` a `GLASS_FILL_FOCUSED`, escala 1.0→1.03 y el texto se invierte | 200 ms | `SPRING` |
| Abrir el selector de apps | el inicio baja a escala 0.92 y se desenfoca. Las tarjetas grandes entran desde la derecha, escalonadas 30 ms cada una | 380 ms | `SPRING` |
| Cambiar de app en el selector | el carrusel se desplaza y centra la enfocada (escala 1.0; las vecinas quedan en 0.86 y alpha 0.7) | 300 ms | `SPRING` |
| Cerrar una app en el selector (deslizar arriba) | la tarjeta sube −120 % con alpha → 0 y las vecinas cierran el hueco | 280 ms + 240 ms | `EASE_IN`, luego `SPRING` |
| Entrar a una app desde el selector | la tarjeta crece hasta pantalla completa (`makeScaleUpAnimation` desde sus límites) | 220 ms | `EASE_OUT` |
| Cambio de canción (Reproduciendo ahora) | la carátula hace un fundido cruzado con desplazamiento lateral de 12 dp en la dirección del salto | 350 ms | `EASE_IN_OUT` |
| Play/pausa | el ícono se transforma (escala 0.8 → 1 con fundido) y la barra de progreso se detiene o avanza | 180 ms | `SPRING` |
| Pulsar un botón de control | "presión": escala 0.94 y vuelta | 120 ms | `SPRING` |
| Modo edición (mantener OK) | la tarjeta se eleva 1.16 y aparece una aureola blanca suave. El resto queda en alpha 0.5 | 240 ms | `SPRING` |

### 6.3 Reglas de movimiento

- **Movimiento reducido:** si `!ValueAnimator.areAnimatorsEnabled()` (escala de animación en 0), todo pasa a fundidos de ≤120 ms o es instantáneo, sin parallax ni Ken Burns.
- Las animaciones se pueden interrumpir: siempre `animate().cancel()` o seguir desde el valor actual. Nunca saltar al inicio.
- Usar `ViewPropertyAnimator.withLayer()` en animaciones de alpha y escala. No hacer `requestLayout()` durante una animación; animar solo propiedades de render.
- El desplazamiento de la grilla y de las filas es animado (§7.3), nunca un salto.

### 6.4 Vidrio y desenfoque (barato)

No usar `RenderEffect` en vivo sobre capas grandes. Cuando cambia el fondo (al arrancar, al elegir otro fondo o al importar una foto):
1. Reducir el bitmap del fondo a ~1/8 (≈240 px de ancho).
2. Aplicarle 3 pasadas de box blur en Java, en un hilo aparte (`Blur.java`).
3. Guardarlo en memoria. Mostrarlo en un `ImageView` de pantalla completa, `CENTER_CROP` y con filtrado, que hace de **capa de desenfoque** con alpha animable.
Los paneles son `GradientDrawable` con `GLASS_FILL` encima de esa capa. Resultado: aspecto de vidrio a costo casi cero.

## 7. Pantallas

### 7.1 Inicio (reemplaza el inicio actual y el diálogo "Mis apps")

```
┌────────────────────────────────────────────────────────────┐
│ [logo 28dp, 60 % alpha]                           14:32    │  ← barra superior, área segura
│                                                            │
│   TOP SHELF (fondo a pantalla completa, Ken Burns)         │
│                                                            │
│   Google Play                                              │  ← hero 44sp
│   Descubre apps y juegos para tu TV                        │  ← subtítulo 18sp
│                                                            │
│ ┌──────┐ ┌──────┐ ┌──────┐ ┌──────┐ ┌──────┐               │
│ │ PLAY │ │MANDOS│ │ NETF │ │ YTUB │ │  ··· │  ← fila superior (favoritos)
│ └──────┘ └──────┘ └──────┘ └──────┘ └──────┘               │
│   Google Play                                              │  ← etiqueta solo bajo la enfocada
│ ┌──────┐ ┌──────┐ ┌──────┐ ┌──────┐ ┌──────┐               │  ← 2ª fila asomando (40 % alpha)
└────────────────────────────────────────────────────────────┘
      Valle de la Luna · Diego Delso · CC BY-SA 4.0 (abajo a la derecha, 11sp)
```

- **Una sola grilla de apps** de 5 columnas. La **fila superior** son los favoritos: Google Play, Mandos y Ajustes, seguidos de las apps instaladas hasta completar 5. Debajo, el resto de las apps instaladas en orden alfabético. "Sistema" sale de la grilla y pasa al Centro de control (§7.4).
- **Tarjetas con banner:** usar `ActivityInfo.loadBanner(pm)` y si no hay, `ApplicationInfo.loadBanner(pm)`. Si tampoco hay banner, poner una tarjeta `CARD_PLACEHOLDER` con el ícono (`loadIcon`) centrado a 44 dp. Para las 3 entradas propias, dibujar banners con un glifo de línea fina centrado sobre un degradado sobrio (reutilizar y pulir los trazos de `Glyph`, sin cajas de color fuerte).
- La **etiqueta** aparece solo bajo la tarjeta enfocada (como tvOS).
- **Top Shelf:** cuando el foco está en la fila superior, el hero muestra título y subtítulo de la app enfocada:
  - Google Play → "Descubre apps y juegos para tu TV"
  - Mandos → "Usa tu iPhone o Android como mando"
  - Ajustes → "Red, pantalla, cuentas y más"
  - App de terceros → su nombre. El fondo sigue siendo el fondo elegido, no la imagen de la app.
- El **fondo** sigue con los 3 modos actuales: Valle de la Luna (por defecto), Oscuro (antes "Verde oscuro", ahora degradado neutro casi negro `#16181C → #0A0B0D`) y Foto propia. Degradado inferior para contraste: transparente → `#E6000000` en el 45 % inferior.
- **Sin** botón "Cambiar fondo" en la cabecera, **sin** título "Butake OS" gigante y **sin** flechas en los bordes.
- **Reloj** arriba a la derecha (`DateFormat.getTimeFormat`, que respeta 12/24 h), actualizado con `ACTION_TIME_TICK`.
- **Estado vacío:** si no hay apps de terceros, la fila superior queda con los 3 favoritos y debajo aparece una tarjeta de vidrio que dice "Instala apps desde Google Play" y abre Play.

### 7.2 Comportamiento al bajar (grilla completa)

- D-pad abajo desde la fila superior: el foco baja a la fila 2 (**se elimina** la intercepción global de `DPAD_DOWN` que hoy abre "Mis apps").
- Al salir de la fila superior, el Top Shelf se colapsa (§6.2 "Bajar a la grilla"), la capa de desenfoque sube a alpha 1 y la grilla pasa a ocupar la pantalla.
- D-pad arriba hasta la fila superior: se invierte y vuelve el Top Shelf.
- Atrás o Inicio estando en la grilla: vuelve con animación a la fila superior, a la primera tarjeta.

### 7.3 Motor de foco y desplazamiento

- Implementar un `ScrollView` propio (`GridScroller`) que mantenga la **fila enfocada en una línea fija** (≈62 % del alto en el inicio y ≈30 % en la grilla) y desplace con `ValueAnimator` (320 ms, `EASE_OUT`). Sobrescribir `requestChildFocus` / `computeScrollDeltaToGetChildRectOnScreen` para que no haga el salto por defecto.
- La navegación con D-pad entre columnas tiene que ser exacta: al bajar se mantiene la columna, y si la fila de abajo es más corta, se va a la última tarjeta de esa fila. Asignar `nextFocus*` explícitos o resolverlo en `focusSearch`.
- Mantener pulsado (`repeatCount > 0`) mueve el foco más rápido, sin animaciones de brillo ni rebote, para que no se acumulen.
- Recordar la última tarjeta enfocada (paquete + actividad) en `SharedPreferences` y restaurarla en `onResume`.
- `setDefaultFocusHighlightEnabled(false)` en todo lo enfocable. El foco se dibuja solo con el sistema de §6.

### 7.4 Centro de control (reemplaza "Accesos rápidos" y "Ajustes rápidos")

- Panel lateral de vidrio a la derecha, de 360 dp de ancho y alto completo con márgenes de 24 dp, con scrim detrás.
- Se abre con: **tecla Menú** (`KEYCODE_MENU`), el gesto actual desde cualquier borde (deslizar o pasar el mouse ≥350 ms) y la rueda del mouse hacia arriba en el borde. Los dos bordes abren el mismo panel.
- Contenido: reloj grande y fecha arriba, y luego una cuadrícula de 2 columnas de botones cuadrados de vidrio con glifo y texto:
  - Fondo → §7.5
  - Sistema → §7.6
  - Mandos → §7.7
  - Wi-Fi → `Settings.ACTION_WIFI_SETTINGS`
  - Bluetooth → `Settings.ACTION_BLUETOOTH_SETTINGS`
  - Ajustes → `Settings.ACTION_SETTINGS`
  - Instalar APK → `chooseApk()`
- Atrás o D-pad hacia la derecha desde la columna derecha cierran el panel.

### 7.5 Panel Fondo

- Panel centrado de 720 dp con el título "Fondo" y **3 miniaturas 16:9** en fila (Valle de la Luna, Oscuro y Foto propia, que muestra un "+" si no hay foto). La elegida lleva una marca ✓ en pastilla blanca.
- Al enfocar una miniatura, el fondo real hace una **vista previa** en vivo con fundido de 300 ms. Atrás descarta la vista previa y vuelve al fondo anterior. OK la aplica.
- Al importar una foto se muestra un indicador en la miniatura (un spinner simple dibujado a mano o un pulso de alpha) en lugar del `Toast` "Guardando la foto…".
- Después de aplicar, se recalcula el desenfoque (§6.4).

### 7.6 Panel Sistema

- Panel centrado de 640 dp con el logo Butake (48 dp), "Butake OS" y la versión.
- Lista de "ajustes" en filas de vidrio con etiqueta a la izquierda y valor a la derecha (`TEXT_SECONDARY`):
  - Versión
  - Ranura en ejecución
  - Ranura activa
  - Pendiente (solo si existe)
  - ID de Google (GSF)
- Acciones: "Instalar APK desde almacenamiento o USB" y "Ajustes de Android TV".
- Pie con el crédito completo de la fotografía y la licencia.
- La lógica de `readStatus()` no cambia.

### 7.7 Panel Mandos

- Panel centrado de 680 dp con dos tarjetas lado a lado (iPhone y Android). Cada una con un glifo arriba, el título y el texto actual.
- Abajo, el botón "Configurar mando" si existe `cl.butake.remote`. Si no existe, el mensaje actual en `TEXT_SECONDARY`.
- Los textos se conservan tal cual.

### 7.8 Avisos

Reemplazar los `Toast` por un **aviso de vidrio** propio: una pastilla arriba al centro que entra desde y −20 dp con `SPRING`, dura 2,5 s y sale con fundido. Mismos mensajes que hoy.

### 7.9 Todas las apps visibles

- Consultar **dos** categorías: `CATEGORY_LEANBACK_LAUNCHER` y `CATEGORY_LAUNCHER`. Deduplicar por paquete y preferir siempre la actividad leanback cuando la app tiene las dos.
- Agregar al `<queries>` del manifiesto un `<intent>` con `MAIN` + `LAUNCHER`, y conservar el de LEANBACK. Sin eso, Android 11+ esconde las apps de teléfono.
- Excluir el propio lanzador y las entradas sin `exported` o desactivadas.
- La grilla muestra primero las apps de TV y después una sección **"Apps de teléfono"** con su título (18 sp, `TEXT_SECONDARY`) sobre la fila. Son tarjetas `CARD_PLACEHOLDER` con el ícono de la app grande (56 dp) y un fondo hecho con el color dominante del ícono (calcularlo una vez con un `Bitmap` de 8×8 promediado, oscurecido al 35 %), para que no se vean como cuadros vacíos.
- Las apps de teléfono se abren con `getLaunchIntentForPackage` y `FLAG_ACTIVITY_NEW_TASK`. Si alguna necesita pantalla táctil, Android lo resuelve; el lanzador no la filtra.
- Contador y búsqueda: si hay más de 20 apps, la primera tarjeta de la grilla completa es "Buscar" y abre un panel con un `EditText` (teclado del sistema) que filtra en vivo por nombre.

### 7.10 Selector de apps (entrar y salir entre apps)

**Cómo se abre:**
- **Doble pulsación de Inicio** (dos Home en ≤ 400 ms). Es la misma convención que el botón TV en Apple TV y funciona con el mando del teléfono. Implementación: el primer Home trae el lanzador (`onNewIntent` / `onResume`) y guarda la marca de tiempo. Si llega un segundo `onNewIntent` con `ACTION_MAIN` + `CATEGORY_HOME` dentro de la ventana, se abre el selector. Para que el primer Home no dibuje el inicio a medias, el inicio aparece con su animación normal y el selector se superpone encima.
- `KEYCODE_APP_SWITCH`, si el mando la tiene.
- El botón "Apps abiertas" del Centro de control.
- Mouse o táctil: deslizar hacia arriba desde el borde inferior y mantener (≥ 250 ms).

**Cómo se ve:** un carrusel horizontal de tarjetas grandes 16:9 (≈ 46 % del ancho de pantalla) centrado sobre el inicio desenfocado. Arriba de cada tarjeta, el ícono y el nombre de la app. La primera tarjeta es siempre **Inicio**, y le sigue la app abierta más reciente, que recibe el foco (así, doble Home + OK vuelve a la app anterior, como en tvOS).
- Contenido de la tarjeta: Android no le da a una app normal capturas de otras tareas. Usar el **banner** de la app escalado con un desenfoque suave y el ícono encima. Si la app está reproduciendo audio (§7.11), mostrar un indicador de ecualizador animado de 3 barras en la esquina.

**Controles:**
- Izquierda y derecha: cambian de app.
- OK: entra a la app.
- **Arriba: cierra la app** (animación de §6.2).
- Atrás o Inicio: cierra el selector y deja el inicio.
- Abajo: muestra una fila de acciones bajo la tarjeta ("Información de la app", que abre `ACTION_APPLICATION_DETAILS_SETTINGS`, y "Cerrar").

**De dónde salen las apps** (`Tasks.java`), en orden de preferencia:
1. `ActivityManager.getRecentTasks(20, RECENT_IGNORE_UNAVAILABLE)` con el permiso `REAL_GET_TASKS` (requiere app privilegiada, §8.1). Da tareas reales con `taskId`.
2. Si no hay ese permiso: `UsageStatsManager.queryEvents` de las últimas 12 h (eventos `ACTIVITY_RESUMED`) para ordenar por uso reciente, con `PACKAGE_USAGE_STATS`.
3. Si no hay ninguno de los dos: lista de las últimas apps abiertas **desde el lanzador**, guardada en `SharedPreferences` (máximo 12). Mostrar una vez el aviso "Para ver todas las apps abiertas, activa el acceso de uso en Ajustes", que lleva a `Settings.ACTION_USAGE_ACCESS_SETTINGS`.

**Volver a una app:** con `taskId`, usar `ActivityManager.moveTaskToFront(taskId, 0)` (permiso normal `REORDER_TASKS`). Si no hay `taskId`, relanzar con el intent de inicio de la app, que reanuda la tarea existente.

**Cerrar una app:** con app privilegiada y `REMOVE_TASKS` no hay API pública, así que no se usa. Hacer lo siguiente: sacarla de la lista del selector, guardarla como "cerrada" y llamar a `ActivityManager.killBackgroundProcesses(pkg)` (permiso normal `KILL_BACKGROUND_PROCESSES`; funciona porque la app ya no está en primer plano). Si sigue reproduciendo audio, primero mandarle pausa por su `MediaController` (§7.11).

### 7.11 Reproduciendo ahora (música y video)

**Fuente de datos** (`Media.java`): `MediaSessionManager.getActiveSessions(component)`, más un `OnActiveSessionsChangedListener` y un `MediaController.Callback` por sesión para metadatos y estado. Elegir como "sesión actual" la que está en `STATE_PLAYING`, o si no, la última que lo estuvo.
- Con app privilegiada: permiso `MEDIA_CONTENT_CONTROL` y `component = null`.
- Si no: un `NotificationListenerService` propio (`MediaListener.java`, sin lógica, solo para habilitar el acceso) y `component = new ComponentName(this, MediaListener.class)`. Si no está habilitado, el módulo muestra "Activa el acceso a notificaciones para controlar la música", que abre `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`.

**Dónde aparece:**
1. **Top Shelf:** cuando hay algo sonando y el foco está en la fila superior, el hero pasa a "Reproduciendo ahora". A la izquierda, la carátula (`METADATA_KEY_ART` / `ALBUM_ART` / `DISPLAY_ICON`) de 180 dp con esquinas de 14 dp y sombra. Al lado: título (32 sp), artista y álbum (`TEXT_SECONDARY`), barra de progreso fina (alto de 4 dp, `TEXT_PRIMARY` sobre `#33FFFFFF`, interpolada con `PlaybackState.getPosition()` + tiempo transcurrido × velocidad, actualizada cada 500 ms solo mientras se ve), y los botones **⏮ ⏯ ⏭** como pastillas de vidrio enfocables. La carátula desenfocada pasa a ser el fondo del Top Shelf con fundido cruzado.
   - Navegación: desde la fila de apps, D-pad arriba entra a los controles. Abajo vuelve a las apps.
   - La tarjeta de la app que suena muestra el ecualizador animado.
2. **Centro de control:** un módulo "Reproduciendo" arriba de la cuadrícula, con carátula de 64 dp, título, artista y los tres botones. Al pulsar la carátula se abre la app (`MediaController.getSessionActivity()` o el intent de inicio del paquete).
3. **Teclas multimedia en el inicio:** si el lanzador recibe `KEYCODE_MEDIA_PLAY_PAUSE`, `MEDIA_NEXT`, `MEDIA_PREVIOUS`, `MEDIA_FAST_FORWARD` o `MEDIA_REWIND`, reenviarlas a la sesión actual con `getTransportControls()` y mostrar un aviso de vidrio con carátula y título durante 2 s.
- Adelantar y retroceder: mantener pulsado ⏭ o ⏮ hace `fastForward()` / `rewind()` y, al soltar, `play()`.
- Sin sesión activa, el módulo no aparece. No se muestra un reproductor vacío.

**Flujo típico (tiene que sentirse inmediato):** escuchar Spotify → Home → el inicio abre con "Reproduciendo ahora" y el foco en ⏭ → OK cambia la canción → doble Home → vuelve a la app anterior.

### 7.12 Editar el inicio

- **Mantener OK** (≥ 600 ms) sobre una tarjeta abre el modo edición (§6.2), con un menú de vidrio bajo la tarjeta:
  - **Mover:** las flechas mueven la tarjeta, y las vecinas se reacomodan animando su posición (`translationX/Y` y luego commit, 220 ms con `SPRING`). OK confirma y Atrás cancela.
  - **Agregar a favoritos / Quitar de favoritos:** la fila superior tiene máximo 5 entradas.
  - **Información de la app.**
  - **Desinstalar:** `Intent.ACTION_DELETE` con `package:` (permiso normal `REQUEST_DELETE_PACKAGES`). Las entradas propias (Play, Mandos, Ajustes) no tienen esta opción.
- Guardar el orden en `SharedPreferences` (`order` = lista de `paquete/actividad`). Las apps nuevas van al final y las desinstaladas se limpian solas.
- En mouse o táctil, el clic derecho o la pulsación larga abren el mismo menú.

### 7.13 Botón Inicio

- Home **desde una app** muestra el inicio con su animación de entrada y el foco en la última tarjeta (o en ⏯ si hay música sonando).
- Home **estando en el inicio** cierra los paneles abiertos. Si no hay ninguno, vuelve a la fila superior y a la primera tarjeta. Si es la segunda pulsación rápida, abre el selector (§7.10).
- `onNewIntent` maneja todo esto. Nunca recrear la Activity: `launchMode="singleTask"` en el manifiesto.

## 8. Arquitectura propuesta

```
instalador/inicio/
  Inicio.java          Activity: ciclo de vida, intents, onActivityResult, receivers, teclas y gestos
  Theme.java           tokens (§5), dp(), fuentes y fábricas de texto
  Motion.java          curvas, SPRING, duraciones y helpers (enter, exit, bump) con movimiento reducido
  AppCard.java         View de tarjeta: banner o ícono, sombra, brillo especular, parallax y etiqueta
  HomeView.java        raíz: capas fondo, desenfoque, scrim, Top Shelf, grilla y overlays
  GridScroller.java    scroll con línea de foco fija (§7.3)
  Overlay.java         host de paneles: pila, Atrás, trampa de foco, animaciones de entrada y salida
  Panels.java          constructores de Fondo, Sistema, Mandos y Centro de control
  Apps.java            carga asíncrona de apps, caché de íconos y banners, favoritos
  Blur.java            desenfoque del fondo (§6.4)
  Toaster.java         aviso de vidrio (§7.8)
  Tasks.java           apps abiertas: recientes, volver y cerrar (§7.10)
  Switcher.java        vista del selector de apps (§7.10)
  Media.java           sesiones multimedia y estado actual (§7.11)
  NowPlaying.java      vistas de Reproduciendo ahora: hero y módulo del Centro de control (§7.11)
  MediaListener.java   NotificationListenerService vacío, solo de respaldo (§7.11)
  Equalizer.java       indicador animado de 3 barras
  res/values/styles.xml  tema oscuro sin vista previa blanca
```

- **Paneles como capas dentro de la misma ventana**, no `Dialog`, para controlar las animaciones y que el desenfoque cubra todo. `Overlay` gestiona una pila. Atrás (`onBackPressed` / `OnBackInvokedCallback`) cierra el de arriba. El foco queda atrapado en el panel abierto y vuelve a la vista que lo abrió al cerrarlo.
- **Apps:** cargar `queryIntentActivities(LEANBACK_LAUNCHER)` en un hilo aparte y publicar en el hilo de UI. Registrar en runtime un `BroadcastReceiver` para `PACKAGE_ADDED`, `PACKAGE_REMOVED` y `PACKAGE_CHANGED` (con `addDataScheme("package")`) y refrescar la grilla con animación (las tarjetas nuevas entran con fundido y escala 0.9→1).
- **Tema:** en el manifiesto, `android:theme="@style/Inicio"`, con un estilo que herede de `@android:style/Theme.Material.NoActionBar.Fullscreen` y tenga `windowBackground` `#0A0B0D`, sin barra de estado y `windowDisablePreview`/`windowNoTitle`. Mantener la lógica de modo inmersivo actual.
- Subir la versión a `versionCode 5` y `versionName 2.0`.
- Permisos nuevos en el manifiesto:
  - Normales: `REORDER_TASKS`, `KILL_BACKGROUND_PROCESSES`, `REQUEST_DELETE_PACKAGES`.
  - Privilegiados (§8.1): `REAL_GET_TASKS`, `PACKAGE_USAGE_STATS`, `MEDIA_CONTENT_CONTROL`.
  - El servicio `MediaListener`, con `BIND_NOTIFICATION_LISTENER_SERVICE` y su intent-filter.
- Todo lo que dependa de un permiso privilegiado se consulta en tiempo de ejecución (`checkSelfPermission`) y tiene un camino de respaldo. El APK tiene que funcionar igual instalado como app normal por `adb install`.

### 8.1 Integración con la imagen del sistema (`personalizar-sistema.sh`)

Hoy el lanzador va en `/system/product/app/ButakeInicio/`. Para el selector completo y el control de música sin pasos manuales, tiene que ser **app privilegiada**:

1. Cambiar el destino a `/system/product/priv-app/ButakeInicio/ButakeInicio.apk` (en `add_file` y en la verificación con `debugfs dump` + `cmp` del paso [3/5]). Agregar la ruta vieja a `rm_paths` para que no queden dos copias al actualizar una imagen existente.
2. Escribir **fuera** del bloque `if INCLUDE_GAPPS` (el XML actual de Butake solo se genera con GApps) un archivo `/system/product/etc/permissions/privapp-permissions-butake-inicio.xml`:
   ```xml
   <permissions>
       <privapp-permissions package="cl.butake.tv.inicio">
           <permission name="android.permission.REAL_GET_TASKS"/>
           <permission name="android.permission.PACKAGE_USAGE_STATS"/>
           <permission name="android.permission.MEDIA_CONTENT_CONTROL"/>
       </privapp-permissions>
   </permissions>
   ```
3. **Cuidado:** con `ro.control_privapp_permissions=enforce`, si el APK pide un permiso privilegiado que no está en este XML, **el sistema no arranca**. La lista del XML y la del manifiesto tienen que coincidir exactamente. Agregar al script una verificación que lo compare (`aapt2 dump permissions` del APK frente al XML) y que falle la compilación si no coinciden.
4. No conceder `WRITE_SECURE_SETTINGS` ni activar servicios de accesibilidad: no hacen falta para este diseño.

Codex **no** genera ni prueba la ISO. Deja el script modificado y explica en su entrega qué cambió.

## 9. Lo que se conserva

- Intents: Play Store (leanback y luego normal), Mandos (`cl.butake.remote`), Ajustes, selector de APK (`PICK_APK` con su validación de MIME), selector de foto (`PICK_BACKGROUND`), importación de foto con `ImageDecoder` y `AtomicFile`.
- Preferencias: `SharedPreferences "appearance"` con la clave `background` y los valores `atacama`, `dark` y `photo`. El valor `dark` se mantiene por compatibilidad aunque ahora se muestre como "Oscuro".
- Gestos: deslizar desde los bordes, deslizar hacia abajo, rueda del mouse y hover en los bordes. Se reasignan así: los bordes abren el Centro de control, y deslizar hacia arriba o la rueda hacia abajo bajan a la grilla.
- Accesibilidad: `contentDescription` en cada tarjeta y botón, orden de foco lógico y TalkBack funcional. Las etiquetas ocultas siguen disponibles para el lector de pantalla.
- Atribución CC BY-SA visible cuando el fondo es Valle de la Luna.

## 10. Fases

1. **Base:** dividir el archivo, `Theme`, `Motion`, tema oscuro, actualizar `compilar-inicio.sh`, `Overlay` sustituyendo los `Dialog` (mismo contenido, nuevo estilo y animación). Compila y funciona igual que antes.
2. **Inicio:** `AppCard`, grilla única con banners, Top Shelf, `GridScroller`, foco, brillo, parallax, transición a la grilla, reloj, receiver de paquetes y restauración del foco.
3. **Paneles:** Centro de control, Fondo con vista previa, Sistema, Mandos y avisos.
4. **Apps y multitarea:** apps de teléfono visibles (§7.9), botón Inicio y `singleTask` (§7.13), selector de apps con sus tres fuentes de respaldo (§7.10), edición del inicio (§7.12).
5. **Música:** `Media`, Reproduciendo ahora en el Top Shelf y en el Centro de control, teclas multimedia y ecualizador (§7.11).
6. **Sistema:** app privilegiada en `personalizar-sistema.sh` con su verificación (§8.1).
7. **Pulido:** rebote en bordes, Ken Burns, animación de abrir app y de volver, movimiento reducido, revisión de cada transición de §6.2 en la TV.
8. *(Opcional, otra tarea)* Aplicar los mismos tokens a `instalador/mandos/RemoteActivity.java` para que la app Mandos combine.

Hacer un commit lógico por fase si hay repositorio. Si no hay, entregar por fase y compilar en cada una.

## 11. Criterios de aceptación

- [ ] `instalador/compilar-inicio.sh` compila sin advertencias nuevas y `apksigner verify` pasa.
- [ ] No hay ningún `Dialog` ni `Toast` en el código del lanzador.
- [ ] Todo se puede hacer **solo con D-pad + OK + Atrás + Menú**: abrir cada app, cada panel, cambiar el fondo, instalar un APK y volver.
- [ ] Atrás cierra los paneles en orden y nunca saca del lanzador (es HOME).
- [ ] El foco nunca se pierde ni queda invisible. Al volver de una app, está en la misma tarjeta.
- [ ] Animaciones fluidas: `adb shell dumpsys gfxinfo cl.butake.tv.inicio` muestra < 5 % de cuadros con jank al recorrer la grilla con D-pad sostenido.
- [ ] Con la escala de animación del sistema en 0, nada se rompe y no hay parallax ni Ken Burns.
- [ ] Instalar o desinstalar una app actualiza la grilla sin reiniciar el lanzador.
- [ ] Los 3 modos de fondo funcionan, persisten y el desenfoque se recalcula. Una foto inválida muestra el aviso de error.
- [ ] No hay destello blanco al arrancar ni al volver.
- [ ] Sin Play Store instalado, sin app Mandos o sin `status.env`, la UI muestra los mensajes actuales con el estilo nuevo y no falla.
- [ ] La atribución de la foto es visible en el inicio (modo Valle de la Luna) y en el panel Sistema.
- [ ] Mouse y táctil siguen funcionando: clic, gestos de borde, rueda y parallax con hover.
- [ ] Una app de teléfono instalada por APK (sin banner de TV) aparece en "Apps de teléfono" y se abre.
- [ ] Abrir app A → Home → abrir app B → doble Home → la tarjeta enfocada es B. Izquierda o derecha → A → OK vuelve a A **en el mismo estado** (no se reinicia).
- [ ] En el selector, Arriba cierra la app y desaparece de la lista. Si estaba sonando, la música se detiene.
- [ ] Sin permisos privilegiados (APK instalado con `adb install`), el selector funciona con el respaldo y muestra el aviso de acceso de uso una sola vez.
- [ ] Con música sonando (Spotify, YouTube Music u otro reproductor con MediaSession): Home muestra Reproduciendo ahora con carátula, título y progreso. ⏮ ⏯ ⏭ funcionan y la carátula cambia con su animación.
- [ ] El módulo de música del Centro de control funciona igual.
- [ ] Las teclas multimedia en el inicio controlan la sesión activa.
- [ ] Mantener OK permite mover, fijar y desinstalar apps, y el orden persiste tras reiniciar.
- [ ] Home dentro del inicio cierra paneles y vuelve arriba. La Activity nunca se recrea (verificar que `onCreate` se llama una sola vez).
- [ ] La lista de permisos privilegiados del manifiesto coincide con el XML y `personalizar-sistema.sh` lo verifica.

## 12. Cómo probar

- Compilar: `bash instalador/compilar-inicio.sh`.
- Instalar en la TV: lo hace el usuario con `instalador/butake-tv` (ver `instalador/conectar-tv.md`). **No intentes vincular ni instalar en la TV**: entrega el APK compilado y una lista de qué revisar.
- Si hay un emulador de Android TV x86_64 (API 34 o superior) disponible: `adb install -r .build/inicio/ButakeInicio.apk`, configurarlo como HOME y recorrer la lista de §11.
