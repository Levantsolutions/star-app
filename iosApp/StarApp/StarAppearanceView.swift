import SwiftUI

/// The Appearance sheet (I9c2b, D-353; Android's AppearanceContent, Appearance.kt:97-160), opened from the demo shell's
/// top bar: the display size, its note and a live preview, light or dark, and the colour theme, in Android's order and
/// words. A pick applies at once to the whole app, the sheet included. There is no vibration row until the first iOS
/// module that confirms with a vibration (the liaison's ruling Q5).
struct StarAppearanceView: View {
    @ObservedObject var hold: StarAppearanceHold
    let sizeKey: String
    let shown: StarLanguage?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let keeper: StarAppearanceHold = hold
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        ScrollView {
            StarAppearanceContent(hold: keeper, sizeKey: sizeKey, shown: shown)
        }
        .background(colors.canvas.ignoresSafeArea())
    }

    /// Android's displaySizeName (Appearance.kt:74-81).
    static func sizeName(_ step: StarDisplaySize, _ words: StarLanguage?) -> String {
        switch step {
        case StarDisplaySize.sizeSmall: return StarWords.phrase(StarWordKey.displaySmall, shown: words)
        case StarDisplaySize.sizeDefault: return StarWords.phrase(StarWordKey.displayDefault, shown: words)
        case StarDisplaySize.sizeLarge: return StarWords.phrase(StarWordKey.displayLarge, shown: words)
        case StarDisplaySize.sizeExtraLarge: return StarWords.phrase(StarWordKey.displayExtraLarge, shown: words)
        }
    }

    /// Android's darkModeName (Appearance.kt:64-71).
    static func modeName(_ mode: StarDarkMode, _ words: StarLanguage?) -> String {
        switch mode {
        case StarDarkMode.samePhone: return StarWords.phrase(StarWordKey.coloursSystem, shown: words)
        case StarDarkMode.alwaysLight: return StarWords.phrase(StarWordKey.coloursLight, shown: words)
        case StarDarkMode.alwaysDark: return StarWords.phrase(StarWordKey.coloursDark, shown: words)
        }
    }

    /// Android's themeName (Shell.kt:617-624).
    static func themeName(_ theme: StarThemeName, _ words: StarLanguage?) -> String {
        switch theme {
        case StarThemeName.classic: return StarWords.phrase(StarWordKey.themeClassic, shown: words)
        case StarThemeName.ocean: return StarWords.phrase(StarWordKey.themeOcean, shown: words)
        case StarThemeName.plum: return StarWords.phrase(StarWordKey.themePlum, shown: words)
        case StarThemeName.graphite: return StarWords.phrase(StarWordKey.themeGraphite, shown: words)
        }
    }
}

/// The sheet's content without its scroll view (a test measures it at each display size).
struct StarAppearanceContent: View {
    @ObservedObject var hold: StarAppearanceHold
    let sizeKey: String
    let shown: StarLanguage?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let keeper: StarAppearanceHold = hold
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let sizes: [StarDisplaySize] = StarAppearanceOrder.sizes
        let modes: [StarDarkMode] = StarAppearanceOrder.modes
        let key: String = sizeKey
        VStack(alignment: .leading, spacing: StarSpace.md) {
            StarText(words: StarWords.phrase(StarWordKey.appearance, shown: words), which: StarTextRole.headlineSmall,
                     paint: colors.ink, look: look)
                .accessibilityAddTraits(.isHeader)
            StarSectionTitle(words: StarWords.phrase(StarWordKey.displaySize, shown: words))
            StarSegmentedChoice(picks: StarAppearanceOrder.sizeLabels(words),
                                marked: StarAppearanceOrder.sizePlace(keeper.sizeFor(key))) { slot in
                keeper.chooseSize(sizes[slot], under: key)
            }
            StarText(words: StarWords.phrase(StarWordKey.displaySizeNote, shown: words), which: StarTextRole.bodySmall,
                     paint: colors.textMuted, look: look)
            StarAppearancePreview(shown: words)
            StarSectionTitle(words: StarWords.phrase(StarWordKey.coloursMode, shown: words))
            StarSegmentedChoice(picks: StarAppearanceOrder.modeLabels(words),
                                marked: StarAppearanceOrder.modePlace(keeper.mode)) { slot in
                keeper.chooseMode(modes[slot])
            }
            StarSectionTitle(words: StarWords.phrase(StarWordKey.appearanceTheme, shown: words))
            StarThemeChips(chosen: keeper.theme, shown: words) { picked in
                keeper.chooseTheme(picked)
            }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, StarSpace.xl)
        .padding(.top, StarSpace.lg)
    }
}

