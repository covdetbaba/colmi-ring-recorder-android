# Modal Ring: accelerometer recorder for the COLMI Ring 2

An Android app that records the accelerometer of a COLMI Ring 2 smart ring (hardware RT12) to CSV
files, built for measuring human motion and vibration while walking. It comes with a firmware
study that raises the ring's accelerometer stream from 1 sample per second to a rate the app
chooses: 12.5, 25, 50, or 100 Hz.

| Part | State (2026-11-27) |
|---|---|
| Android app | Modal Ring 1.9.4, tested on a Samsung Galaxy A26 (Android 16) |
| Ring firmware | patched `RT12CR2_1.01.15` (Stage H: G + never asks for a slow link while streaming, and its sender catches up after a Bluetooth pause) on the test ring; stock-code recovery image `1.01.16` |
| Measured rates | 12.505 / 24.992 / 49.987 / 99.907 Hz for 12.5 / 25 / 50 / 100 Hz, 0 samples missed |
| 100 Hz, 4 min, ring moving | 23977 samples, 0 missed, one unbroken segment at 99.79 Hz (Stage G + app 1.9) |
| 100 Hz next to 13 Yost IMUs and the phone (Triple Recorder app) | four runs (2 x 120 s, 2 x 60 s): sample numbers 1..N without a jump, 0 missed, one segment, link at 15 ms throughout (Stage H) |

<img src="docs/images/screen_main.png" width="210" alt="Ready to record"> <img src="docs/images/screen_recording.png" width="210" alt="Recording with the live signal"> <img src="docs/images/screen_settings.png" width="210" alt="Settings">

<img src="docs/images/example_rates.png" width="640" alt="Two seconds at each rate">

## What it does

- Finds the ring even when QRing has paired it with the phone (a paired ring is kept connected by
  Android and stops advertising; the app connects to it by address).
- Connects the ring when the app opens and keeps it connected between recordings, so the ring never
  goes silent. Record starts the stream at once; it never waits for the ring to come off its
  charger (on the charger it says so and does nothing).
- Restarts a stalled stream, reconnects after a drop and asks you to touch the ring to its charger
  if the ring goes silent anyway.
- Records for a set number of seconds of data, or until Stop, with the screen off.
- Writes `accel.csv` (g, |a|, roll, pitch, raw counts, sample number, buffer slot, arrival time),
  optional `optical.csv` and `packets.csv`, `info.txt` and `log.txt` to `Documents/Ring_logs/...`.
- With the patched firmware: every buffered sample arrives, missing samples are counted, samples
  the ring marks as disturbed are left out, and at Stop the samples get evenly spaced times at the
  rate measured from the data.

## Documentation

| Document | Content |
|---|---|
| [docs/USER_GUIDE.md](docs/USER_GUIDE.md) | Install, record, settings, file columns, what to expect from each rate |
| [docs/PROTOCOL.md](docs/PROTOCOL.md) | The ring's Bluetooth protocol: services, commands, stock and patched packets, rate codes, firmware update frames |
| [docs/FIRMWARE.md](docs/FIRMWARE.md) | The firmware study: image format, why 1 Hz, the chip setup, Stages 0/A/A2/B/B2/B3, results, image hashes, rebuild, flash and undo |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | Toolchain, build, signing, code map, how a recording works, tests, phone test scripts, version history, ideas |

## Build

Needs JDK 17 and the Android SDK (platform 34). The Gradle wrapper fetches Gradle 8.9.

```powershell
.\gradlew testDebugUnitTest      # 57 JVM tests
.\gradlew assembleRelease        # app/build/outputs/apk/release/
```

Release signing reads `keystore.properties` (not in git; see `keystore.properties.example`). Without
it the release APK is unsigned and the debug APK uses the Android debug key. Every push is built and
tested by GitHub Actions ([.github/workflows/android.yml](.github/workflows/android.yml)).

## Repository layout

