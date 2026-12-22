import AppKit
import AVFoundation
import Observation

/// One dictation at a time: the key goes down, the microphone comes on; the key comes up, the text is written and
/// pasted. The microphone is off the rest of the time.
@MainActor @Observable
final class Dictation {
    static let shared = Dictation()

    enum Phase { case idle, listening, working, said }
    private(set) var phase = Phase.idle
    /// Listening without the key held, after two quick taps.
    private(set) var locked = false
    private(set) var note = ""
    /// What you say is about the text already there: Shift was held with the key.
    private(set) var fixing = false
    /// What the last fix suggested remembering, for the menu. Kept only if you choose it.
    private(set) var lessons: [FixLesson] = []
    private(set) var startedAt = Date()
    var level: Float = 0
    var live = ""
    /// The last few texts, for the menu; forgotten when the app quits.
    private(set) var recent: [String] = []

    @ObservationIgnored let hotkey = Hotkey()
    @ObservationIgnored private let capture = Capture()
    @ObservationIgnored private var engine: AVAudioEngine?
    @ObservationIgnored private var context = FieldContext()
    @ObservationIgnored private var pieces: Pieces?
    /// What it has written in this box so far, so a fix knows what "it" is.
    @ObservationIgnored private var memory = FixMemory()
    @ObservationIgnored private var tick: Task<Void, Never>?
    @ObservationIgnored private var tapWait: Task<Void, Never>?
    @ObservationIgnored private var job: Task<Void, Never>?

    func install() {
        hotkey.press = { [weak self] in self?.pressed() }
        hotkey.release = { [weak self] in self?.released() }
        hotkey.shift = { [weak self] in if self?.phase == .listening { self?.fixing = true } }
        hotkey.otherKey = { [weak self] esc in
            guard let self else { return }
            if esc ? phase == .listening || phase == .working : phase == .listening && !locked { cancel() }
        }
        Task {
            // macOS hands over keys only to an app that was already allowed when it asked.
            while !AXIsProcessTrusted() { try? await Task.sleep(for: .seconds(1)) }
            hotkey.start()
        }
        Task { await OnDevice.prepare(locale: DictationEngine.locale) }
    }

    // MARK: The key

    private func pressed() {
        if tapWait != nil { tapWait?.cancel(); tapWait = nil; locked = true; return }   // the second tap
        if locked { return finish() }
        if phase != .working { start() }
    }

    private func released() {
        guard phase == .listening, !locked else { return }
        if Date().timeIntervalSince(startedAt) > 0.35 { return finish() }
        // A short tap: the first of two, or nothing.
        tapWait = Task {
            try? await Task.sleep(for: .milliseconds(350))
            guard !Task.isCancelled else { return }
            tapWait = nil
            cancel()
        }
    }

    // MARK: Recording

