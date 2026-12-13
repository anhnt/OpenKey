#include "ExcludedApps.h"
#include "Prefs.h"
#include <shlobj.h>
#include <shobjidl.h>
#include <tlhelp32.h>
#include <dwmapi.h>
#include <algorithm>
#include <map>
#include <mutex>
#pragma comment(lib, "version.lib")
#pragma comment(lib, "dwmapi.lib")

namespace vikey { namespace excluded {

static const wchar_t* KEY = L"ExcludedApps";

const std::vector<std::wstring>& defaults() {
    static const std::vector<std::wstring> d = {
        L"msrdc.exe",            // Remote Desktop client and Windows App sessions
        L"msrdcw.exe",           // Remote Desktop client
        L"mstsc.exe",            // Remote Desktop Connection (built in)
        L"TeamViewer.exe",
        L"AnyDesk.exe",
        L"rustdesk.exe",
        L"parsecd.exe",          // Parsec
        L"vncviewer.exe",        // RealVNC, TigerVNC, UltraVNC viewers
        L"CDViewer.exe",         // Citrix Workspace: desktops
        L"wfica32.exe",          // Citrix Workspace: apps
        L"vmware-view.exe",      // VMware Horizon
        L"vmware-remotemks.exe", // VMware Horizon: the remote session
        L"Moonlight.exe",
    };
    return d;
}

static std::wstring lower(std::wstring s) { std::transform(s.begin(), s.end(), s.begin(), ::towlower); return s; }

std::wstring exeName(const std::wstring& entry) {
    size_t i = entry.find_last_of(L"\\/");
    return lower(i == std::wstring::npos ? entry : entry.substr(i + 1));
}

std::vector<std::wstring> all() {
    if (!prefs::has(KEY)) return defaults();
    std::wstring s = prefs::getString(KEY, L""), cur;
    std::vector<std::wstring> out;
    for (wchar_t c : s) { if (c == L'|') { if (!cur.empty()) out.push_back(cur); cur.clear(); } else cur += c; }
    if (!cur.empty()) out.push_back(cur);
    return out;
}

void set(const std::vector<std::wstring>& entries) {
    std::wstring s;
    for (auto& e : entries) { if (e.empty()) continue; if (!s.empty()) s += L"|"; s += e; }
    prefs::setString(KEY, s);
}

void add(const std::wstring& entry) {
    if (entry.empty()) return;
    auto list = all(); std::wstring name = exeName(entry);
    for (auto& e : list) if (exeName(e) == name) return;
    list.push_back(entry); set(list);
}

void remove(const std::wstring& entry) {
    auto list = all();
    list.erase(std::remove(list.begin(), list.end(), entry), list.end());
    set(list);
}

void resetToDefaults() { set(defaults()); }

std::vector<std::wstring> exeNames() {
    std::vector<std::wstring> out;
    for (auto& e : all()) out.push_back(exeName(e));
    return out;
}

// ---- where an exe is installed ------------------------------------------------------------------
static std::map<std::wstring, std::wstring> _found;   // exe name -> path; built once per refreshInstalled
static bool _scanned = false;
static std::mutex _foundMutex;   // installedPath runs on the settings window's workers, maybe two at once

static std::wstring processPath(DWORD pid) {
    HANDLE p = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid); if (!p) return L"";
    wchar_t path[MAX_PATH] = {0}; DWORD n = MAX_PATH; std::wstring s;
    if (QueryFullProcessImageNameW(p, 0, path, &n)) s = path;
    CloseHandle(p); return s;
}
static void note(const std::wstring& path) {
    if (path.empty() || lower(path).size() < 5 || lower(path).compare(path.size() - 4, 4, L".exe") != 0) return;
    if (GetFileAttributesW(path.c_str()) == INVALID_FILE_ATTRIBUTES) return;
    _found.emplace(exeName(path), path);
}
static void scanShortcuts(IShellLinkW* link, IPersistFile* file, const std::wstring& dir, int depth) {
    if (depth > 4) return;
    WIN32_FIND_DATAW fd; HANDLE h = FindFirstFileW((dir + L"\\*").c_str(), &fd); if (h == INVALID_HANDLE_VALUE) return;
    do {
        std::wstring n = fd.cFileName; if (n == L"." || n == L"..") continue;
        std::wstring p = dir + L"\\" + n;
        if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) { scanShortcuts(link, file, p, depth + 1); continue; }
        if (lower(n).size() < 5 || lower(n).compare(n.size() - 4, 4, L".lnk") != 0) continue;
        if (FAILED(file->Load(p.c_str(), STGM_READ))) continue;
        wchar_t target[MAX_PATH] = {0}, expanded[MAX_PATH] = {0};
        if (SUCCEEDED(link->GetPath(target, MAX_PATH, nullptr, SLGP_RAWPATH)) && target[0]) {
            ExpandEnvironmentStringsW(target, expanded, MAX_PATH); note(expanded);
        }
    } while (FindNextFileW(h, &fd));
    FindClose(h);
}
static void scan() {
    _scanned = true; _found.clear();
    // running now
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap != INVALID_HANDLE_VALUE) {
        PROCESSENTRY32W pe = {sizeof(pe)};
        for (BOOL ok = Process32FirstW(snap, &pe); ok; ok = Process32NextW(snap, &pe)) if (pe.th32ProcessID) note(processPath(pe.th32ProcessID));
        CloseHandle(snap);
    }
    // the Start menu (every installer adds a shortcut there)
    HRESULT co = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    IShellLinkW* link = nullptr; IPersistFile* file = nullptr;
    if (SUCCEEDED(CoCreateInstance(CLSID_ShellLink, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&link))) && SUCCEEDED(link->QueryInterface(IID_PPV_ARGS(&file)))) {
        for (int csidl : {CSIDL_COMMON_PROGRAMS, CSIDL_PROGRAMS, CSIDL_DESKTOPDIRECTORY, CSIDL_COMMON_DESKTOPDIRECTORY}) {
            wchar_t dir[MAX_PATH] = {0};
            if (SUCCEEDED(SHGetFolderPathW(nullptr, csidl, nullptr, 0, dir))) scanShortcuts(link, file, dir, 0);
        }
    }
    if (file) file->Release();
    if (link) link->Release();
    if (SUCCEEDED(co)) CoUninitialize();
}
static std::wstring appPath(const std::wstring& name) {   // App Paths: what Win+R finds by name
    std::wstring sub = L"Software\\Microsoft\\Windows\\CurrentVersion\\App Paths\\" + name;
    for (HKEY root : {HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE}) {
        wchar_t buf[MAX_PATH] = {0}; DWORD size = sizeof(buf);
        if (RegGetValueW(root, sub.c_str(), nullptr, RRF_RT_REG_SZ | RRF_RT_REG_EXPAND_SZ, nullptr, buf, &size) == ERROR_SUCCESS) {
            std::wstring p = buf; if (p.size() > 1 && p.front() == L'"') p = p.substr(1, p.find(L'"', 1) - 1);
            if (GetFileAttributesW(p.c_str()) != INVALID_FILE_ATTRIBUTES) return p;
        }
    }
    return L"";
}

