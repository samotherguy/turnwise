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
}

/// Where the shared recorder reports how loud it is and the words so far. On the iPhone these go to the keyboard
/// through a file; here the pill is in the same app.
enum DictationShared {
    static func writeLevel(_ level: Float) { DispatchQueue.main.async { Dictation.shared.level = level } }
    static func writeLive(_ text: String) { DispatchQueue.main.async { Dictation.shared.live = text } }
}
