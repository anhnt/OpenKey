package app.vikey.ime

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.text.Normalizer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * The words for the suggestion bar: ways to finish the word being typed, and next words, ranked by the words before
 * the cursor. Katz back-off over word triples, pairs and single words counted in FineWeb and Reddit (English) or in
 * Vietnamese text (syllables). Port of iOS/Keyboard/SuggestLM.swift: the same files (iOS/Keyboard/SuggestEN.bin,
 * SuggestVI.bin, built by Tools/suggest/pack_lm.py), the same math.
 * Memory-mapped: opening the keyboard reads nothing, a lookup touches a few pages.
 *
 * Strings: Swift counts Characters (graphemes) where this counts UTF-16 units (the 120- and 300-character tails of
 * the text before the cursor). They differ only for emoji and other surrogate pairs, which end a context anyway.
 */
class SuggestLM(data: ByteBuffer?, nnData: ByteBuffer?, private val networkShare: Double = 0.5) {
    private val nnBuffer = nnData
    /** The next-word network (SuggestNN), which reads further back than two words; null without one. */
    val nn: SuggestNN? by lazy { SuggestNN(nnBuffer, this).takeIf { !it.isEmpty } }
    private val wordOfNetworkId: IntArray by lazy {   // the network's ids back to word ids
        val n = nn ?: return@lazy IntArray(0)
        val m = IntArray(n.V) { -1 }
        for (w in 0 until wordCount) { val k = n.networkId(w); if (k > 0) m[k] = w }
        m
    }

    private val b: ByteBuffer?
    val wordCount: Int
    private val triCount: Int
    private val total: Double
    private val keyOffs: Int; private val blob: Int; private val uni: Int
    private val biStart: Int; private val biTotal: Int; private val biBeta: Int; private val biIds: Int; private val biCounts: Int
    private val triKeys: Int; private val triStart: Int; private val triTotal: Int; private val triBeta: Int; private val triIds: Int; private val triCounts: Int
    private val top: Int   // the 64 most common words: next-word candidates in any context

    init {
        val d = data?.duplicate()?.order(ByteOrder.LITTLE_ENDIAN)
        var ok = d != null && d.capacity() > 32 && magic(d) == "VKLM0002"
        val h = { i: Int -> d!!.getInt(8 + 4 * i) }
        val n = if (ok) h(0) else 0; val nTri = if (ok) h(1) else 0; val nBi = if (ok) h(2) else 0
        val nTriE = if (ok) h(3) else 0; val blobBytes = if (ok) h(4) else 0
        val nCtx = n + 2
        fun align(x: Int) = (x + 3) and 3.inv()
        var o = 8 + 24
        keyOffs = o; o += 4 * (n + 1)
        blob = o; o = align(o + blobBytes)
        uni = o; o += 4 * n
        biStart = o; o += 4 * (nCtx + 1)
        biTotal = o; o += 4 * nCtx
        biBeta = o; o += 4 * nCtx
        biIds = o; o += 2 * nBi
        biCounts = o; o = align(o + 2 * nBi)
        triKeys = o; o += 4 * nTri
        triStart = o; o += 4 * (nTri + 1)
        triTotal = o; o += 4 * nTri
        triBeta = o; o += 4 * nTri
        triIds = o; o += 2 * nTriE
        triCounts = o; o = align(o + 2 * nTriE)
        top = o; o += 2 * 64
        if (ok && o != d!!.capacity()) ok = false   // not the layout this code reads
        b = if (ok) d else null
        wordCount = if (ok) n else 0
        triCount = if (ok) nTri else 0
        total = if (ok) (h(5).toLong() and 0xFFFFFFFFL).toDouble() else 1.0
    }

    val isEmpty: Boolean get() = wordCount == 0

    // MARK: the file

    private fun u32(section: Int, i: Int): Int = b!!.getInt(section + 4 * i)
    private fun u16(section: Int, i: Int): Int = b!!.getShort(section + 2 * i).toInt() and 0xFFFF
    /** A pair's or triple's count, kept as round(ln(count) * 2000). */
    private fun count(section: Int, i: Int): Double = exp(u16(section, i).toDouble() / 2000)
    private fun f32(section: Int, i: Int): Double = b!!.getFloat(section + 4 * i).toDouble()
    private fun byteAt(off: Int): Int = b!!.get(off).toInt() and 0xFF

    /** How a word shows: "I", "YouTube", "don't". */
    fun form(id: Int): String {
        val s = u32(keyOffs, id); val e = u32(keyOffs, id + 1)
        var from = s
        for (i in s until e) if (byteAt(blob + i) == 9) { from = i + 1; break }
        val out = ByteArray(e - from)
        for (i in out.indices) out[i] = b!!.get(blob + from + i)
        return String(out, Charsets.UTF_8)
    }

