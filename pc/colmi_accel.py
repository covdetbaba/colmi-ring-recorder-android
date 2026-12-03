"""Colmi smart ring (R02 / COLMI Ring 2): connect over BLE, stream the raw accelerometer, save a CSV.

Run with a Python that has bleak (pip install -r requirements.txt), for example:
    python colmi_accel.py --seconds 30
See README.md next to this file.

Protocol (from the open-source colmi_r02_client and edgeimpulse ring.py, re-written here):
  service 6E40FFF0-..., write 6E400002-..., notify 6E400003-...
  every packet is 16 bytes: [cmd, 14 data bytes, checksum = sum(bytes 0..14) & 0xFF]
  A1 04 = raw sensor stream on, A1 02 = off, reply A1 FF = refused (e.g. while charging)
  reply A1 03 = accelerometer: Y = bytes 2-3, Z = bytes 4-5, X = bytes 6-7
      COLMI Ring 2 (RT12 firmware): signed 16-bit, high byte first, 8192 counts per g
      R02: (hi << 4) | (lo & 0x0F), 12-bit two's complement, 512 counts per g
  reply A1 02 = PPG, A1 01 = SpO2 (red/IR) raw values, A1 05 = unknown (RT12 only)
  about 1 packet set per second on stock firmware
"""

import argparse
import asyncio
import csv
import math
import os
import statistics
import sys
import time
from datetime import datetime
from pathlib import Path

# A stray double quote in the Windows PATH breaks some tools. Clean it for this process only.
os.environ["PATH"] = os.environ.get("PATH", "").replace('"', "")

from bleak import BleakClient, BleakScanner  # noqa: E402
from bleak.exc import BleakError  # noqa: E402

UART_SERVICE = "6e40fff0-b5a3-f393-e0a9-e50e24dcca9e"
UART_WRITE = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
UART_NOTIFY = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
BIG_DATA_NOTIFY = "de5bf729-d711-4e47-af26-65e3012a5dc7"  # second service, logged only
DEV_FW = "00002a26-0000-1000-8000-00805f9b34fb"
DEV_HW = "00002a27-0000-1000-8000-00805f9b34fb"

NAME_PREFIXES = ("R02", "R03", "R06", "R09", "R10", "COLMI", "QRING")

HERE = Path(__file__).resolve().parent


def make_packet(cmd, data=b""):
    """16-byte command: [cmd, data padded to 14 bytes, checksum]."""
    if len(data) > 14:
        raise ValueError("at most 14 data bytes")
    p = bytearray(16)
    p[0] = cmd
    p[1:1 + len(data)] = data
    p[15] = sum(p[:15]) & 0xFF
    return bytes(p)


BATTERY = make_packet(0x03)
RAW_ON = make_packet(0xA1, b"\x04")
RAW_OFF = make_packet(0xA1, b"\x02")
HR_START = make_packet(0x69, b"\x01\x01")   # real-time heart rate, start
HR_STOP = make_packet(0x6A, b"\x01\x00\x00")


def steps_packet(day_offset=0):
    return make_packet(0x43, bytes([day_offset, 0x0F, 0x00, 0x5F, 0x01]))


def s12(hi, lo):
    """R02 layout: 12-bit two's complement from a high byte and a low nibble."""
    v = (hi << 4) | (lo & 0x0F)
    return v - 4096 if v & 0x800 else v


def s16(hi, lo):
    """RT12 (Colmi Ring 2) layout: signed 16-bit, high byte first."""
    v = (hi << 8) | lo
    return v - 65536 if v & 0x8000 else v


# counts per g for each layout (checked against gravity, see README)
DEFAULT_LSB_PER_G = {"int16": 8192.0, "r02": 512.0}


def pick_layout(fw, hw):
    text = f"{fw or ''} {hw or ''}".upper()
    return "int16" if "RT12" in text else "r02"


def bcd(b):
    return (b >> 4) * 10 + (b & 0x0F)


