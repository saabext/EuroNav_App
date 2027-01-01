import EuroNavKit
import SwiftUI

/// A teljes felületet a közös Kotlin-kód adja; ez csak az iPhone-os keret.
@main
struct EuroNavApp: App {
    var body: some Scene {
        WindowGroup {
            Screen().ignoresSafeArea()
        }
    }
}

private struct Screen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.mainViewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
