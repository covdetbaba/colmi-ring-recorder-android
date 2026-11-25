"""
Stage B3 patch for RT12CR2 1.00.02: like Stage B2, but the app chooses the rate.

The app starts the stream with A1 04 <CTRL1 code>: 0x24 = 12.5 Hz, 0x34 = 25 Hz, 0x44 = 50 Hz,
0x54 = 100 Hz (all high-performance 14-bit; bandwidth ODR/4). Anything else (e.g. the old A1 04 00)
means 100 Hz.
 * hook: the dispatcher's call to the A1 handler (0x0082C6AC) goes to a trampoline (in the old A1 03/05
   code at 0x00827F70, unreachable since Stage B) that, for subtype 4, stores packet[2] in raw-state
   byte 0x00209CE6 (unused in mode 4), then jumps on to the stock handler 0x00828104 unchanged.
 * callback (as B2): WAKE_UP_THS = 0x01; desired = byte 0x00209CE6 if it is a valid code, else 0x54;
   if CTRL1 != desired -> foreign tick (A1 17) and write CTRL6 0x50, FIFO_CTRL 0xDF, CTRL1 = desired;
   drain; send every new whole pair (A1 16).
Writes RT12CR2_1.00.99_stageB3.bin and RT12CR2_1.01.00_recovery.bin (stock code, higher counter).
"""
import hashlib, struct
from thumb import Asm, off, STOCK, STOCK_SHA, DRAIN, CHECKSUM, SEND, RESUME, RING, TIMER_INSN
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

STATE, RATE = 0x00209CE7, 0x00209CE6
LIS_READ, LIS_WRITE = 0x00831F48, 0x00831F7C
START, END = 0x00827E4A, 0x00827F40
POOL_209CE9, POOL_2089D0 = 0x00827F40, 0x00827F44
T_START, T_END = 0x00827F70, 0x00827FC0                 #trampoline: old A1 03/A1 05 code
DISPATCH_CALL, A1_HANDLER = 0x0082C6AC, 0x00828104

c = Asm(START)
c.op("movs", 1, 0x01); c.op("movs", 0, 0x34); c.op("bl", LIS_WRITE)                 #SLEEP_ON off
#desired CTRL1 from the start command, checked: low nibble 4 (HP mode) and 0x24..0x54, else 0x54
c.op("ldr_lit", 3, "rate"); c.op("ldrb", 3, 3, 0)
c.op("movs", 2, 0x0F); c.op("ands_r", 2, 3); c.op("cmp_i", 2, 4); c.op("bne", "dflt")
c.op("cmp_i", 3, 0x24); c.op("blo", "dflt"); c.op("cmp_i", 3, 0x54); c.op("bls", "okr")
c.label("dflt"); c.op("movs", 3, 0x54)
c.label("okr"); c.op("str_sp", 3, 0x18)
c.op("movs", 2, 1); c.op("mov_sp", 1); c.op("movs", 0, 0x20); c.op("bl", LIS_READ)  #CTRL1 -> [sp]
c.op("mov_sp", 0); c.op("ldrb", 0, 0, 0)
c.op("movs", 1, 0x16); c.op("str_sp", 1, 0x14)
c.op("ldr_sp", 1, 0x18); c.op("cmp_r", 0, 1); c.op("beq", "configured")
c.op("movs", 1, 0x17); c.op("str_sp", 1, 0x14)
c.op("movs", 1, 0x50); c.op("movs", 0, 0x25); c.op("bl", LIS_WRITE)
c.op("movs", 1, 0xDF); c.op("movs", 0, 0x2E); c.op("bl", LIS_WRITE)
c.op("ldr_sp", 1, 0x18); c.op("movs", 0, 0x20); c.op("bl", LIS_WRITE)
c.label("configured")
c.op("bl", DRAIN)
c.op("ldr_lit", 4, "ring")
c.op("movs", 6, 246); c.op("lsls", 6, 6, 1)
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
c.label("done")
c.op("ldr_lit", 5, "pool_209ce9"); c.op("subs_i", 5, 5)
c.op("ldr_lit", 7, "pool_2089d0")
c.op("lsls", 4, 7, 0); c.op("adds_i", 4, 0x40)
c.op("movs", 6, 0)
c.op("b", RESUME)
c.op("align4")
c.label("ring"); c.op("word", RING)
c.label("state"); c.op("word", STATE)
c.label("rate"); c.op("word", RATE)

