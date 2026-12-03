"""Colmi ring raw data logger.

Based on edgeimpulse/example-data-collection-colmi-r02 (BSD-3-Clause-Clear).
Modified 2026-11-25 so it works on the COLMI Ring 2 (RT12 firmware) as well as the R02:
correct accelerometer decoding in g, tilt angles, charger handling, robust connect,
automatic re-start and reconnect. See CHANGES_LOCAL.md for the full list.

Usage (from this folder):
    python ring.py --duration 60 (with a Python that has bleak)
"""
import argparse
import asyncio
import csv
import json
import math
import os
import sys
import time
from datetime import datetime

# A stray double quote in the Windows PATH breaks some tools. Clean it for this process only.
os.environ["PATH"] = os.environ.get("PATH", "").replace('"', "")

from bleak import BleakClient, BleakScanner  # noqa: E402
from bleak.exc import BleakError  # noqa: E402

# pandas, matplotlib and requests are only needed for --resample, --plot and --ei_upload,
# so they are imported inside those functions.

# UUIDs for MAIN and RXTX services and characteristics
MAIN_SERVICE_UUID = "de5bf728-d711-4e47-af26-65e3012a5dc7"
MAIN_WRITE_CHARACTERISTIC_UUID = "de5bf72a-d711-4e47-af26-65e3012a5dc7"
MAIN_NOTIFY_CHARACTERISTIC_UUID = "de5bf729-d711-4e47-af26-65e3012a5dc7"
RXTX_SERVICE_UUID = "6e40fff0-b5a3-f393-e0a9-e50e24dcca9e"
RXTX_WRITE_CHARACTERISTIC_UUID = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
RXTX_NOTIFY_CHARACTERISTIC_UUID = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
DEVICE_FW_UUID = "00002a26-0000-1000-8000-00805f9b34fb"
DEVICE_HW_UUID = "00002a27-0000-1000-8000-00805f9b34fb"

RING_NAME_PREFIXES = ("COLMI", "R02", "R03", "R06", "R09", "R10", "R12")


# Commands
def create_command(hex_string):
    bytes_array = [int(hex_string[i:i+2], 16) for i in range(0, len(hex_string), 2)]
    while len(bytes_array) < 15:
        bytes_array.append(0)
    checksum = sum(bytes_array) & 0xFF
    bytes_array.append(checksum)
    return bytes(bytes_array)


BATTERY_CMD = create_command("03")
SET_UNITS_METRICS = create_command("0a0200")   # not sent any more: it changes a ring setting and is not needed
ENABLE_RAW_SENSOR_CMD = create_command("a104")
DISABLE_RAW_SENSOR_CMD = create_command("a102")

HERE = os.path.dirname(os.path.abspath(__file__))
CONFIG_FILE = os.path.join(HERE, "config.json")
DATA_FOLDER = os.path.join(HERE, "raw_data")
INGESTION_URL = "https://ingestion.edgeimpulse.com"  # Base URL for ingestion

os.makedirs(DATA_FOLDER, exist_ok=True)
timestamp_now = datetime.now().strftime("%Y%m%d_%H%M%S")
filename = os.path.join(DATA_FOLDER, f"ring_data_{timestamp_now}.csv")
accel_filename = os.path.join(DATA_FOLDER, f"accel_{timestamp_now}.csv")


# Accelerometer decoding ---------------------------------------------------------------
# Packet A1 03: bytes 2-3 = Y, 4-5 = Z, 6-7 = X (axis names as in the original script).

def s12(hi, lo):
    """R02 firmware: 12-bit two's complement, high byte then low nibble. 512 counts per g."""
    v = (hi << 4) | (lo & 0x0F)
    return v - 4096 if v & 0x800 else v


def s16(hi, lo):
    """COLMI Ring 2 / RT12 firmware: signed 16-bit, high byte first. 8192 counts per g."""
    v = (hi << 8) | lo
    return v - 65536 if v & 0x8000 else v


LAYOUTS = {"r02": (s12, 512.0), "int16": (s16, 8192.0)}


def pick_layout(fw, hw):
    return "int16" if "RT12" in f"{fw or ''} {hw or ''}".upper() else "r02"


