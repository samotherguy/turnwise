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
    /// How long to wait for the server: 8 s, plus half a second per second of speech (its clean-up writes the
    /// whole text out again, about 15 s for a 40 s email draft), at most 30 s. Same as Android.
    static func serverTimeout(seconds: Double) -> TimeInterval { min(30, 8 + seconds / 2) }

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
        if #available(iOS 26, *) { Task { await OnDevice.prepare(locale: Self.locale) } }
        if DictationSettings.shared.engine == "server", let url = URL(string: Self.serverURL + "/api/dictate/warm") {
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
        capture.begin(locale: Self.locale, words: Self.words)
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
        var text = ""
        var used = "this phone"
        Self.saidEdit = false
        if DictationSettings.shared.engine == "server", let wav {
            // Sent in pieces while you talked: only the rest is left. If anything went wrong, send it whole.
            var t: String? = nil
            if let p = sentInPieces, p.index > 0 { t = await p.finish(wav: wav) }
            if t == nil { t = await Self.server(wav: wav, context: context) }
            if let t { text = t; used = "server" } else { used = "this phone (server unavailable)" }
        }
        if !text.isEmpty { drop() }
        if text.isEmpty {
            text = await device()
            if DictationSettings.shared.language.hasPrefix("hi") { text = Hinglish.shared.latin(text: text) }
            if !text.isEmpty, let smart = await Self.smartCleanup(text, context: context) { text = smart }
        }
        // Always last, whichever path the text took: your words spelt your way, fitted to the cursor.
        let cleanup = DictationCleanup.shared
        text = cleanup.expand(text: cleanup.rules(raw: text, context: Self.kotlin(context), words: Self.words),
                              snippets: DictationSettings.shared.snippetsText)
        if !text.isEmpty { DictationSettings.shared.rememberDictation(text: text) }
        extend()
        state.id += 1
        state.text = text
        state.phase = text.isEmpty ? .error : .done
        if text.isEmpty {
            let missing = SpeechModel.missing
            state.detail = missing && used.hasPrefix("this phone (") ? "Couldn't reach Turnwise AI, and this phone's speech model isn't available"
                : missing ? "This phone's speech model isn't available. Try Turnwise AI in Settings"
                : "Didn't catch that"
        } else {
            state.detail = "Transcribed on \(used)"
        }
        state.engine = used == "server" ? "server" : used.hasPrefix("this phone (") ? "fallback" : "device"
        state.fixOf = nil; state.lessons = nil
        state.edit = used == "server" && Self.saidEdit ? true : nil
        DictationShared.write(state)
    }

    /// The server's last answer said what you said was an instruction about the text, not words to type.
    nonisolated(unsafe) static var saidEdit = false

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
        guard !serverURL.isEmpty, let url = URL(string: serverURL + "/api/dictate/fix") else { return nil }
        let boundary = "turnwise-\(UUID().uuidString)"
        var body = Data()
        func field(_ s: String) { body.append(s.data(using: .utf8)!) }
        func text(_ name: String, _ value: String) {
            if !value.isEmpty { field("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n") }
        }
        text("text", message)
        text("feedback", feedback)
        text("lang", DictationSettings.shared.language)
        text("style", style)
        text("field", context.field)
        text("words", DictationCleanup.shared.targets(words: words).joined(separator: "\n"))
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
        NSLog("Turnwise dictation: fix heard: %@", json["feedback"] as? String ?? "")
        let lessons = (json["lessons"] as? [[String: Any]] ?? []).map {
            FixLesson(kind: $0["kind"] as? String ?? "", heard: $0["heard"] as? String ?? "", word: $0["word"] as? String ?? "",
                      everywhere: $0["everywhere"] as? Bool ?? false, rule: $0["rule"] as? String ?? "")
        }
        return (fixed, lessons)
    }

    /// The keyboard saw you change some of its words by hand: which were words it misheard?
    private func learn() async {
        guard let (typed, edited) = DictationShared.takeLearn(), DictationSettings.shared.engine == "server",
              !Self.serverURL.isEmpty, let url = URL(string: Self.serverURL + "/api/dictate/learn") else { return }
        var form = URLComponents()
        form.queryItems = [URLQueryItem(name: "typed", value: typed), URLQueryItem(name: "edited", value: edited),
                           URLQueryItem(name: "words", value: DictationCleanup.shared.targets(words: Self.words).joined(separator: "\n"))]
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

    // MARK: Engines

    private static var locale: Locale { Locale(identifier: DictationSettings.shared.language) }

    static var words: [String] { DictationSettings.shared.words }
    private static func kotlin(_ c: FieldContext) -> DictationContext { DictationContext(before: c.before, field: c.field) }
    static var style: String { DictationSettings.shared.style }

    /// Apple's on-device language model (iPhones with Apple Intelligence): the same clean-up the server does.
    /// Nil when the phone can't run it, it takes too long, or its answer lost part of what was said.
    private static func smartCleanup(_ raw: String, context: FieldContext) async -> String? {
        guard #available(iOS 26, *), SystemLanguageModel.default.availability == .available else { return nil }
        let cleanup = DictationCleanup.shared
        let instructions = cleanup.prompt(style: style, context: kotlin(context), words: words, rules: DictationSettings.shared.rules)
        let answer = await withTaskGroup(of: String?.self) { group in
            group.addTask {
                let session = LanguageModelSession(instructions: instructions)
                return try? await session.respond(to: cleanup.transcript(raw: raw)).content
            }
            group.addTask { try? await Task.sleep(for: .seconds(4)); return nil }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
        guard let answer = answer?.trimmingCharacters(in: .whitespacesAndNewlines),
              cleanup.plausible(cleaned: answer, raw: raw) else { return nil }
        return answer
    }

    static var serverURL: String {
        let saved = UserDefaults.standard.string(forKey: "turnwise_url")
        let bundled = Bundle.main.url(forResource: "turnwise-url", withExtension: "txt").flatMap { try? String(contentsOf: $0, encoding: .utf8) }
        return (saved ?? bundled ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "/ \n"))
    }

    /// POST /api/dictate (see docs/specs/dictation-endpoint.md). Nil if the server is away, slow or lacks the route.
    private static func server(wav: Data, context: FieldContext) async -> String? {
        guard !serverURL.isEmpty, let url = URL(string: serverURL + "/api/dictate") else { return nil }
        let boundary = "turnwise-\(UUID().uuidString)"
        var body = Data()
        func field(_ s: String) { body.append(s.data(using: .utf8)!) }
        func text(_ name: String, _ value: String) {
            field("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n")
        }
        text("lang", DictationSettings.shared.language)
        text("style", style)
        text("field", context.field)
        if !context.before.isEmpty { text("before", context.before) }
        let targets = DictationCleanup.shared.targets(words: words)
        if !targets.isEmpty { text("words", targets.joined(separator: "\n")) }
        let rules = DictationSettings.shared.rules
        if !rules.isEmpty { text("rules", rules.joined(separator: "\n")) }
        field("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"dictation.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
        body.append(wav)
        field("\r\n--\(boundary)--\r\n")
        var req = URLRequest(url: url, timeoutInterval: serverTimeout(seconds: Double(max(0, wav.count - 44)) / 32_000))
        req.httpMethod = "POST"
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        // "Warming" (503): the server's speech model had gone idle and is loading. Its text is much better than
        // the phone's, so ask again every 1.5 s for up to 9 s (same as Android).
        let until = Date().addingTimeInterval(9)
        while true {
            guard let (data, resp) = try? await URLSession.shared.upload(for: req, from: body) else { return nil }
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            if code == 200 {
                guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                      let text = json["text"] as? String else { return nil }
                // Stays in the phone's own log: what the speech model heard, and what the clean-up made of it.
                NSLog("Turnwise dictation: server heard: %@", json["raw"] as? String ?? "")
                NSLog("Turnwise dictation: server wrote: %@ (%d ms)", text, json["ms"] as? Int ?? 0)
                Self.saidEdit = json["edit"] as? Bool ?? false
                return text
            }
            NSLog("Turnwise dictation: server answered %d", code)
            if code != 503 || Date().addingTimeInterval(1.5) > until { return nil }
            try? await Task.sleep(for: .seconds(1.5))
        }
    }
}

/// Collects one utterance from the microphone (on the audio thread): fed live to the on-device recogniser,
/// and kept as 16 kHz mono 16-bit samples for the server.
final class Capture: @unchecked Sendable {
    var inputFormat: AVAudioFormat?
    private let lock = NSLock()
    private var active = false
    private var pcm = Data()
    private var toWav: AVAudioConverter?
    private let wavFormat = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16_000, channels: 1, interleaved: true)!
    private var device: AnyObject?   // OnDevice, iOS 26 and later

    func begin(locale: Locale, words: [String]) {
        lock.lock(); defer { lock.unlock() }
        pcm = Data()
        if #available(iOS 26, *) { (device as? OnDevice)?.cancel() }
        DictationShared.writeLive("")
        toWav = inputFormat.flatMap { AVAudioConverter(from: $0, to: wavFormat) }
        if #available(iOS 26, *), let f = inputFormat { device = OnDevice(locale: locale, input: f, words: words) } else { device = nil }
        active = true
    }

    func add(_ buffer: AVAudioPCMBuffer) {
        lock.lock(); defer { lock.unlock() }
        guard active else { return }
        if #available(iOS 26, *) { (device as? OnDevice)?.feed(buffer) }
        shareLevel(buffer)
        guard let conv = toWav else { return }
        let cap = AVAudioFrameCount(Double(buffer.frameLength) * 16_000 / buffer.format.sampleRate) + 16
        guard let out = AVAudioPCMBuffer(pcmFormat: wavFormat, frameCapacity: cap) else { return }
        var fed = false
        conv.convert(to: out, error: nil) { _, status in
            if fed { status.pointee = .noDataNow; return nil }
            fed = true; status.pointee = .haveData; return buffer
        }
        if let p = out.int16ChannelData { pcm.append(Data(bytes: p[0], count: Int(out.frameLength) * 2)) }
    }

    private var lastLevel = Date.distantPast

    /// Loudness for the keyboard's waveform, at most 15 times a second.
    private func shareLevel(_ buffer: AVAudioPCMBuffer) {
        guard Date().timeIntervalSince(lastLevel) > 1.0 / 15, let ch = buffer.floatChannelData, buffer.frameLength > 0 else { return }
        lastLevel = Date()
        let n = Int(buffer.frameLength)
        var sum: Float = 0
        for i in 0..<n { sum += ch[0][i] * ch[0][i] }
        let db = 20 * log10(max(sqrt(sum / Float(n)), 1e-6))
        DictationShared.writeLevel(min(1, max(0, (db + 62) / 38)))
    }

    /// How many bytes of 16 kHz samples have been kept so far.
    func size() -> Int { lock.lock(); defer { lock.unlock() }; return pcm.count }

    /// A copy of the samples from byte `from` to `to` (each clamped to what has been kept).
    func copy(_ from: Int, _ to: Int) -> Data {
        lock.lock(); defer { lock.unlock() }
        let a = min(from, pcm.count), b = min(to, pcm.count)
        return a < b ? pcm.subdata(in: a..<b) : Data()
    }

    /// Stops collecting. Returns the WAV for the server, and a way to get the on-device text.
    /// Call `drop` when that text isn't wanted: iOS allows only a couple of recognisers at once, and one
    /// left running blocks every dictation after it.
    func end() -> (Data?, () async -> String, () -> Void) {
        lock.lock(); defer { lock.unlock() }
        active = false
        DictationShared.writeLevel(0)
        let wav = pcm.isEmpty ? nil : Self.wav(pcm)
        let d = device
        device = nil
        return (wav, {
            if #available(iOS 26, *), let d = d as? OnDevice { return await d.finish() }
            return ""
        }, {
            if #available(iOS 26, *) { (d as? OnDevice)?.cancel() }
        })
    }

    static func wav(_ samples: Data) -> Data {
        var h = Data()
        func u32(_ v: UInt32) { withUnsafeBytes(of: v.littleEndian) { h.append(contentsOf: $0) } }
        func u16(_ v: UInt16) { withUnsafeBytes(of: v.littleEndian) { h.append(contentsOf: $0) } }
        h.append("RIFF".data(using: .ascii)!); u32(UInt32(36 + samples.count)); h.append("WAVEfmt ".data(using: .ascii)!)
        u32(16); u16(1); u16(1); u32(16_000); u32(32_000); u16(2); u16(16)
        h.append("data".data(using: .ascii)!); u32(UInt32(samples.count))
        return h + samples
    }
}

