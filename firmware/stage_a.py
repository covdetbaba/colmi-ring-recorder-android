"""
Stage A patch for RT12CR2 1.00.02: stream every buffered 25 Hz accelerometer sample.

Writes RT12CR2_1.00.91_stageA.bin (patched) and RT12CR2_1.00.92_recovery.bin (stock code, higher counter).

Patch (ARMv6-M Thumb only, the instruction set the firmware itself uses):
 * 0x0082829A  movs r2,#0x7d -> movs r2,#0x19   raw-mode timer 1000 ms -> 200 ms
 * 0x00827EFE  the callback's A1 03 block is replaced (region 1, up to the literal pool at 0x827F40,
   continued in region 2 = the old A1 03 send + A1 05 block, 0x827F70..0x827FBF). Each tick:
     if accelerometer active ([0x20BE01] != 0): drain the chip FIFO into the RAM ring buffer (0x008324F4,
     as the stock code does before reading it); then send the 8 newest samples, 2 per packet:
       A1 13 off/2 x1h x1l y1h y1l z1h z1l x2h x2l y2h y2l z2h z2l checksum
     off = byte offset of the first sample in the 492-byte ring buffer (slot = off/6, so off/2 = 3*slot);
     the app de-duplicates by slot. Then continue at 0x827FC0 (the stock end-of-tick logic), r6 = 0.
Nothing outside raw mode changes.
"""
import hashlib, struct
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

STOCK = "RT12CR2_1.00.02_260929.bin"
STOCK_SHA = "100983a2de04475c96f13839493decc9cf247935da792f24dec27c5e188fa0c3"
FILE0, BASE = 0x50, 0x00826000
def off(a): return a - BASE + FILE0

DRAIN, CHECKSUM, SEND, RESUME = 0x008324F4, 0x00829FE8, 0x0082DE44, 0x00827FC0
RING = 0x0020BE00
R1_START, R1_END = 0x00827EFE, 0x00827F40           # exclusive end (literal pool follows)
R2_START, R2_END = 0x00827F70, 0x00827FC0
TIMER_INSN = 0x0082829A

# ---------------------------------------------------------------- tiny ARMv6-M Thumb assembler
COND = {"eq": 0, "ne": 1, "lo": 3, "pl": 5}
def reglist(regs): return sum(1 << r for r in regs)

