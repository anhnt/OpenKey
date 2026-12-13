package app.vikey.ime

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/**
 * Which key a touch types while a word is under way (D65 English, D66 Vietnamese). Port of iOS/Keyboard/TapModel.swift,
 * fitted there to Apple's keyboard (Tools/suggest/tapfit.py): each nearby key scores how close the touch is (a Gaussian
 * around the key; a wide key is a letter key with a longer middle) plus how likely it is next (SuggestLM.nextLetters /
 * nextKeys for letters, the word ending for space). Inside the middle of a key, that key wins outright, as on Apple's
 * keyboard. Word starts keep the engine's pick. Positions in dp, like the iOS points the numbers were fitted in.
 */
object TapModel {
    class Params(
        val sigmaX: Double = 0.3, val sigmaY: Double = 0.25,   // spread, in letter-key widths / key heights
        val weight: Double = 0.6,                              // how much the next-letter chances count
        val floor: Double = 0.001, val spaceFloor: Double = 0.001, val delete: Double = 0.03, val shift: Double = 0.001,
        val sure: Double = 0.7,                                // inside this share of a key (from its centre), it wins outright
        val offsetY: Double = -0.05,                           // touches count a little higher than they land, in key heights
    )
    val english = Params()
    /** Vietnamese mode (D66): the next Telex key's chances from the Vietnamese model; tuned on Vikey's own Vietnamese
     *  typing test, not Apple's keyboard. */
    val vietnamese = Params(weight = 0.8, sure = 0.5)

    /** The keys the model chooses between; a touch on any other key (123, return, emoji) types that key. */
    fun competes(k: KeyKind) = when (k) {
        is KeyKind.Char -> k.c.length == 1 && k.c[0].isLetter()
        KeyKind.Space, KeyKind.Backspace, KeyKind.Shift -> true
        else -> false
    }

    /** odds: 27 values (a…z, then the word ending). Returns the index into `keys` of the key typed, or -1 when no key
     *  qualifies. */
    fun pick(x: Float, y: Float, keys: List<Pair<KeyKind, RectF>>, odds: DoubleArray, m: Params): Int {
        val cands = keys.indices.filter { competes(keys[it].first) }
        val letterW = cands.firstOrNull { keys[it].first is KeyKind.Char }?.let { keys[it].second.width() } ?: return -1
        if (letterW <= 0) return -1
        // inside the middle of a key: that key
        for (i in cands) {
            val f = keys[i].second
            val rx = abs((x - f.centerX()).toDouble()) / (f.width() / 2)
            val ry = abs((y - f.centerY()).toDouble()) / (f.height() / 2)
            if (max(rx, ry) <= m.sure) return i
        }
        var best = -1; var bestS = Double.NEGATIVE_INFINITY
        for (i in cands) {
            val (k, f) = keys[i]
            val halfExtra = max(f.width() - letterW, 0f) / 2.0 / letterW
            val dx = max(abs((x - f.centerX()).toDouble() / letterW) - halfExtra, 0.0) / m.sigmaX
            val dy = ((y - f.centerY()).toDouble() / f.height() + m.offsetY) / m.sigmaY
            val prior = when (k) {
                is KeyKind.Char -> { val c = k.c[0].code - 97; if (c in 0..25) (1 - m.floor) * odds[c] + m.floor / 26 else m.floor / 26 }
                KeyKind.Space -> odds[26] + m.spaceFloor
                KeyKind.Backspace -> m.delete
                else -> m.shift
            }
            val s = -0.5 * (dx * dx + dy * dy) + m.weight * ln(prior)
            if (s > bestS) { bestS = s; best = i }
        }
        return best
    }
}
