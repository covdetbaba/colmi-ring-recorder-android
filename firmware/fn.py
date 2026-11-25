"""Print one function: disassemble from an address until a pop {...pc} / bx lr past the max forward branch."""
import sys, struct, re
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS
B = open("RT12CR2_1.00.02_260929.bin", "rb").read()
FILE0, BASE = 0x50, 0x00826000
def off(a): return a - BASE + FILE0
def word(a): return struct.unpack_from("<I", B, off(a))[0]
md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS); md.detail = False; md.skipdata = True
start = int(sys.argv[1], 16); limit = int(sys.argv[2]) if len(sys.argv) > 2 else 400
far = start
for n, ins in enumerate(md.disasm(B[off(start):off(start) + 4000], start)):
    note = ""
    m = re.match(r"r\d+, \[pc, #(0x[0-9a-f]+|\d+)\]", ins.op_str)
    if ins.mnemonic.startswith("ldr") and m:
        lit = ((ins.address + 4) & ~3) + int(m.group(1), 0)
        try: note = f"   ; ={word(lit):#010x}"
        except Exception: pass
    for t in re.findall(r"#0x([0-9a-f]+)", ins.op_str):
        v = int(t, 16)
        if ins.mnemonic[0] == "b" and start <= v < start + 4000: far = max(far, v)
    print(f"{ins.address:08x}: {ins.mnemonic:8s} {ins.op_str}{note}")
    if n > limit: break
    if (ins.mnemonic.startswith("pop") and "pc" in ins.op_str) or (ins.mnemonic == "bx" and ins.op_str == "lr"):
        if ins.address >= far: break
