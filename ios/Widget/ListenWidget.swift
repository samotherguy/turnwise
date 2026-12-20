import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

// The Home Screen widget and the Control Center button: start and stop listening.
// Start runs inside the app without opening it (ListenActivity.swift); while listening, a Live Activity
// on the Lock Screen shows it and offers Stop.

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
                    Label("Stop", systemImage: "stop.fill")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                        .frame(maxWidth: .infinity).padding(.vertical, 8)
                        .background(.white.opacity(0.18), in: Capsule())
                }
                .buttonStyle(.plain)
            } else {
                Button(intent: StartListening()) {
                    Label("Start", systemImage: "play.fill")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.black)
                        .frame(maxWidth: .infinity).padding(.vertical, 8)
                        .background(green, in: Capsule())
                }
                .buttonStyle(.plain)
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

struct ListenLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: ListenActivityAttributes.self) { context in
            HStack(spacing: 12) {
                Image(systemName: "ear.fill").font(.title2).foregroundStyle(green)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Turnwise is listening").font(.headline).foregroundStyle(.white)
                    Text("Since \(context.state.since, style: .time)").font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer()
                Button(intent: StopListening()) {
                    Label("Stop", systemImage: "stop.fill")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                        .padding(.horizontal, 14).padding(.vertical, 8)
                        .background(.white.opacity(0.18), in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(16)
            .activityBackgroundTint(Color(red: 0.07, green: 0.07, blue: 0.07))
            .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: "ear.fill").foregroundStyle(green)
                }
                DynamicIslandExpandedRegion(.center) {
                    Text("Turnwise is listening")
                }
                DynamicIslandExpandedRegion(.bottom) {
                    Button(intent: StopListening()) { Label("Stop", systemImage: "stop.fill") }
                }
            } compactLeading: {
                Image(systemName: "ear.fill").foregroundStyle(green)
            } compactTrailing: {
                Text(context.state.since, style: .timer).monospacedDigit().frame(maxWidth: 44)
            } minimal: {
                Image(systemName: "ear.fill").foregroundStyle(green)
            }
        }
    }
}

@main
struct ListenWidgets: WidgetBundle {
    var body: some Widget {
        ListenWidget()
        ListenControl()
        ListenLiveActivity()
    }
}
