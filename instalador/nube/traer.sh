#!/bin/bash
# Baja de S3 lo que entrega compilar.sh (ISO con llaves de prueba, target-files y otatools) a .build/nube/firma,
# verifica sus sumas y deja todo listo para firmar.sh. Perfil butake-admin.
set -euo pipefail
cd "$(dirname "$0")/../.."
export AWS_PROFILE=${AWS_PROFILE:-butake-admin} AWS_REGION=${AWS_REGION:-us-east-1}
S=s3://butake-tv-compilacion-$(aws sts get-caller-identity --query Account --output text)/salida
D=.build/nube/firma
mkdir -p "$D"
aws s3 cp --only-show-errors "$S/salida.sha256" "$D/salida.sha256"
while read -r suma ruta; do
    nombre=$(basename "$ruta")
    case "$nombre" in
        *-target_files*.zip) destino=target_files.zip ;;
        otatools.zip) destino=otatools.zip ;;
        *.iso) destino=base.iso ;;
        *) continue ;;
    esac
    echo "Bajando $nombre…"
    aws s3 cp --only-show-errors "$S/$nombre" "$D/$destino"
    echo "$suma  $D/$destino" | shasum -a 256 -c -
done < "$D/salida.sha256"
ls -lh "$D"
