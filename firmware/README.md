# Firmware patch builders for the COLMI Ring 2 (RT12CR2 1.00.02)

Full story, addresses, test results and all image hashes: [../docs/FIRMWARE.md](../docs/FIRMWARE.md).

> Flashing modified firmware can make a ring unusable. These images were tested on one ring only.

The vendor's stock file is not in this repository. Copy `RT12CR2_1.00.02_260929.bin` (139148 bytes,
SHA-256 `100983a2...0c3`, from the QRing app's `files/dfu/` folder on the phone) into this folder.
Every builder checks the hash and stops on any other file. Git ignores `*.bin`.

| Script | Writes | What it is |
|---|---|---|
| `package.py stage0` | `RT12CR2_1.00.90_stage0.bin` | stock code, repackaged (proves the update path) |
| `stage_a.py` | `1.00.91_stageA`, `1.00.92_recovery` | 25 Hz, newest 8 samples per 200 ms tick (`A1 13`) |
| `stage_a2.py` | `1.00.93_stageA2`, `1.00.94_recovery` | 25 Hz, every sample once (`A1 14`) |
| `stage_b.py` | `1.00.97_stageB2`, `1.00.98_recovery` | 100 Hz (`A1 16/17`) |
| `stage_b3.py` | `1.00.99_stageB3`, `1.01.00_recovery` | rate chosen by the app: 12.5/25/50/100 Hz (current) |

Helpers: `thumb.py` (addresses and a small ARMv6-M Thumb assembler, imported by the builders),
`disasm.py <bin> <out.txt>` (full disassembly), `fn.py` (one function), `refs.py` (uses of a constant,
reads `listing.txt` from `disasm.py`).

```powershell
pip install -r requirements.txt
python stage_b3.py
```

Flash from the phone with the debug app: `python ..\tools\ota_run.py RT12CR2_1.00.99_stageB3.bin`
(details in docs/FIRMWARE.md). The recovery image goes back to stock code.
