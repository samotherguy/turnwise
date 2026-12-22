import AVFoundation
import SwiftUI
import UIKit

/// The Turnwise keyboard: one "Tap to talk" button that dictates into any app, plus space, delete and return.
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
            host.view.heightAnchor.constraint(equalToConstant: 236),
        ])
        host.didMove(toParent: self)
        DictationShared.observe(DictationShared.stateNote) { [weak self] in self?.model.refresh() }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        model.showsGlobe = needsInputModeSwitchKey
        model.fullAccess = hasFullAccess
        model.undoText = ""
        model.appeared()
        model.refresh(insert: false)
    }

    /// Talking doesn't touch the screen, so without this iOS locks the phone mid-sentence. A keyboard has no
    /// idle-timer switch of its own: it flips the one on the app object in its responder chain and also plays
    /// a tiny silent, near-invisible video, which keeps the display awake the way a video player does.
    private let awake = StayAwake()

    func keepAwake(_ on: Bool) {
        // Store builds leave the screen to Auto-Lock: App Review may not accept a keyboard holding it awake.
        #if STORE
        return
        #endif
        var responder: UIResponder? = self
        while let r = responder {
            if r is UIApplication { r.setValue(on, forKey: "idleTimerDisabled"); break }
            responder = r.next
        }
        on ? awake.start(in: view) : awake.stop()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        keepAwake(false)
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
    @Published var phase: DictationShared.Phase = .idle {
        didSet {
            let busy = phase == .listening || phase == .working
            if busy != (oldValue == .listening || oldValue == .working) { controller?.keepAwake(busy) }
        }
    }
    /// A short line above the button: a hint, or what went wrong. Empty most of the time.
    @Published var note = ""
    @Published var level: Float = 0
    /// The words heard so far, shown in the keyboard only; the field gets the finished text after ✓.
    @Published var live = ""
    @Published var showsGlobe = true
    @Published var fullAccess = true
    /// Whether the app is holding the microphone for us, refreshed by the poll.
    @Published var sessionAlive = DictationShared.read().alive
    /// Which recogniser the app is using: "server", "device" or "fallback", for the badge.
    @Published var engine = DictationShared.read().engine ?? "device"
    private var lastInserted = DictationShared.read().id
    /// The last dictation as typed, so Undo can take it out again; cleared once you type or talk again.
    @Published var undoText = ""
    /// What it last typed, to learn from words you change by hand, and the text from before a fix, for Undo fix.
    private var memory = FixMemory()
    /// Fix is offered whenever the box has text.
    @Published var canFix = false
    @Published var canUndoFix = false
    /// A fix that couldn't be typed in, kept for the Paste button.
    @Published var pasteText: String?
    /// The text a Fix in progress will replace (the cursor is at its end).
    private var fixRegion = ""
    private var lastSuggested = DictationShared.read().suggestId ?? 0
    /// Listening to what went wrong, not to a new dictation.
    @Published var fixing = false
    /// What the last Fix suggested remembering; each is kept only if you tap it.
    @Published var lessons: [FixLesson] = []
    /// When listening and writing began, for the timer and the "taking longer" notice.
    @Published var startedAt = Date()
    @Published var workingSince = Date()
    /// Where the Tap to talk button is, in the keyboard's coordinates (hold to talk is watched from the whole keyboard).
    var pill = CGRect.zero
    private var poll: Timer?
    private let tick = UIImpactFeedbackGenerator(style: .light)

    /// The keyboard came up, maybe after you edited some of its words in another keyboard.
    func appeared() {
        fixing = false
        refreshFix()
        guard let proxy = controller?.textDocumentProxy else { return }
        let box = (proxy.documentContextBeforeInput ?? "") + (proxy.documentContextAfterInput ?? "")
        guard let typed = memory.edited(box: box) else { return }
        memory.settled(box.trimmingCharacters(in: .whitespacesAndNewlines))
        // The app asks the server which of your changes were words it misheard; the answer comes back in the state.
        DictationShared.requestLearn(typed: typed, edited: box.trimmingCharacters(in: .whitespacesAndNewlines))
        startPolling()
    }

    /// Whether the box has text, so Fix makes sense.
    func refreshFix() {
        let p = controller?.textDocumentProxy
        canFix = !((p?.documentContextBeforeInput ?? "") + (p?.documentContextAfterInput ?? "")).isEmpty
    }

    /// Fix: say what went wrong with what is in the box now, your own edits included.
    func fix() {
        guard phase == .idle, let proxy = controller?.textDocumentProxy else { return }
        tick.impactOccurred()
        lessons = []; pasteText = nil
        Task { @MainActor in
            // The whole box (the cursor ends up at its end), or, if iOS won't show it, what is before the cursor.
            let all = await BoxReader.readAll(proxy) ?? (proxy.documentContextBeforeInput ?? "")
            let (b, _) = FixRegion.pick(before: all, after: "")
            fixRegion = String(all.suffix(b))
            guard !fixRegion.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { canFix = false; return }
            fixing = true
            talk()
            if phase != .listening { fixing = false }
        }
    }

    /// Puts back the text from before the last fix.
    func undoFix() {
        tick.impactOccurred()
        guard let proxy = controller?.textDocumentProxy, let u = memory.undo else { return }
        if Self.endsWith(proxy, u.fixed) {
            for _ in u.fixed { proxy.deleteBackward() }
            proxy.insertText(u.original)
            memory.settled(u.original.trimmingCharacters(in: .whitespacesAndNewlines))
            note = ""
        } else {
            note = "The text has changed since, so it can't be undone here."
        }
        memory.undo = nil; canUndoFix = false; lessons = []
    }

    /// Types the fix that couldn't be swapped in, where the cursor is now.
    func paste() {
        tick.impactOccurred()
        if let t = pasteText { controller?.textDocumentProxy.insertText(t) }
        pasteText = nil; note = ""
    }

    /// Whether the text right before the cursor is `text`, as far as iOS lets a keyboard see.
    private static func endsWith(_ proxy: UITextDocumentProxy, _ text: String) -> Bool {
        let before = proxy.documentContextBeforeInput ?? ""
        guard !before.isEmpty, (proxy.documentContextAfterInput ?? "").isEmpty || text.count <= before.count else { return false }
        return before.count >= text.count ? before.hasSuffix(text) : text.hasSuffix(before)
    }

    /// Keeps what the last Fix suggested; the app adds it to its settings.
    func save(_ l: FixLesson) {
        tick.impactOccurred()
        DictationShared.queueLesson(l)
        lessons.removeAll { $0 == l }
        note = "Saved. You can change it in Turnwise › Settings › Dictation keyboard."
    }

    func talk() {
        tick.impactOccurred()
        guard fullAccess else {
            note = "Turn on Allow Full Access for Turnwise in Settings › General › Keyboard"
            return
        }
        let s = DictationShared.read()
        let stuck = (s.phase == .listening || s.phase == .working) && DictationShared.age() > 15
        if !s.alive || stuck { return openApp() }
        phase = .listening; note = ""; level = 0; live = ""; undoText = ""
        startedAt = Date()
        // The app sends the dictation to the server in pieces while you talk, so it needs the field now too.
        DictationShared.writeContext(context(fixing: fixing))
        DictationShared.post(DictationShared.startNote)
        // If iOS closed Turnwise since the session began, nobody answers: open it again.
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.5))
            if !DictationShared.read().alive { self.openApp() }
        }
        startPolling()
    }

    func done() {
        guard phase == .listening else { return }
        tick.impactOccurred()
        phase = .working
        workingSince = Date()
        DictationShared.writeContext(context(fixing: fixing))
        DictationShared.post(DictationShared.stopNote)
        startPolling()
    }

    /// Switches the microphone off until the next time the keyboard opens Turnwise.
    func endSession() {
        tick.impactOccurred()
        DictationShared.post(DictationShared.endNote)
        sessionAlive = false
        note = "Microphone off"
    }

    func cancel() {
        tick.impactOccurred()
        DictationShared.post(DictationShared.cancelNote)
        phase = .idle; note = ""; level = 0; live = ""
    }

    /// What the text field tells a keyboard: the text before the cursor, and what kind of field it is.
    /// (iOS doesn't tell a keyboard which app it is in, so the field kind is the best hint for tone.)
    private func context(fixing: Bool = false) -> FieldContext {
        guard let proxy = controller?.textDocumentProxy else { return FieldContext() }
        let field: String
        switch proxy.keyboardType {
        case .emailAddress: field = "email address"
        case .URL: field = "web address"
        case .webSearch: field = "search"
        default:
            switch proxy.returnKeyType {
            case .search, .google, .yahoo, .go: field = "search"
            case .send: field = "message"
            default: field = "text"
            }
        }
        return FieldContext(before: String((proxy.documentContextBeforeInput ?? "").suffix(400)), field: field,
                            fix: fixing ? fixRegion.trimmingCharacters(in: .whitespacesAndNewlines) : nil)
    }

    private func openApp() {
        phase = .idle
        note = "Opening Turnwise. Come back with ‹ at the top left, then tap again"
        controller?.openTurnwise()
    }

    /// The app's notification can be missed while the keyboard is busy, so it also looks 15 times a second
    /// (which also moves the waveform).
    private func startPolling() {
        poll?.invalidate()
        poll = Timer.scheduledTimer(withTimeInterval: 1.0 / 15, repeats: true) { [weak self] t in
            Task { @MainActor in
                guard let self else { return t.invalidate() }
                if self.phase == .listening {
                    self.level = DictationShared.readLevel()
                    let heard = DictationShared.readLive()
                    if heard != self.live { self.live = heard }
                }
                self.refresh()
                if self.phase != .listening && self.phase != .working { t.invalidate() }
            }
        }
    }

    func refresh(insert: Bool = true) {
        var s = DictationShared.read()
        if (s.phase == .listening || s.phase == .working) && DictationShared.age() > 15 { s.phase = .idle; s.aliveUntil = 0 }
        if s.alive != sessionAlive { sessionAlive = s.alive }
        if let e = s.engine, e != engine { engine = e }
        switch s.phase {
        case .done:
            if insert, s.id > lastInserted, let proxy = controller?.textDocumentProxy {
                let before = proxy.documentContextBeforeInput ?? ""
                if s.edit == true {
                    // "Change it to…": read the box and have the app apply it, instead of typing the words.
                    lastInserted = max(lastInserted, s.id)
                    fixing = true; phase = .working; workingSince = Date()
                    Task { @MainActor in
                        let all = await BoxReader.readAll(proxy) ?? (proxy.documentContextBeforeInput ?? "")
                        let (b, _) = FixRegion.pick(before: all, after: "")
                        fixRegion = String(all.suffix(b))
                        DictationShared.requestEdit(text: fixRegion.trimmingCharacters(in: .whitespacesAndNewlines), said: s.text)
                        startPolling()
                    }
                    return
                } else if s.fixOf != nil {
                    applyFix(s, proxy: proxy, before: before)
                    if s.detail.hasPrefix("Changed") { note = "Changed as you said. Undo fix puts it back." }
                } else {
                    let gap = before.isEmpty || before.hasSuffix(" ") || before.hasSuffix("\n") ? "" : " "
                    proxy.insertText(gap + s.text)
                    undoText = gap + s.text
                    memory.add(gap + s.text, before: before)
                    canFix = true; canUndoFix = false; pasteText = nil; lessons = []
                    UINotificationFeedbackGenerator().notificationOccurred(.success)
                    // Say where it came from only when it isn't the usual place.
                    note = s.detail.hasPrefix("Couldn't make") ? s.detail
                        : s.detail.contains("unavailable") ? "Couldn't reach Turnwise AI, so this phone wrote it" : ""
                }
            }
            lastInserted = max(lastInserted, s.id)
            fixing = false
            phase = .idle
            suggestions(s)
        case .error:
            if phase != .idle || insert { note = s.detail }
            fixing = false
            phase = .idle
        case .listening:
            if phase != .working { phase = .listening }
        case .working:
            phase = .working
        case .idle:
            if phase == .working || phase == .listening { phase = .idle }
            suggestions(s)
        }
    }

    /// What the server suggested remembering from words you changed by hand.
    private func suggestions(_ s: DictationShared.State) {
        guard let id = s.suggestId, id > lastSuggested else { return }
        lastSuggested = id
        if let l = s.suggested, !l.isEmpty, phase == .idle {
            lessons = l
            note = "You changed a word it misheard. Remember it?"
        }
    }

    /// Swaps the corrected text in for what Fix read, if it is still right before the cursor; otherwise keeps it
    /// for the Paste button (and the clipboard).
    private func applyFix(_ s: DictationShared.State, proxy: UITextDocumentProxy, before: String) {
        let original = fixRegion
        let replacement = FixRegion.fit(original, s.text)
        if !original.isEmpty, Self.endsWith(proxy, original) {
            for _ in original { proxy.deleteBackward() }
            proxy.insertText(replacement)
            memory.settled(replacement.trimmingCharacters(in: .whitespacesAndNewlines))
            memory.undo = (original, replacement)
            canUndoFix = true
            note = "Fixed"
        } else {
            let fixed = s.text.trimmingCharacters(in: .whitespacesAndNewlines)
            UIPasteboard.general.string = fixed
            pasteText = fixed
            note = "Couldn't swap it in here. Clear the box, then tap Paste."
        }
        fixRegion = ""
        undoText = ""
        lessons = s.lessons ?? []
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }

    /// Takes the last dictation back out, if it is still just before the cursor.
    func undo() {
        tick.impactOccurred()
        if let proxy = controller?.textDocumentProxy, !undoText.isEmpty,
           (proxy.documentContextBeforeInput ?? "").hasSuffix(undoText) {
            for _ in undoText { proxy.deleteBackward() }
        }
        undoText = ""; note = ""
        memory.clear(); lessons = []; refreshFix()
    }

    func type(_ text: String) {
        undoText = ""
        tick.impactOccurred(intensity: 0.5)
        controller?.textDocumentProxy.insertText(text)
    }

    func deleteBackward() {
        undoText = ""
        tick.impactOccurred(intensity: 0.5)
        controller?.textDocumentProxy.deleteBackward()
        refreshFix()
    }
}

