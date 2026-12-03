# Firmware patch builders for the COLMI Ring 2 (RT12CR2 1.00.02)

The complete account of the study, with the firmware addresses, the test results and all image hashes, is given in
[../docs/FIRMWARE.md](../docs/FIRMWARE.md).

> Flashing modified firmware can render a ring unusable. These images were tested on one ring only.

The vendor's stock firmware file is not included in this repository. Copy `RT12CR2_1.00.02_260929.bin` (139148
bytes, SHA-256 `100983a2...0c3`, taken from the `files/dfu/` folder of the QRing application on the phone) into this
folder. Each builder verifies this hash and stops if any other file is supplied. Git ignores `*.bin`.

| Script | Output | Description |
|---|---|---|
| `package.py stage0` | `RT12CR2_1.00.90_stage0.bin` | Stock code, repackaged (demonstrates the update path) |
| `stage_a.py` | `1.00.91_stageA`, `1.00.92_recovery` | 25 Hz, the newest 8 samples per 200 ms tick (`A1 13`) |
| `stage_a2.py` | `1.00.93_stageA2`, `1.00.94_recovery` | 25 Hz, every sample sent once (`A1 14`) |
| `stage_b.py` | `1.00.97_stageB2`, `1.00.98_recovery` | 100 Hz (`A1 16/17`) |
| `stage_b3.py` | `1.00.99_stageB3`, `1.01.00_recovery` | Rate selected by the application: 12.5/25/50/100 Hz |
| `stage_c.py` | `1.01.01_stageC`, `1.01.02_recovery` | Stage C: B3 with advertising after every disconnection and guards against chip configuration changes while streaming (tested, lost samples) |
| `stage_c.py adv-only` | `1.01.03_stageC2`, `1.01.04_recovery` | Stage C2: B3 with advertising after every disconnection |
| `stage_d.py` | `1.01.05_stageD`, `1.01.06_recovery` | Stage D: C2 with a filter in front of the register-write helper (tested, not retained) |
| `stage_c.py adv-only --as-1.01.07` | `1.01.07_stageC2`, `1.01.08_recovery` | The C2 code with a counter above that of Stage D (reversion from D) |
| `stage_c.py adv-only --tick100` | `1.01.09_stageE`, `1.01.10_recovery` | Stage E: C2 with a 104 ms raw tick |
| `stage_c.py --tick100` | `1.01.11_stageF`, `1.01.12_recovery` | Stage F: C with a 104 ms raw tick |
| `stage_c.py --tick100 --keep-queue` | `1.01.13_stageG`, `1.01.14_recovery` | Stage G: F with a notification sender that keeps its queue |
| `stage_c.py --tick100 --keep-queue --stage-h` | `1.01.15_stageH`, `1.01.16_recovery` | Stage H: G without the slow-link request while streaming, and with a sender that clears its backlog (on the test ring) |

`stage_c.py` and `stage_d.py` run `stage_b3.py` first, so every run of them also rewrites the Stage B3 pair.

The folder also contains helper scripts. `thumb.py` holds the firmware addresses and a small ARMv6-M Thumb assembler.
It is imported by `stage_a2.py`, `stage_b.py` and `stage_b3.py`, and through `stage_b3.py` by `stage_c.py` and
`stage_d.py`. `stage_a.py` contains its own assembler, and `package.py` does not use one. `disasm.py <bin> <out.txt>`
writes the full disassembly. `fn.py <address>` prints a single function of the stock image. `refs.py <constant>...`
lists the instructions that load one of the given 32-bit constants from a pc-relative literal, together with the
start of the enclosing function. It reads the disassembly from `listing.txt` in the current folder, so `disasm.py`
must write its output under that name.

```powershell
pip install -r requirements.txt
python stage_b3.py
```

The image is flashed from the phone with the debug build of the application, which `.\gradlew assembleDebug` builds
in the repository root: `python ..\tools\ota_run.py RT12CR2_1.00.99_stageB3.bin` (details are given in
docs/FIRMWARE.md). A recovery image whose counter exceeds that of the image on the ring restores the stock code,
for example `RT12CR2_1.01.00_recovery.bin` after Stage B3.