/// The live preview (Appearance.kt:113-124): "Preview", the Homework tile with two waiting and a line of text, at the
/// chosen size. Hidden from VoiceOver: it only shows what the chosen size looks like.
struct StarAppearancePreview: View {
    let shown: StarLanguage?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        VStack(alignment: .leading, spacing: StarSpace.md) {
            StarText(words: StarWords.phrase(StarWordKey.appearancePreview, shown: words), which: StarTextRole.labelSmall,
                     paint: colors.textMuted, look: look)
            StarTile(titled: StarWords.phrase(StarWordKey.moduleHomework, shown: words), icon: StarSymbols.homework,
                     colours: StarAccents.purpleAccent(isDark: scheme == .dark), waiting: 2) {}
                .frame(maxWidth: 200)
            StarText(words: StarWords.phrase(StarWordKey.appearancePreviewText, shown: words), which: StarTextRole.bodyLarge,
                     paint: colors.ink, look: look)
        }
        .padding(StarSpace.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(StarCardFrame(friendly: false))
        .accessibilityHidden(true)
    }
}

/// The four colour themes as chips (Appearance.kt:152-158). Android's FlowRow wraps; SwiftUI has none on iOS 16, so one
/// row of four, two rows of two, or one column, whichever fits first (recorded in D-353).
struct StarThemeChips: View {
    let chosen: StarThemeName
    let shown: StarLanguage?
    let onPick: (StarThemeName) -> Void

    var body: some View {
        let themes: [StarThemeName] = StarAppearanceOrder.themes
        let words: StarLanguage? = shown
        let pick: (StarThemeName) -> Void = onPick
        ViewThatFits(in: .horizontal) {
            HStack(spacing: StarSpace.sm) {
                ForEach(0..<4, id: \.self) { slot in
                    StarChip(saying: StarAppearanceView.themeName(themes[slot], words), marked: themes[slot] == chosen) {
                        pick(themes[slot])
                    }
                }
            }
            VStack(alignment: .leading, spacing: StarSpace.sm) {
                ForEach(0..<2, id: \.self) { row in
                    HStack(spacing: StarSpace.sm) {
                        ForEach(0..<2, id: \.self) { column in
                            StarChip(saying: StarAppearanceView.themeName(themes[row * 2 + column], words),
                                     marked: themes[row * 2 + column] == chosen) {
                                pick(themes[row * 2 + column])
                            }
                        }
                    }
                }
            }
            VStack(alignment: .leading, spacing: StarSpace.sm) {
                ForEach(0..<4, id: \.self) { slot in
                    StarChip(saying: StarAppearanceView.themeName(themes[slot], words), marked: themes[slot] == chosen) {
                        pick(themes[slot])
                    }
                }
            }
        }
    }
}

/// A section's title (Android's SectionTitle, Components.kt:282): titleMedium with a small gap above, a heading for
/// VoiceOver. It wraps: no line limit.
struct StarSectionTitle: View {
    let words: String
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        StarText(words: words, which: StarTextRole.titleMedium, paint: colors.ink, look: look)
            .padding(.top, StarSpace.sm)
            .accessibilityAddTraits(.isHeader)
    }
}

/// The top bar's Appearance button (Shell.kt:437-438): the palette in a 40 pt circle like the bell's, a 44 pt target,
/// read as "Appearance".
struct StarAppearanceButton: View {
    let shown: StarLanguage?
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        Button {
            onTap()
        } label: {
            Image(systemName: StarSymbols.palette)
                .foregroundColor(colors.ink)
                .frame(width: 40, height: 40)
                .background(Circle().fill(colors.surfaceMuted))
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .accessibilityLabel(StarWords.phrase(StarWordKey.appearance, shown: shown))
    }
}
