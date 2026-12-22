import Foundation

/// The dictation settings on the Mac: the same names and meanings as the phones' (DictationPrefs in the shared Kotlin).
final class DictationSettings {
    static let shared = DictationSettings()
    static let demo = "https://turnwise-demo.tutp.workers.dev"
    private let d = UserDefaults.standard

    init() {
        d.register(defaults: ["dictation_engine": "device", "dictation_language": "en-IN", "dictation_style": "clean",
                              "dictation_hotkey": Hotkey.Key.rightOption.rawValue, "turnwise_url": Self.demo])
    }

    private func text(_ key: String) -> String { d.string(forKey: key) ?? "" }
    var engine: String { text("dictation_engine") }
    var language: String { text("dictation_language") }
    var style: String { text("dictation_style") }
    var hotkey: Hotkey.Key { Hotkey.Key(rawValue: text("dictation_hotkey")) ?? .rightOption }
    var words: [String] { text("dictation_words").split(whereSeparator: { $0 == "," || $0 == "\n" }).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty } }
    var rules: [String] { text("dictation_rules").split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty } }
    var snippetsText: String { text("dictation_snippets") }

    /// Same as Kotlin's Lesson.save: a rule, a "heard -> word" line where that is safe everywhere, or a word.
    func save(_ l: FixLesson) {
        let rule = l.kind == "rule", key = rule ? "dictation_rules" : "dictation_words"
        let line = rule ? l.rule : l.everywhere && !l.heard.isEmpty ? "\(l.heard) -> \(l.word)" : l.word
        let have = rule ? rules : words
        if !have.contains(where: { $0.caseInsensitiveCompare(line) == .orderedSame }) { d.set((have + [line]).joined(separator: "\n"), forKey: key) }
    }
}

/// Where the shared recorder reports how loud it is and the words so far. On the iPhone these go to the keyboard
/// through a file; here the pill is in the same app.
enum DictationShared {
    static func writeLevel(_ level: Float) { DispatchQueue.main.async { Dictation.shared.level = level } }
    static func writeLive(_ text: String) { DispatchQueue.main.async { Dictation.shared.live = text } }
}
