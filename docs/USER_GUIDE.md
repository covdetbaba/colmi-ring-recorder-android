# Ring Recorder user guide (version 1.5)

Ring Recorder records the COLMI Ring 2's accelerometer on an Android phone and saves CSV files.
With stock ring firmware it gets about 1 sample per second. With the patched ring firmware 1.00.99
([FIRMWARE.md](FIRMWARE.md)) you choose 12.5, 25, 50 or 100 Hz in Settings.

## Install

- Android 10 or newer with Bluetooth LE. Tested on a Samsung Galaxy A26 (Android 16).
- Build the APK ([DEVELOPMENT.md](DEVELOPMENT.md)) and copy it to the phone, or install it over USB
  with `adb install -r app-release.apk`. Opening the file on the phone needs "Install unknown apps"
  for the file manager once.
- Allow **Nearby devices** and **notifications** when the app asks.

## Record

1. Put the ring on its charger near the phone. Close the QRing app (it competes for the ring).
2. **Scan.** A ring paired with the phone is listed at once ("paired with this phone"). Other rings
   appear when they advertise.
3. **Check rings** (optional): firmware, battery, charging, signal.
4. **Settings** (button under Start/Stop): sampling rate, duration and the other options below.
   The line next to the button shows the current choice, for example
   `100 Hz · until Stop · Documents/Ring_logs`.
5. **Start.** The ring does not stream while it charges, so the phone beeps, vibrates and says
   "Lift COLMI Ring 2 off the charger". Lift it and wear it. Recording starts by itself.
6. It stops by itself after the set duration, or press **Stop**. The files are saved, then
   **Share last recording** sends them anywhere.

Recording goes on with the screen off (notification "Ring Recorder is recording"). Several rings
can record together: tick them all before Start (tested with one ring only).

<img src="images/screen_main.png" width="260" alt="Main screen"> <img src="images/screen_settings.png" width="260" alt="Settings"> <img src="images/screen_rate_choice.png" width="260" alt="Choosing the sampling rate">

## Settings

| Setting | Meaning |
|---|---|
| Sampling rate | 12.5, 25, 50 or 100 Hz (default 100). Sent to the ring with Start. Needs ring firmware 1.00.99. Older patched firmware: 1.00.95/1.00.97 always 100 Hz, 1.00.93 25 Hz. Stock firmware: about 1 Hz whatever you choose. The rate measured from the data is in each recording's info.txt. |
| Duration (s) | Seconds of data, not counting dropouts. 0 records until Stop. If the ring never comes back, the app gives up 5 minutes after the set length. |
| Save folder | Inside Documents. Default `Ring_logs`. |
| Files | accel.csv always; optical.csv (raw PPG and SpO2) and packets.csv (every packet as hex) can be switched off. |
| Beep and vibrate | Alerts for "lift it off the charger" and "touch it to its charger". |
| Restart stream after (s) | No data for this long: send the start command again (2 to 60, default 4). |
| Charger alert after (s) | Ring unreachable this long: ask to touch it to its charger (5 to 600, default 20). |
| Accelerometer packing | Auto (from the firmware string), int16 (RT12) or 12-bit (R02). |
| Counts per g | Empty = 8192 (RT12) or 512 (R02). Change only after a calibration. |

**Which rate?** The chip's filter passes up to a quarter of the rate: 100 Hz keeps motion up to
25 Hz, 50 Hz up to 12.5 Hz, 25 Hz up to about 6 Hz, 12.5 Hz up to about 3 Hz. For walking and
vibration, use 100 Hz.

## What you get

Files go to `Documents/<save folder>/<date_time>/<ring>_<last 4 of address>/`:

