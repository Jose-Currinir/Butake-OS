#!/bin/bash
# Prepara una versión de Butake OS para las actualizaciones automáticas (Inicio la descarga y la verifica).
#
# Uso: publicar-ota.sh [ISO] [carpeta_salida]
#   ISO por omisión: .build/nube/Butake-OS-16-TV-HP-x86_64.iso (la que deja firmar.sh)
#   Salida por omisión: .build/ota/<versión>/ con system.efs, manifest.json y manifest.sig
#
# El manifiesto se firma (RSA-SHA256) con la llave releasekey de Butake OS, que nunca sale de este Mac. Inicio lo
# verifica con el certificado público (inicio/assets/ota-cert.pem): sin firma válida no se instala nada.
# Subir la carpeta a la dirección de OTA_URL (/system/etc/butake-ota.conf) es un paso aparte.
set -euo pipefail
cd "$(dirname "$0")/.."
iso=${1:-.build/nube/Butake-OS-16-TV-HP-x86_64.iso}
version=$(tr -d '[:space:]' < .build/nube/firma/version.txt)
[[ $version =~ ^[0-9]{10}$ ]] || { echo "No encontré el número de versión de la última firma" >&2; exit 1; }
out=${2:-.build/ota/$version}
llave=$HOME/.credenciales/butake-tv/os-llaves/releasekey.pk8
test -s "$iso" && test -s "$llave"
mkdir -p "$out"

docker run --rm --platform linux/amd64 -v "$PWD/$(dirname "$iso")":/iso:ro -v "$PWD/$out":/out ubuntu:24.04 bash -c \
    'apt-get update -qq >/dev/null; apt-get install -y -qq xorriso >/dev/null 2>&1
     xorriso -osirrox on -indev "/iso/'"$(basename "$iso")"'" -extract /system.efs /out/system.efs >/dev/null 2>&1'
test -s "$out/system.efs"

suma=$(shasum -a 256 "$out/system.efs" | cut -d' ' -f1)
tamano=$(stat -f %z "$out/system.efs")
fecha=$(date -j -f %Y%m%d%H "$version" "+%Y-%m-%d %H:00")
cat > "$out/manifest.json" <<JSON
{
  "product": "butake-tv-hp-x86_64",
  "version": "$fecha",
  "version_code": $version,
  "system_sha256": "$suma",
  "system_size": $tamano
}
JSON
openssl dgst -sha256 -sign <(openssl pkcs8 -inform DER -nocrypt -in "$llave") -out "$out/manifest.sig.bin" "$out/manifest.json"
base64 -i "$out/manifest.sig.bin" > "$out/manifest.sig"
rm "$out/manifest.sig.bin"
# Comprobación con el mismo certificado que lleva Inicio
openssl dgst -sha256 -verify <(openssl x509 -in instalador/inicio/assets/ota-cert.pem -pubkey -noout) \
    -signature <(base64 -D -i "$out/manifest.sig") "$out/manifest.json"
echo "Versión $fecha ($version) lista en $out"
