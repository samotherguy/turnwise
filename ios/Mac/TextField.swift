import AppKit
import ApplicationServices
import Carbon.HIToolbox

/// The text box you are in, in whatever app is in front: what comes before the cursor, and putting text there.
@MainActor
enum FocusedField {
    /// Password boxes, and anything else that has asked macOS to keep typing private.
    static var secret: Bool { IsSecureEventInputEnabled() }

    static func context() -> FieldContext {
        var c = FieldContext()
        let app = NSWorkspace.shared.frontmostApplication?.bundleIdentifier ?? ""
        if ["com.apple.MobileSMS", "net.whatsapp.WhatsApp", "com.tinyspeck.slackmacgap", "com.hnc.Discord", "ru.keepcoder.Telegram",
            "org.whispersystems.signal-desktop", "com.microsoft.teams2"].contains(app) { c.field = "message" }
        guard let box: AXUIElement = value(AXUIElementCreateSystemWide(), kAXFocusedUIElementAttribute) else { return c }
        if value(box, kAXSubroleAttribute) == (kAXSearchFieldSubrole as String) { c.field = "search" }
        guard let r: AXValue = value(box, kAXSelectedTextRangeAttribute) else { return c }
        var sel = CFRange()
        guard AXValueGetValue(r, .cfRange, &sel), sel.location > 0 else { return c }
        // Only the last stretch is asked for: a whole document could be megabytes.
        let n = min(sel.location, 400)
        var want = CFRange(location: sel.location - n, length: n)
        var out: CFTypeRef?
        if let v = AXValueCreate(.cfRange, &want),
           AXUIElementCopyParameterizedAttributeValue(box, kAXStringForRangeParameterizedAttribute as CFString, v, &out) == .success,
           let s = out as? String {
            c.before = s
        } else if let all: String = value(box, kAXValueAttribute) {
            c.before = String((all as NSString).substring(to: min(sel.location, (all as NSString).length)).suffix(400))
        }
        return c
    }

    /// The text a fix works on, and where it is.
    struct Region {
        let text: String
        fileprivate let box: AXUIElement
        fileprivate let range: CFRange
    }

    /// What you have selected; or `last`, what was just dictated, if the cursor is still at its end; or else the
    /// whole box (the paragraph you are in, when it is long).
    /// Nil if the app doesn't show its text to other apps, or there is none.
    static func region(last: String) -> Region? {
        guard !secret, let box: AXUIElement = value(AXUIElementCreateSystemWide(), kAXFocusedUIElementAttribute),
              let all: String = value(box, kAXValueAttribute), let r: AXValue = value(box, kAXSelectedTextRangeAttribute) else { return nil }
        let s = all as NSString
        var sel = CFRange()
        guard AXValueGetValue(r, .cfRange, &sel), sel.location >= 0, sel.location + sel.length <= s.length else { return nil }
        if sel.length == 0 {
            let before = s.substring(to: sel.location), after = s.substring(from: sel.location)
            let (b, a) = FixRegion.pick(before: before, after: after)
            let written = !last.isEmpty && before.hasSuffix(last)
            let start = written ? last.utf16.count : String(before.suffix(b)).utf16.count
            sel = CFRange(location: sel.location - start, length: start + (written ? 0 : String(after.prefix(a)).utf16.count))
        }
        let text = s.substring(with: NSRange(location: sel.location, length: sel.length))
        return text.allSatisfy(\.isWhitespace) ? nil : Region(text: text, box: box, range: sel)
    }

    /// Swaps `fixed` in for the region. False, with nothing typed, if you have moved on or the text has changed.
    static func replace(_ region: Region, with fixed: String) async -> Bool {
        var range = region.range
        guard let now: AXUIElement = value(AXUIElementCreateSystemWide(), kAXFocusedUIElementAttribute), CFEqual(now, region.box),
              let all: String = value(now, kAXValueAttribute), range.location + range.length <= (all as NSString).length,
              (all as NSString).substring(with: NSRange(location: range.location, length: range.length)) == region.text,
              let v = AXValueCreate(.cfRange, &range),
              AXUIElementSetAttributeValue(now, kAXSelectedTextRangeAttribute as CFString, v) == .success else { return false }
        try? await Task.sleep(for: .milliseconds(80))
        // Some apps say yes and don't move the selection; pasting then would add the text instead of replacing it.
        var got = CFRange()
        guard let r: AXValue = value(now, kAXSelectedTextRangeAttribute), AXValueGetValue(r, .cfRange, &got),
              got.location == range.location, got.length == range.length else { return false }
        type(FixRegion.fit(region.text, fixed))
        return true
    }

    /// Apps built on Electron (Slack, VS Code) show their text to other apps only once asked.
    static func wake() {
        guard let app = NSWorkspace.shared.frontmostApplication else { return }
        AXUIElementSetAttributeValue(AXUIElementCreateApplication(app.processIdentifier), "AXManualAccessibility" as CFString, kCFBooleanTrue)
    }

    #if DEBUG
    static func select(_ range: CFRange) {
        var r = range
        if let box: AXUIElement = value(AXUIElementCreateSystemWide(), kAXFocusedUIElementAttribute), let v = AXValueCreate(.cfRange, &r) {
            AXUIElementSetAttributeValue(box, kAXSelectedTextRangeAttribute as CFString, v)
        }
    }
    #endif

    private static func value<T>(_ e: AXUIElement, _ name: String) -> T? {
        AXUIElementSetMessagingTimeout(e, 0.3)   // a stuck app must not hold up the microphone
        var v: CFTypeRef?
        guard AXUIElementCopyAttributeValue(e, name as CFString, &v) == .success else { return nil }
        return v as? T
    }

    /// Pastes `text` at the cursor, then puts back what was on the clipboard.
    /// ponytail: V is found by its place on the keyboard, so Dvorak-style layouts without a QWERTY ⌘ would need a lookup.
    static func type(_ text: String) {
        let board = NSPasteboard.general
        let old = (board.pasteboardItems ?? []).map { item in
            item.types.reduce(into: [NSPasteboard.PasteboardType: Data]()) { $0[$1] = item.data(forType: $1) }
        }
        board.clearContents()
        board.setString(text, forType: .string)
        // Asks clipboard managers not to keep it.
        board.setData(Data(), forType: .init("org.nspasteboard.TransientType"))
        let mine = board.changeCount
        for down in [true, false] {
            let e = CGEvent(keyboardEventSource: CGEventSource(stateID: .privateState), virtualKey: CGKeyCode(kVK_ANSI_V), keyDown: down)
            e?.flags = .maskCommand
            e?.post(tap: .cghidEventTap)
        }
        Task {
            try? await Task.sleep(for: .milliseconds(700))   // the app reads the clipboard a moment after ⌘V
            guard board.changeCount == mine else { return }
            board.clearContents()
            board.writeObjects(old.map { saved in
                let item = NSPasteboardItem()
                saved.forEach { item.setData($1, forType: $0) }
                return item
            })
        }
    }
}
