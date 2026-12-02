#!/bin/bash
# Pipeline reproducible para construir la imagen de sistema de Butake TV 16 (bare-metal x86_64):
# - Base: .build/system.efs (Android 16 / LineageOS 23.2 lineage_nuc10_tv + ButakeRemote + Bluetooth apex)
# - Branding & OTA A/B: bootanimation.zip, ButakeInicio.apk, butake-ota + init.butake-ota.rc
# - Puente ARM (Berberis 16.0.0 / libndk_translation) desde .build/waydroid-audit/system.img
# - Google Play, GMS y GSF de la imagen oficial Android TV API 36 x86_64
# - Widevine L3 AIDL desde vendor.img (20260403)
set -euo pipefail
cd /workspace

BASE_EFS=${BUTAKE_BASE_EFS:-.build/system.efs}
WAYDROID_SYS=${BUTAKE_WAYDROID_SYS:-.build/waydroid-audit/system.img}
WAYDROID_VENDOR=${BUTAKE_WAYDROID_VENDOR:-.build/waydroid-audit/vendor.img}
GOOGLE_ATV=${BUTAKE_GOOGLE_ATV:-.build/google-atv36-x86_64}
OUT_EFS=${BUTAKE_SYSTEM_OUT:-.build/butake-gapps.efs}
VERSION_NAME=${BUTAKE_VERSION:-16.0-butake-2026.11}
VERSION_CODE=${BUTAKE_VERSION_CODE:-20261129}
OTA_URL=${BUTAKE_OTA_URL:-}
INCLUDE_GAPPS=${BUTAKE_INCLUDE_GAPPS:-1}
INCLUDE_ARM=${BUTAKE_INCLUDE_ARM:-1}
INCLUDE_WIDEVINE=${BUTAKE_INCLUDE_WIDEVINE:-1}

test -s "$BASE_EFS"
test -s .build/theme/bootanimation.zip
test -s .build/inicio/ButakeInicio.apk
AAPT2=${BUTAKE_AAPT2:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}/build-tools/36.0.0/aapt2}
AAPT2=${AAPT2:-aapt2}
if ! command -v "$AAPT2" >/dev/null; then
    echo "Se necesita aapt2 para verificar los permisos de Butake Inicio (BUTAKE_AAPT2)." >&2
    exit 1
fi

test -s instalador/ota/butake-ota
test -s instalador/ota/init.butake-ota.rc

if [[ $INCLUDE_GAPPS == 1 || $INCLUDE_ARM == 1 ]]; then
    test -s "$WAYDROID_SYS"
fi
if [[ $INCLUDE_WIDEVINE == 1 ]]; then
    test -s "$WAYDROID_VENDOR"
fi
if [[ $INCLUDE_GAPPS == 1 && ! -s "$GOOGLE_ATV/PrebuiltGmsCorePano.apk" ]]; then
    echo "Faltan los paquetes oficiales Android TV API 36 x86_64 en $GOOGLE_ATV" >&2
    exit 1
fi

work=$(mktemp -d /tmp/butake-system.XXXXXX)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/source" "$work/stage"
"$AAPT2" dump permissions .build/inicio/ButakeInicio.apk > "$work/inicio-permissions.txt"

echo "[1/5] Extrayendo base $BASE_EFS..."
fsck.erofs --extract="$work/source" "$BASE_EFS" >/dev/null
image="$work/source/system.img"
if command -v fallocate >/dev/null; then
    fallocate --dig-holes "$image" || true
fi

cat >"$work/ctx_system" <<<'u:object_r:system_file:s0'
truncate -s -1 "$work/ctx_system" && printf '\0' >>"$work/ctx_system"
cat >"$work/ctx_vendor" <<<'u:object_r:vendor_file:s0'
truncate -s -1 "$work/ctx_vendor" && printf '\0' >>"$work/ctx_vendor"
cat >"$work/ctx_vcfg" <<<'u:object_r:vendor_configs_file:s0'
truncate -s -1 "$work/ctx_vcfg" && printf '\0' >>"$work/ctx_vcfg"
cat >"$work/ctx_drm" <<<'u:object_r:hal_drm_clearkey_aidl_exec:s0'
truncate -s -1 "$work/ctx_drm" && printf '\0' >>"$work/ctx_drm"

