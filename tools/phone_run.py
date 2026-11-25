"""
Drive one real Ring Recorder session on the phone over USB and check the result.
    python phone_run.py [seconds_of_data] [--no-install]
Installs the debug APK, grants the permissions, closes the QRing app (it holds the ring),
scans, checks, starts, follows the app log, waits for the save, pulls
Documents/Ring_logs/<session> to ..\\phone_runs and summarizes accel.csv.
"""
import csv, math, os, re, subprocess, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
APK = os.path.join(HERE, "..", "app", "build", "outputs", "apk", "debug", "app-debug.apk")
OUT = os.path.join(HERE, "..", "phone_runs")
PKG = "colmi.recorder"
ACT = PKG + "/.MainActivity"
os.environ["MSYS_NO_PATHCONV"] = "1"

args = [a for a in sys.argv[1:] if not a.startswith("--")]
seconds = int(args[0]) if args else 60
rate = next((a.split('=', 1)[1] for a in sys.argv[1:] if a.startswith('--rate=')), None)   #run-only rate, Hz
lines = []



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
        if not line or line.startswith("-"):
            continue
        lines.append(line)
        print("   phone| " + re.sub(r"^./RING\(\s*\d+\):\s*", "", line), flush=True)


def wait_for(pattern, timeout, since=0):
    t0 = time.time()
    rx = re.compile(pattern)
    while time.time() - t0 < timeout:
        for line in lines[since:]:
            if rx.search(line):
                return line
        time.sleep(0.5)
    return None


def cmd(c, **extra):
    a = ["shell", "am", "start", "-n", ACT, "--es", "cmd", c]
    for k, v in extra.items():
        a += ["--es", k, str(v)]
    adb(*a)


say(f"phone: {adb('shell', 'getprop', 'ro.product.model')}, Android {adb('shell', 'getprop', 'ro.build.version.release')}")
if "--no-install" not in sys.argv:
    say("installing " + os.path.basename(APK))
    adb("install", "-r", "-g", APK)
sdk = int(adb("shell", "getprop", "ro.build.version.sdk"))
for perm in (["android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"] if sdk >= 31
             else ["android.permission.ACCESS_FINE_LOCATION"]) + (["android.permission.POST_NOTIFICATIONS"] if sdk >= 33 else []):
    adb("shell", "pm", "grant", PKG, perm, check=False)
adb("shell", "svc", "bluetooth", "enable", check=False)
for p in adb("shell", "pm", "list", "packages").splitlines():
    name = p.replace("package:", "")
    if re.search(r"qring|colmi|smartring|qcwx|cq.ring", name, re.I) and name != PKG:
        say(f"closing {name} so it lets go of the ring")
        adb("shell", "am", "force-stop", name, check=False)

adb("logcat", "-c", check=False)
threading.Thread(target=follow, daemon=True).start()
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-n", ACT)
time.sleep(2)

say("scan")
cmd("scan", seconds=12)
if not wait_for(r"Found \d+ ring", 20):
    raise SystemExit("no ring found")
time.sleep(1)
say("check")
mark = len(lines)
cmd("check")
wait_for(r"firmware .* battery|Not reachable", 120, mark)
time.sleep(2)

say(f"start, {seconds} s of data" + (f" at {rate} Hz" if rate else ""))
mark = len(lines)
cmd("start", duration=seconds, **({"rate": rate} if rate else {}))
saved = wait_for(r"Saved to Documents/Ring_logs/(\S+) |Could not copy", seconds + 600, mark)
if not saved or "Could not" in saved:
    raise SystemExit("not saved: " + str(saved))
session = re.search(r"Ring_logs/(\S+) \(", saved).group(1)
say("pulling " + session)
os.makedirs(OUT, exist_ok=True)
adb("pull", f"/sdcard/Documents/Ring_logs/{session}", OUT)
root = os.path.join(OUT, session)
for d in sorted(os.listdir(root)):
    acc = os.path.join(root, d, "accel.csv")
    if not os.path.exists(acc):
        continue
    rows = list(csv.DictReader(open(acc)))
    t = [float(r["t_s"]) for r in rows]
    gaps = sorted(b - a for a, b in zip(t, t[1:]))
    distinct = len({(r["x_counts"], r["y_counts"], r["z_counts"]) for r in rows})
    mags = [float(r["mag_g"]) for r in rows if r["still"] == "1"]
    say(f"{d}: {len(rows)} samples over {t[-1] - t[0]:.1f} s, median gap {1000 * gaps[len(gaps) // 2]:.0f} ms, "
        f"max gap {1000 * gaps[-1]:.0f} ms, {distinct} different readings, links {sorted({r['link'] for r in rows})}, "
        f"still |a| median {sorted(mags)[len(mags) // 2] if mags else float('nan'):.3f} g")
    info = os.path.join(root, d, "info.txt")
    if os.path.exists(info):
        for line in open(info, encoding="utf-8"):
            if re.search(r"(?i)segment|rate|missed|left out|dropped|firmware", line):
                print("   info| " + line.rstrip())
say("files in " + os.path.abspath(root))
