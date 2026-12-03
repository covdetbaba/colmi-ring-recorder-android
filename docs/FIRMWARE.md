# Firmware study: from 1 Hz to a selectable sampling rate of up to 100 Hz

The stock firmware of the COLMI Ring 2 transmits one accelerometer sample per second. This rate is far too
low for measurements of walking and of vibration. This document records how the firmware was examined,
which changes were made, how each image was tested on the ring, and how each image is rebuilt, flashed and
reverted. All work was performed from 2026-11-25 to 2026-11-27 on a single ring (hardware `RT12CR2_V1.0`,
stock firmware `RT12CR2_1.00.02_260929`).

> **Warning.** Flashing modified firmware can render a ring unusable, and no wired recovery method is
> known. Every image described here was flashed and tested on a single ring only. Stages A to B2 modify
> only code that runs while the raw sensor stream is active. From Stage B3 onward, the patches also modify
> code that runs outside the stream. B3 and all later stages change the dispatch of `A1` commands. C, C2,
> D, E, F, G and H change the restart of advertising after a disconnection. C, F, G and H change the calls
> to the accelerometer state machine and to the tap-setup routine. D changes the register-write helper,
> G and H change the notification sender, and H changes the link-parameter request. A defect in patched
> code is expected to cause a reset rather than a failed boot, but this is not guaranteed. All use is at
> the user's own risk.

The scripts are located in [`../firmware/`](../firmware). The stock firmware file is the property of the
vendor. It is therefore not included in this repository, and neither are the images built from it. The
scripts rebuild every image listed in Section 5 byte for byte from the stock file, except 1.00.95 and
1.00.96, which cannot be rebuilt (Section 5). The rebuild was verified on 2026-11-25 for the images that
existed on that date. On 2026-12-02, all 25 rebuildable images were rebuilt and reproduced the SHA-256
values of Section 5.

## 1. Firmware file

- Source: the QRing application downloads the file to the phone, at
  `/sdcard/Android/data/com.app.cq.ring/files/dfu/RT12CR2_1.00.02_260929.bin`.
  Copy the file into `firmware/`. On recent Android versions, use a file manager or `adb pull` from a
  computer.
- Size and hash: 139148 bytes, SHA-256 `100983a2de04475c96f13839493decc9cf247935da792f24dec27c5e188fa0c3`.
  Every builder verifies this hash first and stops for any other file.
- Encryption and signature: none. The file contains plain ARMv6-M Thumb code for a Realtek RTL8762-family
  chip, with readable log strings.
- Layout: a 0x50-byte QRing wrapper, a 0x400-byte Realtek header, and code linked at 0x00826400. The file
  offset of an address is given by file offset = address - 0x826000 + 0x50.
- Tools: `disasm.py <bin> listing.txt` writes the full disassembly (it requires `capstone`), `fn.py`
  prints a single function, and `refs.py`, which reads `listing.txt`, locates the instructions that load
  a given 32-bit constant from a pc-relative literal.

### Image integrity and version fields (same structure as in the RT11 rings patched by DevanMetz/colmi-r12-zwift)

The image carries a byte sum, control flags, a cyclic redundancy check (CRC), a counter and the version
text (table below).

| Offset | Field | Stock | Patched image |
|---|---|---|---|
| 0x0C | u32 byte sum of file[0x50:] | 0x00C3998E | recomputed |
| 0x52 | u16 control flags | 0x0981 | 0x0901 (flashable) |
| 0x56 | u16 CRC-16/ARC of file[0x450:] | 0 | computed |
| 0xB0 | u32 counter | 0x1041 | must exceed the counter of the image on the ring |
| 5 locations | version text `1.00.02` | | new version, for example `1.00.99` |

`package.py` performs this packaging. The counter rule requires that a new image carry a higher counter
than the image on the ring. Whether equal or lower counters are refused was not tested.

## 2. Origin of the 1 Hz stock stream

