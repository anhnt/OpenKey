#!/usr/bin/env python3
"""Memory over many openings of the keyboard (the idea of iOS D67 / VikeyMemoryTests on Android). iOS kept every
opening's views in a keyboard process it reused, until it killed the keyboard; Android's input method service keeps
one view tree and makes a new one only on a configuration change, so this checks that nothing grows: the keyboard is
opened and closed N times (with typing, the emoji keyboard and a rotation every 10 openings), after 10 openings that
load what loads once (the models' pages, the emoji index), and the app's Java heap and total PSS must stay within a
budget of the reading taken then. Needs the app's main screen open and Vikey selected.
Needs a DEBUG build (its receiver runs the GC before each reading and answers 7; it also turns Suggestions on, so the
strip is there for the key positions). Exit code = number of failures."""
import os, re, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from tap_type import type_text, sh, ime_top, layout
from livetest import find_field, clear_field, field_text

def meminfo():
    r = sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ez gc true")
    if "result=7" not in r: raise SystemExit("needs a DEBUG build of Vikey (no answer to the GC request): " + r.strip())
    time.sleep(1.0)
    x = sh("dumpsys meminfo app.vikey")
    pss = int(re.search(r"TOTAL PSS:\s+(\d+)", x).group(1)) if re.search(r"TOTAL PSS:\s+(\d+)", x) else int(re.search(r"TOTAL\s+(\d+)", x).group(1))
    heap = int(re.search(r"Java Heap:\s+(\d+)", x).group(1))
    views = int(re.search(r"Views:\s+(\d+)", x).group(1)) if re.search(r"Views:\s+(\d+)", x) else -1
    return pss, heap, views

def keyboard_up(): return "mInputShown=true" in sh("dumpsys input_method")
def hide():
    """Back hides the keyboard; only while it is up (otherwise Back would leave the app)."""
    if keyboard_up(): sh("input keyevent 4")
    time.sleep(0.6)

def main(n=40, budget_heap_kb=3000, budget_pss_kb=12000):
    rot = sh("settings get system accelerometer_rotation").strip(), sh("settings get system user_rotation").strip()
    try: run(n, budget_heap_kb, budget_pss_kb)
    finally:   # the rotation settings as they were, also after a failure
        for k, v in zip(("accelerometer_rotation", "user_rotation"), rot):
            if v and v != "null": sh("settings put system %s %s" % (k, v))
        sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ez autocap true >/dev/null")

def run(n, budget_heap_kb, budget_pss_kb):
    fx, fy = find_field()
    sh("input tap %d %d" % (fx, fy)); time.sleep(1.5)
    # the key positions below are those of a keyboard with the strip: turn it on (the typing check below verifies it)
    sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ez suggestions true >/dev/null"); time.sleep(0.5)
    top = ime_top(); L = layout()
    hide()

    def opening(i):
        # the app's list moves with the keyboard and rotations: find the field each time, so a tap never lands on a link
        fx, fy = find_field()
        sh("input tap %d %d" % (fx, fy)); time.sleep(0.9)
        if not keyboard_up(): raise SystemExit("the keyboard didn't open (opening %d)" % i)
        if i % 5 == 0:   # typing must really reach the field: wrong key positions would leave the keyboard idle
            clear_field(); sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ei lang 0 --ez letters true --ez autocap false >/dev/null")
            type_text("hello world ", top); time.sleep(0.5)
            got = field_text()
            if got != "hello world ": raise SystemExit("typing didn't reach the field (got %r): is the strip on?" % got)
            clear_field()
        if i % 7 == 0:
            ex, ey = L["\x10emoji"]; sh("input tap %d %d" % (ex, top + ey)); time.sleep(0.8)
        if i % 10 == 0:
            sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(1.5)
            sh("settings put system user_rotation 0"); time.sleep(1.5)
        hide()

    # 10 openings first: the models, the emoji index and the first rotation's view are loaded once and then stay
    for i in range(1, 11): opening(i)
    first = meminfo(); print("start   pss=%d KB heap=%d KB views=%d (after 10 openings)" % first)
    for i in range(11, n + 11):
        opening(i)
        if i % 10 == 0: print("open %2d pss=%d KB heap=%d KB views=%d" % ((i - 10,) + meminfo()))
    last = meminfo()
    fails = 0
    dh, dp = last[1] - first[1], last[0] - first[0]
    ok_h = dh <= budget_heap_kb; ok_p = dp <= budget_pss_kb
    fails += (not ok_h) + (not ok_p)
    print("%-4s Java heap after %d openings: %+d KB (budget %d)" % ("ok" if ok_h else "FAIL", n, dh, budget_heap_kb))
    print("%-4s total PSS after %d openings: %+d KB (budget %d)" % ("ok" if ok_p else "FAIL", n, dp, budget_pss_kb))
    sys.exit(fails)
if __name__ == "__main__": main(int(sys.argv[1]) if len(sys.argv) > 1 else 40)