// MARK: Looks

private let green = Color(red: 0.11, green: 0.73, blue: 0.33)
/// The same key colours as Apple's keyboard, so it sits well in light and dark mode.
private let keyFill = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 0.42, alpha: 1) : .white })
private let specialFill = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 0.27, alpha: 1) : UIColor(red: 0.67, green: 0.69, blue: 0.73, alpha: 1) })

struct KeyboardView: View {
    @ObservedObject var model: KeyboardModel

    @State private var pressedAt: Date?

    var body: some View {
        Group {
            if model.phase == .listening || model.phase == .working { listening } else { idle }
        }
        .frame(maxWidth: 640)   // on an iPad the keys stay near the middle, not at the far edges
        .animation(.easeInOut(duration: 0.18), value: model.phase)
        .coordinateSpace(name: "keyboard")
        // Tap to talk: talk until ✓. Hold it: talk while held, let go to finish (push to talk). Watched here,
        // not on the button, because the button gives way to the listening view as soon as it is pressed.
        .simultaneousGesture(DragGesture(minimumDistance: 0, coordinateSpace: .named("keyboard"))
            .onChanged { g in
                guard pressedAt == nil, model.phase == .idle, model.pill.contains(g.startLocation) else { return }
                pressedAt = Date()
                model.talk()
            }
            .onEnded { _ in
                defer { pressedAt = nil }
                if let t = pressedAt, Date().timeIntervalSince(t) > 0.6, model.phase == .listening { model.done() }
            })
    }

