import AppKit
import AVFoundation
import SwiftUI

/// Turnwise Dictation: hold a key, talk, and the text lands at your cursor. Lives in the menu bar, with no Dock icon.
@main
@MainActor
final class MacApp: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private var item: NSStatusItem!
    private var window: NSWindow?

    static func main() {
        let app = NSApplication.shared, delegate = MacApp()
        app.delegate = delegate
        app.run()
    }

    func applicationDidFinishLaunching(_ n: Notification) {
        #if DEBUG
        if DebugHooks.run() { return }
        #endif
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
        item.button?.image = NSImage(systemSymbolName: "waveform", accessibilityDescription: "Turnwise Dictation")
        let menu = NSMenu()
        menu.delegate = self
        item.menu = menu
        NSApp.mainMenu = editMenu()
        Dictation.shared.install()
        // Without a permission the key does nothing, so say so rather than sit silent.
        if !AXIsProcessTrusted() || AVCaptureDevice.authorizationStatus(for: .audio) != .authorized { settings() }
    }

    /// Never seen, but copy and paste in the settings window (and dictating into it) go through these.
    private func editMenu() -> NSMenu {
        let edit = NSMenu(title: "Edit")
        for (title, action, key) in [("Undo", Selector(("undo:")), "z"), ("Cut", #selector(NSText.cut), "x"), ("Copy", #selector(NSText.copy(_:)), "c"),
                                     ("Paste", #selector(NSText.paste), "v"), ("Select All", #selector(NSText.selectAll), "a")] {
            edit.addItem(withTitle: title, action: action, keyEquivalent: key)
        }
        let bar = NSMenu()
        bar.addItem(NSMenuItem())   // the app's own menu comes first
        bar.addItem(withTitle: "Edit", action: nil, keyEquivalent: "").submenu = edit
        return bar
    }

    func applicationShouldHandleReopen(_ app: NSApplication, hasVisibleWindows: Bool) -> Bool { settings(); return false }

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        let hint = menu.addItem(withTitle: "Hold \(DictationSettings.shared.hotkey.name) and talk", action: nil, keyEquivalent: "")
        hint.isEnabled = false
        menu.addItem(withTitle: "Hold Shift too, to change what's there", action: nil, keyEquivalent: "").isEnabled = false
        if !Dictation.shared.lessons.isEmpty {
            menu.addItem(.separator())
            menu.addItem(.sectionHeader(title: "Remember from your last fix?"))
            for l in Dictation.shared.lessons {
                let i = menu.addItem(withTitle: l.label, action: #selector(saveLesson), keyEquivalent: "")
                i.target = self
                i.representedObject = l
            }
        }
        if !Dictation.shared.recent.isEmpty {
            menu.addItem(.separator())
            menu.addItem(.sectionHeader(title: "Copy a recent one"))
            for text in Dictation.shared.recent {
                let i = menu.addItem(withTitle: text.count > 50 ? text.prefix(50) + "…" : text, action: #selector(copyRecent), keyEquivalent: "")
                i.target = self
                i.representedObject = text
            }
        }
        menu.addItem(.separator())
        menu.addItem(withTitle: "Settings…", action: #selector(settings), keyEquivalent: ",").target = self
        menu.addItem(withTitle: "Quit Turnwise Dictation", action: #selector(NSApplication.terminate), keyEquivalent: "q")
    }

    @objc private func saveLesson(_ sender: NSMenuItem) {
        if let l = sender.representedObject as? FixLesson { Dictation.shared.save(l) }
    }

    @objc private func copyRecent(_ sender: NSMenuItem) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(sender.representedObject as? String ?? "", forType: .string)
    }

    @objc private func settings() {
        if window == nil {
            let w = NSWindow(contentViewController: NSHostingController(rootView: SettingsView()))
            w.title = "Turnwise Dictation"
            w.styleMask = [.titled, .closable, .miniaturizable]
            w.isReleasedWhenClosed = false
            w.center()
            window = w
        }
        NSApp.activate()
        window?.makeKeyAndOrderFront(nil)
    }
}