- The command dispatcher calls the `A1` handler at 0x00828104 (call site 0x0082C6AC).
- `A1 04` starts a periodic timer with a period of 1000 ms, which is set by `movs r2,#0x7d` at 0x0082829A
  and `lsls r2,r2,#3` at 0x0082829E. The timer callback is located at 0x00827E46.
- At each tick the callback sends `A1 01`, `A1 02`, `A1 03` and `A1 05` once. `A1 03` copies the most recent
  sample from a circular buffer in random-access memory (RAM) at 0x0020BE00 (82 samples x 6 bytes, write
  offset at +8, data at +0x0C).

Acknowledgement: for the R02 ring, the discussion in atc1441/ATC_RF03_Ring issue 24
(https://github.com/atc1441/ATC_RF03_Ring/issues/24) showed that the raw-sensor rate is a constant in the
firmware. In that discussion, halsbox identified the byte of R02 firmware 3.00.06 that sets the delay
between raw-sensor notifications. That byte is loaded by the same `movs #0x7d ; lsls #3` instruction pair.
The present study identifies the same mechanism for the RT12.

## 3. Internal accelerometer configuration

- Accelerometer: ST LIS2DW12 (WHO_AM_I 0x44) at Inter-Integrated Circuit (I2C) address 0x19. The register
  read and write helpers at 0x00831F48 (`reg, buf, len`) and 0x00831F7C (`reg, val`) acquire the
  firmware's I2C mutex.
- Normal configuration: CTRL6 = 0x50 (+-4 g, bandwidth ODR/4, where ODR is the output data rate),
  FIFO_CTRL = 0xDF (continuous mode, depth 32), and CTRL1 = 0x32, which selects 25 Hz low-power 14-bit
  mode. The firmware drains the first-in, first-out (FIFO) buffer into the RAM buffer (function 0x008324F4)
  approximately every 800 ms. The ring therefore holds 25 samples per second internally, of which the stock
  stream transmits one.
- Wake and gesture configuration: CTRL6 = 0x00 (+-2 g), CTRL1 = 0x62 (200 Hz), and WAKE_UP_THS = 0x41
  (SLEEP_ON, so that the chip reduces its own rate to 12.5 Hz when stationary). The firmware switches to
  this configuration whenever it pauses the normal stream. This occurs every few seconds while the ring is
  in motion, and whenever the ring is stationary.
- The chip supports output data rates from 1.6 to 1600 Hz.

## 4. Patch stages

### Stage 0: verification of the flashing path (1.00.90)

`python package.py stage0` builds an image whose code is identical to the stock code. Only the version
text, the counter (0x20041), the flags, the CRC and the byte sum change. The
image was flashed from the phone in 12 s (136 chunks), and the end check passed. The ring restarted in
under 25 s, reported `RT12CR2_1.00.90_260929`, and streamed normally at 1 Hz. This test verified the
over-the-air (OTA) update path on the RT12 and provided the first recovery image (stock code).

### Stage A: true 25 Hz streaming (1.00.91) and Stage A2 (1.00.93)

- A (`stage_a.py`): the raw-mode timer period is reduced from 1000 ms to 200 ms (`movs r2,#0x19`). Each
  tick drains the FIFO (only when the accelerometer flag 0x20BE01 is set, as in the stock firmware) and
  sends the 8 most recent samples as `A1 13` pairs. A test produced 659 samples in 30 s, all distinct.
  However, 24 of 32 samples were lost each time the firmware allowed the FIFO to fill (pauses of about
  1.3 s every few seconds).
- A2 (`stage_a2.py`): the patch stores "next unsent offset / 2" in RAM byte 0x00209CE7 (raw-mode state
  byte 3, which the stock firmware uses only as the `A1 07` counter). It sends every new complete pair
  exactly once as `A1 14` (little-endian). When more than 20 pairs are pending at once, the memory is
  treated as stale, and only the last 4 pairs are sent. The code fits in the space freed from the
  `A1 03` / `A1 05` code. Phone tests gave 1506 and 1408 samples, with 0 missed and |a| 0.999-1.006 g at
  rest.
- Wake-mode bursts were identified at this stage. While the firmware pauses the stream, the FIFO fills with
  +-2 g / 200 Hz samples. These samples are delivered as a single burst of 16-42 samples when streaming
  resumes (|a| reads 2 g at rest, and the burst spans about 0.16 s, not 1.3 s). The bursts made segments
  appear to run at 26-28 Hz. The application discards them (a tick of 8 or more samples after 0.3 s
  without new samples, or a tick immediately after such a tick). With this rule, every segment measured
  24.8-25.5 Hz.
- Pauses longer than 1.28 s overflow the 32-sample FIFO of the chip. The overflowing samples are lost
  inside the chip.

### Stage B: 100 Hz streaming (1.00.95, followed by B2 1.00.97)

`stage_b.py` replaces the entire body of the raw-mode callback (0x827E4A..0x827F3F, 194 of 246 bytes).
The literal pool at 0x827F40 is shared with other code and remains untouched. `A1 01/02/05` are no
longer sent, so no photoplethysmography (PPG) data are available in this mode. Each 200 ms tick performs
the following steps:

1. Write WAKE_UP_THS (0x34) = 0x01. This disables SLEEP_ON and retains the firmware's wake threshold.
2. Read CTRL1. A value other than 0x54 indicates that the firmware has changed the chip configuration.
   In that case, mark this tick as foreign (`A1 17`) and write CTRL6 = 0x50, FIFO_CTRL = 0xDF and
   CTRL1 = 0x54 (100 Hz high-performance mode, +-4 g, bandwidth 25 Hz). These registers are written only
   in that case, so that the chip's filter is not restarted at every tick.
3. Drain the FIFO, then send every new complete pair (`A1 16`, with the A2 state logic, at most 240 bytes,
   or 40 samples, per tick).
4. Load r4-r7 as the stock end-of-tick code expects, and branch to that code (0x827FC0).

The first version, B (1.00.95), lacked step 1. The chip's own SLEEP_ON function (enabled by the
firmware's wake configuration) reduced its rate to 12.5 Hz whenever the motion was small, while CTRL1
still read 0x54. The stream therefore arrived at 1-2 packets per tick. B2 corrected this defect.

The B2 phone tests gave 5648 samples in 60.4 s (94 % of 100 Hz), with 0 missed and 288 left out at
configuration changes, and 2860 samples in 30.7 s, with 0 missed. Segment rates were 99.9-102 Hz.
Segments start cleanly after the application discards 3 settling samples. While the ring was shaken, |a|
reached peaks of 4.7 g (the +-4 g range per axis can clip).

### Stage B3: sampling rate selected by the application (1.00.99)

The builder is `stage_b3.py`. The start command becomes `A1 04 <CTRL1 code>` (0x24 = 12.5 Hz, 0x34 = 25 Hz,
0x44 = 50 Hz, 0x54 = 100 Hz, all in high-performance 14-bit mode, +-4 g, bandwidth ODR/4). Any other
value, including the former `A1 04 00`, selects 100 Hz.

- Hook: the dispatcher's `bl 0x828104` at 0x82C6AC now calls a 24-byte trampoline at 0x827F70 (16 bytes of
  code followed by two literal words, in the former `A1 03/05` code, which has been unreachable since
  Stage B). For subtype 4 the trampoline stores packet byte 2 in RAM byte 0x209CE6 (unused in raw mode 4).
  It then branches to the unchanged stock `A1` handler, with the link register (lr) preserved so that the
  handler returns to the dispatcher.
