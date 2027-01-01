import SwiftUI

/// The catalogue's plurals, all of them, and the strings that hold one count and no plural (D-348): each takes one count.
enum StarCountKey: String, CaseIterable {
    case twoStepWrong = "two_step_wrong"
    case todayUnreadMessages = "today_unread_messages"
    case todayUnreadNotifications = "today_unread_notifications"
    case todayApprovals = "today_approvals"
    case classesStudents = "classes_students"
    case unreadBadge = "cd_unread_badge"
    case inboxToCount = "inbox_to_count"
    case inboxReplies = "inbox_replies"
    case inboxNewGroupCount = "inbox_new_group_count"
    case leaveDays = "leave_days"
    case staffWaitSeconds = "staff_wait_seconds"
    // D-348: the catalogue's strings that hold one count and no plural, each shown with Western digits
    case homeNeedMore = "home_need_more"
    case homeSeeAll = "home_see_all"
    // D-352: a tile's count words, read after its label (Android's countDescription, Home.kt:246)
    case homeTileWaiting = "home_tile_waiting"
}

/// A count in the catalogue's words, as Android's `pluralStringResource` with `u-nu-latn` (D-050): the plural form
/// is the screen's language's (all six in Arabic), the digits are Western in every language, Arabic too (HANDOFF
/// "Arabic"). This is the one place the app formats a count or reads a plural; the privacy gate refuses a format, a
/// number formatter, a plural look-up and a count written into localized text anywhere else (D-344).
enum StarCounts {
    /// [place] is the screen's locale (`@Environment(\.locale)`); its language picks the plural form and is the
    /// digits' language. The words come from the app's own language (the bundle's), so [place] must be that language:
    /// a language choice in the app changes the app's language, never only a view's locale (D-344). [shown] is a part
    /// shown in another language (a demo school's, StarShownLanguage, D-346): then the words, the plural rule and the
    /// digits are all that language's (D-347), as StarWords' are; a count it lacks falls back to the app's.
    static func words(_ key: StarCountKey, tally: Int, place: Locale, shown: StarLanguage? = nil) -> String {
        let appPattern: String = Bundle.main.localizedString(forKey: key.rawValue, value: nil, table: nil)
        let shownPattern: String? = shown.flatMap { pick in StarWords.countPattern(key, pick) }
        let pattern: String = shownPattern ?? appPattern
        // The plural rule and digits of the language whose words are used (R2's L3 on #275): the app's words, when the
        // shown table lacks the count, keep the app's rule.
        let used: StarLanguage? = shownPattern == nil ? nil : shown
        let digits: Locale = used.map { pick in Locale(identifier: pick.rawValue + "@numbers=latn") } ?? latin(place)
        return filled(pattern, digits, tally)
    }

    /// A count alone, as Android's `count.toString()` on a badge (D-352): Western digits in every language.
    static func bare(_ tally: Int) -> String {
        filled("%lld", Locale(identifier: "en_US_POSIX"), tally)
    }

    /// The one place a count is written into text: [pattern] filled with [tally] in [digits]' digits.
    private static func filled(_ pattern: String, _ digits: Locale, _ tally: Int) -> String {
        String(format: pattern, locale: digits, tally)
    }

    /// [place]'s language with Western digits: `ar` becomes `ar@numbers=latn`.
    static func latin(_ place: Locale) -> Locale {
        let tongue: String = place.language.languageCode?.identifier ?? "en"
        return Locale(identifier: tongue + "@numbers=latn")
    }
}
