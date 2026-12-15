#!/usr/bin/env bash
# Build a self-contained offline package for PixelCast Desktop.
#
# The package holds the binary, every shared library it needs (Qt, FFmpeg,
# libusb, ...), the Qt X11/offscreen platform plugins, the udev rule, the APK
# and an installer. Installing it on the target laptop needs no network.
#
# Usage:
#   bash scripts/make-offline-bundle.sh [path/to/pixelcast-desktop]
#
# Output:
#   dist/PixelCast-<version>-linux-x64-offline.tar.gz
#   dist/pixelcast_<version>_amd64.deb          (when dpkg-deb is available)

set -euo pipefail

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
VERSION=1.1.3-hotfix
NAME="PixelCast-$VERSION-linux-x64"
BIN=${1:-"$ROOT/desktop/build/pixelcast-desktop"}
OUT=${OUT:-"$ROOT/dist"}
WORK=$(mktemp -d)
STAGE="$WORK/$NAME"
trap 'rm -rf "$WORK"' EXIT

# glibc and the loader stay on the target system. Everything else is bundled.
SKIP_LIBS=" libc.so.6 libm.so.6 libdl.so.2 libpthread.so.0 librt.so.1 libresolv.so.2
 libutil.so.1 libnsl.so.1 libanl.so.1 libthread_db.so.1 libBrokenLocale.so.1
 ld-linux-x86-64.so.2 "

say() { printf '%s\n' "$*" >&2; }

if [ ! -x "$BIN" ]; then
  say "error: $BIN not found or not executable."
  say "Build it first:  bash scripts/build-desktop.sh"
  exit 1
fi

# A bundle without the xcb plugin cannot open a window on Lubuntu.
find_qt_plugins() {
  local core
  core=$(ldd "$BIN" | awk '/libQt6Core\.so\.6 =>/ {print $3; exit}')
  [ -n "$core" ] || return 1
  local plug
  plug=$(CDPATH= cd -- "$(dirname -- "$core")/qt6/plugins" 2>/dev/null && pwd) || return 1
  [ -d "$plug/platforms" ] && printf '%s\n' "$plug"
}

QT_PLUGINS=${QT_PLUGINS:-$(find_qt_plugins || true)}
if [ -z "$QT_PLUGINS" ] || [ ! -f "$QT_PLUGINS/platforms/libqxcb.so" ]; then
  say "error: Qt 6 plugin directory with platforms/libqxcb.so not found."
  say "Set it by hand:  QT_PLUGINS=/usr/lib/x86_64-linux-gnu/qt6/plugins bash $0"
  exit 1
fi

mkdir -p "$STAGE/bin" "$STAGE/lib" "$STAGE/plugins/platforms" "$STAGE/share" "$OUT"

# --- binary ---------------------------------------------------------------
cp -f "$BIN" "$STAGE/bin/pixelcast-desktop"
chmod 755 "$STAGE/bin/pixelcast-desktop"

# --- Qt plugins -----------------------------------------------------------
for plugin in libqxcb.so libqoffscreen.so; do
  cp -f "$QT_PLUGINS/platforms/$plugin" "$STAGE/plugins/platforms/$plugin"
