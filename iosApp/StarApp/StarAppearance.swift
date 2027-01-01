import StarCore
import SwiftUI

/// I9c2b (D-353): the Appearance sheet's choices, kept on this phone in the Keychain's choices store (the liaison's
/// ruling 2 pattern, D-351), Android's "theme", "darkMode" and per-person display-size preferences (MainActivity.kt:250,
/// :390-408, DisplaySizeMemory.kt). Each value is read against a closed set; anything else, nothing kept, or a read that
/// cannot tell is the default, and reading writes nothing, whatever it finds. The display sizes' text is the shared
/// core's (DisplaySizes.kt): read strictly, rewritten whole.

/// Light or dark: the phone's choice by default, or always one of them (Android's DarkMode, D-058).
enum StarDarkMode {
    case samePhone
    case alwaysLight
    case alwaysDark
}

/// The app's own display size (Android's DisplaySize, 0.9/1/1.15/1.3 of its density): on iOS a number of Dynamic Type
/// steps from the phone's own text size (the liaison's ruling Q4).
enum StarDisplaySize {
    case sizeSmall
    case sizeDefault
    case sizeLarge
    case sizeExtraLarge

    var steps: Int {
        switch self {
        case StarDisplaySize.sizeSmall: return -1
        case StarDisplaySize.sizeDefault: return 0
        case StarDisplaySize.sizeLarge: return 1
        case StarDisplaySize.sizeExtraLarge: return 2
        }
    }
}

/// The sheet's orders, as Appearance.kt lists them (DisplaySize.entries, DarkMode.entries, StarThemeName.entries).
enum StarAppearanceOrder {
    static let sizes: [StarDisplaySize] = [StarDisplaySize.sizeSmall, StarDisplaySize.sizeDefault,
                                           StarDisplaySize.sizeLarge, StarDisplaySize.sizeExtraLarge]
    static let modes: [StarDarkMode] = [StarDarkMode.samePhone, StarDarkMode.alwaysLight, StarDarkMode.alwaysDark]
    static let themes: [StarThemeName] = [StarThemeName.classic, StarThemeName.ocean, StarThemeName.plum,
                                          StarThemeName.graphite]
    /// Dynamic Type's sizes, smallest first: a step never goes below the first or above the last (ruling Q4).
    static let typeSizes: [DynamicTypeSize] = [DynamicTypeSize.xSmall, DynamicTypeSize.small, DynamicTypeSize.medium,
                                               DynamicTypeSize.large, DynamicTypeSize.xLarge, DynamicTypeSize.xxLarge,
                                               DynamicTypeSize.xxxLarge, DynamicTypeSize.accessibility1,
                                               DynamicTypeSize.accessibility2, DynamicTypeSize.accessibility3,
                                               DynamicTypeSize.accessibility4, DynamicTypeSize.accessibility5]

    /// [phone]'s size moved [by] steps, clamped to the smallest and the largest.
    static func stepped(_ phone: DynamicTypeSize, by: Int) -> DynamicTypeSize {
        let sizes: [DynamicTypeSize] = StarAppearanceOrder.typeSizes
        var here: Int = 3
        for place in 0..<sizes.count where sizes[place] == phone {
            here = place
        }
        return sizes[min(max(here + by, 0), sizes.count - 1)]
    }

    /// The sheet's segment labels, in order.
    static func sizeLabels(_ words: StarLanguage?) -> [String] {
        var labels: [String] = []
        for step in StarAppearanceOrder.sizes {
            labels.append(StarAppearanceView.sizeName(step, words))
        }
        return labels
    }

    static func modeLabels(_ words: StarLanguage?) -> [String] {
        var labels: [String] = []
        for mode in StarAppearanceOrder.modes {
            labels.append(StarAppearanceView.modeName(mode, words))
        }
        return labels
    }

    /// [size]'s place in the sheet's order.
    static func sizePlace(_ step: StarDisplaySize) -> Int? {
        let sizes: [StarDisplaySize] = StarAppearanceOrder.sizes
        for place in 0..<sizes.count where sizes[place] == step {
            return place
        }
        return nil
    }

    static func modePlace(_ mode: StarDarkMode) -> Int? {
        let modes: [StarDarkMode] = StarAppearanceOrder.modes
        for place in 0..<modes.count where modes[place] == mode {
            return place
        }
        return nil
    }
}

/// The display sizes kept on this phone (the shared core's lines, oldest first), or a Keychain that could not tell.
enum StarSizeBook {
    case kept([DisplaySizeLine])
    case cannotTell
}

