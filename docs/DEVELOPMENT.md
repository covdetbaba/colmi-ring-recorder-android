# Development notes

This document describes how the application is built, how the source code is organized, how it is tested and
which changes each version introduced. The application is written in plain Kotlin. It uses no third-party libraries
beyond the Kotlin standard library and the JetBrains annotations that the standard library brings in. JUnit is used
for the Java Virtual Machine (JVM) tests only.

## Toolchain

| Component | Version |
|---|---|
| Java Development Kit (JDK) | 17 (Temurin 17.0.x was used) |
| Android Gradle Plugin | 8.5.2 |
| Kotlin | 1.9.24 |
| Gradle | 8.9 (wrapper included in the repository) |
| compileSdk / targetSdk / minSdk | 34 / 34 / 29 (Android 10) |
| Package | `colmi.recorder` |

Set the Android Software Development Kit (SDK) path in `local.properties` (`sdk.dir=...`, written by
Android Studio) or in `ANDROID_HOME`.

```powershell
.\gradlew testDebugUnitTest        # 57 JVM tests
.\gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk (has the USB test hook)
.\gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk (app-release-unsigned.apk without a release key)
```

**Windows PATH issue.** If the Windows PATH variable contains a stray double quote (for example
`C:\Program Files\dotnet"`), the test JVM that Gradle forks fails. Remove the quote in the build shell
only, with `$env:Path = ($env:Path -replace '"','')`, and then run Gradle.

### Signing

The release key is not included in the repository. Copy `keystore.properties.example` to
`keystore.properties` and set it to point to the signing key. Git ignores `keystore.properties`, the key
files (`*.jks`, `*.keystore`) and the folder `keystore/`. The example file is tracked. When a key is
present, debug and release builds use the same key, so either build installs over the other on the phone.
Without a key, debug builds use the standard Android debug key and release builds are produced unsigned. An Android application package (APK) signed with a different key cannot be
installed over the one on the phone. In that case the installed application must be uninstalled first.
Recordings that were already exported to Documents are retained.

### Continuous integration

The workflow `.github/workflows/android.yml` runs on every push and pull request. It uses JDK 17, runs the
unit tests and produces a debug and a release build. The test reports are retained as run artifacts. The
APKs are not retained, because the debug build contains the Universal Serial Bus (USB) test hook and the
firmware flasher, and the license does not permit APKs to be passed on. The continuous integration (CI)
environment has no release key, so its release APK is unsigned.

## Code map (`app/src/main/java/colmi/recorder/`)

