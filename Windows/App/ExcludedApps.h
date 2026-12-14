// Apps Vikey stays out of (App/Model/ExcludedApps.swift): while one is in front every key passes through untouched (no
// Vietnamese typing, no auto switch). Meant for remote-control apps, where the keys go to another machine with its own
// keyboard. The switch hotkey still works there.
// The list is the "ExcludedApps" setting: entries separated by '|' (a character no file name has), each an exe name
// ("mstsc.exe", the defaults) or the full path of an app the user added. The core matches by exe name. No setting = the
// defaults; an empty one = nothing excluded.
#pragma once
#include <windows.h>
#include <string>
#include <vector>

namespace vikey { namespace excluded {

/// Remote desktop / remote control clients. Edit freely in the main window: the user's list replaces this one.
const std::vector<std::wstring>& defaults();
std::vector<std::wstring> all();
void set(const std::vector<std::wstring>& entries);
void add(const std::wstring& entry);   // an exe already in the list (by name) isn't added again
void remove(const std::wstring& entry);
void resetToDefaults();

/// "C:\...\AnyDesk.exe" or "AnyDesk.exe" -> "anydesk.exe": what the core compares the app in front with.
std::wstring exeName(const std::wstring& entry);
/// The lowercase exe names of the list (the core's copy).
std::vector<std::wstring> exeNames();

/// Where the app is installed: the entry's own path when it exists, else found by its exe name (a running process,
/// App Paths, the Start menu's shortcuts, System32). Empty when it isn't installed: the settings list only shows
/// installed apps; the others stay excluded in case they get installed. Reads the disk (a shortcut can point at a slow
/// network share): never on the hook thread.
std::wstring installedPath(const std::wstring& entry);
/// Forget what installedPath found (the settings window looks again each time the tab opens).
void refreshInstalled();
/// The app's name as Windows shows it (the exe's FileDescription), else the exe name without ".exe". Reads the exe:
/// never on the hook thread.
std::wstring displayName(const std::wstring& path);

struct RunningApp { std::wstring path, name; };
/// Apps with a window open now (not Vikey, not ones already listed), sorted by name: "Thêm ứng dụng". Reads their
/// names (displayName): never on the hook thread.
std::vector<RunningApp> runningApps();

}} // namespace
