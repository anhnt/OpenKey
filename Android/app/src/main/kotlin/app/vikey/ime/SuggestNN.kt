package app.vikey.ime

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * The next-word network (Tools/suggest/pack_nn.py, trained by vikey-data lm_en/train_nn.py): an LSTM over the words
 * before the cursor. SuggestLM blends its guess with the word counts, which see only two words back. The weights are
 * float32 in a memory-mapped file that the native code (suggest_nn.cpp) reads in place (clean pages, not the keyboard's
 * memory). The state is kept between calls, so a new word costs one LSTM step and one pass over the output layer.
 * Port of iOS/Keyboard/SuggestNN.swift; where the native library isn't there (JVM unit tests) the same loops run in
 * Kotlin, in the same order, so both give the same float32 numbers.
 */
class SuggestNN(data: ByteBuffer?, private val words: SuggestLM) {
    private val b: ByteBuffer?
    private val f: FloatBuffer?   // the same bytes as floats (every float section is 4-byte aligned)
    var V = 0; private set
    var E = 0; private set
    var H = 0; private set
    private var nWords = 0
    private var nnOf = 0; private var emb = 0; private var wih = 0; private var whh = 0; private var bias = 0
    private var projW = 0; private var projB = 0; private var outB = 0

    init {
        val d = data?.duplicate()?.order(ByteOrder.LITTLE_ENDIAN)
        var ok = d != null && d.capacity() > 24 && String(ByteArray(8) { d.get(it) }, Charsets.US_ASCII) == "VKNN0001"
        if (ok) {
            val h = { i: Int -> d!!.getInt(8 + 4 * i) }
            val v = h(0); val e = h(1); val hid = h(2); val n = h(3)
            // a damaged header must not overflow into a layout that looks right: each size is at most 2^20 (the shipped
            // networks: 20004 words, 192 and 768 wide), so the offsets below stay far inside a Long
            val lim = 1 shl 20
            if (v > lim || e > lim || hid > lim || n > lim) ok = false
            var o = if (ok) 8L + 16 else -1L
            val nnOf = o; o = (o + 2L * n + 3) and 3L.inv()
            val emb = o; o += 4L * v * e
            val wih = o; o += 4L * 4 * hid * e
            val whh = o; o += 4L * 4 * hid * hid
            val bias = o; o += 4L * 4 * hid
            val projW = o; o += 4L * e * hid
            val projB = o; o += 4L * e
            val outB = o; o += 4L * v
            if (!ok || v <= 4 || e <= 0 || hid <= 0 || n <= 0 || o != d!!.capacity().toLong()) ok = false   // not the layout this code reads
            else {
                V = v; E = e; H = hid; nWords = n
                this.nnOf = nnOf.toInt(); this.emb = emb.toInt(); this.wih = wih.toInt(); this.whh = whh.toInt(); this.bias = bias.toInt()
                this.projW = projW.toInt(); this.projB = projB.toInt(); this.outB = outB.toInt()
            }
        }
        b = if (ok) d else null
        f = if (ok) { d!!.position(0); d.asFloatBuffer() } else null
    }

    val isEmpty: Boolean get() = V == 0

    /** The network's id for a SuggestLM word id (0: not one of its words). */
    fun networkId(word: Int): Int = if (word < nWords) b!!.getShort(nnOf + 2 * word).toInt() and 0xFFFF else 0

    // MARK: running it

    // the state, and the text it has read
    private val hs = FloatArray(H); private val cs = FloatArray(H)
    private val gates = FloatArray(4 * H); private val z = FloatArray(E)
    private val probs = FloatArray(V)
    private var fedText: String? = null
    private var lastToken = 1
    private var probsReady = false

    /** One LSTM step: the state reads token t. */
    private fun step(t: Int) {
        if (native) SuggestNNNative.step(b!!, emb, wih, whh, bias, E, H, t, hs, cs)
        else Kernel.step(f!!, emb / 4, wih / 4, whh / 4, bias / 4, E, H, t, hs, cs, gates)
        lastToken = t
    }

