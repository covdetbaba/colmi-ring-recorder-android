"""
Stage B patch for RT12CR2 1.00.02: stream the accelerometer at 100 Hz.

Replaces the body of the raw-mode timer callback (0x00827E4A .. 0x00827F3F, before the literal pool
that other functions share). Each 200 ms tick:
  0. write WAKE_UP_THS (0x34) = 0x01 with the firmware's locked I2C helper. This keeps the chip's own sleep
     feature (SLEEP_ON, bit 6) off and keeps the firmware's wake threshold.
  1. read the chip's CTRL1. If it is not our 0x54, the firmware changed the chip setup since the last
     tick (wake mode or its own 25 Hz setup): this tick's samples are marked foreign (A1 17), and
  2. only then write CTRL6 = 0x50 (+-4 g, bandwidth ODR/4 as stock), FIFO_CTRL = 0xDF (continuous, stock)
     and CTRL1 = 0x54 (100 Hz, high-performance 14-bit) with the firmware's own locked I2C helpers.
  3. drain the chip FIFO into the RAM ring buffer (firmware routine), then send every new whole pair once
     (state byte 0x00209CE7 as in A2): A1 16 off/2 <12 raw little-endian bytes> cs, or A1 17 if foreign.
  4. load r4 r5 r6 r7 as the stock end-of-tick code expects and continue there (0x00827FC0).
The 5 Hz PPG/SpO2 packets (A1 01/02) and the unknown A1 05 are no longer sent in raw mode.
Timer stays at 200 ms (0x19 << 3). About 20 samples = 10 packets per tick.
Writes RT12CR2_1.00.97_stageB2.bin and RT12CR2_1.00.98_recovery.bin (stock code, higher counter).
(B, 1.00.95, lacked step 0: the chip slept at 12.5 Hz whenever motion was small.)
"""
import hashlib, struct
from thumb import Asm, off, STOCK, STOCK_SHA, DRAIN, CHECKSUM, SEND, RESUME, RING, TIMER_INSN
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

STATE = 0x00209CE7
LIS_READ, LIS_WRITE = 0x00831F48, 0x00831F7C          #(reg, buf, len) / (reg, value); both take the I2C mutex
CTRL1_OURS, CTRL6_OURS = 0x54, 0x50
START, END = 0x00827E4A, 0x00827F40                   #callback body after "push {r4-r7,lr}; sub sp,#0x24"
POOL_209CE9, POOL_2089D0 = 0x00827F40, 0x00827F44     #existing literals (shared pool, untouched)

