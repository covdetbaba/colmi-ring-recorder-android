"""
Stage C patch for RT12CR2 1.00.02, on top of Stage B3 (run with the stock file next to it):

1. No setup changes while streaming. The firmware's accelerometer state machine (0x832D2C, run from
   the 800 ms timer at 0x8332C2) and its "accelerometer on / tap setup" routine (0x8327C8, three
   callers) switch the chip to its wake/gesture setup every few seconds. Each such tick was lost at
   100 Hz (about 5 %). Both now go through guards that return at once while raw mode 4 is on
   (byte 0x209CE5 == 4: A1 04 sets it, A1 02 and A1 05 clear it), and run as before otherwise.
   The guards sit in the free part of the B3 trampoline area (0x827F88..0x827FAF).
2. Always advertise after a disconnect. The connection handler (0x82CB2A) skipped advertising when
   byte 0x209CE4 was set; A1 04 sets it and only A1 05 or the charger clear it, so after a lost link
   the ring stayed silent until it touched its charger. The skip (bne at 0x82CBEC) becomes a nop.

Options (command-line arguments) change the patches and select the pair of files written. adv-only
leaves out patch 1, --tick100 shortens the raw tick from 200 ms to 104 ms, --keep-queue and
--stage-h add the Stage G and Stage H patches, and --as-1.01.07 (with adv-only) changes only the
version and its counter, not the code. Each file is named RT12CR2_<name>.bin with <name> from the
table below, and the recovery image is stock code with a higher counter. The first rule that
matches, in this order, names the pair:
  --stage-h (needs --tick100 --keep-queue, not adv-only)   1.01.15_stageH and 1.01.16_recovery
  --tick100 --keep-queue, not adv-only                     1.01.13_stageG and 1.01.14_recovery
  --tick100, not adv-only                                  1.01.11_stageF and 1.01.12_recovery
  adv-only --tick100                                       1.01.09_stageE and 1.01.10_recovery
  adv-only --as-1.01.07                                    1.01.07_stageC2 and 1.01.08_recovery
  adv-only                                                 1.01.03_stageC2 and 1.01.04_recovery
  anything else, for example no options                    1.01.01_stageC and 1.01.02_recovery
Every run first runs stage_b3.py (runpy), which also writes RT12CR2_1.00.99_stageB3.bin and
RT12CR2_1.01.00_recovery.bin. All files are written next to this script.
Patch points found 2026-11-26 from the disassembly (see docs/FIRMWARE.md).
"""
import hashlib, os, runpy, struct
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

here = os.path.dirname(os.path.abspath(__file__))
os.chdir(here)
B3 = runpy.run_path("stage_b3.py")                  #builds B3 in memory (and writes the B3 files)
off, package, raw = B3["off"], B3["package"], B3["raw"]
b = bytearray(B3["b"])                               #B3 code, not yet packaged


def h(*xs): return b"".join(struct.pack("<H", x) for x in xs)


def bl(src, dst):
    o = ((dst - (src + 4)) >> 1) & 0x3FFFFF
    return struct.pack("<HH", 0xF000 | (o >> 11), 0xF800 | (o & 0x7FF))


def ldr_lit(rd, at, lit): return h(0x4800 | rd << 8 | ((lit - ((at + 4) & ~3)) >> 2))


def bne(at, dst): return h(0xD100 | (((dst - (at + 4)) >> 1) & 0xFF))


def put(addr, new, old=None):
    o = off(addr)
    if old is not None:
        assert bytes(b[o:o + len(old)]) == old, f"{addr:#x}: found {bytes(b[o:o + len(old)]).hex()}, expected {old.hex()}"
    b[o:o + len(new)] = new


import sys
ADV_ONLY = "adv-only" in sys.argv        #Stage C2: only patch 2 (patch 1 cost samples on the ring, see FIRMWARE.md)

