# Firmware study: from 1 Hz to a chosen rate up to 100 Hz

The stock COLMI Ring 2 firmware sends one accelerometer sample per second, far too slow for
walking and vibration work. This file records how the firmware was read, what was changed, how
each image was tested on the ring, and how to rebuild, flash and undo it. All work was done on
2026-11-25 on one ring (hardware `RT12CR2_V1.0`, stock firmware `RT12CR2_1.00.02_260929`).

> **Warning.** Flashing modified firmware can make a ring unusable, and there is no known wired
> rescue. Every image here was flashed and tested on one ring only. The patches only change code
> that runs while the raw sensor stream is on, so a bug there should cause a reset, not a dead
> boot, but that is not a guarantee. Use at your own risk.

The scripts are in [`../firmware/`](../firmware). The stock firmware file is the vendor's, so it is
not in this repository, and neither are images built from it. The scripts rebuild every image
below byte for byte from the stock file (checked 2026-11-25, SHA-256 values below).

## 1. The firmware file

- Source: the QRing app downloads it to the phone:
  `/sdcard/Android/data/com.app.cq.ring/files/dfu/RT12CR2_1.00.02_260929.bin`.
  Copy it into `firmware/` (on recent Android, use a file manager or `adb pull` from a PC).
- 139148 bytes, SHA-256 `100983a2de04475c96f13839493decc9cf247935da792f24dec27c5e188fa0c3`.
  Every builder checks this hash first and stops on any other file.
- Not encrypted, not signed: plain ARMv6-M Thumb code for a Realtek RTL8762-family chip, with
  readable log strings.
- Layout: 0x50-byte QRing wrapper, 0x400-byte Realtek header, code linked at 0x00826400.
  File offset = address - 0x826000 + 0x50.
- Tools: `disasm.py <bin> listing.txt` writes the full disassembly (needs `capstone`),
  `fn.py` prints one function, `refs.py` finds the code that loads a constant.

### Image checks (same structure as the RT11 rings patched by DevanMetz/colmi-r12-zwift)

| Offset | Field | Stock | Patched image |
|---|---|---|---|
| 0x0C | u32 byte sum of file[0x50:] | 0x00C3998E | recomputed |
| 0x52 | u16 control flags | 0x0981 | 0x0901 (flashable) |
| 0x56 | u16 CRC-16/ARC of file[0x450:] | 0 | computed |
| 0xB0 | u32 counter | 0x1041 | must be higher than the image on the ring |
| 5 places | version text `1.00.02` | | new version, e.g. `1.00.99` |

`package.py` does this packaging. The counter rule: a new image must carry a higher counter than
the one on the ring. Whether equal or lower counters are refused was not tested.

## 2. Why the stock stream is 1 Hz

- The command dispatcher calls the `A1` handler at 0x00828104 (call site 0x0082C6AC).
- `A1 04` starts a repeating timer: `movs r2,#0x7d ; lsls r2,r2,#3` = 1000 ms (0x00828298),
  callback 0x00827E46.
- Each tick the callback sends `A1 01`, `A1 02`, `A1 03`, `A1 05` once. `A1 03` copies the newest
  sample from a RAM ring buffer at 0x0020BE00 (82 samples x 6 bytes, write offset at +8, data at +0x0C).

