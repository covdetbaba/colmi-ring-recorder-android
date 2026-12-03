# Bluetooth protocol of the COLMI Ring 2 (RT12), as used by Modal Ring

All information in this document was obtained from the ring itself (packet logs recorded from
2026-11-23 to 2026-11-26) and from its firmware file. For the shared parts, it also agrees with the
open-source R02 tools (tahnok/colmi_r02_client, edgeimpulse/example-data-collection-colmi-r02).

The ring examined here advertises the name `COLMI Ring 2` and reports the hardware string
`RT12CR2_V1.0` and the stock firmware `RT12CR2_1.00.02_260929`. Its main chip belongs to the Realtek
RTL8762 family. The accelerometer is an ST LIS2DW12 on Inter-Integrated Circuit (I2C) address 0x19.
The ring contains neither a gyroscope nor a magnetometer.

## Services

The ring exposes the Generic Attribute Profile (GATT) services listed below, each identified by a
universally unique identifier (UUID). The command channel follows the style of the Nordic universal
asynchronous receiver-transmitter (UART) service.

| Service | UUID | Characteristics |
|---|---|---|
| Command channel (Nordic UART style) | `6e40fff0-b5a3-f393-e0a9-e50e24dcca9e` | Write `6e400002-...`, notify `6e400003-...` |
| Device information | `0000180a-...` | Firmware string `00002a26-...`, hardware string `00002a27-...` |
| Firmware update, over the air (OTA) | `de5bf728-d711-4e47-af26-65e3012a5dc7` | Write `de5bf72a-...`, notify `de5bf729-...` |

The application enables notifications through the Client Characteristic Configuration Descriptor
(CCCD) `00002902-...`. Once the notifications are enabled, it requests `CONNECTION_PRIORITY_HIGH`,
which the 100 Hz stream requires. The recording link does not request a larger maximum transmission
unit (MTU). Only the firmware update (`OtaFlasher`, available in debug builds only) requests an MTU
of 247.

## Connecting: the ring hides when it is paired

- When the QRing application has paired (bonded) the ring with the phone, Android keeps the ring
  connected through the Human Interface Device (HID) over GATT profile. A connected ring does not
  advertise. Consequently, scans on the phone and on a personal computer (PC) do not detect it.
- The application therefore lists bonded rings without a scan and connects to them by address
  (`connectGatt` on the bonded device). The connection takes about 0.2 s, and the signal strength
  on the phone is about -60 to -75 dBm.
- QRing must be closed before recording, because it competes for the command channel.
- The patched images from Stage C on (1.01.NN with an odd NN) advertise again after every lost link
  (see [FIRMWARE.md](FIRMWARE.md)). On the stock firmware, on the recovery images (stock code) and on
  the patched images up to Stage B3 (1.00.99), an abrupt loss of the link can stop the ring from
  advertising. This occurs when the raw stream was started (`A1 04`) and neither `A1 05` nor the
  charger has since cleared the firmware's "raw mode on" byte. The ring then accepts no new
  connections until it touches its charger. A brief contact with the charger makes it available
  again in about 2 s. For this reason, the application (version 1.6) holds the link from the moment
  it opens until Disconnect is selected. A ring whose link is never lost never enters the state in
  which it neither advertises nor accepts connections.
  While the application holds the link, it requests the battery level every 5 s, or every 2 s while
  the ring is on its charger. Since version 1.8, the held link runs at Android's balanced connection
  priority (`CONNECTION_PRIORITY_BALANCED`). Version 1.6 used the low-power priority.
- When unpaired, the ring advertised only while it was on its charger, about every 6 s, at -93 to
  -97 dBm as received on a PC.

## Link speed

On the stock firmware and on the patched images up to Stage G (1.01.13), the ring requests, shortly
after the raw stream starts, that the phone use a connection interval of 120 ms with a slave latency
of 4. The request follows about 15 s without a command from the phone, and while data arrive the
application sends no command after the start command. The Stage H image (1.01.15) does not send this request while the
raw stream is on (see [FIRMWARE.md](FIRMWARE.md)). Such a link carries about 33 samples per second.
During a recording, Modal Ring 1.9 requests the fast interval again when Android reports an interval
longer than 15 ms, at most once per second. The fast interval is Android's high connection priority,
which corresponded to 15 ms on the test phone.