/// A short diary for diagnosis: tmp/dictation.log inside the app.
func dlog(_ msg: String) {
    let url = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("dictation.log")
    let line = "\(Date().formatted(date: .omitted, time: .standard)) \(msg)\n"
    if let h = try? FileHandle(forWritingTo: url) { h.seekToEndOfFile(); h.write(line.data(using: .utf8)!); try? h.close() }
    else { try? line.data(using: .utf8)!.write(to: url) }
}

/// Set when Apple's recogniser says its model can't run here (the simulator, or a phone without it).
enum SpeechModel { nonisolated(unsafe) static var missing = false }

/// Apple's on-device recogniser (SpeechAnalyzer with DictationTranscriber), fed as the person speaks so the
/// text is ready almost as soon as they stop.
@available(iOS 26, *)
final class OnDevice: @unchecked Sendable {
    private let transcriber: DictationTranscriber
    private let analyzer: SpeechAnalyzer
    private let input: AsyncStream<AnalyzerInput>.Continuation
    private var converter: AVAudioConverter?
    private var format: AVAudioFormat?
    private let source: AVAudioFormat
    private var collected: Task<String, Never>?
    private var pending: [AVAudioPCMBuffer] = []

    /// Downloads the language's model if it isn't on the phone yet (needs a connection the first time).
    static func prepare(locale: Locale) async {
        let t = DictationTranscriber(locale: locale, preset: .progressiveShortDictation)
        dlog("asset status \(await AssetInventory.status(forModules: [t]))")
        do {
            if let req = try await AssetInventory.assetInstallationRequest(supporting: [t]) { try await req.downloadAndInstall(); dlog("asset installed") }
        } catch { dlog("asset error \(error)") }
    }

