import ActivityKit
import Shared
import SwiftUI
import WidgetKit

// The whole UI is Compose, from the shared Kotlin module; this is the window around it, plus the
// link between the listener and its widget and Control Center button (WidgetKit is Swift only).
@main
struct TurnwiseApp: App {
    @Environment(\.scenePhase) private var phase

    @StateObject private var welcome = DictationWelcome.shared

    init() {
        ListenBridge.shared.install()
        DictationService.shared.install()
    }

    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea()
                .onOpenURL { url in
                    if url.host == "dictate" {
                        welcome.show()
                    } else {
                        ListenBridge.shared.open(url)
                    }
                }
                .overlay {
                    if welcome.visible {
                        DictationWelcomeView(model: welcome).transition(.opacity)
                    }
                }
        }
        .onChange(of: phase) { _, p in
            if p == .active { ListenBridge.shared.runPending(); limitWindows() }
            // Once you've gone back to your app, the page has done its job.
            if p == .background { welcome.visible = false }
        }
    }
}

/// iPad windows and the Mac: never smaller than a small iPhone, which is the narrowest layout, and as big as you like.
@MainActor private func limitWindows() {
    for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
        guard let limits = scene.sizeRestrictions else { continue }
        limits.minimumSize = CGSize(width: ProcessInfo.processInfo.isiOSAppOnMac ? 460 : 375, height: 500)
        limits.maximumSize = CGSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
    }
}

/// Carries commands from the widget to the listener, and the listener's state back to the widget.
final class ListenBridge {
    static let shared = ListenBridge()
    private let defaults = UserDefaults(suiteName: ListenShared.group)

    func install() {
        ListenCommands.shared.onState = { [weak self] on in self?.publish(on.boolValue) }
        ListenCommands.shared.startWatching()
        // Stop from the widget while the app listens in the background.
        CFNotificationCenterAddObserver(
            CFNotificationCenterGetDarwinNotifyCenter(), nil,
            { _, _, _, _, _ in DispatchQueue.main.async { ListenBridge.shared.runPending() } },
            ListenShared.notification as CFString, nil, .deliverImmediately)
        publish(ListenCommands.shared.listening)
    }

    func open(_ url: URL) {
        guard url.scheme == "turnwise", url.host == "listen" else { return }
        if url.path == "/start" { ListenCommands.shared.start() }
        if url.path == "/stop" { ListenCommands.shared.stop() }
    }

    /// Start from the widget or control: iOS runs this inside the app, often in the background.
    /// The Live Activity goes up first, because iOS expects it whenever recording starts this way.
    @MainActor func startFromIntent() async {
        // Tell the widget at once: iOS redraws it as soon as the tap is handled.
        ListenShared.listening = true
        showActivity()
        ListenCommands.shared.start()
        for _ in 0..<40 where !ListenCommands.shared.recording {
            try? await Task.sleep(for: .milliseconds(250))
        }
        publish(ListenCommands.shared.listening)
    }

    /// Stop from the widget, control or Lock Screen. The banner is taken down before returning, because
    /// iOS suspends the app as soon as the microphone stops and a later Task would never run.
    @MainActor func stopFromIntent() async {
        ListenShared.listening = false
        ListenCommands.shared.stop()
        for activity in Activity<ListenActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
        WidgetCenter.shared.reloadAllTimelines()
        ControlCenter.shared.reloadAllControls()
    }

    func runPending() {
        guard let cmd = defaults?.string(forKey: ListenShared.commandKey) else { return }
        defaults?.removeObject(forKey: ListenShared.commandKey)
        if cmd == "stop" { ListenCommands.shared.stop() } else if cmd == "start" { ListenCommands.shared.start() }
    }

    private func publish(_ on: Bool) {
        ListenShared.listening = on
        if on { showActivity() } else { endActivity() }
        WidgetCenter.shared.reloadAllTimelines()
        ControlCenter.shared.reloadAllControls()
    }

    private func showActivity() {
        guard Activity<ListenActivityAttributes>.activities.isEmpty,
              ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let state = ListenActivityAttributes.ContentState(since: .now)
        _ = try? Activity.request(attributes: ListenActivityAttributes(), content: .init(state: state, staleDate: nil))
    }

    private func endActivity() {
        for activity in Activity<ListenActivityAttributes>.activities {
            Task { await activity.end(nil, dismissalPolicy: .immediate) }
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        return MainViewControllerKt.MainViewController(turnwiseUrl: bundled("turnwise-url"), wakerUrl: bundled("waker-url"))
    }

    /// An address written into the app at build time from android/local.properties (see project.yml).
    private func bundled(_ name: String) -> String {
        let file = Bundle.main.url(forResource: name, withExtension: "txt")
        return file.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
