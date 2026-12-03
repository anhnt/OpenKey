#import "LaunchMark.h"
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/sysctl.h>
#include <time.h>
#include <unistd.h>

// The launch log's first line for this process (D71), written before iOS starts any opening. iOS sometimes kills a
// new keyboard process inside its own launch code, before any Vikey code runs (D70: "___nsx_pingHost:", 13 crash
// reports from 12 phones), and the phone keeps nothing the user can find. A process whose lines stop at this one
// died that way. Plain C, a few microseconds: nothing here may slow the launch (D64).

static double launchUptime = 0;
static char logPath[1024];
static long bootTime = 0;

double VKLaunchUptime(void) { return launchUptime; }

const char *VKLaunchLogPath(void) { return logPath[0] ? logPath : NULL; }

long VKBootTime(void) { return bootTime; }

void VKWriteLaunchLine(const char *path) {
    int fd = open(path, O_WRONLY | O_APPEND | O_CREAT, 0600);
    if (fd < 0) return;
    time_t now = time(NULL);
    struct tm tm;
    localtime_r(&now, &tm);
    char ts[24];
    strftime(ts, sizeof ts, "%Y-%m-%d %H:%M:%S", &tm);
    char line[128];
    int n = snprintf(line, sizeof line, "%s S pid=%d boot=%.0fs bt=%ld\n", ts, getpid(), launchUptime, bootTime);
    if (n > 0 && n < (int)sizeof line) write(fd, line, (size_t)n);
    close(fd);
}

__attribute__((constructor)) static void VKMarkLaunch(void) {
    struct timespec up;
    clock_gettime(CLOCK_MONOTONIC, &up);
    launchUptime = up.tv_sec + up.tv_nsec / 1e9;
    struct timeval boot;
    size_t size = sizeof boot;
    if (sysctlbyname("kern.boottime", &boot, &size, NULL, 0) == 0) bootTime = boot.tv_sec;
    const char *home = getenv("HOME");   // the keyboard's own container: writable without Full Access
    if (!home) return;
    time_t now = time(NULL);
    struct tm tm;
    localtime_r(&now, &tm);
    char stamp[20];
    strftime(stamp, sizeof stamp, "%Y%m%d-%H%M%S", &tm);
    // this process's own file: no other process writes to it (LaunchRecorder.swift)
    if (snprintf(logPath, sizeof logPath, "%s/Library/Caches/" VK_LAUNCH_FILE ".%s-%ld-%d.live", home, stamp, bootTime, getpid())
        >= (int)sizeof logPath) { logPath[0] = 0; return; }
    VKWriteLaunchLine(logPath);
}
