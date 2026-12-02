#!/bin/bash
# Corre en la máquina compiladora como ubuntu: baja el código de Android 16 TV x86 (los-tv-x86, LineageOS 23.2).
set -euo pipefail
cloud-init status --wait >/dev/null || true
cd /src
if [ ! -d .repo ]; then
  repo init -u https://github.com/los-tv-x86/lineage_bass_android.git -b lineage-23.2 --git-lfs --depth=1 --no-clone-bundle
fi
# Google corta con RESOURCE_EXHAUSTED si se abren demasiadas conexiones: 12 en paralelo y reintentos con espera
ok=0
for i in 1 2 3 4 5 6 7 8; do
  if repo sync -c -j12 --no-tags --no-clone-bundle --optimized-fetch --force-sync --retry-fetches=4; then ok=1; break; fi
  echo "repo sync falló (intento $i), espero y reintento"; sleep $((i*60))
done
test $ok = 1
repo manifest -r -o /src/manifiesto-fijado.xml
echo SINCRONIZADO
