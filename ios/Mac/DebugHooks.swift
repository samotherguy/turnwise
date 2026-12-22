#if DEBUG
import AppKit
import AVFoundation

/// For testing without hands: `-testWav file.wav` prints what a recording becomes, and the distributed notification
/// "turnwise.key" with "down", "up", "shift" or "esc" presses the hotkey as the keyboard would. Left out of release builds.
@MainActor
enum DebugHooks {
    static func run() -> Bool {
        DistributedNotificationCenter.default().addObserver(forName: .init("turnwise.key"), object: nil, queue: .main) { n in
            let what = n.object as? String, down = what == "down"
            MainActor.assumeIsolated {
                if what == "esc" {
                    for d in [true, false] { CGEvent(keyboardEventSource: nil, virtualKey: 53, keyDown: d)?.post(tap: .cghidEventTap) }
                    return
                }
                if what == "shift" {
                    let e = CGEvent(keyboardEventSource: nil, virtualKey: 56, keyDown: true)
                    e?.type = .flagsChanged
                    e?.flags = [.maskShift, CGEventFlags(rawValue: UInt64(DictationSettings.shared.hotkey.bit))]
                    e?.post(tap: .cghidEventTap)
                    return
                }
                let key = DictationSettings.shared.hotkey
                let e = CGEvent(keyboardEventSource: nil, virtualKey: CGKeyCode(key.code), keyDown: down)
                e?.type = .flagsChanged
                e?.flags = down ? CGEventFlags(rawValue: UInt64(key.bit) | CGEventFlags.maskAlternate.rawValue) : []
                e?.post(tap: .cghidEventTap)
            }
        }
        // "turnwise.select" with "start,length" selects text in the app in front.
        DistributedNotificationCenter.default().addObserver(forName: .init("turnwise.select"), object: nil, queue: .main) { n in
            let v = (n.object as? String ?? "").split(separator: ",").compactMap { Int($0) }
            guard v.count == 2 else { return }
            MainActor.assumeIsolated { FocusedField.select(CFRange(location: v[0], length: v[1])) }
        }
        // "turnwise.shot" with a folder: pictures of the app's own windows, and what is before the cursor right now.
        DistributedNotificationCenter.default().addObserver(forName: .init("turnwise.shot"), object: nil, queue: .main) { n in
            let folder = n.object as? String ?? NSTemporaryDirectory()
            MainActor.assumeIsolated {
                for (i, w) in NSApp.windows.enumerated() where w.isVisible && w.frame.width > 100 {
                    guard let v = w.contentView, let r = v.bitmapImageRepForCachingDisplay(in: v.bounds) else { continue }
                    v.cacheDisplay(in: v.bounds, to: r)
                    try? r.representation(using: .png, properties: [:])?.write(to: URL(fileURLWithPath: "\(folder)/window\(i).png"))
                }
                let state = "phase \(Dictation.shared.phase) locked \(Dictation.shared.locked) fixing \(Dictation.shared.fixing) note '\(Dictation.shared.note)' trusted \(AXIsProcessTrusted()) mic \(AVCaptureDevice.authorizationStatus(for: .audio).rawValue)\nlive '\(Dictation.shared.live)'\nfield \(FocusedField.context())\nrecent \(Dictation.shared.recent)\n"
                try? state.write(toFile: "\(folder)/state.txt", atomically: true, encoding: .utf8)
            }
        }
        guard let path = UserDefaults.standard.string(forKey: "testWav") else { return false }
        Task {
            await OnDevice.prepare(locale: DictationEngine.locale)
            let file = try AVAudioFile(forReading: URL(fileURLWithPath: path))
            let capture = Capture()
            capture.inputFormat = file.processingFormat
            capture.begin(locale: DictationEngine.locale, words: DictationEngine.words)
            while file.framePosition < file.length {
                let b = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: 2048)!
                try file.read(into: b)
                capture.add(b)
                try await Task.sleep(for: .milliseconds(20))
            }
            let (wav, device, drop) = capture.end()
            let t = Date()
            let (text, used) = await DictationEngine.transcribe(wav: wav, pieces: nil, device: device, drop: drop, context: FieldContext())
            print("RESULT [\(used)] \(String(format: "%.1f", Date().timeIntervalSince(t))) s: \(text)")
            exit(0)
        }
        return true
    }
}
#endif
