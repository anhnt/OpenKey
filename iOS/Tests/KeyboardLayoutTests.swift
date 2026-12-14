import XCTest
import UIKit

/// Field-specific layouts like the system keyboard (email, URL, web search, number pads), rendered for a look.
final class KeyboardLayoutTests: XCTestCase {
    private func render(_ type: UIKeyboardType, layer: KeyboardView.Layer = .letters, _ name: String) -> KeyboardView {
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
        kb.fieldType = type
        kb.layer_ = layer
        kb.backgroundColor = UIColor(red: 0.82, green: 0.83, blue: 0.86, alpha: 1)
        kb.layoutIfNeeded()
        let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in kb.layer.render(in: ctx.cgContext) }
        try? FileManager.default.createDirectory(atPath: "/tmp/claude-501/layouts", withIntermediateDirectories: true)
        try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/layouts/\(name).png"))
        return kb
    }
    private func titles(_ kb: KeyboardView) -> [String] { kb.subviews.compactMap { ($0 as? KeyCap)?.label.text } }

    func testEmailHasAtAndDot() { let t = titles(render(.emailAddress, "email")); XCTAssertTrue(t.contains("@") && t.contains(".")) }
    func testURLHasSlashAndDotCom() { let t = titles(render(.URL, "url")); XCTAssertTrue(t.contains("/") && t.contains(".com")) }
    func testWebSearchHasDot() { XCTAssertTrue(titles(render(.webSearch, "websearch")).contains(".")) }
    func testNumberPad() {
        let kb = render(.numberPad, layer: .numpad, "numberpad")
        XCTAssertEqual(Set(titles(kb).filter { !$0.isEmpty }), Set("1234567890".map(String.init)))
    }
    func testDecimalAndPhonePads() {
        XCTAssertTrue(titles(render(.decimalPad, layer: .numpad, "decimalpad")).contains(Locale.current.decimalSeparator ?? "."))
        XCTAssertTrue(titles(render(.phonePad, layer: .numpad, "phonepad")).contains("+"))
    }
    func testDefaultUnchanged() { let t = titles(render(.default, "default")); XCTAssertFalse(t.contains("@")) }
}

/// Design proposals: the VI/EN key in the top-left corner of the suggestion strip (Tony). Renders only.
final class LanguageKeyProposalTests: XCTestCase {
    func testRenderProposals() {
        KeyboardView.barOn = true
        for dark in [false, true] {
            for style in 0...3 {
                KeyboardView.langStyle = style
                let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
                kb.dark = dark
                kb.languageShort = "VI"; kb.languageTitle = "Tiếng Việt"
                kb.backgroundColor = dark ? UIColor(white: 0.17, alpha: 1) : UIColor(red: 0.82, green: 0.83, blue: 0.86, alpha: 1)
                kb.suggestions = [Suggestion(text: "tooi", quoted: true), Suggestion(text: "tôi", highlighted: true), Suggestion(text: "tối")]
                kb.layoutIfNeeded()
                let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in kb.layer.render(in: ctx.cgContext) }
                try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/layouts/lang_\(style)_\(dark ? "dark" : "light").png"))
            }
        }
        KeyboardView.langStyle = 1
    }

    func testPillStates() {
        KeyboardView.barOn = true; KeyboardView.langStyle = 1
        for (lang, title) in [("VI", "Tiếng Việt"), ("EN", "English")] {
            let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
            kb.languageShort = lang; kb.languageTitle = title
            kb.backgroundColor = UIColor(red: 0.82, green: 0.83, blue: 0.86, alpha: 1)
            kb.layoutIfNeeded()
            let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in kb.layer.render(in: ctx.cgContext) }
            try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/layouts/pill_\(lang).png"))
            let caps = kb.subviews.compactMap { $0 as? KeyCap }
            // the language key stays in the corner (it takes the taps); the corner element draws VI/EN over it
            XCTAssertTrue(caps.contains { $0.frame.minY < 40 && $0.frame.minX < 20 }, "the pill sits in the strip's corner")
            XCTAssertFalse(kb.mark.isHidden)
            XCTAssertEqual(kb.mark.vietnamese, lang == "VI")
        }
        KeyboardView.barOn = false
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
        kb.layoutIfNeeded()
        XCTAssertTrue(kb.subviews.compactMap { $0 as? KeyCap }.contains { $0.label.text == "VI" && $0.frame.minY > 150 }, "no strip: back in the bottom row")
    }
}


