package colmi.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

/** Test vectors from github.com/DevanMetz/colmi-r12-zwift r12.py self-tests. */
class OtaTest {
    @Test fun crcModbusVector() = assertEquals(0x4B37, OtaFlasher.crcModbus("123456789".toByteArray()))

    @Test fun emptyFrame() = assertEquals("bc010000ffff", Protocol.hex(OtaFlasher.frame(1, ByteArray(0))))

    @Test fun dataFrameHeader() {
        val payload = byteArrayOf(1, 0) + ByteArray(1024) { (it and 0xFF).toByte() }
        val f = OtaFlasher.frame(3, payload)
        assertEquals(6 + 1026, f.size)
        assertEquals("bc030204", Protocol.hex(f.copyOfRange(0, 4)))          //cmd 3, length 0x0402 little-endian
        val crc = OtaFlasher.crcModbus(payload)
        assertEquals(crc and 0xFF, f[4].toInt() and 0xFF)
        assertEquals(crc ushr 8, f[5].toInt() and 0xFF)
    }
}
