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
| `stage_b3.py` | `1.00.99_stageB3`, `1.01.00_recovery` | Rate selected by the application: 12.5/25/50/100 Hz (current) |

The folder also contains helper scripts. `thumb.py` holds the firmware addresses and a small ARMv6-M Thumb assembler
and is imported by the builders. `disasm.py <bin> <out.txt>` writes the full disassembly. `fn.py` prints a single
function. `refs.py` lists the uses of a constant and reads the `listing.txt` written by `disasm.py`.

```powershell
pip install -r requirements.txt
python stage_b3.py
```

The image is flashed from the phone with the debug build of the application:
`python ..\tools\ota_run.py RT12CR2_1.00.99_stageB3.bin` (details are given in docs/FIRMWARE.md). The recovery
image restores the stock code.
