# Backstop AOA Screencast — Android screen mirroring over USB (AOA 2.0)

Backstop AOA Screencast shows the screen of a Google Pixel 8 in a window on a Lubuntu laptop. The only
transport is a direct USB cable using Android Open Accessory Protocol (AOA) 2.0.

No ADB. No USB debugging. No root. No Wi-Fi. No USB tethering. No internet. No accounts,
pairing codes, PINs, QR codes or certificates. The physical USB connection is the only link
authorization. Android's own MediaProjection consent dialog and its USB accessory dialog are
the only prompts. They belong to Android; Backstop AOA Screencast adds no authentication of its own.

## Two applications

| Part | Path | Stack |
| --- | --- | --- |
| Android app | `android/` | Kotlin, MediaProjection, MediaCodec H.264, USB accessory API |
| Desktop app | `desktop/` | C++17, Qt 6 Widgets, libusb 1.0, FFmpeg (libavcodec/libswscale) |

Download page: https://pixelcast-downloads-h7h0jt.freebuff.site
The site source is in [site/](site/README.md).

The wire protocol is specified in [docs/PROTOCOL.md](docs/PROTOCOL.md).
Install steps: [docs/INSTALL.md](docs/INSTALL.md).
Problems: [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md).
F-Droid build notes: [docs/FDROID.md](docs/FDROID.md).
License and third-party notices: [licenses/README.md](licenses/README.md).

- Android application ID: `org.backstop.aoascreencast` (stable; F-Droid uses it)
- Version: 1.2.0 (phone versionCode 6, laptop 1.2.0)
- License: GPL-3.0-or-later

**Upgrading from PixelCast:** the application ID changed from `com.pixelcast.android`
to `org.backstop.aoascreencast`. Android cannot upgrade across an application ID, so
uninstall the old PixelCast app on the phone first, then install the new APK. The laptop
package has new paths too: remove the old `/opt/pixelcast` install (see
[docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md)) before installing 1.2.0.

## How the connection works

1. The USB cable connects the phone and the laptop. The laptop is the USB **host**; the
   phone is the USB **device**.
2. `Backstop AOA Screencast Desktop` finds the phone (Google vendor id `0x18D1`) and sends the three AOA
   control requests: `GET_PROTOCOL (51)`, `SEND_STRING (52)` for the five accessory strings,
   then `ACCESSORY_START (53)`.
3. The phone leaves its normal USB mode and re-enumerates as an AOA accessory
   (vendor `0x18D1`, product `0x2D00`…`0x2D05`).
4. Android starts the Backstop AOA Screencast activity for that accessory and asks the user to allow
   Backstop AOA Screencast to use it. That dialog belongs to Android, not to Backstop AOA Screencast, and the permission
   belongs to the attachment: after a replug Android asks again. No code is exchanged.
5. The desktop claims the vendor-specific interface and starts bulk transfers on the two
   endpoints. `HELLO` → `HELLO_ACK` completes the negotiation. No credentials are exchanged.
6. The user presses **Start Casting**, accepts the system screen-capture dialog, and the
   H.264 stream starts. The desktop decodes with FFmpeg and paints the frames.

On cable removal the phone stops capture and releases the projection, the desktop closes the
device and keeps scanning. Plug the cable in again: the desktop switches the phone back to
accessory mode by itself and the window shows the connection state. Press Start Casting to
resume the video.

## What was verified, and what needs the phone

Verified in this repository:

- The desktop application compiles with Qt 6.4 and libusb 1.0.27 from the Lubuntu/Ubuntu
  24.04 packages, and with FFmpeg 6.1.2 built from source by
  `scripts/build-ffmpeg-lgpl.sh` (LGPL-3.0-or-later, no GPL parts).
- The desktop application starts (Qt offscreen platform), initialises libusb, reports no
  device and exits cleanly with `--probe`/`--version`.
- The Android application assembles into a debug APK with Gradle 8.9, AGP 8.7.3,
  compileSdk 35, minSdk 26.
- The offline package works with an empty environment and no system Qt, FFmpeg or libusb:
  `--version`, `--probe` and the window start from the extracted archive, the Qt X11 plugin
  loads from the bundle, its installer completed into a staging root, and `dpkg-deb`
  accepted the `.deb`.

Not verified here, because no phone or USB hardware is attached to the build machine:

