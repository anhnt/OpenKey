#import <Foundation/Foundation.h>

/// The launch log's base name (Shared/LaunchLog.swift has the same). Each keyboard process writes its own file in the
/// keyboard's Library/Caches, `launch-log.txt.<yyyyMMdd-HHmmss>-<boot time>-<pid>.live`, and nothing else writes to it.
#define VK_LAUNCH_FILE "launch-log.txt"

/// Seconds since the phone booted (sleep included) when this process started: the "+ms" of the later lines.
double VKLaunchUptime(void);

/// When the phone booted (seconds since 1970, kern.boottime): with the pid, which process wrote a file.
long VKBootTime(void);

/// This process's file (NULL when $HOME is unknown).
const char *_Nullable VKLaunchLogPath(void);

/// Appends this process's S line to `path` (the constructor does it at launch; public for the tests).
void VKWriteLaunchLine(const char *_Nonnull path);
