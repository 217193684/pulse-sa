import Foundation

/// Runs everything behind the remote's screen: finding the TV, staying connected, sending buttons.
final class Hub {
    private let store: Store, ui: (String) -> Void, myIps: () -> [String]
    private let io = DispatchQueue(label: "tv-send"), lock = NSRecursiveLock(), idLock = NSLock()
    private var id: Identity?
    // all guarded by lock
    private var tv: Tv?, ready = false, connecting = false, pairing = false, awake = false
    private var turn = 0 // a higher number cancels older connection attempts
    private var waitingKey: String?, waitingSince = Date.distantPast
    private var scanner: Scanner?

    init(_ store: Store, _ myIps: @escaping () -> [String], _ ui: @escaping (String) -> Void) { self.store = store; self.myIps = myIps; self.ui = ui }

    private func tell(_ kv: (String, Any)...) { ui(Json.obj(kv)) }
    private func locked<T>(_ f: () -> T) -> T { lock.lock(); defer { lock.unlock() }; return f() }
    private func me() throws -> Identity {
        idLock.lock()
        defer { idLock.unlock() }
        if let i = id { return i }
        let i = try Identity.load(store)
        id = i
        return i
    }

    // ---- finding TVs ----

    func scan() {
        let s = Scanner()
        locked { scanner?.stop(); scanner = s }
        func current() -> Bool { locked { scanner === s } }
        Tv.thread("scan") { [self] in
            let mine = myIps()
            if mine.isEmpty { if current() { tell(("t", "scan"), ("on", false), ("why", "nowifi")) }; return }
            tell(("t", "scan"), ("on", true))
            s.scan(mine) { d in if current() { self.tell(("t", "dev"), ("ip", d.ip), ("type", d.type), ("name", d.name), ("info", s.report(d.ip))) } }
            if current() { tell(("t", "scan"), ("on", false), ("why", "")) }
        }
    }

    /// Connects to an address typed by hand.
    func openIp(_ ip: String) {
        Tv.thread("check") { [self] in
            let s = Scanner()
            guard let d = s.check(ip) else {
                tell(("t", "state"), ("s", "failed"), ("msg", "Nothing answered at \(ip). Check the address in the TV's network settings."))
                return
            }
            if d.type == "vidaa" || d.type == "other" { tell(("t", "dev"), ("ip", d.ip), ("type", d.type), ("name", d.name), ("info", s.report(ip)), ("picked", true)) }
            else { open(d.ip, d.type, d.name) }
        }
    }

    // ---- connection ----

    private func save(_ ip: String, _ type: String, _ name: String) { store.put("tv", Json.obj([("ip", ip), ("type", type), ("name", name)])) }

    func open(_ ip: String, _ type: String, _ name: String) {
        save(ip, type, name)
        locked { awake = true; scanner?.stop() }
        start(fresh: true)
    }

    var saved: String { store.get("tv") ?? "" }
    func forget() { stop(); store.put("tv", nil) }

    /// The app came to the front.
    func wake() {
        let busy: Bool = locked { awake = true; return ready || connecting }
        if !busy && !saved.isEmpty { start(fresh: false) }
    }

    /// The app went to the back. Pairing keeps going, in case you look away to read the TV.
    func sleep() {
        let keep: Bool = locked { awake = false; return pairing }
        if !keep { stop() }
    }

    /// Drops the TV because you are choosing another one.
    func sleepNow() { locked { scanner?.stop() }; stop() }

    private func stop() {
        let old: Tv? = locked { turn += 1; let o = tv; tv = nil; ready = false; connecting = false; pairing = false; waitingKey = nil; return o }
        old?.close()
    }

    private func start(fresh: Bool) {
        var mine = 0, old: Tv?
        let go: Bool = locked {
            if !fresh && connecting { return false }
            turn += 1
            mine = turn
            old = tv
            tv = nil
            ready = false
            pairing = false
            connecting = true
            return true
        }
        if !go { return }
        old?.close()
        Tv.thread("tv-connect") { [self] in connectLoop(mine, fresh) }
    }

    private func isTurn(_ n: Int) -> Bool { locked { turn == n } }

