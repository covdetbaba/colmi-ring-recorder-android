# Modal Ring user guide (version 1.9.4)

Modal Ring is an application that records the accelerometer of the COLMI Ring 2 on an Android phone
and saves the data as comma-separated values (CSV) files. With the stock ring firmware, the
application obtains about 1 sample per second. With the patched ring firmware 1.00.99 or a later
patched image built on it (version 1.01.NN with an odd NN, for example 1.01.15, see
[FIRMWARE.md](FIRMWARE.md)), the sampling rate is selected in Settings from 12.5, 25, 50 or 100 Hz.

## Installation

- The application requires Android 10 or newer with Bluetooth Low Energy (BLE). It was tested on
  a Samsung Galaxy A26 (Android 16).
- Build the Android application package (APK) as described in [DEVELOPMENT.md](DEVELOPMENT.md) and
  copy it to the phone, or install it over a Universal Serial Bus (USB) connection with
  `adb install -r app-release.apk`. Opening the file on the phone requires a one-time grant of the
  "Install unknown apps" permission to the file manager.
- Grant the permissions that the application requests. On Android 12 and newer, these are
  **Nearby devices** and, from Android 13, **notifications**. On Android 10 and 11, the application
  requests the location permission instead, which BLE scanning requires on these versions.

## Recording procedure

1. Close the QRing application, which competes for the ring, and open Modal Ring.
2. The application lists the rings that are paired with the phone and **connects to them automatically**.
   The ring's card shows a circle in the colour of the ring's state with the battery level in its
   centre, a state label, the signal strength and the firmware version. The line under the title
   reads **Ready: press Record**.
   For a ring that is not paired, place the ring on its charger near the phone and press **Scan**,
   then **Connect**.
3. **Settings** opens with the round sliders button at the top right, or with a tap on any of the
   chips under the Record button (`100 Hz`, `until Stop`, `Ring_logs`). It contains the sampling
   rate, the duration and the options described below.
4. Put on the ring. Tap the large **red dot** at any time. The stream starts immediately.
5. During a recording, the button shows a **red square**. Below it, the screen shows the recording
   time and the live signal: x, y and z over the last 5 s, the sample count, the measured rate, the
   missed samples and |a| (the magnitude of the acceleration). The recording stops automatically
   after the set duration, or when the square is tapped. The files are then saved and the ring
   **stays connected**, so the next recording also starts immediately. **Share last recording**
   sends the files to any destination that the phone offers.
6. **Disconnect** releases the ring, for example for use with QRing or at the end of the day.

| Circle | Label | Meaning |
|---|---|---|
| mint, glowing | READY | Connected and off the charger. Tap Record. |
| amber | ON CHARGER | A charging ring does not stream. Lift it off the charger. |
| blue, rotating | CONNECTING / SAVING | Wait a moment. |
| red, dashed | NOT REACHABLE | Touch the ring to its charger for a moment. The application then reconnects. |
| red, pulsing | RECORDING | Data are being received. |
| grey | PAIRED / FOUND | Listed but not connected. Press Connect. |

Record never waits for the ring to be lifted off its charger. If the ring is on its charger, the
recording does not start, and the application displays "Lift it off, then press Record". The Record
button remains dimmed, and its label reads "Lift the ring off its charger" until the ring is lifted
off.

The **Activity** card at the bottom of the screen shows the most recent lines of the log. **Show
all** expands the card to the whole log held on screen. When this log exceeds 60 000 characters, the
oldest part is discarded and the most recent 50 000 characters are kept. The log of each recording,
from Record to Stop, is saved in log.txt.

While a ring is connected, the application displays the notification "Modal Ring: ring connected" and
maintains the link when the screen is off. Between recordings, it requests the battery level from the
ring every 5 s, or every 2 s while the ring is on its charger. These requests keep the link in use at
almost no cost. The held link uses the balanced connection priority of Android, not the low-power
priority. Recording continues with the screen off, and the notification "Modal Ring is recording" is
displayed. Several rings can record simultaneously. For this purpose, select all rings before
pressing Connect. This mode was tested with one ring only.