Credit: on the R02 ring, the discussion in atc1441/ATC_RF03_Ring issue 24
(https://github.com/atc1441/ATC_RF03_Ring/issues/24) showed that the raw-sensor rate is a constant in the
firmware. There, halsbox found the byte of R02 firmware 3.00.06 that sets the delay between raw-sensor
notifications, loaded by the same `movs #0x7d ; lsls #3` pair. This study finds the same for the RT12.

## 3. What the ring measures inside

- Accelerometer: ST LIS2DW12 (WHO_AM_I 0x44) on I2C address 0x19. Register read/write helpers
  0x00831F48 (`reg, buf, len`) and 0x00831F7C (`reg, val`) take the firmware's I2C mutex.
- Normal setup: CTRL6 = 0x50 (+-4 g, bandwidth ODR/4), FIFO_CTRL = 0xDF (continuous, 32 deep),
  CTRL1 = 0x32 = 25 Hz low-power 14-bit. The firmware drains the FIFO into the RAM buffer
  (function 0x008324F4) about every 800 ms. So 25 samples per second exist inside the ring; the
  stock stream sends one.
- Wake/gesture setup: CTRL6 = 0x00 (+-2 g), CTRL1 = 0x62 (200 Hz), WAKE_UP_THS = 0x41 (SLEEP_ON,
  so the chip drops itself to 12.5 Hz when still). The firmware switches to this whenever it pauses
  the normal stream: every few seconds while the ring moves, and whenever it is still.
- The chip supports 1.6 to 1600 Hz.

## 4. Stages

### Stage 0: prove the flashing path (1.00.90)

`python package.py stage0`: code identical to stock; only version text, counter (0x20041), flags,
CRC and sum change. Flashed from the phone in 12 s (136 chunks), end check passed, the ring came back
in under 25 s reporting `RT12CR2_1.00.90_260929` and streamed normally at 1 Hz. This proved the OTA
path on RT12 and gave the first recovery image (stock code).

### Stage A: real 25 Hz (1.00.91), then A2 (1.00.93)

- A (`stage_a.py`): raw-mode timer 1000 -> 200 ms (`movs r2,#0x19`); each tick drains the FIFO (only
  when the accelerometer flag 0x20BE01 is set, like stock) and sends the newest 8 samples as `A1 13`
  pairs. 659 samples in 30 s, all different, but 24 of 32 samples were lost each time the firmware
  let the FIFO fill (pauses of about 1.3 s every few seconds).
- A2 (`stage_a2.py`): keeps "next unsent offset / 2" in RAM byte 0x00209CE7 (raw-mode state byte 3;
  stock uses it only as the `A1 07` counter) and sends every new whole pair once as `A1 14`
  (little-endian). More than 20 pairs at once means stale memory, so only the last 4 pairs go out.
  It fits in the freed `A1 03` / `A1 05` code. Phone tests: 1506 and 1408 samples, 0 missed, |a|
  0.999-1.006 g at rest.
- Found here: wake-mode bursts. While the firmware pauses the stream the FIFO fills with +-2 g /
  200 Hz samples that come out as one 16-42 sample burst when streaming resumes (|a| reads 2 g at
  rest, time span about 0.16 s, not 1.3 s). They made segments look like 26-28 Hz. The app drops
  them (a tick of 8 or more samples after 0.3 s without new samples, or right after such a tick).
  With that every segment measured 24.8-25.5 Hz.
- Pauses over 1.28 s overflow the 32-sample chip FIFO. Those samples are lost inside the chip.

### Stage B: 100 Hz (1.00.95, then B2 1.00.97)

`stage_b.py` replaces the whole raw-mode callback body (0x827E4A..0x827F3F, 194 of 246 bytes; the
literal pool at 0x827F40 is shared with other code and stays untouched; `A1 01/02/05` are no longer
sent, so there is no PPG in this mode). Each 200 ms tick:

1. Write WAKE_UP_THS (0x34) = 0x01: SLEEP_ON off, the firmware's wake threshold kept.
2. Read CTRL1. If it is not 0x54, the firmware changed the chip setup: mark this tick foreign
   (`A1 17`) and write CTRL6 = 0x50, FIFO_CTRL = 0xDF, CTRL1 = 0x54 (100 Hz high-performance,
   +-4 g, bandwidth 25 Hz). Only then, so the chip's filter is not restarted every tick.
3. Drain the FIFO, then send every new whole pair (`A1 16`, the A2 state logic, at most 240 bytes
   = 40 samples per tick).
4. Load r4-r7 as the stock end-of-tick code expects and jump to it (0x827FC0).

The first version B (1.00.95) lacked step 1: the chip's own SLEEP_ON (set by the firmware's wake
setup) dropped it to 12.5 Hz whenever the motion was small, while CTRL1 still read 0x54, so the
stream came in at 1-2 packets per tick. B2 fixed it.

