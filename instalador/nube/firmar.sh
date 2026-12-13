#!/bin/bash
# Firma Butake OS en el Mac. Las llaves (~/.credenciales/butake-tv/os-llaves) nunca salen de este equipo:
# AWS compila con llaves de prueba y entrega target-files + otatools; aquí se firma y se rearma la ISO.
#
# Entrada (bajada de s3://butake-tv-compilacion-<cuenta>/salida/ con traer.sh):
#   .build/nube/firma/target_files.zip  .build/nube/firma/otatools.zip  .build/nube/firma/base.iso
# Opcional: BUTAKE_INICIO=ruta.apk reemplaza Butake Inicio dentro de la imagen antes de firmar
#           (debe venir firmado con su llave de siempre, ~/.credenciales/butake-tv/inicio-firma.keystore).
# Salida: .build/nube/Butake-OS-16-TV-HP-x86_64.iso y su .sha256
#
# Las APEX también se firman con llaves de Butake (contenido: apex.pem; envoltorio: releasekey). Si quedaran con las
# de prueba, sus apps internas (Tethering, CellBroadcastService…) no calzarían con las de afuera que comparten
# identidad (android.uid.networkstack) y Android se reinicia en bucle. Las apps de Google y de Butake ya vienen
# prefirmadas.
set -euo pipefail
cd "$(dirname "$0")/../.."
export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
export PATH="$JAVA_HOME/bin:$PATH"
D=$PWD/.build/nube/firma
K=$HOME/.credenciales/butake-tv/os-llaves
salida=$PWD/.build/nube/Butake-OS-16-TV-HP-x86_64.iso
for f in "$D/target_files.zip" "$D/otatools.zip" "$D/base.iso"; do test -s "$f" || { echo "Falta $f" >&2; exit 1; }; done
for n in releasekey platform shared media networkstack sdk_sandbox bluetooth nfc; do
    test -s "$K/$n.pk8" && test -s "$K/$n.x509.pem" || { echo "Falta la llave $n en $K" >&2; exit 1; }
done
# Opcional: BUTAKE_EXTRA=carpeta con archivos que se suman al parche (misma estructura que parche-sistema/) y un
# _borrar.txt con rutas extra que se quitan. Sirve para variantes de prueba sin tocar la imagen normal.
extra_args=()
if [[ -n ${BUTAKE_EXTRA:-} ]]; then
    test -d "$BUTAKE_EXTRA"
    extra_args=(-v "$(cd "$BUTAKE_EXTRA" && pwd):/parche-extra:ro")
fi
inicio_args=()
if [[ -n ${BUTAKE_INICIO:-} ]]; then
    test -s "$BUTAKE_INICIO"
    # Su lista de permisos privilegiados va junto: si el APK pide uno que no está en la lista, Android no arranca.
    inicio_args=(-v "$(cd "$(dirname "$BUTAKE_INICIO")" && pwd)/$(basename "$BUTAKE_INICIO"):/inicio.apk:ro"
                 -v "$PWD/instalador/nube/butake/privapp-permissions-butake.xml:/permisos.xml:ro")
fi
rm -f "$salida" "$salida.sha256" "$D/system.efs" "$D/salida.iso"

# Si una app privilegiada pide un permiso privilegiado sin autorizar, Android no termina de arrancar: se revisa antes.
python3 -I instalador/nube/revisar-permisos.py "$D/target_files.zip" instalador/nube/butake/privapp-permissions-butake.xml

docker run --rm -v "$D":/w -v "$K":/llaves:ro -v "$PWD/instalador/nube/armar-iso.sh":/armar-iso.sh:ro -v "$PWD/instalador/nube/parche-sistema":/parche:ro -v "$PWD/instalador/nube/parche-sistema.borrar":/borrar.txt:ro ${inicio_args[@]+"${inicio_args[@]}"} ${extra_args[@]+"${extra_args[@]}"} --platform linux/amd64 ubuntu:24.04 bash -euo pipefail -c '
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq >/dev/null
apt-get install -y -qq --no-install-recommends openjdk-21-jre-headless python3 zip unzip erofs-utils xorriso >/dev/null
mkdir -p /ota /t && unzip -q /w/otatools.zip -d /ota
export PATH=/ota/bin:$PATH
cp /w/target_files.zip /t/tf.zip

