import StarCore
import SwiftUI

/// I9c1 (D-351): the language picked under More > Language, kept on this phone in the Keychain's choices store (the
/// liaison's ruling 2), Android's `language` preference (MainActivity.kt:296). A kept value is one of the four tags;
/// anything else, nothing kept, or a Keychain that cannot tell is "Same as phone", and reading writes nothing.
enum StarLanguageKeep {
    /// The kept language, or nil for "Same as phone".
    static func reading(_ given: StarStoreRead) -> StarLanguage? {
        switch given {
        case StarStoreRead.found(let stored):
            guard let known = LanguagePickKt.keptLanguage(storedTag: stored) else { return nil }
            return StarLanguage.school(known)
        case StarStoreRead.absent, StarStoreRead.unavailable:
            return nil
        }
    }

    /// The language kept on this phone, read once when the app's window opens.
    static func onPhone() -> StarLanguage? {
        StarLanguageKeep.reading(StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage))
    }

    /// Keeps [pick] as Android's setLanguage does (MainActivity.kt:296): a language is saved by its tag, "Same as
    /// phone" removes the kept one.
    static func keep(_ pick: StarLanguage?) -> Bool {
        let place: StarSecureStore = StarSecureStore(store: StarStoreName.choices)
        guard let saved = pick else {
            return place.delete(StarStoreEntry.chosenLanguage)
        }
        return place.put(StarStoreEntry.chosenLanguage, saved.rawValue)
    }
}

/// The app's language on this phone (D-351): the one picked under More > Language, and the demo school whose demo
/// follows the phone for now ("Same as phone" picked in a demo while nothing was picked, never kept; Android's
/// demoFollowsPhone, MainActivity.kt:310, which another school or leaving the demo ends).
@MainActor
final class StarLanguageHold: ObservableObject {
    @Published private(set) var picked: StarLanguage?
    @Published private(set) var phoneFollowedAt: String?
    private let keeping: (StarLanguage?) -> Bool

    init(picked: StarLanguage?, keeping: @escaping (StarLanguage?) -> Bool) {
        self.picked = picked
        self.keeping = keeping
    }

    /// The hold of the app's window: the kept language, kept again by each pick.
    static func onPhone() -> StarLanguageHold {
        StarLanguageHold(picked: StarLanguageKeep.onPhone()) { pick in StarLanguageKeep.keep(pick) }
    }

    /// A pick on the Language screen, inside the demo of [demoSchool] or outside any demo (nil): the shared core's
    /// rule (LanguagePick.kt, Android's MainActivity.kt:304 and :317) says whether it is kept.
    func choose(_ pick: StarLanguage?, inDemoOf: String?) {
        let verdict: LanguagePickOutcome = LanguagePickKt.languagePick(pickTag: pick?.rawValue, keptTag: picked?.rawValue,
                                                                       inDemo: inDemoOf != nil)
        if verdict == LanguagePickOutcome.followPhoneInDemo {
            phoneFollowedAt = inDemoOf
            return
        }
        // R2's L3 on #284: a pick the phone did not keep changes nothing, so the screen never shows a choice that was
        // not kept (a put or a delete that fails)
        guard keeping(pick) else { return }
        picked = pick
        phoneFollowedAt = nil
    }

    /// The demo's school changed, a demo left included (R2's M1 on #284): "Same as phone" lasts while the same school
    /// is in use, so another school, or the same one opened again, shows its own language again, as Android's
    /// `LaunchedEffect(demoSchool) { demoFollowsPhone = false }` (MainActivity.kt:403).
    func demoSchoolChanged() {
        phoneFollowedAt = nil
    }

    /// The language a demo school's screens show (D-107): the school's, unless a language was picked or this school's
    /// demo follows the phone; nil keeps the app's. The shared core's demoLanguageTag, Android's demoLanguage.
    func demoShown(_ school: DemoSchoolRow?) -> StarLanguage? {
        guard let row = school else { return picked }
        if phoneFollowedAt == row.id {
            return picked
        }
        let appShown: StarLanguage = picked ?? StarWords.appLanguage()
        let found: String? = LanguagePickKt.demoLanguageTag(keptTag: picked?.rawValue, showingTag: appShown.rawValue,
                                                            schoolTag: row.languageTag)
        guard let known = found, let spoken = StarLanguage.school(known) else { return picked }
        return spoken
    }

