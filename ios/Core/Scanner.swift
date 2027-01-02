import Foundation

enum Net {
    static func addr(_ ip: String, _ port: Int) -> sockaddr_in {
        var a = sockaddr_in()
        a.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        a.sin_family = sa_family_t(AF_INET)
        a.sin_port = UInt16(port).bigEndian
        inet_pton(AF_INET, ip, &a.sin_addr)
        return a
    }

    /// This phone's addresses: (network name, address).
    static func mine() -> [(String, String)] {
        var head: UnsafeMutablePointer<ifaddrs>?, r: [(String, String)] = []
        guard getifaddrs(&head) == 0 else { return [] }
        defer { freeifaddrs(head) }
        var p = head
        while let i = p {
            p = i.pointee.ifa_next
            guard let sa = i.pointee.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET), i.pointee.ifa_flags & UInt32(IFF_UP) != 0 else { continue }
            var b = [CChar](repeating: 0, count: 64)
            if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &b, 64, nil, 0, NI_NUMERICHOST) == 0 { r.append((String(cString: i.pointee.ifa_name), String(cString: b))) }
        }
        return r
    }

    /// The address on Wi-Fi (en0), if there is one.
    static func wifi() -> [String] { mine().filter { $0.0 == "en0" && !$0.1.hasPrefix("169.254.") }.map { $0.1 } }

    enum Answer { case open, refused }

    /// Knocks on many doors at once and reports those that answered.
    static func knock(_ doors: [(String, Int)], _ timeout: Double, stop: () -> Bool) -> [(String, Int, Answer)] {
        var lim = rlimit()
        if getrlimit(RLIMIT_NOFILE, &lim) == 0, lim.rlim_cur < 1024 { lim.rlim_cur = min(1024, lim.rlim_max); setrlimit(RLIMIT_NOFILE, &lim) }
        let size = lim.rlim_cur >= 600 ? 250 : 100
        var found: [(String, Int, Answer)] = []
        for from in stride(from: 0, to: doors.count, by: size) {
            if stop() { break }
            var fds: [pollfd] = [], who: [(String, Int)] = []
            for d in doors[from..<min(doors.count, from + size)] {
                let s = socket(AF_INET, SOCK_STREAM, 0)
                if s < 0 { continue }
                _ = fcntl(s, F_SETFL, fcntl(s, F_GETFL, 0) | O_NONBLOCK)
                var a = addr(d.0, d.1)
                let r = withUnsafePointer(to: &a) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } }
                if r == 0 || errno == EINPROGRESS { fds.append(pollfd(fd: s, events: Int16(POLLOUT), revents: 0)); who.append(d) }
                else { if errno == ECONNREFUSED { found.append((d.0, d.1, .refused)) }; Darwin.close(s) }
            }
            let end = Date(timeIntervalSinceNow: timeout)
            var left = fds.count
            while left > 0 {
                let ms = Int32(end.timeIntervalSinceNow * 1000)
                if ms <= 0 || poll(&fds, nfds_t(fds.count), ms) <= 0 { break }
                for i in fds.indices where fds[i].fd >= 0 && fds[i].revents != 0 {
                    var e: Int32 = 0, n = socklen_t(4)
                    getsockopt(fds[i].fd, SOL_SOCKET, SO_ERROR, &e, &n)
                    if e == 0 { found.append((who[i].0, who[i].1, .open)) } else if e == ECONNREFUSED { found.append((who[i].0, who[i].1, .refused)) }
                    Darwin.close(fds[i].fd)
                    fds[i].fd = -1
                    left -= 1
                }
            }
            for f in fds where f.fd >= 0 { Darwin.close(f.fd) }
        }
        return found
    }
}

struct Device { let ip, type, name: String }

/// Looks at every address on the home network and works out which ones are TVs.
final class Scanner {
    /// Ports that say what a TV runs: Android TV, webOS, webOS old, Roku, plain Android, VIDAA.
    private static let tell = [6466, 3001, 3000, 8060, 5555, 36669]
    /// Ports that only suggest a TV.
    private static let hint = [8008, 8001, 8002, 7000, 9080, 56789]
    private let m = NSLock()
    private var open: [String: Set<Int>] = [:], off = false // guarded by m

    func stop() { m.lock(); off = true; m.unlock() }
    private var stopped: Bool { m.lock(); defer { m.unlock() }; return off }
    private func ports(_ ip: String) -> Set<Int> { m.lock(); defer { m.unlock() }; return open[ip] ?? [] }

    private func knock(_ doors: [(String, Int)], _ t: Double) -> Set<String> {
        let r = Net.knock(doors, t) { stopped }
        m.lock()
        for d in r where d.2 == .open { open[d.0, default: []].insert(d.1) }
        m.unlock()
        return Set(r.map { $0.0 })
    }

    func scan(_ mine: [String], _ found: @escaping (Device) -> Void) {
        let me = Set(mine + Net.mine().filter { !$0.1.hasPrefix("127.") }.map { $0.1 }) // never list this phone itself
        var ips: [String] = []
        for a in mine { let base = a.split(separator: ".").prefix(3).joined(separator: "."); ips += (1..<255).map { "\(base).\($0)" }.filter { !me.contains($0) } }
        let alive = knock(Scanner.tell.flatMap { p in ips.map { ($0, p) } }, 0.7)
        _ = knock(alive.flatMap { ip in (Scanner.tell.filter { !ports(ip).contains($0) } + Scanner.hint).map { (ip, $0) } }, 1.2)
        m.lock()
        let all = Array(open.keys)
        m.unlock()
        DispatchQueue.concurrentPerform(iterations: all.count) { i in
            if !stopped, let d = identify(all[i]), !stopped { found(d) }
        }
    }

    /// Checks one address the user typed in.
    func check(_ ip: String) -> Device? {
        _ = knock((Scanner.tell + Scanner.hint).map { (ip, $0) }, 2)
        return ports(ip).isEmpty ? nil : identify(ip)
    }

    func report(_ ip: String) -> String { "\(ports(ip).sorted())" }

    private func identify(_ ip: String) -> Device? {
        let p = ports(ip)
        func named(_ d: String) -> String { let n = cast(ip); return n.isEmpty ? d : n }
        if p.contains(6466) { return Device(ip: ip, type: "atv", name: named("Android TV")) }
        if p.contains(8060), let i = try? Http.call("GET", ip, 8060, "/query/device-info", 2), i.contains("<device-info>") {
            let n = Http.tag(i, "friendly-device-name")
            return Device(ip: ip, type: "roku", name: n.isEmpty ? "Roku TV" : n)
        }
        if p.contains(3001) && p.contains(3000) || (p.contains(3001) || p.contains(3000)) && hello(ip) { return Device(ip: ip, type: "webos", name: "webOS TV") }
        if p.contains(36669) { return Device(ip: ip, type: "vidaa", name: "VIDAA TV") }
        if p.contains(5555) { return Device(ip: ip, type: "adb", name: named("Android device")) }
        if !p.isDisjoint(with: Scanner.hint) { return Device(ip: ip, type: "other", name: named("Unknown device")) }
        return nil
    }
    private func hello(_ ip: String) -> Bool { (try? Http.call("GET", ip, 3000, "/", 1.5))?.lowercased().contains("hello world") == true }
    private func cast(_ ip: String) -> String {
        guard ports(ip).contains(8008), let s = try? Http.call("GET", ip, 8008, "/setup/eureka_info?params=name", 1.5) else { return "" }
        return Json.str(Json.parse(s)["name"])
    }
}
