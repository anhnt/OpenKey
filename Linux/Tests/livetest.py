#!/usr/bin/env python3
"""Live typing test on Linux: types each case into a GTK text entry (X11/XWayland) with xdotool while the
Vikey IBus engine is active, reads the text back, compares. Cases: Windows/Tests/cases.tsv (shared with Windows)
then Linux/Tests/cases-linux.tsv (the Mac core's later decisions and the emoji command).
A case may set settings first ({set:TelexStyle=1}, put back after the case) and may name the language it must end in
(a 5th column, vi or en). The test window's X11 class is VikeyLiveTest ({set:ExcludedApps=VikeyLiveTest}).
usage: GDK_BACKEND=x11 python3 Linux/Tests/livetest.py [cases.tsv ...]
needs: xdotool, ibus running with vikey as the current engine (ibus engine vikey), python3-gi."""
import gi, sys, os, subprocess, time, json
gi.require_version('Gtk', '4.0'); from gi.repository import Gtk, GLib
HERE = os.path.dirname(os.path.abspath(__file__))
cases = sys.argv[1:] or [os.path.join(HERE, '..', '..', 'Windows', 'Tests', 'cases.tsv'), os.path.join(HERE, 'cases-linux.tsv')]
SET = os.path.expanduser('~/.config/vikey/settings.json')
CMD = os.path.expanduser('~/.config/vikey/command')
def set_lang(vi):
    os.makedirs(os.path.dirname(CMD), exist_ok=True)
    open(CMD + '.tmp', 'w').write('lang %s quiet\n' % ('vi' if vi else 'en')); os.replace(CMD + '.tmp', CMD)   # the engine consumes the command file
    for _ in range(40):
        time.sleep(0.05)
        if not os.path.exists(CMD): break
    time.sleep(0.15)
def xdo(*a): subprocess.run(['xdotool', *a], check=False)
# the shared Windows cases name keys their way: {num1} {add} {home} (KP_1 types 1 only with Num Lock on: numlockx on)
WIN_KEYS = {**{'num%d' % d: 'KP_%d' % d for d in range(10)}, 'add': 'KP_Add', 'subtract': 'KP_Subtract', 'multiply': 'KP_Multiply',
            'divide': 'KP_Divide', 'decimal': 'KP_Decimal', 'home': 'Home', 'end': 'End', 'left': 'Left', 'right': 'Right'}
def read_settings():
    try: return json.load(open(SET, encoding='utf-8'))
    except Exception: return {}
def write_settings(d):
    open(SET + '.lt', 'w', encoding='utf-8').write(json.dumps(d, ensure_ascii=False, indent=1)); os.replace(SET + '.lt', SET)
    time.sleep(0.6)   # the engine reloads on the file monitor (and a 1 s poll)
_saved = {}   # settings a case changed: key -> the value before (None: it wasn't there)
def set_setting(key, value):
    d = read_settings()
    if key not in _saved: _saved[key] = d.get(key)
    d[key] = int(value) if value.lstrip('-').isdigit() else value
    write_settings(d)
def restore_settings():
    if not _saved: return
    d = read_settings()
    for k, v in _saved.items():
        if v is None: d.pop(k, None)
        else: d[k] = v
    _saved.clear(); write_settings(d)
