import Foundation

/// The keyboard's Fix button, the iPhone half. The keyboard can't use the shared Kotlin code, so this mirrors
/// android/shared/.../DictationFix.kt (FixMemory): what the keyboard typed into this box since it was empty,
/// several dictations making one message. The app sends it with what you said about it to the server.
struct FixMemory {
    private var parts: [String] = []
    private var lastAt = Date.distantPast
    static let idle: TimeInterval = 10 * 60

    /// Everything it typed, as typed (with any space it put in front).
    var typed: String { parts.joined() }
    /// The message to correct.
    var message: String { typed.trimmingCharacters(in: .whitespacesAndNewlines) }
    var pieces: Int { parts.count }

    /// After typing `text` where the text before the cursor was `before`. iOS shows a keyboard only part of
    /// the text, so it counts as the same message if what it sees is the end of what it typed, or ends with it.
    mutating func add(_ text: String, before: String, now: Date = Date()) {
        let same = !before.isEmpty && (before.hasSuffix(typed) || typed.hasSuffix(before))
        if !parts.isEmpty && (now.timeIntervalSince(lastAt) > Self.idle || !same) { parts.removeAll() }
        parts.append(text)
        lastAt = now
    }

    mutating func replaced(_ text: String, now: Date = Date()) { parts = [text]; lastAt = now }
    mutating func clear() { parts.removeAll() }
    mutating func dropLast() { if !parts.isEmpty { parts.removeLast() } }
    func usable(now: Date = Date()) -> Bool { !parts.isEmpty && now.timeIntervalSince(lastAt) < Self.idle }
    /// Whether all of it is still right before the cursor, so it can be swapped out safely.
    func intact(before: String) -> Bool { !parts.isEmpty && before.hasSuffix(typed) }
    /// The fixed message, with the same space in front.
    func replacement(_ fixed: String) -> String {
        String(typed.prefix { $0 == " " || $0 == "\n" }) + fixed.trimmingCharacters(in: .whitespacesAndNewlines)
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
