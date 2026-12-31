import SwiftUI
import UIKit

/// Z3 (D-327): the cover as a window of its own, above the alert level, so that a view presented over the shell (a
/// confirmation's alert, StarConfirm) is covered too: ShellRoot's overlay lies inside the shell's window and the
/// alert sits above it. Whenever a scene is about to stop being active its cover is shown, and when it is active again
/// the cover is hidden; a scene that closes drops its window. One window per scene, so on iPad only the window that
/// went to the background is covered (#259 review Z2). The cover is never made key, so input and focus stay with the
/// scene's own window, and it holds ShellCover alone: the wordmark, no pupil's data and no state. A hidden window is
/// out of the view tree VoiceOver reads, and its elements are marked hidden from VoiceOver too when it is hidden
/// (D-327), so VoiceOver never stops on it once the scene is active.
enum StarCoverWindow {
    @MainActor private static var covers: [ObjectIdentifier: UIWindow] = [:]

    /// Called once, from the app's init (manifest_gate pins the call there).
    @MainActor static func install() {
        NotificationCenter.default.addObserver(forName: UIScene.willDeactivateNotification, object: nil,
                                               queue: OperationQueue.main) { note in
            let scene = note.object as? UIWindowScene
            MainActor.assumeIsolated { cover(scene) }
        }
        NotificationCenter.default.addObserver(forName: UIScene.didActivateNotification, object: nil,
                                               queue: OperationQueue.main) { note in
            let scene = note.object as? UIWindowScene
            MainActor.assumeIsolated { uncover(scene) }
        }
        NotificationCenter.default.addObserver(forName: UIScene.didDisconnectNotification, object: nil,
                                               queue: OperationQueue.main) { note in
            let scene = note.object as? UIWindowScene
            MainActor.assumeIsolated { drop(scene) }
        }
    }

    @MainActor private static func cover(_ scene: UIWindowScene?) {
        guard let scene else { return }
        if covers[ObjectIdentifier(scene)] == nil {
            let window = UIWindow(windowScene: scene)
            window.windowLevel = UIWindow.Level.alert + 1
            window.rootViewController = UIHostingController(rootView: ShellCover())
            covers[ObjectIdentifier(scene)] = window
        }
        covers[ObjectIdentifier(scene)]?.isHidden = false
        covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden = false
    }

    @MainActor private static func uncover(_ scene: UIWindowScene?) {
        guard let scene else { return }
        covers[ObjectIdentifier(scene)]?.accessibilityElementsHidden = true
        covers[ObjectIdentifier(scene)]?.isHidden = true
    }

    @MainActor private static func drop(_ scene: UIWindowScene?) {
        guard let scene else { return }
        covers[ObjectIdentifier(scene)]?.isHidden = true
        covers[ObjectIdentifier(scene)] = nil
    }
}