- Callback: the callback is identical to that of B2, with one addition. The desired CTRL1 value equals
  the stored byte if its low nibble is 4 and it lies in 0x24..0x54, and 0x54 otherwise. This value is
  compared with CTRL1 at every tick (226 of 246 bytes used).

Phone tests (application 1.5, 30 s of data per test, `tools/phone_run.py 30 --rate=X`):

| Rate | Samples | Measured rate | Missed | Left out |
|---|---|---|---|---|
| 12.5 Hz | 379 in 30.2 s | 12.505 Hz | 0 | 37 (first ticks after Start) |
| 25 Hz | 757 in 30.2 s | 24.992 Hz | 0 | 23 (first ticks) |
| 50 Hz | 1509 in 30.2 s | 49.987 Hz | 0 | 35 (first ticks) |
| 100 Hz | 2923 in 30.3 s | 99.907 Hz (main 23 s segment) | 0 | 143 (4.7 %) |

In the first three runs the ring lay still. The only samples left out were those of the first ticks after
Start, while the stock configuration was still active in the chip. In the 100 Hz run the ring was moved
from about 4 s onward, and the firmware changed the chip configuration 3 more times (5 segments), as with
B2. A plot of these runs is given in [images/example_rates.png](images/example_rates.png).

### Stage C: unconditional advertising after a link loss (C2 1.01.03)

