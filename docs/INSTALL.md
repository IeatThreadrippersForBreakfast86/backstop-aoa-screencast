# Installation

Two independent installs: the APK on the phone and the receiver program on the
computer.

## 1. Requirements

Phone:

- Google Pixel 8, Android 8.0 or newer (API 26+). The APK targets API 35.
- A USB-C data cable (not a charge-only cable).
- No developer options, no USB debugging, no root.

Receiver computer:

| System | Status |
| --- | --- |
| Windows 10, Windows 11 | Supported, x64. Build with MSYS2. Needs the WinUSB driver with Zadig once per PC (see section 3). |
| Ubuntu 22.04, 24.04 and newer | Supported, x64. The prebuilt package needs Ubuntu 24.04 or newer (glibc 2.39). On 22.04 build from source (section 2). |
| Debian 12, 13 and newer | Supported. The prebuilt package needs Debian 13 or newer. On Debian 12 build from source (section 2). |
| Linux Mint 21, 22 and newer | Supported. The prebuilt package needs Linux Mint 22 or newer. On Mint 21 build from source (section 2). |
| Other Linux distributions | Supported from source with Qt 6.2+, libusb 1.0 and FFmpeg (section 4). |
| FreeBSD and other Unix-like systems | Supported from source when Qt 6 Widgets, libusb 1.0 and a C compiler are available (section 4). |
| macOS | Not supported. |

The receiver needs no internet at run time. The build steps download FFmpeg
source, Qt and libusb packages; they need internet once, or copy the files from
another machine.

## 2. Ubuntu, Debian and Linux Mint (apt)

These steps work on Ubuntu 22.04/24.04 and newer, Debian 12/13 and newer, and
Linux Mint 21/22 and newer. Debian 12 and Mint 21 ship Qt 6.2, which is enough
to build from source.

```bash
cd backstop-aoa-screencast
sudo bash scripts/install-deps-desktop.sh
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
```

`install-deps-desktop.sh` installs `cmake`, `build-essential`, `pkg-config`,
`curl`, `qt6-base-dev`, `qt6-base-dev-tools`, `libusb-1.0-0-dev` and
`libgl1-mesa-dev`, then copies `desktop/udev/99-backstop-aoa-screencast.rules`
to `/etc/udev/rules.d/99-backstop-aoa-screencast.rules` and reloads udev. FFmpeg
is not installed from the distribution because Debian/Ubuntu's libavcodec is
built with GPL parts.

To install the udev rule by hand:

```bash
sudo apt install build-essential cmake pkg-config curl qt6-base-dev qt6-base-dev-tools \
    libusb-1.0-0-dev libgl1-mesa-dev
sudo cp desktop/udev/99-backstop-aoa-screencast.rules /etc/udev/rules.d/
sudo udevadm control --reload-rules
sudo udevadm trigger --subsystem-match=usb --action=change
```

Unplug and replug the cable after installing the rule.

The rule gives the user at the current seat access to the phone:

```udev
SUBSYSTEM=="usb", ATTR{idVendor}=="18d1", TAG+="uaccess", MODE="0666"
```

The rule is the same on every Linux distribution that uses udev (and on
systemd-logind desktops). On a distribution without udev, either run the
receiver as root or give your user read/write access to the USB device with
the method of that system.

### Build FFmpeg (LGPL)

```bash
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
```

`build-ffmpeg-lgpl.sh` downloads FFmpeg 6.1.2, checks its SHA-256 and builds it
with `--disable-gpl --disable-nonfree --enable-version3 --disable-everything`,
with only the H.264 decoder, its parser and swscale enabled. The result is
LGPL-3.0-or-later and contains no GPL codec library. It installs into `.ffmpeg/`,
which `build-desktop.sh` finds automatically (or set `FFMPEG_PREFIX`).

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

## 3. Windows 10 and Windows 11

Windows 10 and Windows 11 (x64) are supported as receivers. The build uses
MSYS2 with MinGW-w64 and Qt 6.

### Build

1. Install MSYS2 from https://www.msys2.org and open **MSYS2 UCRT64**.
   (If MSYS2 is already installed, run `pacman -Syu` once and reopen the shell.)
2. Get this repository (download the ZIP from GitHub and extract it, or clone
   it with Git).
3. In the UCRT64 shell, go to the repository folder and run:

```bash
bash scripts/install-deps-desktop-msys2.sh
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
```

The first script installs `make`, `curl`, `tar`, `zip`,
`mingw-w64-ucrt-x86_64-gcc`, `cmake`, `pkgconf`, `qt6-base` and `libusb`.
FFmpeg is built from source as LGPL-3.0-or-later, without GPL parts, into
`.ffmpeg/` (DLLs in `.ffmpeg/bin`).

Check the binary from the UCRT64 shell:

```bash
export PATH="$PWD/.ffmpeg/bin:$PATH"
./desktop/build/backstop-aoa-screencast.exe --version
./desktop/build/backstop-aoa-screencast.exe --probe
```

To make a portable folder and zip that holds all needed DLLs, licenses and the
phone APK:

```bash
bash scripts/make-windows-bundle.sh
```

Result: `dist/Backstop-AOA-Screencast-1.2.0-windows-x64.zip`. Extract it on the
Windows PC and run `backstop-aoa-screencast.exe` from the folder. The console
window shows diagnostics; keep it open while casting. The program is not
code-signed, so Windows SmartScreen may ask for confirmation the first time.

The GitHub Actions workflow `.github/workflows/windows-build.yml` builds the
Windows binary, runs `--version` and `--probe`, and uploads the zip as an
artifact on every push that touches the desktop code.

### Install the WinUSB driver with Zadig (once per Windows PC)

