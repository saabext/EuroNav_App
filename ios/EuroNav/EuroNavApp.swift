import EuroNavKit
import SwiftUI

/// A teljes felületet a közös Kotlin-kód adja; ez csak az iPhone-os keret.
@main
struct EuroNavApp: App {
    var body: some Scene {
        WindowGroup {
            AppScreen().ignoresSafeArea()
        }
    }
}

/// A `Context` nevet a közös kód is használja, ezért kell a teljes alakja.
private struct AppScreen: UIViewControllerRepresentable {
    func makeUIViewController(context: UIViewControllerRepresentableContext<AppScreen>) -> UIViewController {
        MainViewControllerKt.mainViewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: UIViewControllerRepresentableContext<AppScreen>) {}
}
