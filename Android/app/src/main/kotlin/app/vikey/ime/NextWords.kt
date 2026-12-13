package app.vikey.ime

import java.nio.ByteBuffer
import java.text.Normalizer

/**
 * Next-word table: "context<TAB>w1<TAB>w2<TAB>w3" lines, sorted by context bytes (Tools/predict/pack.py from
 * vikey-data's counts of 2- and 3-word sequences). Memory-mapped and binary-searched: no load time, little memory.
 * The bar's last resort, when neither model has next words. Port of iOS/Keyboard/NextWords.swift (the same file,
 * iOS/Keyboard/NextWords.tsv).
 */
class NextWords(data: ByteBuffer?) {
    // no line index: the search finds line starts in the mapped bytes, so opening the keyboard neither reads the
    // whole 4.7 MB file nor keeps ~190k offsets
    private val d: ByteBuffer? = data?.duplicate()

    val isEmpty: Boolean get() = d == null || d.capacity() == 0

    /** Up to 3 next words after the last one or two words of `before` (2-word context first). */
    fun predict(before: String): List<String> {
        val words = lastWords(before)
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        if (words.size == 2) out.addAll(lookup(words.joinToString(" ")))
        if (out.size < 3) for (w in lookup(words.last())) if (w !in out && out.size < 3) out.add(w)
        return out
    }

    private fun lookup(key: String): List<String> {
        val b = d ?: return emptyList()
        val n = b.capacity()
        if (n == 0) return emptyList()
        val k = Normalizer.normalize(key, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)
        fun at(i: Int) = b.get(i).toInt() and 0xFF
        fun compare(start: Int): Int {   // the line's context vs the key
            var i = start; var j = 0
            while (i < n && at(i) != 9 && at(i) != 10 && j < k.size) {
                val x = at(i); val y = k[j].toInt() and 0xFF
                if (x != y) return if (x < y) -1 else 1
                i++; j++
            }
            val lineEnded = i >= n || at(i) == 9 || at(i) == 10
            if (lineEnded && j == k.size) return 0
            return if (lineEnded) -1 else 1
        }
        fun lineEnd(start: Int): Int { var e = start; while (e < n && at(e) != 10) e++; return e }
        // binary search over bytes: [lo, hi) holds whole lines; a probe steps back to its line's start
        var lo = 0; var hi = n
        while (lo < hi) {
            var s = (lo + hi) ushr 1
            while (s > lo && at(s - 1) != 10) s--
            val c = compare(s); val end = lineEnd(s)
            if (c == 0) {
                var i = s
                while (i < end && at(i) != 9) i++
                if (i >= end) return emptyList()
                val rest = ByteArray(end - i - 1) { b.get(i + 1 + it) }
                return String(rest, Charsets.UTF_8).split('\t').filter { it.isNotEmpty() }
            }
            if (c < 0) lo = end + 1 else hi = s
        }
        return emptyList()
    }

    companion object {
        /** The last two words of the text if the cursor sits after a space (lowercase; a sentence end stops it).
         *  A combining mark stays with its letter, as in a Swift Character. */
        fun lastWords(before: String): List<String> {
            if (!before.endsWith(" ")) return emptyList()
            val words = ArrayList<String>(); val cur = StringBuilder()
            var i = before.length - 1   // the space
            while (i > 0) {
                val cp = before.codePointBefore(i); i -= Character.charCount(cp)
                if (Character.isLetter(cp) || (Character.getType(cp) == Character.NON_SPACING_MARK.toInt())) { cur.insert(0, String(Character.toChars(cp))); continue }
                // an apostrophe between letters is part of the word: "don't" is not the word "t"
                if ((cp == '\''.code || cp == '’'.code) && cur.isNotEmpty() && i > 0 && Character.isLetter(before.codePointBefore(i))) { cur.insert(0, '\''); continue }
                if (cur.isNotEmpty()) { words.add(0, cur.toString().lowercase()); cur.setLength(0) }
                if (words.size == 2 || cp != ' '.code) break
            }
            if (cur.isNotEmpty() && words.size < 2) words.add(0, cur.toString().lowercase())
            return words.takeLast(2)
        }

        /** The table in the APK's assets (mapped on first use; SuggestLM.install says where). */
        val shared: NextWords by lazy { NextWords(SuggestLM.loader?.invoke("NextWords.tsv")) }
    }
}
