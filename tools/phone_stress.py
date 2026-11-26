"""
Screen-off, Doze and reconnect test on the phone over USB.
    python phone_stress.py [seconds_of_data]
Starts a recording, then: screen off (+10 s after the first sample), Doze forced (+30 s),
Bluetooth off (+60 s) and back on (+70 s) to force a reconnect. The app must keep recording,
reconnect by itself, stop by itself and save. Then the files are pulled and checked.
"""
import csv, os, re, subprocess, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
APK = os.path.join(HERE, "..", "app", "build", "outputs", "apk", "debug", "app-debug.apk")
OUT = os.path.join(HERE, "..", "phone_runs")
PKG = "colmi.recorder"
ACT = PKG + "/.MainActivity"
os.environ["MSYS_NO_PATHCONV"] = "1"
seconds = int(sys.argv[1]) if len(sys.argv) > 1 else 150
lines = []
events = []



def find_adb():
    """adb: $ADB, else sdk.dir in ../local.properties, else $ANDROID_HOME / $ANDROID_SDK_ROOT, else adb on PATH."""
    import shutil
    if os.environ.get("ADB"):
        return os.environ["ADB"]
    exe = "adb.exe" if os.name == "nt" else "adb"
    sdks = []
    props = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "local.properties")
    if os.path.exists(props):
        for line in open(props, encoding="utf-8"):
            if line.startswith("sdk.dir="):
                sdks.append(line.split("=", 1)[1].strip().replace("\\:", ":").replace("\\\\", "\\"))
    sdks += [os.environ[k] for k in ("ANDROID_HOME", "ANDROID_SDK_ROOT") if os.environ.get(k)]
    for sdk in sdks:
        if os.path.exists(os.path.join(sdk, "platform-tools", exe)):
            return os.path.join(sdk, "platform-tools", exe)
    return shutil.which("adb") or "adb"


ADB = find_adb()

def adb(*a, check=True):
    r = subprocess.run([ADB, *a], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise SystemExit(f"adb {' '.join(a)} failed: {r.stderr.strip() or r.stdout.strip()}")
    return r.stdout.strip()


def say(m):
    print(time.strftime("[%H:%M:%S] ") + m, flush=True)


def follow():
    p = subprocess.Popen([ADB, "logcat", "-v", "brief", "RING:I", "*:S"], stdout=subprocess.PIPE,
                         stderr=subprocess.DEVNULL, text=True, encoding="utf-8", errors="replace")
    for line in p.stdout:
        line = line.rstrip()
        if line and not line.startswith("-"):
            lines.append((time.time(), line))
            print("   phone| " + re.sub(r"^./RING\(\s*\d+\):\s*", "", line), flush=True)


def wait_for(pattern, timeout, since=0):
    t0 = time.time()
    rx = re.compile(pattern)
    while time.time() - t0 < timeout:
        for _, line in lines[since:]:
            if rx.search(line):
                return line
        time.sleep(0.5)
    return None


def event(name, *cmd):
    events.append((time.time(), name))
    say(">>> " + name)
    adb(*cmd, check=False)


say(f"phone: {adb('shell', 'getprop', 'ro.product.model')}, Android {adb('shell', 'getprop', 'ro.build.version.release')}")
adb("install", "-r", "-g", APK)
for perm in ["android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT", "android.permission.POST_NOTIFICATIONS"]:
    adb("shell", "pm", "grant", PKG, perm, check=False)
adb("shell", "am", "force-stop", "com.app.cq.ring", check=False)
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", check=False)
adb("logcat", "-c", check=False)
threading.Thread(target=follow, daemon=True).start()
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-n", ACT)          # app 1.6 connects the paired ring by itself
line = wait_for(r": battery \d+%|cannot be reached|No ring is paired", 120)
if not line or "battery" not in line:
    raise SystemExit("ring not connected: " + str(line))
if "on the charger" in line:
    say("ring is on the charger: waiting for it to be lifted (Record does not start by itself)")
    if not wait_for(r"off the charger: ready to record", 300):
        raise SystemExit("ring stayed on the charger")
time.sleep(1)
mark = len(lines)
adb("shell", "am", "start", "-n", ACT, "--es", "cmd", "record", "--es", "duration", str(seconds))
if not wait_for(r"Session ", 30, mark) or wait_for(r"Not recording:", 1, mark):
    raise SystemExit("Record refused: " + str(wait_for(r"Not recording:", 1, mark)))
time.sleep(12)          #the app logs nothing per sample; let it stream a while before the first event

event("screen off", "shell", "input", "keyevent", "KEYCODE_SLEEP")
time.sleep(20)
event("force Doze", "shell", "dumpsys", "deviceidle", "force-idle")
say("doze state: " + adb("shell", "dumpsys", "deviceidle", "get", "deep", check=False))
time.sleep(30)
event("Bluetooth OFF", "shell", "cmd", "bluetooth_manager", "disable")
time.sleep(10)
event("Bluetooth ON", "shell", "cmd", "bluetooth_manager", "enable")

saved = wait_for(r"Saved to Documents/Ring_logs/(\S+) |Could not copy", seconds + 300, mark)
adb("shell", "dumpsys", "deviceidle", "unforce", check=False)
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", check=False)
if not saved or "Could not" in saved:
    raise SystemExit("not saved: " + str(saved))
session = re.search(r"Ring_logs/(\S+) \(", saved).group(1)
adb("pull", f"/sdcard/Documents/Ring_logs/{session}", OUT)
root = os.path.join(OUT, session)

# map PC event times onto the recording's unix_ms clock (phone clock ~ PC clock, both NTP)
for d in sorted(os.listdir(root)):
    acc = os.path.join(root, d, "accel.csv")
    if not os.path.exists(acc):
        continue
    rows = list(csv.DictReader(open(acc)))
    u = [int(r["unix_ms"]) / 1000 for r in rows]
    gaps = [(b - a, a) for a, b in zip(u, u[1:])]
    say(f"{d}: {len(rows)} samples over {u[-1] - u[0]:.1f} s, links {sorted({r['link'] for r in rows})}")
    for g, at in sorted(gaps, reverse=True)[:4]:
        say(f"   gap {g:.1f} s starting {at - u[0]:.1f} s into the recording")
    for et, name in events:
        n_before = sum(1 for x in u if et - 20 <= x < et)
        n_after = sum(1 for x in u if et <= x < et + 20)
        say(f"   {name:14s} at {et - u[0]:6.1f} s: samples in 20 s before {n_before}, after {n_after}")
say("files in " + os.path.abspath(root))
