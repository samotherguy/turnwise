import ActivityKit
import AppIntents
import Foundation

/// The Lock Screen banner shown while Turnwise listens. iOS asks for one whenever an app starts recording
/// from a widget or control without coming to the front, so the person always knows the microphone is on.
struct ListenActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var since: Date
    }
}

// These intents are compiled into the app and the widget extension. Audio-recording intents in both
// run inside the app (started in the background if need be), which is what lets them use the microphone.

struct StartListening: AudioRecordingIntent, LiveActivityIntent {
    static let title: LocalizedStringResource = "Start listening"
    static let description = IntentDescription("Starts Turnwise's always-on listener without opening the app.")

    func perform() async throws -> some IntentResult {
        #if !WIDGET_EXTENSION
        await ListenBridge.shared.startFromIntent()
        #endif
        return .result()
    }
}

struct StopListening: AudioRecordingIntent, LiveActivityIntent {
    static let title: LocalizedStringResource = "Stop listening"

    func perform() async throws -> some IntentResult {
        #if WIDGET_EXTENSION
        ListenShared.requestStop()
        #else
        await ListenBridge.shared.stopFromIntent()
        #endif
        return .result()
    }
}

struct ListenToggle: SetValueIntent, AudioRecordingIntent, LiveActivityIntent {
    static let title: LocalizedStringResource = "Turnwise listening"
    @Parameter(title: "Listening") var value: Bool

    func perform() async throws -> some IntentResult {
        #if !WIDGET_EXTENSION
        if value { await ListenBridge.shared.startFromIntent() } else { await ListenBridge.shared.stopFromIntent() }
        #endif
        return .result()
    }
}
