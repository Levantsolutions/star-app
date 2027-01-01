package com.starucation.app.ui

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.starucation.app.R
import com.starucation.app.withLatinDigits
import com.starucation.core.format.MonthNames
import com.starucation.core.format.stripBidiControls
import com.starucation.core.state.demoLanguageTag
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

/**
 * Text the app did not write standing alone on its line (a message, a subject, a sender): bidi controls a sender could
 * use to reorder what others see are removed, and no isolate is added, so its first strong letter can set the line's
 * direction. Always pair it with [ownDirection] on the style: without it the line takes the app's direction and an
 * English sentence in the Arabic app shows its full stop on the wrong side (A11Y-4, D-127).
 */
fun standalone(text: String): String = stripBidiControls(text)

/** The line's direction comes from its own first strong letter, or the app's when it has none (A11Y-4). */
fun TextStyle.ownDirection(): TextStyle = copy(textDirection = TextDirection.Content)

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

/**
 * The language the demo shows its screens in, when it differs from the app's [shown] one: the demo school's, unless a
 * language was [chosen] under More > Language (the choice wins). Null keeps the app's language.
 */
fun demoLanguage(chosen: AppLanguage?, shown: AppLanguage, schoolLanguage: String?): AppLanguage? =
    AppLanguage.fromTag(demoLanguageTag(chosen?.tag, shown.tag, schoolLanguage))

/**
 * Shows [content] in [language] without changing the app's language: the demo opens in its school's language when
 * nobody chose one under More > Language (owner device test). Null shows the app's own language. The wrapper keeps
 * the activity under it, so screens that need the activity still find it; Arabic keeps Western digits and turns the
 * layout right to left.
 */
@Composable
fun InLanguage(language: AppLanguage?, content: @Composable () -> Unit) {
    if (language == null) return content()
    val base = LocalContext.current
    val parent = LocalConfiguration.current
    val config = remember(language, parent) {
        Configuration(parent).apply { setLocale(withLatinDigits(Locale.forLanguageTag(language.tag))) }
    }
    val context = remember(base, config) { ContextThemeWrapper(base, base.theme).apply { applyOverrideConfiguration(config) } }
    val direction = if (config.layoutDirection == View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides config,
        LocalLayoutDirection provides direction,
        content = content,
    )
}
