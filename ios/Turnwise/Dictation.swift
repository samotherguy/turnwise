import AVFoundation
import Shared
import Speech
#if canImport(FoundationModels)
import FoundationModels
#endif

/// Dictation for the Turnwise keyboard, run inside the app because a keyboard may not use the microphone.
///
/// Opening turnwise://dictate starts a session: the microphone stays on in the background for a few minutes
/// (shared with the listener if that is running). While it lasts, the keyboard's mic button starts and stops
/// one utterance at a time. Each utterance is transcribed on this phone with Apple's recogniser, or, when
/// Settings says Server, by the Turnwise server, falling back to the phone if the server is slow or away.
@MainActor
final class DictationService {
    static let shared = DictationService()

    /// How long the microphone stays ready after you last dictate, from Settings: 5 or 60 minutes, or 0 for
    /// until you end it (stored as 30 days; iOS may still close the app before then).
    private static var sessionSeconds: Double {
        let minutes = Int(DictationSettings.shared.sessionMinutes)
        return minutes > 0 ? Double(minutes) * 60 : 30 * 24 * 3600
    }

    private var engine: AVAudioEngine?
    private var state = DictationShared.read()
    private var expiry: Task<Void, Never>?
    /// Like Wispr Flow, one dictation ends by itself after five minutes.
    private var autoStop: Task<Void, Never>?
    private let capture = Capture()
    /// With Turnwise AI on, the dictation so far goes to the server in pieces while you talk.
    private var pieces: Pieces?
    private var pieceTick: Task<Void, Never>?

    func install() {
        state.phase = .idle
        state.aliveUntil = 0
        DictationShared.write(state)
        DictationShared.observe(DictationShared.startNote) { [weak self] in self?.startUtterance() }
        DictationShared.observe(DictationShared.stopNote) { [weak self] in Task { await self?.stopUtterance() } }
        DictationShared.observe(DictationShared.cancelNote) { [weak self] in self?.cancelUtterance() }
        DictationShared.observe(DictationShared.endNote) { [weak self] in self?.endSession() }
        DictationShared.observe(DictationShared.lessonNote) { Self.saveLessons() }
        DictationShared.observe(DictationShared.learnNote) { [weak self] in Task { await self?.learn() } }
        DictationShared.observe(DictationShared.editNote) { [weak self] in Task { await self?.applyEdit() } }
        Self.saveLessons()
        // Settings says whether the smart clean-up can run on this phone.
        var smart = false
        if #available(iOS 26, *) { smart = SystemLanguageModel.default.availability == .available }
        UserDefaults.standard.set(smart, forKey: "dictation_smart_on_phone")
    }

    // MARK: Session

    /// Starts or extends a session. Called when the keyboard opens the app.
    func openSession() async {
        guard await AVAudioApplication.requestRecordPermission() else {
            return fail("Turnwise may not use the microphone. Allow it in Settings › Privacy › Microphone.")
        }
        do { try attachMicrophone() } catch { return fail("The microphone is busy: \(error.localizedDescription)") }
        extend()
        state.phase = .idle
        state.detail = "Ready"
        state.engine = DictationSettings.shared.engine == "server" ? "server" : "device"
        DictationShared.write(state)
        if #available(iOS 26, *) { Task { await OnDevice.prepare(locale: DictationEngine.locale) } }
        if DictationSettings.shared.engine == "server", let url = URL(string: DictationEngine.serverURL + "/api/dictate/warm") {
            // Load the server's speech model and wake its language model now, not on the first word.
            var req = URLRequest(url: url, timeoutInterval: 5)
            req.httpMethod = "POST"
            Task.detached { _ = try? await URLSession.shared.data(for: req) }
        }
    }

    private func extend() {
        state.aliveUntil = Date().timeIntervalSince1970 + Self.sessionSeconds
        expiry?.cancel()
        expiry = Task { [weak self] in
            // A heartbeat every few seconds, so the keyboard can tell a live session from an app iOS has closed.
            while !Task.isCancelled, let self, self.state.aliveUntil > Date().timeIntervalSince1970 {
                DictationShared.write(self.state, notify: false)
                try? await Task.sleep(for: .seconds(4))
            }
            guard !Task.isCancelled else { return }
            self?.closeSession()
        }
    }

    /// The keyboard's End button: stop now, even mid-utterance.
    func endSession() {
        if state.phase == .listening || state.phase == .working { capture.end().2(); DictationShared.writeLive("") }
        expiry?.cancel()
        state.phase = .idle
        closeSession()
    }

    private func closeSession() {
        guard state.phase != .listening && state.phase != .working else { return extend() }
        detachMicrophone()
        state.aliveUntil = 0
        state.phase = .idle
        DictationShared.write(state)
    }

