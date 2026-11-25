# Development notes

How the app is built, how the code is laid out, how it is tested, and what changed in each version.
The app is plain Kotlin with no third-party libraries (JUnit for the JVM tests only).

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
.\gradlew testDebugUnitTest        # 37 JVM tests
.\gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk (has the USB test hook)
.\gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk
```

**Windows PATH quirk.** On the development PC the system PATH holds a stray double quote
(`C:\Program Files\dotnet"`). It breaks Gradle's forked test JVM. Strip it in the build shell
only: `$env:Path = ($env:Path -replace '"','')`, then run Gradle. Do not edit the system PATH for this.

### Signing

The release key is not in the repository. Copy `keystore.properties.example` to
`keystore.properties` and point it at your key (both are git-ignored, as is `keystore/`). With a key,
debug and release builds use the same key, so either installs over the other on the phone. Without
one, debug builds use the standard Android debug key and release builds come out unsigned.
An APK signed with a different key cannot install over the one on the phone: uninstall first
(recordings already exported to Documents stay).

### Continuous integration

`.github/workflows/android.yml` runs on every push and pull request: JDK 17, the unit tests, a debug
and a release build. The debug APK and the test reports are kept as run artifacts. CI has no
release key, so its release APK is unsigned.

## Code map (`app/src/main/java/colmi/recorder/`)

