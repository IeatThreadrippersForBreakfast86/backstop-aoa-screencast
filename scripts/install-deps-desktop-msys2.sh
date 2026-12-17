#!/usr/bin/env bash
# Install the build dependencies for Backstop AOA Screencast Desktop on Windows 10/11.
# Run this inside the "MSYS2 UCRT64" shell (https://www.msys2.org).
#
# It installs the MinGW-w64 compiler, CMake, pkg-config, Qt 6 Widgets and libusb.
# FFmpeg is not installed from MSYS2 because that build has GPL codec libraries.
# Build the LGPL-only FFmpeg with scripts/build-ffmpeg-lgpl.sh instead.
set -euo pipefail

if [ "${MSYSTEM:-}" != "UCRT64" ]; then
  echo "Run this script in the MSYS2 UCRT64 shell." >&2
  exit 1
fi

pacman -S --needed --noconfirm \
  make \
  curl \
  tar \
  zip \
  mingw-w64-ucrt-x86_64-gcc \
  mingw-w64-ucrt-x86_64-cmake \
  mingw-w64-ucrt-x86_64-pkgconf \
  mingw-w64-ucrt-x86_64-qt6-base \
  mingw-w64-ucrt-x86_64-libusb

echo
echo "Build dependencies installed."
echo "Next: bash scripts/build-ffmpeg-lgpl.sh"
echo "      bash scripts/build-desktop.sh"
echo "      bash scripts/make-windows-bundle.sh"
