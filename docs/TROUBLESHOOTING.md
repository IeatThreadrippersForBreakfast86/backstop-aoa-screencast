# Troubleshooting

Start with the probe. It needs no display and no phone app:

```bash
# Linux
desktop/build/backstop-aoa-screencast --probe

# Windows, in the MSYS2 MINGW64 shell after building
export PATH="$PWD/.ffmpeg/bin:$PATH"
./desktop/build/backstop-aoa-screencast.exe --probe
```

It lists every Google USB device with its speed, then tries to open an accessory interface.

## Desktop says “Waiting for the phone over USB”

1. The phone is not in accessory mode. The desktop performs the switch itself every 5
   seconds; check that the phone is unlocked.
2. `--probe` shows no device at all:
   - Try another cable. Many USB-C cables have power wires only.
   - Try another port. Prefer a port on the computer, not a hub.
   - On Linux, `lsusb | grep 18d1` must show a line. If it does not, the kernel does not see the
     phone and nothing in Backstop AOA Screencast can help.
   - On Windows, open Device Manager and look under USB devices. An unknown device with a
     yellow mark means Windows has no driver for it yet (see the Windows section below).
3. `--probe` shows `18d1:4ee7` (normal mode) but the switch keeps failing:
   - Set the phone's USB preference to **File transfer / Android Auto**. In “No data
     transfer” or “Charging only” the phone rejects the AOA vendor requests.
   - On Linux, `Accessory: not openable (…LIBUSB_ERROR_ACCESS)` means permissions: install
     `desktop/udev/99-backstop-aoa-screencast.rules`, reload udev, unplug and replug. Confirm your user is
     at the active seat (`loginctl show-session $(loginctl | awk '/'"$USER"'/{print $1; exit}') -p Active`).
   - On Windows, `cannot open the phone; install the WinUSB driver for the phone with Zadig`
     means the WinUSB driver is not bound to the phone in normal mode. See the Windows
     section below.
   - `GET_PROTOCOL failed` with `LIBUSB_ERROR_PIPE` means the phone refused AOA. Change the
     USB preference as above and replug.

## Windows: driver and window problems

Windows needs the WinUSB driver from Zadig for both phone identities: the normal
phone (`18d1:4ee7` or similar) and the accessory (`18d1:2d00`). Follow
[docs/INSTALL.md](docs/INSTALL.md) section 3.

- **`cannot open the phone; install the WinUSB driver for the phone with Zadig`**: run
  Zadig with the phone in **File transfer** mode, select the phone, install **WinUSB**,
  then start the receiver again.
- **`found an AOA accessory but cannot open it; install the WinUSB driver for the phone
  with Zadig`**: the first driver is in place and the phone switched to accessory mode
  (`18d1:2d00`). Keep the receiver window open, open Zadig again, select
  **Backstop AOA Screencast** (`18d1:2d00`) and install **WinUSB** for it. The receiver
  picks it up within a few seconds.
- **Windows asks before running the program**: the build is not code-signed. Choose
  **More info → Run anyway**, or build the program yourself from source.
- **A console window stays open**: that is normal for the Windows build. It shows the
  status and any USB error; keep it open while casting.
- **The phone no longer appears in File Explorer**: replacing the driver removes MTP
  access for that phone identity on this PC. Open Device Manager, right-click the phone or
  the accessory, choose **Uninstall device**, then reconnect the phone to restore the
  Windows driver.
- **Nothing works after installing the first driver, before the second**: the phone stays
  in accessory mode while the receiver is open. Finish the second Zadig step before
  closing the receiver.

## “Accessory: 18d1:2d00 … [AOA accessory]” but no video

- Open Backstop AOA Screencast on the phone. Android only gives the accessory file descriptor to an app,
  and until that app opens it the IN endpoint returns no data. The desktop repeats `HELLO`
  every 500 ms, so the session starts as soon as the app opens.
- In a secondary profile, check that the APK is installed **in that profile**. Apps in the
  owner profile cannot see the accessory attachment of another profile.
- If the desktop shows `Connected to …` and the phone shows `USB accessory: Connected`, but
  `Capture` stays `Idle`, press **Start Casting** and accept the Android dialog. The desktop
  shows the phone's `CONFIG` only after the encoder starts.

## Phone shows “Permission needed”

This is Android's USB accessory dialog. Choose Backstop AOA Screencast. This dialog exists because the
accessory interface is a privileged device; no app can bypass it without developer options.
It is not a Backstop AOA Screencast pairing step, and there is no code to type.

If the dialog does not appear, open the notification shade or replug the cable. If the user
previously pressed “Deny”, replug the cable; Android asks again for the new attachment.

## Phone shows a red error after Start Casting

Backstop AOA Screencast shows the exact system message. Common causes:

