import Shared
import SwiftUI

@main
struct MomentlyApp: App {
    init() {
        ServerRefresh.shared.register()
    }

    var body: some Scene {
        WindowGroup {
            LibraryView().ignoresSafeArea()
        }
    }
}

private struct LibraryView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(
            enableRefresh: { ServerRefresh.shared.schedule(true) },
            disableRefresh: { ServerRefresh.shared.schedule(false) }
        )
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
