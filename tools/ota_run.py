"""
Flash one firmware image to the ring from the phone (firmware study, debug build), then check it.
    python ota_run.py <image.bin>
Installs the debug APK, copies the image to the app's folder, closes QRing, lets the app connect the
ring and read its battery, lets go of the ring, sends the image (SHA-256 gate in the app), waits for the
reboot and connects again to read the firmware string.
"""
import hashlib, os, re, subprocess, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
APK = os.path.join(HERE, "..", "app", "build", "outputs", "apk", "debug", "app-debug.apk")
PKG = "colmi.recorder"
ACT = PKG + "/.MainActivity"
TMP = "/data/local/tmp/ota.bin"
REMOTE = "/data/user/0/colmi.recorder/files/ota.bin"
os.environ["MSYS_NO_PATHCONV"] = "1"
image = os.path.abspath(sys.argv[1])
sha = hashlib.sha256(open(image, "rb").read()).hexdigest()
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


def say(m): print(time.strftime("[%H:%M:%S] ") + m, flush=True)


def follow():
    p = subprocess.Popen([ADB, "logcat", "-v", "brief", "RING:I", "*:S"], stdout=subprocess.PIPE,
                         stderr=subprocess.DEVNULL, text=True, encoding="utf-8", errors="replace")
    for line in p.stdout:
        line = line.rstrip()
        if line and not line.startswith("-"):
            lines.append(line)
            print("   phone| " + re.sub(r"^./RING\(\s*\d+\):\s*", "", line), flush=True)


def wait_for(pattern, timeout, since=0):
    t0 = time.time(); rx = re.compile(pattern)
    while time.time() - t0 < timeout:
        for line in lines[since:]:
            if rx.search(line): return line
        time.sleep(0.5)
    return None


def cmd(c, **extra):
    a = ["shell", "am", "start", "-n", ACT, "--es", "cmd", c]
    for k, v in extra.items(): a += ["--es", k, str(v)]
    adb(*a)


say(f"image {os.path.basename(image)} sha256 {sha}")
adb("install", "-r", "-g", APK)
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-n", ACT)          # creates the app's external files folder
time.sleep(2)
adb("push", image, TMP)
adb("shell", "run-as", PKG, "cp", TMP, "files/ota.bin")
say("on phone: " + adb("shell", "run-as", PKG, "ls", "-l", "files/ota.bin"))
adb("shell", "am", "force-stop", "com.app.cq.ring", check=False)
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", check=False)
adb("logcat", "-c", check=False)
threading.Thread(target=follow, daemon=True).start()
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-n", ACT)
time.sleep(2)
#app 1.6 connects the paired ring by itself when it opens and reports its battery
line = wait_for(r": battery \d+%|cannot be reached", 120)
if not line or "cannot be reached" in line: raise SystemExit("ring not reachable: " + str(line))
batt = re.search(r"battery (\d+)%", line)
if not batt or int(batt.group(1)) < 40: raise SystemExit("battery too low for a firmware update: " + line)
mark = len(lines)
cmd("disconnect")                                 # the held link must not share the ring with the update
if not wait_for(r"Disconnected ", 30, mark): raise SystemExit("could not let go of the ring")
time.sleep(2)

say(">>> flashing")
mark = len(lines)
cmd("ota", file=REMOTE, sha256=sha)
end = wait_for(r"OTA: finished|OTA: stopped|does not match|cannot read|no ring listed", 900, mark)
say("result: " + str(end))
if not end or "finished" not in end:
    raise SystemExit("flash did not finish")

say("waiting 25 s for the ring to restart")
time.sleep(25)
mark = len(lines)
cmd("connect")
line = wait_for(r"connected, firmware", 300, mark)
say(f"after the update: {line}")