<img src="images/screen_main.png" width="260" alt="Ready to record"> <img src="images/screen_recording.png" width="260" alt="Recording with the live signal"> <img src="images/screen_settings.png" width="260" alt="Settings">

## Settings

Each change is saved as soon as it is made. Switches and choices are saved immediately, and numbers
are saved when the user leaves the screen. Back, the back arrow and Done therefore all retain the
change. A number outside its permitted range keeps its previous value, and the application reports
this. The chips under the Record button show the configuration of the next recording, including the
files that it writes (`files: accel` when optical and packets are off).

| Setting | Meaning |
|---|---|
| Sampling rate | 12.5, 25, 50 or 100 Hz (default 100). The rate is sent to the ring with Record. It requires ring firmware 1.00.99 or a later patched image built on it (version 1.01.NN with an odd NN, for example 1.01.13 or 1.01.15). With older patched firmware, 1.00.95 and 1.00.97 always stream at 100 Hz, and 1.00.93 streams at 25 Hz. With stock firmware, the rate is about 1 Hz regardless of the selection. The rate measured from the data is reported in the info.txt file of each recording. |
| Duration (s) | Duration of the recorded data in seconds, excluding dropouts. A value of 0 records until Stop. If the ring never reconnects, the application stops the recording 5 minutes after the set duration. |
| Save to | A folder inside Documents (the field shows the prefix `Documents/`). The default is `Ring_logs`. |
| Files | The file accel.csv is always written. The files optical.csv (raw photoplethysmography (PPG) and peripheral oxygen saturation (SpO2) values) and packets.csv (every packet in hexadecimal form) are off by default and can be switched on. |
| Beep and vibrate | Audible and vibration alerts for the prompts "lift it off the charger" and "touch it to its charger". |
| Pause heart-rate log while recording | Enabled by default. The ring's own heart-rate measurements (the QRing heart-rate log, every 30 min on the test ring) occupy the ring's processor and sensor bus and cause missed samples at 100 Hz. The application switches the log off at Record and back on at Stop with the same interval. After the application has been killed, it switches the log back on at the next connection. |
| Restart stream after (s) | If no data arrive for this time, the application sends the start command again (2 to 60, default 4). |
| Charger alert after (s) | If the ring is unreachable for this time, the application asks the user to touch it to its charger (5 to 600, default 20). With patched firmware that advertises again after a lost link (version 1.01.NN with an odd NN), the application waits at least 90 s. |
| Decoding (accelerometer packing) | Auto, int16 (RT12) or 12-bit (R02). Auto selects int16 when the firmware or hardware string of the ring contains RT12, and 12-bit otherwise. |
| Counts per g | An empty field means 8192 (RT12) or 512 (R02). Change this value only after a calibration. |

**Choice of sampling rate.** The low-pass filter of the accelerometer chip passes motion up to one
quarter of the sampling rate. A rate of 100 Hz therefore retains motion up to 25 Hz, 50 Hz up to
12.5 Hz, 25 Hz up to about 6 Hz, and 12.5 Hz up to about 3 Hz. For walking and vibration
measurements, use 100 Hz.

## Output files

The files are written to the folder `Documents/<save folder>/<date_time>/<ring>_<last 4 of address>/`:

| File | Content |
|---|---|
| accel.csv | `time_iso, unix_ms, t_s, x_g, y_g, z_g, mag_g, roll_deg, pitch_deg, still, x_counts, y_counts, z_counts, link, seq, slot, rx_t_s` |
| optical.csv | Raw PPG and SpO2 values as sent by the ring (stock firmware only) |
| packets.csv | Every notification from the ring in hexadecimal form, with its time and link number |
| info.txt | Ring, firmware, packing, summary, measured rate of each segment and notes on the columns |
| log.txt | The session log (one per session folder) |