class Ring:
    def __init__(self, lsb_per_g, quiet):
        self.lsb_per_g = lsb_per_g
        self.quiet = quiet
        self.axis = s12
        self.raw_refused = 0.0   # perf_counter time of the last A1 FF reply
        self.refusals = 0
        self.t0 = None
        self.packets = []        # (t_s, unix_s, char, hex) for every notification
        self.acc = []            # (t_s, unix_s, x, y, z)
        self.ppg = []            # (t_s, value)
        self.spo2 = []           # (t_s, value)
        self.battery = None
        self.hr = []
        self.steps_total = 0
        self.steps_rows = 0
        self.bad_checksum = 0
        self.reply = asyncio.Event()

    def handler(self, char_name):
        def on_notify(_sender, data: bytearray):
            now = time.perf_counter()
            unix = time.time()
            t = now - self.t0 if self.t0 is not None else 0.0
            self.packets.append((t, unix, char_name, data.hex()))
            if char_name != "uart" or len(data) != 16:
                return
            if (sum(data[:15]) & 0xFF) != data[15]:
                self.bad_checksum += 1
                return
            cmd = data[0]
            if cmd == 0xA1:
                sub = data[1]
                if sub == 0x03:
                    y = self.axis(data[2], data[3])
                    z = self.axis(data[4], data[5])
                    x = self.axis(data[6], data[7])
                    self.acc.append((t, unix, x, y, z))
                    if not self.quiet:
                        g = self.lsb_per_g
                        mag = math.sqrt(x * x + y * y + z * z) / g
                        print(f"{t:8.3f} s   x {x / g:+7.3f}  y {y / g:+7.3f}  z {z / g:+7.3f} g"
                              f"   |a| {mag:5.3f} g   counts ({x:+5d},{y:+5d},{z:+5d})")
                elif sub == 0x02:
                    self.ppg.append((t, (data[2] << 8) | data[3]))
                elif sub == 0x01:
                    self.spo2.append((t, (data[2] << 8) | data[3]))
                elif sub == 0xFF:
                    # refused, e.g. while charging
                    self.refusals += 1
                    if self.refusals == 1:
                        print(f"{t:8.3f} s   ring refused raw mode (A1 FF), retrying every 3 s")
                    self.raw_refused = time.perf_counter()
            elif cmd == 0x03:
                self.battery = (data[1], bool(data[2]))
                self.reply.set()
            elif cmd == 0x69:
                if data[2] == 0 and data[3] > 0:
                    self.hr.append(data[3])
                    if not self.quiet:
                        print(f"  heart rate {data[3]} bpm")
            elif cmd == 0x43:
                if data[1] == 0xFF:
                    self.reply.set()        # no step data for that day
                elif data[1] != 0xF0:
                    self.steps_total += data[9] | (data[10] << 8)
                    self.steps_rows += 1
                    if data[5] == data[6] - 1:
                        self.reply.set()    # last packet of the batch
        return on_notify


async def find_ring(address, scan_s):
    if address:
        dev = await BleakScanner.find_device_by_address(address, timeout=scan_s)
        if dev is None:
            sys.exit(f"Ring {address} not found. Is it awake, charged and not connected to the phone?")
        return dev
    print(f"Scanning {scan_s:.0f} s for a Colmi ring (name starting {', '.join(NAME_PREFIXES)}) ...")
    found = await BleakScanner.discover(timeout=scan_s, return_adv=True)
    rings = []
    for dev, adv in found.values():
        name = (adv.local_name or dev.name or "")
        uuids = [u.lower() for u in adv.service_uuids]
        if name.upper().startswith(NAME_PREFIXES) or UART_SERVICE in uuids:
            rings.append((adv.rssi, dev, name))
    if not rings:
        sys.exit("No Colmi ring found. Charge it, keep it within 1 m of the PC, "
                 "and close or unpair it in the phone app (QRing / Colmi), then try again.")
    rings.sort(key=lambda r: r[0], reverse=True)
    for rssi, dev, name in rings:
        print(f"  found {name}  {dev.address}  {rssi} dBm")
    return rings[0][1]


