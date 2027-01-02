// Drives the iPhone app's engine from a keyboard, for tools/test_core.py. usage: try IP[,IP] STATEFILE
import Foundation
setvbuf(stdout, nil, _IOLBF, 0)
signal(SIGPIPE, SIG_IGN)
final class FileStore: Store {
    let path: String, l = NSLock()
    var d: [String: String]
    init(_ p: String) { path = p; d = (try? JSONDecoder().decode([String: String].self, from: Data(contentsOf: URL(fileURLWithPath: p)))) ?? [:] }
    func get(_ k: String) -> String? { l.lock(); defer { l.unlock() }; return d[k] }
    func put(_ k: String, _ v: String?) { l.lock(); d[k] = v; try? JSONEncoder().encode(d).write(to: URL(fileURLWithPath: path)); l.unlock() }
}
let a = CommandLine.arguments
let store = FileStore(a[2])
if a[1] == "adbkey" {
    let i = try Identity.load(store)
    print(store.get("id.cert")!); print(i.adbPublicKey()); print(try i.adbSign([UInt8](repeating: 7, count: 20)).base64EncodedString())
    exit(0)
}
let hub = Hub(store, { a[1].split(separator: ",").map(String.init) }, { print($0) })
while let line = readLine() {
    let w = line.split(separator: " ", maxSplits: 1, omittingEmptySubsequences: false).map(String.init), x = w.count > 1 ? w[1] : ""
    let q = x.split(separator: " ", maxSplits: 2).map(String.init)
    switch w[0] {
    case "scan": hub.scan()
    case "open": hub.open(q[0], q[1], q[2])
    case "ip": hub.openIp(x)
    case "wake": hub.wake()
    case "sleep": hub.sleep()
    case "key": hub.key(q[0], Phase(rawValue: q.count > 1 ? Int(q[1])! : 0)!)
    case "code": hub.code(x)
    case "text": hub.text(x)
    case "launch": hub.launch(x)
    case "app": hub.askApp()
    case "quit": exit(0)
    default: break
    }
}