- `x_g, y_g, z_g`: acceleration in g along the axes of the accelerometer chip. `mag_g` = |a|.
- `roll_deg, pitch_deg`: tilt derived from gravity. These angles are correct only when `still` = 1,
  that is, when |a| is within 0.1 g of 1 g. The ring has no gyroscope, so yaw (heading) is not
  available.
- `t_s`: sample time measured from Record. With patched firmware, the samples are evenly spaced
  within each segment. At Stop, the application fits the rate of each segment to the packet arrival
  times. A segment that spans less than 4 s, has fewer than 10 distinct arrival times, or yields a
  fitted rate more than 3 % from the nominal rate is spaced at the nominal rate instead. The file
  info.txt marks such a segment as nominal. With stock firmware, this column contains the arrival time.
- `seq`: sample number. It jumps where samples were missed and where the application left samples
  out (for example, the packets that the ring marks after a change of the chip configuration and the
  3 settling samples after them). `slot`: position in the ring's buffer (-1 on stock firmware).
  `link`: the connection through which the row was received (2, 3 and so on after reconnections).
  `rx_t_s`: arrival time of the packet.
- All times refer to the phone's clock.
- If the application is killed during a recording, the data are retained and copied out the next
  time the application opens. The name of such a folder ends in `_recovered`.

## Lossless acquisition at 100 Hz (ring firmware 1.01.13 / 1.01.15, application 1.9.1)

A test of 4 min at 100 Hz was run with the ring in motion. It yielded 23977 samples with 0 missed, in
one unbroken segment at 99.79 Hz (the chip's own clock measured against the phone's clock). No gap
exceeded 11 ms. Approximately the first 1.3 s after Record are excluded because the chip still runs
with the ring's own configuration. Keep the phone near the ring. If the link is blocked for more than
2.5 s, data are lost and the recording shows a new segment. The case in which the phone searches for
another Bluetooth device (for example, a watch out of range) is handled. Prolonged link blockages are
not handled.

Firmware 1.01.15 (Stage H, 2026-11-27) also prevents the ring from requesting a slow link about 15 s
into a recording. It also allows the ring to clear its backlog after a Bluetooth pause, at up to
approximately 135 samples/s, instead of falling behind permanently. Application version 1.9.1 records
for every sample the arrival time of its own packet (`rx_t_s`). The re-timing at Stop fits the evenly
spaced sample times (`t_s`) to these arrival times. A pause in the packet arrivals longer than 1.3 s
starts a new segment when the samples after it lie more than 0.25 s later on the fitted timeline than
the samples before it. Such a pause also starts a new segment when a timeline can be fitted neither
before nor after it, or when fewer than 500 consecutive samples follow it. A jump in the sample
numbers always starts a new segment. By default, only accel.csv is written. The files optical.csv and
packets.csv can be switched on in Settings for verification.

## Characteristics of the patched firmware stream

Each rate was tested on the ring for 30 s, with 0 samples missed at every rate:

| Setting | Measured |
|---|---|
| 12.5 Hz | 12.505 Hz |
| 25 Hz | 24.992 Hz |
| 50 Hz | 49.987 Hz |
| 100 Hz | 99.907 Hz |

<img src="images/example_rates.png" width="720" alt="Two seconds of data at each rate">

- The first few ticks after Record are excluded because the chip still runs with the ring's own
  configuration.
- While the ring moves, the Stage B, B2 and B3 images (1.00.95, 1.00.97 and 1.00.99) occasionally
  change the chip configuration. The ring marks the affected packets. The application discards them
  together with 3 settling samples and starts a new segment. At 100 Hz with motion, this amounts to
  about 5 % of the samples. Stages C2, D and E (1.01.03, 1.01.05, 1.01.07 and 1.01.09) still make such
  changes. Stages C, F, G and H (1.01.01, 1.01.11, 1.01.13 and 1.01.15) make none while streaming, so
  only the first ticks after Record can be left out. The file info.txt lists each segment and its rate.
