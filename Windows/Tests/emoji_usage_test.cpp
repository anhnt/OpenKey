// Frequently Used emoji on Windows (D68): the same picks give the same list as Apple's own code. The expected lists are
// the ones in iOS/Tests/EmojiUsageTests.swift, which Tools/emoji/apple_frequent.py got from Apple's EmojiFoundation.
// Plain C++: builds and runs on Windows (check.ps1) and anywhere else (c++ -std=c++17).
#include "../App/EmojiUsage.h"
#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

using vikey::emoji_usage::State;

static std::vector<std::wstring> pool() {
    return State::split(L"😂 ❤️ 😍 🥰 😭 👍 🙏 😊 🔥 😘 🤣 🥺 😅 🎉 💕 😁 🙂 😉 🤔 👏 😎 💪 ✨ 😢 🙌 💯 😆 🤗 😴 👌 💖 🐎 🍜 ☕ 🌸 🎂 😡 🤦 🙄 😳 "
                        L"🐶 🍕 🎁 💔 😤 🤩 😇 🥲 🫶 👀 💀 🌚 🤡 💩 🌈 ⚽ 🚗 📷 🎶 🍀", L' ');
}

/// The script's generator: skewed = the min of two draws, so the first emoji of the range come up most.
static std::vector<std::wstring> picks(uint64_t seed, int n, int lo, int hi, bool skewed = true) {
    static const std::vector<std::wstring> P = pool();
    uint64_t x = seed; std::vector<std::wstring> out;
    auto next = [&]() { x = x * 6364136223846793005ULL + 1442695040888963407ULL; return (int)((x >> 33) % (uint64_t)(hi - lo)); };
    for (int k = 0; k < n; k++) { int i = next(); if (skewed) i = std::min(i, next()); out.push_back(P[lo + i]); }
    return out;
}

static std::wstring join(const std::vector<std::wstring>& v) { std::wstring s; for (size_t i = 0; i < v.size(); i++) { if (i) s += L" "; s += v[i]; } return s; }
static std::string utf8(const std::wstring& w) {
    std::string s;
    for (size_t i = 0; i < w.size(); i++) {
        uint32_t c = (uint32_t)w[i];
        if (c >= 0xD800 && c <= 0xDBFF && i + 1 < w.size()) c = 0x10000 + ((c - 0xD800) << 10) + ((uint32_t)w[++i] - 0xDC00);   // UTF-16 wchar_t (Windows)
        if (c < 0x80) s += (char)c;
        else if (c < 0x800) { s += (char)(0xC0 | (c >> 6)); s += (char)(0x80 | (c & 0x3F)); }
        else if (c < 0x10000) { s += (char)(0xE0 | (c >> 12)); s += (char)(0x80 | ((c >> 6) & 0x3F)); s += (char)(0x80 | (c & 0x3F)); }
        else { s += (char)(0xF0 | (c >> 18)); s += (char)(0x80 | ((c >> 12) & 0x3F)); s += (char)(0x80 | ((c >> 6) & 0x3F)); s += (char)(0x80 | (c & 0x3F)); }
    }
    return s;
}

static int fails = 0, total = 0;
static void expect(const char* name, const std::wstring& got, const std::wstring& want) {
    total++;
    if (got == want) { printf("ok   %s\n", name); return; }
    fails++; printf("FAIL %s\n  got  %s\n  want %s\n", name, utf8(got).c_str(), utf8(want).c_str());
}
static std::wstring listAfter(const std::vector<std::wstring>& seq, int n) {
    State s; for (auto& e : seq) { State t; State::decode(s.encode(), t); t.pick(e); s = t; }   // saved and read back after every pick, as the picker does
    return join(s.frequent(n));
}
static std::vector<std::wstring> cat(std::vector<std::wstring> a, const std::vector<std::wstring>& b) { a.insert(a.end(), b.begin(), b.end()); return a; }

int main() {
    expect("same list as Apple", listAfter(picks(1, 900, 0, 40), 30),
           L"🙏 🤣 😘 😍 😭 😉 🥰 🤔 🥺 👍 🎉 🤗 😊 💪 ✨ 👏 😎 🙂 😅 😂 😆 🎂 😁 🔥 😢 💯 😴 ❤️ 💕 ☕");
    expect("same list as Apple with many emoji", listAfter(picks(2, 900, 0, 60, false), 30),
           L"👏 😆 🔥 🌈 💪 🎁 😅 ❤️ 🫶 🙏 🤔 🙂 💀 😇 🚗 💩 😳 😭 🤗 😂 💯 😴 🌚 ⚽ 😁 😤 🥺 ☕ ✨ 💕");
    expect("same list as Apple when favorites change", listAfter(cat(picks(3, 400, 0, 30), picks(4, 300, 30, 60)), 33),
           L"🍜 💖 ☕ 😡 🐶 😳 🌸 🎁 🫶 🎂 💔 😇 🐎 🥲 🤩 🍕 🌈 🙄 🤡 ⚽ 👀 🤦 🌚 😤 💀 📷 🚗 🍀 😍 🎉 🤣 🥺 🥰");
    expect("same list as Apple after thousands of picks", listAfter(cat(picks(5, 1200, 0, 30), picks(6, 1300, 20, 60)), 49),
           L"😢 💪 ✨ 🌸 ☕ 🫶 🍜 😎 💯 🤩 👌 🤦 💖 😆 💔 🙌 🌚 😡 🐶 😇 🎁 🐎 🤗 😳 😴 🎂 🙄 🌈 🥲 🍕 👀 🤡 💀 🎶 😤 ⚽ 💩 📷 🚗 ❤️ 🥰 🔥 😭 😂 🙂 😍 👍 😊 💕");
    std::vector<std::wstring> fav(30, L"💖"); fav = cat(fav, std::vector<std::wstring>(60, L"😂")); fav = cat(fav, std::vector<std::wstring>(4, L"🐎"));
    expect("a favorite stays up", listAfter(fav, 3), L"😂 💖 🐎");
    expect("empty fills with starters", join(State().frequent(3)), L"😂 ❤️ 🥰");
    expect("one pick, then starters", listAfter({L"💖"}, 3), L"💖 😂 ❤️");
    State old = State::fromLegacyScores({{L"💖", 9.4}, {L"😂", 3.1}, {L"🐎", 0.6}});
    expect("old scores carry over", join(old.frequent(3)), L"💖 😂 🐎");
    old.pick(L"🍜");
    expect("old scores, then a pick", join(old.frequent(4)), L"💖 😂 🍜 🐎");
    printf("%d/%d passed\n", total - fails, total);
    return fails;
}
