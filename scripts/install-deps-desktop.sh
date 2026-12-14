#!/usr/bin/env bash
# Install everything the PixelCast desktop application needs on Lubuntu 22.04/24.04.
# Run with sudo:  sudo bash scripts/install-deps-desktop.sh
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
    qt6-base-dev \
    qt6-base-dev-tools \
    libusb-1.0-0-dev \
    libavcodec-dev \
    libavformat-dev \
    libavutil-dev \
    libswscale-dev \
    libswresample-dev \
    libgl1-mesa-dev \
    ffmpeg

install -m 0644 "${ROOT}/desktop/udev/99-pixelcast.rules" /etc/udev/rules.d/99-pixelcast.rules
udevadm control --reload-rules
udevadm trigger --subsystem-match=usb --action=change || true

echo
echo "Dependencies installed."
echo "udev rule: /etc/udev/rules.d/99-pixelcast.rules"
echo "Unplug and replug the USB cable before the first run."