/// Key frames vs the iOS 26.5 system keyboard, measured from simulator screenshots of iPhone 17 Pro Max (440 pt).
final class SystemKeyboardGeometryTests: XCTestCase {
    func testMatchesSystemKeyboardAt440() throws {
        let had = KeyboardView.portraitWidthForTests
        KeyboardView.portraitWidthForTests = 440   // a Pro Max's sizes on any simulator (CodeRabbit on #163)
        defer { KeyboardView.portraitWidthForTests = had }
        KeyboardView.barOn = true; KeyboardView.langStyle = 1
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 440, height: KeyboardView.keyboardHeight(compactHeight: false)))
        kb.layoutIfNeeded()
        let caps = kb.subviews.compactMap { $0 as? KeyCap }
        func frame(_ label: String) -> CGRect? { caps.first { $0.label.text == label }?.frame }
        let q = try XCTUnwrap(frame("q")), a = try XCTUnwrap(frame("a")), z = try XCTUnwrap(frame("z")), p = try XCTUnwrap(frame("p"))
        let top = q.minY
        func near(_ v: CGFloat, _ want: CGFloat, _ what: String) { XCTAssertEqual(v, want, accuracy: 0.5, what) }
        near(q.minX, 6.67, "q x"); near(q.width, 37.33, "letter width"); near(q.height, 45, "key height")
        near(p.maxX, 433.67, "p right edge")
        near(a.minX, 28.0, "a x"); near(a.minY - top, 56, "row pitch")
        near(z.minX, 71.33, "z x"); near(z.minY - top, 112, "row 3")
        // row 3 sides: shift 6.67 w 50.0, delete 383.33 w 50.33; bottom row: 123 w 48 at 6.67, return 331.33 w 102.33
        let row3 = caps.filter { abs($0.frame.minY - z.minY) < 1 }.sorted { $0.frame.minX < $1.frame.minX }
        near(row3.first!.frame.width, 50, "shift width"); near(row3.last!.frame.minX, 383.33, "delete x")
        let bottom = caps.filter { abs($0.frame.minY - (top + 168)) < 1 }.sorted { $0.frame.minX < $1.frame.minX }
        near(bottom.first!.frame.width, 48, "123 width"); near(bottom.last!.frame.minX, 331.33, "return x"); near(bottom.last!.frame.width, 102.33, "return width")
    }

    /// iPhone Duo open (iOS 27), measured on Tony's screenshots of the system keyboard and ours side by side
    /// (2.69 px a point, our 56 pt pitch as the ruler). Our view there is 654.4 pt wide (the screen less ~7 pt a side).
    /// System, in our view's points: side 10.6, letters 55.3 on a 64.2 pitch, keys 49.4 tall on 63.9, shift and
    /// delete 74.7, bottom row 123 81 · globe 51.3 · space · return 111.2.
    func testMatchesSystemKeyboardOnTheDuo() throws {
        KeyboardView.portraitWidthForTests = 669
        defer { KeyboardView.portraitWidthForTests = nil }
        KeyboardView.barOn = true; KeyboardView.langStyle = 1
        let W: CGFloat = 654.4
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: W, height: KeyboardView.keyboardHeight(compactHeight: false)))
        kb.showsGlobe = true
        kb.layoutIfNeeded()
        let caps = kb.subviews.compactMap { $0 as? KeyCap }
        func frame(_ label: String) -> CGRect? { caps.first { $0.label.text == label }?.frame }
        let q = try XCTUnwrap(frame("q")), a = try XCTUnwrap(frame("a")), z = try XCTUnwrap(frame("z")), p = try XCTUnwrap(frame("p"))
        let top = q.minY
        func near(_ v: CGFloat, _ want: CGFloat, _ what: String) { XCTAssertEqual(v, want, accuracy: 0.6, what) }
        near(q.minX, 10.6, "q x"); near(q.width, 55.3, "letter width"); near(q.height, 49.4, "key height")
        near(p.maxX, W - 10.6, "p right edge")
        near(a.minX, 10.6 + 64.2 / 2, "a x"); near(a.minY - top, 63.9, "row pitch")
        near(z.minX, 10.6 + 64.2 * 1.5, "z x"); near(z.minY - top, 2 * 63.9, "row 3")
        let row3 = caps.filter { abs($0.frame.minY - z.minY) < 1 }.sorted { $0.frame.minX < $1.frame.minX }
        near(row3.first!.frame.width, 74.7, "shift width"); near(row3.last!.frame.maxX, W - 10.6, "delete right edge")
        let bottom = caps.filter { abs($0.frame.minY - (top + 3 * 63.9)) < 1 && !$0.isHidden }.sorted { $0.frame.minX < $1.frame.minX }
        near(bottom.first!.frame.width, 81, "123 width"); near(bottom.last!.frame.width, 111.2, "return width")
        near(bottom.last!.frame.maxX, W - 10.6, "return right edge")
        near(kb.bounds.height - (top + 3 * 63.9 + 49.4), 3, "bottom inset")
        // a picture in the dark, to hold against the screenshots
        kb.dark = true
        let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in
            UIColor(white: 0.12, alpha: 1).setFill(); ctx.fill(kb.bounds)
            kb.layer.render(in: ctx.cgContext)
        }
        try? FileManager.default.createDirectory(atPath: "/tmp/claude-501/duo", withIntermediateDirectories: true)
        try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/duo/letters_duo.png"))
    }
}

