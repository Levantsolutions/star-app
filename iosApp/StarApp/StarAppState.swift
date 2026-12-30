import StarCore
import SwiftUI

/// The app's state on iOS (I8a, D-345): the shared core's app model ([IosApp], Android's AppViewModel), held for as
/// long as the window lives, and the screen it is on, published for SwiftUI. The model runs on the main thread and
/// tells each new screen through one watch; nothing of a session or a person is read here, only which screen.
@MainActor
final class StarAppState: ObservableObject {
    /// The app's version as the platform reads it (D-116), the project's MARKETING_VERSION (a gate test holds them equal).
    static let marketingVersion = "0.1.0"

    let app: IosApp
    @Published private(set) var screen: ScreenKind
    private var watching: Watch?

    init() {
        // The bundled demo (shared/demo/demo-v1.json), or none; its progress lives in memory until I5e.
        let made: IosApp = IosApp(demoText: DemoBundleKt.bundledDemoText(), appVersion: StarAppState.marketingVersion,
                                  demoStore: MemoryDemoProgressStore())
        app = made
        screen = made.screenKind()
        // Weakly, so a window's state can go with the window (the I8a review's L2); the watch runs on the main queue.
        watching = made.watchScreen { [weak self] next in
            self?.screen = next
        }
    }

    /// The window is gone: the watch and everything the model started end.
    func stop() {
        watching?.cancel()
        watching = nil
        app.close()
    }
}
