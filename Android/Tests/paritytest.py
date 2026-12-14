#!/usr/bin/env python3
"""Live checks for the iOS keyboard behaviours on Android, through the real touch path (ports of
iOS/Tests/KeyboardSystemParityTests, KeyboardPerformanceTests, SuggestLMTests and AIAssistFlowTests cases):
punctuation snapping back, smart dashes, contractions, capitals, the personal dictionary's shortcuts, the strip,
next words after a space, the 123 page going back to ABC with the capital, slips read with the sentence (D63), key
areas that follow the sentence mid-word (D65, D66) and space just above the bar after a finished word.
Needs a DEBUG build, the Vikey IME selected, the app's main screen open, and a personal-dictionary entry
omw -> "On my way!":
  adb shell content insert --uri content://user_dictionary/words --bind word:s:"On my way!" --bind shortcut:s:omw \\
      --bind frequency:i:250 --bind locale:s:en_US --bind appid:i:0
Exit code = number of failures."""
import os, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from tap_type import type_text, sh, ime_top, layout, DENS
from livetest import field_text, find_field, clear_field

L = layout()
def tap(x, y): return ("tap", x, y)
def cell(i): return ("cell", i)
SELECT5 = ("select5",)   # select the 5 characters before the cursor, from the app's side
def between(a, b, share=0.5, dy=0.0):
    """A touch `share` of the way from key a's centre to key b's, `dy` dp lower."""
    (ax, ay), (bx, by) = L[a], L[b]
    return tap(ax + (bx - ax) * share, ay + (by - ay) * share + dy * DENS)
def below(letter, dy=3.0):
    """Just under a bottom-row letter, between it and the space bar."""
    x, y = L[letter]
    return tap(x, y + (43 / 2 + dy) * DENS)
def slip(letter, toward, share):
    (ax, ay), (bx, by) = L[letter], L[toward]
    return tap(ax + (bx - ax) * share, ay + (by - ay) * share)

CASES = [  # name, language (0 EN / 1 VI), autocap, steps (text to type, or a tap), expected
    ("snap_period",     0, False, ["this ."], "this."),
    ("snap_comma",      0, False, ["well ,"], "well,"),
    ("snap_close_paren",0, False, ["(ok )"], "(ok)"),
    ("snap_after_switch",1, False, ["booj source vaay ?"], "bộ source vây?"),   # the snap-back's delete isn't a Backspace undo
    ("no_snap_open",    0, False, ["a ("], "a ("),
    ("emoticon_stays_D59", 0, False, ["haha :) "], "haha :) "),
    ("colon_stays_D59", 0, False, ["hello : "], "hello : "),
    ("smart_dash",      0, False, ["a--b"], "a—b"),
    ("lets_capital",    0, False, ["Lets "], "Let's "),
    ("lets_lower",      0, False, ["she lets "], "she lets "),
    ("wont",            0, False, ["wont "], "won't "),
    ("cap_after_quote", 0, True,  ['go." then '], 'Go." Then '),
    ("cap_after_dot_123", 0, True, ["ok. build "], "Ok. Build "),            # the . from the 123 page, then space on 123: ABC with the capital
    ("cap_after_dot_123_vi", 1, True, ["ok. build "], "Ok. Build "),
    ("return_123_capital", 0, True, ["hi1\nnext"], "Hi1\nNext"),              # Return on 123: a new line on ABC, with its capital
    ("shortcut",        0, False, ["omw "], "On my way! "),
    ("shortcut_undo",   0, False, ["omw \b"], "omw"),
    ("shortcut_vi",     1, False, ["omw "], "On my way! "),
    ("strip_pick",      0, False, ["teh", cell(1)], "the "),                   # picks on lift
    ("delete_selection",0, False, ["hello world", SELECT5, "\b"], "hello "),
    ("dash_selection",  0, False, ["a-hello", SELECT5, "-"], "a—"),           # the smart dash's own delete leaves the selection to the typed dash
    # next words after a space (SuggestLM, NextWords), picked from the strip
    ("next_word_vi",    1, False, ["camr own ", cell(0)], "cảm ơn bạn "),
    ("next_word_en",    0, False, ["thank ", cell(0)], "thank you "),
    # D63: "rhonk", the r and o tapped near t and i: think
    ("slip_two_keys_D63", 0, False, ["I ", slip("r", "t", 0.35), "h", slip("o", "i", 0.35), "nk "], "I think "),
    ("real_word_stays_D63", 0, False, ["It is very ", slip("h", "j", 0.3), "it "], "It is very hit "),
    # D65: a third of the way from u to i, low on the key, after "I want to th": the sentence says "think"
    ("midword_follows_sentence_D65", 0, False, ["I want to th", between("u", "i", 0.33, 14)], "I want to thi"),
    # D66: halfway between u and i after "th": "mùa th" goes on with u, "kỳ th" with i
    ("vi_midword_mua_D66", 1, False, ["muaf th", between("u", "i")], "mùa thu"),
    ("vi_midword_ky_D66",  1, False, ["kyf th", between("u", "i")], "kỳ thi"),
    # space just above the bar after a finished word (Tony: "thanknyou"); a word that goes on keeps the letter
    ("space_above_bar",  0, False, ["thank", below("n"), "you"], "thank you"),
    ("letter_above_bar", 0, False, ["tha", below("n")], "than"),
]

def main():
    fx, fy = find_field()
    sh("input tap %d %d" % (fx, fy)); time.sleep(1.5)
    top = ime_top(); fails = 0
    for name, lang, cap, steps, want in CASES:
        sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ez autocap %s >/dev/null" % ("true" if cap else "false"))
        clear_field()
        sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ei lang %d --ez letters true >/dev/null" % lang); time.sleep(0.4)
        for st in steps:
            if isinstance(st, str): type_text(st, top); time.sleep(0.25)
            elif st[0] == "tap": time.sleep(0.3); sh("input tap %d %d" % (st[1], top + st[2])); time.sleep(0.3)
            elif st[0] == "cell": time.sleep(0.5); x, y = L["\x10cell%d" % st[1]]; sh("input tap %d %d" % (x, top + y)); time.sleep(0.4)
            elif st[0] == "select5": sh("; ".join(["input keycombination -t 200 59 21; sleep 0.3"] * 5)); time.sleep(0.5)   # Shift+Left
        time.sleep(0.6)
        got = field_text(); ok = got == want; fails += not ok
        print("%-4s %-30s got=%r expected=%r" % ("ok" if ok else "FAIL", name, got, want))
    sh("am broadcast -a app.vikey.DEBUG -p app.vikey --ez autocap true >/dev/null")
    print("%d/%d passed" % (len(CASES) - fails, len(CASES))); sys.exit(fails)
if __name__ == "__main__": main()