/// The brand on the right of an empty suggestion strip (Tony). Renders only.
final class StripBrandTests: XCTestCase {
    func testRenderEmptyAndFullStrip() {
        KeyboardView.barOn = true
        KeyboardView.langStyle = 1
        for dark in [false, true] {
            for (name, s) in [("empty", [Suggestion]()), ("words", [Suggestion(text: "tooi", quoted: true), Suggestion(text: "tôi", highlighted: true), Suggestion(text: "tối")])] {
                let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
                kb.dark = dark
                kb.languageShort = "VI"; kb.languageTitle = "Tiếng Việt"
                kb.backgroundColor = dark ? UIColor(white: 0.17, alpha: 1) : UIColor(red: 0.82, green: 0.83, blue: 0.86, alpha: 1)
                kb.suggestions = s
                kb.layoutIfNeeded()
                let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in kb.layer.render(in: ctx.cgContext) }
                try? FileManager.default.createDirectory(atPath: "/tmp/claude-501/layouts", withIntermediateDirectories: true)
                try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/layouts/brand_\(name)_\(dark ? "dark" : "light").png"))
            }
        }
    }
}

/// The corner mark's opening plays at most once every 10 minutes (Tony).
final class MarkIntroThrottleTests: XCTestCase {
    func testIntroAtMostEveryTenMinutes() {
        KeyboardView.barOn = true; KeyboardView.langStyle = 1
        let key = "markIntroLast"
        UserDefaults.standard.removeObject(forKey: key)
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
        kb.layoutIfNeeded()
        kb.playMarkIntro()
        let first = UserDefaults.standard.double(forKey: key)
        XCTAssertGreaterThan(first, 0, "the first opening plays")
        kb.playMarkIntro()
        XCTAssertEqual(UserDefaults.standard.double(forKey: key), first, "a second opening right after does not")
        UserDefaults.standard.set(first - 601, forKey: key)
        kb.playMarkIntro()
        XCTAssertGreaterThan(UserDefaults.standard.double(forKey: key), first - 601, "after 10 minutes it plays again")
        UserDefaults.standard.removeObject(forKey: key)
    }
}