GLib.set_prgname('VikeyLiveTest')   # the window's X11 class, for the excluded-app and per-app cases
subprocess.run(['ibus', 'engine', 'vikey'], check=False); time.sleep(0.8)   # IBus drops the global engine when the last client goes away
class App(Gtk.Application):
    def __init__(self): super().__init__(application_id='app.vikey.LiveTest'); self.results = []
    def do_activate(self):
        self.win = Gtk.ApplicationWindow(application=self, title='VikeyLiveTest'); self.win.set_default_size(600, 120)
        self.entry = Gtk.Entry(); self.win.set_child(self.entry); self.win.present()
        GLib.timeout_add(800, self.run_cases)
    def run_cases(self):
        xdo('search', '--sync', '--name', 'VikeyLiveTest', 'windowraise'); time.sleep(0.3)
        xdo('search', '--sync', '--name', 'VikeyLiveTest', 'mousemove', '--window', '%1', '300', '60', 'click', '1'); time.sleep(0.5)   # a real click gives the window the focus under mutter
        self.entry.grab_focus()   # the click alone left the entry without the keyboard focus: the smoke keys then landed in the first case
        for _ in range(10): time.sleep(0.05); GLib.MainContext.default().iteration(False)
        xdo('type', '--delay', '30', 'ok')
        for _ in range(60):   # the first keys can take a moment to arrive: wait for them, so they can't land in the first case
            time.sleep(0.05)
            while GLib.MainContext.default().iteration(False): pass
            if self.entry.get_text() == 'ok': break
        print('smoke: entry has', repr(self.entry.get_text()), 'focus', self.entry.has_focus(), flush=True)
        xdo('key', 'space'); time.sleep(0.3)
        total = fails = 0
        for line in (l for c in cases for l in open(c, encoding='utf-8')):
            if not line.strip() or line.startswith('#'): continue
            cols = line.rstrip('\n').split('\t'); name, start, keys, expected = cols[:4]; lang_after = cols[4] if len(cols) > 4 and cols[4] else None
            total += 1
            self.entry.set_text(''); self.entry.grab_focus()
            xdo('key', '--clearmodifiers', 'Escape'); time.sleep(0.15)
            while GLib.MainContext.default().iteration(False): pass     # deliver the Esc to IBus now (the engine must see it before the language command)
            time.sleep(0.3)
            while keys.startswith('{set:'):                              # settings for this case, before it starts
                e = keys.index('}'); k, v = keys[5:e].split('=', 1); set_setting(k, v); keys = keys[e+1:]
            set_lang(start == 'vi')                                      # a fresh session, so the first word is a whole word
            # xdotool cannot type non-ASCII through IBus (its keymap trick is undone before the engine forwards the key): type the Telex keys instead
            keys = keys.replace('tô thí', 'too this')
            i = 0
            while i < len(keys):
                c = keys[i]
                if c == '\\' and i + 1 < len(keys): d = keys[i+1]; xdo('key', {'b': 'BackSpace', 'n': 'Return', 't': 'Tab'}.get(d, d)); i += 2; continue
                if keys.startswith('{cmd:', i):   # a command to the engine (e.g. the emoji picker's choice)
                    time.sleep(0.4)
                    while GLib.MainContext.default().iteration(False): pass   # the keys typed so far reach the engine first
                    time.sleep(0.3)
                    e = keys.index('}', i); open(CMD + '.tmp', 'w').write(keys[i+5:e] + '\n'); os.replace(CMD + '.tmp', CMD); time.sleep(0.6); i = e + 1; continue
                if c == '{':
                    e = keys.index('}', i); cmd = keys[i+1:e]
                    if cmd.startswith(('down:', 'up:')): cmd = ('keydown ' if cmd.startswith('down:') else 'keyup ') + cmd.split(':', 1)[1]   # the Windows cases' {down:alt}
                    cmd = WIN_KEYS.get(cmd, cmd)
                    if cmd.startswith(('keydown ', 'keyup ')): xdo(*cmd.split())   # a key held across others: {keydown alt}zz{keyup alt}
                    elif cmd == 'caps': xdo('key', 'Caps_Lock')   # --clearmodifiers would toggle Caps Lock back
                    else: xdo('key', '--clearmodifiers', cmd)
                    time.sleep(0.3); i = e + 1; continue
                if c == ' ': xdo('key', 'space')
                else: xdo('type', '--delay', '25', c)
                i += 1
            time.sleep(0.5)
            while GLib.MainContext.default().iteration(False): pass
            got = self.entry.get_text(); ok = got == expected
            lang = None
            if lang_after:
                time.sleep(0.3); lang = 'vi' if read_settings().get('InputMethod', 1) else 'en'; ok = ok and lang == lang_after
            if not ok: fails += 1
            print(f"{'ok  ' if ok else 'FAIL'} {name}: got {got!r}{' (' + lang + ')' if lang else ''} expected {expected!r}{' (' + lang_after + ')' if lang_after else ''}", flush=True)
            restore_settings()
            time.sleep(0.3)   # an Esc in the middle of a word puts its keys back: let that land before the next case clears the entry
            while GLib.MainContext.default().iteration(False): pass
            xdo('key', 'Escape')
        print(f"{total - fails}/{total} passed", flush=True)
        self.quit(); os._exit(0 if fails == 0 else 1)
App().run(None)
