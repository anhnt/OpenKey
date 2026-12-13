import Foundation

/// When the strip's nudge shows (Nudge.swift), kept in the keyboard's own defaults (it only reads the shared ones).
///
/// The review invite: once Vikey has switched languages on its own 100 times, and the user undid none of the
/// last 20 switches (an undo: a Backspace that puts back an auto-correct or an auto switch, or a manual switch
/// just after an auto one); once a day at most while it's ignored. ✕ asks again at 500; then never. A tap: never
/// again. It shows only on an empty strip, at a quiet moment (KeyboardViewController: the keyboard opening, a
/// sentence's end), never while a word is being typed.
///
/// The bug-report nudge after the 2nd undo in a day is gone: users found it annoying (Tony, 2026-12-13).
/// The app's Feedback button stays.
final class Nudges {
    static let reviewAt = 100, reviewAgainAt = 500, cleanSwitches = 20

    private let d: UserDefaults
    private let clock: () -> Date
    init(defaults: UserDefaults = .standard, clock: @escaping () -> Date = Date.init) { d = defaults; self.clock = clock }

    private enum K {
        static let switches = "nudge.switches", lastUndoAt = "nudge.lastUndoAtSwitch", lastAutoSwitch = "nudge.lastAutoSwitchTime"
        static let reviewDone = "nudge.reviewDone", reviewClosed = "nudge.reviewClosed", reviewShown = "nudge.reviewShownTime"
    }
    private var now: Double { clock().timeIntervalSince1970 }

    var switches: Int { d.integer(forKey: K.switches) }

    /// Vikey switched the language on its own.
    func autoSwitched() {
        d.set(switches + 1, forKey: K.switches)
        d.set(now, forKey: K.lastAutoSwitch)
    }

    /// The user undid what Vikey did (an auto-correct, an auto switch).
    func undone() {
        d.set(switches, forKey: K.lastUndoAt)
    }

    /// A manual switch: an undo when it comes right after an auto switch (within 5 seconds).
    func manualSwitch() {
        if now - d.double(forKey: K.lastAutoSwitch) < 5 { undone() }
    }

    /// The nudge due now, if any.
    func due() -> NudgeView.Kind? {
        reviewDue() ? .review : nil
    }

    private func reviewDue() -> Bool {
        if d.bool(forKey: K.reviewDone) || now - d.double(forKey: K.reviewShown) < 86400 { return false }   // once a day at most
        let closed = d.integer(forKey: K.reviewClosed)
        guard closed < 2, switches >= (closed == 0 ? Self.reviewAt : Self.reviewAgainAt) else { return false }
        return switches - d.integer(forKey: K.lastUndoAt) >= Self.cleanSwitches || d.object(forKey: K.lastUndoAt) == nil
    }

    func shown(_ k: NudgeView.Kind) {
        d.set(now, forKey: K.reviewShown)
    }
    func closed(_ k: NudgeView.Kind) {
        d.set(d.integer(forKey: K.reviewClosed) + 1, forKey: K.reviewClosed)
    }
    func acted(_ k: NudgeView.Kind) {
        d.set(true, forKey: K.reviewDone)
    }
}
