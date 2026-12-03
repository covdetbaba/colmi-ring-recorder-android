# PC script: colmi_accel.py (stock firmware, Windows/macOS/Linux)

`colmi_accel.py` is the first tool of this project and was written before the Android application. It connects to
the ring from a personal computer (PC) through [bleak](https://github.com/hbldh/bleak), enables the raw sensor
stream, prints the accelerometer readings in real time and saves comma-separated values (CSV) files. It decodes
stock-firmware packets (`A1 03`, at about 1 Hz). Actual recordings should be made with the Android application,
because the Bluetooth link between the phone and the ring is much stronger.

```powershell
cd pc
pip install -r requirements.txt
python colmi_accel.py --scan 90 --timeout 60 --seconds 30 --beep
```

First switch off Bluetooth on the phone, because a phone with QRing keeps the ring connected. Place the ring on its
charger as close to the Bluetooth antenna of the PC as possible. If the battery reply reports charging, the script
prints "Take it off the charger now" (two mid-pitch beeps) and asks for the battery every 2 s. Lift the ring off the
charger and put it on. The stream starts when the ring stops reporting "charging", or after `--wait-charger`
seconds (default 60) even if it still reports charging. The stream starts with a high-pitched beep and ends with a
low-pitched beep. The beeps require `--beep` and use the Windows `winsound` module, so they sound only on Windows.

| Option | Description |
|---|---|
| `--address AA:BB:...` | Connect to this ring instead of scanning by name |
| `--seconds 60` | Duration of the stream |
| `--steps` | Also read the step count of the current day (`43`) |
| `--hr` | Also take a 30 s heart-rate reading (`69`, not tested) |
| `--quiet` | Do not print every sample |
| `--layout int16\|r02`, `--lsb-per-g` | Override the decoding |
| `--decode <packets.csv>` | Decode a saved packet log again, without Bluetooth (int16 layout unless `--layout r02` is given) |
| `--scan --tries --timeout --sessions --wait-charger` | Scan time, number of connection attempts per session, connection timeout, maximum number of connection sessions including the first (a new session is opened only if the link drops before the first accelerometer sample), waiting time for removal from the charger (see `--help`) |
| `--out-dir` | Output folder (default `recordings/` next to the script) |

A recording run writes `colmi_packets_<time>.csv`, which contains every notification in hexadecimal form. When
accelerometer samples arrived, it also writes `colmi_accel_<time>.csv` with the columns `t_s`, `unix_time_s`,
`x_g`, `y_g` and `z_g` and the raw counts. Its time stamps are the times at which the PC received each packet.
`--decode` writes only the accelerometer file, next to the packet log that it reads, and only when the log contains
accelerometer packets.

## Findings with the stock firmware (2026-11-23 to 2026-11-25)

| Item | Result |
|---|---|
| Connection from a PC | Functional, but the link is weak (-93 to -97 dBm) and slow to establish. Of 7 runs that detected the ring, 5 connected, and one connection dropped after 1 s. |
| Battery (`03`) | Functional, with a charging flag. |
| Raw stream (`A1 04` on, `A1 02` off) | Functional when the ring is off the charger. While the ring is charging, it answers `A1 FF`. |
| Accelerometer rate | About 1 Hz (median interval between samples 1.03 s). A third byte after `A1 04` did not change the rate (values 00, 01, 20 and 64 were tried). |
| Step count of the current day (`43`) | The reply `43 FF` indicates that no step data are stored for the current day. |
| Scale | 8192 counts per g. With the ring held still, the reading was (-0.873, -0.491, -0.094) g, with a magnitude \|a\| = 1.005 g. |
| Readings at rest | On the stock firmware, readings of a stationary ring repeat exactly (no noise). |

The ring advertised only while it was on its charger, at intervals of about 6 s. On a finger, it was not detected
within 2 minutes. The cause was identified later. The phone had paired and connected the ring, and a connected ring
does not advertise ([PROTOCOL.md](../docs/PROTOCOL.md#connecting-the-ring-hides-when-it-is-paired)).

The following sources were consulted, and no material was copied from them: tahnok/colmi_r02_client (packet format,
commands and universally unique identifiers (UUIDs)), edgeimpulse/example-data-collection-colmi-r02
(`A1 04/02/03`), and atc1441/ATC_RF03_Ring issue 24 (which shows that the raw-mode rate is a firmware constant on
the R02).
