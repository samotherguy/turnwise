import Foundation

/// How the Turnwise keyboard and the Turnwise app talk. A keyboard may not use the microphone, so the app
/// records and transcribes; the keyboard sends start and stop as Darwin notifications and reads the
/// result from a small file in the App Group folder (a file, because UserDefaults goes stale across
/// processes, as the widget showed).
enum DictationShared {
    static let group = Bundle.main.object(forInfoDictionaryKey: "TurnwiseAppGroup") as? String ?? "group.com.rollingrecorder.turnwise"

    static let startNote = "com.rollingrecorder.turnwise.dictate.start"
    static let stopNote = "com.rollingrecorder.turnwise.dictate.stop"
    static let stateNote = "com.rollingrecorder.turnwise.dictate.state"
    static let cancelNote = "com.rollingrecorder.turnwise.dictate.cancel"
    /// Ends the session: the microphone goes off until the keyboard opens Turnwise again.
    static let endNote = "com.rollingrecorder.turnwise.dictate.end"
    /// The keyboard saved a lesson from a Fix: the app adds it to its word list or rules.
    static let lessonNote = "com.rollingrecorder.turnwise.dictate.lesson"
    /// The keyboard saw you change some of its words by hand: the app asks the server what to learn.
    static let learnNote = "com.rollingrecorder.turnwise.dictate.learn"
    static let openURL = URL(string: "turnwise://dictate")!

    enum Phase: String, Codable { case idle, listening, working, done, error }

    struct State: Codable {
        /// Seconds since 1970 until which the app holds a dictation session (0: none).
        var aliveUntil: Double = 0
        var phase: Phase = .idle
        /// Goes up by one with every finished dictation, so the keyboard inserts each text once.
        var id: Int = 0
        var text: String = ""
        /// A short note for the keyboard to show, such as which engine was used.
        var detail: String = ""
        /// Which recogniser is in use, for the keyboard's badge: "server", "device", or "fallback" when the
        /// server failed and this phone's recogniser wrote the text. Optional so older files still read.
        var engine: String?
        /// Set when this text is a Fix: the message it replaces. Optional so older files still read.
        var fixOf: String?
        /// What the Fix suggested remembering.
        var lessons: [FixLesson]?
        /// The text is an instruction about the box ("change it to…"), not words to type: the keyboard asks for a fix.
        var edit: Bool?
        /// Suggestions from words you changed by hand, and a number that goes up with each answer.
        var suggested: [FixLesson]?
        var suggestId: Int?

        /// A session is live while its time hasn't run out and the app keeps writing its heartbeat.
        var alive: Bool { aliveUntil > Date().timeIntervalSince1970 && DictationShared.age() < 12 }
    }

