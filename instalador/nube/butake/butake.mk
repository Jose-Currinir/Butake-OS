# Butake OS: producto sobre los-tv-x86 (LineageOS 23.2, Android 16 TV). Lo incluye device.mk (ver compilar.sh).
B := vendor/butake

# ADB por red de fábrica, solo con la llave del Mac de desarrollo (ro.adb.secure=1)
PRODUCT_ADB_KEYS := $(B)/adb_keys
PRODUCT_PACKAGES += adb_keys
PRODUCT_SYSTEM_PROPERTIES += ro.adb.secure=1

# Apps de Butake y Google TV (prefirmadas, ver Android.bp). Provision marca el equipo como configurado
# en el primer arranque, sin asistente.
PRODUCT_PACKAGES += \
    ButakeInicio ButakeRemote Provision \
    PrebuiltGmsCorePano GoogleServicesFramework Tubesky ConfigUpdater \
    AtvRemoteService AndroidMediaShell GoogleTTS LatinIMEGoogleTvPrebuilt GoogleExtShared

PRODUCT_COPY_FILES += \
    $(B)/sistema/etc/init/init.butake-adb.rc:$(TARGET_COPY_OUT_SYSTEM)/etc/init/init.butake-adb.rc \
    $(B)/sistema/bin/butake-red-temprana:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-red-temprana \
    $(B)/sistema/bin/butake-dhcp:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-dhcp \
    $(B)/sistema/bin/butake-busybox:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-busybox \
    $(B)/sistema/bin/butake-registro:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-registro \
    $(B)/sistema/bin/butake-configurado:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-configurado \
    $(B)/butake-pantalla.sh:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-pantalla \
    $(B)/init.butake-pantalla.rc:$(TARGET_COPY_OUT_SYSTEM)/etc/init/init.butake-pantalla.rc \
    $(B)/butake-remote:$(TARGET_COPY_OUT_SYSTEM)/bin/butake-remote \
    $(B)/init.butake-remote.rc:$(TARGET_COPY_OUT_SYSTEM)/etc/init/init.butake-remote.rc \
    $(B)/privapp-permissions-butake.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/permissions/privapp-permissions-butake.xml \
    $(foreach f,privapp-permissions-atv-product.xml privapp-permissions-google-p.xml split-permissions-google.xml,$(B)/google/product/etc/permissions/$(f):$(TARGET_COPY_OUT_PRODUCT)/etc/permissions/$(f)) \
    $(foreach f,$(notdir $(wildcard $(B)/google/product/etc/sysconfig/*.xml)),$(B)/google/product/etc/sysconfig/$(f):$(TARGET_COPY_OUT_PRODUCT)/etc/sysconfig/$(f)) \
    $(foreach f,$(notdir $(wildcard $(B)/google/product/etc/default-permissions/*.xml)),$(B)/google/product/etc/default-permissions/$(f):$(TARGET_COPY_OUT_PRODUCT)/etc/default-permissions/$(f)) \
    $(B)/google/system_ext/etc/permissions/privapp-permissions-google-se.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-google-se.xml \
    $(B)/google/system/etc/permissions/privapp-permissions-google.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/permissions/privapp-permissions-google.xml

# Hora de fábrica: Santiago. El idioma (es-CL) se fija con PRODUCT_LOCALES al final del producto (compilar.sh).
# thermald corre sin su configuración (vendor/etc/thermal-daemon no existe): se copia la de su proyecto, como en
# LineageOS-TV-x86. Ayuda a que el i5 de portátil no baje de rendimiento a tirones.
PRODUCT_COPY_FILES += \
    $(foreach f,thermal-conf.xml thermal-cpu-cdev-order.xml,$(if $(wildcard external/thermal_daemon/data/$(f)),external/thermal_daemon/data/$(f):$(TARGET_COPY_OUT_VENDOR)/etc/thermal-daemon/$(f)))

# Traductor ARM: apps que lanzan procesos ARM con app_process fuera de Zygote (el parche ya está en art de los-tv-x86)
PRODUCT_SYSTEM_PROPERTIES += persist.native.bridge.outside_of_zygote=true
# Sin RescueParty, como las GSI de AOSP: tras un bloqueo desactivaba apps del sistema (Bluetooth) y dejaba a
# system_server en bucle. (firmar.sh también lo agrega al build.prop.)
PRODUCT_SYSTEM_PROPERTIES += persist.sys.disable_rescue=true

PRODUCT_PRODUCT_PROPERTIES += \
    persist.sys.timezone=America/Santiago \
    ro.butake.version=16.0-butake-2026.12
