# Bluetooth protocol of the COLMI Ring 2 (RT12), as used by Modal Ring

Everything here was read from the ring itself (packet logs, 2026-11-23 to 11-25) and from its
firmware file. It also matches the open-source R02 tools for the shared parts
(tahnok/colmi_r02_client, edgeimpulse/example-data-collection-colmi-r02).

The tested ring: advertised name `COLMI Ring 2`, hardware `RT12CR2_V1.0`, stock firmware
`RT12CR2_1.00.02_260929`. Chip: Realtek RTL8762 family. Accelerometer: ST LIS2DW12 on I2C address 0x19.
There is no gyroscope and no magnetometer.

## Services

| Service | UUID | Use |
|---|---|---|
| Command channel (Nordic UART style) | `6e40fff0-b5a3-f393-e0a9-e50e24dcca9e` | write `6e400002-...`, notify `6e400003-...` |
| Device information | `0000180a-...` | firmware string `00002a26-...`, hardware string `00002a27-...` |
| Firmware update (OTA) | `de5bf728-d711-4e47-af26-65e3012a5dc7` | write `de5bf72a-...`, notify `de5bf729-...` |

The app turns on notifications through the CCCD `00002902-...`, asks for MTU 247 and, once the
notifications are on, `CONNECTION_PRIORITY_HIGH` (needed for the 100 Hz stream).

## Connecting: the ring hides when it is paired

- When the QRing app has paired (bonded) the ring with the phone, Android keeps the ring connected
  (HID over GATT). A connected ring does not advertise, so scans on the phone and on a PC do not see it.
- The app therefore lists bonded rings without a scan and connects to them by address
  (`connectGatt` on the bonded device: about 0.2 s, about -60 to -75 dBm on the phone).
- Close QRing before recording. It competes for the command channel.
- After an abrupt link loss the ring stops advertising and does not take new connections until it
  touches its charger. Touching the charger for a moment brings it back in about 2 s. That is why the
  app (1.6) holds the link from the moment it opens until Disconnect, polling the battery every 5 s
  at the low-power connection interval: a ring that never loses its link never goes silent.
- Unpaired, the ring advertised only while on its charger, about every 6 s, at -93 to -97 dBm on a PC.

## Link speed

