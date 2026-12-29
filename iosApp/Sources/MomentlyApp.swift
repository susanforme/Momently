import Shared
import SwiftUI

@main
struct MomentlyApp: App {
    var body: some Scene {
        WindowGroup {
            LibraryView().ignoresSafeArea()
        }
    }
}

private struct LibraryView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
