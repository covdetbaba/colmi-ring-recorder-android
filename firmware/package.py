"""
Build a flashable RT12CR2 image from the stock file.

    python package.py stage0      -> code identical to stock; only version text, counter, flags, CRC, sum change

Fields follow github.com/DevanMetz/colmi-r12-zwift (MIT), which flashes the sister RT11CR image the same way:
  u16 @0x52 ctrl flags 0x0981 (stock) -> 0x0901 (ready)
  u32 @0xB0 counter    0x1041 (stock) -> higher value
  u16 @0x56 CRC-16/ARC over file[0x450:]
  u32 @0x0C byte sum over file[0x50:]  (computed last)
"""
import hashlib, struct, sys

STOCK = "RT12CR2_1.00.02_260929.bin"
STOCK_SHA = "100983a2de04475c96f13839493decc9cf247935da792f24dec27c5e188fa0c3"
STAGES = {
    #name: (new version text, counter)
    "stage0": (b"1.00.90", 0x20041),
}


def crc16_arc(d):
    c = 0
    for x in d:
        c ^= x
        for _ in range(8):
            c = (c >> 1) ^ (0xA001 if c & 1 else 0)
    return c


def build(stage):
    ver, counter = STAGES[stage]
    raw = open(STOCK, "rb").read()
    assert hashlib.sha256(raw).hexdigest() == STOCK_SHA, "not the stock RT12CR2 1.00.02 image"
    b = bytearray(raw)
    assert struct.unpack_from("<H", b, 0x52)[0] == 0x0981
    assert struct.unpack_from("<I", b, 0xB0)[0] == 0x1041
    assert struct.unpack_from("<I", b, 0x0C)[0] == sum(b[0x50:]) & 0xFFFFFFFF
    places = [i for i in range(len(b)) if b[i:i + 7] == b"1.00.02"]
    assert places == [0x18, 0x1428, 0x1F9C, 0x79CC, 0x93E4], places
    for i in places:
        b[i:i + 7] = ver
    struct.pack_into("<H", b, 0x52, 0x0901)
    struct.pack_into("<I", b, 0xB0, counter)
    struct.pack_into("<H", b, 0x56, crc16_arc(b[0x450:]))
    struct.pack_into("<I", b, 0x0C, sum(b[0x50:]) & 0xFFFFFFFF)

    #---- checks: same length, and every byte equal to stock except the fields above
    assert len(b) == len(raw)
    allowed = set(range(0x0C, 0x10)) | {0x52, 0x53, 0x56, 0x57} | set(range(0xB0, 0xB4))
    for i in places:
        allowed |= set(range(i, i + 7))
    diff = [i for i in range(len(b)) if b[i] != raw[i]]
    assert all(i in allowed for i in diff), [hex(i) for i in diff if i not in allowed]
    code_diff = [i for i in diff if i >= 0x450]
    assert crc16_arc(b"123456789") == 0xBB3D
    name = f"RT12CR2_{ver.decode()}_{stage}.bin"
    open(name, "wb").write(b)
    print(f"wrote {name}, {len(b)} bytes, sha256 {hashlib.sha256(b).hexdigest()}")
    print(f"changed bytes: {len(diff)} (inside code area: {len(code_diff)}, all in the 4 version strings)")
    print(f"crc16 {struct.unpack_from('<H', b, 0x56)[0]:#06x}, sum {struct.unpack_from('<I', b, 0x0C)[0]:#010x}, "
          f"flags {struct.unpack_from('<H', b, 0x52)[0]:#06x}, counter {struct.unpack_from('<I', b, 0xB0)[0]:#x}")
    print("header:", bytes(b[0x10:0x26]), bytes(b[0x30:0x3C]))


if __name__ == "__main__":
    build(sys.argv[1] if len(sys.argv) > 1 else "stage0")
