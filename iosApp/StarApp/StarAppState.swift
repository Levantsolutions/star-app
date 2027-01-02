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
    /// The demo picker's school while it shows a school's role step (the same screen kind as the list), else nil.
    @Published private(set) var pickerSchool: String?
    /// Ends the model when this state goes with its window (R2's M1 on #267): no window leaves its model running.
    private let ending: StarWindowEnd

    init() {
        // The bundled demo (shared/demo/demo-v1.json), or none; its progress lives in memory (D-330). The Keychain's
        // session entries go to the process's one session run (D-338); a later window's are not used.
        let made: IosApp = IosApp(demoText: DemoBundleKt.bundledDemoText(), appVersion: StarAppState.marketingVersion,
                                  demoStore: MemoryDemoProgressStore(), keychain: StarSessionEntries.stores)
        let closer: StarWindowEnd = StarWindowEnd(app: made)
        app = made
        ending = closer
        screen = made.screenKind()
        pickerSchool = made.pickerSchoolId()
        // Weakly, so the state can go with its window; the watch runs on the main queue.
        closer.watch = made.watchScreen { [weak self] next, school in
            self?.screen = next
            self?.pickerSchool = school
        }
    }

    /// Ends the watch and the model now, before the state goes (a test's own window).
    func stop() {
        let closer: StarWindowEnd = ending
        closer.finish()
    }
}

/// What a window's state ends when it goes: its watch and its model. A plain class, so its own deinit (not the main
/// actor's state's) does the ending, on whatever thread releases it: both calls are safe from any thread (D-345).
final class StarWindowEnd {
    let app: IosApp
    var watch: Watch?

    init(app: IosApp) {
        self.app = app
    }

    func finish() {
        watch?.cancel()
        watch = nil
        app.close()
    }

    deinit {
        finish()
    }
}