## Command packets

Every packet in either direction has a length of 16 bytes, with the layout
`[command, 14 data bytes, checksum]`. The checksum is defined as
`checksum = (sum of bytes 0..14) & 0xFF`.

| Command | Bytes sent | Reply |
|---|---|---|
| Battery | `03` | `03 <percent> <charging 0/1>` |
| Raw sensor stream, start | `A1 04` (stock firmware) or `A1 04 <rate code>` (patched firmware 1.00.99 and the later patched images 1.01.NN with an odd NN). The application sends `A1 04 <rate code>` to every ring. | The stream described below, or `A1 FF` |
| Raw sensor stream, stop | `A1 02` | None |
| Raw mode, full stop | `A1 05` | None. The command also clears the firmware's "raw mode on" byte (application 1.8 sends it after `A1 02`). |
| Heart-rate log, read | `16 01` | `16 01 <1 on / 2 off> <interval min> <x>` (test ring: `16 01 01 1e 05`, that is, every 30 min) |
| Heart-rate log, write | `16 02 <1 on / 2 off> <interval min> <x>` | `16 02 <state>` |
| Real-time heart rate, start / stop | `69 01 01` / `6A 01 00` | Heart-rate readings / `6A 01` |
| Peripheral oxygen saturation (SpO2), stress and heart rate variability (HRV) logs, read | `2C 01`, `36 01`, `38 01` | Test ring: all off |

The reply `A1 FF` denotes a refusal. The ring refuses the raw stream while it is charging. The
application therefore withholds the start command while the most recent battery reply reports
"charging". It sends the command when the reply reports "not charging", and also when no battery
reply arrives within 3 s. During a recording, the application sends the start command again when no
accelerometer data have arrived for the time set under "Restart stream after" (4 s by default). It
asks for the battery first only when the ring has refused the stream since the previous start
command. Since version 1.6, Record does not start at all on a charging ring, and the application
states the reason. The application waits for the ring only when the ring is placed on its charger
during a recording.

## Stock stream (firmware 1.00.02)

After `A1 04`, the stock firmware sends a set of four packets approximately every 1000 ms, that is,
about one packet set per second:

| Packet | Content |
|---|---|
| `A1 01` | Raw SpO2 data (red/infrared): value in bytes 2-3, then maximum in byte 5, minimum in byte 7 and difference in byte 9 |
| `A1 02` | Raw photoplethysmography (PPG) data: value, maximum, minimum and difference, each 16-bit with the high byte first, in bytes 2-9 |
| `A1 03` | Accelerometer, one sample |
| `A1 05` | Unknown content, RT12 only. Bytes 2-3 drift slowly. The packet is not decoded. It is saved only in packets.csv, which the application writes only when that file is enabled in Settings (off by default since version 1.9.1). |

On the RT12, the `A1 03` packet carries x, y and z in bytes 2-3, 4-5 and 6-7. Each value is a signed
16-bit integer with the high byte first, expressed in the chip's own axes (the firmware copies OUT_X,
OUT_Y and OUT_Z). The scale is 8192 counts per g (+-4 g). At rest, |a| = 1.005 g. An example packet
is `a1 03 00 40 1e a0 ff 6c 00 ... 0d`.

On the older R02, each axis is a 12-bit two's-complement value (the high byte, then the low 4 bits
of the next byte) with 512 counts per g. The axis order is y = bytes 2-3, z = 4-5 and x = 6-7. The
application selects the packing from the firmware and hardware strings, where `RT12` in either string
selects the 16-bit packing. This selection can be overridden in Settings.

On the stock firmware, a third byte after `A1 04` has no effect. The values 00, 01, 20 and 64 all
resulted in a rate of 1.00-1.05 Hz.

## Patched-firmware stream

The patched firmware images (see [FIRMWARE.md](FIRMWARE.md)) transmit every sample that the
accelerometer buffered, with two samples per packet. The ring stores the samples in an 82-slot ring
buffer in random-access memory (RAM), which occupies 492 bytes at 6 bytes per sample. Each packet
carries the position of its first sample. The application can therefore put the samples in order,
discard repeated samples and count missing ones.