```
app/                      Android app (Kotlin, no third-party libraries beyond the Kotlin standard library and the JetBrains annotations it brings in)
  src/main/java/colmi/recorder/   Protocol, Ble, Hold (held link), RingSession, Core, Settings, UI, OTA
  src/test/java/colmi/recorder/   JVM tests with a simulated ring
tools/                    phone_run.py, phone_stress.py, ota_run.py (adb test drivers), plot_rates.py
firmware/                 patch builders (stage_*.py), Thumb assembler, disassembly helpers
pc/                       colmi_accel.py: the first PC script (bleak, stock firmware)
third_party/              Edge Impulse ring.py, fixed for the RT12 ring (Clear BSD License)
docs/                     the documents above and their images
LICENSE, THIRD_PARTY_NOTICES.md, CONTRIBUTORS.md, CONTRIBUTING.md
```

## Firmware warning

Flashing modified firmware can make a ring unusable, and no wired rescue is known. The patches were
tested on one ring. The vendor's firmware file and images built from it are not in this repository:
the builders need your own copy of the stock file and rebuild every image byte for byte
([docs/FIRMWARE.md](docs/FIRMWARE.md)). Each builder also writes a stock-code recovery image.

## Not affiliated

COLMI and QRing are names of their owners. This project is not made, checked or endorsed by them.
It talks to the ring over its own Bluetooth commands and does not use the vendor's app code.

## Credits

Modal Ring builds on the published work of these authors. Their work remains theirs, under their own licenses.

- Wesley Ellis, [colmi_r02_client](https://github.com/tahnok/colmi_r02_client) (MIT): the ring's packet format and commands.
- Edge Impulse Inc., [example-data-collection-colmi-r02](https://github.com/edgeimpulse/example-data-collection-colmi-r02)
  (Clear BSD): the raw-sensor stream commands. `third_party/edgeimpulse-colmi-r02/ring.py` is their code under the
  Clear BSD License, with local changes listed next to it.
- Devan Metz, [colmi-r12-zwift](https://github.com/DevanMetz/colmi-r12-zwift) (MIT): the firmware image format and
  update frames (format read, no code copied).
- atc1441, [ATC_RF03_Ring](https://github.com/atc1441/ATC_RF03_Ring) (GPL-3.0): findings on the ring firmware. Its
  [issue 24](https://github.com/atc1441/ATC_RF03_Ring/issues/24) showed that the raw-sensor rate is set inside the
  firmware. In that issue, halsbox found the byte that sets it in the R02 firmware (read only, nothing copied).
- Inside the app: the Kotlin standard library and the
  [JetBrains Java Annotations](https://github.com/JetBrains/java-annotations) 13.0 it brings in (JetBrains, Apache 2.0).
  In this repository: the Gradle wrapper files (Gradle authors, Apache 2.0).
- Tools installed separately: [bleak](https://github.com/hbldh/bleak) by Henrik Blidh (MIT) for the PC script and
  `ring.py`, [Capstone](https://github.com/capstone-engine/capstone) by Nguyen Anh Quynh (BSD 3-Clause) for the
  firmware tools, and matplotlib, pandas and requests for the plots and `ring.py`. Gradle fetches JUnit 4.13.2
  (Eclipse Public License 1.0) for the tests. [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) lists them all.

## License

Copyright (c) 2026 Jovdat Babazade. Attribution-required, ownership-retained license: see [LICENSE](LICENSE).
In short: the repository is public, and anyone may read and check it, build, run and modify it for their own
research, teaching or learning, and publish results with the credit "Modal Ring, developed by Jovdat Babazade".
Keep the credits to the authors above, and to the contributors in CONTRIBUTORS.md, in every copy and fork. No redistribution of the code outside GitHub forks,
no redistribution of the APK or firmware images, no commercial use and no claim of authorship without written
permission.

Contributions are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Contributors keep the copyright in their own
work and are credited in [CONTRIBUTORS.md](CONTRIBUTORS.md). They give the owner the license in LICENSE Section 6.
Modal Ring as a whole stays the owner's.

Two parts keep their own licenses: `third_party/edgeimpulse-colmi-r02/` (The Clear BSD License) and the Gradle
wrapper files `gradlew`, `gradlew.bat` and `gradle/wrapper/` (Apache License 2.0). See
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