    init(locale: Locale, input source: AVAudioFormat, words: [String]) {
        self.source = source
        transcriber = DictationTranscriber(locale: locale, preset: .progressiveShortDictation)
        analyzer = SpeechAnalyzer(modules: [transcriber])
        let (stream, cont) = AsyncStream<AnalyzerInput>.makeStream()
        input = cont
        let t = transcriber, a = analyzer
        // The results stream ends after the last words; text it never marks final still counts.
        collected = Task {
            var done = "", latest = ""
            do {
                for try await r in t.results {
                    let text = String(r.text.characters)
                    if r.isFinal { done += text; latest = "" } else { latest = text }
                    DictationShared.writeLive(done + latest)
                }
                SpeechModel.missing = false
            } catch {
                dlog("results error \(error)")
                if (error as NSError).code == 4 { SpeechModel.missing = true }
            }
            return done + latest
        }
        Task { [weak self] in
            await OnDevice.prepare(locale: locale)
            let best = await SpeechAnalyzer.bestAvailableAudioFormat(compatibleWith: [t], considering: source)
            dlog("best format \(String(describing: best))")
            self?.setFormat(best)
            // Your words as hints, so the recogniser expects "Turnwise" rather than "turn wise".
            if !words.isEmpty {
                let hints = AnalysisContext()
                hints.contextualStrings[.general] = words
                try? await a.setContext(hints)
            }
            // Start only once the model is in place; audio spoken meanwhile waits in the stream.
            do { try await a.start(inputSequence: stream) } catch { dlog("start error \(error)") }
        }
    }