    /** The tokens of `text` as the network was trained on them (vikey-data lm_en/dump_tokens.py): words, 1 after
     *  . ! ? or a new line, 2 after , ; :, 3 for anything else that breaks a run of words; repeats of 1 and 3 merged,
     *  a quote or bracket opening a sentence skipped. `last` is the token before the text. Letters by code point (a
     *  combining mark stays with its letter, as in a Swift Character). */
    private fun tokens(text: String, after: Int): IntArray {
        val out = ArrayList<Int>(); var prev = after; val word = StringBuilder()
        fun emit(t: Int) { if ((t == 1 || t == 3) && prev == t) return; out.add(t); prev = t }
        fun endWord() {
            if (word.isEmpty()) return
            emit(words.id(word.toString())?.let { networkId(it) } ?: 0); word.setLength(0)
        }
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i); i += Character.charCount(cp)
            if (Character.isLetter(cp) || (word.isNotEmpty() && (Character.getType(cp) == Character.NON_SPACING_MARK.toInt() || cp == '\''.code || cp == '’'.code))) {
                word.appendCodePoint(cp); continue
            }
            endWord()
            when (cp) {
                '.'.code, '!'.code, '?'.code, '\n'.code -> emit(1)
                ','.code, ';'.code, ':'.code -> emit(2)
                ' '.code -> {}
                else -> if (!(cp < 0x10000 && "\"'()[]-–—*".indexOf(cp.toChar()) >= 0 && prev == 1)) emit(3)
            }
        }
        endWord()
        return out.toIntArray()
    }

    /** The probability of each of the network's words coming next after `before` (its words: networkId), or null
     *  without the network. Text that goes on from the last call's costs one step per new token. The array is the
     *  network's own: read it before the next call. */
    fun next(before: String): FloatArray? {
        if (isEmpty) return null
        val fed = fedText
        if (fed != null && fed == before && probsReady) return probs
        if (fed != null && fed.isNotEmpty() && before.startsWith(fed) && fed.last() == ' ') {
            for (t in tokens(before.substring(fed.length), lastToken)) step(t)
        } else {
            hs.fill(0f); cs.fill(0f)
            val cut = before.length > 300
            val tail = if (cut) before.substring(before.length - 300) else before
            var toks = tokens(tail, if (cut) 3 else 1)
            if (cut && toks.isNotEmpty()) toks = toks.copyOfRange(1, toks.size)   // the cut's first word may be partial
            lastToken = 1
            step(1)
            for (t in toks.copyOfRange(maxOf(0, toks.size - WINDOW), toks.size)) step(t)
        }
        fedText = before
        // z = proj(h); p = softmax(emb · z + outB)
        if (native) SuggestNNNative.output(b!!, projW, projB, emb, outB, E, H, V, hs, z, probs)
        else Kernel.output(f!!, projW / 4, projB / 4, emb / 4, outB / 4, E, H, V, hs, z, probs)
        probsReady = true
        return probs
    }

    /** The same file read by the other path (tests: the native code against the Kotlin loops). */
    internal fun nextUsingKotlin(before: String): FloatArray? {
        val was = forceKotlin; forceKotlin = true
        fedText = null; probsReady = false
        try { return next(before)?.copyOf() } finally { forceKotlin = was; fedText = null; probsReady = false }
    }
    private var forceKotlin = false
    private val native: Boolean get() = nativeLoaded && !forceKotlin && b?.isDirect == true   // the native loops read a direct (mapped) buffer

    /** The loops, as suggest_nn.cpp runs them: dot products in 8 running sums combined pairwise, then the bias;
     *  exp and tanh in double, rounded to float. */
    internal object Kernel {
        private fun dot(w: FloatBuffer, row: Int, x: FloatArray, xOff: Int, n: Int): Float {
            var a0 = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f; var a4 = 0f; var a5 = 0f; var a6 = 0f; var a7 = 0f
            var c = 0
            while (c + 8 <= n) {
                a0 += w.get(row + c) * x[xOff + c]; a1 += w.get(row + c + 1) * x[xOff + c + 1]
                a2 += w.get(row + c + 2) * x[xOff + c + 2]; a3 += w.get(row + c + 3) * x[xOff + c + 3]
                a4 += w.get(row + c + 4) * x[xOff + c + 4]; a5 += w.get(row + c + 5) * x[xOff + c + 5]
                a6 += w.get(row + c + 6) * x[xOff + c + 6]; a7 += w.get(row + c + 7) * x[xOff + c + 7]
                c += 8
            }
            var s = ((a0 + a1) + (a2 + a3)) + ((a4 + a5) + (a6 + a7))
            while (c < n) { s += w.get(row + c) * x[xOff + c]; c++ }
            return s
        }
        private fun sigmoid(x: Float): Float = 1f / (1f + Math.exp(-x.toDouble()).toFloat())
        private fun tanh(x: Float): Float = Math.tanh(x.toDouble()).toFloat()

        fun step(f: FloatBuffer, emb: Int, wih: Int, whh: Int, bias: Int, E: Int, H: Int, t: Int, hs: FloatArray, cs: FloatArray, gates: FloatArray) {
            val x = FloatArray(E); for (c in 0 until E) x[c] = f.get(emb + t * E + c)
            val G = 4 * H
            for (r in 0 until G) gates[r] = (dot(f, wih + r * E, x, 0, E) + f.get(bias + r)) + dot(f, whh + r * H, hs, 0, H)
            for (j in 0 until H) {
                val i = sigmoid(gates[j]); val fg = sigmoid(gates[H + j])
                val c = tanh(gates[2 * H + j]); val o = sigmoid(gates[3 * H + j])
                cs[j] = fg * cs[j] + i * c
                hs[j] = o * tanh(cs[j])
            }
        }

        fun output(f: FloatBuffer, projW: Int, projB: Int, emb: Int, outB: Int, E: Int, H: Int, V: Int, hs: FloatArray, z: FloatArray, probs: FloatArray) {
            for (r in 0 until E) z[r] = dot(f, projW + r * H, hs, 0, H) + f.get(projB + r)
            for (r in 0 until V) probs[r] = dot(f, emb + r * E, z, 0, E) + f.get(outB + r)
            var mx = Float.NEGATIVE_INFINITY
            for (k in 0 until V) if (probs[k] > mx) mx = probs[k]
            for (k in 0 until V) probs[k] = Math.exp((probs[k] - mx).toDouble()).toFloat()
            var sum = 0f
            for (k in 0 until V) sum += probs[k]
            val inv = 1f / sum
            for (k in 0 until V) probs[k] *= inv
        }
    }

    companion object {
        private const val WINDOW = 32   // tokens read when starting over
        /** libvikey.so (suggest_nn.cpp) on the device; absent in JVM unit tests, where Kernel runs instead. */
        val nativeLoaded: Boolean = try { System.loadLibrary("vikey"); true } catch (_: Throwable) { false }
    }
}

/** JNI face of suggest_nn.cpp: the loops over the mapped weights (byte offsets into `buf`, a direct buffer). */
internal object SuggestNNNative {
    @JvmStatic external fun step(buf: ByteBuffer, emb: Int, wih: Int, whh: Int, bias: Int, E: Int, H: Int, t: Int, hs: FloatArray, cs: FloatArray)
    @JvmStatic external fun output(buf: ByteBuffer, projW: Int, projB: Int, emb: Int, outB: Int, E: Int, H: Int, V: Int, hs: FloatArray, z: FloatArray, probs: FloatArray)
}