B2 phone tests: 5648 samples in 60.4 s (94 % of 100 Hz), 0 missed, 288 left out at setup changes;
2860 samples in 30.7 s, 0 missed. Segment rates 99.9-102 Hz. Clean segment starts after the app
drops 3 settling samples. Peaks to 4.7 g |a| while shaking (+-4 g per axis can clip).

### Stage B3: the app chooses the rate (1.00.99)

`stage_b3.py`. The start command becomes `A1 04 <CTRL1 code>` (0x24 = 12.5 Hz, 0x34 = 25 Hz,
0x44 = 50 Hz, 0x54 = 100 Hz, all high-performance 14-bit, +-4 g, bandwidth ODR/4). Anything else,
the old `A1 04 00` too, means 100 Hz.

- Hook: the dispatcher's `bl 0x828104` at 0x82C6AC now calls a 16-byte trampoline at 0x827F70
  (old `A1 03/05` code, unreachable since Stage B). For subtype 4 it stores packet byte 2 in RAM
  byte 0x209CE6 (unused in raw mode 4), then jumps to the stock `A1` handler unchanged (lr kept,
  so the handler returns to the dispatcher).
- Callback as B2, plus: desired CTRL1 = that byte if its low nibble is 4 and it lies in
  0x24..0x54, else 0x54; compared with CTRL1 each tick (226 of 246 bytes used).

Phone tests (app 1.5, 30 s of data each, `tools/phone_run.py 30 --rate=X`):

| Rate | Samples | Measured | Missed | Left out |
|---|---|---|---|---|
| 12.5 Hz | 379 in 30.2 s | 12.505 Hz | 0 | 37 (first ticks after Start) |
| 25 Hz | 757 in 30.2 s | 24.992 Hz | 0 | 23 (first ticks) |
| 50 Hz | 1509 in 30.2 s | 49.987 Hz | 0 | 35 (first ticks) |
| 100 Hz | 2923 in 30.3 s | 99.907 Hz (main 23 s segment) | 0 | 143 (4.7 %) |

In the first three runs the ring lay still and the only samples left out were the first ticks after
Start, while the stock setup was still in the chip. In the 100 Hz run the ring was moved from about
4 s on, and the firmware changed the chip setup 3 more times (5 segments), as with B2.
Plot: [images/example_rates.png](images/example_rates.png).

### Stage C: always advertise after a lost link (C2 1.01.03)

`stage_c.py`, on top of B3. Patch points found on 2026-11-26 from the disassembly.