| Message | Cause | Action |
| --- | --- | --- |
| `SecurityException` / `Cannot start screen capture` | The profile's device policy blocks MediaProjection, or the projection token is stale | Try in the owner profile, or ask the administrator to allow screen capture |
| `Encoder start failed` | The encoder rejected the size, frame rate or bitrate | Choose 1280 long edge and 30 fps, then retry |
| `USB accessory link is not open` | The desktop side closed or the accessory detached | Replug, wait for `Connected`, start again |
| `Screen capture permission denied` | The dialog was cancelled | Press Start Casting again |

The app never shows a fake “casting” state. If capture fails, the session ends.

## 90 fps is rejected

Many H.264 encoders on Android accept at most 60 fps for 1080p-class surfaces. Backstop AOA Screencast
reports the encoder error instead of silently changing the setting. Use 60 fps.

## Rotating the phone

Turn the phone while casting. The picture follows the new shape in about a second: the phone
builds a new encoder at the new size, sends a new `CONFIG`, and the desktop reopens its
decoder and sizes its window to the new shape inside the laptop screen. Android's screen
capture permission is not asked again.

- Nothing happens, or the picture keeps the old shape: the phone has **auto-rotate** off,
  or the app that shows the video stays in portrait. Backstop AOA Screencast follows the phone, it does
  not force an orientation. Check the `Capture` line in the phone UI for the coded size,
  for example `1920×864` in landscape.
- A short freeze of about half a second at the turn is expected: the encoder is rebuilt.
- If the new encoder fails during the turn, the phone builds another one at the new shape and
  keeps the screen capture running. If the encoder fails a few times in a row, the session
  ends and the phone UI shows the reason.
- If the new size cannot be set up, the phone keeps the old picture and tries again, then
  leaves a warning in the app text.
- If the desktop rejects the first decoder setup for the new shape, it waits for the next
  keyframe, which carries the setup data again, and asks the phone for one. The picture
  comes back without reconnecting.
- A screen capture error reads `Screen capture stopped by Android`; reconnecting needs a new
  capture dialog. Android stops the capture when the user stops it from the status bar,
  when the phone screen locks, or when another app starts a screen capture.

## The desktop window is too small or too big

The window sizes itself to the computer screen: the whole window always fits inside the usable
area of the screen (without the taskbar), and the mirrored picture gets as much of that area
as its shape allows. It repeats this after every rotation, because a landscape phone needs a
wide window. The window frame is centred on the screen each time it sizes itself, and a check
right after the window manager has placed the window pulls it back inside if an edge left the
screen. The window title shows the receiver version, `Backstop AOA Screencast 1.2.0`. Press F11
for fullscreen, which ignores the phone shape, or drag the window edge; the picture always
keeps its aspect ratio.

If the window is still small, check the screen area that the window manager gives to
applications: `xdpyinfo | grep dimensions` and `xrandr` show the real resolution. A screen
with 768 lines leaves about 500 lines for a portrait phone after the status bar and the
controls.

## The computer screen goes dark while I watch

On Windows 10/11, Backstop AOA Screencast calls `SetThreadExecutionState` with
`ES_DISPLAY_REQUIRED` and `ES_SYSTEM_REQUIRED` while its window is open, and releases
the request when the window closes.

On Linux and BSD, Backstop AOA Screencast asks the desktop to keep the screen on while
its window is open. It sends an inhibit request to the desktop screensaver on the
session bus (`org.freedesktop.ScreenSaver`, when Qt D-Bus is available), takes an idle
lock through `systemd-inhibit`, and calls `xscreensaver-command --deactivate` every
25 seconds. On desktops whose xscreensaver uses `xscreensaver-systemd`, the inhibit
request is answered. When the window closes, Backstop AOA Screencast releases the locks
and the normal screen settings apply again.

If the screen still goes dark, the screensaver in use may not listen to these requests.
Open the desktop's screensaver or power settings and disable automatic blanking or
sleep while you watch. On Linux, check the D-Bus name with
`busctl --user list | grep ScreenSaver`; a running service is listed as
`org.freedesktop.ScreenSaver`.

## The phone still behaves like the old version

The phone UI shows the app version under the title, for example
`USB screen mirroring · AOA 2.0 · v1.2.0`, and the desktop header shows `app 1.2.0`. If the
numbers differ, copy the new APK to the phone again and install it over the old one. The
Android package installer keeps the old version when the file was cached by the browser;
the download page uses a file name with the version in it for that reason.

## Image is black, frozen or has colour bands

- Black with `Live` status: the phone screen is off, or the captured app uses FLAG_SECURE
  (for example some banking apps). MediaProjection cannot capture secure windows.
- Frozen: check the dropped-frame counter in the phone's Statistics card. A large number
  means the USB link is slower than the selected bitrate. Lower the bitrate to 15 Mbit/s or
  use 1280 long edge.