python3 - <<PY
import zipfile, re, os, shutil
src, dst = "/t/tf.zip", "/t/tf2.zip"
inicio = "/inicio.apk" if os.path.exists("/inicio.apk") else None
# parche-sistema/: archivos que se agregan o reemplazan en /system (ADB temprano, red temprana…)
parche = {}
for raiz, _, archivos in os.walk("/parche"):
    for a in archivos:
        local = os.path.join(raiz, a)
        parche["SYSTEM/" + os.path.relpath(local, "/parche")] = local
borrar = {l.strip() for l in open("/borrar.txt") if l.strip() and not l.startswith("#")}
if os.path.isdir("/parche-extra"):
    for raiz, _, archivos in os.walk("/parche-extra"):
        for a in archivos:
            local = os.path.join(raiz, a)
            if a == "_borrar.txt":
                borrar |= {l.strip() for l in open(local) if l.strip() and not l.startswith("#")}
            else:
                parche["SYSTEM/" + os.path.relpath(local, "/parche-extra")] = local
    print("Variante de prueba: %d archivos extra, %d rutas para quitar" % (len(parche), len(borrar)))
# Huella del sistema: la base de Bliss se presenta como Nexus Player con Android 8 (google/fugu), lo que contradice
# al Android 16 real ante Google. Butake OS usa una huella propia y verdadera.
HUELLA_VIEJA = "google/fugu/fugu:8.0.0/OPR2.170623.027/4397545:user/release-keys"
# El número de compilación (20261201…) cambia en cada firma: así Android detecta que el sistema cambió al actualizar
# y vuelve a analizar las apps del sistema (si no, usa su caché y una app reemplazada se sigue viendo como antes).
import time as _tiempo
_compilacion = _tiempo.strftime("%Y%m%d%H")
HUELLA_NUEVA = "Butake/butake_tv/x86_64_tablet:16/BP4A.251205.006/%s:user/release-keys" % _compilacion
open("/w/version.txt", "w").write(_compilacion + "\n")  # número de versión de esta imagen (publicar-ota.sh)
# seinfo de mac_permissions.xml -> llave de Butake (mediashell es de Google y se deja)
LLAVE_SEINFO = {"platform": "platform", "media": "media", "bluetooth": "bluetooth", "network_stack": "networkstack",
                "nfc": "nfc", "sdk_sandbox": "sdk_sandbox", "shared": "shared"}
