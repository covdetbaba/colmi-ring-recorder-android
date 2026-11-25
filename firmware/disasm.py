"""Linear Thumb disassembly of the RT12CR2 image (file 0x50 = address 0x00826000)."""
import struct, sys
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS
B = open(sys.argv[1], "rb").read()
FILE0, BASE = 0x50, 0x00826000
CODE = 0x450
md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
md.skipdata = True
out = open(sys.argv[2], "w")
for ins in md.disasm(B[CODE:], BASE + (CODE - FILE0)):
    out.write(f"{ins.address:08x}: {ins.bytes.hex():<10} {ins.mnemonic} {ins.op_str}\n")
print("done")
