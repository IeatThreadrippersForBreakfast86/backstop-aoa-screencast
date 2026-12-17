# Installation

Two independent installs: the APK on the phone and the application on the laptop.

## 1. Requirements

Phone:

- Google Pixel 8, Android 8.0 or newer (API 26+). The APK targets API 35.
- A USB-C data cable (not a charge-only cable).
- No developer options, no USB debugging, no root.

Laptop:

- Lubuntu 22.04 or 24.04, x86_64.
- Qt 6 and libusb 1.0 development packages, and an LGPL-only FFmpeg built from source
  with `scripts/build-ffmpeg-lgpl.sh` (do not use Ubuntu's GPL FFmpeg for the package).
- A normal user account that can log in to the desktop session (for the udev ACL).

## 2. Install the desktop dependencies and the udev rule

```bash
cd backstop-aoa-screencast
sudo bash scripts/install-deps-desktop.sh
```

This installs `cmake`, `build-essential`, `pkg-config`, `curl`, `qt6-base-dev`,
`qt6-base-dev-tools`, `libusb-1.0-0-dev` and `libgl1-mesa-dev`, then copies
`desktop/udev/99-backstop-aoa-screencast.rules` to
`/etc/udev/rules.d/99-backstop-aoa-screencast.rules` and reloads udev. FFmpeg is not
installed from the distribution because Ubuntu's libavcodec is built with GPL parts.

The rule gives the user at the current seat access to the phone:

```udev
SUBSYSTEM=="usb", ATTR{idVendor}=="18d1", TAG+="uaccess", MODE="0666"
```

To do it by hand:

```bash
sudo apt install build-essential cmake pkg-config curl qt6-base-dev qt6-base-dev-tools \
    libusb-1.0-0-dev libgl1-mesa-dev
sudo cp desktop/udev/99-backstop-aoa-screencast.rules /etc/udev/rules.d/
sudo udevadm control --reload-rules
sudo udevadm trigger --subsystem-match=usb --action=change
```

Unplug and replug the cable after installing the rule.

## 3. Build the desktop application

```bash
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
```

`build-ffmpeg-lgpl.sh` downloads FFmpeg 6.1.2, checks its SHA-256 and builds it with
`--disable-gpl --disable-nonfree --enable-version3 --disable-everything`, with only the
H.264 decoder, its parser and swscale enabled. The result is LGPL-3.0-or-later and contains
no GPL codec library. It installs into `.ffmpeg/`, which `build-desktop.sh` finds
automatically (or set `FFMPEG_PREFIX`).

The binary is `desktop/build/backstop-aoa-screencast`.

Check that the USB layer works before starting the window:

```bash
desktop/build/backstop-aoa-screencast --probe
```

Expected output with the phone plugged in but not yet switched:

```
Backstop AOA Screencast USB probe
18d1:4ee7  bus 1 address 12  480 Mbit/s (High Speed, USB 2.0)
Accessory: not openable (no AOA accessory found)
```

After the first successful switch the phone shows `18d1:2d00 … [AOA accessory]`.

## 4. Build and install the APK

The project needs JDK 17 and the Android SDK with platform 35 and build-tools 35.0.0.

```bash
export ANDROID_HOME=$HOME/Android/Sdk     # or your SDK location
scripts/build-android.sh
```

Result: `dist/Backstop-AOA-Screencast-debug.apk`.

**Upgrading from PixelCast:** the application ID changed from `com.pixelcast.android`
to `org.backstop.aoascreencast`. Android cannot upgrade across an application ID, so
uninstall the old app first, then install the new APK.

Install it **without ADB**: copy the file to the phone (USB storage, cloud drive, email
attachment), then tap it in the Files app. Android asks to allow installs from that app;
that is the standard “Install unknown apps” permission. The app installs as a normal APK
(`org.backstop.aoascreencast`).

For a signed release APK, create your own keystore and add a signing config to
`android/app/build.gradle.kts`, then run:

```bash
cd android && ./gradlew assembleRelease
```

No debug certificate is used.

## 5. First connection

1. Start `desktop/build/backstop-aoa-screencast`.
   The window shows `Waiting for the phone over USB`.
2. Plug the USB cable into the laptop. Keep the phone unlocked.
3. The desktop sends the AOA switch. The phone changes USB mode and Android asks which app
   should open the accessory. Choose **Backstop AOA Screencast** and allow it. This is the Android USB
   accessory dialog; it is not a Backstop AOA Screencast pairing step.
4. The desktop window changes to `Connected to …`.
5. On the phone, press **Start Casting** and accept the screen capture dialog.
6. The image appears. `Live` is shown in the window.

If the phone is locked or the screen is off, the desktop shows `Waiting`. Start the phone UI
once, then press Start Casting.

## 6. In a restricted secondary profile

Install the APK inside the profile where you want to mirror. Launch it there. The accessory
dialog and the screen capture dialog appear inside that profile.

If the profile's device policy blocks MediaProjection, the phone UI shows the exact error
from Android (`SecurityException` / “Screen capture permission was not granted”) and no
video is sent. There is no supported way for an app to bypass that policy.

## 7. Install on a laptop with no internet

This path installs the program without `apt-get` and without the Qt, FFmpeg or libusb
development packages. Build the package on a machine that has them:

```bash
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
bash scripts/make-offline-bundle.sh
```

Two files appear in `dist/`: `Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz` and
`backstop-aoa-screencast_1.2.0_amd64.deb`. Copy one of them to the laptop with a USB stick.

Archive:

```bash
tar xzf Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz
cd Backstop-AOA-Screencast-1.2.0-linux-x64
sudo sh install.sh
```

Debian package:

```bash
sudo apt install ./backstop-aoa-screencast_1.2.0_amd64.deb
# or: sudo dpkg -i backstop-aoa-screencast_1.2.0_amd64.deb
```

Both install the same files:

| Path | Content |
| --- | --- |
| `/opt/backstop-aoa-screencast` | Program, private libraries, Qt plugins, udev rule, APK, licenses |
| `/usr/local/bin/backstop-aoa-screencast` | Launcher that sets the private library path |
| `/usr/share/applications/backstop-aoa-screencast.desktop` | Menu entry |
| `/etc/udev/rules.d/99-backstop-aoa-screencast.rules` | USB access rule |

Unplug and replug the cable after the install, then run `backstop-aoa-screencast --probe`.

The package needs Lubuntu 24.04 x86_64 (glibc 2.39). It downloads nothing at install time
and nothing at run time. The phone APK inside the archive installs the same way as in
section 4.

## 8. Uninstall

```bash
sudo rm /etc/udev/rules.d/99-backstop-aoa-screencast.rules
sudo udevadm control --reload-rules
```

Remove the APK with the normal Android app settings, and delete `desktop/build`.