class Asm:
    def __init__(self, start):
        self.start = start; self.items = []; self.labels = {}
    def label(self, n): self.items.append(("label", n))
    def op(self, *a): self.items.append(a)
    def size(self, it, addr):
        k = it[0]
        if k == "label": return 0
        if k in ("bl",): return 4
        if k == "align4": return (-addr) % 4
        if k == "word": return 4
        return 2
    def layout(self):
        addr = self.start
        for it in self.items:
            if it[0] == "label": self.labels[it[1]] = addr
            addr += self.size(it, addr)
        return addr
    def encode(self, ext):
        lab = dict(ext); lab.update(self.labels)
        out = bytearray(); addr = self.start
        def T(x): return lab[x] if isinstance(x, str) else x
        for it in self.items:
            k = it[0]
            if k == "label": continue
            if k == "align4":
                out += b"\x00\xbf"[: (-addr) % 4] if (-addr) % 4 else b""; addr += (-addr) % 4 if False else 0
                pad = (-(self.start + len(out))) % 4
                out += bytes([0x00, 0xBF])[:pad] if pad else b""
                addr = self.start + len(out); continue
            if k == "word":
                out += struct.pack("<I", it[1]); addr += 4; continue
            if k == "bl":
                d = T(it[1]) - (addr + 4); assert -(1 << 24) <= d < (1 << 24) and d % 2 == 0
                s = (d >> 24) & 1; i1 = (d >> 23) & 1; i2 = (d >> 22) & 1
                j1 = (~(i1 ^ s)) & 1; j2 = (~(i2 ^ s)) & 1
                imm10 = (d >> 12) & 0x3FF; imm11 = (d >> 1) & 0x7FF
                out += struct.pack("<HH", 0xF000 | s << 10 | imm10, 0xD000 | j1 << 13 | j2 << 11 | imm11)
                addr += 4; continue
            if k == "b":
                d = (T(it[1]) - (addr + 4)) // 2; assert -1024 <= d < 1024; h = 0xE000 | (d & 0x7FF)
            elif k in ("beq", "bne", "blo", "bpl"):
                d = (T(it[1]) - (addr + 4)) // 2; assert -128 <= d < 128, (k, d); h = 0xD000 | COND[k[1:]] << 8 | (d & 0xFF)
            elif k == "push": h = 0xB400 | reglist(it[1])
            elif k == "pop": h = 0xBC00 | reglist(it[1])
            elif k == "ldr_lit":
                d = T(it[2]) - ((addr + 4) & ~3); assert 0 <= d <= 1020 and d % 4 == 0; h = 0x4800 | it[1] << 8 | d // 4
            elif k == "ldrb": assert 0 <= it[3] < 32; h = 0x7800 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "strb": assert 0 <= it[3] < 32; h = 0x7000 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "ldrh": assert it[3] % 2 == 0 and it[3] < 64; h = 0x8800 | (it[3] // 2) << 6 | it[2] << 3 | it[1]
            elif k == "cmp_i": h = 0x2800 | it[1] << 8 | it[2]
            elif k == "cmp_r": h = 0x4280 | it[2] << 3 | it[1]
            elif k == "movs": h = 0x2000 | it[1] << 8 | it[2]
            elif k == "adds_i": h = 0x3000 | it[1] << 8 | it[2]
            elif k == "subs_i": h = 0x3800 | it[1] << 8 | it[2]
            elif k == "adds_r": h = 0x1800 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "subs_r": h = 0x1A00 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "lsrs": h = 0x0800 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "lsls": h = 0x0000 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "add_sp": assert it[2] % 4 == 0; h = 0xA800 | it[1] << 8 | it[2] // 4
            elif k == "bx_lr": h = 0x4770
            elif k == "nop": h = 0xBF00
            else: raise ValueError(k)
            out += struct.pack("<H", h); addr += 2
        return bytes(out)

# ---------------------------------------------------------------- the patch
r1 = Asm(R1_START)
r1.op("push", [4, 5, 7])                 # keep the caller's r4 r5 r7; its packet buffer is now sp+16
r1.op("ldr_lit", 4, "ring")              # r4 = ring buffer struct
r1.op("ldrb", 0, 4, 1)                   # accelerometer active?
r1.op("cmp_i", 0, 0)
r1.op("beq", "nodrain")
r1.op("bl", DRAIN)                       # FIFO -> ring buffer (stock does this before reading)
r1.label("nodrain")
r1.op("ldrh", 5, 4, 8)                   # r5 = write offset (bytes)
r1.op("subs_i", 5, 48)                   # 8 samples back
r1.op("bpl", "ok1")
r1.op("movs", 1, 246); r1.op("lsls", 1, 1, 1); r1.op("adds_r", 5, 5, 1)   # += 492
r1.label("ok1")
r1.op("movs", 7, 4)                      # 4 packets
r1.label("loop")
r1.op("add_sp", 0, 16)
r1.op("movs", 1, 0xA1); r1.op("strb", 1, 0, 0)
r1.op("movs", 1, 0x13); r1.op("strb", 1, 0, 1)
r1.op("lsrs", 1, 5, 1); r1.op("strb", 1, 0, 2)          # off/2
r1.op("adds_i", 0, 3); r1.op("bl", "copy")
r1.op("add_sp", 0, 16); r1.op("adds_i", 0, 9); r1.op("bl", "copy")
r1.op("b", "cont")

r2 = Asm(R2_START)
r2.label("cont")
r2.op("add_sp", 0, 16); r2.op("movs", 1, 15); r2.op("bl", CHECKSUM)
r2.op("add_sp", 1, 16); r2.op("strb", 0, 1, 15)
r2.op("add_sp", 0, 16); r2.op("bl", SEND)
r2.op("subs_i", 7, 1)
r2.op("bne", "loop")
r2.op("pop", [4, 5, 7])
r2.op("movs", 6, 0)                      # the stock code after this expects r6 = 0
r2.op("b", RESUME)
r2.label("copy")                         # r0 = dest (6 bytes), r4 = ring, r5 = offset; advances r5
r2.op("adds_r", 2, 4, 5)
for dst, src in enumerate((13, 12, 15, 14, 17, 16)):     # x hi, x lo, y hi, y lo, z hi, z lo
    r2.op("ldrb", 3, 2, src); r2.op("strb", 3, 0, dst)
r2.op("adds_i", 5, 6)
r2.op("movs", 1, 246); r2.op("lsls", 1, 1, 1)
r2.op("cmp_r", 5, 1)
r2.op("blo", "wrapped")
r2.op("subs_r", 5, 5, 1)
r2.label("wrapped")
r2.op("bx_lr")
r2.op("align4")
r2.label("ring"); r2.op("word", RING)

end1 = r1.layout(); end2 = r2.layout()
ext = {"copy": r2.labels["copy"], "cont": r2.labels["cont"], "ring": r2.labels["ring"], "loop": r1.labels["loop"]}
code1 = r1.encode(ext); code2 = r2.encode(ext)
assert R1_START + len(code1) <= R1_END, hex(R1_START + len(code1))
assert R2_START + len(code2) <= R2_END, hex(R2_START + len(code2))


def crc16_arc(d):
    c = 0
    for x in d:
        c ^= x
        for _ in range(8): c = (c >> 1) ^ (0xA001 if c & 1 else 0)
    return c


def package(b, ver, counter):
    places = [i for i in range(len(b)) if b[i:i + 7] == b"1.00.02"]
    assert places == [0x18, 0x1428, 0x1F9C, 0x79CC, 0x93E4], places
    for i in places: b[i:i + 7] = ver
    assert struct.unpack_from("<H", b, 0x52)[0] == 0x0981 and struct.unpack_from("<I", b, 0xB0)[0] == 0x1041
    struct.pack_into("<H", b, 0x52, 0x0901)
    struct.pack_into("<I", b, 0xB0, counter)
    struct.pack_into("<H", b, 0x56, crc16_arc(b[0x450:]))
    struct.pack_into("<I", b, 0x0C, sum(b[0x50:]) & 0xFFFFFFFF)
    return b


def disasm(b, start, end):
    md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
    for i in md.disasm(bytes(b[off(start):off(end)]), start):
        print(f"   {i.address:08x}: {i.bytes.hex():<9} {i.mnemonic} {i.op_str}")


raw = open(STOCK, "rb").read()
assert hashlib.sha256(raw).hexdigest() == STOCK_SHA
b = bytearray(raw)
# original bytes we replace must be exactly what we analysed
assert b[off(TIMER_INSN):off(TIMER_INSN) + 2] == bytes([0x7D, 0x22]), "timer insn"
assert b[off(R1_START):off(R1_START) + 4] == bytes([0x00, 0x26, 0x69, 0x46]), "movs r6,#0 ; mov r1,sp"
assert b[off(0x827F3C):off(0x827F3C) + 2] == bytes([0x18, 0xE0]), "b 0x827f70"
assert b[off(0x827FBC):off(0x827FC4)] == bytes.fromhex("05f042ff") + bytes.fromhex("00f0f5fe"), "send / bl 0x828dae"
b[off(TIMER_INSN)] = 0x19
b[off(R1_START):off(R1_START) + len(code1)] = code1
for a in range(R1_START + len(code1), R1_END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])     # nop fill
b[off(R2_START):off(R2_START) + len(code2)] = code2
for a in range(R2_START + len(code2), R2_END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])