def tilt(x, y, z):
    """Roll and pitch in degrees from gravity. Only meaningful when the ring is nearly still."""
    roll = math.degrees(math.atan2(y, z))
    pitch = math.degrees(math.atan2(-x, math.hypot(y, z)))
    return roll, pitch


# Utils functions (original) -----------------------------------------------------------

def resample_data(input_file, resample_ms, columns, output_path=None):
    """Resample the data to a specified frequency in milliseconds and optionally save the result."""
    import pandas as pd
    frequency = f'{resample_ms}ms'
    df = pd.read_csv(input_file, parse_dates=['timestamp'])
    df = df.set_index('timestamp')
    df_resampled = df[columns].resample(frequency).mean().interpolate(method='linear')
    df_resampled = df_resampled.reset_index()
    if output_path:
        os.makedirs(os.path.dirname(output_path), exist_ok=True)
        df_resampled.to_csv(output_path, index=False)
        print(f"Resampled data saved to {output_path}")
    return df_resampled


def plot_data(df, columns, filename, label=None):
    """Plot specified columns from DataFrame and save graphs."""
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    graphs = os.path.join(HERE, "graphs")
    os.makedirs(graphs, exist_ok=True)
    base_filename = os.path.splitext(os.path.basename(filename))[0]
    if label:
        base_filename = f"{label}.{base_filename}"
    for column in columns:
        plt.figure(figsize=(10, 6))
        plt.plot(df['timestamp'], df[column], label=column, color='b', marker='.')
        plt.title(f"{column} over Time")
        plt.xlabel("Timestamp")
        plt.ylabel(column)
        plt.xticks(rotation=45)
        plt.legend()
        plt.tight_layout()
        output_path = os.path.join(graphs, f"{base_filename}_{column}.png")
        plt.savefig(output_path)
        print(f"Graph saved to {output_path}")
        plt.close()


def plot_overview(accel_csv):
    """One figure: acceleration (g) and tilt (deg) against time, one dot per real sample."""
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    import pandas as pd
    df = pd.read_csv(accel_csv)
    df["t_s"] = df["t_s"] - df["t_s"].iloc[0]
    # break the lines where no data came for more than 3 s (e.g. a reconnect)
    gaps = df.index[df["t_s"].diff() > 3.0]
    if len(gaps):
        blanks = pd.DataFrame({"t_s": df["t_s"].loc[gaps] - 0.5}, index=gaps - 0.5)
        df = pd.concat([df, blanks]).sort_index().reset_index(drop=True)
    t = df["t_s"]
    df = df.drop(columns=["timestamp"], errors="ignore")
    fig, (a1, a2) = plt.subplots(2, 1, figsize=(10, 6.5), sharex=True)
    for col, name in (("acc_x_g", "x"), ("acc_y_g", "y"), ("acc_z_g", "z"), ("acc_mag_g", "|a|")):
        a1.plot(t, df[col], marker=".", linewidth=1, label=name)
    a1.set_ylabel("acceleration (g)")
    a1.legend(ncol=4, loc="lower right")
    a1.grid(alpha=0.3)
    still = df["tilt_ok"] == 1
    a2.plot(t[still], df["roll_deg"][still], ".", label="roll")
    a2.plot(t[still], df["pitch_deg"][still], ".", label="pitch")
    a2.set_ylabel("tilt from gravity (deg)")
    a2.set_xlabel("time from first sample (s)")
    a2.legend(loc="lower right")
    a2.grid(alpha=0.3)
    a1.set_title(f"Colmi ring accelerometer, {int(df['acc_x_g'].notna().sum())} samples (about 1 per second)")
    fig.tight_layout()
    out = os.path.join(HERE, "graphs", os.path.splitext(os.path.basename(accel_csv))[0] + "_overview.png")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    fig.savefig(out, dpi=110)
    plt.close(fig)
    print(f"Graph saved to {out}")
    return out


def load_config():
    if os.path.exists(CONFIG_FILE):
        with open(CONFIG_FILE, "r") as file:
            return json.load(file)
    return {}


def save_config(config):
    with open(CONFIG_FILE, "w") as file:
        json.dump(config, file, indent=4)


def load_api_key():
    return load_config().get("EI_API_KEY")