async def connect(dev, tries, on_disconnect, timeout=30.0):
    last = None
    for i in range(1, tries + 1):
        client = BleakClient(dev, timeout=timeout, disconnected_callback=on_disconnect)
        try:
            print(f"Connecting to {dev.address} (try {i}/{tries}) ...")
            await client.connect()
            return client
        except Exception as e:  # BleakError, TimeoutError, OSError on Windows
            last = e
            print(f"  failed: {type(e).__name__}: {e}")
            await asyncio.sleep(2.0)
    sys.exit(f"Could not connect after {tries} tries: {last}")


def print_services(client):
    print("\nGATT services and characteristics:")
    for s in client.services:
        print(f"  service {s.uuid}  {s.description}")
        for c in s.characteristics:
            print(f"    char {c.uuid}  [{', '.join(c.properties)}]  {c.description}")


async def read_text(client, uuid):
    try:
        return (await client.read_gatt_char(uuid)).decode(errors="replace").strip("\x00 ")
    except Exception:
        return None


def summarize(ring, lsb_per_g, seconds):
    print("\nSummary")
    if ring.battery:
        print(f"  battery {ring.battery[0]} %{' (charging)' if ring.battery[1] else ''}")
    print(f"  notifications {len(ring.packets)}, bad checksums {ring.bad_checksum}")
    n = len(ring.acc)
    print(f"  accelerometer samples {n}, PPG samples {len(ring.ppg)}, SpO2 samples {len(ring.spo2)}")
    if n >= 2:
        t = [a[0] for a in ring.acc]
        dt = [b - a for a, b in zip(t, t[1:])]
        span = t[-1] - t[0]
        mags = [math.sqrt(a[2] ** 2 + a[3] ** 2 + a[4] ** 2) / lsb_per_g for a in ring.acc]
        print(f"  accel rate {(n - 1) / span:.2f} Hz average over {span:.1f} s, "
              f"median gap {1000 * statistics.median(dt):.0f} ms, max gap {1000 * max(dt):.0f} ms")
        print(f"  |a| median {statistics.median(mags):.3f} g "
              f"(should be close to 1.000 g when the ring is still; scale {lsb_per_g} counts per g)")
    elif seconds > 0:
        refused = sum(1 for p in ring.packets if p[3].startswith("a1ff"))
        if refused:
            print(f"  NO accelerometer data: the ring refused raw mode {refused} times (A1 FF). "
                  "It does this while charging.")
        else:
            print("  NO accelerometer data: the ring did not answer the A1 04 raw-sensor command.")


def beep(args, freq):
    if args.beep:
        try:
            import winsound
            winsound.Beep(freq, 400)
        except Exception:
            pass


async def run(args):
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now().strftime("%Y%m%d_%H%M%S")

    ring = Ring(args.lsb_per_g, args.quiet)
    # A weak link (about -90 dBm) can drop right after connecting. Reconnect until
    # the stream has started; once data is flowing, a drop just ends the recording.
    for k in range(1, args.sessions + 1):
        try:
            await session(args, ring)
            break
        except (BleakError, OSError, asyncio.TimeoutError) as e:
            print(f"!! link lost: {type(e).__name__}: {e}")
            if ring.acc or k == args.sessions:
                break
            print(f"reconnecting (session {k + 1}/{args.sessions}) ...")
            await asyncio.sleep(2.0)
    write_files(args, ring, out_dir, stamp)


