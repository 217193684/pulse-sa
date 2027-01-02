import XCTest

/// Uses the app on a simulated iPhone against tools/fake_tv.py running on the same Mac.
final class RemoteUITests: XCTestCase {
    let app = XCUIApplication()
    var log: String { (try? String(contentsOfFile: "/tmp/ui_tv.log", encoding: .utf8)) ?? "" }
    func shot(_ n: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = n; a.lifetime = .keepAlways; add(a); try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "/tmp/shots/\(n).png")) }
    func tv(_ t: String, _ sec: Double = 10) -> Bool { let e = Date(timeIntervalSinceNow: sec); while Date() < e { if log.contains(t) { return true }; usleep(150_000) }; return false }
    func times(_ t: String) -> Int { log.components(separatedBy: t).count - 1 }
    func text(_ t: String) -> XCUIElement { app.webViews.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", t)).firstMatch }
    func button(_ t: String) -> XCUIElement { app.webViews.buttons[t].firstMatch }

    func round(_ when: String) { let f = button("OK").frame; XCTAssertEqual(f.width, f.height, accuracy: 2, "OK button is round \(when)") }

    func testWholeApp() {
        continueAfterFailure = true
        app.launchEnvironment["TVR_IP"] = "127.0.0.77"
        app.launch()
        XCTAssert(text("127.0.0.1").waitForExistence(timeout: 60), "finds the TV"); shot("1_find")
        text("127.0.0.1").tap()
        XCTAssert(tv("CODE ", 25), "TV shows a code")
        let box = app.webViews.textFields.firstMatch
        XCTAssert(box.waitForExistence(timeout: 10)); box.tap(); sleep(1)
        let code = log.components(separatedBy: "CODE ").last!.prefix(6)
        box.typeText("00000"); shot("2_pair"); box.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 5))
        box.typeText(String(code))
        XCTAssert(tv("CONNECTED", 20), "pairs"); XCTAssert(button("OK").waitForExistence(timeout: 10)); sleep(1); shot("3_remote"); round("normally")
        for (b, k) in [("Up", "DPAD_UP"), ("Down", "DPAD_DOWN"), ("Left", "DPAD_LEFT"), ("Right", "DPAD_RIGHT"), ("OK", "DPAD_CENTER"), ("Back", "BACK"), ("Home", "HOME"), ("TV menu", "SETTINGS"),
                       ("Volume up", "VOLUME_UP"), ("Volume down", "VOLUME_DOWN"), ("Mute", "VOLUME_MUTE"), ("Input, HDMI", "TV_INPUT"), ("Channel up", "CHANNEL_UP"), ("Channel down", "CHANNEL_DOWN")] {
            let n = times("KEY \(k) SHORT")
            button(b).tap()
            XCTAssert(tv("KEY \(k) SHORT"), b); usleep(400_000)
            XCTAssertEqual(times("KEY \(k) SHORT"), n + 1, "\(b) sent once")
            XCTAssertEqual(log.components(separatedBy: "\n").last { $0.hasPrefix("KEY") }, "KEY \(k) SHORT", b)
        }
        for (b, k) in [("Home", "HOME"), ("Back", "BACK")] { for p in [CGVector(dx: 0.15, dy: 0.2), CGVector(dx: 0.85, dy: 0.2), CGVector(dx: 0.5, dy: 0.1)] {
            button(b).coordinate(withNormalizedOffset: p).tap(); usleep(600_000)
            XCTAssertEqual(log.components(separatedBy: "\n").last { $0.hasPrefix("KEY") }, "KEY \(k) SHORT", "\(b) corner")
        } }
        button("OK").press(forDuration: 1.2); XCTAssert(tv("DPAD_CENTER START_LONG") && tv("DPAD_CENTER END_LONG"), "long press")
        let v = times("KEY VOLUME_UP"); button("Volume up").press(forDuration: 1.5); usleep(600_000); XCTAssertGreaterThan(times("KEY VOLUME_UP"), v + 3, "hold repeats")
        let w = times("KEY VOLUME_UP"); sleep(1); XCTAssertEqual(times("KEY VOLUME_UP"), w, "repeat stops on release")
        button("Netflix").tap(); XCTAssert(tv("LAUNCH market://launch?id=com.netflix.ninja"), "opens Netflix")
        button("Type").tap(); let t = app.webViews.textFields.firstMatch; XCTAssert(t.waitForExistence(timeout: 5)); t.tap(); sleep(1); t.typeText("Skeem Saam"); shot("4_type")
        XCTAssertLessThan(app.webViews.firstMatch.frame.maxY - button("Send").frame.maxY, 40, "typing panel sits on the keyboard")
        button("Send").tap(); XCTAssert(tv("TEXT 'Skeem Saam' 5 9"), "types"); app.webViews.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.05)).tap(); sleep(1)
        button("Swipe").tap(); sleep(1); let r = times("DPAD_RIGHT"); text("Swipe to move").swipeRight(); usleep(600_000); XCTAssertGreaterThan(times("DPAD_RIGHT"), r, "swipe pad"); shot("5_swipe"); button("Swipe").tap()
        button("Power").tap(); XCTAssert(text("asleep").waitForExistence(timeout: 8), "power state"); button("Power").tap()
        var n = times("CONNECTED")
        XCUIDevice.shared.press(.home); sleep(4); app.activate(); sleep(4); XCTAssertEqual(times("CONNECTED"), n + 1, "comes back after leaving the app")
        n = times("CONNECTED"); app.terminate(); app.launch(); sleep(6); XCTAssertEqual(times("CONNECTED"), n + 1, "restart reconnects"); XCTAssertEqual(times("CODE "), 1, "no second code"); shot("6_restart")
        try? "go".write(toFile: "/tmp/kill_tv", atomically: true, encoding: .utf8)
        XCTAssert(text("Try again").waitForExistence(timeout: 60), "TV off explains itself"); shot("7_off"); round("after the message"); XCTAssertLessThanOrEqual(button("Type").frame.maxY, app.webViews.firstMatch.frame.maxY, "bottom row still fits")
    }
}
