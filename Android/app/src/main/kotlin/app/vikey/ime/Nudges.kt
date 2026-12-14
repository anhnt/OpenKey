package app.vikey.ime

/**
 * When the strip's nudge shows (NudgeView in KeyboardView), kept in the keyboard's own preferences. Port of
 * iOS/Keyboard/Nudges.swift, same rules:
 *
 * The review invite: once Vikey has switched languages on its own 100 times, and the user undid none of the
 * last 20 switches (an undo: a Backspace that puts back an auto-correct or an auto switch, or a manual switch just
 * after an auto one); once a day at most while it's ignored. ✕ asks again at 500; then never. A tap: never again.
 * It shows only on an empty strip, at a quiet moment (VikeyIME: the keyboard opening, a sentence's end), never
 * while a word is being typed.
 *
 * The bug-report nudge after the 2nd undo in a day is gone: users found it annoying (Tony, 2026-12-13).
 * The app's Feedback row stays.
 */
class Nudges(private val d: Store, private val clock: () -> Double = { System.currentTimeMillis() / 1000.0 }) {
    enum class Kind(val raw: String) { REVIEW("review");
        companion object { fun of(raw: String) = entries.firstOrNull { it.raw == raw } } }

    /** Where the counters live (the keyboard's SharedPreferences; a map in tests). */
    interface Store { fun get(key: String): String?; fun set(key: String, value: String?) }

    companion object {
        const val REVIEW_AT = 100; const val REVIEW_AGAIN_AT = 500; const val CLEAN_SWITCHES = 20
        private const val SWITCHES = "nudge.switches"; private const val LAST_UNDO_AT = "nudge.lastUndoAtSwitch"
        private const val LAST_AUTO_SWITCH = "nudge.lastAutoSwitchTime"; private const val REVIEW_DONE = "nudge.reviewDone"
        private const val REVIEW_CLOSED = "nudge.reviewClosed"; private const val REVIEW_SHOWN = "nudge.reviewShownTime"
        private const val DAY = 86400.0
    }

    private val now get() = clock()
    private fun int(k: String) = d.get(k)?.toIntOrNull() ?: 0
    private fun double(k: String) = d.get(k)?.toDoubleOrNull() ?: 0.0

    val switches get() = int(SWITCHES)

    /** Vikey switched the language on its own. */
    fun autoSwitched() { d.set(SWITCHES, (switches + 1).toString()); d.set(LAST_AUTO_SWITCH, now.toString()) }

    /** The user undid what Vikey did (an auto-correct, an auto switch). */
    fun undone() { d.set(LAST_UNDO_AT, switches.toString()) }

    /** A manual switch: an undo when it comes right after an auto switch (within 5 seconds). True when it was one. */
    fun manualSwitch(): Boolean { if (now - double(LAST_AUTO_SWITCH) >= 5) return false; undone(); return true }

    /** The nudge due now, if any. */
    fun due(): Kind? = if (reviewDue()) Kind.REVIEW else null

    private fun reviewDue(): Boolean {
        if (d.get(REVIEW_DONE) == "1" || now - double(REVIEW_SHOWN) < DAY) return false   // once a day at most
        val closed = int(REVIEW_CLOSED)
        if (closed >= 2 || switches < (if (closed == 0) REVIEW_AT else REVIEW_AGAIN_AT)) return false
        return d.get(LAST_UNDO_AT) == null || switches - int(LAST_UNDO_AT) >= CLEAN_SWITCHES
    }

    fun shown(k: Kind) = when (k) { Kind.REVIEW -> d.set(REVIEW_SHOWN, now.toString()) }
    fun closed(k: Kind) = when (k) { Kind.REVIEW -> d.set(REVIEW_CLOSED, (int(REVIEW_CLOSED) + 1).toString()) }
    fun acted(k: Kind) = when (k) { Kind.REVIEW -> d.set(REVIEW_DONE, "1") }
}

/** The keyboard's own preferences as a nudge store. */
class NudgePrefs(private val p: android.content.SharedPreferences) : Nudges.Store {
    override fun get(key: String): String? = p.getString(key, null)
    override fun set(key: String, value: String?) { p.edit().putString(key, value).apply() }
}