| File | Role |
|---|---|
| `Protocol.kt` | Pure Kotlin, no Android: packet builder and checksum, `BATTERY`, `RAW_ON`/`rawOn(rate)`, `RAW_OFF`, `RATE_CODES`, packing (`Layout.INT16` / `R02`), `parse()` into `Reply` types (`Battery`, `Accel`, `AccelPair`, `Ppg`, `Spo2`, `Refused`, `Other`, `Bad`), tilt (`Motion`), ring name prefixes. |
| `Link.kt` | `RingRef`, `RingTransport` (write, readText, rssi, close) and `TransportFactory` interfaces, so sessions can run on a fake ring in tests. UUIDs. |
| `Ble.kt` | `BleRingLink` (one GATT connection; GATT operations serialized; fails fast when Bluetooth is off; `open()` polls a cancel flag; MTU 247; high connection priority after notifications are on), `BleFactory`, `RingScanner` (scan by name prefix, plus `paired()` for bonded rings). |
| `RingSession.kt` | One thread per ring: connect, battery and charger wait, start command, watchdog, reconnect, packet handling, tick grouping, de-duplication, dropping wake/foreign samples, counters. `RingFiles` writes accel/optical/packets.csv live and re-times samples at Stop (`retime`). `Timing` holds all time limits. |
| `Core.kt` | App-wide singleton: `check()`, `start()`, duration watch, `stop()` (re-time, info.txt, log.txt, export), alerts, `recoverLeftovers()`. |
| `RecordingService.kt` | Foreground service (type connectedDevice) with a partial wake lock and the progress notification. |
| `Storage.kt` | Export to `Documents/<folder>/...` through MediaStore. |
| `Settings.kt` | `RingSettings` (SharedPreferences `ring_settings`): rate, duration, folder, file toggles, alerts, watchdog, charger alert, packing, counts per g. |
| `SettingsActivity.kt` | The Settings screen (built in code, no XML layouts). |
| `MainActivity.kt` | Main screen: Scan, Check rings, Start, Stop, Settings, Share last recording, ring list, live values, log. Debug-only USB test hook. |
| `Ota.kt` | `OtaFlasher`: firmware update over BLE, debug builds only ([PROTOCOL.md](PROTOCOL.md#firmware-update-ota)). |

## How a recording works

1. **Connect.** Bonded rings are listed without a scan and connected by address. Connect attempts
   alternate between a direct connect (25 s) and an auto-connect that waits for the ring to
   advertise (60 s), with a 2 s pause after a failure. Direct connects to several rings run one at a
   time (Android fails parallel direct connects with status 133). Stop cancels a connect in progress.
2. **Charger.** The battery reply (`03`) carries a charging flag. While charging, the ring refuses
   the stream, so the session shows "ON CHARGER: lift it off", alerts once, and polls every 2 s.
3. **Start.** `A1 04 <rate code>`. The firmware and hardware strings pick the packing and whether
   the rate code is obeyed (`_1.00.99_`).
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
9. **Stop.** `A1 02`, close files, then `RingFiles.retime`: split the samples into segments at
   arrival pauses over 1.3 s and at `seq` jumps; per segment fit the line
   `arrival = a + seq / rate` to the lower edge of the arrival times (Bluetooth only ever delays a
   packet), keep the rate if it lies within 0.8-1.28 x nominal, and give the samples evenly spaced
   `t_s` values. Segments shorter than 4 s use the nominal rate. Then info.txt, log.txt, export to
   Documents and the share list.
10. **Crash safety.** Files are written as data arrive in the app's private `files/active/`. An
    interrupted session is exported with `_recovered` the next time the app opens.

## Tests

37 JVM tests in `app/src/test/java/colmi/recorder/`, run with `.\gradlew testDebugUnitTest`.

- `ProtocolTest` (15): checksums, start packets with rate codes, battery, refused, bad checksum,
  RT12 readings against gravity, R02 12-bit decode with the sign fixed, PPG/SpO2, Stage A/A2/B pair
  packets, packing from the firmware string, ring names.
- `SessionTest` (19), on `FakeRing` (a simulated ring with charger, drops, lost start commands,
  failed or hanging connects, an unreachable period, stock/Stage A/A2/B/B3 streams, wake bursts,
  foreign ticks and firmware strings): records and stops cleanly, waits off the charger, asks again
  when put back, reconnects after a drop, watchdog restart, connect retries and alternation, Stop
  during a hanging connect, seconds of data across a dropout, silent-ring alert and resume, file
  toggles and scale override, de-duplication and missed counts, wake bursts left out, 100 Hz with
  foreign ticks, B3 at the requested 25 Hz, older Stage B firmware staying at 100 Hz, re-timing
  accuracy, Stop while waiting on the charger.
- `OtaTest` (3): CRC-16/MODBUS test vector and frame layout.

## Testing on a phone (debug build, USB)

The debug build has an intent hook (logcat tag `RING`):

```powershell
adb shell am start -n colmi.recorder/.MainActivity --es cmd scan --es seconds 12
adb shell am start -n colmi.recorder/.MainActivity --es cmd check
adb shell am start -n colmi.recorder/.MainActivity --es cmd start --es duration 30 --es rate 50
adb shell am start -n colmi.recorder/.MainActivity --es cmd stop
```

`duration` and `rate` apply to that run only; they are not saved. `cmd ota` flashes firmware
(see [FIRMWARE.md](FIRMWARE.md)). Release builds ignore all of this.

Scripts in `tools/` (Python 3, standard library; they find adb through `ADB`, `local.properties`,
`ANDROID_HOME` or PATH):

| Script | What it does |
|---|---|
| `phone_run.py [secs] [--rate=HZ] [--no-install]` | Installs the debug APK, grants permissions, closes QRing, scans, checks, records N s of data, pulls the session to `phone_runs/` and prints a summary with the segment rates from info.txt. |
| `phone_stress.py [secs]` | Like phone_run, plus screen off, forced Doze and a 10 s Bluetooth cut, then checks the files. |
| `ota_run.py <image.bin>` | Flashes a firmware image from the phone and reads the firmware string after the reboot. |
| `plot_rates.py <out.png> <session folders...>` | One figure with 2 s of each recording (needs matplotlib). |

## Version history

All dates 2026-11-25 unless noted.

| Version | Changes |
|---|---|
| 1.0 | First app: Scan (bonded rings listed without a scan, connect by address), Check, Start/Stop, accel/optical/packets.csv written live, foreground service, reconnect, export to Documents, crash recovery, share. 18 tests. |
| 1.1 | Screen-off and Doze verified. Fixed after a Bluetooth-cut test: fail fast when Bluetooth is off, connects alternate direct/auto, Stop interrupts a connect. Duration = seconds of data. "Touch to charger" alert for the silent ring. 22 tests. |
| 1.2 | Settings screen in the style of TSS-3 Recorder; main screen shows a summary line. 23 tests. |
| 1.3 | Patched firmware Stage A/A2 (25 Hz): pair packets, slot de-duplication, missed count, chip axes, columns seq/slot/rx_t_s, re-timing at Stop, wake-burst removal. 31 tests. |
| 1.4 | Stage B (100 Hz): `A1 16/17`, settling samples, high connection priority. 34 tests. |
| 1.5 | Sampling rate in Settings (12.5/25/50/100 Hz) for firmware 1.00.99; info.txt wording per firmware; 12.5 Hz written correctly. 37 tests. |

## Ideas for later

- Block the ring firmware's own setup changes while streaming (the ~5 % left out at 100 Hz).
- Higher rates (200 Hz) would need more than one notification per tick or larger notifications.
- Check QRing steps and heart rate after a patched-firmware session.
- PPG alongside the 100 Hz accelerometer stream.
- A 6-position calibration per ring (scale and offset per axis).
- Several rings at once (the code supports it; only one ring was tested).
- Sync with the phone's own accelerometer or with TSS-3 sensors.