    private var idle: some View {
        VStack(spacing: 0) {
            HStack(alignment: .top) {
                // iPhone draws its own globe below the keyboard; iPad leaves it, and the way to put the keyboard away, to us.
                if model.showsGlobe, let c = model.controller {
                    GlobeKey(controller: c).frame(width: 40, height: 40)
                        .background(Color(.systemBackground), in: Circle())
                        .shadow(color: .black.opacity(0.12), radius: 1, y: 1)
                    RoundKey(label: "Hide keyboard", action: { c.dismissKeyboard() }) { Image(systemName: "keyboard.chevron.compact.down") }
                        .padding(.trailing, 8)
                }
                Group {
                    if !model.undoText.isEmpty && model.note.isEmpty {
                        // Wispr-style: one tap takes the whole dictation back out.
                        Button(action: model.undo) {
                            Text("Undo").fontWeight(.semibold).foregroundStyle(.primary)
                                .padding(.horizontal, 14).padding(.vertical, 6)
                                .background(Color(.systemBackground), in: Capsule())
                        }
                        .buttonStyle(.plain).accessibilityLabel("Undo the last dictation")
                    } else if model.canFix && model.note.isEmpty {
                        Text("Say what it got wrong with Fix").lineLimit(1)
                    } else if model.note.isEmpty && model.sessionAlive {
                        // The session is on: say so, with a way to switch the microphone off.
                        Button(action: model.endSession) {
                            HStack(spacing: 6) {
                                Circle().fill(EngineBadge.color(model.engine)).frame(width: 7, height: 7)
                                Text("Mic ready · \(EngineBadge.label(model.engine))")
                                Text("End").fontWeight(.semibold).foregroundStyle(.primary)
                                    .padding(.horizontal, 10).padding(.vertical, 4)
                                    .background(Color(.systemBackground), in: Capsule())
                            }
                        }
                        .buttonStyle(.plain).accessibilityLabel("End dictation session")
                    } else {
                        Text(model.note.isEmpty ? "Opens Turnwise once, then you talk here" : model.note).lineLimit(2)
                    }
                }
                .font(.footnote).foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, minHeight: 40, alignment: .leading)
                if model.canUndoFix {
                    Button(action: model.undoFix) {
                        Text("Undo fix").font(.footnote.weight(.semibold)).foregroundStyle(.primary)
                            .padding(.horizontal, 14).padding(.vertical, 6)
                            .background(Color(.systemBackground), in: Capsule())
                    }
                    .buttonStyle(.plain).padding(.top, 6)
                } else if model.pasteText != nil {
                    Button(action: model.paste) {
                        Text("Paste").font(.footnote.weight(.semibold)).foregroundStyle(.primary)
                            .padding(.horizontal, 14).padding(.vertical, 6)
                            .background(Color(.systemBackground), in: Capsule())
                    }
                    .buttonStyle(.plain).padding(.top, 6)
                } else if model.canFix {
                    // Say what it got wrong in this message; it corrects all of it and can learn from it.
                    Button(action: model.fix) {
                        Text("Fix").font(.footnote.weight(.semibold)).foregroundStyle(.primary)
                            .padding(.horizontal, 14).padding(.vertical, 6)
                            .background(Color(.systemBackground), in: Capsule())
                    }
                    .buttonStyle(.plain).accessibilityLabel("Fix the text in this box").padding(.top, 6)
                }
                RoundKey(label: "Delete", repeats: true, action: model.deleteBackward) { Image(systemName: "delete.left") }
                RoundKey(label: "Return", action: { model.type("\n") }) { Image(systemName: "return") }
            }
            .padding(.horizontal, 16).padding(.top, 12)
            if !model.lessons.isEmpty {
                // What the Fix suggested remembering: tap one to keep it, or just carry on.
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(model.lessons, id: \.self) { l in
                            Button { model.save(l) } label: {
                                Text(l.label).font(.footnote.weight(.semibold)).lineLimit(1).foregroundStyle(.white)
                                    .padding(.horizontal, 14).padding(.vertical, 7)
                                    .background(EngineBadge.color("server"), in: Capsule())
                            }.buttonStyle(.plain)
                        }
                        Button { model.lessons = [] } label: {
                            Text("Not now").font(.footnote).foregroundStyle(.primary)
                                .padding(.horizontal, 14).padding(.vertical, 7)
                                .background(Color(.systemBackground), in: Capsule())
                        }.buttonStyle(.plain)
                    }.padding(.horizontal, 16)
                }.padding(.top, 6)
            }
            Spacer(minLength: 0)
            HStack(spacing: 12) {
                Cat(name: "ramona", pose: "sit")
                // The press is handled by KeyboardView's gesture (tap, or hold to talk); this only draws it.
                HStack(spacing: 10) {
                    Image(systemName: "waveform").font(.system(size: 19, weight: .semibold)).foregroundStyle(green)
                    Text("Tap to talk").font(.system(size: 18, weight: .semibold))
                }
                .foregroundStyle(Color(.systemBackground))
                .frame(width: 196, height: 58)
                .background(Color.primary, in: Capsule())
                .shadow(color: .black.opacity(0.15), radius: 6, y: 2)
                .background(GeometryReader { g in
                    Color.clear.onAppear { model.pill = g.frame(in: .named("keyboard")) }
                        .onChange(of: g.frame(in: .named("keyboard"))) { _, f in model.pill = f }
                })
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Dictate").accessibilityAddTraits(.isButton)
                .accessibilityAction { model.talk() }
                Cat(name: "frito", pose: "sit")
            }
            Spacer(minLength: 0)
            Spacer(minLength: 0)
        }
    }

    private var listening: some View {
        VStack(spacing: 0) {
            HStack {
                Button(action: model.cancel) {
                    Image(systemName: "xmark").font(.system(size: 15, weight: .semibold)).foregroundStyle(.primary)
                        .frame(width: 40, height: 40).background(keyFill, in: Circle())
                        .shadow(color: .black.opacity(0.12), radius: 1, y: 1)
                }
                .buttonStyle(Pressable()).accessibilityLabel("Cancel")
                Spacer()
                EngineBadge(engine: model.engine)
                Spacer()
                Button(action: model.done) {
                    ZStack {
                        Circle().fill(Color.primary)
                        if model.phase == .working {
                            ProgressView().tint(Color(.systemBackground))
                        } else {
                            Image(systemName: "checkmark").font(.system(size: 16, weight: .bold)).foregroundStyle(Color(.systemBackground))
                        }
                    }
                    .frame(width: 40, height: 40)
                }
                .buttonStyle(Pressable()).accessibilityLabel("Done")
            }
            .padding(.horizontal, 14).padding(.top, 12)
            Spacer(minLength: 0)
            HStack(alignment: .bottom, spacing: 18) {
            Cat(name: "ramona", pose: model.phase == .working ? "think" : "alert")
            Button(action: model.done) {
                VStack(spacing: 10) {
                    Waveform(level: model.level, working: model.phase == .working)
                        .frame(width: 150, height: 48)
                    TimelineView(.periodic(from: .now, by: 0.5)) { t in
                        let secs = max(0, Int(t.date.timeIntervalSince(model.startedAt)))
                        Text(model.phase != .working ? String(format: model.fixing ? "Say what's wrong  %d:%02d" : "Listening  %d:%02d", secs / 60, secs % 60)
                             : model.fixing ? (t.date.timeIntervalSince(model.workingSince) > 8 ? "Waking Turnwise AI, up to a minute…" : "Fixing it")
                             : t.date.timeIntervalSince(model.workingSince) > 4 ? "Taking longer than usual…" : "Writing it down")
                            .font(.subheadline.weight(.medium)).foregroundStyle(.secondary).monospacedDigit()
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityLabel("Done")
            Cat(name: "frito", pose: model.phase == .working ? "think" : "alert")
            }
            // A preview of what it heard: the newest words, grey, never in the text field.
            Text(model.live.isEmpty ? " " : model.live)
                .font(.footnote).italic().foregroundStyle(.secondary.opacity(0.8))
                .lineLimit(2).truncationMode(.head).multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 34).padding(.horizontal, 24).padding(.top, 6)
                .animation(.easeOut(duration: 0.15), value: model.live)
            Spacer(minLength: 0)
        }
    }
}

/// Which recogniser writes the text: blue for Turnwise AI (the server), green for this phone, orange when
/// Turnwise couldn't be reached and this phone stepped in. The same colours and words as the Android keyboard.
struct EngineBadge: View {
    let engine: String

    static func color(_ e: String) -> Color {
        switch e {
        case "server": return Color(red: 0.2, green: 0.47, blue: 0.96)
        case "fallback": return .orange
        default: return green
        }
    }

    static func label(_ e: String) -> String {
        switch e {
        case "server": return "Turnwise AI"
        case "fallback": return "On this phone (couldn't reach Turnwise)"
        default: return "On this phone"
        }
    }

    var body: some View {
        HStack(spacing: 6) {
            Circle().fill(Self.color(engine)).frame(width: 8, height: 8)
            Text(Self.label(engine)).lineLimit(1)
        }
        .font(.caption.weight(.medium)).foregroundStyle(.secondary)
        .padding(.horizontal, 10).padding(.vertical, 5)
        .background(Color(.systemBackground).opacity(0.7), in: Capsule())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Transcribing with \(Self.label(engine))")
    }
}

/// Ramona and Frito, the same renders as in the app, blinking now and then.
struct Cat: View {
    let name: String
    let pose: String
    @State private var blinking = false

    var body: some View {
        let file = "\(name)_\(pose)\(blinking ? "_blink" : "")"
        Group {
            if let image = UIImage(named: file) ?? UIImage(named: "\(name)_\(pose)") {
                Image(uiImage: image).resizable().scaledToFit()
            }
        }
        .frame(width: 52, height: 80)
        .accessibilityHidden(true)
        .task(id: pose) {
            // Each cat keeps its own rhythm, so they don't blink together.
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(Double.random(in: 2.5...6)))
                blinking = true
                try? await Task.sleep(for: .milliseconds(160))
                blinking = false
            }
        }
    }
}

