import AppIntents
import SwiftUI
import WidgetKit

// The Home Screen widget and the Control Center button: start and stop listening.
// Start opens Turnwise, because iOS lets an app turn the microphone on only while it is open.

struct StopListening: AppIntent {
    static let title: LocalizedStringResource = "Stop listening"
    func perform() async throws -> some IntentResult {
        ListenShared.requestStop()
        return .result()
    }
}

struct StartListening: AppIntent {
    static let title: LocalizedStringResource = "Start listening"
    func perform() async throws -> some IntentResult & OpensIntent {
        ListenShared.requestStart()
        return .result(opensIntent: OpenURLIntent(ListenShared.startURL))
    }
}

struct ListenToggle: SetValueIntent {
    static let title: LocalizedStringResource = "Turnwise listening"
    @Parameter(title: "Listening") var value: Bool
    // A control's intent has one result type, so both ways open the app: on, to start the microphone
    // (only allowed in the foreground); off, after already telling a running app to stop.
    func perform() async throws -> some IntentResult & OpensIntent {
        if value { ListenShared.requestStart() } else { ListenShared.requestStop() }
        return .result(opensIntent: OpenURLIntent(value ? ListenShared.startURL : ListenShared.stopURL))
    }
}

struct ListenEntry: TimelineEntry {
    let date: Date
    let listening: Bool
}

struct ListenProvider: TimelineProvider {
    func placeholder(in context: Context) -> ListenEntry { ListenEntry(date: .now, listening: false) }
    func getSnapshot(in context: Context, completion: @escaping (ListenEntry) -> Void) {
        completion(ListenEntry(date: .now, listening: ListenShared.listening))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<ListenEntry>) -> Void) {
        completion(Timeline(entries: [ListenEntry(date: .now, listening: ListenShared.listening)], policy: .never))
    }
}

private let green = Color(red: 0.11, green: 0.73, blue: 0.33)

struct ListenWidgetView: View {
    let entry: ListenEntry
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: entry.listening ? "ear.fill" : "ear")
                    .foregroundStyle(entry.listening ? green : .secondary)
                Text("Turnwise").font(.caption).foregroundStyle(.secondary)
            }
            Text(entry.listening ? "Listening" : "Not listening")
                .font(.headline).foregroundStyle(.white)
            Spacer(minLength: 0)
            if entry.listening {
                Button(intent: StopListening()) {
                    Label("Stop", systemImage: "stop.fill").frame(maxWidth: .infinity)
                }
                .tint(.white.opacity(0.2))
            } else {
                // A plain link: the surest way for a widget to open its app. The app starts listening on
                // the link, or on the request left in the App Group if the link is lost.
                Link(destination: ListenShared.startURL) {
                    Label("Start", systemImage: "play.fill")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.black)
                        .frame(maxWidth: .infinity).padding(.vertical, 8)
                        .background(green, in: Capsule())
                }
            }
        }
        .containerBackground(for: .widget) { Color(red: 0.07, green: 0.07, blue: 0.07) }
    }
}

struct ListenWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "ListenWidget", provider: ListenProvider()) { ListenWidgetView(entry: $0) }
            .configurationDisplayName("Turnwise listening")
            .description("Start or stop the always-on listener.")
            .supportedFamilies([.systemSmall])
    }
}

struct ListenControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "ListenControl") {
            ControlWidgetToggle("Turnwise", isOn: ListenShared.listening, action: ListenToggle()) { on in
                Label(on ? "Listening" : "Not listening", systemImage: on ? "ear.fill" : "ear")
            }
            .tint(green)
        }
        .displayName("Turnwise listening")
        .description("Start or stop the always-on listener.")
    }
}

@main
struct ListenWidgets: WidgetBundle {
    var body: some Widget {
        ListenWidget()
        ListenControl()
    }
}
