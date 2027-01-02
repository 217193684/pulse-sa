import CryptoKit
import Foundation

enum Phase: Int { case press = 0, hold = 1, release = 2 }

struct Events {
    var needCode: () -> Void
    var wrongCode: () -> Void
    var needAllow: () -> Void
    var power: (Bool) -> Void
    var volume: (Int, Int, Bool) -> Void
    var app: (String) -> Void
    var lost: () -> Void
}

/// One television, whatever system it runs.
class Tv {
    let ip: String, ev: Events
    private let flag = NSLock()
    private var _closed = false
    var closed: Bool { flag.lock(); defer { flag.unlock() }; return _closed }

    init(_ ip: String, _ ev: Events) { self.ip = ip; self.ev = ev }
    /// Connects and pairs if needed. Returns once the TV is ready for buttons.
    func connect() throws {}
    /// Returns false when this TV has no such button.
    func key(_ name: String, _ phase: Phase) throws -> Bool { false }
    func text(_ s: String) throws {}
    func launch(_ app: String) throws {}
    func askApp() throws {}
    func code(_ c: String) {}
    func close() { flag.lock(); _closed = true; flag.unlock() }

    static func thread(_ name: String, _ f: @escaping () -> Void) {
        let t = Thread { autoreleasepool { f() } }
        t.name = name
        t.start()
    }
    func live() throws { if closed { throw TvError.msg("cancelled") } }
}

private extension String {
    func fits(_ re: String) -> Bool { range(of: "^(?:\(re))$", options: .regularExpression) != nil }
}

/// Google TV and Android TV: the same Wi-Fi remote protocol the Google TV app uses.
final class AndroidTv: Tv {
    private static let features = 1 | 2 | 4 | 32 | 64 | 512 // ping, keys, typing, power, volume, apps
    static let keys: [String: Int] = {
        var k = ["HOME": 3, "BACK": 4, "UP": 19, "DOWN": 20, "LEFT": 21, "RIGHT": 22, "OK": 23, "VOLUP": 24, "VOLDOWN": 25, "POWER": 26, "ENTER": 66,
                 "DEL": 67, "MENU": 82, "SEARCH": 84, "PLAYPAUSE": 85, "STOP": 86, "NEXT": 87, "PREV": 88, "REW": 89, "FF": 90, "MUTE": 164, "INFO": 165,
                 "CHUP": 166, "CHDOWN": 167, "GUIDE": 172, "CC": 175, "SETTINGS": 176, "INPUT": 178, "RED": 183, "GREEN": 184, "YELLOW": 185, "BLUE": 186]
        for d in 0..<10 { k["D\(d)"] = 7 + d }
        return k
    }()

    private let id: Identity, store: Store
    private let m = NSCondition()
    private var sock: Conn?, codes: [String] = []      // guarded by m
    private var ime = 0, field = 0                     // guarded by m
    private var active = AndroidTv.features
    private let out = NSLock()

    init(_ ip: String, _ id: Identity, _ store: Store, _ ev: Events) { self.id = id; self.store = store; super.init(ip, ev) }

    private func use(_ c: Conn?) { m.lock(); sock = c; m.unlock() }

    override func connect() throws {
        // The TV remembers us by certificate, so this still works after the router gives it a new address.
        if store.get("atv.paired") == "1" {
            for _ in 0..<2 { // twice, so one dropped connection doesn't ask for a new code
                try live()
                do { try start(); return } catch let e as TvError where e.kind == .notPaired {}
                Thread.sleep(forTimeInterval: 0.4)
            }
        }
        try pair()
        try live()
        do { try start() } catch let e as TvError where e.kind == .notPaired { throw TvError.msg("The TV did not accept the pairing. Try again.") }
    }

    override func code(_ c: String) { m.lock(); codes.append(c); m.broadcast(); m.unlock() }

    private func send(_ p: Pb) throws {
        m.lock()
        let s = sock
        m.unlock()
        guard let c = s else { throw TvError(.cut) }
        out.lock()
        defer { out.unlock() }
        try c.write(p.framed)
    }

    private static var outer: Pb { Pb().num(1, 2).num(2, 200) }