The builder is `stage_c.py`, and it is applied on top of B3. The patch points were identified on
2026-11-26 from the disassembly.

- **Cause of the silent ring.** The connection handler (0x82CB2A) restarts advertising after a
  disconnection only when byte 0x209CE4 is 0 (`cmp r0,#0 ; bne` at 0x82CBEA). `A1 04` sets that byte.
  `A1 02` (the former stop command of the application) clears 0x209CE5 but not 0x209CE4. Only `A1 05` or
  the charger handler clears it. Consequently, after any recording, a subsequent link loss left the ring
  silent until it was placed on the charger.
- **C2 (1.01.03):** the `bne` at 0x82CBEC is replaced by a `nop`. The ring then advertises after every
  disconnection. Application version 1.8 also sends `A1 05` after `A1 02` at Stop, which resolves the same
  problem on older firmware.
- **C (1.01.01, tested, not retained):** C extends C2 with guards that act while raw mode 4 is active
  (byte 0x209CE5 == 4). The guards bypass the firmware's accelerometer state machine (0x832D2C, called
  at 0x8332C2) and its "accelerometer on / tap setup" routine (0x8327C8, called at 0x82BF8E, 0x82D2C4,
  0x8336EA). The aim was to prevent the configuration changes that caused a loss of about 5 % at 100 Hz.
  On the ring the result was worse: 2745 samples in 31 s (89 Hz effective) without gaps in the sample
  numbers. Samples were therefore lost inside the FIFO of the chip. The state machine appears to
  contribute to keeping the FIFO drained. C is built with `python stage_c.py`, and C2 with
  `python stage_c.py adv-only`.

Phone tests (application 1.8, firmware 1.01.03, 100 Hz, ring worn):

- A 60 s test gave 5725 samples, with 0 missed and 79 left out (configuration changes), and segment
  rates of 99.53, 100 and 100 Hz.
- Bluetooth on the phone was switched off for 10 s while the application held the link to the ring. The
  link dropped, and the ring returned **without the charger**. The application reconnected 52 s after
  Bluetooth was re-enabled. Previously, the ring remained silent until it touched its charger. With this
  firmware, the application waits for the larger of 90 s and the value of the setting
  **Charger alert after** (default 20 s) before it requests that the ring be placed on the charger. Since
  application version 1.9.1, this rule applies to every patched image whose version is 1.01.NN with odd NN.

### Stages D and E: sample loss at 100 Hz (D 1.01.05 tested, E 1.01.09)

- **D (1.01.05, `stage_d.py`, tested, not retained):** D extends C2 with a filter in front of the
  register-write helper 0x831F7C. While raw mode 4 is active, writes to CTRL1/CTRL6/FIFO_CTRL/WAKE_UP_THS
  that do not originate in the raw-mode callback are discarded (the filter checks the saved return address
  of the helper). A test of 60 s at 100 Hz with the ring in motion gave 5693 samples, 10 missed and 53
  left out. Configuration changes still occurred, so the firmware also writes to the chip by another path
  (a multi-byte write helper is located at 0x831FAE). This stage was not retained.