- **Why the ring went silent.** The connection handler (0x82CB2A) restarts advertising after a
  disconnect only when byte 0x209CE4 is 0 (`cmp r0,#0 ; bne` at 0x82CBEA). `A1 04` sets that byte;
  `A1 02` (the app's old stop) clears 0x209CE5 but not 0x209CE4; only `A1 05` or the charger handler
  clear it. So after any recording, a later lost link left the ring silent until the charger.
- **C2 (1.01.03):** the `bne` at 0x82CBEC becomes a `nop`. The ring advertises
  after every disconnect. App 1.8 also sends `A1 05` after `A1 02` at Stop, which fixes the same
  thing on older firmware.
- **C (1.01.01, tried, not kept):** C2 plus guards that skip the firmware's accelerometer state
  machine (0x832D2C, called at 0x8332C2) and its "accelerometer on / tap setup" routine (0x8327C8,
  called at 0x82BF8E, 0x82D2C4, 0x8336EA) while raw mode 4 is on (byte 0x209CE5 == 4). The aim was
  to stop the setup changes that cost about 5 % at 100 Hz. On the ring it made things worse: 2745
  samples in 31 s (89 Hz effective) with no sample-number gaps, so samples were lost inside the
  chip's FIFO; the state machine seems to take part in keeping the FIFO drained. Built with
  `python stage_c.py`; C2 with `python stage_c.py adv-only`.

Phone tests (app 1.8, firmware 1.01.03, 100 Hz, ring worn):

- 60 s: 5725 samples, 0 missed, 79 left out (setup changes), segment rates 99.53 / 100 / 100 Hz.
- Phone Bluetooth switched off for 10 s while the app held the ring: the link dropped, and the ring
  came back **without the charger**: the app reconnected 52 s after Bluetooth was back. Before, the
  ring stayed silent until it touched its charger. The app now waits 90 s (not 20 s) before asking
  for the charger with this firmware.

### Stage D and E: the 100 Hz losses (1.01.05 tried; E 1.01.09)

- **D (1.01.05, `stage_d.py`, tried, not kept):** C2 plus a filter in front of the register-write
  helper 0x831F7C: while raw mode 4 is on, writes to CTRL1/CTRL6/FIFO_CTRL/WAKE_UP_THS that do not
  come from the raw-mode callback are dropped (the filter checks the helper's saved return address).
  60 s at 100 Hz, ring moved: 5693 samples, 10 missed, 53 left out: setup changes still happened, so
  the firmware also writes the chip another way (a multi-byte write helper sits at 0x831FAE). Not kept.
- **What the losses are.** With the ring moving, 80-94 samples per second reached the app on
  C/C2/D, with no sample-number gaps: samples are lost inside the chip's 32-sample FIFO (0.32 s at
  100 Hz) when the 200 ms raw tick is late. The firmware's own motion work delays it.
- **E (1.01.09, `stage_c.py adv-only --tick100`):** C2 with the raw tick at 104 ms
  instead of 200 ms (one byte at 0x82829A: `movs r2,#0x0D`), so the FIFO has twice the margin.
  30 s at 100 Hz, ring moved: 2837 samples, 0 missed, 99 left out, 95 samples per second produced.
  Better than C2 under similar motion (80-94), not yet the full 100.
- C2's code was also flashed as 1.01.07 (`--as-1.01.07`) to go back from D.

### Stage F and G: lossless 100 Hz (G 1.01.13, current)

Where the 100 Hz samples went, found from per-tick arrival analysis (`rx_t_s`, `seq`) and three probes:

1. **A slow link.** Shortly after Record the ring itself asks for a 120 ms connection interval with
   slave latency 4 (seen through Android's connection-update callback). That carries about 33
   samples per second. App 1.9 asks for the fast interval again at once (15 ms within about 4 s).
2. **The ring's own heart-rate measurements** (QRing's heart-rate log, every 30 min here, and any
   real-time measurement): starting one during a recording dropped delivery to 75-93 samples per
   second. App 1.9 pauses the log at Record (`16 02 02 <interval> <x>`), stops a running measurement
   (`6A 01 00`) and puts the log back at Stop (`16 02 01 ...`), also after an app kill.
3. **The ring's notification queue threw data away.** `SEND` (0x82DE44) queues 16-byte packets in a
   128-entry ring (2.5 s at 100 Hz) and the sender (0x82DE78) retries a failed send 20 ms later; but
   after 20 failures (about 0.4 s of a busy link, for example while the phone pages another
   Bluetooth device) it set read = write and dropped the whole queue. Dropping 256 samples looks like
   "10 missed" in the app (256 mod 82 buffer slots), which is why that number kept coming back.

- **F (1.01.11, `stage_c.py --tick100`):** C (no chip-setup changes while streaming) + C2 + E. Stage C
  had looked worse only because of cause 1; with the app fix, 40 s: 3974 samples, 0 missed, 0 left
  out, one segment at 99.974 Hz. 2 min with motion still lost samples to causes 2 and 3.
- **G (1.01.13, on the ring now, `stage_c.py --tick100 --keep-queue`):** F + the sender keeps its
  queue (`ldrh r0,[r5,#2] ; strh r0,[r5]` at 0x82DEA8 become two `nop`s) and retries until the link
  is free again.
- **G test (app 1.9, 4 min at 100 Hz, ring moved, phone paging its watch during the run):** 23977
  samples, **0 missed, one unbroken segment from 1.3 s to 241.6 s at 99.791 Hz, no gap over 11 ms**.
  The 59 left-out samples are all in the first 1.3 s (the chip still had the ring's own setup when
  Record was pressed). 99.79 Hz is the chip's own clock against the phone's (0.2 % slow); every
  sample it produced is in the file, evenly timed.

Limits: the queue holds 2.5 s, so a link blocked for longer still loses data (the app then shows a
segment break). While streaming, the ring does no step counting, gestures or heart-rate logging.

### Stage H: no slow link, a sender that catches up (1.01.15)

With the Yost IMUs of the Triple Recorder app (https://github.com/covdetbaba/triple-recorder-android) on the same phone, Stage G still lost samples now and then. Found
2026-11-27 (three independent searches of the code, two of them agreeing on the same call):

1. **The slow link is an idle timeout.** Every phone command except 0x43/0x48 resets the 1 s timer
   "m_ble_packet_timer_id" (callback 0x82E1B8). After 15 s without a command (the app sends none after
   `A1 04`) it sets link mode 2 (table 0x845A1C: 100-125 ms, latency 4, timeout 5 s), which Android shows as
   120 ms / 4 / 5000 ms. Every link request of the ring leaves through one call: 0x82D11E `bl 0x82F710`
   (message 0x0E/0x0A; 0x82F710 builds the arguments of le_update_conn_param 0x83C104, ROM op 0x350F).
   The app asked for the fast link again at once, but the switch took up to ~4 s.
2. **The sender could not catch up.** 0x82DE78 sends until the stack refuses a packet and then called
   os_delay(20) (ROM 0x13146): a blocking 20 ms wait of the app task, which is also the task that handles the
   stack's send-complete events that run the sender again. In a backlog that cost one 20 ms block per packet,
   so the ring sent only about as fast as it samples (~48 packets/s) and a backlog never drained; the 2.5 s
   queue then overflowed later.

- **H (1.01.15, `stage_c.py --tick100 --keep-queue --stage-h`):** G + (1) 0x82D11E calls a 16-byte guard at
  0x827F2C (free filler left by B3) that skips the link request while raw mode 4 is on (byte 0x209CE5 == 4)
  and otherwise makes it exactly as before; the ring's mode state machine and timers still run; (2) the
  queue-1 `bl os_delay` at 0x82DEA2 becomes two `nop`s (the wait added no retry: queue 1 is retried only by
  the next SEND or send-complete). Queue 2 (0xB6-byte packets of the vendor app's data sync) is unchanged.
  Flashed 2026-11-27 over the air in 10 s; the ring came back by itself (no charger).

## 5. All images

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
| 1.01.01 | `stage_c.py` | 0xD0041 | Stage C (tried, lost samples) | `0374e4e5b51f362c1a8c0d1ad621e28dc4c168b59595885149ba5be348b32065` |
| 1.01.02 | `stage_c.py` | 0xE0041 | stock code | `e0b710805e033d13da60ca1fcf7872ccbb65788bc5b305f4d1535106cf489894` |
| 1.01.03 | `stage_c.py adv-only` | 0xF0041 | Stage C2 | `482daef1d902cdec3899871d2e46951a2ed22272995e7804ec44aa108c4bc1c6` |
| 1.01.04 | `stage_c.py adv-only` | 0x100041 | stock code | `3bfe3a3e7198a2763d0cfce3355ef5ae959bff140d9994921cefebfabfbb4b07` |
| 1.01.05 | `stage_d.py` | 0x110041 | Stage D (tried, not kept) | `6cb7576a65c5b4e8a19648a992f1c4e683659d32f9e2c118b432435e81233844` |
| 1.01.06 | `stage_d.py` | 0x120041 | stock code | `a7568bcafabc105dc0f47f4ac93dc40daf8210069296ee7020e5bd7eb62c3550` |
| 1.01.07 | `stage_c.py adv-only --as-1.01.07` | 0x130041 | Stage C2 code (back from D) | `46805688545c8d99fdb946d996e73b0cd8ef5a9c919eaceca16fb633665c0370` |
| 1.01.08 | `stage_c.py adv-only --as-1.01.07` | 0x140041 | stock code | `77b5fd634c2c635e9f1f4a071b10003b137a95bf65ddf19b7523b4dd039afe99` |
| 1.01.09 | `stage_c.py adv-only --tick100` | 0x150041 | Stage E | `91984222d8f28098e235c89aa9a8f1da4cb0cdeb297fd4d2a467efa8952d0dbe` |
| 1.01.10 | `stage_c.py adv-only --tick100` | 0x160041 | stock code | `cdc3d3a3dc7f258fdeae7b1578363bded4408ef058e17e6ee1acb6e01fabe74d` |
| 1.01.11 | `stage_c.py --tick100` | 0x170041 | Stage F | `0bf4f01ab7316e4ceb6201d70f8c7f99ad99a2a416d1215be18d7c58054675e2` |
| 1.01.12 | `stage_c.py --tick100` | 0x180041 | stock code | `38c002e692eb9f049a59ba5f17d6eae9ce923282a77a398eb603950cc3ce62a0` |
| 1.01.13 | `stage_c.py --tick100 --keep-queue` | 0x190041 | Stage G, lossless 100 Hz with the ring alone | `3ec5d0d719db16da206d18066ded0482a8c575e31e50ab0d7ad80d1226b5e89f` |
| 1.01.14 | `stage_c.py --tick100 --keep-queue` | 0x1A0041 | stock code | `4b8471348b2551126a16387238741d805101340c0c6adf6da8e1788b9af8a092` |
| **1.01.15** | `stage_c.py --tick100 --keep-queue --stage-h` | 0x1B0041 | **Stage H (on the ring now)** | `9a538cf6fc17198daeb86d7c7a6606608d7276ec8e3549b3bffd77b761169751` |
| **1.01.16** | `stage_c.py --tick100 --keep-queue --stage-h` | 0x1C0041 | **stock code: the recovery image now** | `4a4335eff33b12e4a3336ea2d738e9e910b5d7d49cb481a06bd92b5c7f5313fb` |

1.00.95 and 1.00.96 cannot be rebuilt: `stage_b.py` was changed into B2 in place. Each builder also
writes a recovery image (stock code with the next counter) so the ring can always go back.

## 6. Rebuild and flash

```powershell
cd firmware
pip install -r requirements.txt          # capstone, used to print the patched code
copy <path>\RT12CR2_1.00.02_260929.bin .
python stage_b3.py                       # writes RT12CR2_1.00.99_stageB3.bin and RT12CR2_1.01.00_recovery.bin
```

Each builder prints the patched code as disassembly and checks that no byte outside its regions
changed. To flash, with the phone on USB debugging and the ring near the phone:

```powershell
.\gradlew assembleDebug                  # the OTA hook is in debug builds only
python tools\ota_run.py firmware\RT12CR2_1.00.99_stageB3.bin
```

`ota_run.py` installs the debug app, copies the image into the app's private folder
(`/data/local/tmp` then `run-as`; the app cannot read `/sdcard/Android/data`), closes QRing, checks
the ring's hardware string (`RT12CR2_V1.0`) and the image size (139148) and SHA-256 in the app,
flashes, waits for the reboot and reads the firmware string again. Reinstall the release app
afterwards if you use it day to day.

To go back to stock code: flash `RT12CR2_1.01.00_recovery.bin` the same way. If QRing ever offers
a firmware update, accepting it should also put stock firmware back.

## 7. Open points

- Not checked: QRing steps and heart rate after a session on patched firmware. While recording,
  the patch keeps the chip at the chosen rate; after Stop the chip may stay there until the ring's
  firmware next changes its setup itself (a few seconds when still).
- No PPG or SpO2 values while streaming on Stage B images.
- Solved in Stage G with app 1.9 (see above): lossless 100 Hz. Left: the first ~1.3 s after Record
  (the chip still has the ring's own setup), and a link blocked for more than 2.5 s.
- Not tested on other COLMI models or other RT12 firmware versions. The builders refuse any file
  other than RT12CR2 1.00.02.