    private let lock = NSLock()

    private func setFormat(_ best: AVAudioFormat?) {
        lock.lock(); defer { lock.unlock() }
        // The recogniser takes 16-bit samples only; when it names no format, use 16 kHz mono 16-bit.
        let f = best?.commonFormat == .pcmFormatInt16 ? best!
            : AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: best?.sampleRate ?? 16_000, channels: 1, interleaved: true)!
        format = f
        converter = AVAudioConverter(from: source, to: f)
        let waiting = pending
        pending = []
        waiting.forEach(push)
    }

    func feed(_ buffer: AVAudioPCMBuffer) {
        lock.lock(); defer { lock.unlock() }
        guard format != nil else { pending.append(copy(buffer)); return }
        push(buffer)
    }

    private func push(_ buffer: AVAudioPCMBuffer) {
        guard let conv = converter, let f = format else { return }
        let cap = AVAudioFrameCount(Double(buffer.frameLength) * f.sampleRate / buffer.format.sampleRate) + 16
        guard let out = AVAudioPCMBuffer(pcmFormat: f, frameCapacity: cap) else { return }
        var fed = false
        conv.convert(to: out, error: nil) { _, status in
            if fed { status.pointee = .noDataNow; return nil }
            fed = true; status.pointee = .haveData; return buffer
        }
        if out.frameLength > 0 { input.yield(AnalyzerInput(buffer: out)) }
    }

    /// The tap reuses its buffers, so ones held for later are copied.
    private func copy(_ b: AVAudioPCMBuffer) -> AVAudioPCMBuffer {
        let c = AVAudioPCMBuffer(pcmFormat: b.format, frameCapacity: b.frameLength)!
        c.frameLength = b.frameLength
        if let s = b.floatChannelData, let d = c.floatChannelData {
            for ch in 0..<Int(b.format.channelCount) { d[ch].update(from: s[ch], count: Int(b.frameLength)) }
        }
        return c
    }

    /// Stops the recogniser without waiting for its text, so iOS can give the next dictation a new one.
    func cancel() {
        input.finish()
        collected?.cancel()
        let a = analyzer
        Task { await a.cancelAndFinishNow() }
    }

    func finish() async -> String {
        // Give a format still being worked out a moment, so the first words aren't lost.
        for _ in 0..<20 where format == nil { try? await Task.sleep(for: .milliseconds(100)) }
        input.finish()
        // Never leave the keyboard waiting: whatever the recogniser has after a few seconds is the answer.
        let a = analyzer, c = collected
        return await withTaskGroup(of: String?.self) { group in
            group.addTask {
                try? await a.finalizeAndFinishThroughEndOfInput()
                return await c?.value ?? ""
            }
            group.addTask { try? await Task.sleep(for: .seconds(8)); return nil }
            let first = await group.next() ?? nil
            group.cancelAll()
            // Always shut it down, even after a clean finish, so it never counts against the next one.
            await a.cancelAndFinishNow()
            return first ?? ""
        }
    }
}

