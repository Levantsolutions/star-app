package com.starucation.app.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
/**
 * [accent] follows light or dark (in dark its pair is swapped for text and selection). [fill] is always the theme's
 * deep brand colour, for coloured fills that carry a white icon or number in either theme.
 */
data class StarPalette(val accent: ThemeAccentColors, val fill: Color = accent.brand)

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

/**
 * In dark, an accent swaps its pair: the light member (onDarkMuted) writes and marks the selection, the brand colour
 * fills. Text on an accent fill always uses StarColors.surface, which is white in light and slate in dark.
 */
internal fun ThemeAccentColors.forDark() = ThemeAccentColors(brand = onDarkMuted, brandHover = brandSoft, brandSoft = brand, onDarkMuted = onDarkMuted)

/** Every role is set from StarColors, which already holds the light or dark set, so one builder serves both. */
private fun colorScheme(accent: ThemeAccentColors): ColorScheme = lightColorScheme(
    // Material's own uses of the primary colour (switches, focused fields, progress) take the main action's text
    // shade, which passes AA as text in both themes; PrimaryButton fills with StarColors.action itself.
    primary = StarColors.actionText,
    onPrimary = StarColors.onActionText,
    primaryContainer = StarColors.actionSoft,
    onPrimaryContainer = StarColors.actionInk,
    secondary = accent.brand,
    onSecondary = StarColors.surface,
    secondaryContainer = accent.brandSoft,
    onSecondaryContainer = StarColors.ink,
    tertiary = StarColors.emerald,
    onTertiary = StarColors.surface,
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
    // Field and control edges need 3:1 against the surface (WCAG 1.4.11); dividers between rows use the line.
    outline = StarColors.textFaint,
    outlineVariant = StarColors.line,
    error = StarColors.error,
    onError = StarColors.surface,
    errorContainer = StarColors.errorSurface,
    onErrorContainer = StarColors.error,
    surfaceContainerLowest = StarColors.surface,
    surfaceContainerHighest = StarColors.surfaceMuted,
    surfaceBright = StarColors.surface,
    surfaceDim = StarColors.canvas,
    inverseSurface = StarColors.ink,
    inverseOnSurface = StarColors.canvas,
)

/**
 * The type scale, one place for every screen. Headings: Plus Jakarta Sans. Body: Nunito on family and student
 * screens (warm, body 16sp), Plus Jakarta Sans on staff and finance screens (calmer and denser). Bigger is a choice
 * the person makes (DisplaySize), never the default. Arabic: Noto Sans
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
        headlineMedium = pick(style(heading, 24, 30, FontWeight.ExtraBold, -0.3), style(heading, 22, 28, FontWeight.Bold, -0.2)),
        // Page titles.
        headlineSmall = pick(style(heading, 22, 28, FontWeight.Bold, -0.2), style(heading, 20, 26, FontWeight.Bold, -0.2)),
        // Tile labels.
        titleLarge = pick(style(heading, 16, 22, FontWeight.ExtraBold), style(heading, 15, 20, FontWeight.Bold)),
        // Section titles and card titles.
        titleMedium = pick(style(heading, 17, 24, FontWeight.Bold), style(heading, 16, 22, FontWeight.Bold)),
        // Row titles.
        titleSmall = pick(style(body, 16, 22, FontWeight.Bold), style(body, 15, 20, FontWeight.SemiBold)),
        bodyLarge = pick(style(body, 16, 24, FontWeight.Normal), style(body, 15, 22, FontWeight.Normal)),
        bodyMedium = pick(style(body, 15, 22, FontWeight.Normal), style(body, 14, 20, FontWeight.Normal)),
        bodySmall = pick(style(body, 13, 18, FontWeight.SemiBold), style(body, 13, 18, FontWeight.Medium)),
        // The call to action only (white on the main action blue is 5.17:1, AA at any size).
        labelLarge = style(heading, 17, 22, FontWeight.ExtraBold),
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

/**
 * The app's own display size (Appearance sheet). Each step scales text, icons and tiles together, like the phone's
 * display-size setting, by scaling the density; the phone's own text size still applies on top (D-056).
 */
enum class DisplaySize(val scale: Float) { SMALL(0.9f), DEFAULT(1f), LARGE(1.15f), EXTRA_LARGE(1.3f) }

val LocalDisplaySize = staticCompositionLocalOf { DisplaySize.DEFAULT }

/** The app's own vibration setting (Appearance): when off, the app never vibrates, whatever the phone allows. */
val LocalHapticsOn = staticCompositionLocalOf { true }

/** Light or dark colours: the phone's choice by default, or always one of them (Appearance sheet, D-058). */
enum class DarkMode { SYSTEM, LIGHT, DARK }

/** True when the phone asks for less motion (animations off in its settings): motion then becomes instant. */
val LocalReduceMotion = staticCompositionLocalOf { false }

private fun reduceMotion(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

@Composable
fun StarTheme(
    theme: StarThemeName, familyFace: Boolean, arabic: Boolean, displaySize: DisplaySize = DisplaySize.DEFAULT,
    dark: Boolean = false,
    haptics: Boolean = true,
    content: @Composable () -> Unit,
) {
    // Chosen before anything below reads a colour (StarColors follows this switch everywhere).
    if (StarColors.dark != dark) StarColors.dark = dark
    val themeAccent = StarThemes.accents.getValue(theme)
    val accent = if (dark) themeAccent.forDark() else themeAccent
    val context = LocalContext.current
    val fonts = remember(context) { StarFonts.load(context) }
    val heading = if (arabic) fonts.arabic else fonts.ui
    val body = when {
        arabic -> fonts.arabic
        familyFace -> fonts.family
        else -> fonts.ui
    }
    val reduce = remember(context) { reduceMotion(context) }
    val phone = LocalDensity.current
    CompositionLocalProvider(
        LocalStarPalette provides StarPalette(accent, fill = themeAccent.brand), LocalFamilyFace provides familyFace, LocalReduceMotion provides reduce,
        LocalHapticsOn provides haptics,
        LocalDisplaySize provides displaySize,
        LocalDensity provides Density(phone.density * displaySize.scale, phone.fontScale),
    ) {
        MaterialTheme(colorScheme = colorScheme(accent), typography = typography(heading, body, familyFace, arabic), shapes = shapes) {
            ReadsInLayoutDirection(content)
        }
    }
}

/**
 * TalkBack reads [content] in its own layout direction (D-169). Compose orders TalkBack by the direction of the window's
 * root, which it never sets to right to left; only a traversal group is ordered by its own direction. Without this an
 * Arabic row (the top bar, the bottom bar, two tiles side by side) is read left to right, from its end. The box passes
 * the window's constraints on unchanged, as the root does, so nothing moves on screen.
 */
@Composable
fun ReadsInLayoutDirection(content: @Composable () -> Unit) {
    Box(Modifier.semantics { isTraversalGroup = true }, propagateMinConstraints = true) { content() }
}
