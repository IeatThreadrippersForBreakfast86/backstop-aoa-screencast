#!/usr/bin/env bash
# Build a portable Windows folder/zip for Backstop AOA Screencast Desktop.
# Run this inside the "MSYS2 UCRT64" shell after:
#   bash scripts/build-ffmpeg-lgpl.sh
#   bash scripts/build-desktop.sh
#
# Output:
#   dist/Backstop-AOA-Screencast-<version>-windows-x64.zip
#
# The folder holds the program, the Qt 6 DLLs and plugins, the LGPL FFmpeg
# DLLs, libusb, the MinGW runtime, the phone APK, the license texts and a
# README. The user still needs the WinUSB driver (Zadig) on the Windows PC.
set -euo pipefail

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
VERSION=1.2.0
APP=Backstop-AOA-Screencast
NAME="$APP-$VERSION-windows-x64"
EXE=${1:-"$ROOT/desktop/build/backstop-aoa-screencast.exe"}
FFMPEG_PREFIX="${FFMPEG_PREFIX:-$ROOT/.ffmpeg}"
OUT=${OUT:-"$ROOT/dist"}
WORK=$(mktemp -d)
STAGE="$WORK/$NAME"
trap 'rm -rf "$WORK"' EXIT

say() { printf '%s\n' "$*" >&2; }

if [ ! -f "$EXE" ]; then
  say "error: $EXE not found."
  say "Build it first: bash scripts/build-ffmpeg-lgpl.sh && bash scripts/build-desktop.sh"
  exit 1
fi

MINGW_BIN="${MINGW_PREFIX:-/ucrt64}/bin"
WINDEPLOYQT=$(command -v windeployqt || true)
if [ -z "$WINDEPLOYQT" ] && [ -x "$MINGW_BIN/windeployqt.exe" ]; then
  WINDEPLOYQT="$MINGW_BIN/windeployqt.exe"
fi
if [ -z "$WINDEPLOYQT" ]; then
  say "error: windeployqt was not found. Install mingw-w64-ucrt-x86_64-qt6-base."
  exit 1
fi

mkdir -p "$STAGE" "$OUT"
cp -f "$EXE" "$STAGE/backstop-aoa-screencast.exe"

# --- Qt DLLs, platform plugin and translations ---------------------------
(cd "$STAGE" && "$WINDEPLOYQT" --release --no-translations --compiler-runtime \
  ./backstop-aoa-screencast.exe >&2)

# --- FFmpeg (LGPL build) and MinGW runtime -------------------------------
for pattern in "$FFMPEG_PREFIX"/bin/avcodec-*.dll "$FFMPEG_PREFIX"/bin/avutil-*.dll \
               "$FFMPEG_PREFIX"/bin/swscale-*.dll; do
  if [ -f "$pattern" ]; then
    cp -f "$pattern" "$STAGE/"
  fi
done
if ! ls "$STAGE"/avcodec-*.dll >/dev/null 2>&1; then
  say "error: no FFmpeg DLLs found in $FFMPEG_PREFIX/bin."
  say "Run scripts/build-ffmpeg-lgpl.sh with FFMPEG_PREFIX=$FFMPEG_PREFIX first."
  exit 1
fi

for dll in libusb-1.0.dll libgcc_s_seh-1.dll libstdc++-6.dll libwinpthread-1.dll; do
  if [ -f "$MINGW_BIN/$dll" ] && [ ! -f "$STAGE/$dll" ]; then
    cp -f "$MINGW_BIN/$dll" "$STAGE/"
  fi
done

