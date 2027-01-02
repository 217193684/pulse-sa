"""Checks the remote's engine against the pretend TV. usage: test_core.py CLASSES_DIR (Android) or PROGRAM (iPhone)"""
import atexit, os, re, subprocess, sys, threading, time
here = os.path.dirname(os.path.abspath(__file__)); cp = sys.argv[1]; fails = 0
def ok(c, name):
    global fails; fails += not c; print("PASS" if c else "FAIL", name, flush=True)
    if not c: print("    app:", "".join(a.o[-4:]), "    tv:", tv.log()[-300:])
class App:
    def __init__(s, st, mine="127.0.0.77"):
        s.p = subprocess.Popen([*(["java", "-cp", cp, "Try"] if os.path.isdir(cp) else [os.path.abspath(cp)]), mine, st], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True); atexit.register(s.p.kill); s.o = []
        threading.Thread(target=lambda: [s.o.append(l) for l in s.p.stdout], daemon=True).start()
    def do(s, *c):
        for x in c: s.p.stdin.write(x + "\n")
        s.p.stdin.flush()
    def see(s, t, sec=15, frm=0):
        e = time.time() + sec
        while time.time() < e:
            if re.search(t, "".join(s.o[frm:])): return True
            time.sleep(.05)
        return False
class TV:
    def __init__(s, *k):
        s.f = "/tmp/tv.log"; open(s.f, "w").close(); s.p = subprocess.Popen([sys.executable, here + "/fake_tv.py", s.f, *k]); atexit.register(s.p.kill); s.see("UP"); time.sleep(.5)
    def log(s): return open(s.f).read()
    def see(s, t, sec=15):
        e = time.time() + sec
        while time.time() < e:
            m = re.search(t, s.log())
            if m: return m
            time.sleep(.05)
def clean(f):
    if os.path.exists(f): os.remove(f)

clean("/tmp/a.st"); tv = TV("atv"); a = App("/tmp/a.st")
a.do("scan"); ok(a.see(r'"type":"atv"'), "scan finds the Android TV"); ok(a.see(r'"on":false', 30), "scan finishes")
a.do("open 127.0.0.1 atv Supersonic TV"); ok(a.see('"s":"code"'), "asks for the code")
code = tv.see(r"CODE (\w{6})")[1]
a.do("code 12345G"); ok(a.see('badcode'), "rejects a code that isn't one")
bad = "%02X" % (int(code[:2], 16) ^ 1) + code[2:]; n = len(a.o); a.do("code " + bad); ok(a.see('badcode', frm=n), "rejects a wrong code, keeps the same one on screen")
a.do("code " + code.lower()); ok(a.see('"s":"ready"'), "pairs and connects"); ok(bool(tv.see("CONNECTED")), "TV agrees")
ok(a.see(r'"level":12,"max":100'), "shows volume"); ok(a.see("launcherx"), "knows the app on screen")
names = "HOME BACK UP DOWN LEFT RIGHT OK VOLUP VOLDOWN MUTE CHUP CHDOWN INPUT SETTINGS MENU GUIDE INFO PLAYPAUSE REW FF NEXT PREV RED GREEN YELLOW BLUE DEL ENTER CC D0 D5 D9 SEARCH".split()
a.do(*["key " + k for k in names]); tv.see("KEY SEARCH")
got = re.findall(r"KEY (\S+) SHORT", tv.log())
want = "HOME BACK DPAD_UP DPAD_DOWN DPAD_LEFT DPAD_RIGHT DPAD_CENTER VOLUME_UP VOLUME_DOWN VOLUME_MUTE CHANNEL_UP CHANNEL_DOWN TV_INPUT SETTINGS MENU GUIDE INFO MEDIA_PLAY_PAUSE MEDIA_REWIND MEDIA_FAST_FORWARD MEDIA_NEXT MEDIA_PREVIOUS PROG_RED PROG_GREEN PROG_YELLOW PROG_BLUE DEL ENTER CAPTIONS 0 5 9 SEARCH".split()
ok(got == want, "every button reaches the TV, in order"); 
if got != want: print(got)
a.do("key OK 1", "key OK 2"); ok(bool(tv.see("DPAD_CENTER START_LONG\nKEY DPAD_CENTER END_LONG")), "long press")
a.do("text Usizo é 1"); ok(bool(tv.see("TEXT 'Usizo é 1' 5 9")), "typing")
a.do("launch com.netflix.ninja"); ok(bool(tv.see("LAUNCH market://launch")) and a.see("com.netflix.ninja"), "opens an app")
n = len(a.o); a.do("key POWER"); ok(a.see(r'"power","on":false', frm=n), "power off shows"); n = len(a.o); a.do("key POWER"); ok(a.see(r'"power","on":true', frm=n), "power on shows")
ok(bool(tv.see("PONG 2", 15)), "answers the TV's pings"); ok(a.p.poll() is None, "still running")
n = len(a.o); a.do("key STOP"); tv.see("DROP"); ok(a.see('"s":"ready"', frm=n), "reconnects by itself after a drop")
n = len(a.o); a.do("sleep"); time.sleep(1); c0 = tv.log().count("KEY HOME"); a.do("key HOME"); ok(a.see('"s":"ready"', frm=n), "a press reconnects"); time.sleep(.7); ok(tv.log().count("KEY HOME") == c0 + 1, "and that press still arrives")
a.do("quit"); a.p.wait(); a = App("/tmp/a.st"); a.do("wake"); ok(a.see('"s":"ready"') and not a.see('"s":"code"', 1), "app restart needs no code")
tv.p.kill(); tv.p.wait(); ok(a.see('"s":"failed".*', 60), "TV switched off gives a clear message"); print("   ", a.o[-1].strip())
tv = TV("atv"); n = len(a.o); a.do("wake"); ok(a.see('"s":"code"', frm=n), "TV that forgot the phone asks again")
n = len(a.o); a.do("open 127.0.0.1 atv X"); ok(a.see('"s":"code"', frm=n), "starting over gives a new code"); time.sleep(.5)
a.do("code " + re.findall(r"CODE (\w{6})", tv.log())[-1]); ok(a.see('"s":"ready"', frm=n), "new code works")
a.do("quit"); tv.p.kill(); tv.p.wait()

