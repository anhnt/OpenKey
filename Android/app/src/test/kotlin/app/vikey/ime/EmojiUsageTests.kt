package app.vikey.ime

import org.junit.Assert.assertEquals
import org.junit.Test

/** Frequently Used (D68): Apple's rule, checked against Apple's own code (port of iOS/Tests/EmojiUsageTests.swift). The
 *  expected lists are what Apple's EmojiFoundation (iOS 26.5 simulator) gave for the same picks; Tools/emoji/apple_frequent.py
 *  prints them again. Apple spells ☕ and ⚽ with U+FE0F; that is left out here. */
class EmojiUsageTests {
    private class MapStore : UsageStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
    }
    private val d = MapStore()

    companion object {
        val pool = "😂 ❤️ 😍 🥰 😭 👍 🙏 😊 🔥 😘 🤣 🥺 😅 🎉 💕 😁 🙂 😉 🤔 👏 😎 💪 ✨ 😢 🙌 💯 😆 🤗 😴 👌 💖 🐎 🍜 ☕ 🌸 🎂 😡 🤦 🙄 😳 🐶 🍕 🎁 💔 😤 🤩 😇 🥲 🫶 👀 💀 🌚 🤡 💩 🌈 ⚽ 🚗 📷 🎶 🍀".split(" ")
    }

    /** Picks from pool[range], the same as the script that fed Apple's code. Skewed: the min of two draws, so the first
     *  emoji of the range come up most, as favorites do. */
    private fun picks(seed: Long, n: Int, range: IntRange, skewed: Boolean = true): List<String> {
        var x = seed
        val count = range.last - range.first + 1
        fun next(): Int { x = x * 6364136223846793005L + 1442695040888963407L; return ((x ushr 33) % count).toInt() }
        return (0 until n).map {
            var i = next()
            if (skewed) i = minOf(i, next())
            pool[range.first + i]
        }
    }

    private fun list(seq: List<String>, n: Int): String {
        for (e in seq) EmojiUsage.record(e, d)
        return EmojiUsage.frequent(d, n).joinToString(" ")
    }

    @Test fun sameListAsApple() = assertEquals(
        "🙏 🤣 😘 😍 😭 😉 🥰 🤔 🥺 👍 🎉 🤗 😊 💪 ✨ 👏 😎 🙂 😅 😂 😆 🎂 😁 🔥 😢 💯 😴 ❤️ 💕 ☕",
        list(picks(1L, 900, 0 until 40), 30))

    @Test fun sameListAsAppleWithManyEmoji() = assertEquals(
        "👏 😆 🔥 🌈 💪 🎁 😅 ❤️ 🫶 🙏 🤔 🙂 💀 😇 🚗 💩 😳 😭 🤗 😂 💯 😴 🌚 ⚽ 😁 😤 🥺 ☕ ✨ 💕",
        list(picks(2L, 900, 0 until 60, skewed = false), 30))

    @Test fun sameListAsAppleWhenFavoritesChange() = assertEquals(
        "🍜 💖 ☕ 😡 🐶 😳 🌸 🎁 🫶 🎂 💔 😇 🐎 🥲 🤩 🍕 🌈 🙄 🤡 ⚽ 👀 🤦 🌚 😤 💀 📷 🚗 🍀 😍 🎉 🤣 🥺 🥰",
        list(picks(3L, 400, 0 until 30) + picks(4L, 300, 30 until 60), 33))

    @Test fun sameListAsAppleAfterThousandsOfPicks() = assertEquals(
        "😢 💪 ✨ 🌸 ☕ 🫶 🍜 😎 💯 🤩 👌 🤦 💖 😆 💔 🙌 🌚 😡 🐶 😇 🎁 🐎 🤗 😳 😴 🎂 🙄 🌈 🥲 🍕 👀 🤡 💀 🎶 😤 ⚽ 💩 📷 🚗 ❤️ 🥰 🔥 😭 😂 🙂 😍 👍 😊 💕",
        list(picks(5L, 1200, 0 until 30) + picks(6L, 1300, 20 until 60), 49))

    /** Old picks fade slower than before: 30 x 💖, 60 x 😂, then 4 x 🐎 keeps 💖 above 🐎 (the old scores put 🐎 first). */
    @Test fun aFavoriteStaysUp() {
        val seq = List(30) { "💖" } + List(60) { "😂" } + List(4) { "🐎" }
        assertEquals("😂 💖 🐎", list(seq, 3))
    }

    @Test fun emptyFillsWithStarters() {
        assertEquals(EmojiUsage.starter, EmojiUsage.frequent(d, 30))
        EmojiUsage.record("💖", d)
        assertEquals(listOf("💖", "😂", "❤️"), EmojiUsage.frequent(d, 3))
    }

    /** Picks saved with Android's old fading scores carry over in the same order, once. */
    @Test fun oldScoresCarryOver() {
        d.put(EmojiUsage.LEGACY_KEY, "💖\t9.4\n😂\t3.1\n🐎\t0.6")
        EmojiUsage.migrate(d)
        assertEquals(listOf("💖", "😂", "🐎"), EmojiUsage.frequent(d, 3))
        EmojiUsage.record("🍜", d)
        EmojiUsage.migrate(d)   // already moved: nothing happens
        assertEquals(listOf("💖", "😂", "🍜", "🐎"), EmojiUsage.frequent(d, 4))
    }

    /** What's saved reads back the same: picks, numbers and order survive a keyboard restart. */
    @Test fun savedStateReadsBack() {
        for (e in picks(7L, 1200, 0 until 60)) EmojiUsage.record(e, d)
        val saved = d.m[EmojiUsage.KEY]!!
        assertEquals(saved, EmojiUsage.State.decode(saved)!!.encode())
    }
}
