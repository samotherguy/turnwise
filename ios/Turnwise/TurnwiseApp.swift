import Shared
import SwiftUI

// The whole UI is Compose, from the shared Kotlin module; this is only the window around it.
@main
struct TurnwiseApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea()
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        return MainViewControllerKt.MainViewController(turnwiseUrl: bundled("turnwise-url"), wakerUrl: bundled("waker-url"))
    }

    /// An address written into the app at build time from android/local.properties (see project.yml).
    private func bundled(_ name: String) -> String {
        let file = Bundle.main.url(forResource: name, withExtension: "txt")
        return file.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
