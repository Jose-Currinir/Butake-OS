# Butake OS: archivos del traductor tomados de la imagen oficial Android TV API 36 de Google
# (x86_64-36_r04.zip). Lista y sumas en proprietary/SHA256SUMS.
LOCAL_NB := vendor/google/emu-x86/proprietary

# Bibliotecas ARM64 invitadas: se compilan desde frameworks/libs/native_bridge_support, salvo libm.
# La libm compilada desvía las funciones matemáticas (expf, etc.) a libndk_translation_proxy_libm.so, que el
# traductor de Google API 36 no trae: sus 20 puentes cubren todas las demás bibliotecas modificadas. Se usa la libm
# invitada de Google, que hace esos cálculos sin puente. (El juego invitado completo de Google se cae con SIGSEGV
# dentro del código traducido en este sistema, por eso no se usa entero.)
include frameworks/libs/native_bridge_support/native_bridge_support.mk
# libnative_bridge_guest_libc vive en su propio soong_namespace: solo se compila si el producto lo importa.
PRODUCT_SOONG_NAMESPACES += frameworks/libs/native_bridge_support/android_api/libc
PRODUCT_PACKAGES += $(filter-out libnative_bridge_guest_libm.native_bridge,$(NATIVE_BRIDGE_PRODUCT_PACKAGES))
PRODUCT_COPY_FILES += $(LOCAL_NB)/system/lib64/arm64/libm.so:$(TARGET_COPY_OUT_SYSTEM)/lib64/arm64/libm.so

PRODUCT_COPY_FILES += \
    $(foreach f,$(notdir $(wildcard $(LOCAL_NB)/system/lib64/*.so)),$(LOCAL_NB)/system/lib64/$(f):$(TARGET_COPY_OUT_SYSTEM)/lib64/$(f)) \
    $(LOCAL_NB)/system/bin/ndk_translation_program_runner_binfmt_misc_arm64:$(TARGET_COPY_OUT_SYSTEM)/bin/ndk_translation_program_runner_binfmt_misc_arm64 \
    $(LOCAL_NB)/system/etc/init/ndk_translation.rc:$(TARGET_COPY_OUT_SYSTEM)/etc/init/ndk_translation.rc \
    $(LOCAL_NB)/system/etc/binfmt_misc/arm64_exe:$(TARGET_COPY_OUT_SYSTEM)/etc/binfmt_misc/arm64_exe \
    $(LOCAL_NB)/system/etc/binfmt_misc/arm64_dyn:$(TARGET_COPY_OUT_SYSTEM)/etc/binfmt_misc/arm64_dyn \
    $(LOCAL_NB)/system/etc/ld.config.arm64.txt:$(TARGET_COPY_OUT_SYSTEM)/etc/ld.config.arm64.txt

PRODUCT_SYSTEM_PROPERTIES += \
    ro.dalvik.vm.native.bridge=libndk_translation.so \
    ro.dalvik.vm.isa.arm64=x86_64 \
    ro.enable.native.bridge.exec=1
