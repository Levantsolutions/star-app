package com.starucation.app.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.unit.sp

/**
 * STARUCATION theme. Colours come only from the generated token file (palette gate).
 * Themes repaint only the accent family (brand, hover, soft, on-dark muted).
 *
 * Fonts: Plus Jakarta Sans (headings and staff screens), Nunito (body on family and student screens) and
 * Noto Sans Arabic (Arabic) are the platform's OFL fonts. The "Import fonts" workflow
 * (.github/workflows/fonts.yml) brings them into assets/fonts through a PR. They are looked up
 * by name at run time, so the app builds and runs with the system sans-serif until they arrive.
 */
data class StarPalette(val accent: ThemeAccentColors)

val LocalStarPalette = staticCompositionLocalOf { StarPalette(StarThemes.accents.getValue(StarThemes.default)) }
val LocalFamilyFace = staticCompositionLocalOf { false }

@Immutable
data class StarFontSet(val ui: FontFamily, val family: FontFamily, val arabic: FontFamily)

object StarFonts {
    // Files written by scripts/fonts/import_fonts.py ("Import fonts" workflow), unmodified from google/fonts.
    private const val DIR = "fonts"
    private const val UI = "plus_jakarta_sans.ttf"
    private const val FAMILY = "nunito.ttf"
    private const val ARABIC = "noto_sans_arabic.ttf"
    private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)

    fun load(context: Context): StarFontSet {
        val present = runCatching { context.assets.list(DIR)?.toSet() }.getOrNull().orEmpty()
        return StarFontSet(
            ui = find(context, present, UI), family = find(context, present, FAMILY), arabic = find(context, present, ARABIC),
        )
    }

    // Each face is one variable font. Every weight names its own position on the weight axis, and the fonts are
    // assets so the typeface is built with that position (Typeface.Builder); without it, text would draw at the
    // file's default weight, which for Nunito is its lightest.
    @OptIn(ExperimentalTextApi::class)
    private fun find(context: Context, present: Set<String>, file: String): FontFamily =
        if (file !in present) {
            FontFamily.SansSerif
        } else {
            FontFamily(
                weights.map {
                    Font("$DIR/$file", context.assets, it, FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
                },
            )
        }
}

private fun colorScheme(accent: ThemeAccentColors): ColorScheme = lightColorScheme(
    primary = StarColors.amberCta,          // the one primary action per screen
    onPrimary = StarColors.onDark,
    primaryContainer = StarColors.amberSurface,
    onPrimaryContainer = StarColors.amberActive,
    secondary = accent.brand,
    onSecondary = StarColors.onDark,
    secondaryContainer = accent.brandSoft,
    onSecondaryContainer = StarColors.ink,
    tertiary = StarColors.emerald,
    onTertiary = StarColors.onDark,
    tertiaryContainer = StarColors.emeraldSurface,
    onTertiaryContainer = StarColors.emerald,
    background = StarColors.canvas,
    onBackground = StarColors.ink,
    surface = StarColors.surface,
    onSurface = StarColors.ink,
    surfaceVariant = StarColors.surfaceMuted,
    onSurfaceVariant = StarColors.textMuted,
    surfaceContainer = StarColors.surface,
    surfaceContainerLow = StarColors.canvas,
    surfaceContainerHigh = StarColors.surfaceMuted,
    // Field and control edges need 3:1 against white (WCAG 1.4.11); dividers between rows use the light line.
    outline = StarColors.textFaint,
    outlineVariant = StarColors.line,
    error = StarColors.error,
    onError = StarColors.onDark,
    errorContainer = StarColors.errorSurface,
    onErrorContainer = StarColors.error,
)

/**
 * The type scale, one place for every screen. Headings: Plus Jakarta Sans. Body: Nunito on family and student
 * screens (large and warm), Plus Jakarta Sans on staff and finance screens (calmer and denser). Arabic: Noto Sans
 * Arabic throughout, with taller lines and no letter spacing.
 */
private fun typography(heading: FontFamily, body: FontFamily, friendly: Boolean, arabic: Boolean): Typography {
    val extra = if (arabic) 4 else 0
    fun style(family: FontFamily, size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
        fontFamily = family, fontSize = size.sp, lineHeight = (line + extra).sp, fontWeight = weight,
        letterSpacing = if (arabic) 0.sp else tracking.sp, color = StarColors.ink,
    )
    fun pick(family: TextStyle, staff: TextStyle) = if (friendly) family else staff
    return Typography(
        // Greeting on the home screen.
        headlineMedium = pick(style(heading, 28, 34, FontWeight.ExtraBold, -0.4), style(heading, 24, 30, FontWeight.Bold, -0.3)),
        // Page titles.
        headlineSmall = pick(style(heading, 24, 30, FontWeight.ExtraBold, -0.3), style(heading, 21, 28, FontWeight.Bold, -0.2)),
        // Tile labels.
        titleLarge = pick(style(heading, 18, 24, FontWeight.ExtraBold, -0.1), style(heading, 16, 22, FontWeight.Bold)),
        // Section titles and card titles.
        titleMedium = pick(style(heading, 18, 24, FontWeight.Bold), style(heading, 16, 22, FontWeight.Bold)),
        // Row titles.
        titleSmall = pick(style(body, 17, 24, FontWeight.Bold), style(body, 15, 20, FontWeight.SemiBold)),
        bodyLarge = pick(style(body, 17, 26, FontWeight.Normal), style(body, 15, 22, FontWeight.Normal)),
        bodyMedium = pick(style(body, 16, 24, FontWeight.Normal), style(body, 14, 20, FontWeight.Normal)),
        bodySmall = pick(style(body, 14, 20, FontWeight.SemiBold), style(body, 13, 18, FontWeight.Medium)),
        // The amber call to action only: 18sp bold (large text, so AA on the amber token).
        labelLarge = style(heading, 18, 24, FontWeight.ExtraBold),
        // Other buttons and chips.
        labelMedium = style(heading, 15, 20, FontWeight.Bold),
        // Badges, counts and small labels.
        labelSmall = style(heading, 12, 16, FontWeight.Bold, 0.2),
    )
}

/** Generous rounded shapes: fields 12, buttons and chips 16, cards 20, tiles 24. */
private val shapes = Shapes(
    extraSmall = RoundedCornerShape(StarRadius.lg),
    small = RoundedCornerShape(StarRadius.xl),
    medium = RoundedCornerShape(StarRadius.xxl),
    large = RoundedCornerShape(StarRadius.xxxl),
    extraLarge = RoundedCornerShape(StarRadius.xxxl),
)

/** True when the phone asks for less motion (animations off in its settings): motion then becomes instant. */
val LocalReduceMotion = staticCompositionLocalOf { false }

private fun reduceMotion(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

@Composable
fun StarTheme(theme: StarThemeName, familyFace: Boolean, arabic: Boolean, content: @Composable () -> Unit) {
    val accent = StarThemes.accents.getValue(theme)
    val context = LocalContext.current
    val fonts = remember(context) { StarFonts.load(context) }
    val heading = if (arabic) fonts.arabic else fonts.ui
    val body = when {
        arabic -> fonts.arabic
        familyFace -> fonts.family
        else -> fonts.ui
    }
    val reduce = remember(context) { reduceMotion(context) }
    CompositionLocalProvider(
        LocalStarPalette provides StarPalette(accent), LocalFamilyFace provides familyFace, LocalReduceMotion provides reduce,
    ) {
        MaterialTheme(colorScheme = colorScheme(accent), typography = typography(heading, body, familyFace, arabic), shapes = shapes, content = content)
    }
}