/// The key under the corner element never shows, even when the strip came on after the keyboard was built
/// (Tony, build 51: a key-coloured square behind the pill in dark mode).
final class CornerKeyInvisibleTests: XCTestCase {
    func testLanguageKeyClearAfterStripTurnsOn() {
        KeyboardView.barOn = false; KeyboardView.langStyle = 1
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
        kb.dark = true
        kb.layoutIfNeeded()
        KeyboardView.barOn = true
        kb.setNeedsLayout(); kb.layoutIfNeeded()
        let cap = kb.subviews.compactMap { $0 as? KeyCap }.first { $0.frame.minY < 40 && $0.frame.minX < 20 }
        XCTAssertNotNil(cap)
        XCTAssertEqual(cap?.backgroundColor, .clear)
        XCTAssertEqual(cap?.normalColor, .clear)
    }
}

/// Nudges in the empty suggestion strip (Tony's words): rendered at rest, in light and dark.
final class NudgeRenderTests: XCTestCase {
    func testRenderNudges() {
        KeyboardView.barOn = true
        KeyboardView.langStyle = 1
        for dark in [false, true] {
            for k in [NudgeView.Kind.review] {
                let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 402, height: KeyboardView.keyboardHeight(compactHeight: false)))
                kb.dark = dark
                kb.languageShort = "VI"; kb.languageTitle = "Tiếng Việt"
                kb.backgroundColor = dark ? UIColor(white: 0.17, alpha: 1) : UIColor(red: 0.82, green: 0.83, blue: 0.86, alpha: 1)
                kb.layoutIfNeeded()
                kb.bar.showNudge(k)
                kb.bar.layer.removeAllAnimations()
                kb.bar.subviews.forEach { v in v.layer.removeAllAnimations(); v.subviews.forEach { $0.layer.removeAllAnimations() } }
                RunLoop.main.run(until: Date().addingTimeInterval(2.5))
                kb.layoutIfNeeded()
                let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in kb.layer.render(in: ctx.cgContext) }
                try? FileManager.default.createDirectory(atPath: "/tmp/claude-501/layouts", withIntermediateDirectories: true)
                try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/layouts/nudge_\(k.rawValue)_\(dark ? "dark" : "light").png"))
            }
        }
    }
}

/// When the nudges show (Nudges.swift), on a clock the test moves.
final class NudgesTests: XCTestCase {
    private var t = Date(timeIntervalSince1970: 1_800_000_000)
    private func make() -> Nudges {
        let d = UserDefaults(suiteName: "nudges-test-\(UUID().uuidString)")!
        return Nudges(defaults: d, clock: { [unowned self] in self.t })
    }
    func testReviewAfter100CleanSwitches() {
        let n = make()
        for _ in 0..<99 { n.autoSwitched() }
        XCTAssertNil(n.due())
        n.autoSwitched()
        XCTAssertEqual(n.due(), .review)
        n.shown(.review)
        XCTAssertNil(n.due(), "once a day at most")
        t += 86401
        XCTAssertEqual(n.due(), .review)
        n.closed(.review)
        t += 86401
        XCTAssertNil(n.due(), "✕: again at 500")
        for _ in 0..<400 { n.autoSwitched() }
        XCTAssertEqual(n.due(), .review)
        n.acted(.review)
        t += 86401
        XCTAssertNil(n.due(), "rated: never again")
    }
    func testNoReviewRightAfterAnUndo() {
        let n = make()
        for _ in 0..<95 { n.autoSwitched() }
        n.undone()
        for _ in 0..<10 { n.autoSwitched() }
        XCTAssertNil(n.due(), "an undo in the last 20 switches")
        for _ in 0..<10 { n.autoSwitched() }
        XCTAssertEqual(n.due(), .review)
    }
    func testNoFeedbackNudgeAfterUndos() {
        let n = make()
        for _ in 0..<5 { n.undone() }
        XCTAssertNil(n.due(), "the bug-report nudge is gone (2026-12-13)")
    }
    func testManualSwitchRightAfterAnAutoOneIsAnUndo() {
        let n = make()
        for _ in 0..<119 { n.autoSwitched() }
        t += 2; n.manualSwitch()
        n.autoSwitched()
        XCTAssertNil(n.due(), "an undo in the last 20 switches")
        let m = make()
        for _ in 0..<119 { m.autoSwitched() }
        t += 10; m.manualSwitch()
        m.autoSwitched()
        XCTAssertEqual(m.due(), .review, "a switch long after isn't an undo")
    }
}