# --- copy every remaining non-system DLL that the staged files need ------
add_dependencies() {
  local added=0 file line name path
  for file in "$STAGE"/*.exe "$STAGE"/*.dll "$STAGE"/platforms/*.dll; do
    [ -f "$file" ] || continue
    while IFS= read -r line; do
      line=${line#"${line%%[![:space:]]*}"}
      name=""
      path=""
      case "$line" in
        *"=> not found"*) continue ;;
        *"=> "*)
          name=${line%% =>*}
          path=${line#*=> }
          path=${path%% (*}
          ;;
        *) continue ;;
      esac
      [ -n "$name" ] && [ -n "$path" ] && [ -f "$path" ] || continue
      [ -f "$STAGE/$name" ] && continue
      case "${path,,}" in
        /c/windows/*|/cygdrive/c/windows/*|c:/windows/*|*:\\\\windows\\\\*) continue ;;
      esac
      cp -Lf "$path" "$STAGE/$name"
      say "  dll: $name"
      added=$((added + 1))
    done < <(ldd "$file" 2>/dev/null || true)
  done
  printf '%s\n' "$added"
}

for _ in 1 2 3 4 5; do
  count=$(add_dependencies | tail -n 1)
  [ "${count:-0}" -eq 0 ] && break
done

# --- licenses, phone APK and readme --------------------------------------
mkdir -p "$STAGE/share/licenses"
cp -f "$ROOT/LICENSE" "$STAGE/share/licenses/LICENSE"
cp -a "$ROOT/licenses/." "$STAGE/share/licenses/"
if [ -f "$ROOT/dist/Backstop-AOA-Screencast-debug.apk" ]; then
  cp -f "$ROOT/dist/Backstop-AOA-Screencast-debug.apk" \
    "$STAGE/share/Backstop-AOA-Screencast.apk"
fi
printf 'Backstop AOA Screencast Desktop %s (Windows x64)\n' "$VERSION" > "$STAGE/VERSION"

cat > "$STAGE/README-WINDOWS.txt" <<'HELP'
Backstop AOA Screencast Desktop 1.2.0 - Windows x64
===================================================

This folder runs without internet. It holds the program, the Qt 6 DLLs and
plugins, the LGPL FFmpeg DLLs, libusb, the MinGW runtime, the phone APK and
the license texts.

Supported systems
  Windows 10 and Windows 11, x64. Windows on ARM is not built.

One-time USB driver setup (needed on each Windows PC)
  Windows has no built-in driver for the Android Open Accessory interface.
  Install the WinUSB driver with Zadig (https://zadig.akeo.ie):

  1. Plug the phone in. Unlock it and choose "File transfer" as the USB mode.
  2. Open Zadig. Enable Options -> List All Devices. Select the phone
     (USB ID 18d1:4ee7 or a similar 18d1 product ID). Choose WinUSB as the
     target driver and click Install Driver (or Replace Driver).
  3. Start backstop-aoa-screencast.exe from this folder. It asks the phone
     to switch to accessory mode; the phone then shows up as 18d1:2d00.
     The window says that it found an AOA accessory but cannot open it.
     Leave the window open.
  4. Open Zadig again and select the "Backstop AOA Screencast" accessory
     (USB ID 18d1:2d00). Install WinUSB for it too.
  5. The window changes to "Connected". On the phone, allow the accessory
     dialog and press "Start Casting".

  After both drivers are bound, later plugs need no Zadig step. Replacing
  the driver removes normal MTP/ADB access for that device ID on this PC;
  use Device Manager -> Uninstall device to undo it.

Run
  Double-click backstop-aoa-screencast.exe, or use a Command Prompt:
    backstop-aoa-screencast.exe --probe     list Google USB devices, no window
    backstop-aoa-screencast.exe --version
    backstop-aoa-screencast.exe             start the window
  The program is not code-signed, so Windows SmartScreen may ask for
  confirmation the first time.

Phone app
  share\Backstop-AOA-Screencast.apk  copy it to the phone and open it there.
  The application ID is org.backstop.aoascreencast. Uninstall the old
  PixelCast app first: Android cannot upgrade across an application ID.

License
  The program is GPL-3.0-or-later. See share\licenses\LICENSE.
  Third-party license texts and notices are in share\licenses\.
  FFmpeg in this package is LGPL-3.0-or-later, built without GPL parts.
  No GPL-only codec library (libx264, libx265, ...) is included.

No part of this package downloads anything at run time.
HELP

# --- zip ------------------------------------------------------------------
ZIP="$OUT/$NAME.zip"
rm -f "$ZIP"
(cd "$WORK" && zip -qr "$ZIP" "$NAME")
say "wrote $ZIP"
say "bundle size: $(du -sh "$STAGE" | cut -f1)"