/// The choices' one Keychain reader and writer (D-353).
enum StarAppearanceKeep {
    static func theme(_ given: StarStoreRead) -> StarThemeName? {
        guard case StarStoreRead.found(let stored) = given else { return nil }
        switch stored {
        case "CLASSIC": return StarThemeName.classic
        case "OCEAN": return StarThemeName.ocean
        case "PLUM": return StarThemeName.plum
        case "GRAPHITE": return StarThemeName.graphite
        default: return nil
        }
    }

    /// Android's StarThemeName names, which are what is kept (MainActivity.kt:408, `t.name`).
    static func themeTag(_ picked: StarThemeName) -> String {
        switch picked {
        case StarThemeName.classic: return "CLASSIC"
        case StarThemeName.ocean: return "OCEAN"
        case StarThemeName.plum: return "PLUM"
        case StarThemeName.graphite: return "GRAPHITE"
        }
    }

    static func mode(_ given: StarStoreRead) -> StarDarkMode? {
        guard case StarStoreRead.found(let stored) = given else { return nil }
        switch stored {
        case "SYSTEM": return StarDarkMode.samePhone
        case "LIGHT": return StarDarkMode.alwaysLight
        case "DARK": return StarDarkMode.alwaysDark
        default: return nil
        }
    }

    /// Android's DarkMode names, which are what is kept (MainActivity.kt:397, `m.name`).
    static func modeTag(_ picked: StarDarkMode) -> String {
        switch picked {
        case StarDarkMode.samePhone: return "SYSTEM"
        case StarDarkMode.alwaysLight: return "LIGHT"
        case StarDarkMode.alwaysDark: return "DARK"
        }
    }

    /// Android's DisplaySize names, which are what is kept.
    static func sizeTag(_ picked: StarDisplaySize) -> String {
        switch picked {
        case StarDisplaySize.sizeSmall: return "SMALL"
        case StarDisplaySize.sizeDefault: return "DEFAULT"
        case StarDisplaySize.sizeLarge: return "LARGE"
        case StarDisplaySize.sizeExtraLarge: return "EXTRA_LARGE"
        }
    }

    static func sizeNamed(_ tag: String) -> StarDisplaySize {
        switch tag {
        case "SMALL": return StarDisplaySize.sizeSmall
        case "LARGE": return StarDisplaySize.sizeLarge
        case "EXTRA_LARGE": return StarDisplaySize.sizeExtraLarge
        default: return StarDisplaySize.sizeDefault
        }
    }

    /// The kept sizes: nothing kept is none; a Keychain that cannot tell cannot tell; a text the shared core does not
    /// read as exactly its lines is none (the default for everyone), never repaired.
    static func sizes(_ given: StarStoreRead) -> StarSizeBook {
        switch given {
        case StarStoreRead.unavailable:
            return StarSizeBook.cannotTell
        case StarStoreRead.absent:
            return StarSizeBook.kept([])
        case StarStoreRead.found(let stored):
            return StarSizeBook.kept(DisplaySizesKt.parseDisplaySizes(keptText: stored) ?? [])
        }
    }

    /// The display size's key for [who] ("demo:<persona>" or "device"): the shared core's one hash, its one iOS call.
    static func sizeKey(_ who: String) -> String {
        AccountKeyHashes.shared.displaySizeKey(who: who)
    }

    // The Keychain, the choices store's three entries alone.
    static func readTheme() -> StarStoreRead { StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenTheme) }
    static func readMode() -> StarStoreRead { StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenDarkMode) }
    static func readSizes() -> StarStoreRead { StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.displaySizes) }

    static func keepTheme(_ picked: StarThemeName) -> Bool {
        StarSecureStore(store: StarStoreName.choices).put(StarStoreEntry.chosenTheme, StarAppearanceKeep.themeTag(picked))
    }

    static func keepMode(_ picked: StarDarkMode) -> Bool {
        StarSecureStore(store: StarStoreName.choices).put(StarStoreEntry.chosenDarkMode, StarAppearanceKeep.modeTag(picked))
    }

    static func keepSizes(_ book: [DisplaySizeLine]) -> Bool {
        StarSecureStore(store: StarStoreName.choices).put(StarStoreEntry.displaySizes,
                                                          DisplaySizesKt.writeDisplaySizes(keptLines: book))
    }
}

/// What the hold keeps with: the Keychain in the app, a fake in a test.
struct StarAppearanceKeeping {
    let keepTheme: (StarThemeName) -> Bool
    let keepMode: (StarDarkMode) -> Bool
    let keepSizes: ([DisplaySizeLine]) -> Bool
}

