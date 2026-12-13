#include "AppInfo.h"
#include "AppList.h"
#include <gio/gdesktopappinfo.h>
#include <algorithm>
#include <ctime>
namespace vikey { namespace apps {
namespace {
struct Entry { Installed app; std::string wmClass, idBase, exec; };
std::vector<Entry> _entries; std::vector<Installed> _shown; time_t _loaded = 0;
std::string base(const char* path) { if (!path) return ""; std::string s = path; size_t p = s.rfind('/'); return lower(p == std::string::npos ? s : s.substr(p + 1)); }
void load(bool force) {
    // GIO keeps the desktop entries indexed and watched: a reload only when asked again a minute later (a new install)
    time_t now = time(nullptr); if (!force && _loaded && now - _loaded < 60) return;
    _loaded = now;
    for (auto& e : _entries) if (e.app.icon) g_object_unref(e.app.icon);
    _entries.clear(); _shown.clear();
    GList* all = g_app_info_get_all();
    for (GList* l = all; l; l = l->next) {
        GAppInfo* a = G_APP_INFO(l->data); if (!G_IS_DESKTOP_APP_INFO(a)) continue;
        GDesktopAppInfo* d = G_DESKTOP_APP_INFO(a);
        Entry e; const char* id = g_app_info_get_id(a); e.app.id = id ? id : "";
        e.app.name = g_app_info_get_name(a) ? g_app_info_get_name(a) : e.app.id;
        e.idBase = lower(e.app.id.size() > 8 && e.app.id.compare(e.app.id.size() - 8, 8, ".desktop") == 0 ? e.app.id.substr(0, e.app.id.size() - 8) : e.app.id);
        const char* wm = g_desktop_app_info_get_startup_wm_class(d); e.wmClass = wm ? lower(wm) : "";
        e.exec = base(g_app_info_get_executable(a));
        if (e.exec == "env" || e.exec == "flatpak" || e.exec == "sh" || e.exec == "bash" || e.exec == "snap") e.exec.clear();   // launchers, not the app
        GIcon* icon = g_app_info_get_icon(a); e.app.icon = icon ? (GIcon*)g_object_ref(icon) : nullptr;
        std::string idKey = e.app.id.size() > 8 ? e.app.id.substr(0, e.app.id.size() - 8) : e.app.id;
        e.app.key = wm ? wm : (idKey.find('.') != std::string::npos || e.exec.empty() ? idKey : e.exec);
        bool shown = g_app_info_should_show(a);
        _entries.push_back(e);
        if (shown) _shown.push_back(e.app);
    }
    g_list_free_full(all, g_object_unref);
    std::sort(_shown.begin(), _shown.end(), [](const Installed& a, const Installed& b) { return g_utf8_collate(a.name.c_str(), b.name.c_str()) < 0; });
}
const Entry* find(const std::string& n, const std::string& inst) {
    std::string a = lower(n), b = lower(inst);
    auto hit = [&](const std::string& k) { return !k.empty() && (k == a || (!b.empty() && k == b)); };
    for (auto& e : _entries) if (hit(e.wmClass)) return &e;               // StartupWMClass says it
    for (auto& e : _entries) if (hit(e.idBase)) return &e;                // org.gnome.Connections
    for (auto& e : _entries) { size_t dot = e.idBase.rfind('.'); if (dot != std::string::npos && hit(e.idBase.substr(dot + 1))) return &e; }   // org.remmina.Remmina: Remmina
    for (auto& e : _entries) if (hit(e.exec)) return &e;                  // the program: anydesk
    if (std::count(a.begin(), a.end(), '.') >= 2) { std::string last = a.substr(a.rfind('.') + 1); for (auto& e : _entries) if (!last.empty() && (e.exec == last || e.wmClass == last)) return &e; }
    return nullptr;
}
}  // namespace
const Installed* findInstalled(const std::string& n, const std::string& inst) {
    load(false); const Entry* e = find(n, inst);
    if (!e && time(nullptr) - _loaded >= 10) { load(true); e = find(n, inst); }   // installed since the last look?
    return e ? &e->app : nullptr;
}
const std::vector<Installed>& installedApps() { load(false); return _shown; }
std::string displayName(const std::string& cls, const std::string& inst) {
    const Installed* a = findInstalled(cls, inst); return a ? a->name : cls;
}
}}