| File | Content |
|---|---|
| accel.csv | `time_iso, unix_ms, t_s, x_g, y_g, z_g, mag_g, roll_deg, pitch_deg, still, x_counts, y_counts, z_counts, link, seq, slot, rx_t_s` |
| optical.csv | raw PPG and SpO2 values as the ring sends them (stock firmware only) |
| packets.csv | every notification from the ring as hex, with its time and link number |
| info.txt | ring, firmware, packing, summary, measured rate of each segment, column notes |
| log.txt | the session log (one per session folder) |

- `x_g, y_g, z_g`: acceleration in g along the accelerometer chip's axes. `mag_g` = |a|.
- `roll_deg, pitch_deg`: tilt from gravity, only right when `still` = 1 (|a| within 0.1 g of 1 g).
  The ring has no gyroscope, so there is no yaw (heading).
- `t_s`: sample time from Start. With patched firmware the samples are evenly spaced inside each
  segment at that segment's measured rate (fitted to the packet arrival times at Stop). With stock
  firmware it is the arrival time.
- `seq`: sample number; it jumps where samples were missed. `slot`: position in the ring's buffer
  (-1 on stock firmware). `link`: which connection the row came through (2, 3, ... after reconnects).
  `rx_t_s`: when the packet arrived.
- Times use the phone's clock.
- If the app is killed mid-recording, the data are kept and copied out the next time it opens
  (the folder name ends `_recovered`).

## What the patched firmware stream looks like

Tested on the ring, 30 s each, 0 samples missed at every rate:

| Setting | Measured |
|---|---|
| 12.5 Hz | 12.505 Hz |
| 25 Hz | 24.992 Hz |
| 50 Hz | 49.987 Hz |
| 100 Hz | 99.907 Hz |

<img src="images/example_rates.png" width="720" alt="Two seconds of data at each rate">

- The first few ticks after Start are left out: the chip still has the ring's own setup.
- While the ring moves, its own firmware changes the chip setup now and then. The ring marks those
  packets, and the app drops them plus 3 settling samples and starts a new segment. At 100 Hz with
  motion this is about 5 % of the samples. info.txt lists each segment and its rate.
- +-4 g per axis: very hard shaking can clip.
- No PPG/SpO2 values while streaming on patched firmware.
- x/y/z are the chip's own axes. App 1.2 and older wrote them rotated (old x = chip z,
  old y = chip x, old z = chip y).

Earlier example plots: [100 Hz segment, zoom and spectrum](images/example_100Hz.png),
[25 Hz (Stage A2)](images/example_25Hz.png), [stock 1 Hz](images/example_overview.png).

## What the app does for you

- Connects to a paired ring directly by address (no advertising needed).
- Waits until the ring is off the charger, and asks again if you put it back.
- Sends the start command again if no data come for 4 s.
- Reconnects by itself if the link drops and keeps writing to the same files.
- If the ring cannot be reached for 20 s it beeps and says "Touch COLMI Ring 2 to its charger"
  (repeated every minute). Do that: the app reconnects, asks you to lift it, and goes on. The ring
  causes this: after a lost link it stops advertising until it touches its charger. With the phone
  nearby the link rarely drops.

## Limits (the ring, not the app)

- Stock firmware: about 1 accelerometer sample per second. The patched firmware lifts this.
- No gyroscope and no magnetometer, so no yaw. Roll and pitch come from gravity (still rows only).
- 8192 counts per g (+-4 g), checked against gravity (|a| = 1.006 g at rest). A 6-position
  calibration would give the scale and offset per axis.

## Phone tests (2026-11-25, Galaxy A26, Android 16)

- Stock firmware: 60 s, 61 samples, median gap 986 ms, no drops, 46 different readings while moving.
- Screen off and forced Doze: 20 samples in every 20 s, no loss.
- Bluetooth switched off for 10 s mid-recording: the drop was seen at once, the "touch to charger"
  alert came, the app reconnected 2 s after the charger touch, kept the same files (link 1 and 2),
  stopped at exactly 120 s of data and saved.
- Patched firmware: see the rate table above and [FIRMWARE.md](FIRMWARE.md).
