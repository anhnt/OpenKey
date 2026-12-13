#!/usr/bin/env python3
"""Types text on the Vikey Android keyboard by tapping keys through adb (the real touch path).
Usage: tap_type.py [--top PX] "text"   — letters, digits via the 123 layer, space, '\n' return, '\b' backspace, '\x01' = VI/EN key, '\x02' = Esc-like reset (taps the field).
Geometry mirrors KeyboardView.kt (402 dp base). Reads the IME window top from dumpsys unless --top is given."""
import subprocess, sys, re, time
W, DENS = 1080, 2.625
def sh(cmd): return subprocess.run(["adb", "shell", cmd], capture_output=True, text=True).stdout
def ime_top(fallback=1655):
    out = sh("dumpsys window windows")
    m = re.search(r"InputMethod\}.*?frame=\[0,(\d+)\]\[1080,2400\]", out, re.S)
    return int(m.group(1)) if m else fallback
def layout(bar_on=True, globe=True):
    """Key centres in px, relative to the IME window's top. Mirrors KeyboardView.layoutKeys (iOS 26.5 geometry in dp:
    the side margin and gaps fixed, function keys growing with the width; the VI/EN element in the strip's corner when
    the strip is on)."""
    d = DENS; Wd = W / d
    def lerp(a, b): return a + (Wd - 402) * (b - a) / 38
    side = 6.67; gap = 6; key = (Wd - 2 * side - 9 * gap) / 10
    top = (11 + 44 - 3) if bar_on else 11; pitch = 54; keyH = 43
    rows = {}
    def y(r): return (top + r * pitch + keyH / 2) * d
    def pt(x, r): return (x * d, y(r))
    for i, c in enumerate("qwertyuiop"): rows[c] = pt(side + i * (key + gap) + key / 2, 0)
    x0 = side + (key + gap) / 2
    for i, c in enumerate("asdfghjkl"): rows[c] = pt(x0 + i * (key + gap) + key / 2, 1)
    fn = lerp(45.5, 50.17)
    rows["\x10shift"] = pt(side + fn / 2, 2); rows["\b"] = pt(Wd - side - fn / 2, 2)
    x0 = side + (key + gap) * 1.5
    for i, c in enumerate("zxcvbnm"): rows[c] = pt(x0 + i * (key + gap) + key / 2, 2)
    small = lerp(43.33, 48); ret = lerp(93, 102.33)
    names = ["\x10layer", "\x10emoji"] + (["\x10globe"] if globe else [])
    if not bar_on: names.append("\x01")
    x = side
    for n in names: rows[n] = pt(x + small / 2, 3); x += small + gap
    if bar_on: rows["\x01"] = ((side + 25) * d, (side + 19) * d)   # the corner element (LANG_TOP_W 50, PILL_H 38)
    rows[" "] = pt((x + Wd - side - ret - gap) / 2, 3); rows["\n"] = pt(Wd - side - ret / 2, 3)
    # number layer: row0 digits, row2 .,?!' five wide keys between the function keys
    for i, c in enumerate("1234567890"): rows["#" + c] = pt(side + i * (key + gap) + key / 2, 0)
    for i, c in enumerate("-/:;()$&@\""): rows["#" + c] = pt(side + i * (key + gap) + key / 2, 1)
    left = side + fn + gap * 2.5; right = Wd - side - fn - gap * 2.5; w = (right - left - 4 * gap) / 5
    for i, c in enumerate(".,?!'"): rows["#" + c] = pt(left + i * (w + gap) + w / 2, 2)
    rows["\x10sym"] = pt(side + fn / 2, 2)   # #+= on the numbers layer (123 on the symbols layer)
    for i, c in enumerate("[]{}#%^*+="): rows["@" + c] = pt(side + i * (key + gap) + key / 2, 0)
    for i, c in enumerate("_\\|~<>€£¥•"): rows["@" + c] = pt(side + i * (key + gap) + key / 2, 1)
    # the strip's three cells (right of the corner element, centred on it)
    bx = side + 50 + 8; bw = (Wd - side - bx) / 3; by = side + 19
    for i in range(3): rows["\x10cell%d" % i] = ((bx + bw * (i + 0.5)) * d, by * d)
    return rows