void refreshInstalled() { std::lock_guard<std::mutex> g(_foundMutex); _scanned = false; _found.clear(); }

std::wstring installedPath(const std::wstring& entry) {
    if (entry.find(L'\\') != std::wstring::npos && GetFileAttributesW(entry.c_str()) != INVALID_FILE_ATTRIBUTES) return entry;
    std::wstring name = exeName(entry);
    std::wstring p = appPath(name); if (!p.empty()) return p;
    wchar_t sys[MAX_PATH] = {0}; GetSystemDirectoryW(sys, MAX_PATH);
    std::wstring s = std::wstring(sys) + L"\\" + name; if (GetFileAttributesW(s.c_str()) != INVALID_FILE_ATTRIBUTES) return s;
    std::lock_guard<std::mutex> g(_foundMutex);
    if (!_scanned) scan();
    auto it = _found.find(name);
    return it == _found.end() ? L"" : it->second;
}

std::wstring displayName(const std::wstring& path) {
    std::wstring name = path.substr(path.find_last_of(L"\\/") == std::wstring::npos ? 0 : path.find_last_of(L"\\/") + 1);
    if (lower(name).size() > 4 && lower(name).compare(name.size() - 4, 4, L".exe") == 0) name = name.substr(0, name.size() - 4);
    DWORD ignored = 0, size = GetFileVersionInfoSizeW(path.c_str(), &ignored);
    if (!size) return name;
    std::vector<BYTE> data(size);
    if (!GetFileVersionInfoW(path.c_str(), 0, size, data.data())) return name;
    struct Lang { WORD lang, cp; }* langs = nullptr; UINT n = 0;
    std::vector<std::wstring> tries;
    if (VerQueryValueW(data.data(), L"\\VarFileInfo\\Translation", (LPVOID*)&langs, &n) && n >= sizeof(Lang)) {
        wchar_t q[64]; swprintf_s(q, L"\\StringFileInfo\\%04x%04x\\FileDescription", langs[0].lang, langs[0].cp); tries.push_back(q);
    }
    tries.push_back(L"\\StringFileInfo\\040904b0\\FileDescription"); tries.push_back(L"\\StringFileInfo\\040904e4\\FileDescription");
    for (auto& q : tries) {
        wchar_t* v = nullptr; UINT len = 0;
        if (VerQueryValueW(data.data(), q.c_str(), (LPVOID*)&v, &len) && v && len > 1) {
            std::wstring d(v); while (!d.empty() && d.back() == L' ') d.pop_back();
            if (lower(d).size() > 4 && lower(d).compare(d.size() - 4, 4, L".exe") == 0) d = d.substr(0, d.size() - 4);   // Notepad's is "Notepad.exe"
            if (!d.empty()) return d;
        }
    }
    return name;
}