done
if [ -d "$QT_PLUGINS/xcbglintegrations" ]; then
  mkdir -p "$STAGE/plugins/xcbglintegrations"
  cp -f "$QT_PLUGINS"/xcbglintegrations/*.so "$STAGE/plugins/xcbglintegrations/" 2>/dev/null || true
fi

# --- shared libraries -----------------------------------------------------
# ldd lists the transitive closure. The bundle's own lib directory and the
# library path of this build are searched, so Qt plugins resolve their own
# dependencies even when they carry no RUNPATH of their own.
copied=0
unresolved=""
LD_SEARCH="$STAGE/lib${BUNDLE_LD_PATH:+:$BUNDLE_LD_PATH}"
bundle_deps() {
  local file=$1 name arrow path rest out
  out=$(LD_LIBRARY_PATH="$LD_SEARCH" ldd "$file" 2>/dev/null || true)
  while read -r name arrow path rest; do
    [ -n "${name:-}" ] || continue
    case "$name" in
      linux-vdso.so.1) continue ;;
    esac
    if [ "${path:-}" = "not" ]; then
      unresolved="$unresolved $name"
      continue
    fi
    [ -n "${path:-}" ] || continue
    case "$path" in /*) ;; *) continue ;; esac
    [ -f "$path" ] || continue
    case "$SKIP_LIBS" in *" $name "*) continue ;; esac
    [ -e "$STAGE/lib/$name" ] && continue
    cp -Lf "$path" "$STAGE/lib/$name"
    copied=$((copied + 1))
    say "  lib: $name"
  done <<< "$out"
}

for elf in "$STAGE/bin/pixelcast-desktop" "$STAGE"/plugins/platforms/*.so \
           "$STAGE"/plugins/xcbglintegrations/*.so; do
  [ -f "$elf" ] && bundle_deps "$elf"
done

# A plugin or library may pull in a library that the binary does not use.
# Repeat until nothing new arrives.
for _ in 1 2 3; do
  before=$copied
  for lib in "$STAGE"/lib/*.so*; do
    [ -f "$lib" ] && bundle_deps "$lib"
  done
  [ "$copied" -eq "$before" ] && break
done

if [ -n "$unresolved" ]; then
  say "error: unresolved libraries:$unresolved"
  say "Set BUNDLE_LD_PATH to the directory that holds them and run again:"
  say "  BUNDLE_LD_PATH=/usr/lib/x86_64-linux-gnu bash $0"
  exit 1
fi

if [ "$copied" -eq 0 ]; then
  say "error: no libraries collected; the bundle would not be self-contained."
  exit 1
fi

# Drop the build-machine RUNPATH so the copy cannot look outside the bundle.
if command -v patchelf >/dev/null 2>&1; then
  patchelf --set-rpath '$ORIGIN/../lib' "$STAGE/bin/pixelcast-desktop"
fi

# --- launcher -------------------------------------------------------------
cat > "$STAGE/bin/pixelcast" <<'LAUNCHER'
#!/bin/sh
# Start bundled PixelCast Desktop with its private libraries.
SELF=$(readlink -f -- "$0")
DIR=$(dirname -- "$SELF")
LD_LIBRARY_PATH="$DIR/../lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export LD_LIBRARY_PATH
exec "$DIR/pixelcast-desktop" "$@"
LAUNCHER
chmod 755 "$STAGE/bin/pixelcast"

cat > "$STAGE/bin/qt.conf" <<'QTCONF'
[Paths]
Plugins = ../plugins
QTCONF

# --- data files -----------------------------------------------------------
cp -f "$ROOT/desktop/udev/99-pixelcast.rules" "$STAGE/share/99-pixelcast.rules"
cp -f "$ROOT/scripts/install-offline.sh" "$STAGE/install.sh"
chmod 755 "$STAGE/install.sh"

cat > "$STAGE/share/pixelcast.desktop" <<'ENTRY'
[Desktop Entry]
Type=Application
Name=PixelCast Desktop
Comment=Show the Android screen over a USB cable (AOA 2.0)
Exec=/usr/local/bin/pixelcast
Terminal=false
Categories=Utility;AudioVideo;
ENTRY

if [ -f "$ROOT/dist/PixelCast-debug.apk" ]; then
  cp -f "$ROOT/dist/PixelCast-debug.apk" "$STAGE/share/PixelCast-debug.apk"
fi

# --- self-check: every file must resolve from the bundle alone -------
check_bundle() {
  local bad=0 f out
  for f in "$STAGE/bin/pixelcast-desktop" "$STAGE"/plugins/platforms/*.so \
           "$STAGE"/plugins/xcbglintegrations/*.so; do
    [ -f "$f" ] || continue
    out=$(LD_LIBRARY_PATH="$STAGE/lib" ldd "$f" 2>/dev/null | grep 'not found' || true)
    if [ -n "$out" ]; then
      say "error: $f needs libraries that are not bundled:"
      say "$out"
      bad=1
    fi
  done
  [ "$bad" -eq 0 ] || exit 1
  say "self-check passed: all libraries resolve from the bundle"
}
check_bundle

printf 'PixelCast Desktop %s\n' "$VERSION" > "$STAGE/VERSION"

cat > "$STAGE/README-OFFLINE.txt" <<'HELP'
PixelCast Desktop 1.1.3 Hotfix - offline package
=========================================

This package runs without internet. It holds the program, its private
libraries, the Qt X11 plugin, the udev rule and the phone APK.

Target system
  Lubuntu 24.04 (Ubuntu noble) x86_64. The bundled libraries were built
  against glibc 2.39. On an older release, build from source instead.

Install
  tar xzf PixelCast-1.1.3-hotfix-linux-x64-offline.tar.gz
  cd PixelCast-1.1.3-hotfix-linux-x64
  sudo sh install.sh

  Or, with the .deb:
  sudo apt install ./pixelcast_1.1.3-hotfix_amd64.deb

Install places
  /opt/pixelcast            program and libraries
  /usr/local/bin/pixelcast  launcher (install.sh)
  /usr/bin/pixelcast        launcher (the .deb, a link to the same file)
  /usr/share/applications/pixelcast.desktop
  /etc/udev/rules.d/99-pixelcast.rules

Use
  Unplug and replug the USB cable after the install.
  pixelcast --probe         list Google USB devices, no window
  pixelcast                 start the window

Phone app
  share/PixelCast-debug.apk  copy it to the phone and open it there.
                             No network is needed on the phone either.

Uninstall
  sudo rm -rf /opt/pixelcast \
       /usr/local/bin/pixelcast \
       /usr/share/applications/pixelcast.desktop \
       /etc/udev/rules.d/99-pixelcast.rules
  sudo udevadm control --reload-rules

No part of this package downloads anything.
HELP

# --- tar.gz ---------------------------------------------------------------
TARBALL="$OUT/$NAME-offline.tar.gz"
tar -C "$WORK" -czf "$TARBALL" "$NAME"
say "wrote $TARBALL"

# --- .deb -----------------------------------------------------------------
if command -v dpkg-deb >/dev/null 2>&1; then
  DEBROOT="$WORK/deb"
  mkdir -p "$DEBROOT/DEBIAN" "$DEBROOT/opt" "$DEBROOT/usr/bin" "$DEBROOT/usr/share/applications"
  cp -a "$STAGE" "$DEBROOT/opt/pixelcast"
  ln -sf /opt/pixelcast/bin/pixelcast "$DEBROOT/usr/bin/pixelcast"
  # The .deb launcher lives in /usr/bin, so the menu entry must not point at
  # /usr/local/bin (install.sh puts it there, a .deb does not).
  sed 's|^Exec=.*|Exec=/opt/pixelcast/bin/pixelcast|' \
    "$STAGE/share/pixelcast.desktop" \
    > "$DEBROOT/usr/share/applications/pixelcast.desktop"
  sed -i 's|^Exec=.*|Exec=/opt/pixelcast/bin/pixelcast|' \
    "$DEBROOT/opt/pixelcast/share/pixelcast.desktop"
  cat > "$DEBROOT/DEBIAN/control" <<CONTROL
Package: pixelcast
Version: $VERSION
Section: utils
Priority: optional
Architecture: amd64
Depends: libc6 (>= 2.39)
Installed-Size: $(du -sk "$DEBROOT/opt" | cut -f1)
Maintainer: PixelCast <pixelcast@localhost>
Description: Android screen mirroring over USB (AOA 2.0)
 Shows the Android screen in a window. Uses the Android Open Accessory
 protocol on a direct USB cable. No ADB, no root, no network.
CONTROL
  cat > "$DEBROOT/DEBIAN/postinst" <<'POSTINST'
#!/bin/sh
set -e
install -m 644 /opt/pixelcast/share/99-pixelcast.rules /etc/udev/rules.d/99-pixelcast.rules
if command -v udevadm >/dev/null 2>&1; then
  udevadm control --reload-rules || true
  udevadm trigger --subsystem-match=usb --action=change || true
fi
exit 0
POSTINST
  cat > "$DEBROOT/DEBIAN/prerm" <<'PRERM'
#!/bin/sh
set -e
rm -f /etc/udev/rules.d/99-pixelcast.rules
if command -v udevadm >/dev/null 2>&1; then
  udevadm control --reload-rules || true
fi
exit 0
PRERM
  chmod 755 "$DEBROOT/DEBIAN/postinst" "$DEBROOT/DEBIAN/prerm"
  dpkg-deb --build --root-owner-group "$DEBROOT" "$OUT/pixelcast_${VERSION}_amd64.deb" >&2
  say "wrote $OUT/pixelcast_${VERSION}_amd64.deb"
else
  say "dpkg-deb not found; skipped the .deb"
fi

say ""
say "bundle size: $(du -sh "$STAGE" | cut -f1)"
say "tar.gz size: $(du -h "$TARBALL" | cut -f1)"