async def session(args, ring):
    lost = asyncio.Event()
    dev = await find_ring(args.address, args.scan)
    client = await connect(dev, args.tries, lambda _c: lost.set(), args.timeout)
    try:
        print(f"Connected. MTU {client.mtu_size}")
        print_services(client)
        fw = await read_text(client, DEV_FW)
        hw = await read_text(client, DEV_HW)
        print(f"\nfirmware {fw}   hardware {hw}")
        layout = args.layout if args.layout != "auto" else pick_layout(fw, hw)
        ring.axis = s16 if layout == "int16" else s12
        ring.lsb_per_g = args.lsb_per_g if args.lsb_per_g else DEFAULT_LSB_PER_G[layout]
        print(f"accelerometer layout {layout}, {ring.lsb_per_g:g} counts per g")

        if ring.t0 is None:
            ring.t0 = time.perf_counter()
        await client.start_notify(UART_NOTIFY, ring.handler("uart"))
        big = any(c.uuid.lower() == BIG_DATA_NOTIFY for s in client.services for c in s.characteristics)
        if big:
            await client.start_notify(BIG_DATA_NOTIFY, ring.handler("bigdata"))
        await asyncio.sleep(0.5)

        ring.reply.clear()
        await client.write_gatt_char(UART_WRITE, BATTERY, response=False)
        try:
            await asyncio.wait_for(ring.reply.wait(), 5)
            print(f"battery {ring.battery[0]} %{' (charging)' if ring.battery[1] else ''}")
        except asyncio.TimeoutError:
            print("battery: no reply")

        if args.steps:
            ring.reply.clear()
            await client.write_gatt_char(UART_WRITE, steps_packet(0), response=False)
            try:
                await asyncio.wait_for(ring.reply.wait(), 8)
            except asyncio.TimeoutError:
                pass
            print(f"steps today (ring clock): {ring.steps_total} in {ring.steps_rows} 15-min slots")

        if args.seconds > 0 and ring.battery and ring.battery[1]:
            # The ring answers A1 04 with A1 FF (refused) while it is charging.
            print(f"\nThe ring is charging and will refuse raw mode. "
                  f"Take it off the charger now (waiting up to {args.wait_charger:.0f} s) ...")
            beep(args, 800)
            beep(args, 800)
            t_wait = time.perf_counter()
            while ring.battery[1] and not lost.is_set() and time.perf_counter() - t_wait < args.wait_charger:
                await asyncio.sleep(2.0)
                ring.reply.clear()
                await client.write_gatt_char(UART_WRITE, BATTERY, response=False)
                try:
                    await asyncio.wait_for(ring.reply.wait(), 3)
                except asyncio.TimeoutError:
                    pass
            if lost.is_set():
                raise BleakError("disconnected while waiting for the charger")
            print("off the charger" if not ring.battery[1] else "still charging, trying anyway")

        if args.seconds > 0 and not lost.is_set():
            print(f"\nRaw sensor stream ON for {args.seconds:.0f} s (Ctrl+C stops early) ...")
            t_on = time.perf_counter()
            await client.write_gatt_char(UART_WRITE, RAW_ON, response=False)
            beep(args, 1000)
            try:
                while time.perf_counter() - t_on < args.seconds and not lost.is_set():
                    await asyncio.sleep(0.2)
                    if ring.raw_refused and not ring.acc and time.perf_counter() - ring.raw_refused > 3:
                        ring.raw_refused = 0.0   # ask again every 3 s until it accepts
                        await client.write_gatt_char(UART_WRITE, RAW_ON, response=False)
            except (KeyboardInterrupt, asyncio.CancelledError):
                print("stopped early")
            beep(args, 600)
            if lost.is_set():
                if not ring.acc:
                    raise BleakError("disconnected before any accelerometer data")
                print("!! ring disconnected during the stream, keeping what arrived")
            else:
                await client.write_gatt_char(UART_WRITE, RAW_OFF, response=False)
                await asyncio.sleep(0.5)

        if args.hr and not lost.is_set():
            print("\nReal-time heart rate, 30 s (keep the ring on a finger) ...")
            await client.write_gatt_char(UART_WRITE, HR_START, response=False)
            await asyncio.sleep(30)
            await client.write_gatt_char(UART_WRITE, HR_STOP, response=False)
            print(f"heart rate readings: {ring.hr if ring.hr else 'none'}")
    finally:
        if client.is_connected:
            try:
                await client.disconnect()
            except Exception:
                pass


def write_accel_csv(path, acc, g):
    with open(path, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["t_s", "unix_time_s", "x_g", "y_g", "z_g", "x_counts", "y_counts", "z_counts"])
        for t, unix, x, y, z in acc:
            w.writerow([f"{t:.4f}", f"{unix:.4f}", f"{x / g:.5f}", f"{y / g:.5f}", f"{z / g:.5f}", x, y, z])
    print(f"\nwrote {path}")


