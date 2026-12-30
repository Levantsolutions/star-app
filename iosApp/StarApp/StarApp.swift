import SwiftUI

/// The iOS app (M8, step I2b; docs/IOS.md). One window with the shell; the real screens come from step I8 on.
/// I5a (D-321): whenever the scene is not active (the app switcher, a call, Control Centre), the cover lies over the
/// shell, so the snapshot the system keeps of the screen shows the wordmark only, never a pupil's data.
@main
struct StarApp: App {
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            ShellView()
                .overlay {
                    if phase != .active {
                        ShellCover()
                    }
                }
        }
    }
}
