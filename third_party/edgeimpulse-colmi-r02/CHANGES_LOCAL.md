# Local changes to ring.py (2026-11-25)

The code was cloned from https://github.com/edgeimpulse/example-data-collection-colmi-r02 (commit 289d786,
BSD-3-Clause-Clear). Only `ring.py` was changed, together with `config.json`, which holds the ring's address.
Every change can be identified by comparison with `ring.py` at that upstream commit.

## Motivation

The original script did not produce usable accelerometer data from this ring
(COLMI Ring 2, hardware RT12CR2_V1.0, firmware RT12CR2_1.00.02_260929), for the following reasons:

1. Incorrect decoding. The script unpacks each axis as the 12-bit value of the R02. This ring sends a
   signed 16-bit value per axis. The 12-bit decoding also contained a sign error (it tested bit 7 and
   subtracted 2048). For example, a reading of (-0.873, -0.491, -0.094) g taken with the ring at rest
   was decoded as (3652, 3852, 2000).
2. The ring refuses to stream while it is charging and answers A1 FF. The script did not check for
   this condition.
3. The ring advertises only once every few seconds, at about -95 dBm. The original 5 s scan and 10 s
   connection attempt, without any retry, usually missed it.
4. A single dropped link ended the recording.

## Changes

- The decoder selects the data layout from the firmware and hardware revision strings. When either string
  contains `RT12`, it uses signed 16-bit values at 8192 counts per g. Other rings use 12-bit two's
  complement values (with the sign error corrected) at 512 counts per g. The `--layout` option overrides
  this selection.
- New columns give the acceleration in g, the magnitude `acc_mag_g` and the tilt derived from gravity:
  `roll_deg`, `pitch_deg` and `tilt_ok`. The flag `tilt_ok` is 1 when |a| lies within 0.1 g of 1 g,
  which indicates that the tilt estimate can be trusted.
- A second file, `raw_data/accel_<time>.csv`, contains only the accelerometer rows.
- The script reads the battery reply. If the ring is charging, the script prints LIFT IT OFF and waits.
- The script scans for the ring for up to 60 s and makes 8 connection attempts of 60 s each.
- A watchdog sends the start command again when no accelerometer packet has arrived for 4 s.
- After a dropped link, the script reconnects up to 3 times by default (`--reconnects`) and continues until
  `--duration` seconds of data have been recorded. Each row of `raw_data/accel_<time>.csv` carries a `session`
  number. The file `raw_data/ring_data_<time>.csv` has no session column.
- Rows are flushed to disk as they arrive, so that the data recorded before a crash are preserved.
- `SET_UNITS_METRICS` is no longer sent, because it changes a ring setting and is not required.
- `--resample` is disabled by default. Resampling the data, which arrive at about 1 Hz, to 50 Hz only
  interpolates between samples.
- `--plot` also produces `graphs/accel_<time>_overview.png`, which shows the acceleration in g and the
  tilt against time.
- `save_device_address` merges the address into config.json and no longer overwrites the saved
  application programming interface (API) key.
- The pandas, matplotlib and requests packages are loaded only when they are needed.
- New command-line options: `--address --scan --tries --timeout --reconnects --wait-charger --layout
  --lsb-per-g --beep --quiet`.
- The Edge Impulse upload runs only when `--ei_upload` is given together with a nonzero `--resample` period
  and at least two accelerometer samples were recorded. It uploads the resampled file. Because `--resample`
  is disabled by default, `--ei_upload` alone uploads nothing. Apart from the deferred import of requests,
  the upload function is unchanged. The metadata field `source` now reads `Colmi ring`.
- The help text of `--ei_upload` was corrected on 2026-12-02. It now states that the option uploads the
  resampled file, and only with a nonzero `--resample` and at least two accelerometer samples. The help text
  of `--layout` was corrected on the same day: `auto` selects int16 when the firmware or hardware string
  contains `RT12`.

## Deliberately unchanged

- The firmware file `R02_3.00.06_FasterRawValuesMOD.bin` is intended for R02 hardware. This ring is
  RT12 hardware. Flashing that file could render the ring permanently unusable. It was not used.

## Limitations of this ring

- The ring delivers about 1 sample per second. An additional byte after A1 04 does not change this
  rate (the values 00, 01, 20 and 64 were tested).
- The ring has no gyroscope, only an accelerometer. Consequently, no gyroscope data and no yaw
  (heading) are available. Roll and pitch are derived from gravity and are correct only when the ring
  is nearly stationary.
- While the ring is stationary, it repeats exactly the same reading (no noise).

## Usage

```powershell
cd third_party\edgeimpulse-colmi-r02
python ring.py --duration 60 --plot --beep
```

Before the script is started, place the ring on its charger near the personal computer (PC) and
switch off Bluetooth on the phone. Lift the ring off the charger when the script prompts for it.
Keep the ring within about 20 cm of the PC, because a hand around the ring can interrupt the weak
link. If the link drops, place the ring back on the charger briefly so that it advertises, and lift
it again when prompted.

## First recording (2026-11-25 14:45)

The file `raw_data/accel_20261125_144543.csv` contains 65 samples from 61 s of streaming, with one
reconnection. The median interval between samples was 990 ms. While the ring was rotated, 32
distinct readings were recorded, and |a| ranged from 0.94 to 1.13 g.
