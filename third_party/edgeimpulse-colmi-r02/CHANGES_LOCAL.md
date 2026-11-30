# Local changes to ring.py (2026-11-25)

Cloned from https://github.com/edgeimpulse/example-data-collection-colmi-r02 (commit 289d786,
BSD-3-Clause-Clear). Only `ring.py` was changed, plus `config.json` with the ring's address.
Compare with `ring.py` at that upstream commit to see every change.

## Why

The original script did not give usable accelerometer data from this ring
(COLMI Ring 2, hardware RT12CR2_V1.0, firmware RT12CR2_1.00.02_260929):

1. Wrong decoding. It unpacks each axis as the R02's 12-bit value. This ring sends a signed
   16-bit value per axis. The 12-bit code also had a sign bug (tested bit 7, subtracted 2048).
   Example: a still reading of (-0.873, -0.491, -0.094) g came out as (3652, 3852, 2000).
2. The ring refuses to stream while charging (answers A1 FF). The script never checked.
3. The ring advertises only every few seconds at about -95 dBm. The 5 s scan and 10 s
   connect with no retry usually missed it.
4. One dropped link ended the recording.

## What changed

- Decoding picks the layout from the firmware string: RT12 = signed 16-bit, 8192 counts per g.
  Other rings = 12-bit two's complement (sign fixed), 512 counts per g. `--layout` overrides.
- New columns in g, `acc_mag_g`, and tilt from gravity: `roll_deg`, `pitch_deg`, `tilt_ok`
  (1 when |a| is within 0.1 g of 1 g, so the tilt is trustworthy).
- A second file `raw_data/accel_<time>.csv` holds only the accelerometer rows.
- Reads the battery reply. If the ring is charging it says LIFT IT OFF and waits.
- Searches up to 60 s, 8 connect tries of 60 s each.
- Watchdog: no accelerometer packet for 4 s -> sends the start command again.
- Reconnects up to 3 times after a drop and keeps going until `--duration` seconds of
  data are recorded. Each row has a `session` number.
- Rows are flushed to disk as they arrive, so a crash keeps the data.
- `SET_UNITS_METRICS` is no longer sent (it changes a ring setting and is not needed).
- `--resample` is off by default. Resampling the ~1 Hz data to 50 Hz only interpolates.
- `--plot` also draws `graphs/accel_<time>_overview.png` (g and tilt against time).
- `save_device_address` merges into config.json instead of overwriting the saved API key.
- pandas, matplotlib and requests load only when needed.
- New options: `--address --scan --tries --timeout --reconnects --wait-charger --layout
  --lsb-per-g --beep --quiet`.
- Edge Impulse upload code is unchanged and still only runs with `--ei_upload`.

## Not changed, on purpose

- The firmware file `R02_3.00.06_FasterRawValuesMOD.bin` is for R02 hardware. This ring is
  RT12 hardware. Flashing it could brick the ring. It was not used.

## Limits of this ring

- About 1 sample per second. A byte after A1 04 does not change it (tested 00, 01, 20, 64).
- No gyroscope. The ring has only an accelerometer, so there is no gyro data and no yaw
  (heading). Roll and pitch come from gravity and are only right when the ring is nearly still.
- The ring repeats the exact same reading while it is still (no noise).

## Run

```powershell
cd third_party\edgeimpulse-colmi-r02
python ring.py --duration 60 --plot --beep
```

Ring on the charger near the PC, phone Bluetooth off. Lift it when the script says so.
Keep it within about 20 cm of the PC: a hand around the ring can cut the weak link.
If the link drops, put the ring back on the charger for a moment so it advertises,
then lift it again when asked.

## First real run (2026-11-25 14:45)

`raw_data/accel_20261125_144543.csv`: 65 samples, 61 s streamed, one reconnect,
median gap 990 ms, 32 different readings while the ring was turned, |a| 0.94 to 1.13 g.
