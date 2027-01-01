@testable import StarApp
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
    /// [view] drawn [width] points wide, and [height] tall, or as tall as it needs when no height is given, in the
    /// light or dark look [isDark]: the UIKit parts (a caret, scroll indicators, materials) take the window's look,
    /// so it is set to the one the view draws in (R2's L1 on #279).
    static func draw<Content: View>(_ view: Content, width: CGFloat, height: CGFloat? = nil, isDark: Bool) throws -> UIImage {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the test host has no window scene")
        let host = UIHostingController(rootView: view)
        host.overrideUserInterfaceStyle = isDark ? .dark : .light
        host.view.backgroundColor = .clear
        let fitted = host.sizeThatFits(in: CGSize(width: width, height: height ?? CGFloat.greatestFiniteMagnitude))
        let size = CGSize(width: width, height: height ?? ceil(fitted.height))
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.overrideUserInterfaceStyle = isDark ? .dark : .light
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

    /// True when [image] holds more than one colour in the band from [top] to [bottom], as fractions of its height:
    /// a band that drew nothing is one flat colour (R2's L2 and L3 on #279). No threshold beyond "more than one".
    static func drewSomething(_ image: UIImage, top: CGFloat, bottom: CGFloat) throws -> Bool {
        let picture = try XCTUnwrap(image.cgImage, "the image has no bitmap")
        let width = picture.width, height = picture.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn = bytes.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(data: raw.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.draw(picture, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        XCTAssertTrue(drawn, "no bitmap to read the image into")
        let first = max(0, min(height - 1, Int(CGFloat(height) * top)))
        let last = max(first, min(height - 1, Int(CGFloat(height) * bottom)))
        let start = first * width * 4
        let reference = Array(bytes[start ..< start + 4])
        for row in first ... last {
            for column in 0 ..< width where Array(bytes[(row * width + column) * 4 ..< (row * width + column) * 4 + 4]) != reference {
                return true
            }
        }
        return false
    }

}

/// R2's L2 and L3 on #279: the band check's plant. A blank view is one flat colour, so it fails; a ScrollView with
/// words passes, which ImageRenderer would have drawn as its background alone.
@MainActor
final class StarScreenPictureTests: XCTestCase {
    func testABlankViewDrawsNothingAndAScrollViewsWordsDraw() throws {
        for isDark in [false, true] {
            let canvas = StarColorSet.of(isDark: isDark).canvas
            let blank = try StarScreenPicture.draw(canvas.ignoresSafeArea(), width: 390, height: 400, isDark: isDark)
            XCTAssertFalse(try StarScreenPicture.drewSomething(blank, top: 0, bottom: 1), "a blank view, dark \(isDark)")
            let words = ScrollView { Text(verbatim: "Demo text").font(.largeTitle).padding(40) }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(canvas.ignoresSafeArea())
            let drawn = try StarScreenPicture.draw(words, width: 390, height: 400, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(drawn, top: 0, bottom: 1), "a ScrollView's words, dark \(isDark)")
        }
    }
}