c = Asm(START)
#0. keep the chip's own sleep feature off (SLEEP_ON, bit 6 of WAKE_UP_THS 0x34): the firmware's wake setup
#   turns it on (0x41), and then the chip drops itself to 12.5 Hz whenever motion is small, with CTRL1
#   still reading 100 Hz. 0x01 keeps the firmware's wake threshold. Not part of the data path: safe every tick.
c.op("movs", 1, 0x01); c.op("movs", 0, 0x34); c.op("bl", LIS_WRITE)
#1. what setup is the chip in?
c.op("movs", 2, 1); c.op("mov_sp", 1); c.op("movs", 0, 0x20); c.op("bl", LIS_READ)     #CTRL1 -> [sp]
c.op("mov_sp", 0); c.op("ldrb", 0, 0, 0)
c.op("movs", 1, 0x16); c.op("str_sp", 1, 0x14)                                         #subtype: our setup
c.op("cmp_i", 0, CTRL1_OURS); c.op("beq", "configured")
#2. the firmware changed the chip: mark this tick foreign and put our setup back (only then: writing
#   CTRL1 when nothing changed could restart the chip's filter and leave a glitch every tick)
c.op("movs", 1, 0x17); c.op("str_sp", 1, 0x14)
c.op("movs", 1, CTRL6_OURS); c.op("movs", 0, 0x25); c.op("bl", LIS_WRITE)
c.op("movs", 1, 0xDF); c.op("movs", 0, 0x2E); c.op("bl", LIS_WRITE)                     #FIFO continuous (stock value)
c.op("movs", 1, CTRL1_OURS); c.op("movs", 0, 0x20); c.op("bl", LIS_WRITE)
c.label("configured")
#3. drain and send every new whole pair (as Stage A2)
c.op("bl", DRAIN)
c.op("ldr_lit", 4, "ring")
c.op("movs", 6, 246); c.op("lsls", 6, 6, 1)                                            #492
c.op("ldrh", 0, 4, 8)
c.op("lsrs", 1, 0, 1); c.op("lsls", 1, 1, 31); c.op("beq", "even"); c.op("subs_i", 0, 6)
c.label("even")
c.op("ldr_lit", 1, "state"); c.op("ldrb", 5, 1, 0); c.op("lsls", 5, 5, 1)
c.op("subs_r", 7, 0, 5); c.op("bpl", "p1"); c.op("adds_r", 7, 7, 6)
c.label("p1")
c.op("cmp_i", 7, 240); c.op("bls", "p2"); c.op("movs", 7, 48)
c.label("p2")
c.op("subs_r", 5, 0, 7); c.op("bpl", "p3"); c.op("adds_r", 5, 5, 6)
c.label("p3")
c.op("lsrs", 0, 0, 1); c.op("strb", 0, 1, 0)
c.op("cmp_i", 7, 0); c.op("beq", "done")
c.label("loop")
c.op("add_sp", 0, 4)
c.op("movs", 1, 0xA1); c.op("strb", 1, 0, 0)
c.op("ldr_sp", 1, 0x14); c.op("strb", 1, 0, 1)
c.op("lsrs", 1, 5, 1); c.op("strb", 1, 0, 2)
c.op("adds_i", 0, 3)
c.op("adds_r", 2, 4, 5); c.op("adds_i", 2, 12); c.op("movs", 3, 0)
c.label("cl")
c.op("ldrb_r", 1, 2, 3); c.op("strb_r", 1, 0, 3); c.op("adds_i", 3, 1); c.op("cmp_i", 3, 12); c.op("blo", "cl")
c.op("add_sp", 0, 4); c.op("movs", 1, 15); c.op("bl", CHECKSUM)
c.op("add_sp", 1, 4); c.op("strb", 0, 1, 15)
c.op("add_sp", 0, 4); c.op("bl", SEND)
c.op("adds_i", 5, 12); c.op("cmp_r", 5, 6); c.op("bne", "nw"); c.op("movs", 5, 0)
c.label("nw")
c.op("subs_i", 7, 12); c.op("bgt", "loop")
#4. registers for the stock end-of-tick code: r5 = raw state 0x209CE4, r7 = 0x2089D0, r4 = r7 + 0x40, r6 = 0
c.label("done")
c.op("ldr_lit", 5, "pool_209ce9"); c.op("subs_i", 5, 5)
c.op("ldr_lit", 7, "pool_2089d0")
c.op("lsls", 4, 7, 0); c.op("adds_i", 4, 0x40)
c.op("movs", 6, 0)
c.op("b", RESUME)
c.op("align4")
c.label("ring"); c.op("word", RING)
c.label("state"); c.op("word", STATE)

c.layout()
code = c.encode({"pool_209ce9": POOL_209CE9, "pool_2089d0": POOL_2089D0})
assert START + len(code) <= END, f"too long: {len(code)} of {END - START}"


def crc16_arc(d):
    x = 0
    for v in d:
        x ^= v
        for _ in range(8): x = (x >> 1) ^ (0xA001 if x & 1 else 0)
    return x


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


raw = open(STOCK, "rb").read()
assert hashlib.sha256(raw).hexdigest() == STOCK_SHA
b = bytearray(raw)
#what we replace must be the stock callback body we analysed
assert b[off(0x827E46):off(0x827E4C)] == bytes.fromhex("f0b589b00020"), b[off(0x827E46):off(0x827E4C)].hex()
assert b[off(TIMER_INSN):off(TIMER_INSN) + 2] == bytes([0x7D, 0x22])
assert struct.unpack_from("<I", b, off(POOL_209CE9))[0] == 0x00209CE9 and struct.unpack_from("<I", b, off(POOL_2089D0))[0] == 0x002089D0
assert b[off(0x827FC0):off(0x827FC4)] == bytes.fromhex("00f0f5fe")
b[off(TIMER_INSN)] = 0x19
b[off(START):off(START) + len(code)] = code
for a in range(START + len(code), END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])
changed = [i for i in range(0x450, len(b)) if b[i] != raw[i]]
ok = {off(TIMER_INSN)} | set(range(off(START), off(END)))
assert all(i in ok for i in changed), [hex(i) for i in changed if i not in ok]

print(f"callback body: {len(code)} of {END - START} bytes")
md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
for i in md.disasm(bytes(b[off(0x827E46):off(END)]), 0x827E46):
    print(f"   {i.address:08x}: {i.bytes.hex():<9} {i.mnemonic} {i.op_str}")
img = package(bytearray(b), b"1.00.97", 0x90041)
open("RT12CR2_1.00.97_stageB2.bin", "wb").write(img)
rec = package(bytearray(raw), b"1.00.98", 0xA0041)
open("RT12CR2_1.00.98_recovery.bin", "wb").write(rec)
for n, x in (("RT12CR2_1.00.97_stageB2.bin", img), ("RT12CR2_1.00.98_recovery.bin", rec)):
    print(f"{n}: sha256 {hashlib.sha256(x).hexdigest()}, counter {struct.unpack_from('<I', x, 0xB0)[0]:#x}")