    private func expect(_ c: Conn, _ f: Int) throws {
        let r = try Pb.read(c, 10)
        if r.num(2) != 200 || !r.has(f) { throw TvError.msg("The TV refused pairing (\(r.num(2))). Try again.") }
    }

    private func pair() throws {
        let c = try Conn(ip, 6467, tls: id, 5)
        use(c)
        defer { use(nil); c.close() }
        try live()
        let o = AndroidTv.outer, hex = Pb().num(1, 3).num(2, 6)
        try send(o.msg(10, Pb().str(1, "atvremote").str(2, "TV Remote")))
        try expect(c, 11)
        try send(o.msg(20, Pb().msg(1, hex).num(3, 1)))
        try expect(c, 20)
        try send(o.msg(30, Pb().msg(1, hex).num(2, 1)))
        try expect(c, 31)
        m.lock(); codes = []; m.unlock()
        ev.needCode()
        while true {
            guard let s = try secret(c, try nextCode()) else { ev.wrongCode(); continue }
            try send(o.msg(40, Pb().bytes(1, s)))
            try expect(c, 41)
            store.put("atv.paired", "1")
            return
        }
    }

    private func nextCode() throws -> String {
        let end = Date(timeIntervalSinceNow: 180)
        m.lock()
        defer { m.unlock() }
        while codes.isEmpty {
            try live()
            if Date() > end { throw TvError.msg("No code was typed in time. Try again.") }
            _ = m.wait(until: Date(timeIntervalSinceNow: 0.3))
        }
        return codes.removeFirst().trimmingCharacters(in: .whitespaces).uppercased()
    }

    /// The code's first two characters check the rest together with both certificates, so a wrong
    /// code, or something pretending to be the TV, is caught here. Returns nil if it fails.
    private func secret(_ c: Conn, _ code: String) throws -> Data? {
        guard code.fits("[0-9A-F]{6}"), let n = Int(code, radix: 16) else { return nil }
        guard let p = c.peer, let (tn, te) = Identity.rsa(p) else { throw TvError.msg("This TV uses a pairing type the app does not know.") }
        let h = Data(SHA256.hash(data: Data(id.modulus + id.exponent + tn + te + [UInt8(n >> 8 & 255), UInt8(n & 255)])))
        return Int(h[0]) == n >> 16 ? h : nil
    }

    private func start() throws {
        let c: Conn
        do { c = try Conn(ip, 6466, tls: id, 4) } catch let e as TvError {
            throw e.kind == .tls || e.kind == .cut ? TvError(.notPaired) : e // it answered, then turned us away
        }
        use(c)
        var ok = false, heard = false
        defer { if !ok { use(nil); c.close() } }
        try live()
        while !ok {
            let r: Pb.In
            do { r = try Pb.read(c, 6) } catch let e as TvError { throw !heard && (e.kind == .tls || e.kind == .cut) ? TvError(.notPaired) : e }
            heard = true
            try handle(r)
            ok = r.has(2) || r.has(40)
        }
        Tv.thread("tv-listen") { [self] in
            // the TV pings every 5 seconds
            do { while !closed { try handle(try Pb.read(c, 20)) } } catch {}
            use(nil)
            c.close()
            if !closed { ev.lost() }
        }
    }