Shortly after the raw stream starts, the ring asks the phone for a 120 ms connection interval with
slave latency 4. That carries about 33 samples per second. Modal Ring 1.9 asks for the fast interval
(Android's high priority, 15 ms on the test phone) again whenever Android reports a slower one while
recording.

## Command packets

Every packet in both directions is 16 bytes: `[command, 14 data bytes, checksum]`.
`checksum = (sum of bytes 0..14) & 0xFF`.

| Command | Bytes sent | Reply |
|---|---|---|
| Battery | `03` | `03 <percent> <charging 0/1>` |
| Raw sensor stream on | `A1 04` (stock) or `A1 04 <rate code>` (patched 1.00.99) | stream below, or `A1 FF` |
| Raw sensor stream off | `A1 02` | none |
| Raw mode full stop | `A1 05` | none; also clears the firmware's "raw mode on" byte (app 1.8 sends it after `A1 02`) |
| Heart-rate log, read | `16 01` | `16 01 <1 on / 2 off> <interval min> <x>` (test ring: `16 01 01 1e 05`, every 30 min) |
| Heart-rate log, write | `16 02 <1 on / 2 off> <interval min> <x>` | `16 02 <state>` |
| Real-time heart rate start / stop | `69 01 01` / `6A 01 00` | heart-rate readings / `6A 01` |
| SpO2, stress, HRV log, read | `2C 01`, `36 01`, `38 01` | test ring: all off |

`A1 FF` means refused. The ring refuses the raw stream while it is charging, so the app sends
`A1 04` only when the battery reply says "not charging". Since 1.6, Record on a charging ring does
not start at all (the app says why); only a ring put on its charger during a recording is waited for.

## Stock stream (firmware 1.00.02): about one packet set per second

After `A1 04` the stock firmware sends four packets about every 1000 ms:

| Packet | Content |
|---|---|
| `A1 01` | SpO2 raw (red/IR): value bytes 2-3, then max byte 5, min byte 7, difference byte 9 |
| `A1 02` | PPG raw: value, max, min, difference, each 16-bit high byte first, bytes 2-9 |
| `A1 03` | accelerometer, one sample |
| `A1 05` | unknown, RT12 only; bytes 2-3 drift slowly. Kept in packets.csv, not decoded |

`A1 03` on RT12: x, y, z = bytes 2-3, 4-5, 6-7, each signed 16-bit, high byte first, the chip's own
axes (the firmware copies OUT_X, OUT_Y, OUT_Z). Scale 8192 counts per g (+-4 g). At rest
|a| = 1.005 g. Example: `a1 03 00 40 1e a0 ff 6c 00 ... 0d`.

On the older R02 each axis is 12 bits (high byte, then the low 4 bits of the next byte), two's
complement, 512 counts per g, and the axis order is y = bytes 2-3, z = 4-5, x = 6-7. The app picks the
packing from the firmware string (`RT12` -> 16-bit) and Settings can override it.

A third byte after `A1 04` does nothing on stock firmware (00, 01, 20 and 64 all gave 1.00-1.05 Hz).

## Patched-firmware stream

The patched images (see [FIRMWARE.md](FIRMWARE.md)) send every sample the accelerometer buffered,
two samples per packet. The ring keeps samples in an 82-slot RAM ring buffer (492 bytes, 6 bytes per
sample). Each packet carries the position of its first sample, so the app can put samples in order,
drop repeats and count missing ones.

| Packet | Firmware | Rate | Layout |
|---|---|---|---|
| `A1 13` | 1.00.91 (Stage A) | 25 Hz | `A1 13 off/2 x1h x1l y1h y1l z1h z1l x2h x2l y2h y2l z2h z2l cs`, the newest 8 samples every 200 ms, packets overlap |
| `A1 14` | 1.00.93 (Stage A2) | 25 Hz | `A1 14 off/2 x1l x1h y1l y1h z1l z1h x2l x2h y2l y2h z2l z2h cs`, every new whole pair once, little-endian |
| `A1 16` | 1.00.95 / .97 / .99 (Stage B) | 100 Hz, or the chosen rate on 1.00.99 | as `A1 14` |
| `A1 17` | same | | as `A1 16`, but the ring's own firmware had changed the chip setup this tick: drop it |

`off/2` is the byte offset of the first sample divided by 2, so `slot = off/6 = byte2 / 3`. For
`A1 14/16/17` pairs always start at an even slot (`byte2 % 6 == 0`). The second sample is slot + 1
(mod 82). The 16-bit values and 8192 counts per g are the same as `A1 03` on RT12.

### Choosing the rate (firmware 1.00.99)

`A1 04 <code>`, where the code is the LIS2DW12 CTRL1 value (high-performance 14-bit mode):

| Rate | Code | Start packet |
|---|---|---|
| 12.5 Hz | `0x24` | `a10424000000000000000000000000c9` |
| 25 Hz | `0x34` | `a10434000000000000000000000000d9` |
| 50 Hz | `0x44` | `a10444000000000000000000000000e9` |
| 100 Hz | `0x54` | `a10454000000000000000000000000f9` |

Any other code, including the old `A1 04 00`, means 100 Hz. The 1.00.95 and 1.00.97 images ignore
the code and always run at 100 Hz. The app knows which firmware takes the code from the firmware
string (`_1.00.99_`). The chip's filter passes up to a quarter of the rate (bandwidth ODR/4).

## Firmware update (OTA)

Same scheme as the RT11 rings handled by github.com/DevanMetz/colmi-r12-zwift (MIT), confirmed on
RT12. Frames on `de5bf72a` (write), answers on `de5bf729` (notify):

```
BC <cmd> <len u16 LE> <crc u16 LE> <payload>        crc = CRC-16/MODBUS of the payload (0xFFFF if empty)
```

Frames longer than one write are split into MTU-3 byte pieces.

| Step | cmd | Payload (little-endian) |
|---|---|---|
| start | 1 | none |
| init | 2 | `01`, image size (u32), CRC-16/MODBUS of the whole image (u16), byte sum of the image (u16) |
| data | 3 | 1-based chunk index (u16), then 1024 bytes of the image (the last chunk is shorter) |
| end | 4 | the ring checks the image |
| reboot | 5 | the ring restarts with the new image |

Every step must answer status 0, or the app stops. A full 139148-byte image takes about 12 s.
The ring is back about 25 s after the reboot. Image format: [FIRMWARE.md](FIRMWARE.md).
In the app this is debug-build only (`OtaFlasher` in `Ota.kt`, started by `tools/ota_run.py`).