/// One dictation sent to the server in pieces, cut at pauses while you talk (docs/specs/dictation-endpoint.md,
/// "In pieces"), so after ✓ only the last few seconds are left to transcribe and tidy. Where to cut is the shared
/// rule in DictationPieces, the same as on Android; pieces go one at a time, in order.
@MainActor
final class Pieces {
    let id = UUID().uuidString
    let context: FieldContext
    private(set) var index = 0
    private var sent = 0          // bytes of audio already sent
    private var measured = 0      // bytes whose loudness is in `rms`
    private var rms: [Float] = []
    private var failed = false
    private var last: Task<Void, Never>?
    private let frame = Int(DictationPieces.shared.FRAME_BYTES)

    init(context: FieldContext) { self.context = context }

    /// Every half second while listening: sends a piece if the shared rule says to cut.
    func check(_ c: Capture) {
        let have = c.size() / frame * frame
        if have > measured {
            let d = c.copy(measured, have)
            d.withUnsafeBytes { (raw: UnsafeRawBufferPointer) in
                let s = raw.bindMemory(to: Int16.self)
                let per = frame / 2
                for f in 0..<(s.count / per) {
                    var sum: Double = 0
                    for i in (f * per)..<((f + 1) * per) { let v = Double(s[i]); sum += v * v }
                    rms.append(Float((sum / Double(per)).squareRoot()))
                }
            }
            measured = have
        }
        let arr = KotlinFloatArray(size: Int32(rms.count))
        for (i, v) in rms.enumerated() { arr.set(index: Int32(i), value: v) }
        guard let cut = DictationPieces.shared.cut(rms: arr, from: Int32(sent / frame))?.intValue else { return }
        let audio = c.copy(sent, cut * frame)
        sent = cut * frame
        let i = index
        index += 1
        let before = last, ctx = context, id = id
        last = Task {
            await before?.value
            if self.failed { return }
            let fields = ["session": id, "index": "\(i)", "lang": DictationSettings.shared.language, "style": DictationService.style,
                          "field": ctx.field, "before": ctx.before,
                          "words": DictationCleanup.shared.targets(words: DictationService.words).joined(separator: "\n"),
                          "rules": DictationSettings.shared.rules.joined(separator: "\n")]
            let ok = (await Self.post("/api/dictate/piece", fields, audio, timeout: 10))?["ok"] as? Bool == true
            NSLog("Turnwise dictation: piece %d, %d ms, %@", i, audio.count / 32, ok ? "sent" : "failed")
            if !ok { self.failed = true }
        }
    }

