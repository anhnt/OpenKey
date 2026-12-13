package app.vikey.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the nudges show (Nudges.kt), on a clock the test moves. Same cases as iOS/Tests/KeyboardLayoutTests.swift NudgesTests. */
class NudgesTests {
    private var t = 1_800_000_000.0
    private fun make() = Nudges(object : Nudges.Store {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun set(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    }) { t }

    @Test fun reviewAfter100CleanSwitches() {
        val n = make()
        repeat(99) { n.autoSwitched() }
        assertNull(n.due())
        n.autoSwitched()
        assertEquals(Nudges.Kind.REVIEW, n.due())
        n.shown(Nudges.Kind.REVIEW)
        assertNull("once a day at most", n.due())
        t += 86401
        assertEquals(Nudges.Kind.REVIEW, n.due())
        n.closed(Nudges.Kind.REVIEW)
        t += 86401
        assertNull("✕: again at 500", n.due())
        repeat(400) { n.autoSwitched() }
        assertEquals(Nudges.Kind.REVIEW, n.due())
        n.acted(Nudges.Kind.REVIEW)
        t += 86401
        assertNull("rated: never again", n.due())
    }

    @Test fun noReviewRightAfterAnUndo() {
        val n = make()
        repeat(95) { n.autoSwitched() }
        n.undone()
        repeat(10) { n.autoSwitched() }
        assertNull("an undo in the last 20 switches", n.due())
        repeat(10) { n.autoSwitched() }
        assertEquals(Nudges.Kind.REVIEW, n.due())
    }

    @Test fun noFeedbackNudgeAfterUndos() {
        val n = make()
        repeat(5) { n.undone() }
        assertNull("the bug-report nudge is gone (2026-12-13)", n.due())
    }

    @Test fun manualSwitchRightAfterAnAutoOneIsAnUndo() {
        val n = make()
        repeat(119) { n.autoSwitched() }
        t += 2; n.manualSwitch()
        n.autoSwitched()
        assertNull("an undo in the last 20 switches", n.due())
        val m = make()
        repeat(119) { m.autoSwitched() }
        t += 10; m.manualSwitch()
        m.autoSwitched()
        assertEquals("a switch long after isn't an undo", Nudges.Kind.REVIEW, m.due())
    }
}
