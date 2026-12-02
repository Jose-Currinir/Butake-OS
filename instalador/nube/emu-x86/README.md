# vendor/google/emu-x86 (Butake OS)

Se copia a `vendor/google/emu-x86` del árbol los-tv-x86 (LineageOS 23.2, Android 16 TV) y se activa con
`USE_LIBNDK_TRANSLATION_NB=true`. Las bibliotecas ARM64 invitadas se compilan desde
`frameworks/libs/native_bridge_support`, salvo `libm`: la compilada pide `libndk_translation_proxy_libm.so`, que
Google no trae, así que se usa la `libm` invitada de Google. De Google vienen además el traductor
(`libndk_translation*.so`, `libberberis_exec_region.so`), el lanzador binfmt, su `.rc`, la configuración binfmt y
`ld.config.arm64.txt`. El juego invitado completo de Google no sirve: se cae con SIGSEGV en el código traducido.
Todo está tomado de la imagen oficial Android TV API 36 (`x86_64-36_r04.zip`). El paquete con esos archivos es
`.build/nube/google-traductor-arm64-api36.tar.gz` (SHA-256 99de1ae0…e6134bf).
