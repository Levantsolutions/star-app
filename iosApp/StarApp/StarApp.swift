import SwiftUI

/// The iOS app (M8, step I2b; docs/IOS.md). One window with the shell; the real screens come from step I8 on.
@main
struct StarApp: App {
    var body: some Scene {
        WindowGroup {
            ShellView()
        }
    }
}
