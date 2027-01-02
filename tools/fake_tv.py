"""A pretend TV for testing. Speaks the real protocols and logs what the remote does.

usage: fake_tv.py LOGFILE [atv|webos|roku ...]   (needs: androidtvremote2 pyOpenSSL cryptography websockets)
"""
import asyncio, datetime, hashlib, http.server, json, os, socket, sys, threading, time
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID
from OpenSSL import SSL, crypto
from androidtvremote2 import polo_pb2 as P, remotemessage_pb2 as R

LOG = open(sys.argv[1], "a", buffering=1)
KINDS = sys.argv[2:] or ["atv"]
lock = threading.Lock()
def log(*a):
    with lock: print(*a, file=LOG)

key = rsa.generate_private_key(65537, 2048)
cn = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "atvremote/fake/fake/Supersonic TV")])
now = datetime.datetime.now(datetime.timezone.utc)
cert = (x509.CertificateBuilder().subject_name(cn).issuer_name(cn).public_key(key.public_key()).serial_number(7)
        .not_valid_before(now - datetime.timedelta(1)).not_valid_after(now + datetime.timedelta(900)).sign(key, hashes.SHA256()))
open("/tmp/fake.pem", "wb").write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
                                  + cert.public_bytes(serialization.Encoding.PEM))
paired = set()

