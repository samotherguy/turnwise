import AppKit

/// One modifier key, watched everywhere: hold it to talk, or tap it twice to keep listening until the next tap.
/// A modifier alone types nothing, so no app loses a shortcut. Needs the Accessibility permission.
@MainActor
final class Hotkey {
    enum Key: String, CaseIterable {
        case rightOption, rightCommand, function

        var name: String {
            switch self {
            case .rightOption: "Right Option (⌥)"
            case .rightCommand: "Right Command (⌘)"
            case .function: "Globe (fn)"
            }
        }
        var code: UInt16 { switch self { case .rightOption: 61; case .rightCommand: 54; case .function: 63 } }
        /// The bit that is on only while this very key is down; the plain flags don't tell left from right.
        var bit: UInt { switch self { case .rightOption: 0x40; case .rightCommand: 0x10; case .function: NSEvent.ModifierFlags.function.rawValue } }
    }

    var press: () -> Void = {}
    var release: () -> Void = {}
    /// Another key went down: with ours held, it's a shortcut or an accent and not dictation.
    var otherKey: (_ escape: Bool) -> Void = { _ in }
    /// Shift is down along with our key: this one is a fix.
    var shift: () -> Void = {}
    private var monitors: [Any] = []
    private var down = false

    func start() {
        stop()
        let types: NSEvent.EventTypeMask = [.flagsChanged, .keyDown]
        if let m = NSEvent.addGlobalMonitorForEvents(matching: types, handler: { [weak self] e in self?.handle(e) }) { monitors.append(m) }
        // The one above skips our own window.
        if let m = NSEvent.addLocalMonitorForEvents(matching: types, handler: { [weak self] e in self?.handle(e); return e }) { monitors.append(m) }
    }

    func stop() { monitors.forEach(NSEvent.removeMonitor); monitors = []; down = false }

    private func handle(_ e: NSEvent) {
        if e.type == .keyDown { return otherKey(e.keyCode == 53) }
        let key = DictationSettings.shared.hotkey
        defer { if down && e.modifierFlags.contains(.shift) { shift() } }
        guard e.keyCode == key.code else { return }
        let now = e.modifierFlags.rawValue & key.bit != 0
        guard now != down else { return }
        down = now
        if now { press() } else { release() }
    }
}