#1. guards
G, T = 0x827F88, 0x827F96
LIT_RAW, LIT_S, LIT_T = 0x827FA4, 0x827FA8, 0x827FAC
assert bytes(b[off(G):off(0x827FB0)]) == h(0xBF00) * ((0x827FB0 - G) // 2), "guard area is not free"
s = b""
for at, target_lit in ((G, LIT_S), (T, LIT_T)):
    a = at
    s += ldr_lit(2, a, LIT_RAW); a += 2              #ldr r2,=0x209CE5
    s += h(0x7812); a += 2                           #ldrb r2,[r2]
    s += h(0x2A04); a += 2                           #cmp r2,#4
    s += bne(a, a + 4); a += 2                       #bne go
    s += h(0x4770); a += 2                           #bx lr   (raw mode 4 on: do nothing)
    s += ldr_lit(2, a, target_lit); a += 2           #go: ldr r2,=original|1
    s += h(0x4710); a += 2                           #bx r2   (lr kept: the original returns to the caller)
s += struct.pack("<III", 0x00209CE5, 0x00832D2D, 0x008327C9)
if not ADV_ONLY:
    put(G, s)
    put(0x8332C2, bl(0x8332C2, G), bytes.fromhex("fff733fd"))          #state machine
    for c, old in ((0x82BF8E, "06f01bfc"), (0x82D2C4, "05f080fa"), (0x8336EA, "fff76df8")):
        put(c, bl(c, T), bytes.fromhex(old))                           #accelerometer on / tap setup
#2. always advertise after a disconnect
put(0x82CBEC, h(0xBF00), bytes.fromhex("04d1"))

changed = [i for i in range(0x450, len(b)) if b[i] != B3["b"][i]]
allowed = (set(range(off(G), off(0x827FB0))) | set(range(off(0x82CBEC), off(0x82CBEE))) | {off(B3["TIMER_INSN"])}
           | {k for c in (0x8332C2, 0x82BF8E, 0x82D2C4, 0x8336EA) for k in range(off(c), off(c) + 4)})
assert all(i in allowed for i in changed), [hex(i) for i in changed if i not in allowed]

md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
for a0, n in ((G, 28), (0x8332C2, 4), (0x82BF8E, 4), (0x82D2C4, 4), (0x8336EA, 4), (0x82CBE6, 12)):
    for i in md.disasm(bytes(b[off(a0):off(a0) + n]), a0):
        print(f"   {i.address:08x}: {i.bytes.hex():<9} {i.mnemonic} {i.op_str}")
TICK100 = "--tick100" in sys.argv          #Stage E: raw tick 200 -> 104 ms, twice the margin before the 32-sample FIFO overflows
if TICK100:
    t_at = off(B3["TIMER_INSN"])
    assert b[t_at] == 0x19 and b[t_at + 1] == 0x22, bytes(b[t_at:t_at + 2]).hex()   #movs r2,#0x19 (x8 = 200 ms)
    b[t_at] = 0x0D                                                                   #movs r2,#0x0D (x8 = 104 ms)
KEEP_QUEUE = "--keep-queue" in sys.argv   #Stage G: the notification sender no longer empties its queue after 20 failed sends
if KEEP_QUEUE:
    #0x82DE78 sends queued 16-byte notifications; on a failed send it waits 20 ms and tries again later,
    #but after 20 failures (about 0.4 s of a busy link) it set read = write (`ldrh r0,[r5,#2] ; strh r0,[r5]`),
    #dropping up to 128 queued packets (2.5 s at 100 Hz). Now it just keeps them and tries again.
    o = off(0x82DEA8)
    assert bytes(b[o:o + 4]) == bytes.fromhex("68882880"), bytes(b[o:o + 4]).hex()
    b[o:o + 4] = h(0xBF00, 0xBF00)
STAGE_H = "--stage-h" in sys.argv          #Stage H: no slow-link request while streaming + a sender that drains a backlog
if STAGE_H:
    assert TICK100 and KEEP_QUEUE and not ADV_ONLY, "Stage H is built on Stage G: --tick100 --keep-queue --stage-h"
    #1. Steady link. After 15 s without a phone command (the app sends none after A1 04) the idle timer
    #   "m_ble_packet_timer_id" (callback 0x82E1B8) sets link mode 2, which asks the phone for 100-125 ms
    #   with slave latency 4 (seen on Android as 120 ms / 4 / 5000 ms): ~33 samples/s for seconds.
    #   Every link request of the ring goes out through one call, 0x82D11E `bl 0x82F710` (message 0x0E/0x0A,
    #   0x82F710 -> le_update_conn_param 0x83C104). That call now goes to a guard in the free NOP area left by
    #   B3 (0x827F2C..0x827F3F): while raw mode 4 is on (byte 0x209CE5 == 4) the request is skipped (the ring's
    #   mode state machine and timers still run; only the radio request is dropped), otherwise it is made
    #   exactly as before. Found 2026-11-27 by two independent searches that agree.
    GUARD = 0x827F2C
    assert bytes(b[off(GUARD):off(0x827F40)]) == h(0xBF00) * 10, "guard area is not free"
    assert struct.unpack_from("<I", b, off(0x827F40))[0] == 0x00209CE9, "shared literal 0x209CE9 expected at 0x827F40"
    g = b""
    g += ldr_lit(0, GUARD, 0x827F40)                   #827F2C ldr r0,=0x00209CE9 (stock literal, only read)
    g += h(0x3804)                                     #827F2E subs r0,#4      -> 0x209CE5 (raw mode byte)
    g += h(0x7800)                                     #827F30 ldrb r0,[r0]
    g += h(0x2804)                                     #827F32 cmp r0,#4
    g += h(0xD001)                                     #827F34 beq 0x827F3A    (raw mode 4: no request)
    g += bl(0x827F36, 0x82F710)                        #827F36 bl 0x82F710     (the stock request)
    g += h(0xBD10)                                     #827F3A pop {r4,pc}     (= 0x82D122, the caller's own return)
    put(GUARD, g)
    put(0x82D11E, bl(0x82D11E, GUARD), bytes.fromhex("02f0f7fa"))
    #2. Sender. 0x82DE78 sends queued notifications until the stack refuses one; then (fewer than 20 failures in a
    #   row) it called os_delay(20) (ROM 0x13146): a BLOCKING 20 ms wait of the app task, which also handles the
    #   stack's send-complete events that post the sender again. In a backlog that cost one 20 ms block per packet,
    #   so the ring could send only about as fast as it samples (~48 packets/s) and never caught up. The wait added
    #   no retry (queue 1 is retried only by the next SEND or send-complete), so it is simply removed for queue 1.
    #   Queue 2 (0xB6-byte packets of the vendor app's data sync) keeps its wait and drop rule unchanged.
    put(0x82DEA2, h(0xBF00, 0xBF00), bytes.fromhex("e5f750d9"))
    for a0, n in ((GUARD, 20), (0x82D11A, 12), (0x82DE96, 20)):
        print(f"   Stage H {a0:#x}:")
        for i in md.disasm(bytes(b[off(a0):off(a0) + n]), a0):
            print(f"   {i.address:08x}: {i.bytes.hex():<9} {i.mnemonic} {i.op_str}")
if STAGE_H:
    names = (("RT12CR2_1.01.15_stageH.bin", b"1.01.15", 0x1B0041), ("RT12CR2_1.01.16_recovery.bin", b"1.01.16", 0x1C0041))
elif TICK100 and not ADV_ONLY and KEEP_QUEUE:
    #Stage G: F + the kept queue
    names = (("RT12CR2_1.01.13_stageG.bin", b"1.01.13", 0x190041), ("RT12CR2_1.01.14_recovery.bin", b"1.01.14", 0x1A0041))
elif TICK100 and not ADV_ONLY:
    #Stage F: C (guards: no setup changes while streaming) + C2 + E (104 ms tick)
    names = (("RT12CR2_1.01.11_stageF.bin", b"1.01.11", 0x170041), ("RT12CR2_1.01.12_recovery.bin", b"1.01.12", 0x180041))
elif ADV_ONLY and TICK100:
    names = (("RT12CR2_1.01.09_stageE.bin", b"1.01.09", 0x150041), ("RT12CR2_1.01.10_recovery.bin", b"1.01.10", 0x160041))
elif ADV_ONLY and "--as-1.01.07" in sys.argv:
    #the same C2 code with a counter above Stage D's (1.01.05/06), to go back from D
    names = (("RT12CR2_1.01.07_stageC2.bin", b"1.01.07", 0x130041), ("RT12CR2_1.01.08_recovery.bin", b"1.01.08", 0x140041))
elif ADV_ONLY:
    names = (("RT12CR2_1.01.03_stageC2.bin", b"1.01.03", 0xF0041), ("RT12CR2_1.01.04_recovery.bin", b"1.01.04", 0x100041))
else:
    names = (("RT12CR2_1.01.01_stageC.bin", b"1.01.01", 0xD0041), ("RT12CR2_1.01.02_recovery.bin", b"1.01.02", 0xE0041))
img = package(bytearray(b), names[0][1], names[0][2])
rec = package(bytearray(raw), names[1][1], names[1][2])
for n, x in ((names[0][0], img), (names[1][0], rec)):
    open(n, "wb").write(x)
    print(f"{n}: sha256 {hashlib.sha256(x).hexdigest()}, counter {struct.unpack_from('<I', x, 0xB0)[0]:#x}")