| File | Role |
|---|---|
| `Protocol.kt` | Pure Kotlin without Android dependencies: packet builder and checksum, `BATTERY`, `RAW_ON`/`rawOn(rate)`, `RAW_OFF`, `RATE_CODES`, sample packing (`Layout.INT16` / `R02`), `parse()` into `Reply` types (`Battery`, `Accel`, `AccelPair`, `Ppg`, `Spo2`, `Refused`, `Other`, `Bad`), tilt (`Motion`) and ring name prefixes. |
| `Link.kt` | The `RingRef` data class and the `RingTransport` (connected, write, readText, rssi, fastLink, intervalMs, slowEvents, close) and `TransportFactory` interfaces, which allow sessions to run on a simulated ring in tests. The file also defines the universally unique identifiers (UUIDs). |
| `Ble.kt` | `BleRingLink` manages one Generic Attribute Profile (GATT) connection and serializes the GATT operations. It fails immediately when Bluetooth is off. Its `open()` method polls a cancel flag. It requests high connection priority once notifications are enabled. `fastLink(true)` requests the high priority, and `fastLink(false)` requests the balanced priority. While the fast interval is wanted, the link requests the high priority again whenever Android reports a connection interval longer than 15 ms (at most once per second). The recording link does not request a maximum transmission unit (MTU). Only `OtaFlasher` in `Ota.kt` requests an MTU of 247. The file also contains `BleFactory` and `RingScanner` (scan by name prefix, plus `paired()` for bonded rings). |
| `Hold.kt` | Holds the ring between recordings. `RingKeeper` runs one thread per ring. This thread connects, requests the battery level every 5 s (2 s while on the charger) at the balanced connection interval, reconnects after a link loss, raises an alert when the ring becomes silent, hands its link over at Record (`handOver`) and takes it back at Stop (`start(given)`). `Relay` is a link whose packet and link-loss handlers can be transferred to a new owner. `HandoverFactory` gives a recording the held link on its first connection and then connects in the usual way. |
| `RingSession.kt` | One thread per ring and recording. It handles the connection, the battery and charger wait (only after the ring touches its charger during a recording), the start command, the watchdog, reconnection, packet handling, tick grouping, de-duplication, the removal of wake-mode and foreign samples, and the counters. At Stop it passes the open link to `keepLink`. `RingFiles` writes accel.csv during acquisition, and also optical.csv and packets.csv when they are enabled in Settings (both are off by default). Its `retime` function is the original in-memory re-timing, which the application no longer calls. The tests use it as the reference for `Retime.run` (`Retime.kt`), which re-times the samples at Stop. `Timing` holds the connection, reconnection, watchdog, battery, signal-strength, polling, retry and alert times. Further time thresholds, such as those of tick grouping, wake-burst detection and re-timing, the 10 s cap on the retry pause and the 300 s duration margin, are constants in the code. |
| `Retime.kt` | `Retime.run`, the re-timing applied at Stop, taken from Triple Recorder. It reads accel.csv in two streaming passes and replaces the file through a temporary file. It starts a segment at every `seq` jump. An arrival pause longer than 1.3 s starts a segment only when the samples after it lie on a timeline shifted later by more than 0.25 s, or when this cannot be judged. For each segment it fits a line to the lower edge of the arrival times and keeps the fitted rate only within 3 % of nominal. |
| `Core.kt` | Application-wide singleton: `connect()`, `disconnect()`, `notReadyReason()`, `start()` (which refuses to start unless every held ring is ready), duration monitoring, `stop()` (the keepers hold the rings again, followed by re-timing, info.txt, log.txt and export), alerts and `recoverLeftovers()`. |
| `RecordingService.kt` | Foreground service (type connectedDevice) that runs while a ring is held or recording. A partial wake lock is held only while recording (`setAwake`). The file also defines the notification text. |
| `Storage.kt` | Export to `Documents/<folder>/...` through MediaStore. |
| `Settings.kt` | `RingSettings` (SharedPreferences `ring_settings`): sampling rate, duration, folder, file toggles, alerts, the pause of the heart-rate log, watchdog, charger alert, packing and counts per g. |
| `SettingsActivity.kt` | The Settings screen: cards with a rate selector, duration presets, switches and input fields (built in code, without XML layouts). The About and license card lists the credits and opens the full LICENSE and notices. |
| `Notices.kt` | Pure Kotlin, taken from Triple Recorder. It presents LICENSE (`unwrap`) and the Markdown files CONTRIBUTORS.md and THIRD_PARTY_NOTICES.md (`plain`) as text for the phone screen. Copies of these files are in `res/raw/license.txt`, `res/raw/contributors.md` and `res/raw/third_party_notices.md`. |
| `MainActivity.kt` | Main screen: a `RingCard` per ring, a single Record/Stop button with the timer, settings chips, the live signal card during a recording, Scan, Connect/Disconnect, Share last recording and the Activity log. The activity connects the paired rings when it opens. The USB test hook is present in debug builds only. |
| `Ui.kt` | Visual style: `Pal` (dark palette, one colour per ring state, chart colours), `Kit` (cards, pills, chips, inputs) and `Segmented` (a row of choices). |
| `Views.kt` | Views drawn in code: `RingView` (the state circle with the battery level), `RecordButton` (dot / square / spinner), `WaveView` (live x/y/z over 5 s, eased automatic scaling), `IconView` (settings and back icons) and `RingCard`. |
| `Ota.kt` | `OtaFlasher`: firmware update over Bluetooth Low Energy (BLE), in debug builds only ([PROTOCOL.md](PROTOCOL.md#firmware-update-ota)). |

## Recording sequence

1. **Connection (held link).** When the application opens, bonded rings are listed without a scan, and one
   `RingKeeper` per ring connects by address and holds the link until Disconnect. Connection attempts
   alternate between a direct connection (25 s) and an automatic connection that waits for the ring to
   advertise (60 s), with an increasing pause after a failure. Direct connections to several rings are
   made one at a time, because Android fails parallel direct connections with status 133. While the link
   is held, the keeper requests the battery level every 5 s (2 s while charging) at the balanced
   connection interval. The charging flag in the reply determines whether the state is `ready` or
   `on charger`. A lost link is reconnected immediately. If the ring remains unreachable for the time set
   in Settings under Charger alert after (20 s by default, 5 to 600 s), the application raises the "touch
   it to its charger" alert once per loss. With patched firmware of an odd version 1.01.NN, which
   advertises again after a lost link, the application waits at least 90 s. The link is held because, with
   the stock firmware, the patched images up to 1.00.99 and the recovery images, a ring that loses its link
   after `A1 04` stops advertising until it touches its charger. `A1 04` sets a firmware flag that only
   `A1 05` (sent at Stop) or the charger clears. A ring that stays connected therefore never becomes
   silent.
2. **Record.** `Core.start` refuses to start, and states the reason, unless every held ring is `ready`. If
   a ring is on the charger, connecting or unreachable, no recording starts. The application never waits
   for the ring to be lifted. Each keeper hands its open link to a new `RingSession` through
   `HandoverFactory`, so the stream starts without a reconnection. The session then requests the fast
   connection interval.
3. **Start command.** The start command is `A1 04 <rate code>`. The firmware and hardware strings
   determine the packing. The firmware string alone identifies a ring that obeys the rate code
   (`_1.00.99_` or a patched version 1.01.NN with odd NN). If the ring is placed on its charger during a
   recording, it refuses the stream. The session then shows "ON CHARGER: lift it off", raises one alert,
   polls every 2 s and continues when the ring is lifted.
4. **Watchdog.** If no data arrive for the time set in Settings under Restart stream after (4 s by
   default, 2 to 60 s), the start command is sent again.
5. **Packets.** When packets.csv is enabled in Settings (it is off by default), every packet is written to
   it. Accelerometer packets from patched firmware carry two samples and their buffer slot. Packets that
   arrive within 80 ms of each other form one firmware tick. A packet that arrives more than 150 ms after
   the first packet of the current tick starts a new tick. A catch-up burst from Stage H firmware is
   therefore divided into several ticks. Samples are placed by slot, repeated samples are discarded, and
   gaps are counted as missed samples (`seq` jumps). A slot more than 41 positions ahead of the previous
   one is treated as an older sample and discarded. After 2 s without accelerometer packets, the slot
   tracking starts again, so samples lost during such a silence are not counted.
6. **Excluded samples.**
   - Stage A firmware (`A1 13/14`): a tick of 8 or more samples that follows 0.3 s without new samples,
     or that immediately follows such a tick, is a wake-mode burst (+-2 g, 200 Hz) and is excluded.
   - Stage B and later firmware (`A1 16/17`): the ring marks the ticks in which its own firmware changed the chip
     configuration (`A1 17`). These ticks are excluded, together with 3 settling samples after each.
   Excluded samples are not written to accel.csv. They are retained only in packets.csv when that file is
   enabled in Settings (it is off by default), and they are counted in info.txt (as "left out").
7. **Link loss.** The session reconnects and continues to write the same files. The `link` column counts
   the connections. If the ring cannot be reached for the time set in Settings under Charger alert after,
   the alert "touch it to its charger" is raised (repeated every 60 s). This time is 20 s by default (5 to
   600 s) and at least 90 s with patched firmware of an odd version 1.01.NN.
8. **Duration.** The duration is counted in seconds of data, so dropouts do not shorten a recording. The
   application stops the recording 300 s after the set length if a ring never returns.
9. **Stop.** The application sends `A1 02` and then `A1 05`, and the open link returns to the keeper
   (balanced connection interval, battery polling resumes, and a ring whose link was down is reconnected).
   The files are closed, and `Retime.run` (`Retime.kt`) is then applied. It starts a new segment at every
   `seq` jump. An arrival pause longer than 1.3 s starts a new segment only in two cases. In the first,
   the least-delayed of the following samples (up to 2000) lies more than 0.25 s further behind the fitted
   timeline than the least-delayed sample before the pause. In the second, this cannot be judged, because
   no timeline can be fitted or fewer than 500 samples follow the pause before the next `seq` jump. For
   each segment it fits the line `arrival = a + seq / rate` to the lower edge of the arrival times
   (Bluetooth transmission can only delay a packet). It keeps the fitted rate if it lies within 3 % of
   nominal (0.97-1.03 x nominal) and assigns evenly spaced `t_s` values to the samples. Segments whose
   arrivals span less than 4 s or that contain fewer than 10 bursts (distinct arrival times) use the
   nominal rate. Segments whose fitted rate lies outside this range also use the nominal rate. Finally,
   info.txt and log.txt are written, and the recording is exported to Documents and added to the share
   list.
10. **Crash safety.** Files are written as data arrive, in the application's private `files/active/`
    folder. An interrupted session is exported with the suffix `_recovered` the next time the
    application opens.

## Tests

The 57 JVM tests in `app/src/test/java/colmi/recorder/` are run with `.\gradlew testDebugUnitTest`.

- `ProtocolTest` (15): checksums, start packets with rate codes, battery, refused replies, bad checksums,
  RT12 readings against gravity, R02 12-bit decoding with the sign corrected, photoplethysmography (PPG)
  and peripheral oxygen saturation (SpO2) packets, Stage A/A2/B pair packets, packing derived from the
  firmware string, and ring names.
- `SessionTest` (20) runs on `FakeRing`, a simulated ring with a charger, link losses, lost start
  commands, failed or hanging connections, an unreachable period, stock/Stage A/A2/B/B3 streams, wake
  bursts, foreign ticks and firmware strings. It covers a clean recording and stop, waiting until the
  ring is off the charger, a renewed request when the ring is put back, reconnection after a link loss,
  watchdog restart, and connection retries and alternation. It also covers Stop during a hanging
  connection, seconds of data across a dropout, the silent-ring alert and resumption, file toggles and
  scale override, de-duplication and missed counts, and exclusion of wake bursts. Further cases are
  100 Hz with foreign ticks, B3 at the requested 25 Hz, older Stage B firmware remaining at 100 Hz,
  re-timing accuracy, Stop while waiting on the charger, and a live-chart buffer that keeps the newest
  samples in order.
- `HoldTest` (8): the keeper holds the link and polls the battery without starting the stream, and
  requests only the held-link interval (`fastLink(false)`, which is the balanced priority on a real link).
  On the charger, Record reports a reason and lifting the ring starts nothing. Record uses the held link
  and receives it back at Stop, twice, with one connection in total. A link loss during a recording still
  ends with the ring held. The keeper reconnects after a link loss. A silent ring produces one charger
  alert and returns. A handover while the keeper is still connecting lets the recording connect. Record immediately after the ring is put on its charger is refused (the keeper queries the
  ring without delay).
- `OtaTest` (3): a test vector for the CRC-16/MODBUS cyclic redundancy check and the frame layout.
- `RetimeTest` (5) and `RetimePauseTest` (2): the streaming re-timing (`Retime.kt`).
- `NoticesTest` (4): the `res/raw` copies are identical to the root LICENSE, CONTRIBUTORS.md and
  THIRD_PARTY_NOTICES.md (line endings ignored), the license reads as the About card displays it
  (copyright line, the credited authors, list items on separate lines), and minimal examples of `unwrap`
  and `plain`.

## On-device testing (debug build, USB)

The debug build contains an intent hook (logcat tag `RING`):

```powershell
adb shell am start -n colmi.recorder/.MainActivity --es cmd scan --es seconds 12
adb shell am start -n colmi.recorder/.MainActivity --es cmd connect
adb shell am start -n colmi.recorder/.MainActivity --es cmd record --es duration 30 --es rate 50
adb shell am start -n colmi.recorder/.MainActivity --es cmd stop
adb shell am start -n colmi.recorder/.MainActivity --es cmd disconnect
```

The application also connects the paired ring automatically when it opens. `check` and `start` are
retained as former names for `connect` and `record`.

`duration` and `rate` apply to that run only and are not saved. `cmd ota` flashes firmware (see
[FIRMWARE.md](FIRMWARE.md)). It requires `disconnect` first, so that the held link does not share the ring
with the update. Release builds ignore all of these commands.

The scripts in `tools/` are listed below. They use Python 3 and its standard library, and they locate the
Android Debug Bridge (adb) through `ADB`, `local.properties`, `ANDROID_HOME` or PATH.

| Script | Function |
|---|---|
| `phone_run.py [secs] [--rate=HZ] [--repeat=N] [--gap=S] [--lift-wait=S] [--no-install]` | Installs the debug APK, grants the permissions, closes QRing, opens the application (which connects the ring), waits until the ring is off its charger, presses Record for N s of data, pulls the session into `phone_runs/` and prints a summary with the segment rates from info.txt and the number of new Bluetooth connections (0 means that Record used the held link). `--repeat` records again on the same link after S s. `--lift-wait` sets how long to wait for the lift (default 600 s, during which the phone may be unplugged). |
| `phone_stress.py [secs]` | Same as phone_run, with the screen switched off, forced Doze and a 10 s Bluetooth interruption added, followed by a check of the files. |
| `ota_run.py <image.bin>` | Lets the application connect and read the battery level, disconnects, flashes a firmware image from the phone and connects again to read the firmware string after the reboot. |
| `plot_rates.py <out.png> <session folders...>` | Produces one figure with 2 s of each recording (requires matplotlib). |

## Version history

All dates are 2026-11-25 unless stated otherwise. Versions 1.6 to 1.9 are dated 2026-11-26.

| Version | Changes |
|---|---|
| 1.0 | First version: Scan (bonded rings listed without a scan, connection by address), Check, Start/Stop, accel/optical/packets.csv written during acquisition, foreground service, reconnection, export to Documents, crash recovery and sharing. 18 tests. |
| 1.1 | Screen-off and Doze operation was verified. Corrections after a Bluetooth interruption test: immediate failure when Bluetooth is off, connection attempts that alternate between direct and automatic, and Stop interrupting a connection attempt. The duration was defined as seconds of data. A "touch to charger" alert was added for the silent ring. 22 tests. |
| 1.2 | The Settings screen follows the style of TSS-3 Recorder. The main screen shows a summary line. 23 tests. |
| 1.3 | Support for patched firmware Stage A/A2 (25 Hz): pair packets, slot de-duplication, missed-sample count, chip axes, columns seq/slot/rx_t_s, re-timing at Stop and wake-burst removal. 31 tests. |
| 1.4 | Support for Stage B (100 Hz): `A1 16/17`, settling samples and high connection priority. 34 tests. |
| 1.5 | The sampling rate is selectable in Settings (12.5/25/50/100 Hz) for firmware 1.00.99. The info.txt wording depends on the firmware. The 12.5 Hz rate is written correctly. 37 tests. |
| 1.6 | The ring remains connected between recordings (`RingKeeper`, Connect/Disconnect, and the application connects the paired ring when it opens), so it never becomes silent. Record starts the stream immediately on the held link and never waits for the ring to be lifted off the charger. When the ring is on the charger, the application states the reason and takes no action. Stop returns the link. Check rings was removed (the ring line shows the firmware, battery, charger and signal). The wake lock is held only while recording. 45 tests. |
| 1.7 | New visual design, distinct from TSS-3 Recorder: dark theme, a card per ring with a state-coloured circle (mint for ready, amber for on charger, blue for connecting, red for recording or unreachable), a single large Record/Stop button with a timer, settings shown as chips, a live x/y/z chart with sample count, rate, missed samples and \|a\| while recording, an Activity card that folds the log, a card-style Settings screen with a rate selector and duration presets, and a new application icon. Views are drawn in code (`Ui.kt`, `Views.kt`), still without libraries. 46 tests. |
| 1.8 | The application was renamed Modal Ring. Settings are saved as they are changed. Previously, leaving the screen without Save discarded the changes, so optical/packets files were still written. The main screen shows which files the next recording writes. Stop sends `A1 05` after `A1 02`, so the ring advertises again after a later link loss. The held link runs at the balanced interval (the low-power interval delayed the first bursts), and a fitted segment rate is kept only within 3 % of nominal (short recordings had shown 108-127 Hz). Firmware 1.01.01/1.01.03 is recognized. With firmware that re-advertises, the charger alert waits 90 s. Ring firmware Stage C2 was introduced (`stage_c.py`). 46 tests. |
| 1.8.1 | The application recognizes ring firmware 1.01.05/07/09 (Stage D, C2 again, E). Ring firmware Stage E was introduced (`stage_c.py adv-only --tick100`). |
| 1.9 | This version achieves lossless acquisition at 100 Hz with ring firmware Stage G. The application monitors the link speed (through Android's connection-update callback) and requests the fast interval again when the ring slows it. It pauses the ring's heart-rate log during recordings and restores it at Stop (Settings switch, on by default, also restored after the application is killed). The link interval is logged in the summary. A debug hook `send` was added (raw command, replies logged). |
| 1.9.1 | (2026-11-27) The application recognizes patched firmware by its version (odd 1.01.NN, hence Stage H 1.01.15). Each sample keeps the arrival time of its own packet (a catch-up burst from Stage H firmware had taken the time of its first packet). Streaming re-timing (`Retime.kt`, from Triple Recorder) splits only at sample-number jumps or at a timeline shift after a pause. Optical and packet files are off by default. |
| 1.9.2 | (2026-11-28) A license (attribution-required, ownership-retained) and third-party notices were added. Settings gained an About and license card. |
| 1.9.3 | (2026-11-29) The repository was made public. Anyone may read, build, run and modify it for research, teaching or learning, and may fork it on GitHub. A fork contains only the repository's files and the changes made to them, and never an APK or a firmware image. Commercial use, which includes paid work for others and a company's own commercial research and development, is not permitted without written permission. The license names the related work of Wesley Ellis, Edge Impulse, Devan Metz and atc1441 (with halsbox's finding in its issue 24), the separately installed tools (bleak, Capstone, matplotlib, pandas, requests) and the Apache-2.0 code (Kotlin standard library, JetBrains Java Annotations, Gradle wrapper), and every copy keeps these credits. The About card lists the credits one per line and opens the full LICENSE and notices (copies in `res/raw`, checked by `NoticesTest`). CI no longer retains the debug APK. 57 tests. |
| 1.9.4 | (2026-11-30) LICENSE Section 6 (Contributions) is new. Contributors keep the copyright in their own work and are credited in CONTRIBUTORS.md once the work is accepted (the credit remains if the work is changed or removed). They grant the owner a permanent, irrevocable license, free of charge, to use, sell and relicense the work with Modal Ring, and a patent license for the patents the work uses. They may still use what they wrote themselves elsewhere. Modal Ring as a whole remains the owner's, and the owner decides what is accepted. The new Section 3(f) permits anyone to change the code in order to send a contribution. Section 5(a) and Section 9 no longer count a contributor's credit as a false claim. The later sections were renumbered (Ring firmware 7 to No warranty 10). New files: CONTRIBUTORS.md (also in the application as res/raw/contributors.md, checked by NoticesTest), CONTRIBUTING.md and a pull request template. The About card states this. |
| 1.9.5 | (2026-12-02) This version changes text only. The recording behaviour and the ring firmware are unchanged from 1.9.4. Commit 6c3353b corrected 16 texts in the application and the code so that they state what the code does. Among them are the info.txt text (segment breaks, the label of a segment at the nominal rate, seq jumps, and optical.csv and packets.csv being written only when they are switched on in Settings), the warnings shown when a ring cannot be reached, the Settings help on the sampling rate, the charger alert and the Auto layout, code comments, the docstrings of `stage_b.py` and `stage_c.py`, and the help of `pc/colmi_accel.py` and of the third-party `ring.py`. The About card names the repository at its new address, github.com/covdetbaba/modal-ring-android (the old address redirects). CONTRIBUTORS.md and its copy in the application (res/raw/contributors.md) credit Dr. Furkan Luleci. CONTRIBUTING.md permits persons with write access to push to and merge into `main`. The documentation was rewritten in an academic register and checked against the code. 57 tests. |

## Future work

- Acquisition of the samples of approximately the first 1.3 s after Record, which are excluded because the
  chip still has the ring's own configuration. Configuration changes by the ring firmware during
  streaming, which excluded approximately 5 % of the samples at 100 Hz, are prevented from Stage F
  (1.01.11) on (see FIRMWARE.md).
- Higher sampling rates (200 Hz) would require more than one notification per tick or larger notifications.
- Verification of the QRing step count and heart rate after a patched-firmware session.
- PPG acquisition alongside the 100 Hz accelerometer stream.
- A 6-position calibration for each ring (scale and offset per axis).
- Simultaneous recording from several rings (the code supports it, but only one ring was tested).
- Synchronization with the phone's own accelerometer or with TSS-3 sensors.
