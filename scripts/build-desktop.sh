#!/usr/bin/env bash
# Build Backstop AOA Screencast Desktop. Run after scripts/install-deps-desktop.sh
# and scripts/build-ffmpeg-lgpl.sh.
#
# The desktop program links only LGPL / permissive parts of FFmpeg (H.264
# decoder, libavutil, libswscale). By default the LGPL build in .ffmpeg/ is
# used; set FFMPEG_PREFIX to point at another prefix made by
# scripts/build-ffmpeg-lgpl.sh.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${ROOT}/desktop/build"
FFMPEG_PREFIX="${FFMPEG_PREFIX:-${ROOT}/.ffmpeg}"

if [ -d "${FFMPEG_PREFIX}/lib/pkgconfig" ]; then
    export PKG_CONFIG_PATH="${FFMPEG_PREFIX}/lib/pkgconfig:${FFMPEG_PREFIX}/share/pkgconfig${PKG_CONFIG_PATH:+:${PKG_CONFIG_PATH}}"
else
    echo "warning: no FFmpeg pkg-config files in ${FFMPEG_PREFIX}" >&2
    echo "         Run scripts/build-ffmpeg-lgpl.sh first, or set FFMPEG_PREFIX." >&2
    echo "         Do not ship a package linked against Ubuntu's GPL FFmpeg." >&2
fi

cmake -S "${ROOT}/desktop" -B "${BUILD_DIR}" -DCMAKE_BUILD_TYPE=Release
cmake --build "${BUILD_DIR}" -j"$(nproc)"

echo
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*)
    echo "Built: ${BUILD_DIR}/backstop-aoa-screencast.exe"
    echo "Run:   PATH=\"${FFMPEG_PREFIX}/bin:\$PATH\" ${BUILD_DIR}/backstop-aoa-screencast.exe"
    echo "Probe: PATH=\"${FFMPEG_PREFIX}/bin:\$PATH\" ${BUILD_DIR}/backstop-aoa-screencast.exe --probe"
    ;;
  *)
    echo "Built: ${BUILD_DIR}/backstop-aoa-screencast"
    echo "Run:   ${BUILD_DIR}/backstop-aoa-screencast"
    echo "Probe: ${BUILD_DIR}/backstop-aoa-screencast --probe"
    ;;
esac
