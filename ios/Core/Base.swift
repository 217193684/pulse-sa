import Foundation
import Network
import Security

/// Small key/value memory.
protocol Store: AnyObject {
    func get(_ key: String) -> String?
    func put(_ key: String, _ value: String?)
}

struct TvError: Error {
    enum Kind { case unreachable, cut, timeout, tls, notPaired, other }
    let kind: Kind
    let text: String
    init(_ kind: Kind, _ text: String = "") { self.kind = kind; self.text = text }
    static func msg(_ t: String) -> TvError { TvError(.other, t) }
}

enum Json {
    static func parse(_ s: String) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [String: Any] ?? [:]
    }
    static func map(_ o: Any?) -> [String: Any] { o as? [String: Any] ?? [:] }
    static func str(_ o: Any?) -> String { o as? String ?? "" }
    static func int(_ o: Any?, _ d: Int) -> Int { (o as? NSNumber)?.intValue ?? d }
    static func value(_ v: Any) -> String {
        guard let d = try? JSONSerialization.data(withJSONObject: v, options: [.fragmentsAllowed, .withoutEscapingSlashes]) else { return "null" }
        return String(decoding: d, as: UTF8.self)
    }
    /// Writes an object, keeping the order given.
    static func obj(_ kv: [(String, Any)]) -> String { "{" + kv.map { value($0.0) + ":" + value($0.1) }.joined(separator: ",") + "}" }
}

/// Just enough protocol buffers to talk to an Android TV.
struct Pb {
    private(set) var out = Data()

    private static func varint(_ o: inout Data, _ n: UInt64) {
        var v = n
        while v > 127 { o.append(UInt8(v & 127) | 128); v >>= 7 }
        o.append(UInt8(v))
    }
    func num(_ f: Int, _ v: Int) -> Pb {
        var p = self
        Pb.varint(&p.out, UInt64(f) << 3); Pb.varint(&p.out, UInt64(bitPattern: Int64(v)))
        return p
    }
    func bytes(_ f: Int, _ b: Data) -> Pb {
        var p = self
        Pb.varint(&p.out, UInt64(f) << 3 | 2); Pb.varint(&p.out, UInt64(b.count)); p.out.append(b)
        return p
    }
    func str(_ f: Int, _ s: String) -> Pb { bytes(f, Data(s.utf8)) }
    func msg(_ f: Int, _ m: Pb) -> Pb { bytes(f, m.out) }
    var framed: Data { var d = Data(); Pb.varint(&d, UInt64(out.count)); return d + out }

    struct In {
        private var nums: [Int: Int] = [:]
        private var blobs: [Int: [UInt8]] = [:]

        init(_ b: [UInt8]) throws {
            var p = 0
            func v() throws -> UInt64 {
                var r: UInt64 = 0
                for s in stride(from: UInt64(0), to: 64, by: 7) {
                    guard p < b.count else { break }
                    let c = b[p]; p += 1
                    r |= UInt64(c & 127) << s
                    if c < 128 { return r }
                }
                throw TvError.msg("bad message")
            }
            while p < b.count {
                let tag = try v(), f = Int(tag >> 3 & 0xFFFFFFF)
                switch tag & 7 {
                case 0: nums[f] = Int(truncatingIfNeeded: try v())
                case 1: p += 8
                case 5: p += 4
                case 2:
                    let n = try v()
                    guard n <= UInt64(b.count - p) else { throw TvError.msg("bad message") }
                    blobs[f] = Array(b[p..<p + Int(n)]); p += Int(n)
                default: throw TvError.msg("bad message")
                }
            }
        }
        func has(_ f: Int) -> Bool { nums[f] != nil || blobs[f] != nil }
        func num(_ f: Int) -> Int { nums[f] ?? 0 }
        func msg(_ f: Int) throws -> In { try In(blobs[f] ?? []) }
        func str(_ f: Int) -> String { String(decoding: blobs[f] ?? [], as: UTF8.self) }
    }

    static func read(_ c: Conn, _ timeout: Double) throws -> In {
        var n = 0, s = 0
        while true {
            let b = Int(try c.read(1, timeout)[0])
            n |= (b & 127) << s; s += 7
            if b < 128 { break }
            if s > 21 { throw TvError.msg("bad length") }
        }
        guard n <= 4_000_000 else { throw TvError.msg("bad length") }
        return try In(try c.read(n, timeout))
    }
}

/// One network connection, used from ordinary threads: each call waits until it is done.
final class Conn {
    private let c: NWConnection
    private let q = DispatchQueue(label: "conn")
    private let cond = NSCondition()
    private var buf = [UInt8]()
    private var ready = false
    private var dead: TvError?
    private var chain: [Data] = []

