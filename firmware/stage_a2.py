"""
Stage A2 patch for RT12CR2 1.00.02: stream EVERY buffered 25 Hz accelerometer sample exactly once.

Stage A (1.00.91) sent the newest 8 samples per tick and lost 24 of 32 each time the firmware let the
FIFO fill for ~1.3 s. A2 remembers how far it has sent (1 byte at 0x00209CE7: raw-mode state byte 3,
used by the stock code only as the A1 07 mode counter) and sends every new complete pair:

  every 200 ms tick:
    if accelerometer active: drain the chip FIFO into the ring buffer (as the stock code does)
    Wa   = write offset rounded down to a whole pair (12 bytes; 492 = 41 pairs, so pairs never wrap)
    rem  = Wa - 2*state (mod 492);  > 240 bytes (20 pairs) can only be stale memory -> last 48 bytes
    for each pair from Wa-rem: A1 14 off/2 <12 raw little-endian bytes: x1 y1 z1 x2 y2 z2> checksum
    state = Wa/2
Writes RT12CR2_1.00.93_stageA2.bin and RT12CR2_1.00.94_recovery.bin (stock code, higher counter).
"""
import hashlib, struct
from thumb import (Asm, off, STOCK, STOCK_SHA, DRAIN, CHECKSUM, SEND, RESUME, RING,
                   R1_START, R1_END, R2_START, R2_END, TIMER_INSN)
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

STATE = 0x00209CE7

r1 = Asm(R1_START)
r1.op("push", [4, 5, 7])
r1.op("ldr_lit", 4, "ring")
r1.op("ldrb", 0, 4, 1); r1.op("cmp_i", 0, 0); r1.op("beq", "nodrain")
r1.op("bl", DRAIN)
r1.label("nodrain")
r1.op("movs", 6, 246); r1.op("lsls", 6, 6, 1)          # r6 = 492 (callee-saved; set back to 0 at the end)
r1.op("ldrh", 0, 4, 8)                                  # W
r1.op("lsrs", 1, 0, 1); r1.op("lsls", 1, 1, 31)          # W/2 odd <=> W mod 12 == 6
r1.op("beq", "even"); r1.op("subs_i", 0, 6)
r1.label("even")                                        # r0 = Wa
r1.op("ldr_lit", 1, "state"); r1.op("ldrb", 5, 1, 0); r1.op("lsls", 5, 5, 1)    # r5 = start = 2*state
r1.op("subs_r", 7, 0, 5); r1.op("bpl", "p1"); r1.op("adds_r", 7, 7, 6)
r1.label("p1")                                          # r7 = rem
r1.op("cmp_i", 7, 240); r1.op("bls", "p2"); r1.op("movs", 7, 48)
r1.label("p2")
r1.op("subs_r", 5, 0, 7); r1.op("bpl", "p3"); r1.op("adds_r", 5, 5, 6)
r1.label("p3")                                          # r5 = Wa - rem
r1.op("lsrs", 0, 0, 1); r1.op("strb", 0, 1, 0)           # state = Wa/2
r1.op("cmp_i", 7, 0); r1.op("beq", "done")
r1.op("b", "loop")

r2 = Asm(R2_START)
r2.label("loop")
r2.op("add_sp", 0, 16)
r2.op("movs", 1, 0xA1); r2.op("strb", 1, 0, 0)
r2.op("movs", 1, 0x14); r2.op("strb", 1, 0, 1)
r2.op("lsrs", 1, 5, 1); r2.op("strb", 1, 0, 2)
r2.op("adds_i", 0, 3)
r2.op("adds_r", 2, 4, 5); r2.op("adds_i", 2, 12)        # src = ring + 12 + off
r2.op("movs", 3, 0)
r2.label("cl")
r2.op("ldrb_r", 1, 2, 3); r2.op("strb_r", 1, 0, 3)
r2.op("adds_i", 3, 1); r2.op("cmp_i", 3, 12); r2.op("blo", "cl")
r2.op("add_sp", 0, 16); r2.op("movs", 1, 15); r2.op("bl", CHECKSUM)
r2.op("add_sp", 1, 16); r2.op("strb", 0, 1, 15)
r2.op("add_sp", 0, 16); r2.op("bl", SEND)
r2.op("adds_i", 5, 12); r2.op("cmp_r", 5, 6); r2.op("bne", "nw"); r2.op("movs", 5, 0)
r2.label("nw")
r2.op("subs_i", 7, 12); r2.op("bgt", "loop")
r2.label("done")
r2.op("pop", [4, 5, 7])
r2.op("movs", 6, 0)
r2.op("b", RESUME)
r2.op("align4")
r2.label("ring"); r2.op("word", RING)
r2.label("state"); r2.op("word", STATE)

r1.layout(); r2.layout()
ext = {"loop": r2.labels["loop"], "done": r2.labels["done"], "ring": r2.labels["ring"], "state": r2.labels["state"]}
code1 = r1.encode(ext); code2 = r2.encode(ext)
assert R1_START + len(code1) <= R1_END, f"region 1 too long: {len(code1)}"
assert R2_START + len(code2) <= R2_END, f"region 2 too long: {len(code2)}"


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
assert b[off(TIMER_INSN):off(TIMER_INSN) + 2] == bytes([0x7D, 0x22])
assert b[off(R1_START):off(R1_START) + 4] == bytes([0x00, 0x26, 0x69, 0x46])
assert b[off(0x827F3C):off(0x827F3C) + 2] == bytes([0x18, 0xE0])
assert b[off(0x827FBC):off(0x827FC4)] == bytes.fromhex("05f042ff00f0f5fe")
b[off(TIMER_INSN)] = 0x19
b[off(R1_START):off(R1_START) + len(code1)] = code1
for a in range(R1_START + len(code1), R1_END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])
b[off(R2_START):off(R2_START) + len(code2)] = code2
for a in range(R2_START + len(code2), R2_END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])
changed = [i for i in range(0x450, len(b)) if b[i] != raw[i]]
ok = {off(TIMER_INSN)} | set(range(off(R1_START), off(R1_END))) | set(range(off(R2_START), off(R2_END)))
assert all(i in ok for i in changed), [hex(i) for i in changed if i not in ok]

print(f"region 1: {len(code1)} of {R1_END - R1_START} bytes, region 2: {len(code2)} of {R2_END - R2_START} bytes")
print("region 1:"); disasm(b, R1_START, R1_END)
print("region 2:"); disasm(b, R2_START, R2_END)
a = package(bytearray(b), b"1.00.93", 0x50041)
open("RT12CR2_1.00.93_stageA2.bin", "wb").write(a)
r = package(bytearray(raw), b"1.00.94", 0x60041)
open("RT12CR2_1.00.94_recovery.bin", "wb").write(r)
for n, x in (("RT12CR2_1.00.93_stageA2.bin", a), ("RT12CR2_1.00.94_recovery.bin", r)):
    print(f"{n}: sha256 {hashlib.sha256(x).hexdigest()}, crc {struct.unpack_from('<H', x, 0x56)[0]:#06x}, counter {struct.unpack_from('<I', x, 0xB0)[0]:#x}")
