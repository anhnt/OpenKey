#import <Cocoa/Cocoa.h>
#import <objc/runtime.h>
#include "Engine.h"

extern "C" {
    void VikeyInit();
    void RequestNewSession();
    CGEventRef VikeyEventCallback(CGEventTapProxy, CGEventType, CGEventRef, void*);
}

extern int vPerformLayoutCompat;

static NSTextView* editor;
static bool spotlightVisible;
static NSString* spotlightWindowOwner = @"Spotlight";
static CGWindowLevel spotlightWindowLevel = CGWindowLevelForKey(kCGNormalWindowLevelKey);
static constexpr pid_t spotlightPID = 123;
static bool postedBackspace;

@interface FrontAppFixture : NSObject
@property(nonatomic, copy) NSString* bundleIdentifier;
@property(nonatomic) pid_t processIdentifier;
@end

@implementation FrontAppFixture
@end

// Supply a window list and deliver the core's events to an offscreen AppKit field.
// The test uses the real callback and engine, without installing a system event tap.
CFArrayRef CGWindowListCopyWindowInfo(CGWindowListOption, CGWindowID) {
    return (CFArrayRef)CFBridgingRetain(spotlightVisible ? @[@{
        (__bridge NSString*)kCGWindowOwnerName: spotlightWindowOwner,
        (__bridge NSString*)kCGWindowOwnerPID: @(spotlightPID),
        (__bridge NSString*)kCGWindowLayer: @(spotlightWindowLevel)
    }] : @[]);
}

static void insertText(NSString* text) {
    [editor insertText:text replacementRange:NSMakeRange(NSNotFound, 0)];
}

void CGEventTapPostEvent(CGEventTapProxy, CGEventRef event) {
    if (CGEventGetType(event) != kCGEventKeyDown) return;
    CGKeyCode key = (CGKeyCode)CGEventGetIntegerValueField(event, kCGKeyboardEventKeycode);
    if (key == KEY_DELETE) {
        postedBackspace = true;
        [editor deleteBackward:nil];
        return;
    }
    if (key == KEY_LEFT && (CGEventGetFlags(event) & kCGEventFlagMaskShift)) {
        [editor moveLeftAndModifySelection:nil];
        return;
    }
    UniChar text[20];
    UniCharCount count = 0;
    CGEventKeyboardGetUnicodeString(event, 20, &count, text);
    if (count > 0) {
        insertText([NSString stringWithCharacters:text length:count]);
    } else {
        fprintf(stderr, "Unexpected output key: %u\n", key);
        exit(2);
    }
}

static void typeKey(CGKeyCode key, NSString* text) {
    CGEventSourceRef source = CGEventSourceCreate(kCGEventSourceStateHIDSystemState);
    CGEventRef event = CGEventCreateKeyboardEvent(source, key, true);
    CGEventSetFlags(event, 0);
    if (VikeyEventCallback(nullptr, kCGEventKeyDown, event, nullptr)) insertText(text);
    CFRelease(event);
    CFRelease(source);
}

static bool checkRewrite(const char* name, bool spotlight, NSString* suffix, CGKeyCode rewriteKey,
                         NSString* literal, NSString* expected, bool expectBackspace = false) {
    spotlightVisible = spotlight;
    postedBackspace = false;
    editor.string = @"";
    RequestNewSession();
    if (rewriteKey == KEY_S) {
        typeKey(KEY_A, @"a");
    } else {
        typeKey(KEY_T, @"t");
        typeKey(KEY_E, @"e");
    }
    if (suffix.length > 0) {
        NSUInteger start = editor.string.length;
        insertText(suffix);
        editor.selectedRange = NSMakeRange(start, suffix.length);
    }
    typeKey(rewriteKey, literal);

    NSRange expectedCaret = NSMakeRange(expected.length, 0);
    bool passed = [editor.string isEqualToString:expected] && NSEqualRanges(editor.selectedRange, expectedCaret)
        && postedBackspace == expectBackspace;
    printf("%s %s: expected '%s' at %s, got '%s' at %s, Backspace expected=%d actual=%d\n",
           passed ? "PASS" : "FAIL", name, expected.UTF8String, NSStringFromRange(expectedCaret).UTF8String,
           editor.string.UTF8String, NSStringFromRange(editor.selectedRange).UTF8String, expectBackspace, postedBackspace);
    return passed;
}

int main() {
    @autoreleasepool {
        [NSApplication sharedApplication];
        editor = [[NSTextView alloc] initWithFrame:NSMakeRect(0, 0, 400, 36)];
        FrontAppFixture* frontApp = [FrontAppFixture new];
        frontApp.bundleIdentifier = @"com.apple.TextEdit";
        Method frontmost = class_getInstanceMethod(NSWorkspace.class, @selector(frontmostApplication));
        method_setImplementation(frontmost, imp_implementationWithBlock(^id(NSWorkspace* workspace) {
            return frontApp;
        }));
        FrontAppFixture* spotlightApp = [FrontAppFixture new];
        spotlightApp.bundleIdentifier = @"com.apple.Spotlight";
        spotlightApp.processIdentifier = spotlightPID;
        Method running = class_getClassMethod(NSRunningApplication.class, @selector(runningApplicationsWithBundleIdentifier:));
        method_setImplementation(running, imp_implementationWithBlock(^NSArray*(id cls, NSString* bundleIdentifier) {
            return [bundleIdentifier isEqualToString:spotlightApp.bundleIdentifier] ? @[spotlightApp] : @[];
        }));
        VikeyInit();
        vLanguage = 1;
        vTelexStyle = 0;
        vPerformLayoutCompat = 0;
        vOtherLanguage = 0;
        vAutoSwitchByTyping = 0;

        vFixRecommendBrowser = 1;
        bool passed = checkRewrite("Spotlight with a selected suggestion (ter)", true, @"rminal", KEY_R, @"r", @"tẻ");
        passed &= checkRewrite("Spotlight with a selected suggestion (as)", true, @" — Apple Accounts", KEY_S, @"s", @"á");
        passed &= checkRewrite("Spotlight with a selected suggestion (tee)", true, @"rminal", KEY_E, @"e", @"tê");
        passed &= checkRewrite("Spotlight without a suggestion (tee)", true, @"", KEY_E, @"e", @"tê");
        passed &= checkRewrite("Ordinary app with its autocomplete workaround (tee)", false, @"", KEY_E, @"e", @"tê", true);
        spotlightWindowOwner = @"Localized Spotlight";
        spotlightWindowLevel = 23;   // The overlay observed on macOS 26.
        passed &= checkRewrite("Spotlight window with a different owner name (tee)", true, @"rminal", KEY_E, @"e", @"tê");
        spotlightWindowLevel = CGWindowLevelForKey(kCGStatusWindowLevelKey);
        passed &= checkRewrite("Ordinary app with a Spotlight status item (tee)", true, @"", KEY_E, @"e", @"tê", true);
        vFixRecommendBrowser = 0;
        passed &= checkRewrite("Ordinary app without its autocomplete workaround", false, @"", KEY_R, @"r", @"tẻ", true);
        frontApp.bundleIdentifier = @"com.apple.Spotlight";
        passed &= checkRewrite("Frontmost Spotlight with a selected suggestion", false, @"n", KEY_S, @"s", @"á");
        return passed ? 0 : 1;
    }
}