std::vector<RunningApp> runningApps() {
    struct Ctx { std::vector<RunningApp> apps; std::vector<std::wstring> seen; } ctx;
    ctx.seen = exeNames();
    for (auto s : {L"vikey.exe", L"applicationframehost.exe", L"textinputhost.exe", L"shellexperiencehost.exe", L"searchhost.exe",
                   L"startmenuexperiencehost.exe", L"lockapp.exe", L"systemsettings.exe"}) ctx.seen.push_back(s);
    EnumWindows([](HWND w, LPARAM lp) -> BOOL {
        Ctx& c = *(Ctx*)lp;
        if (!IsWindowVisible(w) || GetWindow(w, GW_OWNER) || (GetWindowLongPtrW(w, GWL_EXSTYLE) & WS_EX_TOOLWINDOW) || GetWindowTextLengthW(w) == 0) return TRUE;
        BOOL cloaked = FALSE; DwmGetWindowAttribute(w, DWMWA_CLOAKED, &cloaked, sizeof(cloaked)); if (cloaked) return TRUE;
        DWORD pid = 0; GetWindowThreadProcessId(w, &pid); if (pid == GetCurrentProcessId()) return TRUE;
        std::wstring path = processPath(pid); if (path.empty()) return TRUE;
        std::wstring name = exeName(path);
        if (std::find(c.seen.begin(), c.seen.end(), name) != c.seen.end()) return TRUE;
        c.seen.push_back(name);
        c.apps.push_back({path, displayName(path)});
        return TRUE;
    }, (LPARAM)&ctx);
    std::sort(ctx.apps.begin(), ctx.apps.end(), [](const RunningApp& a, const RunningApp& b) {
        return CompareStringEx(LOCALE_NAME_USER_DEFAULT, NORM_IGNORECASE, a.name.c_str(), -1, b.name.c_str(), -1, nullptr, nullptr, 0) == CSTR_LESS_THAN; });
    return ctx.apps;
}

}} // namespace
