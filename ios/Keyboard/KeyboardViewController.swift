import SwiftUI
import UIKit

/// The Turnwise keyboard: a mic button that dictates into any app, plus space, delete, return and the globe.
/// A keyboard may not use the microphone, so the Turnwise app does the listening (Dictation.swift); the first
/// tap of a session opens the app for a moment, after which you come back here and talk.
final class KeyboardViewController: UIInputViewController {
    private let model = KeyboardModel()

    override func viewDidLoad() {
        super.viewDidLoad()
        model.controller = self
        let host = UIHostingController(rootView: KeyboardView(model: model))
        host.view.backgroundColor = .clear
        host.view.translatesAutoresizingMaskIntoConstraints = false
        addChild(host)
        view.addSubview(host.view)
        NSLayoutConstraint.activate([
            host.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            host.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            host.view.topAnchor.constraint(equalTo: view.topAnchor),
            host.view.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            host.view.heightAnchor.constraint(equalToConstant: 230),
        ])
        host.didMove(toParent: self)
        DictationShared.observe(DictationShared.stateNote) { [weak self] in self?.model.refresh() }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        model.showsGlobe = needsInputModeSwitchKey
        model.fullAccess = hasFullAccess
        model.refresh(insert: false)
    }

    /// Keyboards can't call UIApplication.open, but the app object is on the responder chain.
    func openTurnwise() {
        var responder: UIResponder? = self
        let sel = NSSelectorFromString("openURL:options:completionHandler:")
        while let r = responder {
            if r.responds(to: sel), r is UIApplication {
                typealias Open = @convention(c) (AnyObject, Selector, NSURL, NSDictionary, AnyObject?) -> Void
                let f = unsafeBitCast(r.method(for: sel), to: Open.self)
                f(r, sel, DictationShared.openURL as NSURL, NSDictionary(), nil)
                return
            }
            responder = r.next
        }
    }
}

@MainActor
final class KeyboardModel: ObservableObject {
    weak var controller: KeyboardViewController?
    @Published var phase: DictationShared.Phase = .idle
    @Published var message = "Tap the mic to dictate"
    @Published var showsGlobe = true
    @Published var fullAccess = true
    private var lastInserted = DictationShared.read().id
    private var poll: Timer?

    func micTapped() {
        guard fullAccess else {
            message = "Turn on Allow Full Access for Turnwise in Settings › General › Keyboard"
            return
        }
        let s = DictationShared.read()
        let stuck = (s.phase == .listening || s.phase == .working) && DictationShared.age() > 15
        if !s.alive || stuck {
            phase = .idle
            message = "Opening Turnwise… then come back here"
            controller?.openTurnwise()
            return
        }
        switch phase {
        case .listening:
            phase = .working; message = "Transcribing…"
            DictationShared.post(DictationShared.stopNote)
        case .working:
            break
        default:
            phase = .listening; message = "Listening… tap again when done"
            DictationShared.post(DictationShared.startNote)
            // If iOS closed Turnwise since the session began, nobody answers: open it again.
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(1.5))
                if !DictationShared.read().alive {
                    self.phase = .idle; self.message = "Opening Turnwise… then come back here"
                    self.controller?.openTurnwise()
                }
            }
        }
        startPolling()
    }

    /// The app's notification can be missed while the keyboard is busy, so it also looks every half second.
    private func startPolling() {
        poll?.invalidate()
        poll = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] t in
            Task { @MainActor in
                guard let self else { return t.invalidate() }
                self.refresh()
                if self.phase == .done || self.phase == .error || self.phase == .idle { t.invalidate() }
            }
        }
    }

    func refresh(insert: Bool = true) {
        var s = DictationShared.read()
        if (s.phase == .listening || s.phase == .working) && DictationShared.age() > 15 { s.phase = .idle; s.aliveUntil = 0 }
        switch s.phase {
        case .done:
            if insert, s.id > lastInserted, let proxy = controller?.textDocumentProxy {
                let before = proxy.documentContextBeforeInput ?? ""
                let gap = before.isEmpty || before.hasSuffix(" ") || before.hasSuffix("\n") ? "" : " "
                proxy.insertText(gap + s.text)
            }
            lastInserted = max(lastInserted, s.id)
            phase = .done; message = s.detail
        case .error:
            phase = .error; message = s.detail
        case .listening:
            phase = .listening; message = "Listening… tap again when done"
        case .working:
            phase = .working; message = "Transcribing…"
        case .idle:
            phase = .idle; message = s.alive ? "Ready. Tap the mic and talk" : "Tap the mic to dictate"
        }
    }

    func key(_ k: String) {
        guard let proxy = controller?.textDocumentProxy else { return }
        if k == "delete" { proxy.deleteBackward() } else { proxy.insertText(k) }
    }
}

private let green = Color(red: 0.11, green: 0.73, blue: 0.33)

struct KeyboardView: View {
    @ObservedObject var model: KeyboardModel

    var body: some View {
        VStack(spacing: 12) {
            Text(model.message)
                .font(.footnote).foregroundStyle(.secondary).lineLimit(2).multilineTextAlignment(.center)
                .frame(maxWidth: .infinity).padding(.horizontal, 12).padding(.top, 10)
            Button(action: model.micTapped) {
                ZStack {
                    Circle().fill(model.phase == .listening ? Color.red : green).frame(width: 84, height: 84)
                    if model.phase == .working {
                        ProgressView().tint(.black).scaleEffect(1.4)
                    } else {
                        Image(systemName: model.phase == .listening ? "stop.fill" : "mic.fill")
                            .font(.system(size: 34, weight: .semibold)).foregroundStyle(.black)
                    }
                }
            }
            .buttonStyle(.plain)
            .accessibilityLabel(model.phase == .listening ? "Stop dictating" : "Dictate")
            HStack(spacing: 8) {
                if model.showsGlobe {
                    KeyButton(system: "globe", label: "Next keyboard") { model.controller?.advanceToNextInputMode() }
                }
                KeyButton(text: "space", label: "Space") { model.key(" ") }
                KeyButton(system: "delete.left", label: "Delete") { model.key("delete") }
                KeyButton(system: "return", label: "Return") { model.key("\n") }
            }
            .padding(.horizontal, 6).padding(.bottom, 6)
        }
    }
}

struct KeyButton: View {
    var system: String? = nil
    var text: String? = nil
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Group {
                if let system { Image(systemName: system) } else { Text(text ?? "") }
            }
            .font(.body).foregroundStyle(.primary)
            .frame(maxWidth: text == nil ? 56 : .infinity, minHeight: 44)
            .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 8))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}
