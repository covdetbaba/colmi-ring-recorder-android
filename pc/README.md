# PC script: colmi_accel.py (stock firmware, Windows/macOS/Linux)

The first tool of this project, written before the Android app. It connects to the ring from a PC
with [bleak](https://github.com/hbldh/bleak), turns on the raw sensor stream, prints the
accelerometer live and saves CSV files. It decodes stock-firmware packets (`A1 03`, about 1 Hz).
For real recording use the Android app: the phone's Bluetooth link to the ring is much stronger.

```powershell
cd pc
pip install -r requirements.txt
python colmi_accel.py --scan 90 --timeout 60 --seconds 30 --beep
```

Turn the phone's Bluetooth off first (a phone with QRing holds the ring), and put the ring on its
charger as close to the PC's Bluetooth antenna as possible. When it says "Take it off the charger now"
(two mid beeps), lift the ring and put it on. The stream starts when the ring stops reporting
"charging" (high beep) and ends with a low beep.

| Option | Meaning |
|---|---|
| `--address AA:BB:...` | connect to this ring instead of scanning by name |
| `--seconds 60` | stream length |
| `--steps` | also read today's steps (`43`) |
| `--hr` | also take a 30 s heart-rate reading (`69`, not tested) |
| `--quiet` | do not print every sample |
| `--layout int16\|r02`, `--lsb-per-g` | override the decoding |
| `--decode <packets.csv>` | re-decode a saved packet log, no Bluetooth |
| `--scan --tries --timeout --sessions --wait-charger` | search time, connect tries, connect timeout, reconnects, charger wait (see `--help`) |
| `--out-dir` | where to save (default `recordings/` next to the script) |

Each run writes `colmi_accel_<time>.csv` (`t_s`, `unix_time_s`, `x_g`, `y_g`, `z_g`, raw counts; times
are when the PC received the packet) and `colmi_packets_<time>.csv` (every notification as hex).

## What was found with it (2026-11-23 to 11-25, stock firmware)

| Item | Result |
|---|---|
| Connect from a PC | Works, but the link is weak (-93 to -97 dBm) and slow to catch: 5 of 7 runs that saw the ring connected, one dropped after 1 s. |
| Battery (`03`) | Works, with a charging flag. |
| Raw stream (`A1 04` on, `A1 02` off) | Works when the ring is off the charger. While charging the ring answers `A1 FF`. |
| Accelerometer rate | About 1 Hz (median gap 1.03 s). A third byte after `A1 04` did not change it (00, 01, 20, 64). |
| Steps today (`43`) | `43 FF` = no step data stored for today. |
| Scale | 8192 counts per g: held still the ring read (-0.873, -0.491, -0.094) g, |a| = 1.005 g. |
| Still readings | Repeat exactly (no noise) on stock firmware. |

The ring only advertised while on its charger (about every 6 s); on a finger it was not seen in
2 minutes. The reason, found later: the phone had it paired and connected, and a connected ring does
not advertise ([PROTOCOL.md](../docs/PROTOCOL.md#connecting-the-ring-hides-when-it-is-paired)).

Sources read (not copied): tahnok/colmi_r02_client (packet format, commands, UUIDs),
edgeimpulse/example-data-collection-colmi-r02 (`A1 04/02/03`), atc1441/ATC_RF03_Ring issue 24
(the raw-mode rate is a firmware constant on R02).
