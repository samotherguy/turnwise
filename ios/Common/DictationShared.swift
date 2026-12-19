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

        /// A session is live while its time hasn't run out and the app keeps writing its heartbeat.
        var alive: Bool { aliveUntil > Date().timeIntervalSince1970 && DictationShared.age() < 12 }
    }

    private static var file: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("dictation.json")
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
