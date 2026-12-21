import Foundation

/// What the app and its widget extension share: the App Group, the keys in it, the wake-up notification.
enum ListenShared {
    /// group.<app bundle id>, from Info.plist (set in project.yml).
    static let group = Bundle.main.object(forInfoDictionaryKey: "TurnwiseAppGroup") as? String ?? "group.com.rollingrecorder.turnwise"
    static let listeningKey = "listening"
    static let commandKey = "listen_command"
    static let notification = "com.rollingrecorder.turnwise.listen"
    static let startURL = URL(string: "turnwise://listen/start")!
    static let stopURL = URL(string: "turnwise://listen/stop")!

    /// Whether the listener is on, kept as a one-byte file in the App Group folder. Not UserDefaults:
    /// the widget extension stays alive between redraws and kept reading its own stale copy.
    static var listening: Bool {
        get { listeningFile.flatMap { try? Data(contentsOf: $0) }?.first == UInt8(ascii: "1") }
        set { if let f = listeningFile { try? Data([UInt8(ascii: newValue ? "1" : "0")]).write(to: f, options: .atomic) } }
    }

    /// nil if the App Group isn't there (an unsigned build): the widget then just shows "off", rather than the app crashing at launch.
    private static var listeningFile: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?.appendingPathComponent("listening")
    }

    /// Leaves a start request for the app to pick up when it next comes to the front.
    static func requestStart() {
        UserDefaults(suiteName: group)?.set("start", forKey: commandKey)
    }

    /// Asks the running app to stop listening. If it is not running, it is not listening either.
    static func requestStop() {
        let d = UserDefaults(suiteName: group)
        d?.set("stop", forKey: commandKey)
        listening = false
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName(notification as CFString), nil, nil, true)
    }
}
