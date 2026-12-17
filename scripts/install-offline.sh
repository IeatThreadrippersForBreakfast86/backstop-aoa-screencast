#!/bin/sh
# Install the offline Backstop AOA Screencast Desktop package. Uses no network.
#
#   sudo sh install.sh
#
# Packaging systems can set DESTDIR and PREFIX:
#   DESTDIR=/tmp/root PREFIX=/opt/backstop-aoa-screencast sh install.sh

set -eu

SRC=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
PREFIX=${PREFIX:-/opt/backstop-aoa-screencast}
DESTDIR=${DESTDIR:-}

if [ -z "$DESTDIR" ] && [ "$(id -u)" -ne 0 ]; then
  echo "Run the installer as root:  sudo sh install.sh" >&2
  exit 1
fi

for part in bin lib plugins share; do
  if [ ! -d "$SRC/$part" ]; then
    echo "error: $SRC/$part is missing. Extract the full archive first." >&2
    exit 1
  fi
done

echo "Installing Backstop AOA Screencast to $DESTDIR$PREFIX ..."

# Replace an older copy, keep the directory owned by root.
rm -rf "$DESTDIR$PREFIX"
install -d "$DESTDIR$PREFIX"
cp -a "$SRC/bin" "$SRC/lib" "$SRC/plugins" "$SRC/share" "$DESTDIR$PREFIX/"
chmod 755 "$DESTDIR$PREFIX/bin/backstop-aoa-screencast" \
          "$DESTDIR$PREFIX/bin/backstop-aoa-screencast.bin"
chmod 644 "$DESTDIR$PREFIX/bin/qt.conf" \
          "$DESTDIR$PREFIX/share/99-backstop-aoa-screencast.rules"

install -d "$DESTDIR/usr/local/bin"
ln -sf "$PREFIX/bin/backstop-aoa-screencast" \
       "$DESTDIR/usr/local/bin/backstop-aoa-screencast"

install -d "$DESTDIR/usr/share/applications"
install -m 644 "$SRC/share/backstop-aoa-screencast.desktop" \
  "$DESTDIR/usr/share/applications/backstop-aoa-screencast.desktop"

install -d "$DESTDIR/etc/udev/rules.d"
install -m 644 "$SRC/share/99-backstop-aoa-screencast.rules" \
  "$DESTDIR/etc/udev/rules.d/99-backstop-aoa-screencast.rules"

if [ -z "$DESTDIR" ] && command -v udevadm >/dev/null 2>&1; then
  udevadm control --reload-rules || true
  udevadm trigger --subsystem-match=usb --action=change || true
fi

echo "Done."
echo "  1. Unplug and replug the USB cable, so the udev rule applies."
echo "  2. Run: backstop-aoa-screencast --probe"
echo "  3. Start the window: backstop-aoa-screencast"
echo "  Phone app: $DESTDIR$PREFIX/share/Backstop-AOA-Screencast.apk"