    /// The certificate the TV showed.
    var peer: Data? { cond.lock(); defer { cond.unlock() }; return chain.first }

    init(_ ip: String, _ port: Int, tls id: Identity?, _ timeout: Double) throws {
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        tcp.enableKeepalive = true
        tcp.keepaliveIdle = 20
        tcp.connectionTimeout = max(1, Int(timeout.rounded(.up)))
        var opts: NWProtocolTLS.Options?
        let box = PeerBox()
        if let id = id {
            let t = NWProtocolTLS.Options(), s = t.securityProtocolOptions
            sec_protocol_options_set_min_tls_protocol_version(s, .TLSv12)
            // A fresh session each time: some TVs reject a resumed one.
            sec_protocol_options_set_tls_resumption_enabled(s, false)
            sec_protocol_options_set_tls_tickets_enabled(s, false)
            sec_protocol_options_set_local_identity(s, id.sec)
            sec_protocol_options_set_challenge_block(s, { _, done in done(id.sec) }, q)
            // TVs at home make their own certificates, so no authority vouches for them.
            // The pairing code checks the TV's certificate instead (see AndroidTv).
            sec_protocol_options_set_verify_block(s, { _, trust, done in
                let ref = sec_trust_copy_ref(trust).takeRetainedValue()
                box.chain = (SecTrustCopyCertificateChain(ref) as? [SecCertificate] ?? []).map { SecCertificateCopyData($0) as Data }
                done(true)
            }, q)
            opts = t
        }
        let p = NWParameters(tls: opts, tcp: tcp)
        p.prohibitedInterfaceTypes = [.cellular]
        c = NWConnection(host: NWEndpoint.Host(ip), port: NWEndpoint.Port(rawValue: UInt16(port))!, using: p)
        c.stateUpdateHandler = { [weak self] st in
            guard let self = self else { return }
            switch st {
            case .ready: self.cond.lock(); self.ready = true; self.chain = box.chain; self.cond.broadcast(); self.cond.unlock()
            case .waiting(let e), .failed(let e): self.die(Conn.kind(e))
            case .cancelled: self.die(TvError(.cut))
            default: break
            }
        }
        c.start(queue: q)
        let end = Date(timeIntervalSinceNow: timeout + 2)
        cond.lock()
        while !ready && dead == nil { if !cond.wait(until: end) { break } }
        let ok = ready, why = dead
        cond.unlock()
        if !ok { c.cancel(); throw why ?? TvError(.timeout) }
        pump()
    }

    private final class PeerBox { var chain: [Data] = [] }

    private static func kind(_ e: NWError) -> TvError {
        switch e {
        case .posix(let p):
            switch p {
            case .ECONNREFUSED, .EHOSTUNREACH, .ENETUNREACH, .EHOSTDOWN, .ENETDOWN, .EADDRNOTAVAIL, .EPERM: return TvError(.unreachable)
            case .ETIMEDOUT: return TvError(.timeout)
            default: return TvError(.cut)
            }
        case .tls: return TvError(.tls)
        default: return TvError(.unreachable)
        }
    }

    private func die(_ e: TvError) {
        cond.lock()
        if dead == nil { dead = e }
        cond.broadcast()
        cond.unlock()
    }

    private func pump() {
        c.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] d, _, end, err in
            guard let self = self else { return }
            if let d = d, !d.isEmpty { self.cond.lock(); self.buf.append(contentsOf: d); self.cond.broadcast(); self.cond.unlock() }
            if let err = err { self.die(Conn.kind(err)) } else if end { self.die(TvError(.cut)) } else { self.pump() }
        }
    }

    /// Waits for exactly n bytes. A timeout loses nothing: call again to carry on.
    func read(_ n: Int, _ timeout: Double) throws -> [UInt8] {
        let end = Date(timeIntervalSinceNow: timeout)
        cond.lock()
        defer { cond.unlock() }
        while buf.count < n {
            if let d = dead { throw d }
            if !cond.wait(until: end) && buf.count < n { throw dead ?? TvError(.timeout) }
        }
        let r = Array(buf[0..<n])
        buf.removeFirst(n)
        return r
    }

    /// Everything until the other side hangs up.
    func readAll(_ timeout: Double) -> [UInt8] {
        let end = Date(timeIntervalSinceNow: timeout)
        cond.lock()
        defer { cond.unlock() }
        while dead == nil && buf.count < 200_000 { if !cond.wait(until: end) { break } }
        return buf
    }

    func write(_ d: Data) throws {
        cond.lock()
        let bad = dead
        cond.unlock()
        if let b = bad { throw b }
        let sem = DispatchSemaphore(value: 0)
        var err: NWError?
        c.send(content: d, completion: .contentProcessed { err = $0; sem.signal() })
        if sem.wait(timeout: .now() + 6) == .timedOut { close(); throw TvError(.timeout) }
        if let e = err { throw Conn.kind(e) }
    }

    func close() { die(TvError(.cut)); c.cancel() }
    deinit { c.cancel() }
}

