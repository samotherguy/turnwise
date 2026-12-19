import SwiftUI

/// The page shown when the keyboard opens Turnwise to start dictation. iOS gives apps no way to jump back to
/// the app you came from, so it points at the two ways the system offers: the "‹ App" link at the top left
/// and a swipe right along the bottom edge. It goes away by itself once you leave.
@MainActor
final class DictationWelcome: ObservableObject {
    static let shared = DictationWelcome()
    @Published var visible = false
    /// Nil while the microphone is being set up, then "" when ready, or what went wrong.
    @Published var problem: String? = nil

    func show() {
        problem = nil
        visible = true
        Task {
            await DictationService.shared.openSession()
            let s = DictationShared.read()
            problem = s.phase == .error ? s.detail : ""
        }
    }
}

private let green = Color(red: 0.11, green: 0.73, blue: 0.33)

struct DictationWelcomeView: View {
    @ObservedObject var model: DictationWelcome
    @State private var nudge = false

    var body: some View {
        ZStack {
            Color(red: 0.07, green: 0.07, blue: 0.08).ignoresSafeArea()
            VStack(spacing: 0) {
                // Points at the system's "‹ App" link, which sits just above, in the status bar.
                HStack(alignment: .top, spacing: 6) {
                    Image(systemName: "arrow.up.left")
                        .font(.system(size: 26, weight: .bold)).foregroundStyle(green)
                        .offset(x: nudge ? -4 : 2, y: nudge ? -4 : 2)
                    Text("Tap ‹ up here to go back")
                        .font(.headline).foregroundStyle(.white)
                        .padding(.top, 14)
                    Spacer()
                }
                .padding(.leading, 18).padding(.top, 4)

                Spacer()
                HStack(alignment: .bottom, spacing: 28) {
                    CatPicture(name: "ramona_alert").frame(width: 96, height: 140)
                    CatPicture(name: "frito_alert").frame(width: 86, height: 140)
                }
                Text("Dictation is on")
                    .font(.system(size: 30, weight: .bold)).foregroundStyle(.white)
                    .padding(.top, 22)
                status.padding(.top, 10)
                Text("Go back to your app and tap “Tap to talk”.\nYou won't need this screen again for a while.")
                    .font(.body).foregroundStyle(Color(white: 0.7)).multilineTextAlignment(.center)
                    .padding(.top, 18).padding(.horizontal, 32)
                Spacer()

                Button("Stay in Turnwise") { model.visible = false }
                    .font(.subheadline).foregroundStyle(Color(white: 0.55))
                    .padding(.bottom, 18)
                // The other way back: a swipe right along the bottom edge.
                VStack(spacing: 8) {
                    Text("or swipe right along the bottom edge")
                        .font(.subheadline.weight(.medium)).foregroundStyle(.white)
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color(white: 0.25)).frame(width: 150, height: 6)
                        Image(systemName: "hand.point.up.left.fill")
                            .font(.system(size: 22)).foregroundStyle(green)
                            .offset(x: nudge ? 120 : 0, y: 14)
                    }
                    .frame(width: 150, height: 30, alignment: .top)
                }
                .padding(.bottom, 6)
            }
        }
        .onAppear {
            withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) { nudge = true }
        }
    }

    @ViewBuilder private var status: some View {
        switch model.problem {
        case nil:
            HStack(spacing: 8) { ProgressView().tint(.white); Text("Getting the microphone ready…") }
                .font(.subheadline).foregroundStyle(Color(white: 0.7))
        case ""?:
            HStack(spacing: 8) { Circle().fill(green).frame(width: 9, height: 9); Text("Microphone ready") }
                .font(.subheadline.weight(.medium)).foregroundStyle(green)
        case let p?:
            Text(p).font(.subheadline).foregroundStyle(.orange).multilineTextAlignment(.center).padding(.horizontal, 32)
        }
    }
}

/// One of the cat renders bundled in the app's cats folder.
struct CatPicture: View {
    let name: String
    var body: some View {
        if let path = Bundle.main.path(forResource: name, ofType: "png", inDirectory: "cats"), let image = UIImage(contentsOfFile: path) {
            Image(uiImage: image).resizable().scaledToFit()
        }
    }
}
