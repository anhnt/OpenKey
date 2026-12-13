// Frequently Used emoji, as on the Mac and iOS (App/Model/EmojiSearch.swift EmojiUsage, D68): Apple's rule from its
// EmojiFoundation.
// - every pick gets the next number, and a pick made n picks ago weighs 1 / (1 + 0.1 n); an emoji's score is the
//   sum of its picks, so a favorite stays up for hundreds of picks and today's emoji still climbs;
// - the list keeps its order: a picked emoji moves to where its new score fits; a new one comes in while the list
//   has room, or when it beats the last one, which leaves;
// - once there are 1,000 picks, only the last 500 are kept.
// No GTK here: Linux/Tests/emoji_usage_test.cpp checks it against the lists Apple's code gave for the same picks.
#pragma once
#include <string>
#include <vector>
#include <map>
#include <algorithm>
#include <cmath>
#include <cstdlib>
namespace vikey { namespace emoji {
const size_t kListSize = 30;
/// Until enough picks exist, the block is filled with the emoji people use most.
inline const std::vector<std::string>& starter() {
    static const std::vector<std::string> s = {"😂", "❤️", "🥰", "😍", "😭", "👍", "🙏", "😊", "🔥", "😘", "🤣", "🥺", "😅", "🎉", "💕", "😁", "🙂", "😉",
                                               "🤔", "👏", "😎", "💪", "✨", "😢", "🙌", "💯", "😆", "🤗", "😴", "👌"};
    return s;
}
struct Usage {
    int next = 0;                                     // the number the next pick gets
    std::map<std::string, std::vector<int>> picks;
    std::vector<std::string> list;

    double score(const std::string& e) const {
        auto it = picks.find(e); if (it == picks.end()) return 0;
        double sum = 0; for (int p : it->second) if (next - p >= 1) sum += 1 / (1 + 0.1 * (double)(next - p));
        return sum;
    }
    void pick(const std::string& e) {
        picks[e].push_back(next); next++;
        double s = score(e);
        auto at = std::find(list.begin(), list.end(), e);
        if (at != list.end()) list.erase(at);
        else if (list.size() >= kListSize && !list.empty() && score(list.back()) < s) list.pop_back();
        auto pos = std::find_if(list.begin(), list.end(), [&](const std::string& x) { return score(x) < s; });
        list.insert(pos, e);
        if (next > 1000) {   // keep the last 500 picks, numbered from 0; their weights stay the same
            int first = next - 500;
            for (auto it = picks.begin(); it != picks.end();) {
                std::vector<int> kept; for (int p : it->second) if (p >= first) kept.push_back(p - first);
                if (kept.empty()) it = picks.erase(it); else { it->second = kept; ++it; }
            }
            next -= first;
        }
    }
    /// The first n: the list, then the starter emoji it doesn't have.
    std::vector<std::string> frequent(size_t n) const {
        std::vector<std::string> out = list;
        for (auto& e : starter()) if (out.size() < n && std::find(out.begin(), out.end(), e) == out.end()) out.push_back(e);
        if (out.size() > n) out.resize(n);
        return out;
    }
    /// Saved as "next;e1 e2 e3;e1=0,4,9|e2=3" (emoji never contain ';', ' ' or '|').
    std::string save() const {
        std::string s = std::to_string(next) + ";";
        for (size_t i = 0; i < list.size(); i++) { if (i) s += ' '; s += list[i]; }
        s += ';';
        bool firstItem = true;
        for (auto& kv : picks) {
            if (!firstItem) s += '|'; firstItem = false;
            s += kv.first + "=";
            for (size_t i = 0; i < kv.second.size(); i++) { if (i) s += ','; s += std::to_string(kv.second[i]); }
        }
        return s;
    }
    static bool load(const std::string& s, Usage& u) {
        size_t a = s.find(';'); if (a == std::string::npos) return false;
        size_t b = s.find(';', a + 1); if (b == std::string::npos) return false;
        u = Usage(); u.next = atoi(s.substr(0, a).c_str());
        std::string l = s.substr(a + 1, b - a - 1), p = s.substr(b + 1);
        for (size_t i = 0; i < l.size();) { size_t j = l.find(' ', i); if (j == std::string::npos) j = l.size(); if (j > i) u.list.push_back(l.substr(i, j - i)); i = j + 1; }
        for (size_t i = 0; i < p.size();) {
            size_t j = p.find('|', i); if (j == std::string::npos) j = p.size();
            std::string it = p.substr(i, j - i); size_t eq = it.rfind('=');
            if (eq != std::string::npos && eq > 0) {
                std::vector<int>& v = u.picks[it.substr(0, eq)];
                std::string ns = it.substr(eq + 1);
                for (size_t k = 0; k < ns.size();) { size_t m = ns.find(',', k); if (m == std::string::npos) m = ns.size(); if (m > k) v.push_back(atoi(ns.substr(k, m - k).c_str())); k = m + 1; }
            }
            i = j + 1;
        }
        return true;
    }
    /// Starts the list from the old fading scores (each pick +1, the others × 0.97), once: lowest score first, each
    /// emoji picked about as many times as its score, so the order stays.
    static Usage fromOldScores(const std::map<std::string, double>& scores) {
        std::vector<std::pair<std::string, double>> v(scores.begin(), scores.end());
        std::sort(v.begin(), v.end(), [](const auto& a, const auto& b) { return a.second != b.second ? a.second < b.second : a.first > b.first; });
        Usage u;
        for (auto& kv : v) { long n = std::min(20L, std::max(1L, std::lround(kv.second))); for (long i = 0; i < n; i++) u.pick(kv.first); }
        return u;
    }
};
}}
