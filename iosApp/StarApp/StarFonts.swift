import CoreText
import SwiftUI

/// The three OFL fonts the Android app bundles (Plus Jakarta Sans, Nunito, Noto Sans Arabic), from the same files:
/// the Xcode project copies androidApp/src/main/assets/fonts and their licences into the app (D-340), so there is one
/// copy in the repository, written by the "Import fonts" workflow. They are registered for this process on first use
/// with CoreText, so Info.plist does not change. A font that is missing falls back to the system font, as on Android.
enum StarFonts {
    // Each file is one variable font; these are the PostScript names of their default instances. A weight is set on
    // the font (Font.weight), which picks the position on the weight axis (Unverified until the simulator run).
    static let uiName = "PlusJakartaSans-Regular"
    static let familyName = "Nunito-ExtraLight"
    static let arabicName = "NotoSansArabic-Regular"

    /// True once the three fonts are registered: the type scale reads it before it builds any font, so the fonts are
    /// registered once, before the first text in them draws (StarApp.swift stays as the cover pins it, D-321).
    static let ready: Bool = {
        register()
        return true
    }()

    /// Registers the three fonts for this process. Registering one again does nothing.
    static func register() {
        let files = [
            Bundle.main.url(forResource: "plus_jakarta_sans", withExtension: "ttf"),
            Bundle.main.url(forResource: "nunito", withExtension: "ttf"),
            Bundle.main.url(forResource: "noto_sans_arabic", withExtension: "ttf"),
        ]
        for file in files {
            if let file {
                _ = CTFontManagerRegisterFontsForURL(file as CFURL, .process, nil)
            }
        }
    }
}