echo "[2/5] Preparando archivos (Butake, OTA, ARM, GApps TV, Widevine L3)..."
python3 - "$work" "$image" "$WAYDROID_SYS" "$WAYDROID_VENDOR" "$GOOGLE_ATV" "$INCLUDE_ARM" "$INCLUDE_GAPPS" "$INCLUDE_WIDEVINE" "$VERSION_NAME" "$VERSION_CODE" "$OTA_URL" <<'PY'
import os, sys, subprocess, json, zipfile, re
import xml.etree.ElementTree as ET

work, target_img, wd_sys, wd_ven, google_atv, inc_arm, inc_gapps, inc_wv, ver_name, ver_code, ota_url = sys.argv[1:]
inc_arm = inc_arm == "1"
inc_gapps = inc_gapps == "1"
inc_wv = inc_wv == "1"
stage = os.path.join(work, "stage")

def dbg_dump(img, src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    subprocess.run(["debugfs", "-R", f"dump {src} {dst}", img], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    if not os.path.exists(dst) or os.path.getsize(dst) == 0:
        raise RuntimeError(f"Failed to dump {src} from {img}")

def dbg_ls_names(img, path):
    out = subprocess.check_output(["debugfs", "-R", f"ls -p {path}", img], text=True, stderr=subprocess.DEVNULL)
    names = []
    for line in out.splitlines():
        parts = line.split("/")
        if len(parts) >= 7:
            name = parts[5]
            if name not in (".", "..", ""):
                names.append(name)
    return sorted(set(names))

def dbg_exists(img, path):
    out = subprocess.run(["debugfs", "-R", f"stat {path}", img], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    return "Inode:" in out.stdout

ops = []  # (local_path, target_path, mode_octal, ctx_file)
rm_paths = []
created_dirs = set()

def ensure_dir(target_dir, ctx_file):
    parts = [p for p in target_dir.strip("/").split("/") if p]
    cur = ""
    for p in parts:
        cur += "/" + p
        if cur not in created_dirs and not dbg_exists(target_img, cur):
            created_dirs.add(cur)
            cmds.append(f"mkdir {cur}")
            cmds.append(f"set_inode_field {cur} mode 040755")
            cmds.append(f"set_inode_field {cur} uid 0")
            cmds.append(f"set_inode_field {cur} gid 0")
            cmds.append(f"ea_set -f {ctx_file} {cur} security.selinux")

def add_file(local_path, target_path, mode="0100644", ctx="ctx_system"):
    ops.append((local_path, target_path, mode, os.path.join(work, ctx)))

# 1) Butake branding, launcher & OTA
add_file(".build/theme/bootanimation.zip", "/system/product/media/bootanimation.zip", "0100644", "ctx_system")
add_file(".build/theme/bootanimation.zip", "/system/media/bootanimation.zip", "0100644", "ctx_system")
old_launcher = "/system/product/app/ButakeInicio/ButakeInicio.apk"
if dbg_exists(target_img, old_launcher):
    rm_paths.append(old_launcher)
add_file(".build/inicio/ButakeInicio.apk", "/system/product/priv-app/ButakeInicio/ButakeInicio.apk")

permission_file = os.path.join(stage, "privapp-permissions-butake-inicio.xml")
xml = ET.Element("permissions")
launcher = ET.SubElement(xml, "privapp-permissions", package="cl.butake.tv.inicio")
for name in ("REAL_GET_TASKS", "PACKAGE_USAGE_STATS", "MEDIA_CONTENT_CONTROL", "WRITE_SECURE_SETTINGS"):
    ET.SubElement(launcher, "permission", name=f"android.permission.{name}")
ET.ElementTree(xml).write(permission_file, encoding="utf-8", xml_declaration=True)

with open(os.path.join(work, "inicio-permissions.txt"), encoding="utf-8") as dump:
    requested = set(re.findall(r"^uses-permission: name='([^']+)'", dump.read(), re.MULTILINE))
allowed = {node.attrib["name"] for node in ET.parse(permission_file).findall(".//permission")}
ordinary = {f"android.permission.{name}" for name in (
    "REQUEST_INSTALL_PACKAGES", "REORDER_TASKS", "KILL_BACKGROUND_PROCESSES", "REQUEST_DELETE_PACKAGES",
    "WRITE_SETTINGS"
)} | {"com.google.android.providers.gsf.permission.READ_GSERVICES"}
if not requested or requested - ordinary != allowed:
    raise RuntimeError(f"Los permisos privilegiados de Butake Inicio no coinciden: "
                       f"APK={sorted(requested - ordinary)} XML={sorted(allowed)}")
add_file(permission_file, "/system/product/etc/permissions/privapp-permissions-butake-inicio.xml")
add_file("instalador/ota/butake-ota", "/system/bin/butake-ota", "0100755", "ctx_system")
add_file("instalador/ota/init.butake-ota.rc", "/system/etc/init/init.butake-ota.rc", "0100644", "ctx_system")

ver_json = os.path.join(stage, "version.json")
with open(ver_json, "w") as f:
    json.dump({"version": ver_name, "version_code": int(ver_code)}, f, indent=2)
add_file(ver_json, "/system/etc/butake/version.json", "0100644", "ctx_system")

ota_conf = os.path.join(stage, "ota.conf")
with open(ota_conf, "w") as f:
    f.write(f"OTA_URL={ota_url}\n")
add_file(ota_conf, "/system/etc/butake/ota.conf", "0100644", "ctx_system")

pub_key = os.environ.get("BUTAKE_OTA_PUBKEY", "")
if pub_key and os.path.isfile(pub_key):
    add_file(pub_key, "/system/etc/butake/ota-pub.pem", "0100644", "ctx_system")

# 2) ARM native bridge (libndk_translation / Berberis 16.0.0)
if inc_arm:
    for arm_dir in ("/system/lib/arm", "/system/lib64/arm64"):
        for name in dbg_ls_names(wd_sys, arm_dir):
            src = f"{arm_dir}/{name}"
            dst = os.path.join(stage, src.lstrip("/"))
            dbg_dump(wd_sys, src, dst)
            add_file(dst, src, "0100644", "ctx_system")
    for lib_dir in ("/system/lib", "/system/lib64"):
        for name in dbg_ls_names(wd_sys, lib_dir):
            if name.startswith("libndk_translation") or name == "libberberis_exec_region.so":
                src = f"{lib_dir}/{name}"
                dst = os.path.join(stage, src.lstrip("/"))
                dbg_dump(wd_sys, src, dst)
                add_file(dst, src, "0100644", "ctx_system")
    for runner in ("/system/bin/ndk_translation_program_runner_binfmt_misc",
                   "/system/bin/ndk_translation_program_runner_binfmt_misc_arm64"):
        dst = os.path.join(stage, runner.lstrip("/"))
        dbg_dump(wd_sys, runner, dst)
        add_file(dst, runner, "0100755", "ctx_system")
    for cfg in ("/system/etc/cpuinfo.arm.txt", "/system/etc/cpuinfo.arm64.txt",
                "/system/etc/ld.config.arm.txt", "/system/etc/ld.config.arm64.txt",
                "/system/etc/init/ndk_translation.rc"):
        dst = os.path.join(stage, cfg.lstrip("/"))
        dbg_dump(wd_sys, cfg, dst)
        add_file(dst, cfg, "0100644", "ctx_system")

# 3) Google TV Services & Play Store (GApps ATV 16) - excluding TVLauncherX/SetupWraith so ButakeInicio stays HOME
if inc_gapps:
    gapps_apks = [
        "/system/app/GoogleExtShared/GoogleExtShared.apk",
        "/system/product/app/GoogleTTS/GoogleTTS.apk",
        "/system/product/app/LatinIMEGoogleTvPrebuilt/LatinIMEGoogleTvPrebuilt.apk",
        "/system/product/priv-app/GoogleOneTimeInitializer/GoogleOneTimeInitializer.apk",
    ]
    for apk in gapps_apks:
        dst = os.path.join(stage, apk.lstrip("/"))
        dbg_dump(wd_sys, apk, dst)
        add_file(dst, apk, "0100644", "ctx_system")

    # The donor's ACTIVITY_RECOGNITION migration targets apps below SDK 29.
    # It can abort Android 16's package scan if its Google permission is absent.
    gapps_xmls = [
        "/system/etc/permissions/privapp-permissions-google-system.xml",
        "/system/product/etc/sysconfig/google.xml",
        "/system/product/etc/sysconfig/google_atv.xml",
        "/system/product/etc/sysconfig/google-hiddenapi-package-whitelist.xml",
        "/system/product/etc/sysconfig/google-staged-installer-whitelist.xml",
        "/system/product/etc/default-permissions/default-atv-permissions.xml",
        "/system/product/etc/default-permissions/default-atv-amati-permissions.xml",
    ]
    for xml in gapps_xmls:
        dst = os.path.join(stage, xml.lstrip("/"))
        dbg_dump(wd_sys, xml, dst)
        add_file(dst, xml, "0100644", "ctx_system")

    # Android 16 rejects multiArch packages with native libraries for only one device ABI.
    gms_apk = os.path.join(google_atv, "PrebuiltGmsCorePano.apk")
    with zipfile.ZipFile(gms_apk) as apk:
        abis = {name.split("/")[1] for name in apk.namelist()
                if name.startswith("lib/") and name.endswith(".so")}
    if not {"x86", "x86_64"}.issubset(abis):
        raise RuntimeError(f"{gms_apk} must contain x86 and x86_64 native libraries")

    # Keep the APKs and their privileged permission lists from the same TV release.
    google_targets = (
        "/system/product/priv-app/PrebuiltGmsCorePano/PrebuiltGmsCorePano.apk",
        "/system/product/priv-app/Tubesky/Tubesky.apk",
        "/system/system_ext/priv-app/GoogleServicesFramework/GoogleServicesFramework.apk",
        "/system/product/etc/permissions/privapp-permissions-google-p.xml",
        "/system/product/etc/permissions/privapp-permissions-atv-product.xml",
        "/system/system_ext/etc/permissions/privapp-permissions-google-se.xml",
    )
    for target in google_targets:
        source = os.path.join(google_atv, os.path.basename(target))
        if not os.path.getsize(source):
            raise RuntimeError(f"Empty Android TV artifact: {source}")
        add_file(source, target)

    # TV does not need Play Store to hide status-bar notifications.
    tv_permissions = os.path.join(stage, "privapp-permissions-butake-tv.xml")
    with open(tv_permissions, "w") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <privapp-permissions package="com.android.vending">
        <deny-permission name="android.permission.HIDE_STATUS_BAR_NOTIFICATION" />
    </privapp-permissions>
    <privapp-permissions package="com.google.android.gms">
        <permission name="android.permission.GET_ROLE_HOLDERS" />
        <permission name="android.permission.OBSERVE_ROLE_HOLDERS" />
    </privapp-permissions>
</permissions>
""")
    add_file(tv_permissions, "/system/product/etc/permissions/privapp-permissions-butake-tv.xml")

    # Clean contradictory touchscreen multitouch permissions so Play Store sees pure TV form factor
    for tp in ("/system/vendor/etc/permissions/android.hardware.touchscreen.multitouch.distinct.xml",
               "/system/vendor/etc/permissions/android.hardware.touchscreen.multitouch.jazzhand.xml"):
        if dbg_exists(target_img, tp):
            rm_paths.append(tp)

# 4) Widevine L3 AIDL from vendor.img
if inc_wv:
    wv_files = [
        ("/bin/hw/android.hardware.drm-service.widevine", "/system/vendor/bin/hw/android.hardware.drm-service.widevine", "0100755", "ctx_drm"),
        ("/lib64/libwvaidl.so", "/system/vendor/lib64/libwvaidl.so", "0100644", "ctx_vendor"),
        ("/etc/init/android.hardware.drm-service.widevine.rc", "/system/vendor/etc/init/android.hardware.drm-service.widevine.rc", "0100644", "ctx_vcfg"),
        ("/etc/vintf/manifest/manifest_android.hardware.drm-service.widevine.xml", "/system/vendor/etc/vintf/manifest/manifest_android.hardware.drm-service.widevine.xml", "0100644", "ctx_vcfg"),
    ]
    for vsrc, tdst, mode, ctx in wv_files:
        local = os.path.join(stage, "vendor", vsrc.lstrip("/"))
        dbg_dump(wd_ven, vsrc, local)
        add_file(local, tdst, mode, ctx)

# 5) Patch /system/build.prop and /system/vendor/build.prop
def patch_props(prop_path, updates, ctx="ctx_system"):
    local = os.path.join(stage, "props", prop_path.lstrip("/"))
    dbg_dump(target_img, prop_path, local)
    with open(local, "r", encoding="utf-8", errors="replace") as f:
        lines = f.read().splitlines()
    out_lines = []
    seen = set()
    for line in lines:
        if "=" in line and not line.lstrip().startswith("#"):
            k = line.split("=", 1)[0].strip()
            if k in updates:
                out_lines.append(f"{k}={updates[k]}")
                seen.add(k)
                continue
        out_lines.append(line)
    for k, v in updates.items():
        if k not in seen:
            out_lines.append(f"{k}={v}")
    with open(local, "w", encoding="utf-8") as f:
        f.write("\n".join(out_lines) + "\n")
    add_file(local, prop_path, "0100644", ctx)

sys_updates = {
    "ro.butake.version": ver_name,
    "ro.butake.version_code": str(ver_code),
    "ro.product.model": "Butake OS",
}
ven_updates = {}
if inc_arm:
    sys_updates.update({
        "ro.product.cpu.abilist": "x86_64,x86,arm64-v8a,armeabi-v7a,armeabi",
        "ro.product.cpu.abilist32": "x86,armeabi-v7a,armeabi",
        "ro.product.cpu.abilist64": "x86_64,arm64-v8a",
        "ro.system.product.cpu.abilist": "x86_64,x86,arm64-v8a,armeabi-v7a,armeabi",
        "ro.system.product.cpu.abilist32": "x86,armeabi-v7a,armeabi",
        "ro.system.product.cpu.abilist64": "x86_64,arm64-v8a",
        "persist.sys.nativebridge": "1",
    })
    ven_updates.update({
        "ro.vendor.product.cpu.abilist": "x86_64,x86,arm64-v8a,armeabi-v7a,armeabi",
        "ro.vendor.product.cpu.abilist32": "x86,armeabi-v7a,armeabi",
        "ro.vendor.product.cpu.abilist64": "x86_64,arm64-v8a",
        "ro.dalvik.vm.native.bridge": "libndk_translation.so",
        "ro.dalvik.vm.isa.arm": "x86",
        "ro.dalvik.vm.isa.arm64": "x86_64",
        "ro.enable.native.bridge.exec": "1",
        "ro.berberis.flags": "accurate-sigsegv",
        "ro.berberis.version": "16.0.0",
        "ro.ndk_translation.version": "16.0.0",
    })
if inc_gapps:
    ven_updates["ro.com.google.gmsversion"] = "14_202403"

patch_props("/system/build.prop", sys_updates, "ctx_system")
if ven_updates:
    patch_props("/system/vendor/build.prop", ven_updates, "ctx_vendor")

# Build single debugfs batch script
cmds = []
for rp in rm_paths:
    cmds.append(f"rm {rp}")

for local_path, target_path, mode, ctx_file in ops:
    parent = os.path.dirname(target_path)
    dir_ctx = os.path.join(work, "ctx_vendor") if target_path.startswith("/system/vendor/") else os.path.join(work, "ctx_system")
    ensure_dir(parent, dir_ctx)
    if dbg_exists(target_img, target_path):
        cmds.append(f"rm {target_path}")
    cmds.append(f"write {local_path} {target_path}")
    cmds.append(f"set_inode_field {target_path} mode {mode}")
    cmds.append(f"set_inode_field {target_path} uid 0")
    cmds.append(f"set_inode_field {target_path} gid 0")
    cmds.append(f"ea_set -f {ctx_file} {target_path} security.selinux")

cmd_file = os.path.join(work, "debugfs.cmds")
with open(cmd_file, "w") as f:
    f.write("\n".join(cmds) + "\n")

print(f"Aplicando {len(ops)} archivos y {len(rm_paths)} limpiezas en system.img...")
subprocess.run(["debugfs", "-w", "-f", cmd_file, target_img], check=True, stdout=subprocess.DEVNULL)
PY

echo "[3/5] Verificando integridad del sistema de archivos (e2fsck) y artefactos clave..."
e2fsck -fn "$image"
debugfs -R "dump /system/product/priv-app/ButakeInicio/ButakeInicio.apk $work/v_inicio.apk" "$image" >/dev/null 2>&1
cmp .build/inicio/ButakeInicio.apk "$work/v_inicio.apk"
debugfs -R "dump /system/bin/butake-ota $work/v_ota" "$image" >/dev/null 2>&1
cmp instalador/ota/butake-ota "$work/v_ota"
if [[ $INCLUDE_GAPPS == 1 ]]; then
    debugfs -R "stat /system/product/priv-app/Tubesky/Tubesky.apk" "$image" | grep -q "Inode:"
    debugfs -R "stat /system/product/priv-app/PrebuiltGmsCorePano/PrebuiltGmsCorePano.apk" "$image" | grep -q "Inode:"
    debugfs -R "stat /system/system_ext/priv-app/GoogleServicesFramework/GoogleServicesFramework.apk" "$image" | grep -q "Inode:"
fi
if [[ $INCLUDE_ARM == 1 ]]; then
    debugfs -R "stat /system/lib64/libndk_translation.so" "$image" | grep -q "Inode:"
    debugfs -R "stat /system/lib64/arm64/libc.so" "$image" | grep -q "Inode:"
fi
if [[ $INCLUDE_WIDEVINE == 1 ]]; then
    debugfs -R "stat /system/vendor/bin/hw/android.hardware.drm-service.widevine" "$image" | grep -q "Inode:"
    debugfs -R "stat /system/vendor/lib64/libwvaidl.so" "$image" | grep -q "Inode:"
fi

version_file=${BUTAKE_VERSION_OUT:-.build/butake-version.env}
echo "[4/5] Guardando metadatos de versión ($version_file)..."
cat >"$version_file" <<ENV
BUTAKE_VERSION=$VERSION_NAME
BUTAKE_VERSION_CODE=$VERSION_CODE
ENV

echo "[5/5] Empaquetando $OUT_EFS (EROFS LZ4)..."
rm -f "$OUT_EFS"
mkfs.erofs -x-1 -zlz4 "$OUT_EFS" "$work/source"
fsck.erofs "$OUT_EFS"
ls -lh "$OUT_EFS"
