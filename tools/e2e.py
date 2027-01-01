"""Uses the finished APK on an emulator against the pretend TV. usage: e2e.py APK OUTDIR CLASSES_DIR"""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET
apk, out, cp = sys.argv[1:4]; os.makedirs(out, exist_ok=True); fails = []
here = os.path.dirname(os.path.abspath(__file__)); LOG = "/tmp/e2e_tv.log"; open(LOG, "w").close()
def adb(*a, t=60): return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=t).stdout
def sh(c, t=60): return adb("shell", c, t=t)
def ok(c, n):
    print("PASS" if c else "FAIL", n, flush=True)
    if not c: fails.append(n); shot("fail%d" % len(fails))
def shot(n): open(f"{out}/{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
def nodes():
    sh("rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml >/dev/null 2>&1"); x = sh("cat /sdcard/w.xml")
    try: return [(n.get("text") or "", n.get("content-desc") or "", list(map(int, re.findall(r"\d+", n.get("bounds"))))) for n in ET.fromstring(x[x.index("<?xml"):]).iter("node")]
    except Exception: return []
def find(t, sec=30):
    e = time.time() + sec
    while time.time() < e:
        for a, b, r in nodes():
            if re.fullmatch(t, a) or re.fullmatch(t, b): return r
        time.sleep(.5)
def tap(t, sec=30):
    r = find(t, sec)
    if not r: ok(False, f"find '{t}'"); return
    sh(f"input tap {(r[0]+r[2])//2} {(r[1]+r[3])//2}")
def tv(p, sec=15):
    e = time.time() + sec
    while time.time() < e:
        m = re.findall(p, open(LOG).read())
        if m: return m
        time.sleep(.2)
    return []
fake = subprocess.Popen([sys.executable, here + "/fake_tv.py", LOG, "atv"]); tv("UP")
print(adb("install", "-r", apk, t=180)); adb("logcat", "-c")
def wifi():
    for _ in range(40):
        if "inet 10." in sh("ip -4 addr show wlan0") and "State: CONNECTED" in sh("dumpsys connectivity | grep -i wifi | sed 's/state: CONNECTED/State: CONNECTED/'"): return True
        time.sleep(3)
print("wifi:", wifi()); time.sleep(10)
sh("settings put secure show_ime_with_hard_keyboard 0"); sh("am start -W -n za.co.tvremote/.MainActivity")
r = find(r".*10\.0\.2\.2( .*)?", 40); shot("1_find"); 
if not r: print("retry, wifi:", wifi()); tap("Search again"); r = find(r".*10\.0\.2\.2.*", 60); shot("1_find")
ok(bool(r), "finds the TV on the network")
if r: sh(f"input tap {(r[0]+r[2])//2} {(r[1]+r[3])//2}")
c = tv(r"CODE (\w{6})", 25); ok(bool(c), "TV shows a pairing code"); time.sleep(3); shot("2_pair")
if c: sh("input text " + c[-1])
ok(bool(tv("CONNECTED", 20)), "pairs and connects"); ok(bool(find(".*Connected", 20)), "screen says Connected"); time.sleep(1); shot("3_remote")
for label, k in [("Up", "DPAD_UP"), ("Down", "DPAD_DOWN"), ("Left", "DPAD_LEFT"), ("Right", "DPAD_RIGHT"), ("OK", "DPAD_CENTER"), ("Back", "BACK"), ("Home", "HOME"), ("TV menu", "SETTINGS"), ("Mute", "VOLUME_MUTE"), ("Input, HDMI", "TV_INPUT"), ("Channel up", "CHANNEL_UP")]:
    tap(label); got = tv(rf"KEY {k} SHORT", 6); last = re.findall(r"KEY (\S+)", open(LOG).read())[-1:]; ok(bool(got) and last == [k], f"button {label}")
# hit every corner of the buttons next to the ring
for label, k in [("Home", "HOME"), ("Back", "BACK"), ("TV menu", "SETTINGS")]:
    r = find(label)
    for fx, fy in [(.15, .2), (.85, .2), (.5, .1), (.5, .9)]:
        sh(f"input tap {int(r[0]+(r[2]-r[0])*fx)} {int(r[1]+(r[3]-r[1])*fy)}"); time.sleep(.5)
        ok(re.findall(r"KEY (\S+)", open(LOG).read())[-1] == k, f"{label} at {fx},{fy}")
tap("Power"); ok(bool(tv("KEY POWER", 6)) and bool(find(".*asleep", 10)), "power off shows on screen"); tap("Power")
n = len(tv("KEY VOLUME_UP") if "KEY VOLUME_UP" in open(LOG).read() else []); sh("input keyevent 24"); ok(len(tv("KEY VOLUME_UP", 6)) > n, "phone's own volume button")
tap("Netflix"); ok(bool(tv("LAUNCH .*netflix", 6)), "opens Netflix")
tap("Type"); time.sleep(1.5); sh("input text Skeem%sSaam"); shot("4_type"); tap("Send"); ok(bool(tv("TEXT 'Skeem Saam'", 6)), "types on the TV"); sh("input keyevent 4"); time.sleep(.5); sh("input keyevent 4") if find("Type on the TV", 1) else None
n = open(LOG).read().count("CONNECTED"); sh("input keyevent 3"); time.sleep(3); sh("am start -n za.co.tvremote/.MainActivity"); time.sleep(4); ok(open(LOG).read().count("CONNECTED") == n + 1, "comes back by itself after leaving the app")
n += 1; sh("am force-stop za.co.tvremote"); sh("am start -n za.co.tvremote/.MainActivity"); time.sleep(6); ok(open(LOG).read().count("CONNECTED") == n + 1 and len(tv("CODE")) == 1, "full restart needs no new code"); shot("5_restart")
n = open(LOG).read().count("CONNECTED"); sh("svc wifi disable"); time.sleep(8); shot("5b_nowifi"); sh("svc wifi enable"); time.sleep(3); print("wifi:", wifi()); time.sleep(5)
if open(LOG).read().count("CONNECTED") == n: tap("Mute")
time.sleep(8); ok(open(LOG).read().count("CONNECTED") > n, "recovers after Wi-Fi drops")
fake.kill(); fake.wait(); ok(bool(find("Try again", 60)), "TV off: clear message"); shot("6_off")
open(f"{out}/tv.log", "w").write(open(LOG).read()); crash = adb("logcat", "-d", "-b", "crash"); ok("za.co.tvremote" not in crash, "no crashes"); open(f"{out}/logcat.txt", "w").write(crash + adb("logcat", "-d")[-60000:])
# plain Android path: the emulator itself is the TV
p = subprocess.Popen(["java", "-cp", cp, "Try", "127.0.0.77", "/tmp/adb.st"], stdin=subprocess.PIPE, stdout=open("/tmp/adb.out", "w"), text=True)
def do(x): p.stdin.write(x + "\n"); p.stdin.flush()
def saw(t, sec=15):
    e = time.time() + sec
    while time.time() < e:
        if re.search(t, open("/tmp/adb.out").read()): return True
        time.sleep(.3)
    return False
do("open 127.0.0.1 adb Plain"); print("auth asked:", saw('"allow"', 6))
if "allow" in open("/tmp/adb.out").read(): shot("7_allow"); tap("Allow|ALLOW", 15)
ok(saw('"s":"ready"', 30), "plain Android: connects")
do("launch com.android.settings"); time.sleep(4); do("app"); ok(saw('"app","id":"com.android.settings"'), "plain Android: opens and names an app")
do("key HOME"); time.sleep(4); ok("com.android.settings" not in sh("dumpsys window | grep mCurrentFocus"), "plain Android: Home button"); do("quit")
open(f"{out}/adb.txt", "w").write(open("/tmp/adb.out").read())
print("FAILED" if fails else "ALL PASSED", fails); sys.exit(bool(fails))