    private func connectLoop(_ mine: Int, _ fresh: Bool) {
        let d = Json.parse(saved), type = Json.str(d["type"]), name = Json.str(d["name"])
        var ip = Json.str(d["ip"]), why = ""
        if ip.isEmpty { locked { if turn == mine { connecting = false } }; return }
        for attempt in 0..<(fresh ? 1 : 3) {
            if !isTurn(mine) { return }
            tell(("t", "state"), ("s", "connecting"), ("name", name), ("type", type))
            var t: Tv?
            do {
                let n = try make(ip, type, mine)
                t = n
                if !locked({ () -> Bool in if turn != mine { return false }; tv = n; return true }) { return }
                try n.connect()
                var k: String?
                let ok: Bool = locked {
                    if turn != mine { return false }
                    ready = true
                    connecting = false
                    pairing = false
                    k = Date().timeIntervalSince(waitingSince) < 6 ? waitingKey : nil
                    waitingKey = nil
                    return true
                }
                if !ok { n.close(); return }
                tell(("t", "state"), ("s", "ready"), ("name", name), ("type", type), ("ip", ip))
                if let k = k, k != "POWER" { key(k, .press) }
                return
            } catch {
                t?.close()
                var asked = false
                if !locked({ () -> Bool in if turn != mine { return false }; asked = pairing; pairing = false; tv = nil; return true }) { return }
                why = explain(error)
                if asked { break } // don't put a new code on the TV by ourselves
            }
            if attempt == 1 && !fresh, let moved = find(type, name, ip, mine) { // the router may have given the TV a new address
                ip = moved
                if !isTurn(mine) { return }
                save(ip, type, name)
            }
            Thread.sleep(forTimeInterval: 0.7)
        }
        if !locked({ () -> Bool in if turn != mine { return false }; connecting = false; return true }) { return }
        tell(("t", "state"), ("s", "failed"), ("name", name), ("type", type), ("msg", why))
    }

    private func find(_ type: String, _ name: String, _ oldIp: String, _ mine: Int) -> String? {
        let ips = myIps()
        if ips.isEmpty { return nil }
        let l = NSLock()
        var hit: String?
        Scanner().scan(ips) { d in if d.type == type && d.name == name && d.ip != oldIp { l.lock(); hit = d.ip; l.unlock() } }
        return isTurn(mine) ? hit : nil
    }

    private func explain(_ e: Error) -> String {
        guard let t = e as? TvError else { return "Something went wrong. Try again." }
        switch t.kind {
        case .unreachable, .timeout: return "The TV isn't answering. Check that it is switched on and on the same Wi-Fi as this phone."
        case .cut, .tls, .notPaired: return "The TV cut the connection. Try again."
        case .other: return t.text
        }
    }

    private func make(_ ip: String, _ type: String, _ mine: Int) throws -> Tv {
        func ok() -> Bool { isTurn(mine) }
        func ask() -> Bool { locked { if turn != mine { return false }; pairing = true; return true } }
        let ev = Events(
            needCode: { if ask() { self.tell(("t", "state"), ("s", "code")) } },
            wrongCode: { if ok() { self.tell(("t", "badcode")) } },
            needAllow: { if ask() { self.tell(("t", "state"), ("s", "allow")) } },
            power: { if ok() { self.tell(("t", "power"), ("on", $0)) } },
            volume: { if ok() { self.tell(("t", "vol"), ("level", $0), ("max", $1), ("muted", $2)) } },
            app: { if ok() { self.tell(("t", "app"), ("id", $0)) } },
            lost: {
                let again: Bool = self.locked { if self.turn != mine { return false }; self.ready = false; return self.awake }
                if again { self.start(fresh: false) }
            })
        switch type {
        case "atv": return AndroidTv(ip, try me(), store, ev)
        case "webos": return WebOs(ip, try me(), store, ev)
        case "roku": return Roku(ip, ev)
        case "adb": return Adb(ip, try me(), ev)
        default: throw TvError.msg("This TV type can't be controlled from here")
        }
    }

    // ---- the remote ----

    func code(_ c: String) { locked { tv }?.code(c) }

    private func send(_ act: @escaping (Tv) throws -> Void) {
        io.async { [self] in
            guard let t = locked({ ready ? tv : nil }) else { return }
            do { try act(t) } catch {
                if locked({ () -> Bool in if tv !== t { return false }; ready = false; return true }) { start(fresh: false) }
            }
        }
    }

    func key(_ name: String, _ phase: Phase) {
        let go: Bool = locked {
            if !ready && phase == .press { waitingKey = name; waitingSince = Date() }
            return ready
        }
        if !go {
            if name == "POWER" { let ip = Json.str(Json.parse(saved)["ip"]); io.async { [self] in WebOs.wake(store, ip) } }
            wake()
            return
        }
        send { t in if !(try t.key(name, phase)) { self.tell(("t", "toast"), ("msg", "This TV doesn't have that button")) } }
    }
    func text(_ s: String) { if !s.isEmpty { send { try $0.text(s) } } }
    func launch(_ app: String) { send { t in do { try t.launch(app) } catch { self.tell(("t", "toast"), ("msg", "The TV couldn't open that app")) } } }
    func askApp() { send { try $0.askApp() } }
}