t = Asm(T_START)                                         #trampoline (r0 = command packet, lr = dispatcher)
t.op("ldrb", 1, 0, 1); t.op("cmp_i", 1, 4); t.op("bne", "go")
t.op("ldrb", 1, 0, 2); t.op("ldr_lit", 2, "rate_t"); t.op("strb", 1, 2, 0)
t.label("go")
t.op("ldr_lit", 1, "handler"); t.op("bx_r", 1)          #jump (lr untouched): the handler returns to the dispatcher
t.op("align4")
t.label("rate_t"); t.op("word", RATE)
t.label("handler"); t.op("word", A1_HANDLER | 1)

c.layout(); t.layout()
code = c.encode({"pool_209ce9": POOL_209CE9, "pool_2089d0": POOL_2089D0})
tcode = t.encode({})
assert START + len(code) <= END, f"callback too long: {len(code)} of {END - START}"
assert T_START + len(tcode) <= T_END, f"trampoline too long: {len(tcode)}"
hook = Asm(DISPATCH_CALL); hook.op("bl", T_START); hook.layout(); hookcode = hook.encode({})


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
assert b[off(0x827E46):off(0x827E4C)] == bytes.fromhex("f0b589b00020")
assert b[off(TIMER_INSN):off(TIMER_INSN) + 2] == bytes([0x7D, 0x22])
assert struct.unpack_from("<I", b, off(POOL_209CE9))[0] == 0x00209CE9 and struct.unpack_from("<I", b, off(POOL_2089D0))[0] == 0x002089D0
assert b[off(0x827FC0):off(0x827FC4)] == bytes.fromhex("00f0f5fe")
assert b[off(DISPATCH_CALL):off(DISPATCH_CALL) + 4] == bytes.fromhex("fbf72afd"), "dispatcher bl 0x828104"
b[off(TIMER_INSN)] = 0x19
b[off(START):off(START) + len(code)] = code
for a in range(START + len(code), END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])
b[off(T_START):off(T_START) + len(tcode)] = tcode
for a in range(T_START + len(tcode), T_END, 2): b[off(a):off(a) + 2] = bytes([0x00, 0xBF])
b[off(DISPATCH_CALL):off(DISPATCH_CALL) + 4] = hookcode
changed = [i for i in range(0x450, len(b)) if b[i] != raw[i]]
ok = ({off(TIMER_INSN)} | set(range(off(START), off(END))) | set(range(off(T_START), off(T_END)))
      | set(range(off(DISPATCH_CALL), off(DISPATCH_CALL) + 4)))
assert all(i in ok for i in changed), [hex(i) for i in changed if i not in ok]

print(f"callback body: {len(code)} of {END - START} bytes; trampoline {len(tcode)} of {T_END - T_START}")
md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
def show(a0, a1):
    for i in md.disasm(bytes(b[off(a0):off(a1)]), a0):
        note = ""
        if i.mnemonic == "ldr" and "pc" in i.op_str:
            lit = ((i.address + 4) & ~3) + int(i.op_str.split("#")[1].rstrip("]"), 0)
            note = f"   ; [{lit:08x}] = {struct.unpack_from('<I', b, off(lit))[0]:#010x}"
        print(f"   {i.address:08x}: {i.bytes.hex():<9} {i.mnemonic} {i.op_str}{note}")
print("hook:"); show(DISPATCH_CALL, DISPATCH_CALL + 4)
print("trampoline:"); show(T_START, T_START + len(tcode))
print("callback start:"); show(START, START + 76)
img = package(bytearray(b), b"1.00.99", 0xB0041)
open("RT12CR2_1.00.99_stageB3.bin", "wb").write(img)
rec = package(bytearray(raw), b"1.01.00", 0xC0041)
open("RT12CR2_1.01.00_recovery.bin", "wb").write(rec)
for n, x in (("RT12CR2_1.00.99_stageB3.bin", img), ("RT12CR2_1.01.00_recovery.bin", rec)):
    print(f"{n}: sha256 {hashlib.sha256(x).hexdigest()}, counter {struct.unpack_from('<I', x, 0xB0)[0]:#x}")