    func start() {
        guard !FocusedField.secret else { return say("Not in password boxes") }
        switch AVCaptureDevice.authorizationStatus(for: .audio) {
        case .authorized: break
        case .notDetermined: return AVCaptureDevice.requestAccess(for: .audio) { _ in }
        default: return say("Turnwise may not use the microphone")
        }
        startedAt = Date()
        locked = false; fixing = false; live = ""; level = 0; note = ""
        FocusedField.wake()
        context = FocusedField.context()
        let e = AVAudioEngine()
        let format = e.inputNode.outputFormat(forBus: 0)
        guard format.sampleRate > 0 else { return say("No microphone") }
        capture.inputFormat = format
        capture.begin(locale: DictationEngine.locale, words: DictationEngine.words)
        e.inputNode.installTap(onBus: 0, bufferSize: 2048, format: format) { [capture] buffer, _ in capture.add(buffer) }
        do { try e.start() } catch { capture.end().2(); return say("The microphone is busy") }
        engine = e
        phase = .listening
        Pill.shared.show()
        let p = DictationSettings.shared.engine == "server" ? Pieces(context: context) : nil
        pieces = p
        if p != nil { warm() }
        tick = Task { [capture] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(500))
                if Task.isCancelled { return }
                p?.check(capture)
                if Date().timeIntervalSince(startedAt) > 300 { return finish() }   // like the phones: five minutes at most
            }
        }
    }

    private func finish() {
        guard phase == .listening else { return }
        phase = .working
        locked = false
        job = Task {
            // The last word often ends just after the key comes up.
            try? await Task.sleep(for: .milliseconds(150))
            let (wav, device, drop) = stopMicrophone()
            guard !Task.isCancelled else { return drop() }
            let sent = pieces
            pieces = nil
            if fixing { return await fix(wav: wav, device: device, drop: drop) }
            let (text, used) = await DictationEngine.transcribe(wav: wav, pieces: sent, device: device, drop: drop, context: context)
            guard !Task.isCancelled else { return }
            guard !text.isEmpty else {
                return say(SpeechModel.missing ? "The Mac's speech model isn't available" : "Didn't catch that")
            }
            // "Change Friday to Monday", said about what is already there.
            if used == "server", DictationEngine.saidEdit, let region = FocusedField.region(last: memory.typed) {
                fixing = true
                if let out = await DictationEngine.fix(message: region.text.trimmingCharacters(in: .whitespacesAndNewlines), wav: nil, feedback: text, context: context) {
                    guard !Task.isCancelled else { return }
                    return await swap(region, out)
                }
                guard !Task.isCancelled else { return }
            }
            recent = Array(([text] + recent.filter { $0 != text }).prefix(5))
            // Talking on from a word needs a space first.
            let joins = context.before.last.map { !$0.isWhitespace && !"([{\"'“‘/@#".contains($0) } ?? false
            let typed = joins && !".,?!;:\n".contains(text.first!) ? " " + text : text
            FocusedField.type(typed)
            memory.add(typed, before: context.before)
            if used == "fallback" { say("Couldn't reach Turnwise AI, so this Mac wrote it") } else { phase = .idle; Pill.shared.hide() }
        }
    }

    /// Shift was held: the recording says what to change.
    private func fix(wav: Data?, device: () async -> String, drop: () -> Void) async {
        guard let region = FocusedField.region(last: memory.typed) else { drop(); return say("Can't read the text here to fix it") }
        let message = region.text.trimmingCharacters(in: .whitespacesAndNewlines)
        var out: (text: String, lessons: [FixLesson])?
        if DictationSettings.shared.engine == "server" {
            out = await DictationEngine.fix(message: message, wav: wav, feedback: "", context: context)
        }
        if out == nil {
            let said = await device()
            guard !said.isEmpty else { return say("Didn't catch that") }
            out = await DictationEngine.fixHere(message: message, said: said).map { ($0, []) }
        } else { drop() }
        guard !Task.isCancelled else { return }
        guard let out else { return say("Couldn't fix it") }
        await swap(region, out)
    }

    private func swap(_ region: FocusedField.Region, _ out: (text: String, lessons: [FixLesson])) async {
        lessons = out.lessons
        recent = Array(([out.text] + recent.filter { $0 != out.text }).prefix(5))
        if await FocusedField.replace(region, with: out.text) {
            memory.settled(FixRegion.fit(region.text, out.text))
            return say("Fixed. ⌘Z puts it back")
        }
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(out.text, forType: .string)
        say("Couldn't swap it in, so it's copied. ⌘V pastes it")
    }

    func save(_ l: FixLesson) {
        DictationSettings.shared.save(l)
        lessons.removeAll { $0 == l }
    }

    func cancel() {
        tapWait?.cancel(); tapWait = nil
        job?.cancel(); job = nil
        if phase == .listening { stopMicrophone().2() }
        pieces = nil; locked = false
        phase = .idle
        Pill.shared.hide()
    }

    private func stopMicrophone() -> (Data?, () async -> String, () -> Void) {
        tick?.cancel(); tick = nil
        engine?.inputNode.removeTap(onBus: 0)
        engine?.stop()
        engine = nil
        return capture.end()
    }

    /// Says something in the pill for a moment.
    private func say(_ message: String) {
        phase = .said
        note = message
        Pill.shared.show()
        Task {
            try? await Task.sleep(for: .seconds(2.5))
            if phase == .said && note == message { phase = .idle; Pill.shared.hide() }
        }
    }

    /// Has the server load its models while you are still talking.
    private func warm() {
        guard let url = URL(string: DictationEngine.serverURL + "/api/dictate/warm") else { return }
        var req = URLRequest(url: url, timeoutInterval: 5)
        req.httpMethod = "POST"
        Task.detached { _ = try? await URLSession.shared.data(for: req) }
    }
}
