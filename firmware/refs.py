"""List instructions that load a given 32-bit literal (pc-relative ldr), with the enclosing function start."""
import sys, struct, re
B = open("RT12CR2_1.00.02_260929.bin", "rb").read()
FILE0, BASE = 0x50, 0x00826000
targets = [int(t, 16) for t in sys.argv[1:]]
lines = open("listing.txt").read().splitlines()
last_push = None
for ln in lines:
    a, rest = ln.split(":", 1)
    addr = int(a, 16)
    if " push " in rest and "lr" in rest: last_push = addr
    m = re.search(r"ldr\s+r\d+, \[pc, #(0x[0-9a-f]+|\d+)\]", rest)
    if not m: continue
    lit = ((addr + 4) & ~3) + int(m.group(1), 0)
    o = lit - BASE + FILE0
    if 0 <= o < len(B) - 3:
        v = struct.unpack_from("<I", B, o)[0]
        if v in targets:
            print(f"{addr:08x} (fn {last_push:08x})  loads {v:#010x}")
