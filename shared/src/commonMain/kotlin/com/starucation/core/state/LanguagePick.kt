package com.starucation.core.state

/**
 * The app's language rules, for both apps (I9c1, D-351): one source for Android's Language.kt and the iOS app. The
 * four languages are the owner's (2026-12-09), by tag, in the order the Language screen lists them; a language is
 * only ever one of these tags, never text made into a language.
 */
val APP_LANGUAGE_TAGS: List<String> = listOf("en", "ar", "fr", "de")

/**
 * The language the demo shows its screens in, when it differs from the app's [showingTag] one: the demo school's
 * ([schoolTag]), unless a language was kept ([keptTag]) under More > Language (the choice wins). Null keeps the app's language. Android's
 * `demoLanguage` (Language.kt), by tag.
 */
fun demoLanguageTag(keptTag: String?, showingTag: String, schoolTag: String?): String? =
    if (keptTag != null) null else schoolTag?.takeIf { it in APP_LANGUAGE_TAGS && it != showingTag }

/** What a pick on the Language screen does (Android's MainActivity.kt:304 and :317). */
enum class LanguagePickOutcome {
    /** "Same as phone" picked inside a demo while nothing was chosen: the demo follows the phone, never saved. */
    FOLLOW_PHONE_IN_DEMO,

    /** The pick is kept on this phone: a language is saved, "Same as phone" removes the kept one. */
    KEEP,
}

/**
 * A pick of [pickTag] (null for "Same as phone") while [keptTag] is kept (null for none). Outside a demo every pick is
 * kept; inside one, "Same as phone" with nothing chosen makes the demo follow the phone while the same school is in
 * use, and any other pick is kept, as Android's `demoLanguageChoice` does.
 */
fun languagePick(pickTag: String?, keptTag: String?, inDemo: Boolean): LanguagePickOutcome =
    if (inDemo && pickTag == null && keptTag == null) LanguagePickOutcome.FOLLOW_PHONE_IN_DEMO else LanguagePickOutcome.KEEP

/** One row of the Language screen: its language's tag (null for "Same as phone"), its words' key and whether it is in use. */
class LanguageRow(val languageTag: String?, val wordKey: String, val isChosen: Boolean)

/**
 * The Language screen's rows (Android's LanguageScreen.kt): "Same as phone", then each language named in itself.
 * [usedTag] is the row in use: the choice, or inside a demo the school's language the demo shows (D-107).
 */
fun languageRows(usedTag: String?): List<LanguageRow> =
    listOf(LanguageRow(null, LANGUAGE_SYSTEM_KEY, usedTag == null)) +
        APP_LANGUAGE_TAGS.map { LanguageRow(it, LANGUAGE_NAME_KEYS.getValue(it), it == usedTag) }

/** What the More screen's Language row says (Android's `languageSummary`): the language in its own name, or "Same as phone". */
fun languageSummaryKey(usedTag: String?): String = LANGUAGE_NAME_KEYS[usedTag] ?: LANGUAGE_SYSTEM_KEY

/** A kept language tag read back: one of the four, or none for anything else ("system" or unknown: "Same as phone"). */
fun keptLanguage(storedTag: String?): String? = storedTag?.takeIf { it in APP_LANGUAGE_TAGS }

private const val LANGUAGE_SYSTEM_KEY = "language_system"

/** Each language's name in itself, by its catalogue key (English, العربية, Français, Deutsch: never translated). */
private val LANGUAGE_NAME_KEYS: Map<String, String> =
    mapOf("en" to "language_en", "ar" to "language_ar", "fr" to "language_fr", "de" to "language_de")
