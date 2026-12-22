import AVFoundation
import ServiceManagement
import SwiftUI

/// The app's one window: the two permissions first, then the same choices as in the phone's dictation settings.
struct SettingsView: View {
    @AppStorage("dictation_hotkey") private var hotkey = Hotkey.Key.rightOption.rawValue
    @AppStorage("dictation_engine") private var engine = "device"
    @AppStorage("dictation_language") private var language = "en-IN"
    @AppStorage("dictation_style") private var style = "clean"
    @AppStorage("dictation_words") private var words = ""
    @AppStorage("dictation_rules") private var rules = ""
    @AppStorage("dictation_snippets") private var snippets = ""
    @AppStorage("turnwise_url") private var server = DictationSettings.demo
    @State private var atLogin = SMAppService.mainApp.status == .enabled
    @State private var mic = AVCaptureDevice.authorizationStatus(for: .audio) == .authorized
    @State private var access = AXIsProcessTrusted()
    @State private var tryIt = ""

    private var key: Hotkey.Key { Hotkey.Key(rawValue: hotkey) ?? .rightOption }

    var body: some View {
        Form {
            Section {
                permission("Microphone", "To hear you, only while you hold the key.", on: mic) {
                    if AVCaptureDevice.authorizationStatus(for: .audio) == .notDetermined {
                        AVCaptureDevice.requestAccess(for: .audio) { _ in }
                    } else { open("Privacy_Microphone") }
                }
                permission("Accessibility", "To notice the key and put the text where your cursor is.", on: access) {
                    // Adds the app to the list in System Settings and takes you there.
                    _ = AXIsProcessTrustedWithOptions(["AXTrustedCheckOptionPrompt": true] as CFDictionary)
                }
            } header: {
                Text(mic && access ? "Hold \(key.name) and talk" : "Two permissions to start")
            } footer: {
                Text("Let go and the text appears at your cursor, in any app. Tap the key twice to keep listening without holding it, and once more to finish. Esc throws it away.\n\nTo change what's already there, hold Shift as well and say what to change. It works on the text you selected, or the whole box.")
            }
            Section {
                TextField("Try it here", text: $tryIt, axis: .vertical).lineLimit(2...5)
            }
            Section {
                Picker("Key", selection: $hotkey) { ForEach(Hotkey.Key.allCases, id: \.rawValue) { Text($0.name) } }
                Picker("Transcribe on", selection: $engine) { Text("This Mac").tag("device"); Text("Turnwise AI").tag("server") }
                Picker("You speak", selection: $language) { Text("English").tag("en-IN"); Text("Hinglish").tag("hi-IN") }
                Picker("Writing style", selection: $style) { Text("Clean").tag("clean"); Text("Formal").tag("formal"); Text("Casual").tag("casual") }
                Toggle("Open at login", isOn: $atLogin).onChange(of: atLogin) { _, on in
                    do { if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() } } catch { atLogin = !on }
                }
            } footer: {
                Text(engine == "server" ? "Your voice goes to the server below. If it can't be reached, this Mac does the work." : "Works offline, and nothing leaves this Mac. Turnwise AI is better at mixed Hindi and English.")
            }
            Section {
                TextField("Turnwise address", text: $server)
                TextField("Your words", text: $words, prompt: Text("Names and terms, separated by commas"), axis: .vertical).lineLimit(1...4)
                TextField("Your rules", text: $rules, prompt: Text("One per line"), axis: .vertical).lineLimit(1...4)
                TextField("Shortcuts", text: $snippets, prompt: Text("my calendar link = https://…"), axis: .vertical).lineLimit(1...4)
            } footer: {
                Text("The address starts on the public demo, which is less accurate than your own server.")
            }
        }
        .formStyle(.grouped)
        .frame(width: 480, height: 640)
        .tint(green)
        .task {
            // System Settings doesn't tell us when you allow something, so look every second while this is open.
            while !Task.isCancelled {
                mic = AVCaptureDevice.authorizationStatus(for: .audio) == .authorized
                access = AXIsProcessTrusted()
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }

    private func permission(_ name: String, _ why: String, on: Bool, allow: @escaping () -> Void) -> some View {
        LabeledContent {
            if on { Label("Allowed", systemImage: "checkmark.circle.fill").foregroundStyle(green) } else { Button("Allow…", action: allow) }
        } label: { Text(name); Text(why) }
    }

    private func open(_ pane: String) {
        NSWorkspace.shared.open(URL(string: "x-apple.systempreferences:com.apple.preference.security?\(pane)")!)
    }
}
