# Modal Ring user guide (version 1.9.1)

Modal Ring records the COLMI Ring 2's accelerometer on an Android phone and saves CSV files.
With stock ring firmware it gets about 1 sample per second. With the patched ring firmware 1.00.99
([FIRMWARE.md](FIRMWARE.md)) you choose 12.5, 25, 50 or 100 Hz in Settings.

## Install

- Android 10 or newer with Bluetooth LE. Tested on a Samsung Galaxy A26 (Android 16).
- Build the APK ([DEVELOPMENT.md](DEVELOPMENT.md)) and copy it to the phone, or install it over USB
  with `adb install -r app-release.apk`. Opening the file on the phone needs "Install unknown apps"
  for the file manager once.
- Allow **Nearby devices** and **notifications** when the app asks.

## Record

1. Close the QRing app (it competes for the ring) and open Modal Ring.
2. The app lists the ring paired with the phone and **connects it by itself**. The ring's card shows
   a circle in the ring's state colour with the battery in the middle, a state label, the signal and
   the firmware. The line under the title says **Ready: press Record**.
   A ring that is not paired: put it on its charger near the phone, press **Scan**, then **Connect**.
3. **Settings**: the round sliders button at the top right, or tap any of the chips under the Record
   button (`100 Hz`, `until Stop`, `Ring_logs`): sampling rate, duration and the options below.
4. Wear the ring. Tap the big **red dot** whenever you want: the stream starts at once.
5. While recording, the button shows a **red square**, with the time and the live signal (x, y, z
   over the last 5 s, the sample count, the measured rate, missed samples and |a|) below it.
   Recording stops by itself after the set duration, or tap the square. The files are saved and the
   ring **stays connected**, so the next recording starts at once too. **Share last recording**
   sends the files anywhere.
6. **Disconnect** lets the ring go (for QRing, or at the end of the day).

| Circle | Label | Meaning |
|---|---|---|
| mint, glowing | READY | connected and off the charger: tap Record |
| amber | ON CHARGER | a charging ring will not stream: lift it off |
| blue, turning | CONNECTING / SAVING | wait a moment |
| red, dashed | NOT REACHABLE | touch the ring to its charger for a moment; the app reconnects |
| red, breathing | RECORDING | data are coming in |
| grey | PAIRED / FOUND | listed but not connected: press Connect |

Record never waits for you to lift the ring. If the ring is on its charger, Record does not start
and says "Lift it off, then press Record". The Record button stays dim and its label says
"Lift the ring off its charger" until you do.

The **Activity** card at the bottom shows the last lines of the log; **Show all** opens the whole
log for this session.

While connected, the app shows the notification "Modal Ring: ring connected" and keeps the link
with the screen off. Between recordings it asks the ring for its battery every 5 s at the
power-saving link speed; that keeps the link in use and costs almost nothing. Recording goes on with
the screen off (notification "Modal Ring is recording"). Several rings can record together: tick
them all before Connect (tested with one ring only).

<img src="images/screen_main.png" width="260" alt="Ready to record"> <img src="images/screen_recording.png" width="260" alt="Recording with the live signal"> <img src="images/screen_settings.png" width="260" alt="Settings">

## Settings

Every change is saved the moment you make it (switches and choices at once, numbers when you
leave the screen), so Back, the back arrow and Done all keep it. A number out of range keeps its
old value and the app says so. The chips under the Record button show what the next recording
uses, including which files it writes (`files: accel` when optical and packets are off).

| Setting | Meaning |
|---|---|
| Sampling rate | 12.5, 25, 50 or 100 Hz (default 100). Sent to the ring with Record. Needs ring firmware 1.00.99. Older patched firmware: 1.00.95/1.00.97 always 100 Hz, 1.00.93 25 Hz. Stock firmware: about 1 Hz whatever you choose. The rate measured from the data is in each recording's info.txt. |
| Duration (s) | Seconds of data, not counting dropouts. 0 records until Stop. If the ring never comes back, the app gives up 5 minutes after the set length. |
| Save folder | Inside Documents. Default `Ring_logs`. |
| Files | accel.csv always; optical.csv (raw PPG and SpO2) and packets.csv (every packet as hex) can be switched off. |
| Beep and vibrate | Alerts for "lift it off the charger" and "touch it to its charger". |
| Pause heart-rate log while recording | On by default. The ring's own heart-rate measurements (QRing's heart-rate log, every 30 min on the test ring) use the ring's processor and sensor bus and cost samples at 100 Hz. The app switches the log off at Record and back on at Stop, with the same interval; also after an app kill, at the next connect. |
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
- `t_s`: sample time from Record. With patched firmware the samples are evenly spaced inside each
  segment at that segment's measured rate (fitted to the packet arrival times at Stop). With stock
  firmware it is the arrival time.