def certificado_hex(nombre):
    import base64
    pem = open("/llaves/%s.x509.pem" % nombre).read()
    cuerpo = "".join(l for l in pem.splitlines() if l and not l.startswith("-----"))
    return base64.b64decode(cuerpo).hex().encode()
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED, allowZip64=True) as zo:
    names = zi.namelist()
    objetivo = [n for n in names if n.endswith("/ButakeInicio/ButakeInicio.apk")]
    permisos = [n for n in names if n.endswith("/etc/permissions/privapp-permissions-butake.xml")]
    if inicio and (len(objetivo) != 1 or len(permisos) != 1):
        raise SystemExit("No encontré ButakeInicio.apk o su lista de permisos en target-files: %r %r" % (objetivo, permisos))
    for info in zi.infolist():
        # IMAGES/ trae las imágenes sin firmar (system.img pesa ~6 GB): no se usan, se regeneran ya firmadas.
        if info.filename.startswith("IMAGES/"):
            continue
        if info.filename in borrar:
            print("Quitado de la imagen:", info.filename)
            continue
        especial = info.filename in ("META/filesystem_config.txt",) or info.filename in parche \
            or info.filename.endswith("build.prop") or info.filename.endswith("mac_permissions.xml") \
            or (inicio and info.filename in (objetivo[0], permisos[0]))
        if not especial:
            # Copia por partes, sin cargar el archivo entero en memoria
            with zi.open(info) as fuente, zo.open(info, "w", force_zip64=True) as destino:
                shutil.copyfileobj(fuente, destino, 1 << 20)
            continue
        data = zi.read(info.filename)
        if info.filename == "META/filesystem_config.txt":
            # Archivos nuevos del parche: dueño root, grupo shell en bin/, ejecutables 755 y el resto 644
            existentes = {l.split(" ", 1)[0] for l in data.decode().splitlines()}
            nuevas = []
            for ruta in sorted(parche):
                sistema = "system/" + ruta[len("SYSTEM/"):]
                # Carpetas nuevas (p. ej. etc/butake-apps/<paquete>): root 755; sin ellas build_image no arma system.img
                carpeta = os.path.dirname(sistema)
                while carpeta != "system" and carpeta not in existentes:
                    existentes.add(carpeta)
                    nuevas.append("%s 0 0 755 capabilities=0x0" % carpeta)
                    carpeta = os.path.dirname(carpeta)
                if sistema not in existentes:
                    binario = sistema.startswith("system/bin/")
                    nuevas.append("%s 0 %s %s capabilities=0x0" % (sistema, 2000 if binario else 0, 755 if binario else 644))
            data = (data.decode().rstrip("\n") + "\n" + "".join(l + "\n" for l in nuevas)).encode()
            print("Permisos de archivo agregados:", ", ".join(l.split(" ")[0] for l in nuevas) or "ninguno")
        if info.filename.endswith("build.prop") and HUELLA_VIEJA.encode() in data:
            data = data.replace(HUELLA_VIEJA.encode(), HUELLA_NUEVA.encode())
            print("Huella de Butake en", info.filename)
        if info.filename.endswith("build.prop"):
            # Coherencia ante Google: la huella dice "user" pero AWS compila userdebug (ro.debuggable ya es 0), y
            # first_api_level=10000 es el valor de las versiones de desarrollo. Se presentan como Android 16 final.
            antes = data
            data = re.sub(rb"^(ro\.(?:[a-z_]+\.)?build\.type)=userdebug$", rb"\1=user", data, flags=re.M)
            data = re.sub(rb"^(ro\.build\.(?:flavor|description)=\S+)-userdebug", rb"\1-user", data, flags=re.M)
            data = re.sub(rb"^ro\.product\.first_api_level=10000$", b"ro.product.first_api_level=36", data, flags=re.M)
            if data != antes:
                print("Versión final (user, API 36) en", info.filename)
        if info.filename == "SYSTEM/build.prop" and b"persist.sys.disable_rescue=" not in data:
            # Sin RescueParty (como las GSI de AOSP): tras un bloqueo, CrashRecovery desactivaba apps del sistema
            # (la de Bluetooth) y el servicio Bluetooth dejaba a system_server en bucle (prueba en QEMU, 2026-12-03).
            data = data.rstrip(b"\n") + b"\n\n# Butake OS\npersist.sys.disable_rescue=true\n"
            print("RescueParty desactivado en", info.filename)
        if info.filename.endswith("mac_permissions.xml"):
            # SELinux asigna el perfil de cada app según el certificado que figura aquí. sign_target_files no los
            # reemplaza en esta base (quedan los de prueba de AOSP), y entonces las apps del sistema no reciben su
            # perfil (seinfo "default": corren como zygote) y SELinux no puede pasar a enforcing.
            def cambiar(m):
                seinfo = re.search(rb"seinfo value=\"([^\"]+)\"", m.group(0))
                llave = LLAVE_SEINFO.get(seinfo.group(1).decode()) if seinfo else None
                if not llave:
                    return m.group(0)
                return m.group(0).replace(m.group(1), certificado_hex(llave))
            antes = data
            data = re.sub(rb"<signer signature=\"([0-9a-fA-F]+)\".*?</signer>", cambiar, data, flags=re.S)
            if data != antes:
                print("Certificados de Butake en", info.filename)
        if info.filename in parche:
            data = open(parche[info.filename], "rb").read()
            print("Reemplazado desde parche-sistema:", info.filename)
        if inicio and info.filename == objetivo[0]:
            data = open(inicio, "rb").read()
            print("Butake Inicio reemplazado en", info.filename)
        if inicio and info.filename == permisos[0]:
            data = open("/permisos.xml", "rb").read()
            print("Permisos de Butake Inicio reemplazados en", info.filename)
        zo.writestr(info, data)
    for ruta in sorted(set(parche) - set(names)):
        info = zipfile.ZipInfo(ruta, (2008, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = (0o100755 if "/bin/" in ruta else 0o100644) << 16
        zo.writestr(info, open(parche[ruta], "rb").read())
        print("Agregado desde parche-sistema:", ruta)
shutil.move(dst, src)
PY

# Sin -o: no se cambian las llaves OTA/recovery de Lineage (este sistema no usa su recovery ni sus OTA)
echo "[1/4] Firmando con las llaves de Butake OS…"
python3 - <<PY > /t/mapeo.txt
import zipfile, re, os
z = zipfile.ZipFile("/t/tf.zip")
args = []
# Llaves estándar de AOSP que no siempre cubre -d
for n in ("bluetooth", "nfc", "sdk_sandbox", "networkstack"):
    args += ["-k", "build/make/target/product/security/%s=/llaves/%s" % (n, n)]
# Cada APEX: contenido con apex.pem y envoltorio con releasekey
for linea in z.read("META/apexkeys.txt").decode().splitlines():
    m = re.search(r"name=\"([^\"]+)\".*container_certificate=\"([^\"]*)\"", linea)
    if m and m.group(2) != "PRESIGNED":
        args += ["--extra_apex_payload_key", "%s=/llaves/apex.pem" % m.group(1), "--extra_apks", "%s=/llaves/releasekey" % m.group(1)]
# Apps con certificados propios del árbol de código (no están en el Mac): releasekey
estandar = {"testkey", "devkey", "releasekey", "platform", "shared", "media", "networkstack", "sdk_sandbox", "bluetooth", "nfc"}
for linea in z.read("META/apkcerts.txt").decode().splitlines():
    m = re.search(r"name=\"([^\"]+)\" certificate=\"([^\"]*)\"", linea)
    if not m or m.group(2) in ("PRESIGNED", "EXTERNAL", ""):
        continue
    base = os.path.basename(m.group(2)).replace(".x509.pem", "")
    if base not in estandar:
        args += ["--extra_apks", "%s=/llaves/releasekey" % m.group(1)]
print(" ".join(args))
PY
echo "Mapeo: $(grep -o -- "--extra_apex_payload_key" /t/mapeo.txt | wc -l) APEX y $(grep -o -- "--extra_apks [^ ]*\.apk=" /t/mapeo.txt | wc -l) apps con certificado propio"
# shellcheck disable=SC2046
sign_target_files_apks -d /llaves $(cat /t/mapeo.txt) /t/tf.zip /t/firmado.zip > /t/firma.log 2>&1 || { tail -40 /t/firma.log; exit 1; }
grep -c "^    signing: " /t/firma.log | sed "s/^/APK firmados: /" || true

echo "[2/4] Generando system.img firmado…"
add_img_to_target_files -a /t/firmado.zip > /t/img.log 2>&1 || { tail -40 /t/img.log; exit 1; }
mkdir -p /t/s && unzip -q -o /t/firmado.zip IMAGES/system.img -d /t
if simg2img /t/IMAGES/system.img /t/s/system.img 2>/dev/null; then :; else mv /t/IMAGES/system.img /t/s/system.img; fi

echo "[3/4] Extrayendo framework-res.apk para verificar la firma de plataforma…"
unzip -p /t/firmado.zip SYSTEM/framework/framework-res.apk > /w/framework-res.apk

echo "[4/4] Rearmando system.efs y la ISO…"
mkfs.erofs -zlz4hc -C65536 /w/system.efs /t/s >/dev/null
test -s /w/extras/boot/grub/grub.cfg && test -s /w/extras/install.sfs
bash /armar-iso.sh /w/base.iso /w/system.efs /w/salida.iso /w/extras  # con el instalador y el menú de Butake
cp /t/firma.log /w/firma.log
'
# La firma de plataforma tiene que ser la de Butake, no la de prueba de AOSP
cert=$("${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}"/build-tools/36.0.0/apksigner verify --print-certs "$D/framework-res.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)
esperado=$(openssl x509 -in "$K/platform.x509.pem" -outform DER | shasum -a 256 | cut -d' ' -f1)
rm -f "$D/framework-res.apk"
[[ $cert == "$esperado" ]] || { echo "framework-res.apk no quedó firmado con la llave platform de Butake ($cert)" >&2; exit 1; }
echo "Firma de plataforma verificada: ${esperado:0:16}…"
mv "$D/salida.iso" "$salida"
rm -f "$D/system.efs"
(cd "$(dirname "$salida")" && shasum -a 256 "$(basename "$salida")" > "$(basename "$salida").sha256")
ls -lh "$salida"
