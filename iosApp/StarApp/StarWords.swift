import StarCore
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
    // D-348: the shell frame and Today
    case todayTitle = "today_title"
    case homeGreetingMorning = "home_greeting_morning"
    case homeGreetingAfternoon = "home_greeting_afternoon"
    case homeGreetingEvening = "home_greeting_evening"
    case todayAllClear = "today_all_clear"
    case homeNeedsYou = "home_needs_you"
    case homeNeedSign = "home_need_sign"
    case homeNeedFill = "home_need_fill"
    case homeNeedPay = "home_need_pay"
    case todayDue = "today_due"
    case homeActionSign = "home_action_sign"
    case homeActionPay = "home_action_pay"
    case homeActionReview = "home_action_review"
    case homeActionOpen = "home_action_open"
    case homeComingUp = "home_coming_up"
    case homeShowFewer = "home_show_fewer"
    case todayLessons = "today_lessons"
    case todayLessonTime = "today_lesson_time"
    case todayToSign = "today_to_sign"
    case todayToFill = "today_to_fill"
    case todayToPay = "today_to_pay"
    case offlineLastUpdated = "offline_last_updated"
    case offlineDateTime = "offline_date_time"
    case dateDayMonthYear = "date_day_month_year"
    case attendanceTryAgain = "attendance_try_again"
    case demoSwitchRole = "demo_switch_role"
    case demoEnd = "demo_end"
    case moduleToday = "module_today"
    // D-349: More and Notifications, and the bell
    case moduleNotifications = "module_notifications"
    case navMore = "nav_more"
    case notificationsMarkAll = "notifications_mark_all"
    case notificationsReadFailed = "notifications_read_failed"
    case notificationsEmpty = "notifications_empty"
    case notificationsUnread = "notifications_unread"
    case loadMore = "load_more"
    case moreSearch = "more_search"
    case moreWebOnly = "more_web_only"
    case cdNotifications = "cd_notifications"
    case problemScreenUnavailable = "problem_screen_unavailable"
    case problemNotOpen = "problem_not_open"
    case problemScreenBusy = "problem_screen_busy"
    case problemOffline = "problem_offline"
    case problemBusy = "problem_busy"
    case problemServer = "problem_server"
    case problemServiceUnreachable = "problem_service_unreachable"
    case problemNotAvailable = "problem_not_available"
    case problemGeneric = "problem_generic"
    case monthsShort0 = "months_short.0"
    case monthsShort1 = "months_short.1"
    case monthsShort2 = "months_short.2"
    case monthsShort3 = "months_short.3"
    case monthsShort4 = "months_short.4"
    case monthsShort5 = "months_short.5"
    case monthsShort6 = "months_short.6"
    case monthsShort7 = "months_short.7"
    case monthsShort8 = "months_short.8"
    case monthsShort9 = "months_short.9"
    case monthsShort10 = "months_short.10"
    case monthsShort11 = "months_short.11"
    // D-372: Announcements (Family.kt's AnnouncementsScreen, familyProblem, LoadProblem.kt's keptNote)
    case moduleAnnouncements = "module_announcements"
    case announcementsNone = "announcements_none"
    case announcementsPinned = "announcements_pinned"
    case keptNote = "kept_note"
    case moduleScreenPending = "module_screen_pending"
    case familyPageMissing = "family_page_missing"
    // D-373: the timetable (Timetable.kt's TimetableScreen) and the names of the week's days
    case moduleTimetable = "module_timetable"
    case timetableNone = "timetable_none"
    case timetableNoLessons = "timetable_no_lessons"
    case timetableTimes = "timetable_times"
    case weekdaysLong0 = "weekdays_long.0"
    case weekdaysLong1 = "weekdays_long.1"
    case weekdaysLong2 = "weekdays_long.2"
    case weekdaysLong3 = "weekdays_long.3"
    case weekdaysLong4 = "weekdays_long.4"
    case weekdaysLong5 = "weekdays_long.5"
    case weekdaysLong6 = "weekdays_long.6"
    // D-374: the calendar (Calendar.kt's CalendarScreen, MonthBar, ChildFilter, DayHeading and ItemCard)
    case moduleCalendar = "module_calendar"
    case calendarMonth = "calendar_month"
    case calendarPrevious = "calendar_previous"
    case calendarNext = "calendar_next"
    case calendarAllChildren = "calendar_all_children"
    case calendarTruncated = "calendar_truncated"
    case calendarEmpty = "calendar_empty"
    case calendarDay = "calendar_day"
    case calendarDayToday = "calendar_day_today"
    case calendarEvent = "calendar_event"
    case calendarEventCancelled = "calendar_event_cancelled"
    case calendarEventSpan = "calendar_event_span"
    case calendarHomework = "calendar_homework"
    case calendarPayment = "calendar_payment"
    case calendarAbsence = "calendar_absence"
    case calendarPickup = "calendar_pickup"
    case calendarChildState = "calendar_child_state"
    case calendarCollectorRelation = "calendar_collector_relation"
    case calendarCollectedBy = "calendar_collected_by"
    case calendarStateTodo = "calendar_state_todo"
    case calendarStateStarted = "calendar_state_started"
    case calendarStateGraded = "calendar_state_graded"
    case calendarStateMissing = "calendar_state_missing"
    case homeworkHandedIn = "homework_handed_in"
    case familyListSeparator = "family_list_separator"
    // D-351: More > Language
    case settingsLanguage = "settings_language"
    case languageNote = "language_note"
    case languageSystem = "language_system"
    case languageEn = "language_en"
    case languageAr = "language_ar"
    case languageFr = "language_fr"
    case languageDe = "language_de"
    // D-352: a tile's count past 99
    case badgeOverflow = "badge_overflow"
    // D-353: the Appearance sheet, Android's own strings (Appearance.kt, Shell.kt's themeName)
    case appearance
    case displaySize = "display_size"
    case displaySmall = "display_small"
    case displayDefault = "display_default"
    case displayLarge = "display_large"
    case displayExtraLarge = "display_extra_large"
    case displaySizeNote = "display_size_note"
    case appearancePreview = "appearance_preview"
    case appearancePreviewText = "appearance_preview_text"
    case coloursMode = "colours_mode"
    case coloursSystem = "colours_system"
    case coloursLight = "colours_light"
    case coloursDark = "colours_dark"
    case appearanceTheme = "appearance_theme"
    case themeClassic = "theme_classic"
    case themeOcean = "theme_ocean"
    case themePlum = "theme_plum"
    case themeGraphite = "theme_graphite"
    case moduleHomework = "module_homework"
    // D-354: the onboarding pages that send nothing (Onboarding.kt's Welcome, ChallengeEnded, Refusal, UpdateRequired)
    case welcomeTitle = "welcome_title"
    case welcomeBody = "welcome_body"
    case welcomeExploreDemo = "welcome_explore_demo"
    case versionLine = "app_version"
    case twoStepTitle = "two_step_title"
    case twoStepEnded = "two_step_ended"
    case startAgainWords = "start_again"
    case refusalPlatformTitle = "refusal_platform_title"
    case refusalPlatformBody = "refusal_platform_body"
    case refusalStudentTitle = "refusal_student_title"
    case refusalStudentBody = "refusal_student_body"
    case refusalClosedTitle = "refusal_closed_title"
    case refusalClosedBody = "refusal_closed_body"
    case refusalTwoStepTitle = "refusal_two_step_title"
    case refusalTwoStepBody = "refusal_two_step_body"
    case refusalPasswordTitle = "refusal_password_title"
    case refusalPasswordBody = "refusal_password_body"
    case refusalUnknownTitle = "refusal_unknown_title"
    case refusalUnknownBody = "refusal_unknown_body"
    case updateRequiredTitle = "update_required_title"
    case updateRequiredBody = "update_required_body"
    // D-355: Sign in (Onboarding.kt's SignInContent) and the lockup's "Powered by LDS", one text in every language
    case signInTitle = "sign_in_title"
    case signInAgainTitle = "sign_in_again_title"
    case signInAgainBody = "sign_in_again_body"
    case signInEmailLabel = "sign_in_email_label"
    case signInPasswordLabel = "sign_in_password_label"
    case signInShowPassword = "sign_in_show_password"
    case signInHidePassword = "sign_in_hide_password"
    case signInButton = "sign_in_button"
    case signInWrong = "sign_in_wrong"
    case signInCheckDetails = "sign_in_check_details"
    case poweredBy = "powered_by"
    // D-356: the two-step page (Onboarding.kt's TwoStepContent); its title, body and wrong count come through the frame
    case twoStepCodeLabel = "two_step_code_label"
    case twoStepRecoveryLabel = "two_step_recovery_label"
    case twoStepUseRecovery = "two_step_use_recovery"
    case twoStepUseAuthenticator = "two_step_use_authenticator"
    case twoStepVerify = "two_step_verify"
    case twoStepBody = "two_step_body"
    // D-357: set-up, the recovery codes and the new password (AccountSetup.kt); their titles and bodies come through the frame
    case setupTwoStepTitle = "setup_two_step_title"
    case setupTwoStepBody = "setup_two_step_body"
    case setupTwoStepShowKey = "setup_two_step_show_key"
    case setupTwoStepKeyLabel = "setup_two_step_key_label"
    case setupTwoStepKeyHint = "setup_two_step_key_hint"
    case setupTwoStepTurnOn = "setup_two_step_turn_on"
    case setupTwoStepNewKey = "setup_two_step_new_key"
    case recoveryCodesTitle = "recovery_codes_title"
    case recoveryCodesBody = "recovery_codes_body"
    case recoveryCodesOnce = "recovery_codes_once"
    case recoveryCodesSignInAgain = "recovery_codes_sign_in_again"
    case recoveryCodesKept = "recovery_codes_kept"
    case newPasswordTitle = "new_password_title"
    case newPasswordBody = "new_password_body"
    case newPasswordLabel = "new_password_label"
    case newPasswordSave = "new_password_save"
    case passwordRules = "password_rules"
    case passwordRejectedWeak = "password_rejected_weak"
    case passwordRejectedPersonal = "password_rejected_personal"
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

    /// A string from the shared core (D-348, Words): an empty key is text given as it is; a count goes to StarCounts; any
    /// other key is one of the closed keys, its `%1$@`, `%2$@` filled in order by the core's fillSlots. A key outside the
    /// closed lists shows nothing (a Python test holds every key the core names to them).
    static func resolve(_ given: Words, shown: StarLanguage?, place: Locale) -> String {
        if given.stringName.isEmpty {
            return given.args.first ?? ""
        }
        if let tally = given.count {
            guard let counted = StarCountKey(rawValue: given.stringName) else { return "" }
            return StarCounts.words(counted, tally: Int(tally.intValue), place: place,
                                    shown: shown)
        }
        guard let known = StarWordKey(rawValue: given.stringName) else { return "" }
        return TodayFrameKt.fillSlots(catalogued: phrase(known, shown: shown), args: given.args)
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

    /// The app's own language (D-351, Android's currentLanguage): the catalogue's language the system chose for the
    /// app, or English when it is none of the four.
    static func appLanguage() -> StarLanguage {
        let picked: String = Bundle.main.preferredLocalizations.first ?? "en"
        return StarLanguage.school(picked) ?? StarLanguage.english
    }
}