    /// After ✓, with the whole recording: sends the rest. -> the whole text, or nil to send it whole instead.
    func finish(wav: Data) async -> String? {
        await last?.value
        if failed { return nil }
        let pcm = wav.dropFirst(44)
        let rest = pcm.count > sent ? Data(pcm.dropFirst(sent)) : Data()
        guard let json = await Self.post("/api/dictate/finish", ["session": id, "index": "\(index)"], rest,
                                         timeout: min(30, 10 + Double(rest.count) / 32_000 / 2)) else { return nil }
        NSLog("Turnwise dictation: server heard: %@", json["raw"] as? String ?? "")
        NSLog("Turnwise dictation: server wrote in %d pieces: %@ (%d ms after done)", json["pieces"] as? Int ?? 0,
              json["text"] as? String ?? "", json["ms"] as? Int ?? 0)
        let text = (json["text"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        DictationService.saidEdit = json["edit"] as? Bool ?? false
        return text.isEmpty ? nil : text
    }

    /// A multipart POST with a WAV file; the JSON answer, or nil for anything but 200.
    static func post(_ path: String, _ fields: [String: String], _ pcm: Data, timeout: TimeInterval) async -> [String: Any]? {
        guard !DictationService.serverURL.isEmpty, let url = URL(string: DictationService.serverURL + path) else { return nil }
        let boundary = "turnwise-\(UUID().uuidString)"
        var body = Data()
        func add(_ s: String) { body.append(s.data(using: .utf8)!) }
        for (k, v) in fields where !v.isEmpty { add("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(k)\"\r\n\r\n\(v)\r\n") }
        add("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"dictation.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
        body.append(Capture.wav(pcm))
        add("\r\n--\(boundary)--\r\n")
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.httpMethod = "POST"
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        guard let (data, resp) = try? await URLSession.shared.upload(for: req, from: body) else { return nil }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code != 200 { NSLog("Turnwise dictation: %@ answered %d", path, code); return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }
}
