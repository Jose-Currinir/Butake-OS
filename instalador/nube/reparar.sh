#!/bin/bash
# Restaura los proyectos cuyo índice quedó a medias por un corte de la máquina durante la descarga.
cd /src
repo forall -j16 -c 'if [ -n "$(git status --porcelain -uno 2>/dev/null | head -1)" ]; then git reset -q --hard && echo "reparado $REPO_PATH" || echo "FALLO $REPO_PATH"; fi'
echo REPARADO