/// The appearance chosen on this phone (D-353), read once at launch (the liaison's ruling 4) and shared by the app's
/// windows and the cover, as Android's choices are the phone's: the theme, light or dark, and each person's size. A
/// pick is kept as Android keeps it (every pick, MainActivity.kt:397, :408); one the phone did not keep changes
/// nothing on screen (R2's L3 on #284), and a size picked while the Keychain could not tell is not kept (ruling 5).
@MainActor
final class StarAppearanceHold: ObservableObject {
    /// The hold the app has loaded, for the cover: nil until then.
    static var current: StarAppearanceHold?
    /// The cover's hold before the app's has loaded: the phone's own style, in memory alone, never kept.
    static let untouched: StarAppearanceHold = StarAppearanceHold(
        theme: StarThemes.defaultTheme, mode: StarDarkMode.samePhone, book: StarSizeBook.kept([]),
        keeping: StarAppearanceKeeping(keepTheme: { _ in false }, keepMode: { _ in false }, keepSizes: { _ in false }))

    @Published private(set) var theme: StarThemeName
    @Published private(set) var mode: StarDarkMode
    @Published private(set) var book: StarSizeBook
    private let keeping: StarAppearanceKeeping

    init(theme: StarThemeName, mode: StarDarkMode, book: StarSizeBook, keeping: StarAppearanceKeeping) {
        self.theme = theme
        self.mode = mode
        self.book = book
        self.keeping = keeping
    }

    /// The app's hold: the one already loaded, or read from the Keychain once and kept for every window.
    static func onPhone() -> StarAppearanceHold {
        if let loaded = StarAppearanceHold.current {
            return loaded
        }
        let keeper: StarAppearanceKeeping = StarAppearanceKeeping(
            keepTheme: { picked in StarAppearanceKeep.keepTheme(picked) },
            keepMode: { picked in StarAppearanceKeep.keepMode(picked) },
            keepSizes: { lines in StarAppearanceKeep.keepSizes(lines) })
        let made: StarAppearanceHold = StarAppearanceHold(
            theme: StarAppearanceKeep.theme(StarAppearanceKeep.readTheme()) ?? StarThemes.defaultTheme,
            mode: StarAppearanceKeep.mode(StarAppearanceKeep.readMode()) ?? StarDarkMode.samePhone,
            book: StarAppearanceKeep.sizes(StarAppearanceKeep.readSizes()), keeping: keeper)
        StarAppearanceHold.current = made
        return made
    }

    /// The display size kept under [key], or Default.
    func sizeFor(_ key: String) -> StarDisplaySize {
        guard case StarSizeBook.kept(let lines) = book else { return StarDisplaySize.sizeDefault }
        return StarAppearanceKeep.sizeNamed(DisplaySizesKt.displaySizeNameOf(keptLines: lines, personKey: key))
    }

    func chooseTheme(_ picked: StarThemeName) {
        let keeper: StarAppearanceKeeping = keeping
        guard keeper.keepTheme(picked) else { return }
        theme = picked
    }

    func chooseMode(_ picked: StarDarkMode) {
        let keeper: StarAppearanceKeeping = keeping
        guard keeper.keepMode(picked) else { return }
        mode = picked
    }

    func chooseSize(_ picked: StarDisplaySize, under key: String) {
        guard case StarSizeBook.kept(let lines) = book else { return }
        let keeper: StarAppearanceKeeping = keeping
        let next: [DisplaySizeLine] = DisplaySizesKt.rewriteDisplaySizes(keptLines: lines, personKey: key,
                                                                          pickedSize: StarAppearanceKeep.sizeTag(picked))
        guard keeper.keepSizes(next) else { return }
        book = StarSizeBook.kept(next)
    }

    /// The colour scheme the app asks for: none for "Same as phone".
    var scheme: ColorScheme? {
        switch mode {
        case StarDarkMode.samePhone: return nil
        case StarDarkMode.alwaysLight: return ColorScheme.light
        case StarDarkMode.alwaysDark: return ColorScheme.dark
        }
    }
}

/// The chosen colour theme, in the environment of every view that builds a look (the liaison's ruling Q3).
struct StarThemeKey: EnvironmentKey {
    static let defaultValue: StarThemeName = StarThemes.defaultTheme
}

extension EnvironmentValues {
    var starTheme: StarThemeName {
        get { self[StarThemeKey.self] }
        set { self[StarThemeKey.self] = newValue }
    }
}

/// The appearance applied under it (D-353): the theme, light or dark, and the display size as Dynamic Type steps from
/// the phone's own size, which this reads where it is applied.
struct StarAppearanceApplied: ViewModifier {
    @ObservedObject var hold: StarAppearanceHold
    let sizeKey: String
    @Environment(\.dynamicTypeSize) private var phoneSize

    func body(content: Content) -> some View {
        let keeper: StarAppearanceHold = hold
        let step: StarDisplaySize = keeper.sizeFor(sizeKey)
        content
            .dynamicTypeSize(StarAppearanceOrder.stepped(phoneSize, by: step.steps))
            .environment(\.starTheme, keeper.theme)
            .preferredColorScheme(keeper.scheme)
    }
}