clean("/tmp/w.st"); tv = TV("webos"); a = App("/tmp/w.st"); a.do("scan"); ok(a.see('"type":"webos"'), "webOS: found")
a.do("open 127.0.0.1 webos W"); ok(a.see('"s":"allow"'), "webOS: asks to allow"); ok(a.see('"s":"ready"'), "webOS: connects"); ok(a.see('"level":8') and a.see('"id":"netflix"'), "webOS: volume and app")
a.do("key UP", "key OK", "key VOLUP", "text héllo \"q\"", "key DEL", "launch netflix", "key POWER"); tv.see("turnOff"); l = tv.log()
ok(all(x in l for x in ["name:UP", "name:ENTER", "name:VOLUMEUP", 'héllo \\"q\\"', "deleteCharacters", '"id": "netflix"', "turnOff"]), "webOS: buttons, typing, apps, power")
a.do("quit"); a.p.wait(); a = App("/tmp/w.st"); a.do("wake"); ok(a.see('"s":"ready"') and bool(tv.see("REGISTERED KEY1")), "webOS: remembers"); ok(not a.see('"allow"', .2), "webOS: no second prompt"); a.do("quit"); tv.p.kill(); tv.p.wait()

clean("/tmp/r.st"); tv = TV("roku"); a = App("/tmp/r.st"); a.do("scan"); ok(a.see(r'"type":"roku","name":"Lounge & TV"'), "Roku: found")
a.do("open 127.0.0.1 roku R"); ok(a.see('"s":"ready"') and a.see('"id":"12"'), "Roku: connects"); a.do("key OK", "text a b&", "launch 837", "key GUIDE"); tv.see("launch/837"); l = tv.log()
ok(all(x in l for x in ["/keypress/Select", "Lit_a", "Lit_%20", "Lit_%26"]), "Roku: buttons and typing"); ok(a.see("doesn't have that button"), "Roku: says when a button is missing")
a.do("quit"); tv.p.kill(); tv.p.wait()
clean("/tmp/d.st"); tv = TV("adb"); a = App("/tmp/d.st"); a.do("scan"); ok(a.see('"type":"adb"'), "plain Android: found")
a.do("open 127.0.0.1 adb D"); ok(a.see('"allow"'), "plain Android: asks to allow"); ok(a.see('"s":"ready"'), "plain Android: key accepted, connects")
a.do("key UP", "key OK 1", "text it's ok", "launch com.netflix.ninja", "app"); ok(a.see('"id":"com.netflix.ninja"'), "plain Android: names the app"); l = tv.log()
ok(all(x in l for x in ["SH input keyevent 19", "--longpress 23", "SH input text 'it'\\''s%sok'", "monkey -p com.netflix.ninja"]), "plain Android: buttons and typing")
n = len(a.o); a.do("sleep", "wake"); ok(a.see('"s":"ready"', frm=n) and "SIGNED" in tv.log() and not any('"allow"' in x for x in a.o[n:]), "plain Android: remembered"); a.do("quit"); tv.p.kill(); tv.p.wait()
a = App("/tmp/r2.st", "127.0.0.77"); a.do("ip 127.0.0.9"); ok(a.see("Nothing answered", 30), "wrong address explains itself"); a.do("quit")
print("FAILED:" if fails else "ALL PASSED", fails or ""); sys.exit(fails > 0)