/// The space bar is always there (a Duo user, 2026-12-14: "sometimes the keyboard doesn't show the space bar").
final class SpaceBarAlwaysShowsTests: XCTestCase {
    override func tearDown() { KeyboardView.portraitWidthForTests = nil; KeyboardView.barOn = false; super.tearDown() }
    private func space(_ kb: KeyboardView) -> CGRect? { kb.capFramesForTests.first { $0.kind == .space }?.frame }
    /// Every key inside the view, none on another.
    private func checkKeys(_ kb: KeyboardView, _ what: String) {
        let frames = kb.capFramesForTests.map(\.frame)
        for f in frames { XCTAssertTrue(kb.bounds.insetBy(dx: -0.5, dy: -0.5).contains(f), "\(what): \(f) outside \(kb.bounds)") }
        for i in frames.indices { for j in frames.indices where j > i {
            XCTAssertFalse(frames[i].insetBy(dx: 0.5, dy: 0.5).intersects(frames[j]), "\(what): \(frames[i]) on \(frames[j])")
        } }
    }

    /// On the open Duo the keyboard can be a pane beside another app: the iPhone's sizes there (the Duo's took all the
    /// bottom row's room), and below that the keys beside the space bar shrink first.
    func testDuoFullAndPaneWidths() throws {
        KeyboardView.portraitWidthForTests = 669
        for W in [654.4, 480, 400, 330, 300, 260] as [CGFloat] {
            for bar in [true, false] { for globe in [true, false] {
                for type in [UIKeyboardType.default, .emailAddress, .webSearch, .twitter] {
                    KeyboardView.barOn = bar
                    let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: W, height: KeyboardView.keyboardHeight(compactHeight: false, width: W)))
                    kb.showsGlobe = globe; kb.fieldType = type
                    kb.layoutIfNeeded()
                    let what = "W \(W) bar \(bar) globe \(globe) field \(type.rawValue)"
                    let s = try XCTUnwrap(space(kb), what)
                    XCTAssertGreaterThanOrEqual(s.width, 38.9, what)
                    checkKeys(kb, what)
                }
            } }
        }
    }

    /// The Duo opened under the keyboard and iOS kept the folded height: the rows close up, the bottom one stays.
    func testShortHeightKeepsTheBottomRow() throws {
        KeyboardView.portraitWidthForTests = 669
        KeyboardView.barOn = true
        let folded = KeyboardView.keyboardHeight(compactHeight: false, width: 466)
        XCTAssertLessThan(folded, KeyboardView.keyboardHeight(compactHeight: false, width: 654.4))
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: 654.4, height: folded))
        kb.layoutIfNeeded()
        let s = try XCTUnwrap(space(kb))
        XCTAssertLessThanOrEqual(s.maxY, folded - 2)
        XCTAssertGreaterThan(s.height, 40)
        checkKeys(kb, "folded height, open width")
    }

    /// The keyboard's height follows its width: a pane beside another app, the Duo folding.
    func testHeightFollowsTheWidth() {
        KeyboardView.portraitWidthForTests = 669
        KeyboardView.barOn = true
        let vc = KeyboardViewController()
        vc.proxy = CursorProxy()
        vc.loadViewIfNeeded()
        let height = { vc.view.constraints.first { $0.firstAttribute == .height && $0.secondItem == nil }?.constant ?? 0 }
        vc.view.frame = CGRect(x: 0, y: 0, width: 654.4, height: 300)
        vc.view.layoutIfNeeded()
        vc.viewWillAppear(false)
        XCTAssertEqual(height(), KeyboardView.keyboardHeight(compactHeight: false, width: 654.4), accuracy: 0.01)
        vc.viewDidAppear(false)
        for W in [330, 466, 654.4] as [CGFloat] {
            vc.view.frame.size.width = W
            vc.view.setNeedsLayout(); vc.view.layoutIfNeeded()
            XCTAssertEqual(height(), KeyboardView.keyboardHeight(compactHeight: false, width: W), accuracy: 0.01, "width \(W)")
        }
        XCTAssertLessThan(KeyboardView.keyboardHeight(compactHeight: false, width: 330), KeyboardView.keyboardHeight(compactHeight: false, width: 654.4))
    }

    /// Open, the Duo told the keyboard the folded screen's width (Tony's screenshot, 2026-12-14: Pro Max keys
    /// stretched across it): the keyboard's own width decides, so the Duo's sizes.
    func testDuoSizesWhateverTheScreenSays() throws {
        KeyboardView.portraitWidthForTests = 466
        KeyboardView.barOn = true
        let W: CGFloat = 654.4
        let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: W, height: KeyboardView.keyboardHeight(compactHeight: false, width: W)))
        kb.showsGlobe = true
        kb.layoutIfNeeded()
        let q = try XCTUnwrap(kb.capFramesForTests.first { $0.kind == .char("q") }?.frame)
        XCTAssertEqual(q.height, 49.4, accuracy: 0.1); XCTAssertEqual(q.minX, 10.6, accuracy: 0.1)
        XCTAssertEqual(kb.bounds.height - q.minY - 3 * 63.9 - 49.4, 3, accuracy: 0.1, "bottom inset")
        checkKeys(kb, "Duo told 466")
    }

    /// Diagnostics: a touch on delete is logged with where it landed and what it typed; a letter's place never is.
    func testTouchNoteKeepsLettersPrivate() {
        Diag.noteTouch(CGPoint(x: 600, y: 150), under: .backspace, typed: .char("n"))
        XCTAssertEqual(Diag.lastTouch, "at=600,150 under=delete typed=letter")
        Diag.noteTouch(CGPoint(x: 450, y: 150), under: .char("n"), typed: .char("m"))
        XCTAssertEqual(Diag.lastTouch, "")
        Diag.noteTouch(CGPoint(x: 450, y: 150), under: .char("n"), typed: .backspace)
        XCTAssertEqual(Diag.lastTouch, "under=letter typed=delete")
        Diag.lastTouch = ""
    }

    /// iPhones keep their layouts: the same frames whatever width is passed in for them.
    func testIPhonesUnchanged() {
        for W in [375, 402, 440] as [CGFloat] {
            KeyboardView.portraitWidthForTests = W
            XCTAssertEqual(KeyboardView.keyboardHeight(compactHeight: false, width: W), KeyboardView.keyboardHeight(compactHeight: false))
        }
    }
}

