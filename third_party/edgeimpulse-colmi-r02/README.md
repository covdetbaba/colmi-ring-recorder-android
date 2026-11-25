# Edge Impulse ring.py, fixed for the COLMI Ring 2 (third-party code)

`ring.py` comes from [edgeimpulse/example-data-collection-colmi-r02](https://github.com/edgeimpulse/example-data-collection-colmi-r02)
(commit 289d786). It is under that project's license, the Clear BSD License, in [LICENSE](LICENSE).
The rest of this repository is not under that license.

It was changed so it gives usable accelerometer data from the COLMI Ring 2 (RT12 firmware) on a PC.
[CHANGES_LOCAL.md](CHANGES_LOCAL.md) lists every change and why. In short: 16-bit decoding for RT12,
the 12-bit sign bug fixed for R02, tilt columns, charger handling, longer scan and connect, a stream
watchdog and reconnects.

Only `ring.py` is copied here. The upstream README, the Edge Impulse upload setup and the R02 firmware
file are in the upstream repository. Do not flash that R02 firmware file to an RT12 ring: it is for
different hardware.

Needs Python 3.10 or later with `bleak`. `--plot` also needs `pandas` and `matplotlib`,
`--ei_upload` needs `requests`.

```powershell
cd third_party\edgeimpulse-colmi-r02
python ring.py --duration 60 --plot --beep
```

It writes `config.json` (the ring address), `raw_data/` and `graphs/` next to itself. Git ignores them.
For phone recording use the Android app instead. Its Bluetooth link to the ring is much stronger.
