import SwiftUI

/// Android's FormScreen (Components.kt:184-208; I8b2a, D-354): the page scrolls on the canvas at a readable width,
/// centred on a wide screen, with Back when there is one, then the title as a heading, then the content. Applied to the
/// content as a modifier, so any page's own stack is its content.
struct StarFormScreen: ViewModifier {
    let title: String
    /// Back's words and what it does, or nil for a page with no Back (Welcome, Update required).
    let backWords: String
    let onBack: (() -> Void)?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so a page's own file can build it (memberwise labels are this file's alone, D-341).
    init(titled: String, backSaying: String, whenBack: (() -> Void)?) {
        self.title = titled
        self.backWords = backSaying
        self.onBack = whenBack
    }

    func body(content: Content) -> some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.lg) {
                if let back = onBack {
                    StarQuietButton(saying: backWords) {
                        back()
                    }
                }
                StarText(words: title, which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                    .padding(.top, onBack == nil ? StarSpace.sm : 0)
                    .accessibilityAddTraits(.isHeader)
                content
            }
            .padding(.horizontal, 20)
            .padding(.top, StarSpace.lg)
            .padding(.bottom, StarSpace.xl)
            .frame(maxWidth: 640)  // Android's readable width (D-159)
            .frame(maxWidth: .infinity)
        }
        .background(colors.canvas.ignoresSafeArea())
    }
}

/// Android's BrandLockup on the canvas (Components.kt:339-359): the mark, the wordmark in the app's language, and
/// "Powered by LDS", one text in every language (D-355).
struct StarBrandLockup: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        HStack(spacing: StarSpace.md) {
            StarMark(40)
            VStack(alignment: .leading, spacing: 0) {
                StarText(words: StarWords.phrase(StarWordKey.brandWordmark, shown: nil), which: StarTextRole.labelLarge,
                         paint: colors.ink, look: look)
                // one text in every language (translatable="false"), always in Latin letters, left to right (D-355)
                StarText(words: StarWords.phrase(StarWordKey.poweredBy, shown: nil), which: StarTextRole.labelSmall,
                         paint: colors.emerald, look: look)
                    .environment(\.layoutDirection, .leftToRight)
            }
        }
    }
}
