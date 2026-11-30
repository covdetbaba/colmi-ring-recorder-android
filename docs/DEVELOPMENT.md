# Development notes

How the app is built, how the code is laid out, how it is tested, and what changed in each version.
The app is plain Kotlin with no third-party libraries beyond the Kotlin standard library and the JetBrains annotations
it brings in (JUnit for the JVM tests only).

## Toolchain

| Part | Version |
|---|---|
| JDK | 17 (Temurin 17.0.x was used) |
| Android Gradle Plugin | 8.5.2 |
| Kotlin | 1.9.24 |
| Gradle | 8.9 (wrapper in the repo) |
| compileSdk / targetSdk / minSdk | 34 / 34 / 29 (Android 10) |
| Package | `colmi.recorder` |

Set the SDK path in `local.properties` (`sdk.dir=...`; Android Studio writes it) or `ANDROID_HOME`.

```powershell
.\gradlew testDebugUnitTest        # 57 JVM tests
.\gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk (has the USB test hook)
.\gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk
```

**Windows PATH quirk.** If the Windows PATH holds a stray double quote (for example
`C:\Program Files\dotnet"`), Gradle's forked test JVM fails. Strip it in the build shell
only: `$env:Path = ($env:Path -replace '"','')`, then run Gradle.

### Signing

The release key is not in the repository. Copy `keystore.properties.example` to
`keystore.properties` and point it at your key (both are git-ignored, as is `keystore/`). With a key,
debug and release builds use the same key, so either installs over the other on the phone. Without
one, debug builds use the standard Android debug key and release builds come out unsigned.
An APK signed with a different key cannot install over the one on the phone: uninstall first
(recordings already exported to Documents stay).

### Continuous integration

`.github/workflows/android.yml` runs on every push and pull request: JDK 17, the unit tests, a debug
and a release build. The test reports are kept as run artifacts. The APKs are not: the debug build
has the USB test hook and the firmware flasher, and the license does not allow APKs to be passed on.
CI has no release key, so its release APK is unsigned.

## Code map (`app/src/main/java/colmi/recorder/`)

