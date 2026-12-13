// Settings file and the per-app lists (Linux/ibus/Prefs.cpp, AppList.h), without IBus: a temporary config folder.
#include "Prefs.h"
#include "AppList.h"
#include <cstdio>
#include <cstdlib>
#include <string>
#include <fstream>
#include <unistd.h>
using namespace vikey;
static int fails = 0, total = 0;
static void expect(const char* name, bool ok) { total++; if (!ok) fails++; printf("%s %s\n", ok ? "ok  " : "FAIL", name); }

int main() {
    char dir[] = "/tmp/vikey-prefs-test-XXXXXX"; if (!mkdtemp(dir)) return 1;
    setenv("XDG_CONFIG_HOME", dir, 1); setenv("XDG_DATA_HOME", dir, 1);
    std::string cfg = std::string(dir) + "/vikey"; std::string mk = "mkdir -p " + cfg; if (system(mk.c_str())) return 1;
    // a file another JSON writer saved (Python escapes non-ASCII as \uXXXX, emoji as a surrogate pair)
    { std::ofstream f(cfg + "/settings.json"); f << "{\"EmojiRecents\": \"\\ud83d\\udc0e=1.0000|caf\\u00e9=2\", \"ExcludedApps\": \"TeamViewer|org.remmina.Remmina\"}\n"; }
    prefs::reload();
    expect("\\u escapes read as UTF-8 (surrogate pairs joined)", prefs::getString("EmojiRecents", "") == "🐎=1.0000|café=2");
    auto ex = apps::excluded();
    expect("excluded apps from the file", ex.size() == 2 && ex[0] == "TeamViewer");
    expect("an excluded app matches its class, any case", apps::isExcluded(ex, "teamviewer", ""));
    expect("a reverse-DNS name matches GTK's class (Remmina)", apps::isExcluded(ex, "Remmina", "remmina"));
    expect("another app isn't excluded", !apps::isExcluded(ex, "Gedit", "gedit"));
    expect("an app Wayland gives no name for isn't excluded", !apps::isExcluded(ex, "", ""));
    prefs::remove("ExcludedApps");
    expect("no list: the defaults (remote desktop apps)", apps::isExcluded(apps::excluded(), "Anydesk", "anydesk"));
    apps::setExcluded({});
    expect("an emptied list stays empty", apps::excluded().empty());
    expect("auto switch per app: none chosen", apps::autoSwitchChoice("Gedit") == -1);
    apps::setAutoSwitchChoice("Gedit", 0, 1);
    expect("auto switch per app: off for one app", apps::autoSwitchChoice("gedit") == 0 && apps::autoSwitchChoice("Firefox") == -1);
    apps::setAutoSwitchChoice("Gedit", 1, 1);
    expect("a choice equal to the setting for every app isn't kept", apps::autoSwitchChoice("Gedit") == -1 && prefs::getString("AutoSwitchPerApp", "x").empty());
    apps::setAutoSwitchChoice("Gedit", 1, 0);
    expect("on for one app while off for every app", apps::autoSwitchChoice("Gedit") == 1);
    expect("emoji survive a write and a read", (prefs::setString("EmojiFrequent", "1;🐴 ☕;🐴=0"), prefs::reload(), prefs::getString("EmojiFrequent", "") == "1;🐴 ☕;🐴=0"));
    std::string rm = "rm -rf " + std::string(dir); if (system(rm.c_str())) {}
    printf("%d/%d passed\n", total - fails, total);
    return fails ? 1 : 0;
}