def save_api_key(api_key):
    config = load_config()
    config["EI_API_KEY"] = api_key
    save_config(config)


def upload_to_edge_impulse(fullpath, label, api_key, category="training", metadata=None):
    """Upload a CSV file to Edge Impulse ingestion service (only with --ei_upload)."""
    import requests
    upload_url = f"{INGESTION_URL}/api/{category}/files"
    headers = {
        'x-label': label,
        'x-api-key': api_key,
        'x-metadata': json.dumps(metadata),
    }
    with open(fullpath, 'rb') as csv_file:
        files = {'data': (os.path.basename(fullpath), csv_file, 'text/csv')}
        res = requests.post(url=upload_url, headers=headers, files=files)
    if res.status_code == 200:
        print("Data successfully uploaded to Edge Impulse.")
    else:
        print(f"Failed to upload data: {res.status_code} - {res.text}")


def load_device_address():
    return load_config().get("device_address")


def save_device_address(address):
    # merge, so a saved Edge Impulse key is kept (the original overwrote the whole file)
    config = load_config()
    config["device_address"] = address
    save_config(config)


def beep(enabled, freq):
    if enabled:
        try:
            import winsound
            winsound.Beep(freq, 300)
        except Exception:
            pass


# Logger --------------------------------------------------------------------------------

RAW_HEADER = [
    "timestamp", "t_s", "payload", "accX", "accY", "accZ",
    "acc_x_g", "acc_y_g", "acc_z_g", "acc_mag_g", "roll_deg", "pitch_deg", "tilt_ok",
    "ppg", "ppg_max", "ppg_min", "ppg_diff",
    "spO2", "spO2_max", "spO2_min", "spO2_diff",
]
ACC_HEADER = [
    "timestamp", "t_s", "acc_x_g", "acc_y_g", "acc_z_g", "acc_mag_g",
    "roll_deg", "pitch_deg", "tilt_ok", "accX", "accY", "accZ", "session",
]


class RingLogger:
    def __init__(self, quiet):
        self.quiet = quiet
        self.raw_file = open(filename, mode="w", newline="")
        self.raw = csv.writer(self.raw_file)
        self.raw.writerow(RAW_HEADER)
        self.acc_file = open(accel_filename, mode="w", newline="")
        self.acc = csv.writer(self.acc_file)
        self.acc.writerow(ACC_HEADER)
        self.decode, self.lsb_per_g = LAYOUTS["r02"]
        self.t0 = time.perf_counter()
        self.session = 0
        self.n_acc = 0
        self.last_acc = 0.0
        self.battery = None
        self.battery_event = asyncio.Event()
        self.refused = 0
        self.last_refused = 0.0
        self.acc_times = []

    def set_layout(self, layout, lsb_per_g=None):
        self.decode, default = LAYOUTS[layout]
        self.lsb_per_g = lsb_per_g or default

    def close(self):
        for f in (self.raw_file, self.acc_file):
            try:
                f.close()
            except Exception:
                pass

    def handle_notification(self, _sender, data: bytearray):
        data = bytes(data)
        if len(data) != 16:
            return
        now = time.perf_counter()
        if data[0] == 0x03:
            self.battery = (data[1], bool(data[2]))
            self.battery_event.set()
            return
        if data[0] != 0xA1:
            return
        sub = data[1]
        if sub == 0xFF:            # refused, e.g. while charging
            self.refused += 1
            self.last_refused = now
            return

        row = dict.fromkeys(RAW_HEADER, "")
        row["timestamp"] = datetime.now().isoformat()
        row["t_s"] = f"{now - self.t0:.4f}"
        row["payload"] = data.hex()
        if sub == 0x01:
            row["spO2"] = (data[2] << 8) | data[3]
            row["spO2_max"] = data[5]
            row["spO2_min"] = data[7]
            row["spO2_diff"] = data[9]
        elif sub == 0x02:
            row["ppg"] = (data[2] << 8) | data[3]
            row["ppg_max"] = (data[4] << 8) | data[5]
            row["ppg_min"] = (data[6] << 8) | data[7]
            row["ppg_diff"] = (data[8] << 8) | data[9]
        elif sub == 0x03:
            x = self.decode(data[6], data[7])
            y = self.decode(data[2], data[3])
            z = self.decode(data[4], data[5])
            g = self.lsb_per_g
            xg, yg, zg = x / g, y / g, z / g
            mag = math.sqrt(xg * xg + yg * yg + zg * zg)
            roll, pitch = tilt(xg, yg, zg)
            ok = abs(mag - 1.0) < 0.1
            row.update(accX=x, accY=y, accZ=z,
                       acc_x_g=f"{xg:.5f}", acc_y_g=f"{yg:.5f}", acc_z_g=f"{zg:.5f}",
                       acc_mag_g=f"{mag:.4f}", roll_deg=f"{roll:.1f}", pitch_deg=f"{pitch:.1f}",
                       tilt_ok=int(ok))
            self.acc.writerow([row["timestamp"], row["t_s"], row["acc_x_g"], row["acc_y_g"], row["acc_z_g"],
                               row["acc_mag_g"], row["roll_deg"], row["pitch_deg"], row["tilt_ok"],
                               x, y, z, self.session])
            self.acc_file.flush()
            self.n_acc += 1
            self.last_acc = now
            self.acc_times.append(now)
            if not self.quiet:
                print(f"{now - self.t0:8.2f} s  #{self.n_acc:<4d} x {xg:+.3f}  y {yg:+.3f}  z {zg:+.3f} g"
                      f"  |a| {mag:.3f}  roll {roll:+6.1f}  pitch {pitch:+6.1f} deg{'' if ok else '  (moving)'}")
        # original rule: skip rows where ppg or spO2 read exactly zero (sensor not ready)
        if row["ppg"] == 0 or row["spO2"] == 0:
            return
        self.raw.writerow([row[c] for c in RAW_HEADER])
        self.raw_file.flush()