/// Pictures of the Duo's keyboard full width, beside another app, and at the folded height, for a look.
final class SpaceBarRenderTests: XCTestCase {
    func testRenderDuoWidths() {
        KeyboardView.portraitWidthForTests = 669
        KeyboardView.barOn = true
        defer { KeyboardView.portraitWidthForTests = nil }
        for (name, W, H) in [("duo_full", 654.4, nil), ("duo_pane", 330, nil), ("duo_unfolding", 654.4, KeyboardView.keyboardHeight(compactHeight: false, width: 466))] as [(String, CGFloat, CGFloat?)] {
            let kb = KeyboardView(frame: CGRect(x: 0, y: 0, width: W, height: H ?? KeyboardView.keyboardHeight(compactHeight: false, width: W)))
            kb.showsGlobe = true
            kb.languageShort = "VI"; kb.languageTitle = "Tiếng Việt"
            kb.layoutIfNeeded()
            let img = UIGraphicsImageRenderer(bounds: kb.bounds).image { ctx in
                UIColor(red: 0.82, green: 0.83, blue: 0.86, alpha: 1).setFill(); ctx.fill(kb.bounds)
                kb.layer.render(in: ctx.cgContext)
            }
            try? FileManager.default.createDirectory(atPath: "/tmp/claude-501/space", withIntermediateDirectories: true)
            try? img.pngData()?.write(to: URL(fileURLWithPath: "/tmp/claude-501/space/\(name).png"))
        }
    }
}
