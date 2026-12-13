// Frequently Used emoji, the same rule as the Mac panel and the iOS keyboard (App/Model/EmojiSearch.swift EmojiUsage):
// Apple's rule (EmojiFoundation, iOS 26), D68.
// - every pick gets the next number, and a pick made n picks ago weighs 1 / (1 + 0.1 n); an emoji's score is the sum
//   of its picks, so a favorite stays up for hundreds of picks and today's emoji still climbs;
// - the list keeps its order: a picked emoji moves to where its new score fits; a new one comes in while the list has
//   room, or when it beats the last one, which leaves;
// - once there are 1,000 picks, only the last 500 are kept.
// Plain C++ (no Windows headers) so Windows/Tests/emoji_usage_test.cpp checks it against Apple's lists on any OS.
#pragma once
#include <algorithm>
#include <cmath>
#include <map>
#include <string>
#include <vector>

namespace vikey { namespace emoji_usage {

static const int kListSize = 30;

/// Until enough picks exist, the block is filled with the emoji people use most.
static const wchar_t* const kStarter[] = {L"😂", L"❤️", L"🥰", L"😍", L"😭", L"👍", L"🙏", L"😊", L"🔥", L"😘", L"🤣", L"🥺", L"😅", L"🎉", L"💕",
                                          L"😁", L"🙂", L"😉", L"🤔", L"👏", L"😎", L"💪", L"✨", L"😢", L"🙌", L"💯", L"😆", L"🤗", L"😴", L"👌"};

struct State {
    int next = 0;                                     // the number the next pick gets
    std::map<std::wstring, std::vector<int>> picks;   // each emoji's pick numbers, oldest first
    std::vector<std::wstring> list;                   // the Frequently Used order

    double score(const std::wstring& e) const {
        auto it = picks.find(e);
        if (it == picks.end()) return 0;
        double sum = 0;
        for (int p : it->second) if (next - p >= 1) sum += 1 / (1 + 0.1 * (double)(next - p));
        return sum;
    }

    void pick(const std::wstring& e) {
        picks[e].push_back(next);
        next += 1;
        double s = score(e);
        auto at = std::find(list.begin(), list.end(), e);
        if (at != list.end()) list.erase(at);
        else if ((int)list.size() >= kListSize && score(list.back()) < s) list.pop_back();
        size_t i = 0;
        while (i < list.size() && !(score(list[i]) < s)) i++;
        list.insert(list.begin() + i, e);
        if (next > 1000) {   // keep the last 500 picks, numbered from 0; their weights stay the same
            int first = next - 500;
            for (auto it = picks.begin(); it != picks.end();) {
                std::vector<int> kept;
                for (int p : it->second) if (p >= first) kept.push_back(p - first);
                if (kept.empty()) it = picks.erase(it); else { it->second = kept; ++it; }
            }
            next -= first;
        }
    }

    /// The first n: the list, then the starter emoji it doesn't have yet.
    std::vector<std::wstring> frequent(int n) const {
        std::vector<std::wstring> out = list;
        for (auto s : kStarter) if ((int)out.size() < n && std::find(out.begin(), out.end(), s) == out.end()) out.push_back(s);
        if ((int)out.size() > n) out.resize(n);
        return out;
    }

    // Saved as text (one registry string): "next\nlist joined by tabs\nemoji\tpick,pick,...\n..."
    std::wstring encode() const {
        std::wstring s = std::to_wstring(next) + L"\n";
        for (size_t i = 0; i < list.size(); i++) { if (i) s += L"\t"; s += list[i]; }
        s += L"\n";
        for (auto& kv : picks) {
            s += kv.first + L"\t";
            for (size_t i = 0; i < kv.second.size(); i++) { if (i) s += L","; s += std::to_wstring(kv.second[i]); }
            s += L"\n";
        }
        return s;
    }
    static std::vector<std::wstring> split(const std::wstring& s, wchar_t sep) {
        std::vector<std::wstring> out; size_t a = 0;
        while (a <= s.size()) { size_t b = s.find(sep, a); if (b == std::wstring::npos) b = s.size(); out.push_back(s.substr(a, b - a)); a = b + 1; }
        return out;
    }
    static bool decode(const std::wstring& text, State& out) {
        if (text.empty()) return false;
        auto lines = split(text, L'\n');
        if (lines.size() < 2) return false;
        State s; s.next = (int)wcstol(lines[0].c_str(), nullptr, 10);
        if (!lines[1].empty()) s.list = split(lines[1], L'\t');
        for (size_t i = 2; i < lines.size(); i++) {
            size_t t = lines[i].find(L'\t'); if (t == std::wstring::npos) continue;
            std::vector<int> ps; for (auto& p : split(lines[i].substr(t + 1), L',')) if (!p.empty()) ps.push_back((int)wcstol(p.c_str(), nullptr, 10));
            if (!ps.empty()) s.picks[lines[i].substr(0, t)] = ps;
        }
        out = s; return true;
    }

    /// Starts the list from the scores before D68 (each pick +1, the others x 0.97), once: lowest score first, each
    /// emoji picked about as many times as its score, so the order stays.
    static State fromLegacyScores(const std::map<std::wstring, double>& scores) {
        std::vector<std::pair<std::wstring, double>> v(scores.begin(), scores.end());
        std::sort(v.begin(), v.end(), [](const std::pair<std::wstring, double>& a, const std::pair<std::wstring, double>& b) {
            return a.second != b.second ? a.second < b.second : a.first > b.first; });
        State s;
        for (auto& kv : v) { int n = std::min(20, std::max(1, (int)std::lround(kv.second))); for (int i = 0; i < n; i++) s.pick(kv.first); }
        return s;
    }
};

}} // namespace