Windows has no built-in driver for the Android Open Accessory interface.
Backstop uses libusb, which on Windows talks to the device through WinUSB.
Install WinUSB in two steps, because the phone has two USB identities (normal
mode and accessory mode):

1. Plug the phone in, unlock it and set the USB preference to **File transfer**.
2. Download Zadig from https://zadig.akeo.ie and run it. Enable **Options →
   List All Devices**. Select the phone (vendor `18d1`, for example `18d1:4ee7`
   or `Android`). Set the target driver to **WinUSB** and click **Install
   Driver** (or **Replace Driver**).
3. Start `backstop-aoa-screencast.exe` from the extracted folder. It asks the
   phone to switch to accessory mode. Windows has no driver for the new
   device yet, so the window shows `found an AOA accessory but cannot open it;
   install the WinUSB driver for the phone with Zadig`. Keep the window open:
   the phone stays in accessory mode while it runs.
4. Open Zadig again. Select the **Backstop AOA Screencast** accessory
   (`18d1:2d00`; Windows may also list it as an unknown USB device) and install
   **WinUSB** for it too.
5. The window changes to `Connected`. On the phone, allow the Android USB
   accessory dialog and press **Start Casting**.

After both hardware IDs have WinUSB bound, later plugs need no Zadig step.
Replacing the driver removes normal MTP/ADB access for that phone identity on
this PC. To undo it, open Device Manager, right-click the device, choose
**Uninstall device** and reconnect the phone.

Each Windows PC needs this one-time driver step. The portable zip does not
contain a driver and does not install one.

## 4. Other Linux distributions and BSD

Install Qt 6 Widgets, libusb 1.0, CMake and a C++17 compiler. FFmpeg must be
built with `scripts/build-ffmpeg-lgpl.sh` so the package keeps only LGPL parts.

| System | Packages |
| --- | --- |
| Fedora | `sudo dnf install gcc-c++ cmake pkgconf-pkg-config curl qt6-qtbase-devel libusb1-devel mesa-libGL-devel` |
| Arch Linux, Manjaro | `sudo pacman -S --needed base-devel cmake pkgconf curl qt6-base libusb` |
| openSUSE | `sudo zypper install gcc-c++ cmake pkgconf-pkg-config curl qt6-base-devel libusb-1_0-devel Mesa-libGL-devel` |
| FreeBSD | `sudo pkg install cmake pkgconf curl qt6-base libusb` |

Then:

```bash
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
```

On FreeBSD, set a C compiler if `gcc` is not installed:

```bash
CC=cc bash scripts/build-ffmpeg-lgpl.sh
```

On Linux, install the udev rule if the system uses udev:

```bash
sudo cp desktop/udev/99-backstop-aoa-screencast.rules /etc/udev/rules.d/
sudo udevadm control --reload-rules
```

On FreeBSD and other BSD systems there is no udev rule. Run the receiver as
root, or add a devfs rule that gives your user read/write access to
`/dev/ugen*`.

## 5. Build and install the APK

The project needs JDK 17 and the Android SDK with platform 35 and build-tools 35.0.0.
This works on Windows, Linux and BSD.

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

## 6. First connection

1. Start the receiver window.
   The window shows `Waiting for the phone over USB`.
2. Plug the USB cable into the computer. Keep the phone unlocked.
3. The receiver sends the AOA switch. The phone changes USB mode and Android asks which app
   should open the accessory. Choose **Backstop AOA Screencast** and allow it. This is the Android USB
   accessory dialog; it is not a Backstop AOA Screencast pairing step.
4. The receiver window changes to `Connected to …`.
5. On the phone, press **Start Casting** and accept the screen capture dialog.
6. The image appears. `Live` is shown in the window.

If the phone is locked or the screen is off, the receiver shows `Waiting`. Start the phone UI
once, then press Start Casting.

On Windows, complete the WinUSB driver setup in section 3 before this step.

## 7. In a restricted secondary profile

Install the APK inside the profile where you want to mirror. Launch it there. The accessory
dialog and the screen capture dialog appear inside that profile.

If the profile's device policy blocks MediaProjection, the phone UI shows the exact error
from Android (`SecurityException` / “Screen capture permission was not granted”) and no
video is sent. There is no supported way for an app to bypass that policy.

## 8. Install on a computer with no internet

### Linux offline package

Build the package on a machine that has the build dependencies:

```bash
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
bash scripts/make-offline-bundle.sh
```

Two files appear in `dist/`: `Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz` and
`backstop-aoa-screencast_1.2.0_amd64.deb`. Copy one of them to the computer with a USB stick.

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

The prebuilt package was built on Ubuntu 24.04 x86_64, so it needs glibc 2.39. It runs on
Ubuntu 24.04 and newer, Linux Mint 22 and newer, and Debian 13 and newer. On Ubuntu 22.04,
Debian 12 or Linux Mint 21, build from source with section 2 instead. It downloads nothing
at install time and nothing at run time. The phone APK inside the archive installs the same
way as in section 5.

### Windows offline folder

Run `bash scripts/make-windows-bundle.sh` in the MSYS2 UCRT64 shell (section 3). Copy
`dist/Backstop-AOA-Screencast-1.2.0-windows-x64.zip` to the Windows PC, extract it and
follow the Zadig steps in section 3 once per PC. Nothing downloads at run time.

## 9. Uninstall

Linux:

```bash
sudo rm /etc/udev/rules.d/99-backstop-aoa-screencast.rules
sudo udevadm control --reload-rules
```

Windows: delete the extracted folder. To undo the driver change, open Device Manager,
right-click the phone or the accessory and choose **Uninstall device**.

Remove the APK with the normal Android app settings. Delete `desktop/build` to remove
the build output.
