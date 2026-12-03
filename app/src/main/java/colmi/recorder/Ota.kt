package colmi.recorder

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Firmware update over BLE for the firmware study (debug builds only, started over USB).
 * Protocol as in github.com/DevanMetz/colmi-r12-zwift (MIT): frames "BC cmd len(u16) crc(u16) payload"
 * on the DE5BF728 service, CRC-16/MODBUS. 1 start, 2 init (size, crc, sum), 3 data (1024-byte chunks
 * with a 1-based index), 4 end, 5 reboot. Steps 1 to 4 (step 3 once per chunk) must each answer status 0
 * within their time limit, or the update stops. Step 5 is sent without waiting for an answer.
 */
@SuppressLint("MissingPermission")
class OtaFlasher(private val ctx: Context, private val address: String, private val log: (String) -> Unit) {
    companion object {
        val SVC: UUID = UUID.fromString("de5bf728-d711-4e47-af26-65e3012a5dc7")
        val WRITE: UUID = UUID.fromString("de5bf72a-d711-4e47-af26-65e3012a5dc7")
        val NOTIFY: UUID = UUID.fromString("de5bf729-d711-4e47-af26-65e3012a5dc7")
        const val HARDWARE = "RT12CR2_V1.0"
        const val IMAGE_SIZE = 139148

        fun crcModbus(d: ByteArray): Int {
            var c = 0xFFFF
            for (x in d) {
                c = c xor (x.toInt() and 0xFF)
                repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xA001 else c ushr 1 }
            }
            return c and 0xFFFF
        }

        fun frame(cmd: Int, payload: ByteArray): ByteArray {
            val crc = if (payload.isEmpty()) 0xFFFF else crcModbus(payload)
            val out = ByteArray(6 + payload.size)
            out[0] = 0xBC.toByte(); out[1] = cmd.toByte()
            out[2] = (payload.size and 0xFF).toByte(); out[3] = (payload.size ushr 8).toByte()
            out[4] = (crc and 0xFF).toByte(); out[5] = (crc ushr 8).toByte()
            payload.copyInto(out, 6)
            return out
        }

