# Traductor ARM: región de ejecución de Berberis

`libberberis_exec_region.so` (64 bits) proviene de la imagen oficial de Google
**system-images;android-36;android-tv;x86_64**, revisión 4 (`x86_64-36_r04.zip`, SHA-1
76ce3bce72a6834949ec880de38c3890f9b5fa11, descargada de dl.google.com el 2026-11-30).

El resto del traductor (libndk_translation.so 16.0.0, bibliotecas ARM64, linker64) ya era idéntico al de
Google. Esta pieza venía de Waydroid y no calzaba: toda app ARM se caía al iniciar (SIGSEGV en
/memfd:exec, dirección 0x2fa1). Se reemplaza en /system/lib64.
