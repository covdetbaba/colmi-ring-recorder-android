"""
Shared by the patch builders (stage_a2.py, stage_b.py, stage_b3.py): the stock image's name and SHA-256,
the firmware addresses the patches use, and a tiny ARMv6-M Thumb assembler (the instruction set the
firmware itself uses). It writes nothing by itself.

Addresses in RT12CR2 1.00.02 (code linked at 0x00826400; file offset = address - 0x826000 + 0x50):
 * DRAIN    0x008324F4  read the accelerometer FIFO into the RAM ring buffer
 * CHECKSUM 0x00829FE8  packet checksum (r0 = buffer, r1 = 15)
 * SEND     0x0082DE44  send one 16-byte notification
 * RESUME   0x00827FC0  the stock end-of-tick code of the raw-mode callback
 * RING     0x0020BE00  RAM ring buffer: 82 samples x 6 bytes, write offset at +8, data at +0x0C
 * R1, R2   the raw-mode callback regions the patches may overwrite (literal pool 0x827F40.. is shared)
 * TIMER_INSN 0x0082829A  movs r2,#0x7d (x8 = 1000 ms raw-mode timer); the patches make it #0x19 (200 ms)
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
COND = {"eq": 0, "ne": 1, "lo": 3, "pl": 5, "ls": 9, "gt": 12}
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
            elif k in ("beq", "bne", "blo", "bpl", "bls", "bgt"):
                d = (T(it[1]) - (addr + 4)) // 2; assert -128 <= d < 128, (k, d); h = 0xD000 | COND[k[1:]] << 8 | (d & 0xFF)
            elif k == "push": h = 0xB400 | reglist(it[1])
            elif k == "pop": h = 0xBC00 | reglist(it[1])
            elif k == "ldr_lit":
                d = T(it[2]) - ((addr + 4) & ~3); assert 0 <= d <= 1020 and d % 4 == 0; h = 0x4800 | it[1] << 8 | d // 4
            elif k == "ldrb": assert 0 <= it[3] < 32; h = 0x7800 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "strb": assert 0 <= it[3] < 32; h = 0x7000 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "ldrb_r": h = 0x5C00 | it[3] << 6 | it[2] << 3 | it[1]
            elif k == "strb_r": h = 0x5400 | it[3] << 6 | it[2] << 3 | it[1]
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
            elif k == "mov_sp": h = 0x4600 | (13 << 3) | it[1]                     # mov rd, sp
            elif k == "ldr_sp": assert it[2] % 4 == 0 and it[2] < 1024; h = 0x9800 | it[1] << 8 | it[2] // 4
            elif k == "str_sp": assert it[2] % 4 == 0 and it[2] < 1024; h = 0x9000 | it[1] << 8 | it[2] // 4
            elif k == "ands_r": h = 0x4000 | it[2] << 3 | it[1]                      # ands rdn, rm
            elif k == "bx_r": h = 0x4700 | it[1] << 3                                # bx rm
            elif k == "bx_lr": h = 0x4770
            elif k == "nop": h = 0xBF00
            else: raise ValueError(k)
            out += struct.pack("<H", h); addr += 2
        return bytes(out)

