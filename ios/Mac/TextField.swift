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
