package app.vikey.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** The suggestion models (SuggestLM, SuggestNN, NextWords) on the iOS keyboard's own files: the same expectations as
 *  iOS/Tests/SuggestLMTests.swift (and AIAssistFlowTests' table test). JVM: the network runs its Kotlin loops. */
class SuggestLMTests {
    companion object {
        private val dir = File("../../iOS/Keyboard")
        fun map(name: String): ByteBuffer? {
            val f = File(dir, name)
            if (!f.exists()) return null
            RandomAccessFile(f, "r").use { return it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        }
        @BeforeClass @JvmStatic fun setUp() { SuggestLM.loader = ::map; SuggestLM.warmUpNow() }   // as once the keyboard is up
    }
    private val lm get() = SuggestLM.shared

    @Test fun loads() {   // a file this code can't read would silently leave the old suggestions
        assertTrue(lm.wordCount > 50_000)
        assertNotNull(lm.nn)
        assertTrue(SuggestLM.vietnamese.wordCount > 50_000)
        assertNotNull(SuggestLM.vietnamese.nn)
        assertFalse(NextWords.shared.isEmpty)
    }

    private fun top(nn: SuggestNN, before: String): String? {
        val p = nn.next(before) ?: return null
        var k = 4
        for (i in 4 until nn.V) if (p[i] > p[k]) k = i
        return (0 until lm.wordCount).firstOrNull { nn.networkId(it) == k }?.let { lm.form(it) }
    }

    @Test fun networkReadsOnAndStartsOver() {
        val nn = lm.nn!!
        assertEquals("you", top(nn, "Thank "))
        assertEquals("much", top(nn, "Thank you so "))   // read on from "Thank "
        assertEquals("much", top(nn, "Thank you so "))   // the same text: the same answer
        assertEquals(top(nn, "I am going to the "), top(nn, "I am going to the "))
        val p = nn.next("See you ")!!
        var sum = 0f
        for (k in 0 until nn.V) sum += p[k]
        assertEquals(1f, sum, 0.001f)
    }

    /** Reading on from earlier text gives what starting over on the whole text gives. */
    @Test fun networkReadingOnMatchesStartingOver() {
        val nn = lm.nn!!
        nn.next("Thank ")
        val on = nn.next("Thank you so ")!!.copyOf()
        val fresh = nn.nextUsingKotlin("Thank you so ")!!
        for (k in on.indices) assertEquals(fresh[k], on[k], 1e-6f)
    }

    @Test fun completionsFollowTheContext() {
        assertEquals(listOf("people"), lm.completions("peop", "For a lot of ", 1))
        assertEquals(listOf("on"), lm.completions("o", "it depends ", 1))
        assertEquals(listOf("of"), lm.completions("o", "I'm tired ", 1))
    }

    @Test fun displayForms() {
        assertEquals(listOf("YouTube"), lm.completions("youtu", "on ", 1))
        assertTrue(lm.completions("don", "I ", 3).contains("don't"))
    }

    @Test fun nextWords() {
        val next = lm.nextWords("I ", 3).map { it.lowercase() }
        assertTrue("$next", next.contains("have") || next.contains("don't"))
        assertEquals(listOf("you"), lm.nextWords("thank ", 1))
    }

    @Test fun aWordOnItsWayIsNotATypo() {
        assertTrue(lm.prefersFinishing("resi", "res", "I want to "))
        assertTrue(lm.prefersFinishing("helpi", "help", "I'm happy "))
        assertFalse(lm.prefersFinishing("teh", "the", "I saw "))
    }

    @Test fun resiFinishesTheWord() {   // the strip's ways to finish "resi" (Tony's screenshot showed "Res", "Reis")
        val c = lm.completions("resi", "", 3)
        assertEquals("$c", 3, c.size)
        assertTrue("$c", c.all { it.lowercase().startsWith("resi") })
    }

    // autocorrect reads slips onto neighbouring keys with the sentence (D63): the iOS keyboard's letter keys at 402 pt
    private fun keys(): KeyRects {
        val side = 6.67f; val gap = 6f; val key = (402f - 2 * side - 9 * gap) / 10; val top = 11f + 44f - 3f; val pitch = 54f; val h = 43f
        val letters = ArrayList<Byte>(); val rects = ArrayList<Float>()
        fun row(s: String, x0: Float, r: Int) { for ((i, c) in s.withIndex()) { letters.add(c.code.toByte()); rects.addAll(listOf(x0 + i * (key + gap), top + r * pitch, key, h)) } }
        row("qwertyuiop", side, 0); row("asdfghjkl", side + (key + gap) / 2, 1); row("zxcvbnm", side + (key + gap) * 1.5f, 2)
        return KeyRects(letters.toByteArray(), rects.toFloatArray())
    }

    /** The keyboard's slip fix (KeyboardViewController.slipFix, D26's limits left to the keyboard): the best reading of
     *  the taps when it beats the typed letters by the margin and isn't a word on its way. */
    private fun slipFix(taps: List<Triple<Char, Char?, Float>>, before: String): String? {
        val k = keys()
        fun center(c: Char): Pair<Float, Float> { val i = k.letters.indexOf(c.code.toByte()); return (k.rects[4 * i] + k.rects[4 * i + 2] / 2) to (k.rects[4 * i + 1] + k.rects[4 * i + 3] / 2) }
        val xs = FloatArray(taps.size); val ys = FloatArray(taps.size)
        for ((i, t) in taps.withIndex()) {   // the key typed is `first`; the tap sits `third` of the way toward `second`
            var (x, y) = center(t.first)
            t.second?.let { o -> val (ox, oy) = center(o); x += (ox - x) * t.third; y += (oy - y) * t.third }
            xs[i] = x; ys[i] = y
        }
        val typed = taps.map { it.first }.joinToString("")
        val reads = lm.readTaps(xs, ys, k, before)
        val best = reads.firstOrNull() ?: return null
        if (best.word.lowercase() == typed) return null
        val typedIsWord = lm.id(typed) != null
        val typedScore = reads.firstOrNull { it.word.lowercase() == typed }?.score
            ?: if (typedIsWord) Math.log(maxOf(lm.probabilities(listOf(typed), before)[0], 1e-12)) else -40.0
        if (best.score - typedScore <= if (typedIsWord) 4.0 else 3.0) return null
        return if (lm.prefersFinishing(typed, best.word, before)) null else best.word
    }

    @Test fun twoKeySlipIsFixed() {   // "rhonk", the r and o tapped near t and i: think
        assertEquals("think", slipFix(listOf(Triple('r', 't', 0.35f), Triple('h', null, 0f), Triple('o', 'i', 0.35f), Triple('n', null, 0f), Triple('k', null, 0f)), "I "))
    }

    @Test fun nextLetters() {
        val letters = "abcdefghijklmnopqrstuvwxyz·"
        fun top(prefix: String, before: String): Char {
            val d = lm.nextLetters(prefix, before)!!
            assertEquals(27, d.size); assertEquals(1.0, d.sum(), 1e-6)
            return letters[d.indices.maxByOrNull { d[it] }!!]
        }
        assertEquals('u', top("yo", "Thank "))
        assertEquals('u', top("q", "I have a "))
        assertEquals('e', top("th", "I said that in "))   // the
        assertEquals('i', top("th", "I want to "))        // think
        val start = lm.nextLetters("", "I want to ")!!
        assertTrue(start[1] > start[23])   // b (be, buy) over x
        val t0 = System.nanoTime()
        repeat(20) { lm.nextLetters("", "in the ") }
        println("nextLetters at a word start after \"in the \": ${(System.nanoTime() - t0) / 20 / 1000} us")
    }

    @Test fun telexSpellings() {
        fun spell(w: String) = SuggestLM.telexSpellings(w).map { String(it.first, Charsets.UTF_8) + if (it.second.toInt() == 0) "" else "+" + it.second.toInt().toChar() }
        assertEquals(listOf("nguwowi+f", "nguowi+f"), spell("người"))
        assertEquals(listOf("dduwowng+f", "dduowng+f"), spell("đường"))
        assertEquals(listOf("awn"), spell("ăn"))
        assertEquals(listOf("aay+s"), spell("ấy"))
        assertEquals(listOf("vieet+j"), spell("Việt"))
        assertEquals(listOf("ok"), spell("ok"))
        assertEquals(emptyList<String>(), spell("e-mail"))
    }

    // the next Telex key follows the sentence (D66)
    @Test fun nextKeysFollowTheSentence() {
        val vi = SuggestLM.vietnamese
        val keys = "abcdefghijklmnopqrstuvwxyz·"
        fun top(typed: String, before: String): Char {
            val d = vi.nextKeys(typed, before)!!
            assertEquals(1.0, d.sum(), 1e-6)
            return keys[d.indices.maxByOrNull { d[it] }!!]
        }
        assertEquals('y', top("na", "hôm "))      // hôm nay
        assertEquals('w', top("o", "cảm "))       // cảm ơn
        assertEquals('n', top("dduwow", "con "))  // con đường
        assertEquals('·', top("nhieeu", "bao "))  // bao nhiêu: it ends here
        val d = vi.nextKeys("nhieeu", "rất ")!!   // rất nhiều: the tone comes next
        assertTrue(d[5] > d[26])
        assertNull(vi.nextKeys("qzx", ""))
        assertNull(vi.nextKeys("bass", ""))   // s twice: no tone, no Telex any more
        val ng = vi.nextKeys("ng", "những ")!!   // no vowel yet: no tone can come next
        for (t in "sfrxj") assertEquals("$t", 0.0, ng[t.code - 97], 0.0)
        var worst = 0.0; var total = 0.0; var n = 0
        var before = ""
        for (word in listOf("hoom", "nay", "tooi", "ddi", "hocj", "vaf", "nguwowif", "ta", "noi", "ddeen", "nhieeuf", "chuyeenj")) {
            for (i in 1 until word.length) {
                val t0 = System.nanoTime()
                vi.nextKeys(word.substring(0, i), before)
                val t = (System.nanoTime() - t0) / 1000.0; worst = maxOf(worst, t); total += t; n++
            }
            before += "$word "
        }
        println("nextKeys: mean %.0f us, worst %.0f us".format(total / n, worst))
    }

    // the next-word table (AIAssistFlowTests.testTableVietnameseAndEnglish)
    @Test fun table() {
        assertEquals("bạn", NextWords.shared.predict("cảm ơn ").firstOrNull())
        assertTrue(NextWords.shared.predict("thank you ").contains("for"))
        assertTrue("only after a space", NextWords.shared.predict("cảm ơn").isEmpty())
        assertEquals(listOf("cảm", "ơn"), NextWords.lastWords("Rất cảm ơn "))
        assertEquals(listOf("ok"), NextWords.lastWords("Done. Ok "))
    }

    // the Vietnamese model's next words and its ranking of the engine's completions
    @Test fun vietnameseNextWords() {
        val vi = SuggestLM.vietnamese
        val next = vi.nextWords("cảm ơn ", 3)
        assertTrue("$next", next.isNotEmpty())
        val p = vi.probabilities(listOf("nay", "này"), "hôm ")
        assertTrue("${p.toList()}", p[0] > p[1])
    }

    @Test fun timing() {
        val nn = lm.nn!!
        val t0 = System.nanoTime(); nn.nextUsingKotlin("I am going to the store and then "); val t1 = System.nanoTime()
        lm.nextWords("Thank you so much for ", 3)   // warm the JIT
        val t2 = System.nanoTime(); lm.nextWords("I really want to go to the ", 3); val t3 = System.nanoTime()
        lm.completions("pe", "I met some ", 3)
        val t4 = System.nanoTime(); lm.completions("th", "I think that ", 3); val t5 = System.nanoTime()
        println("JVM: network from scratch (Kotlin loops, ~9 tokens) %.1f ms; nextWords %.1f ms; completions %.1f ms"
            .format((t1 - t0) / 1e6, (t3 - t2) / 1e6, (t5 - t4) / 1e6))
    }

    /** An apostrophe between letters is part of the word: "don't" is not the table's "t" row. */
    @Test fun nextWordsKeepContractionsWhole() {
        assertEquals(listOf("i", "don't"), NextWords.lastWords("I don't "))
        assertEquals(listOf("thank", "you"), NextWords.lastWords("thank you "))
    }
}