    /// Uses the listener's microphone when it is running, or starts one just for dictation.
    private func attachMicrophone() throws {
        if ListenCommands.shared.recording {
            if let e = engine { e.inputNode.removeTap(onBus: 0); e.stop(); engine = nil }
            capture.inputFormat = IosListener.shared.inputFormat
            IosListener.shared.tap = { [capture] buffer in capture.add(buffer) }
            return
        }
        if engine != nil { return }
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .default, options: [.mixWithOthers, .defaultToSpeaker, .allowBluetoothA2DP])
        try session.setActive(true)
        let e = AVAudioEngine()
        let format = e.inputNode.outputFormat(forBus: 0)
        capture.inputFormat = format
        e.inputNode.installTap(onBus: 0, bufferSize: 2048, format: format) { [capture] buffer, _ in capture.add(buffer) }
        e.prepare()
        try e.start()
        engine = e
    }

    private func detachMicrophone() {
        IosListener.shared.tap = nil
        if let e = engine {
            e.inputNode.removeTap(onBus: 0)
            e.stop()
            engine = nil
            if !ListenCommands.shared.listening { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
        }
    }

    // MARK: Utterances

    private func startUtterance() {
        guard state.alive else { return fail("Open Turnwise from the keyboard first.") }
        do { try attachMicrophone() } catch { return fail("The microphone is busy: \(error.localizedDescription)") }
        extend()
        capture.begin(locale: DictationEngine.locale, words: DictationEngine.words)
        autoStop?.cancel()
        autoStop = Task { [weak self] in
            try? await Task.sleep(for: .seconds(300))
            guard !Task.isCancelled else { return }
            await self?.stopUtterance()
        }
        state.phase = .listening
        state.detail = "Listening"
        state.engine = DictationSettings.shared.engine == "server" ? "server" : "device"
        DictationShared.write(state)
        pieceTick?.cancel()
        pieces = nil
        let ctx = DictationShared.readContext()
        if DictationSettings.shared.engine == "server" && ctx.fix == nil {
            let p = Pieces(context: ctx)
            pieces = p
            pieceTick = Task { [capture] in
                while !Task.isCancelled {
                    try? await Task.sleep(for: .milliseconds(500))
                    if !Task.isCancelled { p.check(capture) }
                }
            }
        }
    }

    private func stopUtterance() async {
        guard state.phase == .listening else { return }
        autoStop?.cancel()
        state.phase = .working
        state.detail = "Transcribing"
        DictationShared.write(state)
        pieceTick?.cancel()
        let sentInPieces = pieces
        pieces = nil
        let (wav, device, drop) = capture.end()
        NSLog("Turnwise dictation: engine %@, %d bytes of audio", DictationSettings.shared.engine, wav?.count ?? 0)
        let context = DictationShared.readContext()
        if let message = context.fix { return await finishFix(message: message, wav: wav, device: device, drop: drop, context: context) }
        let (text, used) = await DictationEngine.transcribe(wav: wav, pieces: sentInPieces, device: device, drop: drop, context: context)
        if !text.isEmpty { DictationSettings.shared.rememberDictation(text: text) }
        extend()
        state.id += 1
        state.text = text
        state.phase = text.isEmpty ? .error : .done
        if text.isEmpty {
            let missing = SpeechModel.missing
            state.detail = missing && used == "fallback" ? "Couldn't reach Turnwise AI, and this phone's speech model isn't available"
                : missing ? "This phone's speech model isn't available. Try Turnwise AI in Settings"
                : "Didn't catch that"
        } else {
            state.detail = "Transcribed on \(used == "server" ? "server" : used == "fallback" ? "this phone (server unavailable)" : "this phone")"
        }
        state.engine = used
        state.fixOf = nil; state.lessons = nil
        state.edit = used == "server" && DictationEngine.saidEdit ? true : nil
        DictationShared.write(state)
    }

    /// A spoken edit: the keyboard read the box; ask the server to apply what you said, and send back the result.
    /// If it can't, the words go back to be typed as you said them, so nothing is lost.
    private func applyEdit() async {
        guard let (text, said) = DictationShared.takeEdit() else { return }
        state.phase = .working; state.detail = "Changing it"
        DictationShared.write(state)
        let out = await Self.fix(message: text, wav: nil, feedback: said, context: DictationShared.readContext())
        extend()
        state.id += 1
        state.edit = nil
        if let out {
            state.text = out.text; state.fixOf = text; state.lessons = out.lessons
            state.detail = "Changed as you said"
        } else {
            state.text = said; state.fixOf = nil; state.lessons = nil
            state.detail = "Couldn't make that change, so it's typed as you said it."
        }
        state.phase = .done
        DictationShared.write(state)
    }

    /// After Fix: what you said about the message goes to the server with the message; the keyboard swaps in
    /// the corrected one. If the server's GPU is taken, it gets this phone's transcript of what you said instead.
    private func finishFix(message: String, wav: Data?, device: () async -> String, drop: () -> Void, context: FieldContext) async {
        var out = await Self.fix(message: message, wav: wav, feedback: "", context: context)
        if out == nil {
            let heard = await device()
            if !heard.isEmpty { out = await Self.fix(message: message, wav: nil, feedback: heard, context: context) }
        } else {
            drop()
        }
        extend()
        state.id += 1
        if let out {
            state.text = out.text
            state.fixOf = message
            state.lessons = out.lessons
            state.phase = .done
            state.detail = "Fixed on Turnwise AI"
        } else {
            state.fixOf = nil; state.lessons = nil
            state.phase = .error
            state.detail = "Couldn't fix it: Turnwise AI didn't answer within two minutes. Try again later."
        }
        DictationShared.write(state)
    }

    /// POST /api/dictate/fix. Nil if the server is away, busy or slow.
    private static func fix(message: String, wav: Data?, feedback: String, context: FieldContext) async -> (text: String, lessons: [FixLesson])? {
        guard !DictationEngine.serverURL.isEmpty, let url = URL(string: DictationEngine.serverURL + "/api/dictate/fix") else { return nil }
        let boundary = "turnwise-\(UUID().uuidString)"
        var body = Data()
        func field(_ s: String) { body.append(s.data(using: .utf8)!) }
        func text(_ name: String, _ value: String) {
            if !value.isEmpty { field("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n") }
        }
        text("text", message)
        text("feedback", feedback)
        text("lang", DictationSettings.shared.language)
        text("style", DictationEngine.style)
        text("field", context.field)
        text("words", DictationCleanup.shared.targets(words: DictationEngine.words).joined(separator: "\n"))
        text("rules", DictationSettings.shared.rules.joined(separator: "\n"))
        if let wav {
            field("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"feedback.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
            body.append(wav)
            field("\r\n")
        }
        field("--\(boundary)--\r\n")
        var req = URLRequest(url: url, timeoutInterval: 120)   // the server may wake the LLM box first
        req.httpMethod = "POST"
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        guard let (data, resp) = try? await URLSession.shared.upload(for: req, from: body),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let fixed = json["text"] as? String, !fixed.isEmpty else { return nil }
        #if DEBUG
        NSLog("Turnwise dictation: fix heard: %@", json["feedback"] as? String ?? "")
        #endif
        let lessons = (json["lessons"] as? [[String: Any]] ?? []).map {
            FixLesson(kind: $0["kind"] as? String ?? "", heard: $0["heard"] as? String ?? "", word: $0["word"] as? String ?? "",
                      everywhere: $0["everywhere"] as? Bool ?? false, rule: $0["rule"] as? String ?? "")
        }
        return (fixed, lessons)
    }

    /// The keyboard saw you change some of its words by hand: which were words it misheard?
    private func learn() async {
        guard let (typed, edited) = DictationShared.takeLearn(), DictationSettings.shared.engine == "server",
              !DictationEngine.serverURL.isEmpty, let url = URL(string: DictationEngine.serverURL + "/api/dictate/learn") else { return }
        var form = URLComponents()
        form.queryItems = [URLQueryItem(name: "typed", value: typed), URLQueryItem(name: "edited", value: edited),
                           URLQueryItem(name: "words", value: DictationCleanup.shared.targets(words: DictationEngine.words).joined(separator: "\n"))]
        var req = URLRequest(url: url, timeoutInterval: 15)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        req.httpBody = form.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B").data(using: .utf8)
        guard let (data, resp) = try? await URLSession.shared.data(for: req), (resp as? HTTPURLResponse)?.statusCode == 200,
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        let lessons = (json["lessons"] as? [[String: Any]] ?? []).map {
            FixLesson(kind: $0["kind"] as? String ?? "", heard: $0["heard"] as? String ?? "", word: $0["word"] as? String ?? "",
                      everywhere: $0["everywhere"] as? Bool ?? false, rule: $0["rule"] as? String ?? "")
        }
        state.suggested = lessons
        state.suggestId = (state.suggestId ?? 0) + 1
        DictationShared.write(state)
    }

    /// The lessons you tapped Save on in the keyboard, added to the word list or your rules.
    static func saveLessons() {
        for l in DictationShared.takeLessons() {
            Lesson(kind: l.kind, heard: l.heard, word: l.word, everywhere: l.everywhere, rule: l.rule).save(prefs: DictationSettings.shared)
        }
    }

    /// The keyboard's ✕: throw the recording away.
    private func cancelUtterance() {
        autoStop?.cancel()
        pieceTick?.cancel(); pieces = nil     // the server forgets an unfinished session by itself
        guard state.phase == .listening || state.phase == .working else { return }
        capture.end().2()
        DictationShared.writeLive("")
        DictationShared.writeLevel(0)
        state.phase = .idle
        state.detail = ""
        DictationShared.write(state)
    }

    private func fail(_ message: String) {
        state.phase = .error
        state.detail = message
        DictationShared.write(state)
    }
}