    private func handle(_ r: Pb.In) throws {
        if r.has(8) { try send(Pb().msg(9, Pb().num(1, try r.msg(8).num(1)))) }
        else if r.has(1) {
            active = AndroidTv.features & (try r.msg(1).num(1))
            try send(Pb().msg(1, Pb().num(1, active).msg(2, Pb().num(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0"))))
        } else if r.has(2) { try send(Pb().msg(2, Pb().num(1, active))) }
        else if r.has(20) {
            let a = try r.msg(20).msg(1), f = try r.msg(20).msg(2).num(1)
            m.lock(); ime = a.num(1); field = f; m.unlock()
            if !a.str(12).isEmpty { ev.app(a.str(12)) }
        } else if r.has(22) { let f = try r.msg(22).msg(2).num(1); m.lock(); field = f; m.unlock() }
        else if r.has(21) { let e = try r.msg(21); m.lock(); if ime == 0 { ime = e.num(1) }; if field == 0 { field = e.num(2) }; m.unlock() }
        else if r.has(40) { ev.power(try r.msg(40).num(1) != 0) }
        else if r.has(50) { let v = try r.msg(50); ev.volume(v.num(7), v.num(6), v.num(8) != 0) }
    }

    override func key(_ name: String, _ phase: Phase) throws -> Bool {
        guard let k = AndroidTv.keys[name] else { return false }
        try send(Pb().msg(10, Pb().num(1, k).num(2, phase == .press ? 3 : phase == .hold ? 1 : 2)))
        return true
    }

    override func text(_ s: String) throws {
        let n = s.utf16.count
        m.lock()
        let i = ime, f = field
        m.unlock()
        try send(Pb().msg(21, Pb().num(1, i).num(2, f).msg(3, Pb().num(1, 1).msg(2, Pb().num(1, n).num(2, n).str(3, s)))))
    }

    override func launch(_ app: String) throws { try send(Pb().msg(90, Pb().str(1, app.contains("://") ? app : "market://launch?id=" + app))) }

    override func close() { super.close(); m.lock(); let c = sock; m.broadcast(); m.unlock(); c?.close() }
}

/// TVs running webOS (LG and the brands that license it).
final class WebOs: Tv {
    private static let buttons: [String: String] = {
        var b = ["HOME": "HOME", "BACK": "BACK", "UP": "UP", "DOWN": "DOWN", "LEFT": "LEFT", "RIGHT": "RIGHT", "OK": "ENTER", "VOLUP": "VOLUMEUP",
                 "VOLDOWN": "VOLUMEDOWN", "MUTE": "MUTE", "CHUP": "CHANNELUP", "CHDOWN": "CHANNELDOWN", "MENU": "MENU", "SETTINGS": "MENU", "INFO": "INFO",
                 "GUIDE": "GUIDE", "CC": "CC", "RED": "RED", "GREEN": "GREEN", "YELLOW": "YELLOW", "BLUE": "BLUE", "STOP": "STOP", "REW": "REWIND", "FF": "FASTFORWARD"]
        for d in 0..<10 { b["D\(d)"] = "\(d)" }
        return b
    }()
    private let id: Identity, store: Store, m = NSLock()
    private var main: Ws?, pad: Ws?   // guarded by m
    private var n = 0, paused = false // only used from the sending queue

    init(_ ip: String, _ id: Identity, _ store: Store, _ ev: Events) { self.id = id; self.store = store; super.init(ip, ev) }

    private var both: (Ws?, Ws?) { m.lock(); defer { m.unlock() }; return (main, pad) }
    private func drop() { m.lock(); let a = main, b = pad; main = nil; pad = nil; m.unlock(); a?.close(); b?.close() }

    private static func req(_ id: String, _ uri: String, _ payload: [String: Any]? = nil, _ type: String = "request") -> String {
        var o: [(String, Any)] = [("id", id), ("type", type), ("uri", "ssap://" + uri)]
        if let p = payload { o.append(("payload", p)) }
        return Json.obj(o)
    }

    override func connect() throws {
        let w: Ws
        do { w = try Ws(id, ip, 3001, secure: true, "/") } catch { w = try Ws(id, ip, 3000, secure: false, "/") }
        m.lock(); main = w; m.unlock()
        var ok = false
        defer { if !ok { drop() } }
        try live()
        try register(w)
        try w.send(WebOs.req("ptr", "com.webos.service.networkinput/getPointerInputSocket"))
        var path: String?
        for _ in 0..<10 where path == nil {
            let r = Json.parse(try w.read(8))
            if Json.str(r["id"]) != "ptr" { continue }
            path = Json.map(r["payload"])["socketPath"] as? String
            if path == nil { break }
        }
        guard let p = path else { throw TvError.msg("The TV did not allow the remote buttons. Forget the TV and connect again.") }
        guard let u = URLComponents(string: p) else { throw TvError.msg("The TV gave a bad answer") }
        let tls = u.scheme == "wss"
        // Always the same TV, whatever address it puts in its answer.
        let q = try Ws(id, ip, u.port ?? (tls ? 3001 : 3000), secure: tls, u.percentEncodedPath + (u.percentEncodedQuery.map { "?" + $0 } ?? ""))
        m.lock(); pad = q; m.unlock()
        try w.send(WebOs.req("vol", "audio/getVolume", nil, "subscribe"))
        try w.send(WebOs.req("app", "com.webos.applicationManager/getForegroundAppInfo", nil, "subscribe"))
        try w.send(WebOs.req("net", "com.webos.service.connectionmanager/getinfo"))
        ev.power(true)
        ok = true
        Tv.thread("tv-listen") { [self] in
            listen(w)
            drop()
            if !closed { ev.lost() }
        }
    }

    private func register(_ w: Ws) throws {
        var p = Json.parse(webosRegister)
        if let k = store.get("webos.key." + ip) { p["client-key"] = k }
        try w.send(Json.obj([("type", "register"), ("id", "reg"), ("payload", p)]))
        let end = Date(timeIntervalSinceNow: 90)
        while !closed && Date() < end {
            let r: [String: Any]
            do { r = Json.parse(try w.read(4)) } catch let e as TvError where e.kind == .timeout { continue }
            let pl = Json.map(r["payload"]), type = Json.str(r["type"])
            if type == "registered" {
                if let k = pl["client-key"] as? String { store.put("webos.key." + ip, k) }
                return
            }
            if type == "error" { throw TvError.msg("The TV said no. Choose Allow on the TV when it asks.") }
            if Json.str(pl["pairingType"]) == "PROMPT" { ev.needAllow() }
        }
        throw TvError.msg(closed ? "cancelled" : "Nobody chose Allow on the TV in time. Try again.")
    }

    private func listen(_ w: Ws) {
        while !closed {
            let t: String
            do { t = try w.read(15) } catch {
                if (error as? TvError)?.kind == .timeout, (try? w.ping()) != nil { continue }
                return
            }
            let r = Json.parse(t), p = Json.map(r["payload"])
            switch Json.str(r["id"]) {
            case "vol":
                let v = p["volumeStatus"] == nil ? p : Json.map(p["volumeStatus"])
                if v["volume"] != nil { ev.volume(Json.int(v["volume"], 0), Json.int(v["maxVolume"], 100), (v["muteStatus"] ?? v["muted"]) as? Bool == true) }
            case "app": if !Json.str(p["appId"]).isEmpty { ev.app(Json.str(p["appId"])) }
            case "net":
                for k in ["wifiInfo", "wiredInfo"] {
                    let mac = Json.str(Json.map(p[k])["macAddress"])
                    if !mac.isEmpty { store.put("mac.\(k).\(ip)", mac) }
                }
            default: break
            }
        }
    }

    private func ask(_ uri: String, _ p: [String: Any]? = nil) throws {
        guard let w = both.0 else { throw TvError(.cut) }
        n += 1
        try w.send(WebOs.req("r\(n)", uri, p))
    }

    override func key(_ name: String, _ phase: Phase) throws -> Bool {
        if phase == .release { return true }
        switch name {
        case "POWER": try ask("system/turnOff"); return true
        case "DEL": try ask("com.webos.service.ime/deleteCharacters", ["count": 1]); return true
        case "ENTER": try ask("com.webos.service.ime/sendEnterKey"); return true
        case "INPUT": try launch("com.webos.app.inputpicker"); return true
        default: break
        }
        var b = WebOs.buttons[name]
        if name == "PLAYPAUSE" { paused.toggle(); b = paused ? "PAUSE" : "PLAY" }
        guard let x = b else { return false }
        guard let p = both.1 else { throw TvError(.cut) }
        try p.send("type:button\nname:\(x)\n\n")
        return true
    }
    override func text(_ s: String) throws { try ask("com.webos.service.ime/insertText", ["text": s, "replace": 0]) }
    override func launch(_ app: String) throws { try ask("system.launcher/launch", ["id": app]) }
    override func close() { super.close(); drop() }

    /// Wakes a sleeping TV, if we learned its hardware address while it was on.
    static func wake(_ store: Store, _ ip: String) {
        for k in ["wifiInfo", "wiredInfo"] {
            guard let mac = store.get("mac.\(k).\(ip)") else { continue }
            let h = mac.split { $0 == ":" || $0 == "-" }.compactMap { UInt8($0, radix: 16) }
            if h.count != 6 { continue }
            let d = [UInt8](repeating: 255, count: 6) + (0..<16).flatMap { _ in h }
            let s = socket(AF_INET, SOCK_DGRAM, 0)
            if s < 0 { continue }
            var a = Net.addr(ip, 9)
            _ = withUnsafePointer(to: &a) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(s, d, d.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } }
            Darwin.close(s)
        }
    }
}

/// TVs running Roku.
final class Roku: Tv {
    private static let keys: [String: String] = {
        var k = ["HOME": "Home", "BACK": "Back", "UP": "Up", "DOWN": "Down", "LEFT": "Left", "RIGHT": "Right", "OK": "Select", "VOLUP": "VolumeUp", "VOLDOWN": "VolumeDown",
                 "MUTE": "VolumeMute", "CHUP": "ChannelUp", "CHDOWN": "ChannelDown", "POWER": "Power", "PLAYPAUSE": "Play", "REW": "Rev", "FF": "Fwd", "PREV": "InstantReplay",
                 "INFO": "Info", "MENU": "Info", "DEL": "Backspace", "ENTER": "Enter", "SEARCH": "Search"]
        for d in 0..<10 { k["D\(d)"] = "Lit_\(d)" }
        return k
    }()
    private func press(_ k: String) throws { _ = try Http.call("POST", ip, 8060, "/keypress/" + k, 3) }

    override func connect() throws {
        let i = try Http.call("GET", ip, 8060, "/query/device-info", 4)
        ev.power(!["Ready", "DisplayOff", "Headless"].contains(Http.tag(i, "power-mode")))
        try askApp()
    }
    override func key(_ name: String, _ phase: Phase) throws -> Bool {
        guard let k = Roku.keys[name] else { return false }
        if phase != .release { try press(k) }
        return true
    }
    override func text(_ s: String) throws {
        for c in s { try press("Lit_" + (String(c).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "")) }
    }
    override func launch(_ app: String) throws {
        guard app.fits("[\\w.-]+") else { throw TvError.msg("Unknown app") }
        _ = try Http.call("POST", ip, 8060, "/launch/" + app, 4)
    }
    override func askApp() throws {
        let x = try Http.call("GET", ip, 8060, "/query/active-app", 3)
        if let a = x.range(of: "<app id=\""), let b = x.range(of: "\"", range: a.upperBound..<x.endIndex) { ev.app(String(x[a.upperBound..<b.lowerBound])) }
    }
}

/// Plain Android TVs without Google's remote service, and Fire TV. Works when network debugging
/// is on in the TV's developer options.
final class Adb: Tv {
    private static let cnxn: UInt32 = 0x4e584e43, auth: UInt32 = 0x48545541, open: UInt32 = 0x4e45504f, okay: UInt32 = 0x59414b4f,
                       wrte: UInt32 = 0x45545257, clse: UInt32 = 0x45534c43, stls: UInt32 = 0x534c5453
    private let id: Identity, m = NSLock(), out = NSLock(), ready = DispatchSemaphore(value: 0)
    private var sock: Conn?, remote: UInt32 = 0 // guarded by m
    private var seen = ""

    init(_ ip: String, _ id: Identity, _ ev: Events) { self.id = id; super.init(ip, ev) }

    private func use(_ c: Conn?) { m.lock(); sock = c; m.unlock() }

    private func send(_ cmd: UInt32, _ a: UInt32, _ b: UInt32, _ data: Data = Data()) throws {
        m.lock()
        let s = sock
        m.unlock()
        guard let c = s else { throw TvError(.cut) }
        var d = Data()
        for w in [cmd, a, b, UInt32(data.count), data.reduce(UInt32(0)) { $0 &+ UInt32($1) }, ~cmd] { withUnsafeBytes(of: w.littleEndian) { d.append(contentsOf: $0) } }
        out.lock()
        defer { out.unlock() }
        try c.write(d + data)
    }

    private struct Msg { let cmd, a, b: UInt32; let data: [UInt8] }
    private func read(_ c: Conn, _ timeout: Double) throws -> Msg {
        let h = try c.read(24, timeout)
        func w(_ i: Int) -> UInt32 { (0..<4).reduce(0) { $0 | UInt32(h[i * 4 + $1]) << UInt32(8 * $1) } }
        guard w(3) <= 1 << 20 else { throw TvError(.cut) }
        return Msg(cmd: w(0), a: w(1), b: w(2), data: try c.read(Int(w(3)), 10))
    }
    private func z(_ s: String) -> Data { Data(s.utf8) + [0] }

    override func connect() throws {
        let c = try Conn(ip, 5555, tls: nil, 4)
        use(c)
        var ok = false, tries = 0, wait = 8.0
        defer { if !ok { use(nil); c.close() } }
        try live()
        try send(Adb.cnxn, 0x01000000, 4096, z("host::tvremote"))
        while !ok {
            let r: Msg
            do { r = try read(c, wait) } catch let e as TvError where e.kind == .timeout {
                throw TvError.msg(tries > 1 ? "Nobody chose Allow on the TV in time. Try again." : "The TV did not answer")
            }
            switch r.cmd {
            case Adb.stls: throw TvError.msg("This TV only allows a cable or its own pairing screen for debugging.")
            case Adb.cnxn: try send(Adb.open, 1, 0, z("shell:"))
            case Adb.auth where r.a == 1:
                tries += 1
                if tries == 1 { try send(Adb.auth, 2, 0, try id.adbSign(r.data)) } else {
                    ev.needAllow()
                    wait = 90
                    try send(Adb.auth, 3, 0, z(id.adbPublicKey()))
                }
            case Adb.okay where r.b == 1: m.lock(); remote = r.a; m.unlock(); ready.signal(); ok = true
            case Adb.clse: throw TvError.msg("The TV refused the remote")
            default: break
            }
        }
        Tv.thread("tv-listen") { [self] in
            do {
                loop: while !closed {
                    let r: Msg
                    do { r = try read(c, 3600) } catch let e as TvError where e.kind == .timeout { continue }
                    switch r.cmd {
                    case Adb.okay: ready.signal()
                    case Adb.wrte: try send(Adb.okay, 1, r.a); look(String(decoding: r.data, as: UTF8.self))
                    case Adb.clse: break loop
                    default: break
                    }
                }
            } catch {}
            use(nil)
            c.close()
            if !closed { ev.lost() }
        }
        ev.power(true)
    }

    private func look(_ t: String) {
        seen = String((seen + t).suffix(6000))
        let re = try! NSRegularExpression(pattern: "TVR_APP.*?u\\d+ ([\\w.]+)/", options: .dotMatchesLineSeparators)
        if let h = re.matches(in: seen, range: NSRange(seen.startIndex..., in: seen)).last, let r = Range(h.range(at: 1), in: seen) { let a = String(seen[r]); seen = ""; ev.app(a) }
    }

    /// Types one command into the TV's shell, waiting until it has taken the one before.
    private func sh(_ cmd: String) throws {
        let all = Data((cmd + "\n").utf8)
        for i in stride(from: 0, to: all.count, by: 1000) {
            if ready.wait(timeout: .now() + 6) == .timedOut { throw TvError(.timeout) }
            m.lock()
            let r = remote
            m.unlock()
            try send(Adb.wrte, 1, r, all.subdata(in: i..<min(all.count, i + 1000)))
        }
    }
    override func key(_ name: String, _ phase: Phase) throws -> Bool {
        guard let k = AndroidTv.keys[name] else { return false }
        if phase != .release { try sh("input keyevent \(phase == .hold ? "--longpress " : "")\(k)") }
        return true
    }
    private func quote(_ s: String) -> String { "'" + s.replacingOccurrences(of: "'", with: "'\\''") + "'" }
    override func text(_ s: String) throws {
        let t = String(s.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) })
        if !t.isEmpty { try sh("input text " + quote(t.replacingOccurrences(of: " ", with: "%s"))) }
    }
    override func launch(_ app: String) throws {
        if app.contains("://") { try sh("am start -a android.intent.action.VIEW -d " + quote(app)); return }
        guard app.fits("[\\w.]+") else { throw TvError.msg("Unknown app") }
        try sh("monkey -p \(app) -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || monkey -p \(app) 1 >/dev/null 2>&1")
    }
    override func askApp() throws { try sh("echo TVR_APP $(dumpsys window | grep -m1 mCurrentFocus)") }
    override func close() { super.close(); m.lock(); let c = sock; m.unlock(); c?.close() }
}