    /// The row in use on the Language screen (Android's LanguageChoice.shown): the choice, or inside a demo the
    /// school's language the demo shows.
    func rowInUse(_ school: DemoSchoolRow?) -> StarLanguage? {
        guard school != nil else { return picked }
        return picked ?? demoShown(school)
    }
}

/// More > Language (Android's LanguageScreen.kt): the title, the note, then "Same as phone" and each language named in
/// itself. Each row is the control and the circle only shows its state, so VoiceOver reads one item per language,
/// selected or not. iOS has no system back, so Back returns to More (Android's BackHandler).
struct StarLanguageView: View {
    @ObservedObject var hold: StarLanguageHold
    let school: DemoSchoolRow?
    let shown: StarLanguage?
    let onBack: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region

    var body: some View {
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false)
        let colors: StarColorSet = look.colors
        let keeper: StarLanguageHold = hold
        let marked: String? = keeper.rowInUse(school)?.rawValue
        let rows: [LanguageRow] = LanguagePickKt.languageRows(usedTag: marked)
        let schoolKey: String? = school?.id
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.sm) {
                StarQuietButton(words: StarWords.phrase(StarWordKey.cdBack, shown: words), friendly: false) {
                    onBack()
                }
                StarText(words: StarWords.phrase(StarWordKey.settingsLanguage, shown: words),
                         which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                    .accessibilityAddTraits(.isHeader)
                StarText(words: StarWords.phrase(StarWordKey.languageNote, shown: words), which: StarTextRole.bodyMedium,
                         paint: colors.textMuted, look: look)
                ForEach(rows, id: \.wordKey) { row in
                    StarLanguageChoiceRow(words: StarLanguageView.rowWords(row, words), marked: row.isChosen) {
                        keeper.choose(StarLanguageView.rowLanguage(row), inDemoOf: schoolKey)
                    }
                }
            }
            .padding(StarSpace.lg)
        }
    }

    /// The screen's row keys, the closed list the core's rows and summary name (LanguagePick.kt).
    static let rowKeys: [StarWordKey] = [StarWordKey.languageSystem, StarWordKey.languageEn, StarWordKey.languageAr,
                                         StarWordKey.languageFr, StarWordKey.languageDe]

    /// A row's words: "Same as phone" in the shown language, or a language's own name (never translated).
    static func rowWords(_ row: LanguageRow, _ words: StarLanguage?) -> String {
        StarLanguageView.keyWords(row.wordKey, words)
    }

    /// The words of one of [rowKeys] named by the core; any other key shows nothing.
    static func keyWords(_ named: String, _ words: StarLanguage?) -> String {
        guard let known = StarLanguageView.rowKeys.first(where: { key in key.rawValue == named }) else { return "" }
        return StarWords.phrase(known, shown: words)
    }

    /// A row's language, or nil for "Same as phone".
    static func rowLanguage(_ row: LanguageRow) -> StarLanguage? {
        guard let known = row.languageTag else { return nil }
        return StarLanguage.school(known)
    }

    /// What More's Language row says (Android's languageSummary): the language in use in its own name, or "Same as phone".
    static func summary(_ used: StarLanguage?, _ words: StarLanguage?) -> String {
        StarLanguageView.keyWords(LanguagePickKt.languageSummaryKey(usedTag: used?.rawValue), words)
    }
}

/// One language row: at least 48 pt tall, the circle in the theme's brand colour when in use and muted when not
/// (Android's RadioButtonDefaults), hidden from VoiceOver, which reads the row's words and its selected state.
struct StarLanguageChoiceRow: View {
    let words: String
    let marked: Bool
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false)
        let colors: StarColorSet = look.colors
        let ring: Color = marked ? StarLanguageChoiceRow.markColor(scheme == .dark) : colors.textMuted
        Button {
            onTap()
        } label: {
            HStack(spacing: StarSpace.md) {
                Image(systemName: marked ? "largecircle.fill.circle" : "circle")
                    .foregroundColor(ring)
                    .accessibilityHidden(true)
                StarText(words: words, which: StarTextRole.titleSmall, paint: colors.ink, look: look, ownDirection: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, StarSpace.xs)
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .accessibilityAddTraits(marked ? .isSelected : [])
    }

    /// The classic theme's brand accent, swapped in dark as Android's forDark (LanguageScreen.kt's selectedColor).
    static func markColor(_ isDark: Bool) -> Color {
        let dayAccents: StarThemeAccentColors = StarThemes.accents(StarThemes.defaultTheme)
        let nightAccents: StarThemeAccentColors = dayAccents.forDark()
        return isDark ? nightAccents.brand : dayAccents.brand
    }
}