/// Bars that move with the voice; while transcribing they settle into a slow ripple.
struct Waveform: View {
    let level: Float
    let working: Bool
    private let shape: [CGFloat] = [0.35, 0.55, 0.8, 0.5, 0.95, 0.65, 1.0, 0.7, 0.9, 0.55, 0.75, 0.45, 0.3]

    var body: some View {
        TimelineView(.animation) { context in
            let t = context.date.timeIntervalSinceReferenceDate
            HStack(alignment: .center, spacing: 5) {
                ForEach(shape.indices, id: \.self) { i in
                    let wobble = CGFloat(0.5 + 0.5 * sin(t * 7 + Double(i) * 0.9))
                    let ripple = CGFloat(0.5 + 0.5 * sin(t * 3 - Double(i) * 0.6))
                    let h = working ? 0.18 + 0.3 * ripple * shape[i]
                        : 0.1 + shape[i] * (0.15 + 0.85 * CGFloat(level)) * (0.75 + 0.25 * wobble)
                    Capsule()
                        .fill(working ? Color.secondary : green)
                        .frame(width: 5, height: max(5, 56 * min(1, h)))
                }
            }
            .frame(maxHeight: .infinity)
        }
        .animation(.easeOut(duration: 0.08), value: level)
    }
}

struct Pressable: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .opacity(configuration.isPressed ? 0.85 : 1)
            .animation(.easeOut(duration: 0.1), value: configuration.isPressed)
    }
}

