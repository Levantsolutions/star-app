import SwiftUI
import UIKit

/// The type scale, one place for every screen, with exactly the Android values (StarTheme.kt's typography): headings
/// in Plus Jakarta Sans; body in Nunito on family and student screens (friendly, body 16), in Plus Jakarta Sans on staff
/// and finance screens (calmer and denser). Arabic: Noto Sans Arabic throughout, lines 4 taller, no letter spacing.
/// Sizes are points (Android's sp); each scales with Dynamic Type along the text style it names.
enum StarTextRole {
    case headlineMedium  // the greeting on the home screen
    case headlineSmall  // page titles
    case titleLarge  // tile labels
    case titleMedium  // section titles and card titles
    case titleSmall  // row titles
    case bodyLarge
    case bodyMedium
    case bodySmall
    case labelLarge  // the call to action only
    case labelMedium  // other buttons and chips
    case labelSmall  // badges, counts and small labels
}

/// One role's style: its font's PostScript name, size, line height, weight and letter spacing (Android's tracking).
struct StarTextStyle {
    let fontName: String
    let pointSize: CGFloat
    let rowHeight: CGFloat
    let faceWeight: Font.Weight
    let letterSpacing: CGFloat
    let scalesWith: Font.TextStyle

    /// The font, scaled with Dynamic Type along its text style.
    var starFont: Font {
        _ = StarFonts.ready  // the one way to a custom font, so it is never built before the fonts are registered
        return Font.custom(fontName, size: pointSize, relativeTo: scalesWith).weight(faceWeight)
    }

    /// The same face for a UIKit field (StarKit's secret field), at this role's weight, scaled with Dynamic Type.
    var starUIFont: UIFont {
        let heft: CGFloat = faceWeight == .heavy ? 800 : faceWeight == .bold ? 700 : faceWeight == .semibold ? 600
            : faceWeight == .medium ? 500 : 400
        return UIFontMetrics(forTextStyle: .callout).scaledFont(for: StarFonts.face(fontName, points: pointSize, wght: heft))
    }
}

enum StarType {
    /// [friendly]: family and student screens (Nunito body); [arabic]: the app shows Arabic.
    static func style(_ which: StarTextRole, friendly: Bool, arabic: Bool) -> StarTextStyle {
        _ = StarFonts.ready  // the fonts are registered before the first is built (D-340)
        let heading = arabic ? StarFonts.arabicName : StarFonts.uiName
        let reading = arabic ? StarFonts.arabicName : friendly ? StarFonts.familyName : StarFonts.uiName
        let extra: CGFloat = arabic ? 4 : 0

        func make(_ face: String, _ points: CGFloat, _ rows: CGFloat, _ heft: Font.Weight, _ track: CGFloat,
                  _ curve: Font.TextStyle) -> StarTextStyle {
            StarTextStyle(fontName: face, pointSize: points, rowHeight: rows + extra, faceWeight: heft,
                          letterSpacing: arabic ? 0 : track, scalesWith: curve)
        }

        switch which {
        case StarTextRole.headlineMedium:
            return friendly ? make(heading, 24, 30, .heavy, -0.3, .title2) : make(heading, 22, 28, .bold, -0.2, .title2)
        case StarTextRole.headlineSmall:
            return friendly ? make(heading, 22, 28, .bold, -0.2, .title3) : make(heading, 20, 26, .bold, -0.2, .title3)
        case StarTextRole.titleLarge:
            return friendly ? make(heading, 16, 22, .heavy, 0, .callout) : make(heading, 15, 20, .bold, 0, .callout)
        case StarTextRole.titleMedium:
            return friendly ? make(heading, 17, 24, .bold, 0, .headline) : make(heading, 16, 22, .bold, 0, .headline)
        case StarTextRole.titleSmall:
            return friendly ? make(reading, 16, 22, .bold, 0, .callout) : make(reading, 15, 20, .semibold, 0, .callout)
        case StarTextRole.bodyLarge:
            return friendly ? make(reading, 16, 24, .regular, 0, .callout) : make(reading, 15, 22, .regular, 0, .callout)
        case StarTextRole.bodyMedium:
            return friendly ? make(reading, 15, 22, .regular, 0, .subheadline) : make(reading, 14, 20, .regular, 0, .subheadline)
        case StarTextRole.bodySmall:
            return friendly ? make(reading, 13, 18, .semibold, 0, .footnote) : make(reading, 13, 18, .medium, 0, .footnote)
        case StarTextRole.labelLarge:
            return make(heading, 17, 22, .heavy, 0, .headline)
        case StarTextRole.labelMedium:
            return make(heading, 15, 20, .bold, 0, .subheadline)
        case StarTextRole.labelSmall:
            return make(heading, 12, 16, .bold, 0.2, .caption)
        }
    }
}
