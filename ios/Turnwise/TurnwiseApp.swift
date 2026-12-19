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
        // Written at build time from android/local.properties (see project.yml).
        let file = Bundle.main.url(forResource: "turnwise-url", withExtension: "txt")
        let url = file.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
        return MainViewControllerKt.MainViewController(turnwiseUrl: url)
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