        private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
        private fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
    }

    private val lock = Object()
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var ready = 0                 //0 waiting, 1 ready, -1 failed
    @Volatile private var why = ""
    @Volatile private var opDone = false
    @Volatile private var readValue: ByteArray? = null
    @Volatile private var mtu = 23
    @Volatile private var up = false
    private val frames = LinkedBlockingQueue<ByteArray>()
    private val acc = ByteArrayOutputStream()

    private fun fail(m: String) { synchronized(lock) { if (ready == 0) { ready = -1; why = m }; lock.notifyAll() } }
    private fun done() { synchronized(lock) { opDone = true; lock.notifyAll() } }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                up = true
                if (!g.discoverServices()) fail("service discovery did not start")
            } else { up = false; fail("disconnected (status $status)"); done() }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g.getService(SVC) == null) { fail("no DE5BF728 service"); return }
            if (!g.requestMtu(247)) enableNotify(g)
        }
        override fun onMtuChanged(g: BluetoothGatt, m: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = m
            enableNotify(g)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) synchronized(lock) { ready = 1; lock.notifyAll() }
            else fail("notifications refused ($status)")
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = done()
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            readValue = if (status == BluetoothGatt.GATT_SUCCESS) value else null; done()
        }
        @Deprecated("Android 12 and older")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) { @Suppress("DEPRECATION") readValue = c.value; done() }
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = onNotify(c, value)
        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") c.value?.let { onNotify(c, it) }
        }
    }

    /** Reassemble BC frames (a reply could in principle span notifications). */
    private fun onNotify(c: BluetoothGattCharacteristic, v: ByteArray) {
        if (c.uuid != NOTIFY) return
        synchronized(acc) {
            if (acc.size() == 0 && (v.isEmpty() || (v[0].toInt() and 0xFF) != 0xBC)) return
            acc.write(v)
            val b = acc.toByteArray()
            if (b.size >= 6) {
                val n = (b[2].toInt() and 0xFF) or ((b[3].toInt() and 0xFF) shl 8)
                if (b.size >= 6 + n) { frames.add(b.copyOf(6 + n)); acc.reset() }
            }
        }
    }

    private fun enableNotify(g: BluetoothGatt) {
        val n = g.getService(SVC)?.getCharacteristic(NOTIFY) ?: return fail("no notify characteristic")
        g.setCharacteristicNotification(n, true)
        val d = n.getDescriptor(Uuids.CCCD) ?: return fail("no CCCD")
        val ok = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                 else { @Suppress("DEPRECATION") d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; @Suppress("DEPRECATION") g.writeDescriptor(d) }
        if (!ok) fail("could not enable notifications")
    }

    private fun waitOp(ms: Long): Boolean = synchronized(lock) {
        val until = System.currentTimeMillis() + ms
        while (!opDone && System.currentTimeMillis() < until) lock.wait(50)
        opDone
    }

    private fun readText(svc: UUID, ch: UUID): String? {
        val c = gatt?.getService(svc)?.getCharacteristic(ch) ?: return null
        synchronized(lock) { opDone = false }; readValue = null
        if (gatt?.readCharacteristic(c) != true) return null
        waitOp(5000)
        return readValue?.toString(Charsets.UTF_8)?.trim('\u0000', ' ')
    }

    private fun send(cmd: Int, payload: ByteArray = ByteArray(0)) {
        val g = gatt ?: throw IllegalStateException("not connected")
        val c = g.getService(SVC)!!.getCharacteristic(WRITE)!!
        val f = frame(cmd, payload)
        val step = maxOf(20, mtu - 3)
        var i = 0
        while (i < f.size) {
            if (!up) throw IllegalStateException("link lost")
            val part = f.copyOfRange(i, minOf(f.size, i + step))
            synchronized(lock) { opDone = false }
            var queued = false
            for (t in 0 until 200) {
                queued = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, part, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
                         else { @Suppress("DEPRECATION") c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; @Suppress("DEPRECATION") c.value = part; @Suppress("DEPRECATION") g.writeCharacteristic(c) }
                if (queued) break
                Thread.sleep(10)
            }
            if (!queued) throw IllegalStateException("the phone's Bluetooth would not take a write")
            if (!waitOp(3000)) throw IllegalStateException("write not confirmed")
            i += part.size
        }
    }

    private fun expect(cmd: Int, timeoutMs: Long) {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = until - System.currentTimeMillis()
            if (left <= 0) throw IllegalStateException("no answer to step $cmd within ${timeoutMs / 1000} s")
            val f = frames.poll(minOf(left, 500), TimeUnit.MILLISECONDS) ?: run {
                if (!up) throw IllegalStateException("link lost waiting for step $cmd"); null
            } ?: continue
            val c = f[1].toInt() and 0xFF
            val n = (f[2].toInt() and 0xFF) or ((f[3].toInt() and 0xFF) shl 8)
            val status = if (n > 0) f[6].toInt() and 0xFF else 0
            if (c != cmd) { log("OTA: ignoring reply to step $c (${Protocol.hex(f)})"); continue }
            if (status != 0) throw IllegalStateException("step $cmd refused, status $status (${Protocol.hex(f)})")
            return
        }
    }

    fun close() { try { gatt?.disconnect() } catch (_: Exception) {}; try { gatt?.close() } catch (_: Exception) {}; gatt = null }

    /** Returns null on success, else the reason. Stops before writing anything if a gate fails. */
    fun flash(image: ByteArray): String? {
        if (image.size != IMAGE_SIZE || String(image, 0x10, 7, Charsets.US_ASCII) != "RT12CR2")
            return "not an RT12CR2 image of the expected size"
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val dev: BluetoothDevice = adapter.getRemoteDevice(address)
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        synchronized(lock) {
            val until = System.currentTimeMillis() + 30_000
            while (ready == 0 && System.currentTimeMillis() < until) lock.wait(250)
        }
        if (ready != 1) { close(); return "could not connect: ${if (ready == -1) why else "timeout"}" }
        try {
            val hw = readText(Uuids.DEVICE_INFO, Uuids.HARDWARE)
            val fw = readText(Uuids.DEVICE_INFO, Uuids.FIRMWARE)
            log("OTA: ring hardware $hw, firmware $fw, MTU $mtu")
            if (hw != HARDWARE) return "hardware is '$hw', expected $HARDWARE: nothing sent"
            val sum16 = image.sumOf { it.toInt() and 0xFF } and 0xFFFF
            val crc = crcModbus(image)
            log("OTA: image ${image.size} bytes, crc 0x%04x, sum16 0x%04x. Step 1 start".format(crc, sum16))
            send(1); expect(1, 15_000)
            log("OTA: step 2 init")
            send(2, byteArrayOf(1) + le32(image.size) + le16(crc) + le16(sum16)); expect(2, 15_000)
            val chunks = (image.size + 1023) / 1024
            val t0 = System.currentTimeMillis()
            for (i in 0 until chunks) {
                val data = image.copyOfRange(i * 1024, minOf(image.size, (i + 1) * 1024))
                send(3, le16(i + 1) + data); expect(3, 15_000)
                if ((i + 1) % 17 == 0 || i == chunks - 1)
                    log("OTA: data ${i + 1}/$chunks (${100 * (i + 1) / chunks}%), ${(System.currentTimeMillis() - t0) / 1000} s")
            }
            log("OTA: step 4 end (ring checks the image)")
            send(4); expect(4, 30_000)
            log("OTA: step 5 reboot")
            try { send(5) } catch (e: Exception) { log("OTA: link closed during reboot (${e.message})") }
            Thread.sleep(1500)
            return null
        } catch (e: Exception) {
            return e.message ?: e.javaClass.simpleName
        } finally { close() }
    }
}
