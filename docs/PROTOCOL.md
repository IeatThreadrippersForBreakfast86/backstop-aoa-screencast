# Backstop AOA Screencast USB protocol, version 1

The protocol runs on top of the two bulk endpoints of the AOA 2.0 accessory interface:
the host writes to the OUT endpoint (phone → app) and reads from the IN endpoint
(app → host). It is a byte stream. Messages never require authentication or user approval.

All integers are **little endian**. Times are microseconds from a monotonic clock
(`CLOCK_MONOTONIC`, i.e. `System.nanoTime()` on Android and `steady_clock` on Linux).
The two clocks are unrelated; the `PING`/`PONG` exchange estimates the offset.

## Message envelope (16 bytes)

| Offset | Size | Field | Notes |
| --- | --- | --- | --- |
| 0 | 2 | magic | `0xCA57` |
| 2 | 1 | version | `1` |
| 3 | 1 | type | see the table below |
| 4 | 4 | payload length | bytes after the header, maximum 8 MiB |
| 8 | 8 | sender timestamp | monotonic microseconds |
| 16 | n | payload | type specific |

If the magic or the version is wrong the receiver discards one byte and scans again, so a
corrupted or truncated transfer cannot desynchronise the stream permanently. A payload
length above 8 MiB is treated as corruption. The encoder caps a keyframe near the
selected bitrate divided by the keyframe interval, so an encoded frame stays well below that.

## Message types

| Value | Name | Direction | Purpose |
| --- | --- | --- | --- |
| 1 | `HELLO` | desktop → phone | Negotiation request |
| 2 | `HELLO_ACK` | phone → desktop | Device and protocol information |
| 3 | `CONFIG` | phone → desktop | Codec, size, frame rate, bitrate, SPS/PPS |
| 4 | `VIDEO` | phone → desktop | One encoded H.264 access unit |
| 5 | `STATS` | phone → desktop | Encoder and USB counters |
| 6 | `STOP` | phone → desktop | Capture stopped |
| 7 | `PING` | desktop → phone | Clock offset and round trip |
| 8 | `PONG` | phone → desktop | Answer to `PING` |
| 9 | `KEYFRAME_REQUEST` | desktop → phone | Ask for an IDR frame |
| 10 | `SET_BITRATE` | desktop → phone | Change the encoder bitrate |
| 11 | `HEARTBEAT` | desktop → phone | Keepalive, no payload |

### 1 `HELLO` (40 bytes)

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 2 | protocol version |
| 2 | 2 | maximum payload in KiB |
| 4 | 4 | feature flags (0) |
| 8 | 32 | client name, UTF-8, NUL padded |

The desktop repeats `HELLO` every 500 ms until `HELLO_ACK` arrives. This covers the time
the user needs to open Backstop AOA Screencast on the phone. The current client name is
`Backstop Desktop`.

AOA string descriptors sent by the desktop (`SEND_STRING`): manufacturer `Backstop`,
model `Backstop AOA Screencast`, description `Backstop AOA Screencast`, version `2.0`,
URI `https://github.com/IeatThreadrippersForBreakfast86/backstop-aoa-screencast`, serial
`backstop-01`.

### 2 `HELLO_ACK` (108 bytes)

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 2 | protocol version |
| 2 | 1 | Android API level |
| 3 | 1 | reserved |
| 4 | 4 | display width in pixels |
| 8 | 4 | display height in pixels |
| 12 | 64 | device name, UTF-8, NUL padded |
| 76 | 32 | app version, UTF-8, NUL padded |

The phone sends `HELLO_ACK` as soon as the accessory file descriptor is open, and again for
every `HELLO` it receives. A protocol version mismatch is reported in the UI and the link
is closed; there is no fallback negotiation.

### 3 `CONFIG` (20 + n bytes)

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | coded width |
| 4 | 4 | coded height |
| 8 | 4 | frame rate |
| 12 | 4 | bitrate, bit/s |
| 16 | 4 | CSD length in bytes |
| 20 | n | CSD: SPS and PPS with Annex B start codes |

Sent on start and on every encoder format change. The desktop replaces its FFmpeg decoder
and uses the CSD as decoder extradata. Because the encoder repeats SPS/PPS in front of every
keyframe, a lost `CONFIG` still recovers at the next IDR.

The phone also sends a `CONFIG` when it rotates while casting, because the coded frame takes
the new shape (for example 862×1920 portrait, then 1920×862 landscape). A receiver must
treat every `CONFIG` as a new geometry: reopen the decoder and refit its view. Frames still
queued for the old geometry are dropped before the switch, so a `VIDEO` message whose
`width` and `height` differ from the last `CONFIG` is stale and must be discarded.

