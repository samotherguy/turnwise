import AppKit
import SwiftUI

let green = Color(red: 0.12, green: 0.73, blue: 0.33)

/// The small bar at the bottom of the screen while you talk. It never takes the keyboard from the app you are in.
@MainActor
final class Pill {
    static let shared = Pill()
    private let panel: NSPanel

    private init() {
        panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 520, height: 130), styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        panel.level = .statusBar
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.hasShadow = false
        panel.ignoresMouseEvents = true
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]
        panel.contentView = NSHostingView(rootView: PillView())
    }

    func show() {
        // The screen with the keyboard focus, just above the Dock.
        guard let area = NSScreen.main?.visibleFrame else { return }
        panel.setFrameOrigin(NSPoint(x: area.midX - panel.frame.width / 2, y: area.minY + 12))
        panel.orderFrontRegardless()
    }

    func hide() { panel.orderOut(nil) }
}

struct PillView: View {
    private var d: Dictation { .shared }

    var body: some View {
        VStack(spacing: 6) {
            Spacer(minLength: 0)
            if d.phase == .listening && !d.live.isEmpty {
                Text(d.live).font(.callout).lineLimit(2).truncationMode(.head).multilineTextAlignment(.center)
                    .foregroundStyle(.white.opacity(0.85))
                    .padding(.horizontal, 14).padding(.vertical, 7)
                    .background(.black.opacity(0.78), in: RoundedRectangle(cornerRadius: 12))
            }
            HStack(alignment: .center, spacing: 10) {
                Cat(name: "ramona", pose: pose)
                if d.phase == .said {
                    Text(d.note).font(.callout.weight(.medium)).foregroundStyle(.white)
                } else {
                    Waveform(level: d.level, working: d.phase == .working).frame(width: 110, height: 30)
                    if d.fixing { Text(d.phase == .working ? "Fixing it" : "Say what to change").font(.caption.weight(.medium)).foregroundStyle(.white.opacity(0.7)) }
                    if d.locked { Text("Tap to finish").font(.caption.weight(.medium)).foregroundStyle(.white.opacity(0.7)) }
                }
                Cat(name: "frito", pose: pose)
            }
            .padding(.horizontal, 14).frame(height: 50)
            .background(Color(white: 0.09), in: Capsule())
            .overlay(Capsule().strokeBorder(.white.opacity(0.12)))
        }
        .padding(.bottom, 6)
        .frame(width: 520, height: 130)
        .environment(\.colorScheme, .dark)
    }

    private var pose: String { d.phase == .working ? "think" : d.phase == .said ? "sit" : "alert" }
}

/// Ramona and Frito, the same renders as on the phones.
struct Cat: View {
    let name: String
    let pose: String
    var body: some View {
        if let url = Bundle.main.url(forResource: "\(name)_\(pose)", withExtension: "png", subdirectory: "cats"), let image = NSImage(contentsOf: url) {
            Image(nsImage: image).resizable().scaledToFit().frame(width: 32, height: 42).accessibilityHidden(true)
        }
    }
}

/// Bars that move with the voice; while transcribing they settle into a slow ripple. Same as on the keyboards.
struct Waveform: View {
    let level: Float
    let working: Bool
    private let shape: [CGFloat] = [0.35, 0.55, 0.8, 0.5, 0.95, 0.65, 1.0, 0.7, 0.9, 0.55, 0.75, 0.45, 0.3]

    var body: some View {
        TimelineView(.animation) { context in
            let t = context.date.timeIntervalSinceReferenceDate
            HStack(spacing: 4) {
                ForEach(shape.indices, id: \.self) { i in
                    let wobble = CGFloat(0.5 + 0.5 * sin(t * 7 + Double(i) * 0.9)), ripple = CGFloat(0.5 + 0.5 * sin(t * 3 - Double(i) * 0.6))
                    let h = working ? 0.18 + 0.3 * ripple * shape[i] : 0.1 + shape[i] * (0.15 + 0.85 * CGFloat(level)) * (0.75 + 0.25 * wobble)
                    Capsule().fill(working ? Color.secondary : green).frame(width: 4, height: max(4, 30 * min(1, h)))
                }
            }
            .frame(maxHeight: .infinity)
        }
        .animation(.easeOut(duration: 0.08), value: level)
    }
}
