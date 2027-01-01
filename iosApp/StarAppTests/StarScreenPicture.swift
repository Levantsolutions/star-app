import SwiftUI
import UIKit
import XCTest

/// D-331 (the liaison's ruling on run 53102711980): a screen drawn as the app draws it, for the render tests'
/// evidence images. ImageRenderer draws only what SwiftUI rasterizes itself; Apple's documentation says it "does not
/// include views whose contents are composited by Core Animation layers, such as more complex controls and
/// containers", and draws a placeholder for those. So a ScrollView came out as its background alone, and every
/// picker image was the same. This helper hosts the view in a window of the test host's scene, lays it out, and
/// draws the window's hierarchy, at scale 2.
@MainActor
enum StarScreenPicture {
    /// [view] drawn [width] points wide, and [height] tall, or as tall as it needs when no height is given.
    static func draw<Content: View>(_ view: Content, width: CGFloat, height: CGFloat? = nil) throws -> UIImage {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the test host has no window scene")
        let host = UIHostingController(rootView: view)
        host.view.backgroundColor = .clear
        let fitted = host.sizeThatFits(in: CGSize(width: width, height: height ?? CGFloat.greatestFiniteMagnitude))
        let size = CGSize(width: width, height: height ?? ceil(fitted.height))
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = host
        window.isHidden = false
        defer { window.isHidden = true }
        host.view.frame = window.bounds
        host.view.setNeedsLayout()
        host.view.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        var drawn = false
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            drawn = host.view.drawHierarchy(in: host.view.bounds, afterScreenUpdates: true)
        }
        XCTAssertTrue(drawn, "the screen's hierarchy did not draw")
        return image
    }
}
