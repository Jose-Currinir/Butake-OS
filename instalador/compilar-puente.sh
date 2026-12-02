#!/bin/bash
# Compila el puente HomeKit de Butake (Go, estático x86-64 para Android) dentro de Docker.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .build/puente-homekit
docker run --rm -v "$PWD/instalador/puente-homekit":/src -v butake-gomod:/go/pkg/mod -v "$PWD/.build/puente-homekit":/out \
    -w /src -e CGO_ENABLED=0 -e GOOS=linux -e GOARCH=amd64 golang:1.24-bookworm \
    sh -c 'go mod tidy >/dev/null && go vet ./... && go build -trimpath -ldflags "-s -w" -o /out/butake-remote .'
ls -lh .build/puente-homekit/butake-remote
