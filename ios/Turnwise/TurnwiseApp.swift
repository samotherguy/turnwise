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
        let url = Bundle.main.object(forInfoDictionaryKey: "TurnwiseURL") as? String ?? ""
        return MainViewControllerKt.MainViewController(turnwiseUrl: url)
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
