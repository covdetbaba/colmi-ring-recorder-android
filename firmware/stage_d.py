"""
Stage D patch for RT12CR2 1.00.02: Stage B3 + C2 (always advertise after a disconnect) + a write filter
that keeps the chip setup while streaming.

The ring's own firmware switches the accelerometer between its stream, wake/gesture and power-down
setups every few seconds (state machine 0x832D2C and friends). While the app streams, each switch cost
a tick (about 5 % at 100 Hz). Stage C stopped the whole state machine and lost samples; Stage D lets
everything run and only drops the register writes that change the setup:

 * the register-write helper 0x831F7C (reg r0, value r1) gets a filter at its start: its 2nd and 3rd
   instructions (`ldr r5,=0x208CCC ; mov r6,r0`) become `bl FILTER`, which redoes them and returns;
 * while raw mode 4 is on (byte 0x209CE5 == 4) a write to CTRL1 (0x20), CTRL6 (0x25), FIFO_CTRL (0x2E)
   or WAKE_UP_THS (0x34) returns at once (result 0 = done), unless it comes from the raw-mode callback
   itself (saved return address inside 0x827E4A..0x827F40), which sets the stream up.
 * FILTER sits in the free part of the B3 trampoline area (0x827F88..0x827FBF, 56 bytes).

Writes RT12CR2_1.01.05_stageD.bin and RT12CR2_1.01.06_recovery.bin (stock code, higher counter).
"""
import hashlib, os, runpy, struct
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

here = os.path.dirname(os.path.abspath(__file__))
os.chdir(here)
B3 = runpy.run_path("stage_b3.py")
off, package, raw = B3["off"], B3["package"], B3["raw"]
b = bytearray(B3["b"])


def h(*xs): return b"".join(struct.pack("<H", x & 0xFFFF) for x in xs)


def bl(src, dst):
    o = ((dst - (src + 4)) >> 1) & 0x3FFFFF
    return struct.pack("<HH", 0xF000 | (o >> 11), 0xF800 | (o & 0x7FF))


def put(addr, new, old=None):
    o = off(addr)
    if old is not None:
        assert bytes(b[o:o + len(old)]) == old, f"{addr:#x}: found {bytes(b[o:o + len(old)]).hex()}, expected {old.hex()}"
    b[o:o + len(new)] = new


#C2: always advertise after a disconnect
put(0x82CBEC, h(0xBF00), bytes.fromhex("04d1"))

#D: write filter
F, F_END = 0x827F88, 0x827FC0
CB_START, CB_LEN = 0x827E4A, 0x827F40 - 0x827E4A
assert bytes(b[off(F):off(F_END)]) == h(0xBF00) * ((F_END - F) // 2), "filter area is not free"
LIT = {"raw": 0x00209CE5, "cb": CB_START, "mutex": 0x00208CCC}
BNE, BEQ, BLO = 1, 0, 3
PROG = [
    ("ldr_lit", 5, "raw"),                   #r5 = &raw-mode byte
    (0x782D,),                               #ldrb r5,[r5]
    (0x2D04,),                               #cmp r5,#4
    ("b", BNE, "pass"),                      #not streaming: write as usual
    (0x9D05,),                               #ldr r5,[sp,#20]   (the helper's caller)
    ("ldr_lit", 6, "cb"),                    #r6 = callback start
    (0x1BAD,),                               #subs r5,r5,r6
    (0x2D00 | CB_LEN,),                      #cmp r5,#len
    ("b", BLO, "pass"),                      #the raw-mode callback: write
    (0x2820,), ("b", BEQ, "block"),          #CTRL1
    (0x2825,), ("b", BEQ, "block"),          #CTRL6
    (0x282E,), ("b", BEQ, "block"),          #FIFO_CTRL
    (0x2834,), ("b", BEQ, "block"),          #WAKE_UP_THS
    "pass",
    ("ldr_lit", 5, "mutex"),                 #the two instructions the bl replaced
    (0x4606,),                               #mov r6,r0
    (0x4770,),                               #bx lr  (back into the helper)
    "block",
    (0x2000,),                               #movs r0,#0
    (0xBD7C,),                               #pop {r2,r3,r4,r5,r6,pc}: the helper's own epilogue, back to its caller
]
n_instr = sum(1 for p in PROG if not isinstance(p, str))


def assemble():
    labels = {}
    for _ in range(2):
        a, out = F, []
        lit_base = F + 2 * n_instr
        assert lit_base % 4 == 0, hex(lit_base)
        lits = {k: lit_base + 4 * i for i, k in enumerate(LIT)}
        for item in PROG:
            if isinstance(item, str):
                labels[item] = a
                continue
            if item[0] == "ldr_lit":
                w = 0x4800 | item[1] << 8 | ((lits[item[2]] - ((a + 4) & ~3)) >> 2)
            elif item[0] == "b":
                t = labels.get(item[2], a + 4)
                w = 0xD000 | item[1] << 8 | (((t - (a + 4)) >> 1) & 0xFF)
            else:
                w = item[0]
            out.append(w)
            a += 2
    return h(*out) + b"".join(struct.pack("<I", v) for v in LIT.values()), labels


blob, labels = assemble()
assert F + len(blob) <= F_END, f"filter too long: {len(blob)} of {F_END - F}"
put(F, blob)
put(0x831F7E, bl(0x831F7E, F), bytes.fromhex("b04d0646"))       #ldr r5,[pc,#0x2c0] ; mov r6,r0
assert struct.unpack_from("<I", b, off(0x832240))[0] == 0x00208CCC

changed = [i for i in range(0x450, len(b)) if b[i] != B3["b"][i]]
allowed = (set(range(off(F), off(F_END))) | set(range(off(0x82CBEC), off(0x82CBEE)))
           | set(range(off(0x831F7E), off(0x831F82))))
assert all(i in allowed for i in changed), [hex(i) for i in changed if i not in allowed]

md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
print(f"filter: {len(blob)} of {F_END - F} bytes, labels", {k: hex(v) for k, v in labels.items()})
for a0, n in ((F, 2 * n_instr), (0x831F7C, 8), (0x82CBE6, 12)):
    for i in md.disasm(bytes(b[off(a0):off(a0) + n]), a0):
        note = ""
        if i.mnemonic == "ldr" and "pc" in i.op_str:
            lit = ((i.address + 4) & ~3) + int(i.op_str.split("#")[1].rstrip("]"), 0)
            note = f"   ; [{lit:08x}] = {struct.unpack_from('<I', b, off(lit))[0]:#010x}"
        print(f"   {i.address:08x}: {i.bytes.hex():<9} {i.mnemonic} {i.op_str}{note}")
img = package(bytearray(b), b"1.01.05", 0x110041)
rec = package(bytearray(raw), b"1.01.06", 0x120041)
for n, x in (("RT12CR2_1.01.05_stageD.bin", img), ("RT12CR2_1.01.06_recovery.bin", rec)):
    open(n, "wb").write(x)
    print(f"{n}: sha256 {hashlib.sha256(x).hexdigest()}, counter {struct.unpack_from('<I', x, 0xB0)[0]:#x}")
