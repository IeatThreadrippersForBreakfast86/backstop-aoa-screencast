#!/usr/bin/env bash
# Build PixelCast Desktop. Run after scripts/install-deps-desktop.sh.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${ROOT}/desktop/build"

cmake -S "${ROOT}/desktop" -B "${BUILD_DIR}" -DCMAKE_BUILD_TYPE=Release
cmake --build "${BUILD_DIR}" -j"$(nproc)"

echo
echo "Built: ${BUILD_DIR}/pixelcast-desktop"
echo "Run:   ${BUILD_DIR}/pixelcast-desktop"
echo "Probe: ${BUILD_DIR}/pixelcast-desktop --probe"
