#!/usr/bin/env bash
# Build a small FFmpeg for the Backstop AOA Screencast laptop decoder.
#
# The Ubuntu/Lubuntu libavcodec package is built with --enable-gpl and links
# GPL codec libraries (libx264, libx265, libxvidcore and others). The offline
# laptop package must not ship any of them, so this script builds FFmpeg from
# source with the GPL and non-free parts disabled and only the H.264 decoder
# and the colour converter enabled.
#
# Result: LGPL-3.0-or-later shared libraries (libavcodec, libavutil,
# libswscale) in the install prefix. Needs gcc, make, curl and tar.
#
# Usage:
#   bash scripts/build-ffmpeg-lgpl.sh [install-prefix]
#   Default prefix: .ffmpeg/ in the repository (ignored by git).
#
# Then:
#   bash scripts/build-desktop.sh          (it finds the prefix)
#   bash scripts/make-offline-bundle.sh    (bundles these libraries)

set -euo pipefail

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
PREFIX=${1:-${FFMPEG_PREFIX:-"$ROOT/.ffmpeg"}}
VERSION=6.1.2
SHA256=def310d21e40c39e6971a6bcd07fba78ca3ce39cc01ffda4dca382599dc06312
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

CC_BIN=${CC:-gcc}
for tool in "$CC_BIN" make curl tar; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "error: $tool is needed to build FFmpeg." >&2
    echo "Set CC to a working C compiler (for example CC=cc)." >&2
    exit 1
  fi
done

JOBS=$(nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)

mkdir -p "$PREFIX"
PREFIX_NATIVE="$PREFIX"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*)
    # The MinGW compiler wants a Windows path for --prefix.
    PREFIX_NATIVE=$(cd "$PREFIX" && pwd -W)
    ;;
esac
echo "Building FFmpeg $VERSION (LGPL, no GPL parts) into $PREFIX"
curl -fsSL -o "$WORK/ffmpeg-$VERSION.tar.gz" \
  "https://ffmpeg.org/releases/ffmpeg-$VERSION.tar.gz"
echo "$SHA256  $WORK/ffmpeg-$VERSION.tar.gz" | sha256sum -c -
tar -xzf "$WORK/ffmpeg-$VERSION.tar.gz" -C "$WORK"
cd "$WORK/ffmpeg-$VERSION"

# --disable-gpl and --disable-nonfree drop every GPL / non-free component.
# --disable-everything keeps the build small; only the H.264 decoder, its
# parser and swscale (colour conversion) are enabled.
# --enable-version3 selects LGPL-3.0-or-later instead of LGPL-2.1-or-later.
# --disable-autodetect stops the build from picking up system codec libraries.
./configure \
  --prefix="$PREFIX_NATIVE" \
  --cc="$CC_BIN" \
  --disable-gpl \
  --disable-nonfree \
  --enable-version3 \
  --disable-autodetect \
  --disable-debug \
  --disable-doc \
  --disable-programs \
  --disable-network \
  --disable-avdevice \
  --disable-avfilter \
  --disable-avformat \
  --disable-postproc \
  --disable-swresample \
  --disable-everything \
  --enable-avcodec \
  --enable-avutil \
  --enable-swscale \
  --enable-decoder=h264 \
  --enable-parser=h264 \
  --enable-shared \
  --disable-static \
  --disable-x86asm

make -j"$JOBS"
make install

echo
echo "Installed into $PREFIX"
echo "License: LGPL-3.0-or-later (FFmpeg was configured with --disable-gpl --disable-nonfree)."
echo "Libraries:"
ls -l "$PREFIX"/lib/*.so.* 2>/dev/null || true
ls -l "$PREFIX"/bin/*.dll 2>/dev/null || true