# long-press alternates (KeyboardView.alternateTable): accented letter -> (base key, index)
ALT_TABLE = {"a": "aăâáàảãạ", "e": "eêéèẻẽẹ", "o": "oôơóòỏõọ", "u": "uưúùủũụ", "i": "iíìỉĩị", "y": "yýỳỷỹỵ", "d": "dđ"}
ALT = {c: (base, i) for base, s in ALT_TABLE.items() for i, c in enumerate(s) if i > 0}
def alternate_tap(base, index, top, L, d=DENS):
    """Hold the base key, slide to the alternate, lift (the view's own 450 ms hold timer shows the strip)."""
    kx, ky = L[base]; key_w = (W - 2 * 6.67 * d - 9 * 6 * d) / 10
    left = kx - key_w / 2; w = 34 * d; n = len(ALT_TABLE[base]); total = n * w + 8 * d
    x = max(2 * d, min(left - 4 * d, W - 2 * d - total))
    ax = x + 4 * d + index * w + w / 2; ay = ky - 43 * d / 2 - 46 * d - 6 * d + 23 * d
    sh("input motionevent DOWN %d %d" % (kx, top + ky)); time.sleep(0.65)
    sh("input motionevent MOVE %d %d" % (ax, top + ay)); time.sleep(0.1)
    sh("input motionevent UP %d %d" % (ax, top + ay)); time.sleep(0.1)
def type_text(text, top=None, bar_on=True, delay=0.06):
    top = top or ime_top(); L = layout(bar_on); cmds = []; layer = "abc"
    for ch in text:
        low = ch.lower()
        if ch in "\n\b ":   # Return, Delete and Space are on every page; Return and Space go back to ABC (like iOS)
            cmds.append((ch, L[ch]))
            if ch != "\b":
                layer = "abc"
            continue
        if low in L and not (ch.isdigit()):
            if layer != "abc": cmds.append(("\x10layer", L["\x10layer"])); layer = "abc"
            if ch.isupper(): cmds.append(("shift", L["\x10shift"]))
            cmds.append((ch, L[low]))
        elif "#" + ch in L:
            if layer == "abc": cmds.append(("\x10layer", L["\x10layer"])); layer = "123"
            elif layer == "sym": cmds.append(("\x10sym", L["\x10sym"])); layer = "123"
            cmds.append((ch, L["#" + ch]))
        elif "@" + ch in L:
            if layer == "abc": cmds.append(("\x10layer", L["\x10layer"])); layer = "123"
            if layer == "123": cmds.append(("\x10sym", L["\x10sym"])); layer = "sym"
            cmds.append((ch, L["@" + ch]))
        elif ch in ALT:   # long-press alternates are on the letters
            if layer != "abc":
                cmds.append(("\x10layer", L["\x10layer"])); layer = "abc"
            cmds.append(("alt", ALT[ch]))
        else: raise SystemExit("no key for %r" % ch)
        if ch == " ": layer = "abc"   # space returns to letters (like iOS)
        if ch in ".,?!'" and layer == "123" and ch == "'": layer = "abc"
    if layer != "abc":   # each call starts on the letters: end there too
        cmds.append(("\x10layer", L["\x10layer"]))
    batch = []
    def flush():
        if batch: sh("; ".join("input tap %d %d; sleep %.2f" % (x, top + y, w) for x, y, w in batch)); batch.clear()
    for name, v in cmds:
        if name == "alt": flush(); alternate_tap(v[0], v[1], top, L)
        # two Shift taps within 0.35 s are Caps Lock, as on iOS: a capital per Shift needs the taps further apart
        else: batch.append((v[0], v[1], 0.4 if name == "shift" else delay))
    flush()
if __name__ == "__main__":
    a = sys.argv[1:]; top = None
    if a and a[0] == "--top": top = int(a[1]); a = a[2:]
    type_text(a[0].encode().decode("unicode_escape"), top)