    /** A word's key against the first `kLen` bytes of `k` (then 0xFF when `plusFF`), in byte order (<0, 0, >0). */
    private fun compare(id: Int, k: ByteArray, kLen: Int = k.size, plusFF: Boolean = false): Int {
        val s = u32(keyOffs, id); val e = u32(keyOffs, id + 1)
        var len = e - s
        for (i in 0 until len) if (byteAt(blob + s + i) == 9) { len = i; break }
        val kl = kLen + if (plusFF) 1 else 0
        val n = min(len, kl)
        for (i in 0 until n) {
            val a = byteAt(blob + s + i); val c = if (i < kLen) k[i].toInt() and 0xFF else 0xFF
            if (a != c) return a - c
        }
        return len - kl
    }

    /** The first id whose key is >= `k` (byte order). */
    private fun lowerBound(k: ByteArray, kLen: Int = k.size, plusFF: Boolean = false): Int {
        var lo = 0; var hi = wordCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(mid, k, kLen, plusFF) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The ids of the words that start with `prefix`: [first, last) (keys are byte-sorted). */
    private fun range(k: ByteArray, kLen: Int = k.size): IntArray = intArrayOf(lowerBound(k, kLen), lowerBound(k, kLen, plusFF = true))

    fun id(word: String): Int? {
        if (isEmpty) return null
        val k = bytes(word); val i = lowerBound(k)
        return if (i < wordCount && compare(i, k) == 0) i else null
    }

    /** Whether some word starts with `prefix` (the prefix itself counts). */
    fun startsWord(prefix: String): Boolean { if (isEmpty) return false; val r = range(bytes(prefix)); return r[0] < r[1] }

    /** How often the word was seen (0 when it isn't a word here). */
    fun count(word: String): Int = id(word)?.let { u32(uni, it) } ?: 0

    /** Whether the typed letters are a word on its way rather than a typo of `over` (a fix that isn't one of the ways
     *  to finish them): after `before`, the words they start are at least 2% as likely as the fix, about how often a
     *  word gets a typo ("spee" → speed after "high", not "see"; "helpi" → helping, not "help"; but "teh" → the, not
     *  Tehran), or the fix isn't English. */
    fun prefersFinishing(prefix: String, over: String, before: String): Boolean {
        if (isEmpty) return false
        val k = bytes(prefix); val r = range(k)
        if (r[0] >= r[1]) return false
        val w = bytes(over)
        if (w.size >= k.size && (k.indices).all { w[it] == k[it] }) return false
        val fix = id(over) ?: return true
        val ctx = context(before)
        var finishing = 0.0; var pFix = 0.0
        scan(r[0], r[1], ctx) { _, p -> finishing += p }
        scan(fix, fix + 1, ctx) { _, p -> pFix = p }
        return finishing >= 0.02 * pFix
    }

    // MARK: the model

    private fun p1(w: Int): Double = (u32(uni, w).toLong() and 0xFFFFFFFFL).toDouble() / total

    /** The first index of a run of ids [lo, hi) (sorted) whose id is >= w. */
    private fun lower(ids: Int, lo0: Int, hi0: Int, w: Int): Int {
        var lo = lo0; var hi = hi0
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (u16(ids, mid) < w) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun triIndex(a: Int, c: Int): Int {
        val k = (a.toLong() shl 16) or c.toLong()
        var lo = 0; var hi = triCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1; val x = u32(triKeys, mid).toLong() and 0xFFFFFFFFL
            if (x == k) return mid
            if (x < k) lo = mid + 1 else hi = mid
        }
        return -1
    }

    /** P(w | the context), from the counts of (last, w) and (before, last, w) when they were kept (NaN when not). */
    private fun p(w: Int, ctx: Ctx, pair: Double, triple: Double): Double {
        val bRow = ctx.last
        if (bRow < 0) return p1(w)
        val n = u32(biTotal, bRow)
        val p2 = if (n == 0) p1(w) else if (!pair.isNaN()) (pair - DISCOUNT) / n else f32(biBeta, bRow) * p1(w)
        val t = ctx.tri
        if (t < 0) return p2
        return if (!triple.isNaN()) (triple - DISCOUNT) / u32(triTotal, t) else f32(triBeta, t) * p2
    }

    /** Every word id in [lo, hi) (a run of the vocabulary) with its P(w | context): one walk along the context's pairs
     *  and triples, which are sorted by id, so no word costs a search. */
    private inline fun scan(lo: Int, hi: Int, ctx: Ctx, body: (Int, Double) -> Unit) {
        val biLo = if (ctx.last >= 0) u32(biStart, ctx.last) else 0; val biHi = if (ctx.last >= 0) u32(biStart, ctx.last + 1) else 0
        val triLo = if (ctx.tri >= 0) u32(triStart, ctx.tri) else 0; val triHi = if (ctx.tri >= 0) u32(triStart, ctx.tri + 1) else 0
        var i = lower(biIds, biLo, biHi, lo); var j = lower(triIds, triLo, triHi, lo)
        for (w in lo until hi) {
            while (i < biHi && u16(biIds, i) < w) i++
            while (j < triHi && u16(triIds, j) < w) j++
            val pair = if (i < biHi && u16(biIds, i) == w) count(biCounts, i) else Double.NaN
            val triple = if (j < triHi && u16(triIds, j) == w) count(triCounts, j) else Double.NaN
            body(w, p(w, ctx, pair, triple))
        }
    }

    /** P(w) blended with the network's guess (nnp: its distribution after the same text). */
    private fun blend(p: Double, w: Int, nnp: FloatArray?): Double {
        val n = nn
        if (nnp == null || n == null) return p
        val k = n.networkId(w)
        return (1 - networkShare) * p + networkShare * (if (k > 0) nnp[k].toDouble() else 0.0)
    }

    // MARK: the context

    /** The two tokens before the cursor's word as ids (-1: none): words, <s> after . ! ? or a new line, <,> after , ; :. */
    class Ctx(val before: Int = -1, val last: Int = -1, val tri: Int = -1)   // tri: the triple table's row for (before, last)

    private var lastContextText: String? = null
    private var lastContext = Ctx()   // a word's keystrokes all share the text before it

    fun context(text: String): Ctx {
        if (isEmpty) return Ctx()
        if (lastContextText == text) return lastContext
        val c = readContext(text)
        lastContextText = text; lastContext = c
        return c
    }

    private fun readContext(text: String): Ctx {
        val sentence = wordCount; val comma = wordCount + 1
        val tail = if (text.length > 120) text.substring(text.length - 120) else text
        val cut = tail.length != text.length
        var toks = ArrayList<Int?>(); if (!cut) toks.add(sentence)   // a cut tail starts mid-sentence
        val word = StringBuilder(); var first = cut   // the cut's first word may be partial: dropped
        fun endWord() {
            if (word.isNotEmpty()) { if (!first) toks.add(id(word.toString())); word.setLength(0) }
            first = false
        }
        // by code point, not grapheme (a combining mark is a letter's part)
        var i = 0
        while (i < tail.length) {
            val cp = tail.codePointAt(i); i += Character.charCount(cp)
            if (Character.isAlphabetic(cp) || Character.getType(cp) == Character.NON_SPACING_MARK.toInt()
                || ((cp == '\''.code || cp == '’'.code) && word.isNotEmpty())) { word.appendCodePoint(cp); continue }
            endWord()
            when (cp) {
                '.'.code, '!'.code, '?'.code, '\n'.code -> toks = arrayListOf(sentence)
                ','.code, ';'.code, ':'.code -> toks = arrayListOf(comma)
                ' '.code -> {}
                else -> if (!("\"“(['‘".indexOf(cp.toChar()) >= 0 && cp < 0x10000 && toks.size == 1 && toks[0] == sentence)) toks = arrayListOf(null)   // a quote or bracket can open a sentence
            }
        }
        endWord()
        // an unknown word ends the context: nothing before it counts
        val nil = toks.lastIndexOf(null)
        val t = if (nil >= 0) toks.subList(nil + 1, toks.size) else toks
        val before = if (t.size >= 2) t[t.size - 2]!! else -1
        val last = t.lastOrNull() ?: -1
        return Ctx(before, last, if (before >= 0 && last >= 0) triIndex(before, last) else -1)
    }

    // MARK: slips

    /** A word's letters from its taps, read back: every word whose letters each lie near their tap (as many letters as
     *  taps: slips onto a neighbour, not missed or extra keys), with log closeness (a 2D Gaussian per tap, spread in
     *  key widths and heights as the engine's TouchModel) and log P(word | before). Best first by their sum. Words
     *  with more than `maxSlips` letters off their nearest key aren't looked at. */
    class Reading(val word: String, val id: Int, val closeness: Double, val likelihood: Double) { val score: Double get() = closeness + likelihood }

    fun readTaps(xs: FloatArray, ys: FloatArray, keys: KeyRects, before: String, maxSlips: Int = 2, limit: Int = 4,
                 sigma: Float = 0.35f, sigmaY: Float = 0.25f): List<Reading> {
        val n = min(xs.size, ys.size)
        if (isEmpty || n == 0 || n >= 24) return emptyList()
        // per tap: the letters close enough to have been meant (within ~3 spreads), closest first
        val near = ArrayList<List<Pair<Byte, Double>>>()
        for (t in 0 until n) {
            val c = ArrayList<Pair<Byte, Double>>()
            for (k in keys.letters.indices) {
                val kx = keys.rects[4 * k]; val ky = keys.rects[4 * k + 1]; val kw = keys.rects[4 * k + 2]; val kh = keys.rects[4 * k + 3]
                val dx = (xs[t] - (kx + kw / 2)) / (kw * sigma); val dy = (ys[t] - (ky + kh / 2)) / (kh * sigmaY)
                val s = -0.5 * (dx * dx + dy * dy).toDouble()
                if (s > -4.5) c.add(keys.letters[k] to s)
            }
            c.sortByDescending { it.second }
            near.add(c)
        }
        val found = ArrayList<Pair<Int, Double>>(); val prefix = ByteArray(n)
        fun walk(i: Int, closeness: Double, slips: Int) {
            if (i == n) {
                val w = lowerBound(prefix, n)
                if (w < wordCount && compare(w, prefix, n) == 0) found.add(w to closeness)
                return
            }
            for ((j, e) in near[i].withIndex()) {
                val sl = slips + if (j == 0) 0 else 1
                if (sl > maxSlips) continue
                prefix[i] = e.first
                if (lowerBound(prefix, i + 1) < lowerBound(prefix, i + 1, plusFF = true)) walk(i + 1, closeness + e.second, sl)   // some word starts so
            }
        }
        walk(0, 0.0, 0)
        if (found.isEmpty()) return emptyList()
        val p = probabilities(found.map { form(it.first) }, before)
        return found.indices.map { Reading(form(found[it].first), found[it].first, found[it].second, ln(max(p[it], 1e-12))) }
            .sortedByDescending { it.score }.take(limit)
    }

    // MARK: the next letter

    /** The chance of each next letter after `prefix` (the word's letters so far) and `before` (the text before the
     *  word): the share of the words that go on with a…z (26 values), then the chance the word ends here (27th).
     *  Word counts only (the network isn't needed for one letter). null when no word starts so. One walk along the
     *  context's pairs and triples in the prefix's run; the rest comes from running sums of the single-word counts. */
    fun nextLetters(prefix: String, before: String): DoubleArray? {
        if (isEmpty) return null
        val k = bytes(prefix); val r = range(k)
        if (r[0] >= r[1]) return null
        val cum = cumulative ?: return null
        val L = k.size
        // the byte after the prefix in a word of r: -1 when the word is the prefix itself; non-decreasing along r
        fun next(w: Int): Int {
            val s = u32(keyOffs, w); val e = u32(keyOffs, w + 1)
            if (L >= e - s) return -1
            val c = byteAt(blob + s + L)
            return if (c == 9) -1 else c
        }
        fun bin(w: Int): Int { val c = next(w); return if (c < 0) 26 else if (c in 97..122) c - 97 else -1 }
        fun first(from: Int, atLeast: Int): Int {   // the first id in from..<r.upper whose next byte >= atLeast
            var lo = from; var hi = r[1]
            while (lo < hi) { val m = (lo + hi) ushr 1; if (next(m) < atLeast) lo = m + 1 else hi = m }
            return lo
        }
        val runLo = IntArray(27); val runHi = IntArray(27)   // each letter's run of ids
        var lo = r[0]
        if (lo < r[1] && next(lo) < 0) { runLo[26] = lo; runHi[26] = lo + 1; lo += 1 }
        lo = first(lo, 97)
        for (c in 0 until 26) {
            if (lo >= r[1]) continue
            val end = first(lo, 98 + c)
            runLo[c] = lo; runHi[c] = end
            lo = end
        }
        var mass = DoubleArray(27) { (cum[runHi[it]] - cum[runLo[it]]).toDouble() }   // P(w) summed, before the context
        val ctx = context(before)
        val bRow = ctx.last
        if (bRow >= 0 && u32(biTotal, bRow) > 0) {
            val n = u32(biTotal, bRow).toDouble(); val beta = f32(biBeta, bRow)
            val biLo = u32(biStart, bRow); val biHi = u32(biStart, bRow + 1)
            // pairs: p2 = (c - D) / n where (last, w) was kept, beta * p1 elsewhere
            val p2 = DoubleArray(27) { beta * mass[it] }
            var i = lower(biIds, biLo, biHi, r[0])
            while (i < biHi && u16(biIds, i) < r[1]) {
                val w = u16(biIds, i); val c = bin(w)
                if (c >= 0) p2[c] += (count(biCounts, i) - DISCOUNT) / n - beta * p1(w)
                i++
            }
            mass = p2
            val t = ctx.tri
            if (t >= 0) {
                val tn = u32(triTotal, t).toDouble(); val tb = f32(triBeta, t)
                val triLo = u32(triStart, t); val triHi = u32(triStart, t + 1)
                mass = DoubleArray(27) { tb * p2[it] }
                var j = lower(triIds, triLo, triHi, r[0])
                while (j < triHi && u16(triIds, j) < r[1]) {
                    val w = u16(triIds, j); val c = bin(w)
                    if (c >= 0) {
                        val ip = lower(biIds, biLo, biHi, w)
                        val pw = if (ip < biHi && u16(biIds, ip) == w) (count(biCounts, ip) - DISCOUNT) / n else beta * p1(w)
                        mass[c] += (count(triCounts, j) - DISCOUNT) / tn - tb * pw
                    }
                    j++
                }
            }
        }
        var sum = 0.0
        for (m in mass) sum += max(m, 0.0)
        return if (sum > 0) DoubleArray(27) { max(mass[it], 0.0) / sum } else null
    }

    // MARK: Vietnamese: the next Telex key

    /** The commonest Vietnamese words spelled in Telex, sorted by their keys: marks where they sit (aa aw ee oo ow uw
     *  dd), the tone (s f r x j) apart, since people type it at the end or in the middle. "ươ" also as "uow" (one w).
     *  Built by warmUp off the main thread, set on the main thread; null until then. */
    class TelexIndex(val keys: ByteArray, val start: IntArray, val word: IntArray, val tone: ByteArray, val share: FloatArray) {
        val count: Int get() = word.size
    }
    @Volatile var telex: TelexIndex? = null; internal set

    internal fun buildTelex(limit: Int = 25000): TelexIndex {
        val common = (0 until wordCount).sortedByDescending { u32(uni, it).toLong() and 0xFFFFFFFFL }.take(limit)
        class Entry(val keys: ByteArray, val tone: Byte, val word: Int, val share: Float)
        val entries = ArrayList<Entry>()
        for (w in common) for ((k, t, s) in telexSpellings(form(w))) entries.add(Entry(k, t, w, s))
        entries.sortWith { a, c -> compareBytes(a.keys, 0, a.keys.size, c.keys) }
        var size = 0; for (e in entries) size += e.keys.size
        val keys = ByteArray(size); val start = IntArray(entries.size + 1); val word = IntArray(entries.size)
        val tone = ByteArray(entries.size); val share = FloatArray(entries.size)
        var o = 0
        for ((i, e) in entries.withIndex()) {
            System.arraycopy(e.keys, 0, keys, o, e.keys.size); o += e.keys.size
            start[i + 1] = o; word[i] = e.word; tone[i] = e.tone; share[i] = e.share
        }
        return TelexIndex(keys, start, word, tone, share)
    }

    /** Words that follow the context, as P(w | context) - beta * P(w) (Katz: the rest is beta * P(w)), for the
     *  Vietnamese next key: one slot per word id (~240 KB once), filled for the context's pairs and triples and
     *  cleared again when the text before the word changes. */
    private var extra = FloatArray(0); private val extraSet = ArrayList<Int>(); private var extraText: String? = null; private var extraBeta = 1.0
    private fun contextExtra(before: String): Double {
        if (extraText == before) return extraBeta
        if (extra.isEmpty()) extra = FloatArray(wordCount)
        for (w in extraSet) extra[w] = 0f
        extraSet.clear()
        extraText = before; extraBeta = 1.0
        val ctx = context(before)
        val bRow = ctx.last
        if (bRow < 0 || u32(biTotal, bRow) <= 0) return 1.0
        val n = u32(biTotal, bRow).toDouble(); val bb = f32(biBeta, bRow)
        var tb = 1.0
        if (ctx.tri >= 0) tb = f32(triBeta, ctx.tri)
        extraBeta = tb * bb
        for (i in u32(biStart, bRow) until u32(biStart, bRow + 1)) {
            val w = u16(biIds, i)
            extra[w] = (tb * ((count(biCounts, i) - DISCOUNT) / n - bb * p1(w))).toFloat(); extraSet.add(w)
        }
        val t = ctx.tri
        if (t >= 0) {
            val tn = u32(triTotal, t).toDouble()
            for (j in u32(triStart, t) until u32(triStart, t + 1)) {
                val w = u16(triIds, j)
                val p2 = bb * p1(w) + extra[w].toDouble() / tb
                extra[w] += ((count(triCounts, j) - DISCOUNT) / tn - tb * p2).toFloat(); extraSet.add(w)
            }
        }
        return extraBeta
    }

    /** The chance of each next key while a Vietnamese word is typed in Telex (`typed`: its keys so far) after
     *  `before`: 26 keys, then the word ending (27). A pending tone can come next too (`toneNow` of the time while
     *  letters remain). null when no word in the index goes on from these keys. */
    fun nextKeys(typed: String, before: String, toneNow: Double = 0.1): DoubleArray? {
        val tx = telex ?: return null
        if (typed.isEmpty()) return null
        val base = java.io.ByteArrayOutputStream(); var typedTone = 0; var vowel = false
        for (byte in typed.lowercase().toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            if (vowel && (c == 115 || c == 102 || c == 114 || c == 120 || c == 106)) {   // s f r x j
                if (typedTone == c) return null   // typed twice: the engine undoes the tone and stops reading Telex
                typedTone = c; continue
            }
            if (c == 97 || c == 101 || c == 105 || c == 111 || c == 117 || c == 121) vowel = true
            base.write(c)
        }
        val k = base.toByteArray()
        // the run of entries whose keys start with base
        fun lower(upper: Boolean): Int {
            var lo = 0; var hi = tx.count
            while (lo < hi) {
                val m = (lo + hi) ushr 1
                val s = tx.start[m]; val e = tx.start[m + 1]
                val cmp = compareBytes(tx.keys, s, e, k)
                val starts = e - s >= k.size && (k.indices).all { tx.keys[s + it] == k[it] }
                val less = if (upper) (starts || cmp < 0) else cmp < 0
                if (less) lo = m + 1 else hi = m
            }
            return lo
        }
        val a = lower(false); val bEnd = lower(true)
        if (a >= bEnd) return null
        val beta = contextExtra(before)
        val out = DoubleArray(27)
        val L = k.size
        for (i in a until bEnd) {
            val w = tx.word[i]; val t = tx.tone[i].toInt() and 0xFF
            if (typedTone != 0 && t != typedTone) continue
            val p = (beta * p1(w) + extra[w].toDouble()) * tx.share[i].toDouble()
            if (p <= 0) continue
            val s = tx.start[i]; val e = tx.start[i + 1]
            val pending = vowel && typedTone == 0 && t != 0   // a tone key acts only after a vowel
            if (e - s > L) {
                val c = (tx.keys[s + L].toInt() and 0xFF) - 97
                if (c !in 0 until 26) continue
                out[c] += if (pending) p * (1 - toneNow) else p
                if (pending) out[t - 97] += p * toneNow
            } else if (pending) {
                out[t - 97] += p
            } else {
                out[26] += p
            }
        }
        val sum = out.sum()
        return if (sum > 0) DoubleArray(27) { out[it] / sum } else null
    }

    /** Running sums of P(w) over the ids (~240 KB): any run's share in two reads. Built by warmUp off the main
     *  thread (reads only the mapped file), set on the main thread; null until then. */
    @Volatile var cumulative: FloatArray? = null; internal set
    internal fun runningSums(): FloatArray {
        val out = FloatArray(wordCount + 1); var s = 0.0
        for (w in 0 until wordCount) { s += p1(w); out[w + 1] = s.toFloat() }
        return out
    }

    // MARK: suggestions

    /** The best ways to finish `prefix` after `before` (the text before the word), most likely first, as they show
     *  ("I", "don't"). The prefix itself isn't one of them. */
    fun completions(prefix: String, before: String, limit: Int): List<String> {
        if (isEmpty || prefix.isEmpty() || limit <= 0) return emptyList()
        val k = bytes(prefix); val r = range(k)
        if (r[0] >= r[1]) return emptyList()
        val bestS = DoubleArray(limit); val bestW = IntArray(limit); var n = 0
        val nnp = nn?.next(before)
        scan(r[0], r[1], context(before)) { w, p ->
            val s = blend(p, w, nnp)
            if ((n < limit || s > bestS[limit - 1]) && compare(w, k) != 0) {
                var at = 0; while (at < n && !(s > bestS[at])) at++
                val last = min(n, limit - 1)
                for (q in last downTo at + 1) { bestS[q] = bestS[q - 1]; bestW[q] = bestW[q - 1] }
                bestS[at] = s; bestW[at] = w
                if (n < limit) n++
            }
        }
        return (0 until n).map { form(bestW[it]) }
    }

    /** P(word) after `before` for each word, as the bar ranks them (counts and network blended); 0 for a word it
     *  doesn't know. */
    fun probabilities(words: List<String>, before: String): DoubleArray {
        if (isEmpty) return DoubleArray(words.size)
        val ctx = context(before); val nnp = nn?.next(before)
        return DoubleArray(words.size) { i ->
            val w = id(words[i]) ?: return@DoubleArray 0.0
            var r = 0.0
            scan(w, w + 1, ctx) { ww, p -> r = blend(p, ww, nnp) }
            r
        }
    }

    /** The likeliest next words after `before` (which ends with a space): the context's pairs (a triple kept for a
     *  word is always kept as a pair too), the most common words, and the network's favourites. */
    fun nextWords(before: String, limit: Int): List<String> {
        if (isEmpty || limit <= 0) return emptyList()
        val ctx = context(before); val nnp = nn?.next(before)
        val bestS = ArrayList<Double>(); val bestW = ArrayList<Int>()
        fun consider(w: Int, s: Double) {
            if (bestS.size == limit && s <= bestS[limit - 1]) return
            if (w in bestW) return
            var at = 0; while (at < bestS.size && !(s > bestS[at])) at++
            bestS.add(at, s); bestW.add(at, w)
            if (bestS.size > limit) { bestS.removeAt(bestS.size - 1); bestW.removeAt(bestW.size - 1) }
        }
        if (ctx.last >= 0) {
            val b0 = u32(biStart, ctx.last); val b1 = u32(biStart, ctx.last + 1)
            val t0 = if (ctx.tri >= 0) u32(triStart, ctx.tri) else 0; val t1 = if (ctx.tri >= 0) u32(triStart, ctx.tri + 1) else 0
            var j = t0
            for (i in b0 until b1) {
                val w = u16(biIds, i)
                while (j < t1 && u16(triIds, j) < w) j++
                val triple = if (j < t1 && u16(triIds, j) == w) count(triCounts, j) else Double.NaN
                consider(w, blend(p(w, ctx, count(biCounts, i), triple), w, nnp))
            }
        }
        val extraIds = ArrayList<Int>()
        for (i in 0 until 64) extraIds.add(u16(top, i))
        val n = nn
        if (nnp != null && n != null) {   // the network's 16 likeliest words
            val pv = FloatArray(17); val pk = IntArray(17); var c = 0
            for (k in 4 until n.V) {
                if (c < 16 || nnp[k] > pv[15]) {
                    var at = 0; while (at < c && !(nnp[k] > pv[at])) at++   // after equals: a stable sort, as on iOS
                    for (q in c downTo at + 1) { pv[q] = pv[q - 1]; pk[q] = pk[q - 1] }
                    pv[at] = nnp[k]; pk[at] = k; c++
                    if (c > 16) c = 16
                }
            }
            for (q in 0 until c) { val w = wordOfNetworkId[pk[q]]; if (w >= 0) extraIds.add(w) }
        }
        for (w in extraIds) scan(w, w + 1, ctx) { ww, p -> consider(ww, blend(p, ww, nnp)) }
        return bestW.map { form(it) }
    }

    companion object {
        private const val DISCOUNT = 0.75
        private const val EN = "SuggestEN"; private const val EN_NN = "SuggestNN"
        private const val VI = "SuggestVI"; private const val VI_NN = "SuggestVINN"

        private fun magic(d: ByteBuffer): String = String(ByteArray(8) { d.get(it) }, Charsets.US_ASCII)

        /** Unsigned byte order of a[from, to) against k. */
        internal fun compareBytes(a: ByteArray, from: Int, to: Int, k: ByteArray): Int {
            val n = min(to - from, k.size)
            for (i in 0 until n) {
                val x = a[from + i].toInt() and 0xFF; val y = k[i].toInt() and 0xFF
                if (x != y) return x - y
            }
            return (to - from) - k.size
        }

        /** A word's lookup key: lowercase, ’ as ', NFC, UTF-8 (plain ASCII, most English and every Telex key, without
         *  the Unicode work). */
        internal fun bytes(s: String): ByteArray {
            val out = ByteArray(s.length)
            for (i in s.indices) {
                val c = s[i].code
                if (c >= 0x80) return Normalizer.normalize(s.lowercase().replace('’', '\''), Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)
                out[i] = (if (c in 65..90) c + 32 else c).toByte()
            }
            return out
        }

        /** A word's Telex spellings (keys, tone key or 0, share of its count): "người" → nguwowi + f, nguowi + f. */
        fun telexSpellings(word: String): List<Triple<ByteArray, Byte, Float>> {
            val base = java.io.ByteArrayOutputStream(); var tone = 0; var last = -1
            val d = Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD)
            var i = 0
            while (i < d.length) {
                val u = d.codePointAt(i); i += Character.charCount(u)
                when (u) {
                    in 0x61..0x7A -> { base.write(u); last = u }
                    0x111 -> { base.write(100); base.write(100); last = 100 }   // đ
                    0x302 -> if (last >= 0) base.write(last)                     // â ê ô
                    0x306, 0x31B -> { base.write(119); last = 119 }              // ă, ơ ư: w
                    0x301 -> tone = 115
                    0x300 -> tone = 102
                    0x309 -> tone = 114
                    0x303 -> tone = 120
                    0x323 -> tone = 106
                    else -> return emptyList()
                }
            }
            val b = base.toByteArray()
            if (b.isEmpty()) return emptyList()
            val uwow = "uwow".toByteArray()
            for (s in 0..max(b.size - 4, 0)) {
                if (b.size >= s + 4 && (0 until 4).all { b[s + it] == uwow[it] }) {
                    val one = ByteArray(b.size - 1) { if (it <= s) b[it] else b[it + 1] }   // uow
                    return listOf(Triple(b, tone.toByte(), 0.5f), Triple(one, tone.toByte(), 0.5f))
                }
            }
            return listOf(Triple(b, tone.toByte(), 1f))
        }

        // MARK: the keyboard's two models

        private var appContext: Context? = null
        /** Where the files come from: the APK's assets once installed (tests set a folder). */
        @Volatile internal var loader: ((String) -> ByteBuffer?)? = null

        /** Remembers where the files are; maps nothing (opening the keyboard reads no model file, D64). */
        fun install(context: Context) {
            if (appContext != null) return
            val c = context.applicationContext ?: context
            appContext = c
            if (loader == null) loader = { name -> mapAsset(c, name) }
        }

        /** An asset stored uncompressed, mapped in place: mapping reads nothing; null when it isn't there. */
        fun mapAsset(c: Context, name: String): ByteBuffer? = try {
            c.assets.openFd(name).use { fd ->
                FileInputStream(fd.fileDescriptor).use { it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
            }
        } catch (_: Exception) { null }

        private fun load(name: String): ByteBuffer? = loader?.invoke(name)

        /** English: SuggestEN.bin and its network SuggestNN.bin (mapped on first use, after warmUp). */
        val shared: SuggestLM by lazy { SuggestLM(load("$EN.bin"), load("$EN_NN.bin"), 0.5) }
        /** The same for Vietnamese (syllables; SuggestVI.bin and its network SuggestVINN.bin). */
        val vietnamese: SuggestLM by lazy { SuggestLM(load("$VI.bin"), load("$VI_NN.bin"), 0.5) }   // 0.25-0.75 all within noise

        // MARK: opening the keyboard

        /** Whether a language's files (counts and network) are in memory, so using them can't stall a key. The keyboard
         *  doesn't touch them until then: reading ~70 MB while it opened made the iOS keyboard slow to come up (Tony,
         *  builds 57-59). Main thread only. */
        var readyEN = false; var readyVI = false
        /** The next-word table (NextWords.tsv) is in memory too: the strip's last fallback. */
        var readyTable = false
        private var tableWaiting: List<() -> Unit> = emptyList()   // told again once the table is ready
        private var warming = false
        private var generation = 0          // a pass started before the keyboard last went away counts for nothing
        private val waiting = ArrayList<() -> Unit>()   // told each time a language becomes ready
        private val main by lazy { Handler(Looper.getMainLooper()) }
        @Volatile private var pagesSeen = 0   // keeps the loads below

        /** Pages the files in on a background thread (the keyboard's language first), then marks each language ready on
         *  the main thread and calls `done` (also when it joins a pass already under way). Cheap when they're still in
         *  memory from the last time. Main thread only. */
        fun warmUp(vietnameseFirst: Boolean, done: () -> Unit) {
            if (readyEN && readyVI && readyTable) return
            waiting.add(done)
            if (warming) return
            warming = true
            val pass = generation
            val groups = listOf(false to listOf(EN, EN_NN), true to listOf(VI, VI_NN))
            val order = if (vietnameseFirst) groups.reversed() else groups
            Thread({
                for ((n, g) in order.withIndex()) {
                    val (vi, names) = g
                    var sum = 0
                    for (name in names) sum += touchPages("$name.bin")
                    val lm = if (vi) vietnamese else shared
                    val sums = if (!lm.isEmpty && lm.cumulative == null) lm.runningSums() else null   // reads only the mapped file
                    val tx = if (vi && !lm.isEmpty && lm.telex == null) lm.buildTelex() else null
                    main.post {
                        pagesSeen += sum
                        if (sums != null && lm.cumulative == null) lm.cumulative = sums
                        if (tx != null && lm.telex == null) lm.telex = tx
                        if (pass != generation) return@post
                        if (vi) readyVI = true else readyEN = true
                        val callers = ArrayList(waiting)
                        if (n == order.size - 1) { warming = false; waiting.clear(); tableWaiting = callers }
                        callers.forEach { it() }
                    }
                }
                NextWords.shared   // mapped here, not on the keyboard's thread at its first use
                val tableSum = touchPages("NextWords.tsv")   // after the models: they don't wait for it
                main.post {   // posted after the last language's: its callers are known, and told again (the strip may use the table)
                    pagesSeen += tableSum
                    if (pass != generation) return@post   // first: a newer pass's callers are not this one's to take
                    val callers = tableWaiting; tableWaiting = emptyList()
                    readyTable = true
                    callers.forEach { it() }
                }
            }, "vikey-suggest-warm").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
        }

        /** One load per memory page (4 KB) of a model file, through a mapping of its own: the pages come into the OS's file
         *  cache, which the keyboard's own mappings share. */
        private fun touchPages(name: String): Int {
            val d = load(name) ?: return 0
            var sum = 0; var i = 0
            while (i < d.capacity()) { sum += d.get(i).toInt(); i += 4096 }   // every page: Android's are 4 KB (16 KB on some)
            if (d.capacity() > 0) sum += d.get(d.capacity() - 1).toInt()      // and the last: the file needn't start on a page
            return sum
        }

        /** The keyboard went away: Android may drop the pages before it's back, so the next opening pages them in
         *  again (a pass still under way no longer counts). */
        fun coolDown() {
            readyEN = false; readyVI = false; readyTable = false; generation++; warming = false; waiting.clear()
            tableWaiting = emptyList()   // a pass cut short before its table post: its callers (and their keyboard) go too
        }

        /** Tests: use the files at once. */
        fun warmUpNow() {
            readyEN = true; readyVI = true; readyTable = true
            for (lm in listOf(shared, vietnamese)) if (!lm.isEmpty && lm.cumulative == null) lm.cumulative = lm.runningSums()
            if (!vietnamese.isEmpty && vietnamese.telex == null) vietnamese.telex = vietnamese.buildTelex()
        }
    }
}