# nothing else in the code may change
changed = [i for i in range(0x450, len(b)) if b[i] != raw[i]]
ok = set(range(off(TIMER_INSN), off(TIMER_INSN) + 1)) | set(range(off(R1_START), off(R1_END))) | set(range(off(R2_START), off(R2_END)))
assert all(i in ok for i in changed), [hex(i) for i in changed if i not in ok]

print(f"region 1: {len(code1)} of {R1_END - R1_START} bytes, region 2: {len(code2)} of {R2_END - R2_START} bytes")
print("timer:"); disasm(b, 0x828298, 0x8282A8)
print("region 1:"); disasm(b, R1_START, R1_END)
print("region 2:"); disasm(b, R2_START, R2_END)

a = package(bytearray(b), b"1.00.91", 0x30041)
open("RT12CR2_1.00.91_stageA.bin", "wb").write(a)
r = package(bytearray(raw), b"1.00.92", 0x40041)
open("RT12CR2_1.00.92_recovery.bin", "wb").write(r)
for n, x in (("RT12CR2_1.00.91_stageA.bin", a), ("RT12CR2_1.00.92_recovery.bin", r)):
    print(f"{n}: {len(x)} bytes, sha256 {hashlib.sha256(x).hexdigest()}, crc {struct.unpack_from('<H', x, 0x56)[0]:#06x}, counter {struct.unpack_from('<I', x, 0xB0)[0]:#x}")