- **Nature of the losses.** With the ring in motion, 80-94 samples per second reached the application on
  C/C2/D, without gaps in the sample numbers. Samples are therefore lost inside the 32-sample FIFO of the
  chip (0.32 s at 100 Hz) when the 200 ms raw tick is late. The firmware's own motion processing delays
  this tick.
- **E (1.01.09, `stage_c.py adv-only --tick100`):** E is C2 with the raw tick at 104 ms instead of
  200 ms (one byte at 0x82829A: `movs r2,#0x0D`), which doubles the FIFO margin. A test of 30 s at 100 Hz
  with the ring in motion gave 2837 samples, with 0 missed and 99 left out, and 95 samples per second
  were produced. This result is better than C2 under similar motion (80-94), but does not yet reach the
  full 100.
- The C2 code was also flashed as 1.01.07 (`--as-1.01.07`) to revert from D.

### Stages F and G: lossless acquisition at 100 Hz (G 1.01.13)

The causes of the 100 Hz sample loss were identified from a per-tick arrival analysis (`rx_t_s`, `seq`)
and three probes:

1. **A slow link.** Shortly after Record, the ring itself requests a 120 ms connection interval with a
   slave latency of 4 (observed through the connection-update callback of Android). Such a link carries
   about 33 samples per second. Application version 1.9 immediately requests the fast interval again
   (15 ms within about 4 s).
2. **The ring's own heart-rate measurements** (the QRing heart-rate log, every 30 min on the test ring,
   and any real-time measurement). A measurement started during a recording reduced delivery to 75-93
   samples per second. Application version 1.9 pauses the log at Record (`16 02 02 <interval> <x>`), stops
   any running measurement (`6A 01 00`), and restores the log at Stop (`16 02 01 ...`), also after the
   application has been killed.
3. **The ring's notification queue discarded data.** `SEND` (0x82DE44) queues 16-byte packets in a
   128-entry circular queue (2.5 s at 100 Hz), and the sender (0x82DE78) retries a failed send 20 ms
   later. After 20 failures, however (about 0.4 s of a busy link, for example while the phone pages
   another Bluetooth device), the sender set read = write and thereby discarded the entire queue. A loss
   of 256 samples appears as "10 missed" in the application (256 mod 82 buffer slots). This explains why
   that number recurred.

- **F (1.01.11, `stage_c.py --tick100`):** F combines C (no chip configuration changes while streaming),
  C2 and E. Stage C had appeared worse only because of cause 1. With the application correction, a 40 s
  test gave 3974 samples, with 0 missed and 0 left out, and one segment at 99.974 Hz. A 2 min test with
  motion still lost samples to causes 2 and 3.
- **G (1.01.13, on the ring until Stage H was flashed on 2026-11-27, `stage_c.py --tick100 --keep-queue`):**
  G extends F with a sender that retains its queue (`ldrh r0,[r5,#2] ; strh r0,[r5]` at 0x82DEA8 are
  replaced by two `nop`s) and retries until the link is free again.