/// One small web request to a device on the home network.
enum Http {
    static func call(_ method: String, _ ip: String, _ port: Int, _ path: String, _ timeout: Double) throws -> String {
        let c = try Conn(ip, port, tls: nil, timeout)
        defer { c.close() }
        try c.write(Data("\(method) \(path) HTTP/1.0\r\nHost: \(ip):\(port)\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8))
        let r = String(decoding: c.readAll(timeout), as: UTF8.self)
        let parts = r.prefix(40).split(separator: " ")
        guard r.hasPrefix("HTTP/"), parts.count > 1, let code = Int(parts[1].prefix(3)) else { throw TvError(.timeout) }
        if code == 401 || code == 403 { throw TvError.msg("The TV blocked the remote. Turn on control by mobile apps in its settings.") }
        if code >= 400 { throw TvError.msg("The TV answered \(code)") }
        guard let i = r.range(of: "\r\n\r\n") else { return "" }
        return String(r[i.upperBound...])
    }
    static func tag(_ x: String, _ t: String) -> String {
        guard let a = x.range(of: "<\(t)>"), let b = x.range(of: "</\(t)>", range: a.upperBound..<x.endIndex) else { return "" }
        return x[a.upperBound..<b.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "&lt;", with: "<").replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"").replacingOccurrences(of: "&apos;", with: "'").replacingOccurrences(of: "&amp;", with: "&")
    }
}

/// A small WebSocket client.
final class Ws {
    private let c: Conn
    private let lock = NSLock()
    private var part = [UInt8]()

    init(_ id: Identity, _ ip: String, _ port: Int, secure: Bool, _ path: String) throws {
        c = try Conn(ip, port, tls: secure ? id : nil, 4)
        let key = Data((0..<16).map { _ in UInt8.random(in: 0...255) }).base64EncodedString()
        do {
            try c.write(Data(("GET \(path) HTTP/1.1\r\nHost: \(ip):\(port)\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: \(key)\r\nSec-WebSocket-Version: 13\r\n\r\n").utf8))
            var h = [UInt8]()
            while !h.suffix(4).elementsEqual([13, 10, 13, 10]) {
                h += try c.read(1, 8)
                if h.count > 16000 { throw TvError(.cut) }
            }
            guard String(decoding: h, as: UTF8.self).components(separatedBy: "\r\n")[0].contains(" 101") else { throw TvError.msg("The TV refused the connection") }
        } catch { c.close(); throw error }
    }
    func send(_ t: String) throws { try frame(1, Array(t.utf8)) }
    func ping() throws { try frame(9, []) }

    private func frame(_ op: UInt8, _ b: [UInt8]) throws {
        var f: [UInt8] = [0x80 | op]
        if b.count < 126 { f.append(0x80 | UInt8(b.count)) }
        else if b.count < 65536 { f += [0x80 | 126, UInt8(b.count >> 8), UInt8(b.count & 255)] }
        else { f.append(0x80 | 127); for i in (0..<8).reversed() { f.append(UInt8(b.count >> (8 * i) & 255)) } }
        let m = (0..<4).map { _ in UInt8.random(in: 0...255) }
        f += m
        for (i, x) in b.enumerated() { f.append(x ^ m[i & 3]) }
        lock.lock()
        defer { lock.unlock() }
        try c.write(Data(f))
    }

    /// Waits for the next text message. Only the wait for a new frame can time out harmlessly.
    func read(_ timeout: Double) throws -> String {
        while true {
            let h = try c.read(2, timeout), op = h[0] & 15
            do {
                var n = Int(h[1] & 127)
                if n > 125 { n = try c.read(n == 126 ? 2 : 8, 10).reduce(0) { ($0 & 0xFFFFFFFFFF) << 8 | Int($1) } }
                guard n + part.count < 8_000_000 else { throw TvError(.cut) }
                let mask = h[1] & 128 != 0 ? try c.read(4, 10) : nil
                var b = try c.read(n, 10)
                if let m = mask { for i in b.indices { b[i] ^= m[i & 3] } }
                if op == 8 { throw TvError(.cut) }
                if op == 9 { try frame(10, b); continue }
                if op == 10 { continue }
                part += b
                if h[0] & 128 != 0 { defer { part = [] }; return String(decoding: part, as: UTF8.self) }
            } catch let e as TvError { throw e.kind == .timeout ? TvError(.cut) : e }
        }
    }
    func close() { c.close() }
}