struct Key<Label: View>: View {
    let fill: Color
    let label: String
    let action: () -> Void
    @ViewBuilder let content: () -> Label

    var body: some View {
        Button(action: action) {
            content()
                .font(.system(size: 17)).foregroundStyle(.primary)
                .frame(maxWidth: .infinity, minHeight: 44)
                .background(fill, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .shadow(color: .black.opacity(0.25), radius: 0, y: 1)
        }
        .buttonStyle(Pressable())
        .accessibilityLabel(label)
    }
}

/// Delete: once on touch, then again and again, faster, while held.
struct RepeatKey<Label: View>: View {
    let label: String
    let action: () -> Void
    @ViewBuilder let content: () -> Label
    @State private var timer: Timer?
    @State private var down = false

    var body: some View {
        content()
            .font(.system(size: 17)).foregroundStyle(.primary)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(down ? keyFill : specialFill, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .shadow(color: .black.opacity(0.25), radius: 0, y: 1)
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { _ in
                    guard !down else { return }
                    down = true
                    action()
                    var count = 0
                    timer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { _ in
                        count += 1
                        if count > 4 { MainActor.assumeIsolated { action() } }
                    }
                }
                .onEnded { _ in down = false; timer?.invalidate(); timer = nil })
            .accessibilityLabel(label)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { action() }
    }
}

/// The globe: tap for the next keyboard, hold for the list. UIKit handles both, but only from a real UIControl.
private struct GlobeKey: UIViewRepresentable {
    let controller: UIInputViewController
    func makeUIView(context: Context) -> UIButton {
        let b = UIButton(type: .system)
        b.setImage(UIImage(systemName: "globe", withConfiguration: UIImage.SymbolConfiguration(pointSize: 16, weight: .medium)), for: .normal)
        b.tintColor = .label
        b.accessibilityLabel = "Next keyboard"
        b.addTarget(controller, action: #selector(UIInputViewController.handleInputModeList(from:with:)), for: .allTouchEvents)
        return b
    }
    func updateUIView(_ view: UIButton, context: Context) {}
}

/// A small round key like ✕ and ✓, for delete and return.
private struct RoundKey<Content: View>: View {
    let label: String
    var repeats = false
    let action: () -> Void
    @ViewBuilder let content: () -> Content
    @State private var timer: Timer?
    @State private var down = false