- The real AOA switch on the Pixel 8, the accessory handshake, and end-to-end video.
  Your note that this Pixel answers AOA `GET_PROTOCOL` with version 2 and that Lubuntu
  enumerates it as an accessory matches exactly what this code requires, but the code path
  itself has not been run against your device here.

## Quick start

```bash
# 1. Desktop dependencies, LGPL FFmpeg, build, udev rule (sudo once)
sudo bash scripts/install-deps-desktop.sh
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh

# 2. Android APK (JDK 17 + Android SDK platform 35)
ANDROID_HOME=$HOME/Android/Sdk bash scripts/build-android.sh
#    Copy dist/Backstop-AOA-Screencast-debug.apk to the phone with any normal APK installer.

# 3. Run
desktop/build/backstop-aoa-screencast
```

Then: connect the cable, wait for “Connected”, press **Start Casting** on the phone, and
accept Android's screen capture dialog.

## Stream presets

The phone UI offers a longest-edge preset (1920, 1600, 1280 or the native display size),
30/60/90 fps and 15–30 Mbit/s. On the Pixel 8's 20:9 portrait screen the default 1920 preset
codes 862×1920: a literal 1920×1080 frame would letterbox a portrait screen, so Backstop AOA Screencast
keeps the display aspect ratio and fixes the longest edge instead.

## Landscape

Turn the phone while casting and the stream follows it. The same 1920 preset codes 1920×862
in landscape, so a landscape video fills the frame instead of sitting in black bars. The
phone rebuilds the encoder at the new shape and sends a new `CONFIG`; the desktop reopens
its decoder and sizes its window to the new shape inside the laptop screen. Rotation back to
portrait works the same way. Nothing is stored: the projection consent stays valid for the
whole session.

The desktop window always fits the screen: it opens at the largest size the usable screen
area allows for the phone's shape, centred, and it does that again after a rotation. The
mirrored picture fills the rest of the window and keeps its aspect ratio when you drag the
window edge. F11 is fullscreen.

Android 14 allows one `createVirtualDisplay()` call per projection, so the phone keeps its
virtual display and calls `resize()` and `setSurface()` on it. Asking for a second virtual
display would end the capture and need a new consent dialog.

## Offline install (no internet)

The laptop needs no internet to install or to run Backstop AOA Screencast. Build one package on a machine
that has the dependencies, then copy that single file to the laptop.

```bash
bash scripts/build-ffmpeg-lgpl.sh
bash scripts/build-desktop.sh
bash scripts/make-offline-bundle.sh
```

`build-ffmpeg-lgpl.sh` builds FFmpeg 6.1.2 from source with `--disable-gpl
--disable-nonfree --enable-version3` and only the H.264 decoder and swscale enabled, so
no GPL-only codec library (libx264, libx265, ...) is needed or shipped. The bundle script
refuses to package such a library.

The bundle script writes two packages to `dist/`:

| File | Use |
| --- | --- |
| `Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz` | Archive: extract it, then run its `install.sh` |
| `backstop-aoa-screencast_1.2.0_amd64.deb` | Debian package for `apt` or `dpkg` |

On the laptop:

```bash
tar xzf Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz
cd Backstop-AOA-Screencast-1.2.0-linux-x64
sudo sh install.sh
# or: sudo apt install ./backstop-aoa-screencast_1.2.0_amd64.deb
```

`install.sh` copies the program to `/opt/backstop-aoa-screencast`, puts the launcher at
`/usr/local/bin/backstop-aoa-screencast`, adds a menu entry and installs the udev rule. The `.deb` does
the same, but its launcher is `/usr/bin/backstop-aoa-screencast`; in both cases the command is
`backstop-aoa-screencast`, and the menu entry calls `/opt/backstop-aoa-screencast/bin/backstop-aoa-screencast` directly. The archive holds
the program, every shared library it needs (Qt 6, the LGPL FFmpeg build, libusb and their
dependencies), the Qt X11 and offscreen platform plugins, the APK for the phone, and the
license texts in `share/licenses/`. No step downloads anything. No GPL-only codec library
is included.

A small launcher sets the private library path, and a `qt.conf` file points Qt at the
bundled plugins, so the Qt version of the laptop does not matter.

