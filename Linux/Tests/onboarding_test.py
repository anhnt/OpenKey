#!/usr/bin/env python3
"""Exercise the built GTK guide with real GNOME and IBus GSettings schemas.
Usage: python3 Linux/Tests/onboarding_test.py path/to/vikey-settings
Needs: xvfb-run, xauth, dbus-run-session, dconf, the desktop and IBus schemas,
python3-gi and the AT-SPI bindings. Runs with a temporary home and display.
"""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time

import gi

gi.require_version("Atspi", "2.0")
from gi.repository import Atspi, Gio, GLib


def find_widget(node, name):
    if node.get_name() == name:
        return node
    for index in range(node.get_child_count()):
        child = node.get_child_at_index(index)
        if child and (match := find_widget(child, name)):
            return match
    return None


def wait_for_widget(name):
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        try:
            widget = find_widget(Atspi.get_desktop(0), name)
        except GLib.Error:  # The guide can change pages while we walk the tree.
            widget = None
        if widget:
            return widget
        time.sleep(0.05)
    raise AssertionError(f"guide did not show {name!r}")


def run_cases(binary):
    Atspi.init()
    gnome = Gio.Settings.new("org.gnome.desktop.input-sources")
    ibus = Gio.Settings.new("org.freedesktop.ibus.general")

    def set_gnome(added):
        sources = [("xkb", "us")] + ([("ibus", "vikey")] if added else [])
        if not gnome.set_value("sources", GLib.Variant("a(ss)", sources)):
            raise RuntimeError("could not set test GNOME sources")
        Gio.Settings.sync()

    def set_ibus(added):
        # A similarly named entry must not be mistaken for Vikey.
        engines = ["xkb:us::eng", "vikey-extra"] + (["vikey"] if added else [])
        if not ibus.set_strv("preload-engines", engines):
            raise RuntimeError("could not set test IBus engines")
        Gio.Settings.sync()

    cases = [
        ("Cinnamon detects a live IBus addition", "X-Cinnamon", False, False, set_ibus),
        ("Cinnamon recognizes existing IBus setup", "X-Cinnamon", False, True, None),
        ("Cinnamon ignores stale GNOME sources", "X-Cinnamon", True, False, set_ibus),
        ("GNOME recognizes its existing source", "ubuntu:GNOME", True, False, None),
        ("GNOME ignores stale IBus preferences", "ubuntu:GNOME", False, True, set_gnome),
    ]
    failures = 0
    for name, desktop, gnome_added, ibus_added, add_source in cases:
        set_gnome(gnome_added)
        set_ibus(ibus_added)
        env = dict(os.environ, XDG_CURRENT_DESKTOP=desktop)
        with subprocess.Popen([binary, "--guide"], env=env) as guide:
            try:
                start = wait_for_widget("Bắt đầu")
                if not start.get_action_iface().do_action(0):
                    raise AssertionError("could not start the guide")
                if add_source:
                    wait_for_widget("Đang chờ Vikey trong nguồn nhập…")
                    next_button = wait_for_widget("Tiếp tục")
                    if next_button.get_state_set().contains(Atspi.StateType.SENSITIVE):
                        raise AssertionError("Continue was enabled while waiting for Vikey")
                    add_source(True)
                wait_for_widget("Gõ thử")
                print(f"PASS: {name}", flush=True)
            except AssertionError as error:
                failures += 1
                print(f"FAIL: {name}: {error}", flush=True)
            finally:
                if guide.poll() is None:
                    guide.terminate()
                    guide.wait(timeout=5)
    return int(bool(failures))


def main():
    if len(sys.argv) == 3 and sys.argv[1] == "--session":
        return run_cases(sys.argv[2])
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)

    with tempfile.TemporaryDirectory(prefix="vikey-onboarding-") as home:
        runtime = Path(home, "run")
        runtime.mkdir(mode=0o700)
        env = dict(os.environ, HOME=home, XDG_CONFIG_HOME=f"{home}/config",
                   XDG_CACHE_HOME=f"{home}/cache", XDG_DATA_HOME=f"{home}/data",
                   XDG_RUNTIME_DIR=str(runtime), GSETTINGS_BACKEND="dconf",
                   GDK_BACKEND="x11", GTK_A11Y="atspi")
        for key in ("DCONF_PROFILE", "IBUS_ADDRESS", "IBUS_ADDRESS_FILE",
                    "GSETTINGS_SCHEMA_DIR", "VIKEY_GUIDE_STEP", "VIKEY_PREVIEW_SETUP"):
            env.pop(key, None)
        command = ["xvfb-run", "-a", "dbus-run-session", "--", sys.executable,
                   __file__, "--session", os.path.abspath(sys.argv[1])]
        return subprocess.run(command, env=env).returncode


if __name__ == "__main__":
    raise SystemExit(main())
