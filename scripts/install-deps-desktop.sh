#!/usr/bin/env bash
# Install everything Backstop AOA Screencast Desktop needs to build on Debian, Ubuntu
# and Linux Mint (systems that use apt). Run with sudo:  sudo scripts/install-deps-desktop.sh
# On Fedora, Arch, openSUSE, FreeBSD or Windows see docs/INSTALL.md.
#
# FFmpeg is NOT installed from the distribution: Ubuntu's libavcodec is built
# with GPL parts (libx264, libx265, ...). Build the LGPL-only FFmpeg with
# scripts/build-ffmpeg-lgpl.sh instead.
set -euo pipefail

if [[ ${EUID} -ne 0 ]]; then
    echo "Run this script with sudo." >&2
    exit 1
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

apt-get update
apt-get install -y --no-install-recommends \
    build-essential \
    cmake \
    pkg-config \
    curl \
    ca-certificates \
    qt6-base-dev \
    qt6-base-dev-tools \
    libusb-1.0-0-dev \
    libgl1-mesa-dev

install -m 0644 "${ROOT}/desktop/udev/99-backstop-aoa-screencast.rules" \
    /etc/udev/rules.d/99-backstop-aoa-screencast.rules
udevadm control --reload-rules
udevadm trigger --subsystem-match=usb --action=change || true

echo
echo "Build dependencies installed."
echo "Next: bash scripts/build-ffmpeg-lgpl.sh"
echo "      bash scripts/build-desktop.sh"
echo "udev rule: /etc/udev/rules.d/99-backstop-aoa-screencast.rules"
echo "Unplug and replug the USB cable before the first run."