# Bluetooth -----------------------------------------------------------------------------

async def send_data_array(client, command, service_name):
    """Send data to RXTX or MAIN service's write characteristic."""
    try:
        if service_name == "MAIN":
            await client.write_gatt_char(MAIN_WRITE_CHARACTERISTIC_UUID, command)
        elif service_name == "RXTX":
            await client.write_gatt_char(RXTX_WRITE_CHARACTERISTIC_UUID, command)
    except Exception as e:
        print(f"Failed to send data to {service_name} service: {e}")
        raise


async def select_device(scan_s):
    """Scan for the ring. Picks it automatically when exactly one Colmi ring is seen."""
    print(f"Scanning {scan_s:.0f} s for the ring ...")
    found = await BleakScanner.discover(timeout=scan_s, return_adv=True)
    devices = sorted(found.values(), key=lambda da: da[1].rssi, reverse=True)
    rings = [d for d, a in devices if (a.local_name or d.name or "").upper().startswith(RING_NAME_PREFIXES)]
    if len(rings) == 1:
        print(f"Found {rings[0].name} [{rings[0].address}]")
        return rings[0]
    for i, (device, adv) in enumerate(devices):
        print(f"{i}: {adv.local_name or device.name} [{device.address}] {adv.rssi} dBm")
    if devices:
        choice = int(input("Select a device by entering its number: "))
        return devices[choice][0]
    return None


async def read_text(client, uuid):
    try:
        return (await client.read_gatt_char(uuid)).decode(errors="replace").strip("\x00 ")
    except Exception:
        return None


async def ask_battery(client, logger, wait=3.0):
    logger.battery_event.clear()
    await send_data_array(client, BATTERY_CMD, "RXTX")
    try:
        await asyncio.wait_for(logger.battery_event.wait(), wait)
    except asyncio.TimeoutError:
        pass
    return logger.battery


async def connect(address, args, on_disconnect):
    """Find the ring (it advertises only every few seconds) and connect, with retries."""
    device = await BleakScanner.find_device_by_address(address, timeout=args.scan)
    if device is None:
        return None
    for i in range(1, args.tries + 1):
        client = BleakClient(device, timeout=args.timeout, disconnected_callback=on_disconnect)
        try:
            print(f"Connecting (try {i}/{args.tries}) ...")
            await client.connect()
            return client
        except Exception as e:
            print(f"  failed: {type(e).__name__} {e}")
            await asyncio.sleep(1.0)
    return None


