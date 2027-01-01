import StarCore
import SwiftUI

/// The iOS app (M8, step I2b; docs/IOS.md). One window with the shell; the real screens come from step I8 on.
@main
struct StarApp: App {
    /// I6b (D-334): read in the App, the phase is the app's aggregate one, active when any scene is (ScenePhase's
    /// documentation), so a return to the foreground is seen once, whichever window comes back.
    @Environment(\.scenePhase) private var phase

    /// I5d (D-324): the Keychain is cleared after a reinstall before anything reads it. Z3 (D-327): then the cover window
    /// is installed, which lies over anything presented above the shell while a scene is not active. I6b (D-334): then
    /// the config run at the process start, which returns at once (an iOS build pins no keys, so it asks nothing).
    init() {
        StarSecureStore.prepare()
        StarCoverWindow.install()
        _ = IosConfig.shared.refresh()
    }

    var body: some Scene {
        WindowGroup {
            ShellRoot()
        }
        // I6b (D-334): the config run at each return to the foreground, as Android's onStart. The iOS 14 form
        // (onChange(of:perform:), deprecated from iOS 17; the project deploys to iOS 16). The first activation after a
        // launch asks again: the run's lock and its due check make that no second run.
        .onChange(of: phase) { next in
            if next == .active {
                _ = IosConfig.shared.refresh()
            }
        }
    }
}

/// I5a (D-321): whenever this window's scene is not active (the app switcher, a call, Control Centre), the cover lies
/// over the shell, so the snapshot the system keeps of the screen shows the wordmark only, never a pupil's data. The
/// phase is read in a view inside the window, so it is this scene's, not the app's aggregate: on iPad, a window in the
/// background is covered while another is active (#259 review Z2).
struct ShellRoot: View {
    @Environment(\.scenePhase) private var phase

    var body: some View {
        ShellView()
            .overlay {
                if phase != .active {
                    ShellCover()
                }
            }
    }
}
