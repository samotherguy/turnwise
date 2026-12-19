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

    static var listening: Bool { UserDefaults(suiteName: group)?.bool(forKey: listeningKey) ?? false }

    /// Asks the running app to stop listening. If it is not running, it is not listening either.
    static func requestStop() {
        let d = UserDefaults(suiteName: group)
        d?.set("stop", forKey: commandKey)
        d?.set(false, forKey: listeningKey)
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName(notification as CFString), nil, nil, true)
    }
}