    var body: some View {
        content()
            .font(.system(size: 15, weight: .semibold)).foregroundStyle(.primary)
            .frame(width: 40, height: 40).background(Color(.systemBackground), in: Circle())
            .shadow(color: .black.opacity(0.12), radius: 1, y: 1)
            .padding(.leading, 6)
            .contentShape(Circle())
            .accessibilityLabel(label).accessibilityAddTraits(.isButton)
            // One touch handler only: a tap handler beside it would win and swallow the press.
            // Delete fires on touch, then repeats while held; Return fires on touch.
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { _ in
                    guard !down else { return }
                    down = true
                    action()
                    guard repeats else { return }
                    timer = Timer.scheduledTimer(withTimeInterval: 0.45, repeats: false) { _ in
                        MainActor.assumeIsolated {
                            guard down else { return }
                            timer = Timer.scheduledTimer(withTimeInterval: 0.08, repeats: true) { _ in
                                MainActor.assumeIsolated { action() }
                            }
                        }
                    }
                }
                .onEnded { _ in down = false; timer?.invalidate(); timer = nil })
            .accessibilityAction { action() }
    }
}

/// Plays a looping two-second black video, 16 by 16 pixels, muted, in a 2-point layer that can't be seen.
/// Playing video holds the display awake; the clip is made once, on first use, so nothing extra ships.
@MainActor
final class StayAwake {
    private var player: AVQueuePlayer?
    private var looper: AVPlayerLooper?
    private var layer: AVPlayerLayer?
    private var wanted = false

