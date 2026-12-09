package com.starucation.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.starucation.app.R
import com.starucation.core.format.MonthNames
import java.util.Locale

/**
 * The app's four languages (owner decision of 2026-12-09), in the order the Language screen lists them.
 * English is the fallback for a phone in any other language.
 */
enum class AppLanguage(val tag: String, val label: Int) {
    EN("en", R.string.language_en),
    AR("ar", R.string.language_ar),
    FR("fr", R.string.language_fr),
    DE("de", R.string.language_de),
    ;

    companion object {
        fun of(locale: Locale): AppLanguage = entries.firstOrNull { it.tag == locale.language } ?: EN
        fun fromTag(tag: String?): AppLanguage? = entries.firstOrNull { it.tag == tag }
    }
}

/**
 * Text the app did not write (a person's name, a document title, a reference) inside a translated sentence, isolated
 * (FSI ... PDI) so it keeps its own direction and never mixes with the sentence's: "Good morning, أ. هالة" stays in
 * that order in English, and an English title stays whole inside an Arabic sentence.
 */
fun isolate(text: String): String = "$FIRST_STRONG_ISOLATE$text$POP_DIRECTIONAL_ISOLATE"

/** Text that is always left to right (a version number, an amount with its currency code), isolated (LRI ... PDI). */
fun leftToRight(text: String): String = "$LEFT_TO_RIGHT_ISOLATE$text$POP_DIRECTIONAL_ISOLATE"

// The isolate characters are invisible, so they are built from their code points and never typed into a string
// (lint's BidiSpoofing check refuses them inside string literals).
private val FIRST_STRONG_ISOLATE = Char(0x2068)
private val LEFT_TO_RIGHT_ISOLATE = Char(0x2066)
private val POP_DIRECTIONAL_ISOLATE = Char(0x2069)

/** Month names and the day-month-year order of the app's language, for formatCalendarDate. */
@Composable
fun monthNames(): MonthNames = MonthNames(stringArrayResource(R.array.months_short).toList(), stringResource(R.string.date_day_month_year))
