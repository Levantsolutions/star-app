import StarCore
import SwiftUI

/// A screen still to come for this role (Android's ModulePendingScreen, Shell.kt:563-571): the module's name as the
/// title, then the note that says so (I10c, D-374: the calendar for every role but a guardian).
struct StarPendingView: View {
    let module: Module
    let shown: StarLanguage?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let words: StarLanguage? = shown
        VStack(alignment: .leading, spacing: StarSpace.md) {
            StarText(words: StarShellNames.moduleName(module, words), which: StarTextRole.headlineSmall, paint: colors.ink,
                     look: look)
                .accessibilityAddTraits(.isHeader)
            StarNotice(words: StarWords.phrase(StarWordKey.moduleScreenPending, shown: words), tone: StarTone.info)
        }
        .padding(StarSpace.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
