// Installed apps (their .desktop entries) for the names Vikey keeps per app (AppList.h): the panel menu says
// "Tự chuyển ở Remmina", and the Excluded apps tab lists only apps installed here, with their names and icons.
#pragma once
#include <gio/gio.h>
#include <string>
#include <vector>
namespace vikey { namespace apps {
struct Installed {
    std::string name;   // "Remmina"
    std::string key;    // what Vikey saves for it: its StartupWMClass, else its desktop id (org.remmina.Remmina), else its program
    std::string id;     // the desktop id, "org.remmina.Remmina.desktop"
    GIcon* icon;        // owned by the list's cache, may be null
};
/// The installed app a saved name or a window class belongs to (by StartupWMClass, desktop id or its last part,
/// or the program it runs), or null.
const Installed* findInstalled(const std::string& nameOrClass, const std::string& instance = "");
/// Every app shown in the system's app list, by name.
const std::vector<Installed>& installedApps();
/// A display name for a window class: the installed app's name, else the class itself.
std::string displayName(const std::string& cls, const std::string& instance = "");
}}