def decode_file(args):
    """Re-decode a saved colmi_packets_*.csv into an accelerometer CSV (no Bluetooth)."""
    src = Path(args.decode)
    layout = "int16" if args.layout == "auto" else args.layout
    ring = Ring(args.lsb_per_g or DEFAULT_LSB_PER_G[layout], quiet=True)
    ring.axis = s16 if layout == "int16" else s12
    with open(src, newline="") as f:
        for row in csv.DictReader(f):
            d = bytes.fromhex(row["hex"])
            ring.packets.append((float(row["t_s"]), float(row["unix_time_s"]), row["characteristic"], row["hex"]))
            if row["characteristic"] == "uart" and len(d) == 16 and d[0] == 0xA1 and d[1] == 0x03:
                ring.acc.append((float(row["t_s"]), float(row["unix_time_s"]),
                                 ring.axis(d[6], d[7]), ring.axis(d[2], d[3]), ring.axis(d[4], d[5])))
            elif row["characteristic"] == "uart" and len(d) == 16 and d[0] == 0xA1 and d[1] in (1, 2):
                (ring.spo2 if d[1] == 1 else ring.ppg).append((float(row["t_s"]), (d[2] << 8) | d[3]))
            elif row["characteristic"] == "uart" and len(d) == 16 and d[0] == 0x03:
                ring.battery = (d[1], bool(d[2]))
    print(f"decoded {src.name} with layout {layout}, {ring.lsb_per_g:g} counts per g")
    if ring.acc:
        write_accel_csv(src.with_name(src.name.replace("colmi_packets_", "colmi_accel_")), ring.acc, ring.lsb_per_g)
    summarize(ring, ring.lsb_per_g, 1)


def write_files(args, ring, out_dir, stamp):
    g = ring.lsb_per_g
    if ring.acc:
        write_accel_csv(out_dir / f"colmi_accel_{stamp}.csv", ring.acc, g)
    raw_csv = out_dir / f"colmi_packets_{stamp}.csv"
    with open(raw_csv, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["t_s", "unix_time_s", "characteristic", "hex"])
        for t, unix, ch, hx in ring.packets:
            w.writerow([f"{t:.4f}", f"{unix:.4f}", ch, hx])
    print(f"wrote {raw_csv}  (every notification, for checking)")
    summarize(ring, g, args.seconds)


def main():
    ap = argparse.ArgumentParser(description="Stream the Colmi R02 ring accelerometer to CSV.")
    ap.add_argument("--address", help="ring MAC address, skips the name search")
    ap.add_argument("--seconds", type=float, default=30, help="raw stream length, 0 = no stream")
    ap.add_argument("--scan", type=float, default=15, help="scan time in s")
    ap.add_argument("--tries", type=int, default=5, help="connect attempts")
    ap.add_argument("--timeout", type=float, default=30, help="seconds per connect attempt")
    ap.add_argument("--sessions", type=int, default=4,
                    help="sessions at most, the first included: if a Bluetooth error ends a session before any "
                         "accelerometer data arrived, reconnect (at most this number minus 1 times)")
    ap.add_argument("--layout", choices=["auto", "int16", "r02"], default="auto",
                    help="accelerometer byte layout. auto = int16 when the firmware or hardware string "
                         "contains RT12, else r02")
    ap.add_argument("--lsb-per-g", type=float, default=None,
                    help="counts per g; default 8192 for int16, 512 for r02")
    ap.add_argument("--beep", action="store_true",
                    help="beep: 2 mid tones = take ring off charger, high = stream on, low = stream off")
    ap.add_argument("--wait-charger", type=float, default=60,
                    help="seconds to wait for the ring to leave the charger")
    ap.add_argument("--steps", action="store_true", help="also read today's step count")
    ap.add_argument("--hr", action="store_true", help="also take a 30 s real-time heart rate")
    ap.add_argument("--quiet", action="store_true", help="do not print every sample")
    ap.add_argument("--out-dir", default=str(HERE / "recordings"))
    ap.add_argument("--decode", metavar="PACKETS_CSV",
                    help="re-decode a saved colmi_packets_*.csv offline, then exit")
    args = ap.parse_args()
    if args.decode:
        decode_file(args)
        return
    try:
        asyncio.run(run(args))
    except KeyboardInterrupt:
        print("interrupted")


if __name__ == "__main__":
    main()