- `seq`: sample number; it jumps where samples were missed. `slot`: position in the ring's buffer
  (-1 on stock firmware). `link`: which connection the row came through (2, 3, ... after reconnects).
  `rx_t_s`: when the packet arrived.
- Times use the phone's clock.
- If the app is killed mid-recording, the data are kept and copied out the next time it opens
  (the folder name ends `_recovered`).

## Lossless 100 Hz (ring firmware 1.01.13 / 1.01.15, app 1.9.1)

Tested 4 min at 100 Hz with the ring moving: 23977 samples, 0 missed, one unbroken segment at
99.79 Hz (the chip's own clock against the phone's), no gap over 11 ms. The first ~1.3 s after
Record are left out (the chip still has the ring's own setup). Keep the phone near the ring: if the
link is blocked for more than 2.5 s, data are lost and the recording shows a new segment. Your
phone searching for another Bluetooth device (a watch out of range) is handled; very long blocks are not.

Firmware 1.01.15 (Stage H, 2026-11-27) also stops the ring from asking for a slow link about 15 s into
a recording, and lets it catch up after a Bluetooth pause (up to ~135 samples/s) instead of falling
behind for good. App 1.9.1 times every sample by the arrival of its own packet and treats such a pause
as a gap only if samples were really lost. By default only accel.csv is written; optical.csv and
packets.csv can be switched on in Settings for checks.

## What the patched firmware stream looks like

Tested on the ring, 30 s each, 0 samples missed at every rate:

| Setting | Measured |
|---|---|
| 12.5 Hz | 12.505 Hz |
| 25 Hz | 24.992 Hz |
| 50 Hz | 49.987 Hz |
| 100 Hz | 99.907 Hz |

<img src="images/example_rates.png" width="720" alt="Two seconds of data at each rate">

- The first few ticks after Record are left out: the chip still has the ring's own setup.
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

- Connects to a paired ring directly by address (no advertising needed) when it opens, and keeps it
  connected between recordings, so the ring never goes silent and Record starts at once.
- Starts recording only when you press Record, never because the ring was lifted off its charger.
- If you put the ring on its charger during a recording, it asks you to lift it off and goes on.
- Sends the start command again if no data come for 4 s.
- Reconnects by itself if the link drops, while recording (same files) or while waiting.
- If the ring cannot be reached for 20 s it beeps and says "Touch COLMI Ring 2 to its charger"
  (while recording, repeated every minute). Do that: the app reconnects and goes on. The ring causes
  this: after a lost link it stops advertising until it touches its charger. Keeping the ring
  connected is what prevents it; with the phone nearby the link rarely drops.

## Limits (the ring, not the app)

- Stock firmware: about 1 accelerometer sample per second. The patched firmware lifts this.
- No gyroscope and no magnetometer, so no yaw. Roll and pitch come from gravity (still rows only).
- 8192 counts per g (+-4 g), checked against gravity (|a| = 1.006 g at rest). A 6-position
  calibration would give the scale and offset per axis.

## Phone tests (2026-11-25 and 26, Galaxy A26, Android 16)

- Held link (1.6, firmware 1.00.99, 100 Hz): the app connected the ring in 0.25 s when it opened and
  held it for 27 minutes (21 on the charger, 6 worn) with one connection in all and no drop. Record
  on the charger was refused with "Lift it off, then press Record"; lifting it started nothing.
  Record 1 (worn): 1994 samples in 20 s, 0 missed, no new connection. Then 5 minutes idle, still
  connected. Record 2: 2031 samples in 20 s, one segment at 99.735 Hz, 0 missed, no gap over 11 ms,
  no new connection. The first sample comes about 1.4 s after Record (the first ticks still carry
  the ring's own chip setup and are left out).
- Stock firmware: 60 s, 61 samples, median gap 986 ms, no drops, 46 different readings while moving.
- Screen off and forced Doze: 20 samples in every 20 s, no loss.
- Bluetooth switched off for 10 s mid-recording: the drop was seen at once, the "touch to charger"
  alert came, the app reconnected 2 s after the charger touch, kept the same files (link 1 and 2),
  stopped at exactly 120 s of data and saved.
- Patched firmware: see the rate table above and [FIRMWARE.md](FIRMWARE.md).