async def stream_session(client, logger, args, lost, remaining):
    """One connection: set up, wait off the charger, stream until `remaining` s are done or the link drops.
    Returns the seconds streamed in this session."""
    await client.start_notify(RXTX_NOTIFY_CHARACTERISTIC_UUID, logger.handle_notification)
    try:
        await client.start_notify(MAIN_NOTIFY_CHARACTERISTIC_UUID, logger.handle_notification)
    except Exception:
        pass   # not every ring has the MAIN service; the raw data come on RXTX
    await asyncio.sleep(1.0)

    fw = await read_text(client, DEVICE_FW_UUID)
    hw = await read_text(client, DEVICE_HW_UUID)
    layout = args.layout if args.layout != "auto" else pick_layout(fw, hw)
    logger.set_layout(layout, args.lsb_per_g)
    print(f"Firmware {fw}, hardware {hw}: accelerometer layout {layout}, {logger.lsb_per_g:g} counts per g")

    batt = await ask_battery(client, logger)
    if batt:
        print(f"Battery {batt[0]} %{' (charging)' if batt[1] else ''}")
    if batt and batt[1]:
        print(">>> The ring refuses to stream while charging. LIFT IT OFF THE CHARGER NOW. <<<")
        beep(args.beep, 800)
        t_wait = time.perf_counter()
        while not lost.is_set() and time.perf_counter() - t_wait < args.wait_charger:
            await asyncio.sleep(2.0)
            batt = await ask_battery(client, logger)
            if batt and not batt[1]:
                print("Off the charger.")
                break
    if lost.is_set():
        raise BleakError("link lost before streaming")

    print(f"Streaming ({remaining:.0f} s to go) ...")
    beep(args.beep, 1000)
    await send_data_array(client, ENABLE_RAW_SENSOR_CMD, "RXTX")
    t_on = time.perf_counter()
    last_enable = t_on
    first_acc = None
    try:
        while not lost.is_set():
            await asyncio.sleep(0.25)
            now = time.perf_counter()
            if logger.last_acc > t_on and first_acc is None:
                first_acc = logger.last_acc
            if first_acc is not None and now - first_acc >= remaining:
                break
            # watchdog: no accelerometer packet for 4 s -> ask again (refused, stalled or lost command)
            if now - max(logger.last_acc, last_enable) > 4.0:
                if logger.last_refused > last_enable:
                    print("  ring refused (A1 FF), still charging? asking again")
                else:
                    print("  no data for 4 s, sending the start command again")
                await send_data_array(client, ENABLE_RAW_SENSOR_CMD, "RXTX")
                last_enable = now
        if not lost.is_set():
            await send_data_array(client, DISABLE_RAW_SENSOR_CMD, "RXTX")
            await asyncio.sleep(0.3)
    except (BleakError, OSError) as e:
        print(f"  link problem during the stream: {type(e).__name__} {e}")
    if lost.is_set():
        print("  link lost")
    end = logger.last_acc if lost.is_set() else time.perf_counter()
    return (end - first_acc) if first_acc else 0.0