- The measurement range is +-4 g per axis. Violent shaking can therefore clip the signal.
- No PPG or SpO2 values are available while the patched firmware streams.
- The x, y and z values refer to the chip's own axes. Application versions 1.2 and older wrote them
  rotated (old x = chip z, old y = chip x, old z = chip y).

Earlier example plots show [a 100 Hz segment with zoom and spectrum](images/example_100Hz.png),
[data at 25 Hz (Stage A2)](images/example_25Hz.png) and
[stock-firmware data at 1 Hz](images/example_overview.png).

## Automatic behaviour of the application

- When it opens, the application connects to a paired ring directly by its address, without the need
  for advertising. It keeps the ring connected between recordings, so the ring never becomes silent
  and Record starts immediately.
- Recording starts only when Record is pressed, never because the ring was lifted off its charger.
- If the ring is placed on its charger during a recording, the application asks the user to lift it
  off and then continues.
- The application sends the start command again if no data arrive for the time set in **Restart stream
  after** (default 4 s).
- The application reconnects automatically if the link drops, both during a recording (to the same
  files) and while waiting.
- If the ring cannot be reached for the time set in **Charger alert after** (default 20 s, and at
  least 90 s with patched firmware 1.01.NN with an odd NN), the application beeps and vibrates if
  **Beep and vibrate** is on. During a recording, the status line then reads "Touch COLMI Ring 2 to
  its charger". Between recordings, it reads "Not reachable: touch the ring to its charger". During a
  recording, this alert is repeated every minute. Touch the ring to its charger as the alert
  requests. The application then reconnects and continues. The cause lies in the ring. With the stock
  firmware, the recovery images (stock code) and the patched images up to 1.00.99, a ring that loses
  its link between Record and Stop stops advertising until it touches its charger. Keeping the ring
  connected prevents this. The patched images from Stage C onward (version 1.01.NN with an odd NN)
  advertise again after every lost link. With the phone nearby, the link rarely drops.

## Limitations of the ring (not of the application)

- The stock firmware provides about 1 accelerometer sample per second. The patched firmware removes
  this limitation.
- The ring has no gyroscope and no magnetometer, so yaw is not available. Roll and pitch are derived
  from gravity and are valid for still rows only.
- The scale is 8192 counts per g (+-4 g), checked against gravity (|a| = 1.006 g at rest). A
  6-position calibration would give the scale and offset of each axis.

## Phone tests (2026-11-25 and 2026-11-26, Galaxy A26, Android 16)

- Held link (application 1.6, firmware 1.00.99, 100 Hz): the application connected to the ring in
  0.25 s when it opened and held the link for 27 minutes (21 on the charger, 6 worn), with one
  connection in total and no link loss. Record on the charger was refused with the message "Lift it
  off, then press Record", and lifting the ring started nothing. Recording 1 (worn) yielded 1994
  samples in 20 s, with 0 missed and no new connection. After 5 minutes of idle time, the ring was still connected.
  Recording 2 yielded 2031 samples in 20 s in one segment at 99.735 Hz, with 0 missed, no gap over
  11 ms and no new connection. The first sample arrives about 1.4 s after Record, because the first
  ticks still carry the ring's own chip configuration and are excluded.
- Stock firmware: a recording of 60 s contained 61 samples, with a median gap of 986 ms, no drops and
  46 different readings while the ring was moving.
- Screen off and forced Doze mode: the recording contained 20 samples in every 20 s, with no data
  loss.
- Bluetooth switched off for 10 s during a recording: the application detected the link loss
  immediately and issued the "touch to charger" alert. It reconnected 2 s after the ring touched the
  charger, kept the same files (links 1 and 2), stopped at exactly 120 s of data and saved the
  recording.
- Patched firmware: the results are given in the rate table above and in [FIRMWARE.md](FIRMWARE.md).