- Wrong colours: the desktop converts BT.709 limited range to RGB, which matches MediaCodec
  output. If a vendor encoder tags BT.601, FFmpeg reports it and the desktop switches to
  BT.601 automatically. Report a screenshot if a stream still looks wrong.

## Latency is high

The latency value is an estimate from the phone's capture timestamp and a clock-offset
estimate from `PING`/`PONG`; it includes encode, USB, decode and paint.

- 40–80 ms is normal for 1080p60 over High Speed USB.
- 100 ms or more usually means the encoder is buffering. Confirm `KEY_LATENCY` support:
  the app sets it on Android 11+ and reports the measured capture→encode time in the
  Statistics card. A large value there points at the encoder, not at USB.
- Software decoding on a very old laptop adds 20–40 ms. The desktop uses FFmpeg with
  slice threading for lowest latency.

## Desktop window does not open a video surface

If the window shows `Waiting for the phone` and never changes, the USB thread is still
scanning. `Reconnect` forces a rescan. You can also restart the application; it always
resumes scanning.

## The menu entry does nothing (start it from a terminal instead)

The first 1.0.0 `.deb` had a menu entry that called `/usr/local/bin/backstop-aoa-screencast`, but a
`.deb` puts the launcher in `/usr/bin`. A click on the menu icon then did nothing. The
rebuilt package fixes this. If the old one is already installed, fix it in place:

```bash
sudo sed -i 's|^Exec=.*|Exec=/opt/backstop-aoa-screencast/bin/backstop-aoa-screencast|' \
  /usr/share/applications/backstop-aoa-screencast.desktop
```

A terminal always shows the real error, so use it for any start problem:

```bash
backstop-aoa-screencast --version   # the launcher and its bundled libraries work
backstop-aoa-screencast --probe     # no window: lists USB devices and tries the accessory interface
backstop-aoa-screencast             # the window
```

If `backstop-aoa-screencast` prints nothing and no window appears, the shell or the menu has no
graphical session: check that `echo $DISPLAY` is not empty.

## The offline copy stops at once

| Message | Cause | Action |
| --- | --- | --- |
| `version 'GLIBC_2.39' not found` | The Linux system is older than Ubuntu 24.04, Linux Mint 22 or Debian 13 | Build from source with `scripts/build-desktop.sh` (docs/INSTALL.md section 2) |
| `Could not load the Qt platform plugin "xcb"` | `/opt/backstop-aoa-screencast/plugins` is missing or was moved | Install again with `sudo sh install.sh` |
| `cannot open shared object file` | The archive was partly extracted | Extract the full archive again |
| `Accessory: not openable (…LIBUSB_ERROR_ACCESS)` | The udev rule is not active (Linux) | Check `/etc/udev/rules.d/99-backstop-aoa-screencast.rules`, reload udev, replug the cable |
| `found an AOA accessory but cannot open it` (Windows) | WinUSB is not bound to the accessory (`18d1:2d00`) | Keep the window open and install WinUSB for the accessory with Zadig (docs/INSTALL.md section 3) |

Do not copy `bin/backstop-aoa-screencast` out of `/opt/backstop-aoa-screencast`: it needs its neighbouring
`lib` and `plugins` directories. Start `backstop-aoa-screencast` instead.

## Removing the old PixelCast install

PixelCast 1.1.4 and older used the application ID `com.pixelcast.android` and the
laptop path `/opt/pixelcast`. Backstop AOA Screencast 1.2.0 uses
`org.backstop.aoascreencast` and `/opt/backstop-aoa-screencast`.

Phone: uninstall PixelCast in Android's app settings first. Android does not upgrade
across an application ID, so the new APK fails to install over the old app.

Laptop (if the old offline package or `.deb` was installed):

```bash
sudo rm -rf /opt/pixelcast
sudo rm -f /usr/local/bin/pixelcast /usr/bin/pixelcast /etc/udev/rules.d/99-pixelcast.rules
sudo rm -f /usr/share/applications/pixelcast.desktop
sudo udevadm control --reload-rules
```

Then install Backstop AOA Screencast 1.2.0 normally.

## Reconnection

- Cable out: the phone stops capture and releases the projection. The desktop closes the
  device and keeps scanning.
- Cable in: the desktop switches the phone back to accessory mode. Android shows the USB
  accessory prompt again; press Start Casting to resume video. Backstop AOA Screencast does not persist
  the projection token, because Android does not allow that.

## Mobile data

AOA is a USB mode change. It does not touch the modem, does not enable USB tethering and
opens no sockets, so cellular data stays connected. If data stops while casting, check the
phone's mobile network independently; Backstop AOA Screencast has no network permission at all (its
manifest declares none).

## Nothing on the desktop log

Run from a terminal to see the `qWarning` lines:

```bash
QT_LOGGING_RULES="*=true" desktop/build/backstop-aoa-screencast
```

USB errors are printed as `USB read error: LIBUSB_ERROR_…` with the libusb name.
