import SwiftUI

/// The languages the wording catalogue holds (D-346): a demo school's language code maps to one by a switch, and any
/// other code to none, the app's own. No language is ever made from text.
enum StarLanguage: String, CaseIterable {
    case english = "en"
    case arabic = "ar"
    case french = "fr"
    case german = "de"

    /// The demo school's language (the dataset's `language`), or nil for the app's own.
    static func school(_ code: String) -> StarLanguage? {
        switch code {
        case "en": return StarLanguage.english
        case "ar": return StarLanguage.arabic
        case "fr": return StarLanguage.french
        case "de": return StarLanguage.german
        default: return nil
        }
    }
}

/// The catalogue's keys the iOS screens show, and nothing else (D-346): a Python test holds each to the catalogue and
/// to a use in the app's Swift.
enum StarWordKey: String, CaseIterable {
    case brandWordmark = "brand_wordmark"  // Z3b: the cover's spoken wordmark
    case demoChooseSchool = "demo_choose_school"
    case demoChooseRole = "demo_choose_role"
    case demoIntro = "demo_intro"
    case demoBadge = "demo_badge"
    case demoReset = "demo_reset"
    case demoResetDone = "demo_reset_done"
    case rolePrincipal = "role_principal"
    case roleVicePrincipal = "role_vice_principal"
    case roleBoard = "role_board"
    case roleStaff = "role_staff"
    case roleTeacher = "role_teacher"
    case roleGuardian = "role_guardian"
    case roleStudent = "role_student"
    case cdBack = "cd_back"
}

/// The app's one reader of the wording catalogue (D-346, the liaison's G8 terms): a key's words in the shown language
/// (a demo school's, Android's `InLanguage`, D-107) or the app's own. A key the language does not hold falls back to
/// the app's language; the key's own name is never shown (a look-up that answers with the key is a miss). The bundle
/// is read only in this file, by the exact forms the privacy gate excuses here alone.
enum StarWords {
    static func phrase(_ key: StarWordKey, shown: StarLanguage?) -> String {
        let found: String? = shown.flatMap { chosen in inLanguage(key, chosen) }
        return settle(found, own(key))
    }

    /// The shown language's words, else the app's, else nothing: never the key's name.
    static func settle(_ shown: String?, _ appWords: String?) -> String {
        shown ?? appWords ?? ""
    }

    /// A look-up's answer, or nil when it is a miss (no table, or the key itself, which is what a missing key answers).
    static func answer(_ found: String?, _ asked: String) -> String? {
        found == asked ? nil : found
    }

    /// The words in [pick]'s language from its compiled table in the app's bundle, or nil.
    static func inLanguage(_ key: StarWordKey, _ pick: StarLanguage) -> String? {
        let tongue: String = pick.rawValue
        let folder: String? = Bundle.main.path(forResource: tongue, ofType: "lproj")
        let found: String? = folder.flatMap { place in Bundle(path: place) }?.localizedString(forKey: key.rawValue, value: nil, table: nil)
        return answer(found, key.rawValue)
    }

    /// A count's plural pattern in [pick]'s language from its compiled table, or nil (D-347: StarCounts in a shown
    /// language, so a demo school's count has its words and its plural rule).
    static func countPattern(_ key: StarCountKey, _ pick: StarLanguage) -> String? {
        let tongue: String = pick.rawValue
        let folder: String? = Bundle.main.path(forResource: tongue, ofType: "lproj")
        let found: String? = folder.flatMap { place in Bundle(path: place) }?.localizedString(forKey: key.rawValue, value: nil, table: nil)
        return answer(found, key.rawValue)
    }

    /// The words in the app's own language, or nil.
    static func own(_ key: StarWordKey) -> String? {
        let found: String = Bundle.main.localizedString(forKey: key.rawValue, value: nil, table: nil)
        return answer(found, key.rawValue)
    }
}
