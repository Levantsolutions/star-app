import SwiftUI
import UIKit

/// Whether the screen is being captured: recorded, mirrored or shared (D-357, the liaison's ruling). The set-up key and
/// the recovery codes hide while it is. UIKit alone, one reader in one file: the scene's capture state on iOS 17 and
/// later, the window's own screen on iOS 16, with no UIScreen.main. The page reads it through this probe, drawn behind
/// it, and takes the state as an input, so a test draws both states without a recording.
struct StarCaptureWatch: UIViewRepresentable {
    let tell: (Bool) -> Void

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(whenChanged: @escaping (Bool) -> Void) {
        self.tell = whenChanged
    }

    func makeUIView(context: Context) -> StarCaptureProbe {
        StarCaptureProbe(told: tell)
    }

    func updateUIView(_ uiView: StarCaptureProbe, context: Context) {}
}

/// The probe: an empty view that takes no touch and is no VoiceOver element, telling its watcher each change.
final class StarCaptureProbe: UIView {
    let told: (Bool) -> Void
    var watching: NSObjectProtocol?

    init(told: @escaping (Bool) -> Void) {
        self.told = told
        super.init(frame: CGRect())
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        if #available(iOS 17.0, *) {
            registerForTraitChanges([UITraitSceneCaptureState.self]) { [weak self] (_: StarCaptureProbe, _: UITraitCollection) in
                self?.look()
            }
        } else {
            watching = NotificationCenter.default.addObserver(forName: UIScreen.capturedDidChangeNotification, object: nil,
                                                              queue: OperationQueue.main) { [weak self] _ in
                self?.look()
            }
        }
    }

    required init?(coder: NSCoder) {
        nil
    }

    deinit {
        if let watching {
            NotificationCenter.default.removeObserver(watching)
        }
    }

    /// UIView's own does nothing, so this one reads the state once the probe is in a window.
    override func didMoveToWindow() {
        look()
    }

    func look() {
        if #available(iOS 17.0, *) {
            told(traitCollection.sceneCaptureState == UISceneCaptureState.active)
        } else {
            told(window?.windowScene?.screen.isCaptured ?? false)
        }
    }
}