def b(n): return n.to_bytes((n.bit_length() + 7) // 8, "big")
def pem_id(c): return c.digest("sha256")

def recvmsg(c, cls):
    n = s = 0
    while True:
        x = c.recv(1)[0]; n |= (x & 127) << s; s += 7
        if x < 128: break
    d = b""
    while len(d) < n: d += c.recv(n - len(d))
    m = cls(); m.ParseFromString(d); return m
def sendmsg(c, m):
    d = m.SerializeToString(); n = len(d); h = b""
    while n > 127: h += bytes([n & 127 | 128]); n >>= 7
    # split the packet on purpose: real networks do
    d = h + bytes([n]) + d; c.sendall(d[:1]); time.sleep(.01); c.sendall(d[1:])

def tls(port, check, handler):
    def verify(conn, c, err, depth, ok): return True if not check else pem_id(c) in paired
    ctx = SSL.Context(SSL.TLS_SERVER_METHOD); ctx.use_certificate_chain_file("/tmp/fake.pem"); ctx.use_privatekey_file("/tmp/fake.pem")
    ctx.set_session_id(b"fake"); ctx.set_verify(SSL.VERIFY_PEER | SSL.VERIFY_FAIL_IF_NO_PEER_CERT, verify)
    s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(("0.0.0.0", port)); s.listen(20)
    def one(raw):
        try:
            c = SSL.Connection(ctx, raw); c.set_accept_state(); c.do_handshake(); handler(c)
        except Exception as e:
            if "Unexpected EOF" not in repr(e) and "SysCallError" not in repr(e): log("conn", port, type(e).__name__, str(e)[:120])
        finally: raw.close()
    while True: threading.Thread(target=one, args=(s.accept()[0],), daemon=True).start()

def om():
    m = P.OuterMessage(); m.protocol_version = 2; m.status = 200; return m
def pair(c):
    m = recvmsg(c, P.OuterMessage); assert m.pairing_request.service_name == "atvremote"; log("PAIR from", m.pairing_request.client_name)
    r = om(); r.pairing_request_ack.server_name = "fake"; sendmsg(c, r)
    m = recvmsg(c, P.OuterMessage); assert m.options.input_encodings[0].symbol_length == 6 and m.options.preferred_role == 1
    r = om(); e = r.options.input_encodings.add(); e.type = 3; e.symbol_length = 6; r.options.preferred_role = 1; sendmsg(c, r)
    m = recvmsg(c, P.OuterMessage); assert m.configuration.client_role == 1 and m.configuration.encoding.type == 3
    r = om(); r.configuration_ack.SetInParent(); sendmsg(c, r)
    cc = c.get_peer_certificate(); k = cc.to_cryptography().public_key().public_numbers(); t = key.public_key().public_numbers()
    nonce = os.urandom(2); h = hashlib.sha256(b(k.n) + b(k.e) + b(t.n) + b(t.e) + nonce).digest()
    log("CODE", (h[:1] + nonce).hex().upper())
    m = recvmsg(c, P.OuterMessage)
    if m.secret.secret != h: log("BAD SECRET"); r = om(); r.status = 402; sendmsg(c, r); return
    paired.add(pem_id(cc)); r = om(); r.secret_ack.secret = h; sendmsg(c, r); log("PAIRED"); time.sleep(.5)

state = {"vol": 12, "mute": False, "on": True, "app": "com.google.android.apps.tv.launcherx"}
def remote(c):
    wl = threading.Lock()
    def tx(m):
        with wl: sendmsg(c, m)
    def vol():
        m = R.RemoteMessage(); v = m.remote_set_volume_level; v.volume_max = 100; v.volume_level = state["vol"]; v.volume_muted = state["mute"]; tx(m)
    def app():
        m = R.RemoteMessage(); k = m.remote_ime_key_inject; k.app_info.counter = 5; k.app_info.app_package = state["app"]; k.text_field_status.counter_field = 9; tx(m)
    def start():
        m = R.RemoteMessage(); m.remote_start.started = state["on"]; m.remote_start.SetInParent(); tx(m)
    m = R.RemoteMessage(); m.remote_configure.code1 = 639; m.remote_configure.device_info.model = "Supersonic"; tx(m)
    m = recvmsg(c, R.RemoteMessage); assert m.remote_configure.code1 & 2
    m = R.RemoteMessage(); m.remote_set_active.SetInParent(); tx(m)
    m = recvmsg(c, R.RemoteMessage); assert m.remote_set_active.active == 615, m
    log("CONNECTED"); start(); vol(); app()
    def ping():
        i = 0
        try:
            while True:
                time.sleep(5); i += 1; p = R.RemoteMessage(); p.remote_ping_request.val1 = i; tx(p)
        except Exception: pass
    threading.Thread(target=ping, daemon=True).start()
    while True:
        m = recvmsg(c, R.RemoteMessage)
        if m.HasField("remote_ping_response"): log("PONG", m.remote_ping_response.val1)
        elif m.HasField("remote_key_inject"):
            k = R.RemoteKeyCode.Name(m.remote_key_inject.key_code)[8:]; log("KEY", k, R.RemoteDirection.Name(m.remote_key_inject.direction))
            if k == "VOLUME_UP": state["vol"] += 1; vol()
            if k == "VOLUME_DOWN": state["vol"] -= 1; vol()
            if k == "VOLUME_MUTE": state["mute"] = not state["mute"]; vol()
            if k == "POWER": state["on"] = not state["on"]; start()
            if k == "MEDIA_STOP": log("DROP"); c.sock_shutdown(socket.SHUT_RDWR); return
        elif m.HasField("remote_ime_batch_edit"):
            e = m.remote_ime_batch_edit; log("TEXT", repr(e.edit_info[0].text_field_status.value), e.ime_counter, e.field_counter)
        elif m.HasField("remote_app_link_launch_request"):
            l = m.remote_app_link_launch_request.app_link; log("LAUNCH", l); state["app"] = l.split("=")[-1]; app()
        else: log("OTHER", str(m))

async def webos():
    import ssl, websockets
    keys = set()
    async def h(ws):
        if ws.request.path == "/pad":
            async for t in ws: log("PAD", repr(t))
            return
        async for t in ws:
            m = json.loads(t); i = m["id"]
            async def ans(p, ty="response"): await ws.send(json.dumps({"type": ty, "id": i, "payload": p}))
            if m["type"] == "register":
                assert m["payload"]["manifest"]["signatures"]
                if m["payload"].get("client-key") not in keys:
                    await ans({"pairingType": "PROMPT", "returnValue": True}); log("PROMPT"); await asyncio.sleep(1); keys.add("KEY1")
                await ans({"client-key": "KEY1"}, "registered"); log("REGISTERED", m["payload"].get("client-key"))
            elif "getPointerInputSocket" in m["uri"]: await ans({"socketPath": "wss://127.0.0.1:3001/pad"})
            elif "getVolume" in m["uri"]: await ans({"volumeStatus": {"volume": 8, "maxVolume": 100, "muteStatus": False}})
            elif "getForeground" in m["uri"]: await ans({"appId": "netflix"})
            elif "getinfo" in m["uri"]: await ans({"wiredInfo": {"macAddress": "AA:BB:CC:DD:EE:FF"}})
            else: log("SSAP", m["uri"], json.dumps(m.get("payload"), ensure_ascii=False)); await ans({"returnValue": True})
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain("/tmp/fake.pem")
    async with websockets.serve(h, "0.0.0.0", 3001, ssl=c), websockets.serve(h, "0.0.0.0", 3000): await asyncio.Future()

class RokuH(http.server.BaseHTTPRequestHandler):
    def out(self, s):
        self.send_response(200); self.end_headers(); self.wfile.write(s.encode())
    def do_GET(self):
        self.out("<device-info><friendly-device-name>Lounge &amp; TV</friendly-device-name><power-mode>PowerOn</power-mode></device-info>" if "device-info" in self.path
                 else '<active-app><app id="12">Netflix</app></active-app>')
    def do_POST(self): log("ROKU", self.path); self.out("")
    def log_message(self, *a): pass

adbkeys = []
def adbd(c):
    import base64, struct
    from cryptography.hazmat.primitives.asymmetric import padding, utils
    def rd(n):
        d = b""
        while len(d) < n:
            x = c.recv(n - len(d))
            if not x: raise EOFError
            d += x
        return d
    def rx():
        cmd, a, b_, n, s, mg = struct.unpack("<6I", rd(24)); d = rd(n); assert sum(d) & 0xffffffff == s and cmd ^ 0xffffffff == mg
        return struct.pack("<I", cmd).decode(), a, b_, d
    def tx(cmd, a, b_, d=b""):
        v = struct.unpack("<I", cmd.encode())[0]; c.sendall(struct.pack("<6I", v, a, b_, len(d), sum(d), v ^ 0xffffffff) + d)
    assert rx()[0] == "CNXN"
    while True:
        tok = os.urandom(20); tx("AUTH", 1, 0, tok); cmd, a, _, d = rx(); assert cmd == "AUTH"
        if a == 2:
            good = False
            for k in adbkeys:
                try: k.verify(d, tok, padding.PKCS1v15(), utils.Prehashed(hashes.SHA1())); good = True
                except Exception: pass
            if good: log("SIGNED"); break
        if a == 3:
            r = base64.b64decode(d.split(b" ")[0]); w, inv = struct.unpack("<2I", r[:8]); n = int.from_bytes(r[8:264], "little"); rr = int.from_bytes(r[264:520], "little")
            assert w == 64 and (n * inv + 1) % 2**32 == 0 and rr == pow(2, 4096, n) and struct.unpack("<I", r[520:])[0] == 65537
            adbkeys.append(rsa.RSAPublicNumbers(65537, n).public_key()); log("ADB KEY OK"); time.sleep(1); break
    tx("CNXN", 0x01000000, 4096, b"device::\0"); cmd, loc, _, d = rx(); assert (cmd, d) == ("OPEN", b"shell:\0"); tx("OKAY", 9, loc)
    app = "com.home"
    while True:
        cmd, a, b_, d = rx()
        if cmd != "WRTE": continue
        t = d.decode().strip(); log("SH", t); tx("OKAY", 9, loc)
        if t.startswith("monkey"): app = t.split()[2]
        tx("WRTE", 9, loc, (t + "\r\n").encode())
        if "TVR_APP" in t: tx("WRTE", 9, loc, f"TVR_APP mCurrentFocus=Window{{1 u0 {app}/{app}.Main}}\r\n".encode())
def plain(port, h):
    s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(("0.0.0.0", port)); s.listen(20)
    def one(c):
        try: h(c)
        except (EOFError, OSError): pass
        except Exception as e: log("adb", repr(e))
        finally: c.close()
    while True: threading.Thread(target=one, args=(s.accept()[0],), daemon=True).start()
if "adb" in KINDS: threading.Thread(target=plain, args=(5555, adbd), daemon=True).start()
if "atv" in KINDS:
    threading.Thread(target=tls, args=(6467, False, pair), daemon=True).start(); threading.Thread(target=tls, args=(6466, True, remote), daemon=True).start()
class RokuS(http.server.ThreadingHTTPServer):
    def server_bind(self): # the usual one looks up this computer's name, which can take half a minute on a Mac
        import socketserver; socketserver.TCPServer.server_bind(self); self.server_name = "fake"; self.server_port = 8060
if "roku" in KINDS: threading.Thread(target=RokuS(("0.0.0.0", 8060), RokuH).serve_forever, daemon=True).start()
if "webos" in KINDS: threading.Thread(target=lambda: asyncio.run(webos()), daemon=True).start()
log("UP", *KINDS)
while True: time.sleep(60)