### 4 `VIDEO` (28 + n bytes)

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | sequence number, wraps at 2^32 |
| 4 | 1 | flags: bit 0 = keyframe |
| 5 | 3 | reserved, zero |
| 8 | 8 | capture timestamp, monotonic microseconds |
| 16 | 2 | coded width |
| 18 | 2 | coded height |
| 20 | 4 | encoded data length |
| 24 | 4 | CRC-32 (ISO-HDLC) of the encoded data |
| 28 | n | encoded H.264 Annex B data |

The envelope payload length must equal `28 + data length`. A mismatch, a CRC error or a
width/height pair that does not match the last `CONFIG` drops that frame, increments the
error counter and triggers `KEYFRAME_REQUEST`; the desktop never decodes corrupt data. The capture timestamp is the value MediaCodec reports for the input
frame, so it measures capture plus encode plus USB plus decode latency.

### 5 `STATS` (24 bytes)

| Offset | Size | Field |
| --- | --- | --- |
| 0 | 4 | frames queued for USB |
| 4 | 4 | frames dropped (queue full) |
| 8 | 4 | measured USB bitrate, kbit/s |
| 12 | 4 | average capture→encode time, µs |
| 16 | 4 | current queue depth |
| 20 | 4 | average USB write time, µs |

Sent every 500 ms while casting. The desktop shows its own numbers as the primary values
(it measures what it actually receives) and treats these as phone-side diagnostics.

### 6 `STOP` (8 bytes)

`u8 reason` (0 = user stop, 1 = encoder or projection error), 3 reserved bytes, `u32 value`.
The desktop closes the decoder and shows “The phone stopped casting”.

### 7 `PING` (8 bytes) / 8 `PONG` (16 bytes)

`PING` carries the desktop send time. The phone echoes it and adds its own clock:

| `PONG` offset | Size | Field |
| --- | --- | --- |
| 0 | 8 | echoed desktop timestamp |
| 8 | 8 | phone timestamp at reply |

The desktop computes `RTT = now − echo` and `offset = phoneTs − (echo + RTT/2)`, keeping the
sample with the lowest RTT. Latency is then
`(desktopNow + offset) − captureTimestamp`. This is an estimate; it includes the one-way USB
delay, the encode time and the decode time, and it assumes a constant clock rate.

### 9 `KEYFRAME_REQUEST` (empty)

The phone calls `MediaCodec.setParameters(PARAMETER_KEY_REQUEST_SYNC_FRAME)`.

### 10 `SET_BITRATE` (4 bytes)

`u32 bitrate` in bit/s. Accepted range 500 000 … 80 000 000.

### 11 `HEARTBEAT` (8 bytes)

Reserved for keepalives. The desktop currently uses `PING` for the same purpose.

## Flow control

There is no credit window. Low latency comes from dropping instead of buffering:

- The phone keeps at most 32 packets (messages and frames together) in its writer queue.
  A frame that does not fit is dropped immediately and `releaseOutputBuffer` is called, so
  MediaCodec never stalls. Keyframes are never queued ahead of newer frames.
- The desktop keeps 8 asynchronous 64 KiB reads in flight and decodes in arrival order.
  The window keeps only the newest decoded frame. Four frame buffers are reused; when all
  four are still held by the UI thread the arriving frame is dropped and counted.

## Error handling

- USB failure (`LIBUSB_ERROR_NO_DEVICE`, read error, write error) closes the handle, resets
  the parser and the decoder, and resubmits the AOA switch. The window keeps the last frame
  and shows the state.
- Accessory detach on the phone closes the file descriptor, stops capture and releases the
  MediaProjection.
- CRC or length errors increment the drop counter and ask for a keyframe, at most once per
  second.
- If no video arrives for 1.5 s while streaming, the desktop asks for a keyframe every
  second.

## Security model

There is no authentication layer. The USB accessory attachment is the only authorization:

- The desktop may only perform the AOA switch on Google vendor ids (`0x18D1`) unless the
  `BACKSTOP_VENDOR_IDS` environment variable lists more, so it never switches unrelated
  peripherals.
- The phone only opens the accessory that Android hands to the app through the accessory
  filter (`manufacturer = Backstop`, `model = Backstop AOA Screencast`, `version = 2.0`) after the
  user allowed it in the Android dialog.
- Nothing is derived from a secret. Anyone with physical access to the cable has the same
  access as the user, which is the stated requirement.
