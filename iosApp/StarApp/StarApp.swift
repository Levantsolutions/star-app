import SwiftUI

/// The iOS app (M8, step I2b; docs/IOS.md). One window with the shell; the real screens come from step I8 on.
@main
struct StarApp: App {
    /// I5d (D-324): the Keychain is cleared after a reinstall before anything reads it. Z3 (D-327): then the cover window
    /// is installed, which lies over anything presented above the shell while a scene is not active.
    init() {
        StarSecureStore.prepare()
        StarCoverWindow.install()
    }

    var body: some Scene {
        WindowGroup {
            ShellRoot()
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
