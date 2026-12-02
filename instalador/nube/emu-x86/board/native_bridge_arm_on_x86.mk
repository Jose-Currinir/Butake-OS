# Butake OS: traductor ARM64 de Google (Berberis/libndk_translation) en x86_64.
# Igual que las imágenes oficiales de Google: las bibliotecas ARM64 "invitadas" se compilan
# desde este mismo código (frameworks/libs/native_bridge_support) y solo el traductor es binario.
WITH_NATIVE_BRIDGE := true
TARGET_NATIVE_BRIDGE_ARCH := arm64
TARGET_NATIVE_BRIDGE_ARCH_VARIANT := armv8-a
TARGET_NATIVE_BRIDGE_CPU_VARIANT := generic
TARGET_NATIVE_BRIDGE_ABI := arm64-v8a
NATIVE_BRIDGE_ABI_LIST_64_BIT := arm64-v8a
# Sin ARM de 32 bits: la imagen de Google tampoco lo trae
NATIVE_BRIDGE_ABI_LIST_32_BIT :=
# El traductor es un .so de Google copiado tal cual
BUILD_BROKEN_ELF_PREBUILT_PRODUCT_COPY_FILES := true