# Main
async def main(args, columns):
    device_address = args.address or load_device_address()
    if not device_address:
        selected_device = await select_device(args.scan)
        if not selected_device:
            print("No device selected. Exiting...")
            return
        device_address = selected_device.address
    save_device_address(device_address)

    logger = RingLogger(args.quiet)
    streamed = 0.0
    try:
        for attempt in range(1, args.reconnects + 2):
            if attempt > 1:
                print(f"\nReconnect {attempt - 1}/{args.reconnects}. If the ring is off the charger it may not "
                      f"advertise: put it on the charger for a few seconds, then lift it when asked.")
                beep(args.beep, 600)
            lost = asyncio.Event()
            client = await connect(device_address, args, lambda _c: lost.set())
            if client is None:
                print("Ring not found or could not connect. Charge it, keep it close to the PC, "
                      "and turn the phone's Bluetooth off.")
                if attempt > args.reconnects:
                    break
                continue
            print(f"Connected to device with address {device_address}!")
            logger.session = attempt
            try:
                streamed += await stream_session(client, logger, args, lost, args.duration - streamed)
            except (BleakError, OSError, asyncio.TimeoutError) as e:
                print(f"Link problem: {type(e).__name__} {e}")
            finally:
                if client.is_connected:
                    try:
                        await client.disconnect()
                    except Exception:
                        pass
            if streamed >= args.duration - 0.5:
                break
            print(f"Link lost after {streamed:.0f} of {args.duration} s.")
    finally:
        logger.close()
        n = logger.n_acc
        print(f"\nData saved to {filename}")
        print(f"Accelerometer only: {accel_filename}")
        if n >= 2:
            t = logger.acc_times
            gaps = sorted(b - a for a, b in zip(t, t[1:]))
            print(f"{n} accelerometer samples, {streamed:.0f} s streamed, "
                  f"median gap {1000 * gaps[len(gaps) // 2]:.0f} ms")
        else:
            print(f"{n} accelerometer samples")

    if args.resample and logger.n_acc >= 2:
        print(f"Note: resampling to {args.resample} ms only interpolates; the ring sends about 1 sample per second.")
        resampled_output_path = os.path.join(HERE, "resampled", f"{args.label}.{os.path.basename(filename)}") \
            if args.label else os.path.join(HERE, "resampled", os.path.basename(filename))
        df_resampled = resample_data(filename, args.resample, columns, output_path=resampled_output_path)
        if args.plot:
            plot_data(df_resampled, columns, filename, args.label)
        if args.ei_upload:
            metadata = {"timestamp": timestamp_now, "source": "Colmi ring"}
            api_key = load_api_key()
            if not api_key:
                api_key = input("Please enter your Edge Impulse API Key: ")
                save_api_key(api_key)
            upload_to_edge_impulse(resampled_output_path, args.label or "unlabeled", api_key, metadata=metadata)
    elif args.plot and logger.n_acc >= 2:
        import pandas as pd
        df = pd.read_csv(accel_filename, parse_dates=["timestamp"])
        plot_data(df, [c for c in columns if c in df.columns] or ["acc_x_g", "acc_y_g", "acc_z_g"],
                  accel_filename, args.label)
    if args.plot and logger.n_acc >= 2:
        plot_overview(accel_filename)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Bluetooth ring data logger")
    parser.add_argument("--duration", type=int, default=30, help="Seconds of streamed data to collect")
    parser.add_argument("--label", type=str, help="Label for the dataset")
    parser.add_argument("--axis", type=str, help="Columns to include in resampling and plotting, separated by commas")
    parser.add_argument("--resample", type=int, default=0,
                        help="Resampling period in ms (0 = off; it only interpolates the ~1 Hz samples)")
    parser.add_argument("--plot", action="store_true", help="Plot the selected columns")
    parser.add_argument("--ei_upload", action="store_true",
                        help="Upload the resampled file to Edge Impulse (only with a nonzero --resample "
                             "and at least 2 accelerometer samples)")
    # added
    parser.add_argument("--address", help="ring Bluetooth address (else config.json, else scan)")
    parser.add_argument("--scan", type=float, default=60, help="seconds to search for the ring")
    parser.add_argument("--tries", type=int, default=8, help="connect attempts per (re)connect")
    parser.add_argument("--timeout", type=float, default=60, help="seconds per connect attempt")
    parser.add_argument("--reconnects", type=int, default=3, help="reconnects after a dropped link")
    parser.add_argument("--wait-charger", type=float, default=180, help="seconds to wait for the ring to leave the charger")
    parser.add_argument("--layout", choices=["auto", "int16", "r02"], default="auto",
                        help="accelerometer packing. auto = int16 when the firmware or hardware string "
                             "contains RT12, else r02")
    parser.add_argument("--lsb-per-g", type=float, default=None, help="override counts per g")
    parser.add_argument("--beep", action="store_true", help="beep at lift / start / reconnect")
    parser.add_argument("--quiet", action="store_true", help="do not print every sample")

    args = parser.parse_args()
    columns = args.axis.split(",") if args.axis else ["acc_x_g", "acc_y_g", "acc_z_g", "ppg", "spO2"]

    try:
        asyncio.run(main(args, columns))
    except KeyboardInterrupt:
        print("Stopped.")