| Packet | Firmware | Rate | Layout |
|---|---|---|---|
| `A1 13` | 1.00.91 (Stage A) | 25 Hz | `A1 13 off/2 x1h x1l y1h y1l z1h z1l x2h x2l y2h y2l z2h z2l cs`. The newest 8 samples are sent every 200 ms, and the packets overlap. |
| `A1 14` | 1.00.93 (Stage A2) | 25 Hz | `A1 14 off/2 x1l x1h y1l y1h z1l z1h x2l x2h y2l y2h z2l z2h cs`. Every new complete pair is sent once, in little-endian byte order. |
| `A1 16` | 1.00.95 / .97 / .99 (Stage B) and the later patched images 1.01.NN with an odd NN (Stages C to H) | 100 Hz, or the selected rate on 1.00.99 and on 1.01.NN with an odd NN | Same as `A1 14` |
| `A1 17` | Same | | Same as `A1 16`, but the ring's own firmware had changed the chip configuration during this tick. The application discards all samples of a tick that contains such a packet, and also the next 3 samples, during which the chip settles. |

The field `off/2` is the byte offset of the first sample divided by 2. Hence
`slot = off/6 = byte2 / 3`. For `A1 14/16/17`, pairs always start at an even slot (`byte2 % 6 == 0`).
The second sample occupies slot + 1 (mod 82). The 16-bit values and the scale of 8192 counts per g
are the same as for `A1 03` on the RT12.

### Rate selection (firmware 1.00.99 and later patched images)

The start command is `A1 04 <code>`, where the code is the LIS2DW12 CTRL1 register value
(high-performance 14-bit mode):

| Rate | Code | Start packet |
|---|---|---|
| 12.5 Hz | `0x24` | `a10424000000000000000000000000c9` |
| 25 Hz | `0x34` | `a10434000000000000000000000000d9` |
| 50 Hz | `0x44` | `a10444000000000000000000000000e9` |
| 100 Hz | `0x54` | `a10454000000000000000000000000f9` |

Any other code, including the earlier command `A1 04 00`, selects 100 Hz. The 1.00.95 and 1.00.97
images ignore the code and always operate at 100 Hz. The application identifies the firmware that
accepts the code from the firmware string, which must contain `_1.00.99_` or `_1.01.NN_` with an odd
NN. The odd 1.01.NN versions are the patched images of Stages C to H, which are built on the Stage B3
code. The chip's filter passes frequencies up to one quarter of the rate, that is, a bandwidth of
ODR/4, where ODR is the output data rate.

## Firmware update (OTA)

The firmware update follows the same scheme as for the RT11 rings handled by
github.com/DevanMetz/colmi-r12-zwift (MIT license), and the scheme was confirmed on the RT12. Frames
are written to `de5bf72a` (write), and the answers arrive on `de5bf729` (notify). Each frame has the
following structure, in which the checksum is a cyclic redundancy check (CRC):

```
BC <cmd> <len u16 LE> <crc u16 LE> <payload>        crc = CRC-16/MODBUS of the payload (0xFFFF if empty)
```

A frame longer than one write is split into pieces of MTU-3 bytes.

| Step | cmd | Payload (little-endian) |
|---|---|---|
| start | 1 | None |
| init | 2 | `01`, image size (u32), CRC-16/MODBUS of the whole image (u16) and byte sum of the image (u16) |
| data | 3 | 1-based chunk index (u16), followed by 1024 bytes of the image (the last chunk is shorter) |
| end | 4 | The ring verifies the image. |
| reboot | 5 | The ring restarts with the new image. |

The ring must answer each of the steps 1 to 4 (start, init, data and end) with status 0. Otherwise,
the application stops. The application sends the reboot step without waiting for an answer. The
transfer of a complete 139148-byte image takes about 12 s. The ring becomes available again about
25 s after the reboot. The image format is described in [FIRMWARE.md](FIRMWARE.md). In the
application, this function is available only in debug builds (`OtaFlasher` in `Ota.kt`, started by
`tools/ota_run.py`).
