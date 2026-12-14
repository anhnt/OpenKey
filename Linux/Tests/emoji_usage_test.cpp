// Frequently Used on Linux (Linux/settings/EmojiUsage.h) gives the same lists as Apple's code for the same picks:
// the expected lists are iOS/Tests/EmojiUsageTests.swift's (from Apple's EmojiFoundation, D68). No GTK needed.
#include "../settings/EmojiUsage.h"
#include <cstdio>
#include <cstdint>
using namespace vikey::emoji;

static std::vector<std::string> pool() {
    std::string s = "😂 ❤️ 😍 🥰 😭 👍 🙏 😊 🔥 😘 🤣 🥺 😅 🎉 💕 😁 🙂 😉 🤔 👏 😎 💪 ✨ 😢 🙌 💯 😆 🤗 😴 👌 💖 🐎 🍜 ☕ 🌸 🎂 😡 🤦 🙄 😳 🐶 🍕 🎁 💔 😤 🤩 😇 🥲 🫶 👀 💀 🌚 🤡 💩 🌈 ⚽ 🚗 📷 🎶 🍀";
    std::vector<std::string> v; size_t a = 0;
    while (a < s.size()) { size_t b = s.find(' ', a); if (b == std::string::npos) b = s.size(); v.push_back(s.substr(a, b - a)); a = b + 1; }
    return v;
}
/// The same picks as the test that fed Apple's code: skewed = the min of two draws (favorites come up most).
static std::vector<std::string> picks(uint64_t seed, int n, int lo, int hi, bool skewed = true) {
    static const std::vector<std::string> P = pool();
    uint64_t x = seed; int count = hi - lo;
    auto next = [&]() { x = x * 6364136223846793005ULL + 1442695040888963407ULL; return (int)((x >> 33) % (uint64_t)count); };
    std::vector<std::string> out;
    for (int k = 0; k < n; k++) { int i = next(); if (skewed) i = std::min(i, next()); out.push_back(P[lo + i]); }
    return out;
}
static std::string join(const std::vector<std::string>& v) { std::string s; for (size_t i = 0; i < v.size(); i++) { if (i) s += ' '; s += v[i]; } return s; }
static int fails = 0, total = 0;
static void expect(const char* name, const std::string& got, const std::string& want) {
    total++; bool ok = got == want; if (!ok) fails++;
    printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) printf("  got  %s\n  want %s\n", got.c_str(), want.c_str());
}
static std::string listAfter(const std::vector<std::string>& seq, size_t n) {
    Usage u; for (auto& e : seq) u.pick(e);
    Usage back; Usage::load(u.save(), back);   // what the picker saves and reads back
    return join(back.frequent(n));
}
static std::vector<std::string> cat(std::vector<std::string> a, const std::vector<std::string>& b) { a.insert(a.end(), b.begin(), b.end()); return a; }

int main() {
    expect("same list as Apple", listAfter(picks(1, 900, 0, 40), 30),
           "🙏 🤣 😘 😍 😭 😉 🥰 🤔 🥺 👍 🎉 🤗 😊 💪 ✨ 👏 😎 🙂 😅 😂 😆 🎂 😁 🔥 😢 💯 😴 ❤️ 💕 ☕");
    expect("same list as Apple, many emoji", listAfter(picks(2, 900, 0, 60, false), 30),
           "👏 😆 🔥 🌈 💪 🎁 😅 ❤️ 🫶 🙏 🤔 🙂 💀 😇 🚗 💩 😳 😭 🤗 😂 💯 😴 🌚 ⚽ 😁 😤 🥺 ☕ ✨ 💕");
    expect("same list as Apple when favorites change", listAfter(cat(picks(3, 400, 0, 30), picks(4, 300, 30, 60)), 33),
           "🍜 💖 ☕ 😡 🐶 😳 🌸 🎁 🫶 🎂 💔 😇 🐎 🥲 🤩 🍕 🌈 🙄 🤡 ⚽ 👀 🤦 🌚 😤 💀 📷 🚗 🍀 😍 🎉 🤣 🥺 🥰");
    expect("same list as Apple after thousands of picks", listAfter(cat(picks(5, 1200, 0, 30), picks(6, 1300, 20, 60)), 49),
           "😢 💪 ✨ 🌸 ☕ 🫶 🍜 😎 💯 🤩 👌 🤦 💖 😆 💔 🙌 🌚 😡 🐶 😇 🎁 🐎 🤗 😳 😴 🎂 🙄 🌈 🥲 🍕 👀 🤡 💀 🎶 😤 ⚽ 💩 📷 🚗 ❤️ 🥰 🔥 😭 😂 🙂 😍 👍 😊 💕");
    std::vector<std::string> fav(30, "💖"); fav = cat(fav, std::vector<std::string>(60, "😂")); fav = cat(fav, std::vector<std::string>(4, "🐎"));
    expect("a favorite stays up", listAfter(fav, 3), "😂 💖 🐎");
    expect("empty fills with the starter emoji", join(Usage().frequent(30)), join(starter()));
    expect("one pick, then the starters", listAfter({"💖"}, 3), "💖 😂 ❤️");
    Usage old = Usage::fromOldScores({{"💖", 9.4}, {"😂", 3.1}, {"🐎", 0.6}});
    expect("old scores carry over", join(old.frequent(3)), "💖 😂 🐎");
    old.pick("🍜");
    expect("then a new pick", join(old.frequent(4)), "💖 😂 🍜 🐎");
    printf("%d/%d passed\n", total - fails, total);
    return fails ? 1 : 0;
}
