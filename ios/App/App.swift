import UIKit
import WebKit

@main final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(_ a: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        signal(SIGPIPE, SIG_IGN)
        return true
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    private let remote = RemoteController()
    func scene(_ s: UIScene, willConnectTo: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let s = s as? UIWindowScene else { return }
        let w = UIWindow(windowScene: s)
        w.rootViewController = remote
        w.makeKeyAndVisible()
        window = w
    }
    func sceneDidBecomeActive(_ s: UIScene) { remote.front() }
    func sceneDidEnterBackground(_ s: UIScene) { remote.hub.sleep() }
}

final class Settings: Store {
    func get(_ k: String) -> String? { UserDefaults.standard.string(forKey: k) }
    func put(_ k: String, _ v: String?) { UserDefaults.standard.set(v, forKey: k) }
}

final class RemoteController: UIViewController, WKScriptMessageHandler, WKURLSchemeHandler, WKNavigationDelegate {
    private static let home = URL(string: "remote://app/index.html")!
    private let body = UIColor(red: 13 / 255, green: 27 / 255, blue: 32 / 255, alpha: 1)
    private var web: WKWebView!
    private var loaded = false
    private let tick = UIImpactFeedbackGenerator(style: .light)
    private(set) lazy var hub = Hub(Settings(), RemoteController.addresses, { [weak self] json in
        DispatchQueue.main.async { self?.js("window.onTv&&onTv(\(json))") }
    })

    private static func addresses() -> [String] {
        #if DEBUG
        if let t = ProcessInfo.processInfo.environment["TVR_IP"] { return [t] } // the simulator test's pretend network
        #endif
        return Net.wifi()
    }

    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .portrait }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = body
        let c = WKWebViewConfiguration()
        c.setURLSchemeHandler(self, forURLScheme: "remote")
        c.userContentController.add(Weak(self), name: "n")
        c.userContentController.addUserScript(WKUserScript(source: "window.IOS=true;window.Native={call:j=>webkit.messageHandlers.n.postMessage(j)}", injectionTime: .atDocumentStart, forMainFrameOnly: true))
        web = WKWebView(frame: .zero, configuration: c)
        web.isOpaque = false
        web.backgroundColor = body
        web.navigationDelegate = self
        web.scrollView.isScrollEnabled = false
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.allowsLinkPreview = false
        web.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(web)
        let g = view.safeAreaLayoutGuide
        let low = web.bottomAnchor.constraint(equalTo: g.bottomAnchor)
        low.priority = .defaultHigh
        NSLayoutConstraint.activate([web.topAnchor.constraint(equalTo: g.topAnchor), web.leadingAnchor.constraint(equalTo: g.leadingAnchor), web.trailingAnchor.constraint(equalTo: g.trailingAnchor),
                                     low, web.bottomAnchor.constraint(lessThanOrEqualTo: view.keyboardLayoutGuide.topAnchor)])
        web.load(URLRequest(url: RemoteController.home))
    }

    private func js(_ s: String) { web?.evaluateJavaScript(s, completionHandler: nil) }

    /// Also runs when iOS's "find devices on your network" question closes: then the first search, which it blocked, runs again.
    func front() {
        guard loaded else { return }
        hub.wake()
        js("if($('#find').classList.contains('on')&&!Object.keys(devs).length&&!$('.sheet.on'))scan()")
    }

    // The screen is a page inside the app. Nothing is ever loaded from the internet.
    func webView(_ w: WKWebView, start t: WKURLSchemeTask) {
        guard t.request.url == RemoteController.home, let f = Bundle.main.url(forResource: "index", withExtension: "html"), let d = try? Data(contentsOf: f) else {
            t.didFailWithError(URLError(.fileDoesNotExist))
            return
        }
        t.didReceive(URLResponse(url: RemoteController.home, mimeType: "text/html", expectedContentLength: d.count, textEncodingName: "utf-8"))
        t.didReceive(d)
        t.didFinish()
    }
    func webView(_ w: WKWebView, stop t: WKURLSchemeTask) {}
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        decisionHandler(a.request.url == RemoteController.home ? .allow : .cancel)
    }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { loaded = false; w.load(URLRequest(url: RemoteController.home)) }

    func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) {
        guard let s = m.body as? String, let a = (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [Any], let what = a.first as? String else { return }
        func str(_ i: Int) -> String { a.count > i ? a[i] as? String ?? "" : "" }
        switch what {
        case "key": if a.count > 2, let p = Phase(rawValue: Json.int(a[2], 0)) { hub.key(str(1), p) }
        case "text": hub.text(str(1))
        case "launch": hub.launch(str(1))
        case "askApp": hub.askApp()
        case "code": hub.code(str(1))
        case "scan": hub.scan()
        case "open": hub.open(str(1), str(2), str(3))
        case "openIp": hub.openIp(str(1))
        case "wake": hub.wake()
        case "halt": hub.sleepNow()
        case "buzz": tick.impactOccurred()
        case "copy": UIPasteboard.general.string = str(1)
        case "web": if let u = URL(string: str(1)), u.scheme == "https" { UIApplication.shared.open(u) }
        case "loaded": loaded = true; js("begin(\(hub.saved.isEmpty ? "null" : hub.saved))")
        default: break
        }
    }

    /// The web view would otherwise keep this screen alive forever.
    private final class Weak: NSObject, WKScriptMessageHandler {
        weak var to: RemoteController?
        init(_ t: RemoteController) { to = t }
        func userContentController(_ u: WKUserContentController, didReceive m: WKScriptMessage) { to?.userContentController(u, didReceive: m) }
    }
}
