import Foundation
#if canImport(UIKit)
import UIKit
#endif

/// The keyboard's Fix button, the iPhone half. The keyboard can't load the shared Kotlin code, so this mirrors
/// android/shared/.../DictationFix.kt (FixRegion, FixMemory); keep the two the same.
enum FixRegion {
    static let max = 3000

    /// -> how many characters before and after the cursor Fix covers: the whole box, or the paragraph when long.
    static func pick(before: String, after: String) -> (Int, Int) {
        if before.count + after.count <= max { return (before.count, after.count) }
        let start = before.lastIndex(of: "\n").map { before.distance(from: before.startIndex, to: $0) + 1 } ?? 0
        let end = after.firstIndex(of: "\n").map { after.distance(from: after.startIndex, to: $0) } ?? after.count
        let b = min(before.count - start, max / 2)
        return (b, min(end, max - b))
    }

    /// `fixed` with the spaces and line breaks `original` had at either end.
    static func fit(_ original: String, _ fixed: String) -> String {
        let lead = String(original.prefix { $0.isWhitespace })
        let trail = original.allSatisfy(\.isWhitespace) ? "" : String(original.reversed().prefix { $0.isWhitespace }.reversed())
        return lead + fixed.trimmingCharacters(in: .whitespacesAndNewlines) + trail
    }
}

struct FixMemory {
    static let idle: TimeInterval = 30 * 60
    /// What the keyboard last typed or fixed, as it should read.
    private(set) var typed = ""
    private var lastAt = Date.distantPast
    /// The text from before the last fix, and what the fix typed, for Undo fix.
    var undo: (original: String, fixed: String)?

    mutating func add(_ text: String, before: String, now: Date = Date()) {
        // iOS shows a keyboard only part of the text, so it continues if what it sees ends with, or is the end of, it.
        let same = !typed.isEmpty && !before.isEmpty && (before.hasSuffix(typed) || typed.hasSuffix(before))
        typed = same && now.timeIntervalSince(lastAt) < Self.idle ? typed + text : text
        lastAt = now
        undo = nil
    }

    mutating func settled(_ text: String, now: Date = Date()) { typed = text; lastAt = now }
    mutating func clear() { typed = ""; undo = nil }

    /// What it typed, if the box no longer has it word for word: something to learn from.
    func edited(box: String, now: Date = Date()) -> String? {
        let t = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty, now.timeIntervalSince(lastAt) < Self.idle, !box.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !box.contains(t) else { return nil }
        return t
    }
}

/// Something a Fix suggested remembering (same fields as the server's lessons and Kotlin's Lesson).
struct FixLesson: Codable, Hashable {
    var kind: String
    var heard = ""
    var word = ""
    var everywhere = false
    var rule = ""

    var label: String {
        if kind == "rule" { return "Save rule: \(rule)" }
        return everywhere && !heard.isEmpty ? "Save: \(heard) → \(word)" : "Save word: \(word)"
    }
}

#if canImport(UIKit) && !WIDGET_EXTENSION
/// Reading the whole box from a keyboard. iOS shows a keyboard only some text around the cursor, so this moves
/// the cursor to the end of the box and reads back a piece at a time. It leaves the cursor at the end.
@MainActor
enum BoxReader {
    /// -> the box's text, all before the cursor now (at its end); nil if what it read doesn't add up.
    static func readAll(_ proxy: UITextDocumentProxy, limit: Int = FixRegion.max + 1000) async -> String? {
        // To the end.
        for _ in 0..<40 {
            guard let after = proxy.documentContextAfterInput, !after.isEmpty else { break }
            proxy.adjustTextPosition(byCharacterOffset: after.count)
            try? await Task.sleep(for: .milliseconds(60))
        }
        if !(proxy.documentContextAfterInput ?? "").isEmpty { return nil }
        // Back, a piece at a time.
        var text = ""
        var moved = 0
        for _ in 0..<40 {
            guard let before = proxy.documentContextBeforeInput, !before.isEmpty, text.count < limit else { break }
            text = before + text
            moved += before.count
            proxy.adjustTextPosition(byCharacterOffset: -before.count)
            try? await Task.sleep(for: .milliseconds(60))
        }
        // And to the end again.
        if moved > 0 {
            proxy.adjustTextPosition(byCharacterOffset: moved)
            try? await Task.sleep(for: .milliseconds(80))
        }
        let now = proxy.documentContextBeforeInput ?? ""
        guard (proxy.documentContextAfterInput ?? "").isEmpty, text.hasSuffix(now) else { return nil }
        return text
    }
}
#endif