- **G test.** Application 1.9 recorded for 4 min at 100 Hz with the ring in motion, while the phone paged
  its watch during the run. The test gave 23977 samples, with **0 missed, one unbroken segment from 1.3 s
  to 241.6 s at 99.791 Hz, and no gap longer than 11 ms**. The 59 samples left out all lie in the first
  1.3 s (the chip still had the ring's own configuration when Record was pressed). The value of 99.79 Hz
  reflects the chip's own clock measured against the phone's clock (0.2 % slow). Every sample that the
  chip produced is in the file, evenly spaced in time.

Limitations: the queue holds 2.5 s of data, so a link blocked for longer still loses data (the
application then shows a segment break). While streaming, the ring performs no step counting or gesture
detection. The ring's heart-rate log is paused from Record to Stop only when the application setting
**Pause heart-rate log while recording** is enabled, which is the default.

### Stage H: suppression of the slow link and a sender that clears its backlog (1.01.15)

With the Yost inertial measurement units (IMUs) of the Triple Recorder application
(https://github.com/covdetbaba/triple-recorder-android) on the same phone, Stage G still lost samples
occasionally. The following causes were identified on 2026-11-27 (three independent searches of the
code, two of which agreed on the same call):

1. **The slow link results from an idle timeout.** Every phone command except 0x43/0x48 resets the 1 s
   timer "m_ble_packet_timer_id" (callback 0x82E1B8). After 15 s without a command (the application sends
   none after `A1 04`), the firmware sets link mode 2 (table 0x845A1C: 100-125 ms, latency 4, timeout
   5 s), which Android reports as 120 ms / 4 / 5000 ms. Every link request of the ring passes through a
   single call: 0x82D11E `bl 0x82F710` (message 0x0E/0x0A). The function 0x82F710 builds the arguments of
   le_update_conn_param 0x83C104, which is operation 0x350F in the read-only memory (ROM). The application
   requested the fast link again immediately, but the switch took up to about 4 s.
2. **The sender could not clear a backlog.** 0x82DE78 sends until the Bluetooth stack refuses a packet,
   and it then called os_delay(20) (ROM address 0x13146). This call is a blocking 20 ms wait of the
   firmware's application task. The same task also handles the send-complete events of the stack, which
   run the sender again. During a backlog this cost one 20 ms block per packet. The ring therefore sent
   packets only at about the rate at which it samples (about 48 packets/s), and a backlog never drained.
   The 2.5 s queue then overflowed later.

- **H (1.01.15, `stage_c.py --tick100 --keep-queue --stage-h`):** H extends G with two additions. (1) 0x82D11E
  calls a 16-byte guard at 0x827F2C (free filler left by B3). The guard skips the link request while raw
  mode 4 is active (byte 0x209CE5 == 4) and otherwise issues it exactly as before. The mode state machine
  and the timers of the ring continue to run. (2) The queue-1 `bl os_delay` at 0x82DEA2 is replaced by two
  `nop`s. The wait added no retry, because queue 1 is retried only by the next SEND or send-complete
  event. Queue 2 (0xB6-byte packets of the data synchronization of the vendor application) is unchanged.
  The image was flashed over the air on 2026-11-27 in 10 s, and the ring returned by itself (without the
  charger).

## 5. Image inventory

| Version | Built by | Counter | Content | SHA-256 |
|---|---|---|---|---|
| 1.00.02 | vendor | 0x1041 | stock | `100983a2de04475c96f13839493decc9cf247935da792f24dec27c5e188fa0c3` |
| 1.00.90 | `package.py stage0` | 0x20041 | stock code | `9b444a6d0613db928bfe22130afdb09021935e463ec57167fcc3f5b747630f87` |
| 1.00.91 | `stage_a.py` | 0x30041 | Stage A | `927ef4f0eea33399ed4928495d1570d563aa940c157cc90e2be0cdb88cc72e8a` |
| 1.00.92 | `stage_a.py` | 0x40041 | stock code | `39bb9ffef86bb070ea8847406bb3a9c2cefd1bcc7bb9db3714e0d7f6bd598054` |
| 1.00.93 | `stage_a2.py` | 0x50041 | Stage A2 | `509bdec8d61f0471a422f9f4cb79b2a97373ae59324edc1e04f9743cf08aeac2` |
| 1.00.94 | `stage_a2.py` | 0x60041 | stock code | `4d609f29607c4db874aeae3092dd7b08036b38b37c599f90299bcb1a57cbec26` |
| 1.00.95 | (first `stage_b.py`, superseded) | 0x70041 | Stage B | `501971fa9651ebdea481837475dea5355b2af94d867c4a7ebc3fd89d9306bf4e` |
| 1.00.96 | (same) | 0x80041 | stock code | `12ba9d0ddc420302b0eccded5fc9cf2d294134880ef3b83425c1a06a6deff6b8` |
| 1.00.97 | `stage_b.py` | 0x90041 | Stage B2 | `5243f8b9853509c3a2f05bef19d3d0d90ea151f63d8b3bf0da495a20d1a74e3c` |
| 1.00.98 | `stage_b.py` | 0xA0041 | stock code | `6f74792540b069c57b264abd4471d2b9e834efc1444b2b6d721f61d551b3550a` |
| 1.00.99 | `stage_b3.py` | 0xB0041 | Stage B3 | `e21e17bac89e0534f11a3ea5c35fa01fe69e03a839b684f50752ca011f7d548a` |
| 1.01.00 | `stage_b3.py` | 0xC0041 | stock code | `123f95a7ef695d8a1574cf7fc4bcba6014495ffcd54bb3d7458a081eaed4bc4b` |
| 1.01.01 | `stage_c.py` | 0xD0041 | Stage C (tested, lost samples) | `0374e4e5b51f362c1a8c0d1ad621e28dc4c168b59595885149ba5be348b32065` |
| 1.01.02 | `stage_c.py` | 0xE0041 | stock code | `e0b710805e033d13da60ca1fcf7872ccbb65788bc5b305f4d1535106cf489894` |
| 1.01.03 | `stage_c.py adv-only` | 0xF0041 | Stage C2 | `482daef1d902cdec3899871d2e46951a2ed22272995e7804ec44aa108c4bc1c6` |
| 1.01.04 | `stage_c.py adv-only` | 0x100041 | stock code | `3bfe3a3e7198a2763d0cfce3355ef5ae959bff140d9994921cefebfabfbb4b07` |
| 1.01.05 | `stage_d.py` | 0x110041 | Stage D (tested, not retained) | `6cb7576a65c5b4e8a19648a992f1c4e683659d32f9e2c118b432435e81233844` |
| 1.01.06 | `stage_d.py` | 0x120041 | stock code | `a7568bcafabc105dc0f47f4ac93dc40daf8210069296ee7020e5bd7eb62c3550` |
| 1.01.07 | `stage_c.py adv-only --as-1.01.07` | 0x130041 | Stage C2 code (reversion from D) | `46805688545c8d99fdb946d996e73b0cd8ef5a9c919eaceca16fb633665c0370` |
| 1.01.08 | `stage_c.py adv-only --as-1.01.07` | 0x140041 | stock code | `77b5fd634c2c635e9f1f4a071b10003b137a95bf65ddf19b7523b4dd039afe99` |
| 1.01.09 | `stage_c.py adv-only --tick100` | 0x150041 | Stage E | `91984222d8f28098e235c89aa9a8f1da4cb0cdeb297fd4d2a467efa8952d0dbe` |
| 1.01.10 | `stage_c.py adv-only --tick100` | 0x160041 | stock code | `cdc3d3a3dc7f258fdeae7b1578363bded4408ef058e17e6ee1acb6e01fabe74d` |
| 1.01.11 | `stage_c.py --tick100` | 0x170041 | Stage F | `0bf4f01ab7316e4ceb6201d70f8c7f99ad99a2a416d1215be18d7c58054675e2` |
| 1.01.12 | `stage_c.py --tick100` | 0x180041 | stock code | `38c002e692eb9f049a59ba5f17d6eae9ce923282a77a398eb603950cc3ce62a0` |
| 1.01.13 | `stage_c.py --tick100 --keep-queue` | 0x190041 | Stage G, lossless 100 Hz with the ring alone | `3ec5d0d719db16da206d18066ded0482a8c575e31e50ab0d7ad80d1226b5e89f` |
| 1.01.14 | `stage_c.py --tick100 --keep-queue` | 0x1A0041 | stock code | `4b8471348b2551126a16387238741d805101340c0c6adf6da8e1788b9af8a092` |
| **1.01.15** | `stage_c.py --tick100 --keep-queue --stage-h` | 0x1B0041 | **Stage H (currently on the ring)** | `9a538cf6fc17198daeb86d7c7a6606608d7276ec8e3549b3bffd77b761169751` |
| **1.01.16** | `stage_c.py --tick100 --keep-queue --stage-h` | 0x1C0041 | **stock code, the current recovery image** | `4a4335eff33b12e4a3336ea2d738e9e910b5d7d49cb481a06bd92b5c7f5313fb` |

1.00.95 and 1.00.96 cannot be rebuilt, because `stage_b.py` was modified in place to produce B2. Each
patch builder (`stage_*.py`) also writes a recovery image (stock code with the next counter), so that the
ring can always be reverted. The Stage 0 image (1.00.90) written by `package.py` is itself stock code.
Because `stage_c.py` and `stage_d.py` run `stage_b3.py` first, they also rewrite
`RT12CR2_1.00.99_stageB3.bin` and `RT12CR2_1.01.00_recovery.bin`.

## 6. Rebuilding and flashing

```powershell
cd firmware
pip install -r requirements.txt          # capstone, used to print the patched code
copy <path>\RT12CR2_1.00.02_260929.bin .
python stage_b3.py                       # writes RT12CR2_1.00.99_stageB3.bin and RT12CR2_1.01.00_recovery.bin
```

Each patch builder (`stage_*.py`) prints the patched code, or a part of it, as disassembly. Every builder
verifies that no byte outside its patch regions has changed. In `stage_c.py`, this check runs before the
options `--tick100`, `--keep-queue` and `--stage-h` (Stages E to H) are applied. For these options, the
builder checks only the original bytes at each additional patch site.

To flash an image, enable USB debugging on the phone, place the ring near the phone, and run the following
commands from the repository root (the parent directory of `firmware/`):

```powershell
.\gradlew assembleDebug                  # the OTA hook is in debug builds only
python tools\ota_run.py firmware\RT12CR2_1.00.99_stageB3.bin
```

`ota_run.py` performs the following steps. It installs the debug build of the application and copies the
image into the application's private folder (via `/data/local/tmp`, then `run-as`, because the
application cannot read `/sdcard/Android/data`). It closes QRing and checks, within the application, the
ring's hardware string (`RT12CR2_V1.0`), the image size (139148) and the SHA-256 hash. It then flashes the
image, waits for the reboot and reads the firmware string again. If the release build of the application
is in daily use, it should be reinstalled afterwards.

To return to stock code, flash in the same way a recovery image whose counter exceeds that of the image on
the ring (Section 1). Each patch builder writes such an image together with its stage image. After the
Stage B3 example above, this image is `RT12CR2_1.01.00_recovery.bin`. For Stage H (1.01.15), it is
`RT12CR2_1.01.16_recovery.bin`, which `python stage_c.py --tick100 --keep-queue --stage-h` writes. If QRing
offers a firmware update at any time, accepting it is also expected to restore the stock firmware.

## 7. Open issues

- QRing step counts and heart rate after a session on patched firmware have not been verified. During
  recording, the patch holds the chip at the selected rate. After Stop, the chip may remain at that rate
  until the ring's firmware next changes the configuration itself (a few seconds when the ring is
  stationary).
- No PPG or peripheral oxygen saturation (SpO2) values are available while streaming on Stage B images.
- Stage G with application version 1.9 achieved lossless acquisition at 100 Hz with the ring alone (see
  above). With the Yost IMUs of the Triple Recorder application on the same phone, Stage G still lost
  samples occasionally. Stage H (1.01.15) addresses the two causes identified for these losses (see
  Stage H above). Two limitations remain: approximately the first 1.3 s after Record (the chip still has
  the ring's own configuration), and a link blocked for more than 2.5 s.
- The patches have not been tested on other COLMI models or on other RT12 firmware versions. The builders
  refuse any file other than RT12CR2 1.00.02.