    private static let clip = FileManager.default.temporaryDirectory.appendingPathComponent("stay-awake.mp4")

    func start(in view: UIView) {
        wanted = true
        guard player == nil else { return }
        Task { [weak self, weak view] in
            guard await Self.makeClip(), let self, self.wanted, self.player == nil, let view else { return }
            let item = AVPlayerItem(url: Self.clip)
            let p = AVQueuePlayer()
            p.isMuted = true
            p.preventsDisplaySleepDuringVideoPlayback = true
            looper = AVPlayerLooper(player: p, templateItem: item)
            let l = AVPlayerLayer(player: p)
            l.frame = CGRect(x: 0, y: 0, width: 2, height: 2)
            l.opacity = 0.02
            view.layer.addSublayer(l)
            layer = l; player = p
            p.play()
        }
    }

    func stop() {
        wanted = false
        player?.pause()
        looper?.disableLooping()
        layer?.removeFromSuperlayer()
        player = nil; looper = nil; layer = nil
    }

    private static func makeClip() async -> Bool {
        if FileManager.default.fileExists(atPath: clip.path) { return true }
        let tmp = clip.deletingLastPathComponent().appendingPathComponent("stay-awake-\(UUID().uuidString).mp4")
        guard let w = try? AVAssetWriter(outputURL: tmp, fileType: .mp4) else { return false }
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 16, AVVideoHeightKey: 16,
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: 16, kCVPixelBufferHeightKey as String: 16,
        ])
        w.add(input)
        guard w.startWriting() else { return false }
        w.startSession(atSourceTime: .zero)
        var buffer: CVPixelBuffer?
        CVPixelBufferCreate(nil, 16, 16, kCVPixelFormatType_32BGRA, nil, &buffer)
        guard let b = buffer else { return false }
        CVPixelBufferLockBaseAddress(b, [])
        memset(CVPixelBufferGetBaseAddress(b), 0, CVPixelBufferGetDataSize(b))
        CVPixelBufferUnlockBaseAddress(b, [])
        for i in 0...4 {
            while !input.isReadyForMoreMediaData { try? await Task.sleep(for: .milliseconds(10)) }
            adaptor.append(b, withPresentationTime: CMTime(value: CMTimeValue(i), timescale: 2))
        }
        input.markAsFinished()
        await w.finishWriting()
        guard w.status == .completed else { return false }
        try? FileManager.default.moveItem(at: tmp, to: clip)
        return FileManager.default.fileExists(atPath: clip.path)
    }
}