The package targets Lubuntu 24.04 x86_64: the bundled libraries need glibc 2.39. On 22.04,
build from source with `scripts/build-desktop.sh` instead.

The phone side is offline already: the APK asks for no internet permission, and you can
install it from any file manager.

## Limits that come from the platform

These are properties of Android, AOA and MediaProjection. They are not shortcuts in this
implementation.

1. **AOA accessory mode is USB 2.0 High Speed.** When a phone switches to accessory mode it
   exposes a single High Speed configuration; SuperSpeed is not available to accessories.
   The desktop reports the speed that `libusb_get_device_speed()` actually returns for the
   accessory, and measures the real byte rate. Expect roughly 20–35 MB/s of bulk throughput;
   30 Mbit/s video needs about 4 MB/s, so the encoder settings fit comfortably.
2. **Only the USB host can switch a phone into accessory mode.** An app on the phone cannot
   do it, and there is no API for it. That is why the desktop application performs the AOA
   switch. It also means the two programs cannot be tested independently of a host.
3. **MediaProjection consent cannot be stored.** Every session needs the system dialog.
   Backstop AOA Screencast never keeps a projection token.
4. **Android's USB permission dialog is a system prompt.** It is granted to the app for the
   attached accessory and expires when the accessory detaches. It is not a pairing code and
   Backstop AOA Screencast cannot bypass it without developer options.
5. **One virtual display per projection (Android 14).** A second `createVirtualDisplay()`
   call stops the capture, so Backstop AOA Screencast resizes the display it already has when the phone
   rotates. That is also why the rotation needs no new consent dialog.
6. **A restricted secondary profile can block screen capture.** If the profile's device
   policy forbids MediaProjection, Android returns an error. Backstop AOA Screencast displays the system
   message and does not pretend to stream.
7. **AOA replaces MTP/ADB on that cable.** Cellular data is unaffected: Backstop AOA Screencast opens no
   sockets, no Wi-Fi and no internet connection.

## Repository layout

```
android/                 Android Studio / Gradle project (Kotlin, no AndroidX needed)
  app/src/main/java/org/backstop/aoascreencast/
    MainActivity.kt      UI, USB permission, MediaProjection consent, settings
    CaptureService.kt    Foreground service: projection, virtual display, encoder, stats
    VideoEncoder.kt      MediaCodec H.264 surface encoder, zero-copy output buffers
    AoaTransport.kt      Accessory open/close, reader/writer threads, framing
    Protocol.kt          Wire format helpers, CRC32, message builders
    Link.kt              Process-wide USB link singleton
desktop/                 CMake project (C++17)
  src/UsbAoa.cpp         AOA host: switch, claim, endpoints, speed
  src/CastSession.cpp    Async bulk IN, protocol, stats, clock sync, reconnection
  src/H264Decoder.cpp    FFmpeg decoder, BT.709 limited → RGB
  src/MainWindow.cpp     Qt 6 window, status, controls
  udev/99-backstop-aoa-screencast.rules
docs/                    Protocol, installation, troubleshooting, F-Droid notes
fastlane/metadata/android/en-US/  F-Droid / Play-style store metadata
licenses/                Third-party license texts, notices and package copyrights
scripts/                 Dependency, build, FFmpeg and offline package helpers
site/                    Download site source
```

## F-Droid

The Android app is built by F-Droid from this public repository. It uses only Android
platform APIs and the Kotlin standard library: no AndroidX, no Google Play services, no
proprietary blobs, no prebuilt jars (only the standard Gradle 8.9 wrapper
`android/gradle/wrapper/gradle-wrapper.jar`, which F-Droid accepts), and no network
permission. The build recipe, app ID, version and metadata are described in
[docs/FDROID.md](docs/FDROID.md). Store texts are in `fastlane/metadata/android/en-US/`.

## License

Backstop AOA Screencast is licensed under **GPL-3.0-or-later**. See [LICENSE](LICENSE).

The laptop package ships third-party libraries under LGPL-3.0, LGPL-2.1, MIT, BSD,
Apache-2.0, MPL, FreeType, ICU, zlib and the GCC runtime exception. License texts,
notices (including the Qt relink/replace notice and the FFmpeg LGPL build flags) and
Debian copyright files are in [licenses/](licenses/README.md). The project license
GPL-3.0-or-later is compatible with all of them. No GPL-only codec library is shipped.