| File | Role |
|---|---|
| `Protocol.kt` | Pure Kotlin, no Android: packet builder and checksum, `BATTERY`, `RAW_ON`/`rawOn(rate)`, `RAW_OFF`, `RATE_CODES`, packing (`Layout.INT16` / `R02`), `parse()` into `Reply` types (`Battery`, `Accel`, `AccelPair`, `Ppg`, `Spo2`, `Refused`, `Other`, `Bad`), tilt (`Motion`), ring name prefixes. |
| `Link.kt` | `RingRef`, `RingTransport` (write, readText, rssi, fastLink, close) and `TransportFactory` interfaces, so sessions can run on a fake ring in tests. UUIDs. |
| `Ble.kt` | `BleRingLink` (one GATT connection; GATT operations serialized; fails fast when Bluetooth is off; `open()` polls a cancel flag; MTU 247; high connection priority after notifications are on; `fastLink(false)` = low-power priority), `BleFactory`, `RingScanner` (scan by name prefix, plus `paired()` for bonded rings). |
| `Hold.kt` | Holding the ring between recordings. `RingKeeper`: one thread per ring that connects, asks for the battery every 5 s (2 s on the charger) at the low-power link speed, reconnects after a drop, alerts when the ring goes silent, and hands its link over at Record (`handOver`) and takes it back at Stop (`start(given)`). `Relay`: a link whose packet/drop handlers can move to a new owner. `HandoverFactory`: gives a recording the held link on its first connect, then connects as usual. |
| `RingSession.kt` | One thread per ring and recording: connect, battery and charger wait (only after a mid-recording charger touch), start command, watchdog, reconnect, packet handling, tick grouping, de-duplication, dropping wake/foreign samples, counters; at Stop gives the open link to `keepLink`. `RingFiles` writes accel/optical/packets.csv live and re-times samples at Stop (`retime`). `Timing` holds all time limits. |
| `Core.kt` | App-wide singleton: `connect()`, `disconnect()`, `notReadyReason()`, `start()` (refuses unless every held ring is ready), duration watch, `stop()` (re-time, info.txt, log.txt, export, keepers hold the rings again), alerts, `recoverLeftovers()`. |
| `RecordingService.kt` | Foreground service (type connectedDevice) while a ring is held or recording; partial wake lock only while recording (`setAwake`); notification text. |
| `Storage.kt` | Export to `Documents/<folder>/...` through MediaStore. |
| `Settings.kt` | `RingSettings` (SharedPreferences `ring_settings`): rate, duration, folder, file toggles, alerts, watchdog, charger alert, packing, counts per g. |
| `SettingsActivity.kt` | The Settings screen: cards with a rate selector, duration presets, switches and fields (built in code, no XML layouts). The About and license card lists the credits and opens the full LICENSE and notices. |
| `Notices.kt` | Pure Kotlin, from Triple Recorder: LICENSE and THIRD_PARTY_NOTICES.md (copies in `res/raw/license.txt` and `res/raw/third_party_notices.md`) as text for the phone screen (`unwrap`, `plain`). |
| `MainActivity.kt` | Main screen: a `RingCard` per ring, one Record/Stop button with the timer, settings chips, the live signal card while recording, Scan, Connect/Disconnect, Share last recording, the Activity log. Connects the paired rings when it opens. Debug-only USB test hook. |
| `Ui.kt` | The look: `Pal` (dark palette, one colour per ring state, chart colours), `Kit` (cards, pills, chips, inputs), `Segmented` (a row of choices). |
| `Views.kt` | Views drawn in code: `RingView` (the state circle with the battery), `RecordButton` (dot / square / spinner), `WaveView` (live x/y/z, 5 s, eased auto-scale), `IconView` (settings and back icons), `RingCard`. |
| `Ota.kt` | `OtaFlasher`: firmware update over BLE, debug builds only ([PROTOCOL.md](PROTOCOL.md#firmware-update-ota)). |

## How a recording works

1. **Connect (held link).** When the app opens, bonded rings are listed without a scan and a
   `RingKeeper` per ring connects by address and holds the link until Disconnect. Connect attempts
   alternate between a direct connect (25 s) and an auto-connect that waits for the ring to
   advertise (60 s), with a growing pause after a failure. Direct connects to several rings run one
   at a time (Android fails parallel direct connects with status 133). While held, the keeper asks
   for the battery every 5 s (2 s while charging) at the low-power connection interval: the reply's
   charging flag decides between `ready` and `on charger`. A drop is reconnected at once; 20 s
   unreachable gives the "touch it to its charger" alert. Why hold it: after a lost link the ring
   stops advertising until it touches its charger, so a ring that stays connected never goes silent.
2. **Record.** `Core.start` refuses (and says why) unless every held ring is `ready`: on the charger,
   connecting or unreachable means no recording. It never waits for a lift. Each keeper hands its
   open link to a new `RingSession` through `HandoverFactory`, so the stream starts without a
   reconnect. The session asks for the fast connection interval.
3. **Start command.** `A1 04 <rate code>`. The firmware and hardware strings pick the packing and
   whether the rate code is obeyed (`_1.00.99_`). If the ring is put on its charger during a
   recording, it refuses the stream; the session shows "ON CHARGER: lift it off", alerts once,
   polls every 2 s and goes on when lifted.
4. **Watchdog.** No data for 4 s: send the start command again.
5. **Packets.** Every packet goes to packets.csv. Accelerometer packets from patched firmware carry
   two samples and their buffer slot. Packets that arrive within 80 ms of each other form one
   firmware tick. Samples are placed by slot; repeats are dropped; gaps count as missed (`seq` jumps).
6. **Left-out samples.**
   - Stage A firmware (`A1 13/14`): a tick of 8 or more samples after 0.3 s without new samples, or
     right after such a tick, is a wake-mode burst (+-2 g, 200 Hz) and is left out.
   - Stage B firmware (`A1 16/17`): the ring marks ticks where its own firmware changed the chip
     setup (`A1 17`). They are left out, plus 3 settling samples after each.
   Left-out samples stay in packets.csv only and are counted in info.txt.
7. **Link loss.** Reconnect with the same files; the `link` column counts connections. If the ring
   cannot be reached for 20 s, alert "touch it to its charger" (every 60 s).
8. **Duration.** Counted as seconds of data, so dropouts do not shorten a recording; the app gives
   up 300 s after the set length if a ring never comes back.
9. **Stop.** `A1 02`, the open link goes back to the keeper (low-power interval, battery polls
   again; a ring whose link was down is reconnected), close files, then `RingFiles.retime`: split the samples into segments at
   arrival pauses over 1.3 s and at `seq` jumps; per segment fit the line
   `arrival = a + seq / rate` to the lower edge of the arrival times (Bluetooth only ever delays a
   packet), keep the rate if it lies within 0.8-1.28 x nominal, and give the samples evenly spaced
   `t_s` values. Segments shorter than 4 s use the nominal rate. Then info.txt, log.txt, export to
   Documents and the share list.
10. **Crash safety.** Files are written as data arrive in the app's private `files/active/`. An
    interrupted session is exported with `_recovered` the next time the app opens.

## Tests

57 JVM tests in `app/src/test/java/colmi/recorder/`, run with `.\gradlew testDebugUnitTest`.

- `ProtocolTest` (15): checksums, start packets with rate codes, battery, refused, bad checksum,
  RT12 readings against gravity, R02 12-bit decode with the sign fixed, PPG/SpO2, Stage A/A2/B pair
  packets, packing from the firmware string, ring names.
- `SessionTest` (20), on `FakeRing` (a simulated ring with charger, drops, lost start commands,
  failed or hanging connects, an unreachable period, stock/Stage A/A2/B/B3 streams, wake bursts,
  foreign ticks and firmware strings): records and stops cleanly, waits off the charger, asks again
  when put back, reconnects after a drop, watchdog restart, connect retries and alternation, Stop
  during a hanging connect, seconds of data across a dropout, silent-ring alert and resume, file
  toggles and scale override, de-duplication and missed counts, wake bursts left out, 100 Hz with
  foreign ticks, B3 at the requested 25 Hz, older Stage B firmware staying at 100 Hz, re-timing
  accuracy, Stop while waiting on the charger, the live-chart buffer keeps the newest samples in order.
- `HoldTest` (8): the keeper holds the link and polls the battery without starting the stream, at
  the low-power interval; on the charger Record has a reason and lifting starts nothing; Record uses
  the held link and gets it back at Stop, twice, with one connection in all; a drop during a
  recording still ends with the ring held; the keeper reconnects after a drop; a silent ring gives
  one charger alert and comes back; a handover while still connecting lets the recording connect; Record
  right after the ring is put on its charger is refused (the keeper asks the ring at once).
- `OtaTest` (3): CRC-16/MODBUS test vector and frame layout.
- `RetimeTest` (5) and `RetimePauseTest` (2): the streaming re-timing (`Retime.kt`).
- `NoticesTest` (4): the `res/raw` copies equal the root LICENSE and THIRD_PARTY_NOTICES.md (line endings
  ignored), the license reads as the About card shows it (copyright line, the credited authors, list items on
  their own lines), and small `unwrap` and `plain` examples.

## Testing on a phone (debug build, USB)

The debug build has an intent hook (logcat tag `RING`):

```powershell
adb shell am start -n colmi.recorder/.MainActivity --es cmd scan --es seconds 12
adb shell am start -n colmi.recorder/.MainActivity --es cmd connect
adb shell am start -n colmi.recorder/.MainActivity --es cmd record --es duration 30 --es rate 50
adb shell am start -n colmi.recorder/.MainActivity --es cmd stop
adb shell am start -n colmi.recorder/.MainActivity --es cmd disconnect
```

The app also connects the paired ring by itself when it opens. `check` and `start` are kept as
old names for `connect` and `record`.

`duration` and `rate` apply to that run only; they are not saved. `cmd ota` flashes firmware
(see [FIRMWARE.md](FIRMWARE.md)); it needs `disconnect` first, so the held link does not share the
ring with the update. Release builds ignore all of this.

Scripts in `tools/` (Python 3, standard library; they find adb through `ADB`, `local.properties`,
`ANDROID_HOME` or PATH):

| Script | What it does |
|---|---|
| `phone_run.py [secs] [--rate=HZ] [--repeat=N] [--gap=S] [--lift-wait=S] [--no-install]` | Installs the debug APK, grants permissions, closes QRing, opens the app (it connects the ring), waits until the ring is off its charger, presses Record for N s of data, pulls the session to `phone_runs/` and prints a summary with the segment rates from info.txt and the number of new Bluetooth connections (0 = Record used the held link). `--repeat` records again on the same link after S s; `--lift-wait` = how long to wait for the lift (default 600 s; the phone may be unplugged meanwhile). |
| `phone_stress.py [secs]` | Like phone_run, plus screen off, forced Doze and a 10 s Bluetooth cut, then checks the files. |
| `ota_run.py <image.bin>` | Lets the app connect and read the battery, disconnects, flashes a firmware image from the phone and connects again to read the firmware string after the reboot. |
| `plot_rates.py <out.png> <session folders...>` | One figure with 2 s of each recording (needs matplotlib). |

## Version history

All dates 2026-11-25 unless noted; 1.6 to 1.9 are 2026-11-26.

| Version | Changes |
|---|---|
| 1.0 | First app: Scan (bonded rings listed without a scan, connect by address), Check, Start/Stop, accel/optical/packets.csv written live, foreground service, reconnect, export to Documents, crash recovery, share. 18 tests. |
| 1.1 | Screen-off and Doze verified. Fixed after a Bluetooth-cut test: fail fast when Bluetooth is off, connects alternate direct/auto, Stop interrupts a connect. Duration = seconds of data. "Touch to charger" alert for the silent ring. 22 tests. |
| 1.2 | Settings screen in the style of TSS-3 Recorder; main screen shows a summary line. 23 tests. |
| 1.3 | Patched firmware Stage A/A2 (25 Hz): pair packets, slot de-duplication, missed count, chip axes, columns seq/slot/rx_t_s, re-timing at Stop, wake-burst removal. 31 tests. |
| 1.4 | Stage B (100 Hz): `A1 16/17`, settling samples, high connection priority. 34 tests. |
| 1.5 | Sampling rate in Settings (12.5/25/50/100 Hz) for firmware 1.00.99; info.txt wording per firmware; 12.5 Hz written correctly. 37 tests. |
| 1.6 | The ring stays connected between recordings (`RingKeeper`, Connect/Disconnect; the app connects the paired ring when it opens), so it never goes silent. Record starts the stream at once on the held link and never waits for a lift off the charger: on the charger it says why and does nothing. Stop gives the link back. Check rings removed (the ring line shows firmware, battery, charger and signal). Wake lock only while recording. 45 tests. |
| 1.7 | New look, unlike TSS-3 Recorder: dark theme, a card per ring with a state-coloured circle (mint ready, amber on charger, blue connecting, red recording or unreachable), one big Record/Stop button with a timer, settings as chips, a live x/y/z chart with sample count, rate, missed and \|a\| while recording, an Activity card that folds the log, a card-style Settings screen with a rate selector and duration presets, a new app icon. Views drawn in code (`Ui.kt`, `Views.kt`), still no libraries. 46 tests. |
| 1.8 | Named Modal Ring. Settings save as you change them (before, leaving without Save lost the changes, so optical/packets files were still written). The main screen shows which files the next recording writes. Stop sends `A1 05` after `A1 02`, so the ring advertises again after a later lost link. The held link runs at the balanced interval (low power made the first bursts late), and a fitted segment rate is kept only within 3 % of nominal (short recordings had shown 108-127 Hz). Firmware 1.01.01/1.01.03 known; the charger alert waits 90 s with firmware that re-advertises. Ring firmware Stage C2 (`stage_c.py`). 46 tests. |
| 1.8.1 | Knows ring firmware 1.01.05/07/09 (Stage D, C2 again, E). Ring firmware Stage E (`stage_c.py adv-only --tick100`). |
| 1.9 | Lossless 100 Hz with ring firmware Stage G: the app watches the link speed (Android's connection-update callback) and asks for the fast interval again when the ring slows it, pauses the ring's heart-rate log during recordings and puts it back at Stop (Settings switch, on by default; restored after an app kill too), logs the link interval in the summary. Debug hook `send` (raw command, replies logged). |
| 1.9.1 | (2026-11-27) Knows patched firmware by its version (odd 1.01.NN, so Stage H 1.01.15). Each sample keeps its own packet's arrival time (a catch-up burst from Stage H firmware had taken its first packet's time); streaming re-timing (`Retime.kt`, from Triple Recorder) that splits only at sample-number jumps or a timeline shift after a pause; optical and packet files off by default. |
| 1.9.2 | (2026-11-28) License (attribution-required, ownership-retained) and third-party notices; About and license card in Settings. |
| 1.9.3 | (2026-11-29) Repository made public. Anyone may read, build, run and modify it for research, teaching or learning, and fork it on GitHub. A fork holds only the repository's files and the changes to them, never an APK or a firmware image. No commercial use without written permission, including paid work for others and a company's own commercial research and development. The license names the related work of Wesley Ellis, Edge Impulse, Devan Metz and atc1441 (with halsbox's finding in its issue 24), the separately installed tools (bleak, Capstone, matplotlib, pandas, requests) and the Apache-2.0 code (Kotlin standard library, JetBrains Java Annotations, Gradle wrapper), and every copy keeps these credits. The About card lists the credits one per line and opens the full LICENSE and notices (copies in `res/raw`, checked by `NoticesTest`). CI no longer keeps the debug APK. 57 tests. |
| 1.9.4 | (2026-11-30) LICENSE Section 6, Contributions: contributors keep the copyright in their own work and are credited in CONTRIBUTORS.md once it is accepted (the credit stays if it is changed or removed). They give the owner a permanent, irrevocable license, free of charge, to use, sell and relicense it with Modal Ring, and a patent license for the patents it uses. They may still use what they wrote themselves elsewhere. Modal Ring as a whole stays the owner's, and the owner decides what is accepted. New 3(f) lets anyone change the code to send a contribution. 5(a) and Section 9 no longer count a contributor's credit as a false claim. Later sections renumbered (Ring firmware 7 to No warranty 10). New CONTRIBUTORS.md (also in the app, res/raw/contributors.md, checked by NoticesTest), CONTRIBUTING.md and a pull request template. About card says so. |

## Ideas for later

- Block the ring firmware's own setup changes while streaming (the ~5 % left out at 100 Hz).
- Higher rates (200 Hz) would need more than one notification per tick or larger notifications.
- Check QRing steps and heart rate after a patched-firmware session.
- PPG alongside the 100 Hz accelerometer stream.
- A 6-position calibration per ring (scale and offset per axis).
- Several rings at once (the code supports it; only one ring was tested).
- Sync with the phone's own accelerometer or with TSS-3 sensors.
