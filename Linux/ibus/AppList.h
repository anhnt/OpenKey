// Excluded apps and auto switch per app (the Mac's ExcludedApps and AutoSwitchPerApp), shared by the engine and
// vikey-settings. Linux names an app by its X11 window class (WM_CLASS: the class, or the instance name), the same
// name per-app memory uses; Wayland gives an input method no app identity, so only X11 and XWayland apps have one.
// Stored in settings.json as strings: "ExcludedApps": "TeamViewer|Anydesk|...", "AutoSwitchPerApp": "Gedit=0|...".
#pragma once
#include <string>
#include <vector>
#include <algorithm>
#include <cctype>
#include "Prefs.h"
namespace vikey { namespace apps {
inline std::string lower(std::string s) { std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return (char)std::tolower(c); }); return s; }
inline std::vector<std::string> split(const std::string& s, char sep) {
    std::vector<std::string> v; size_t a = 0;
    while (a < s.size()) { size_t b = s.find(sep, a); if (b == std::string::npos) b = s.size(); if (b > a) v.push_back(s.substr(a, b - a)); a = b + 1; }
    return v;
}
inline std::string join(const std::vector<std::string>& v, char sep) { std::string s; for (auto& x : v) { if (!s.empty()) s += sep; s += x; } return s; }

/// Remote desktop / remote control clients on Linux (their window classes). The list starts with these, like the
/// Mac's; the window shows only the ones installed, the others stay in case they get installed.
inline const std::vector<std::string>& excludedDefaults() {
    static const std::vector<std::string> d = {
        "org.remmina.Remmina", "Remmina", "TeamViewer", "Anydesk", "rustdesk", "Vncviewer", "realvnc-vncviewer",
        "xfreerdp", "xfreerdp3", "sdl-freerdp", "sdl-freerdp3", "remote-viewer", "org.gnome.Connections", "krdc",
        "org.kde.krdc", "Vinagre", "parsecd", "com.moonlight_stream.Moonlight", "Moonlight", "Wfica", "vmware-view",
        "nxplayer.bin", "x2goclient",
    };
    return d;
}
inline std::vector<std::string> excluded() {
    if (!prefs::has("ExcludedApps")) return excludedDefaults();
    return split(prefs::getString("ExcludedApps", ""), '|');
}
inline void setExcluded(const std::vector<std::string>& v) { prefs::setString("ExcludedApps", join(v, '|')); }

/// Whether a saved name is this window: its class or instance name, ignoring case; a reverse-DNS id
/// (org.remmina.Remmina) also by its last part, which is what GTK uses as the class (Remmina).
inline bool matches(const std::string& entry, const std::string& cls, const std::string& name) {
    std::string e = lower(entry), c = lower(cls), n = lower(name);
    if (e.empty() || (c.empty() && n.empty())) return false;
    if (e == c || e == n) return true;
    if (std::count(e.begin(), e.end(), '.') >= 2) { std::string last = e.substr(e.rfind('.') + 1); if (!last.empty() && (last == c || last == n)) return true; }
    return false;
}
inline bool isExcluded(const std::vector<std::string>& list, const std::string& cls, const std::string& name) {
    for (auto& e : list) if (matches(e, cls, name)) return true;
    return false;
}

/// Auto switch for one app: 1 / 0 when chosen from the menu for it, -1 when it follows "AutoSwitchByTyping".
inline int autoSwitchChoice(const std::string& app) {
    if (app.empty()) return -1;
    std::string key = lower(app);
    for (auto& it : split(prefs::getString("AutoSwitchPerApp", ""), '|')) {
        size_t eq = it.rfind('='); if (eq == std::string::npos || eq == 0) continue;
        if (lower(it.substr(0, eq)) == key) return it.substr(eq + 1) == "0" ? 0 : 1;
    }
    return -1;
}
/// Remembers the choice for an app; a choice equal to the setting for every app is not stored (the Mac's rule).
inline void setAutoSwitchChoice(const std::string& app, int on, int global) {
    if (app.empty()) return;
    std::string key = lower(app); std::vector<std::string> out;
    for (auto& it : split(prefs::getString("AutoSwitchPerApp", ""), '|')) { size_t eq = it.rfind('='); if (eq != std::string::npos && lower(it.substr(0, eq)) != key) out.push_back(it); }
    if ((on ? 1 : 0) != (global ? 1 : 0)) out.push_back(app + "=" + (on ? "1" : "0"));
    prefs::setString("AutoSwitchPerApp", join(out, '|'));
}
}}