    private static var file: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation.json")
    }

    private static var levelFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation-level")
    }

    /// How loud the microphone is right now, 0 to 1, for the keyboard's waveform. Written about 15 times a second.
    static func writeLevel(_ level: Float) {
        guard let f = levelFile else { return }
        var v = level
        try? Data(bytes: &v, count: 4).write(to: f)
    }

    static func readLevel() -> Float {
        guard let f = levelFile, let d = try? Data(contentsOf: f), d.count == 4 else { return 0 }
        return d.withUnsafeBytes { $0.load(as: Float.self) }
    }

    private static var contextFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation-context.json")
    }

    /// Written by the keyboard just before it asks for the text: where it goes and what comes before it.
    static func writeContext(_ c: FieldContext) {
        guard let f = contextFile, let d = try? JSONEncoder().encode(c) else { return }
        try? d.write(to: f, options: .atomic)
    }

    static func readContext() -> FieldContext {
        guard let f = contextFile, let d = try? Data(contentsOf: f), let c = try? JSONDecoder().decode(FieldContext.self, from: d) else { return FieldContext() }
        return c
    }

    private static var lessonsFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation-lessons.json")
    }

    /// From the keyboard: keep this lesson. The app's settings aren't the keyboard's to write, so it waits here.
    static func queueLesson(_ l: FixLesson) {
        guard let f = lessonsFile else { return }
        let all = takeLessons(remove: false) + [l]
        if let d = try? JSONEncoder().encode(all) { try? d.write(to: f, options: .atomic) }
        post(lessonNote)
    }

    /// In the app: the lessons the keyboard saved, removed from the queue.
    static func takeLessons(remove: Bool = true) -> [FixLesson] {
        guard let f = lessonsFile, let d = try? Data(contentsOf: f), let all = try? JSONDecoder().decode([FixLesson].self, from: d) else { return [] }
        if remove { try? FileManager.default.removeItem(at: f) }
        return all
    }

    /// The keyboard read the box after a spoken edit: the app asks the server to apply it.
    static let editNote = "com.rollingrecorder.turnwise.dictate.edit"
    private static var editFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation-edit.json")
    }

    static func requestEdit(text: String, said: String) {
        guard let f = editFile, let d = try? JSONEncoder().encode(["text": text, "said": said]) else { return }
        try? d.write(to: f, options: .atomic)
        post(editNote)
    }

    static func takeEdit() -> (text: String, said: String)? {
        guard let f = editFile, let d = try? Data(contentsOf: f), let j = try? JSONDecoder().decode([String: String].self, from: d),
              let t = j["text"], let s = j["said"] else { return nil }
        try? FileManager.default.removeItem(at: f)
        return (t, s)
    }

    private static var learnFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation-learn.json")
    }

    static func requestLearn(typed: String, edited: String) {
        guard let f = learnFile, let d = try? JSONEncoder().encode(["typed": typed, "edited": edited]) else { return }
        try? d.write(to: f, options: .atomic)
        post(learnNote)
    }

    /// In the app: the keyboard's request, removed so it is answered once.
    static func takeLearn() -> (typed: String, edited: String)? {
        guard let f = learnFile, let d = try? Data(contentsOf: f), let j = try? JSONDecoder().decode([String: String].self, from: d),
              let t = j["typed"], let e = j["edited"] else { return nil }
        try? FileManager.default.removeItem(at: f)
        return (t, e)
    }

    private static var liveFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation-live.txt")
    }

    /// The words heard so far, for the keyboard's preview while you talk. Never typed into the field.
    static func writeLive(_ text: String) {
        guard let f = liveFile else { return }
        try? text.data(using: .utf8)?.write(to: f, options: .atomic)
    }

    static func readLive() -> String {
        guard let f = liveFile, let d = try? Data(contentsOf: f) else { return "" }
        return String(decoding: d, as: UTF8.self)
    }

    static func read() -> State {
        guard let f = file, let data = try? Data(contentsOf: f), let s = try? JSONDecoder().decode(State.self, from: data) else { return State() }
        return s
    }

    /// Seconds since the app last wrote the state. A listening or working state this old means the app
    /// was closed mid-way (by iOS, or a crash) and nobody will finish it.
    static func age() -> TimeInterval {
        guard let f = file, let d = (try? FileManager.default.attributesOfItem(atPath: f.path))?[.modificationDate] as? Date else { return .infinity }
        return Date().timeIntervalSince(d)
    }

    static func write(_ s: State, notify: Bool = true) {
        guard let f = file, let data = try? JSONEncoder().encode(s) else { return }
        try? data.write(to: f, options: .atomic)
        if notify { post(stateNote) }
    }

    static func post(_ name: String) {
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName(name as CFString), nil, nil, true)
    }

    private static var handlers: [String: () -> Void] = [:]

    /// Runs `handler` on the main queue whenever another process posts `name`.
    static func observe(_ name: String, _ handler: @escaping () -> Void) {
        handlers[name] = handler
        CFNotificationCenterAddObserver(
            CFNotificationCenterGetDarwinNotifyCenter(), nil,
            { _, _, cfName, _, _ in
                guard let n = cfName?.rawValue as String? else { return }
                DispatchQueue.main.async { DictationShared.handlers[n]?() }
            },
            name as CFString, nil, .deliverImmediately)
    }
}
