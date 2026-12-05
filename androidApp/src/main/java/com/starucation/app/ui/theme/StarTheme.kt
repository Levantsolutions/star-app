package com.starucation.app.ui.theme

import android.annotation.SuppressLint
import android.content.Context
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
 * (.github/workflows/fonts.yml) converts them into res/font through a PR. They are looked up
 * by name at run time, so the app builds and runs with the system sans-serif until they arrive.
 */
data class StarPalette(val accent: ThemeAccentColors)

val LocalStarPalette = staticCompositionLocalOf { StarPalette(StarThemes.accents.getValue(StarThemes.default)) }
val LocalFamilyFace = staticCompositionLocalOf { false }

@Immutable
data class StarFontSet(val ui: FontFamily, val family: FontFamily, val arabic: FontFamily)

object StarFonts {
    // Resource names written by scripts/fonts/import_fonts.py; res/raw/keep.xml keeps them in release builds.
    private const val UI = "plus_jakarta_sans"
    private const val FAMILY = "nunito"
    private const val ARABIC = "noto_sans_arabic"
    private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)

    fun load(context: Context): StarFontSet =
        StarFontSet(ui = find(context, UI), family = find(context, FAMILY), arabic = find(context, ARABIC))

    // Looked up by name because the files arrive through the Import fonts PR, after this code.
    // Each face is one variable font, so every weight names its own position on the weight axis:
    // without it, bold text would draw at the file's default weight.
    @OptIn(ExperimentalTextApi::class)
    @SuppressLint("DiscouragedApi")
    private fun find(context: Context, name: String): FontFamily {
        val id = context.resources.getIdentifier(name, "font", context.packageName)
        return if (id == 0) {
            FontFamily.SansSerif
        } else {
            FontFamily(weights.map { Font(id, it, FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) })
        }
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
 * The type scale (design/tokens/star-tokens.json), one place for every screen.
 * Headings: Plus Jakarta Sans. Body: Nunito on family and student screens (warm), Plus Jakarta Sans on staff and
 * finance screens (dense). Arabic: Noto Sans Arabic throughout, with taller lines and no letter spacing.
 * Sizes stay modest: the largest text on a screen is the 22sp page title.
 */
private fun typography(heading: FontFamily, body: FontFamily, friendly: Boolean, arabic: Boolean): Typography {
    val extra = if (arabic) 4 else 0
    fun style(family: FontFamily, size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
        fontFamily = family, fontSize = size.sp, lineHeight = (line + extra).sp, fontWeight = weight,
        letterSpacing = if (arabic) 0.sp else tracking.sp, color = StarColors.ink,
    )
    val page = if (friendly) style(heading, 22, 28, FontWeight.Bold, -0.2) else style(heading, 20, 26, FontWeight.Bold, -0.2)
    return Typography(
        headlineMedium = style(heading, 26, 32, FontWeight.Bold, -0.3),
        headlineSmall = page,
        titleLarge = page,
        titleMedium = if (friendly) style(heading, 17, 24, FontWeight.SemiBold) else style(heading, 15, 22, FontWeight.SemiBold),
        titleSmall = if (friendly) style(body, 16, 22, FontWeight.Bold) else style(body, 15, 20, FontWeight.SemiBold),
        bodyLarge = if (friendly) style(body, 16, 24, FontWeight.Normal) else style(body, 15, 22, FontWeight.Normal),
        bodyMedium = if (friendly) style(body, 16, 24, FontWeight.Normal) else style(body, 14, 20, FontWeight.Normal),
        bodySmall = if (friendly) style(body, 14, 20, FontWeight.Normal) else style(body, 13, 18, FontWeight.Normal),
        // labelLarge is the amber call to action only: 18sp bold (large text, so AA on the amber token).
        labelLarge = style(heading, 18, 24, FontWeight.Bold),
        labelMedium = style(heading, 14, 20, FontWeight.SemiBold),
        labelSmall = style(heading, 12, 16, FontWeight.SemiBold, 0.2),
    )
}

/** Corners from the web kit: controls rounded-lg (8), panels rounded-xl (12), cards rounded-2xl (16). */
private val shapes = Shapes(
    extraSmall = RoundedCornerShape(StarRadius.md),
    small = RoundedCornerShape(StarRadius.md),
    medium = RoundedCornerShape(StarRadius.lg),
    large = RoundedCornerShape(StarRadius.xl),
    extraLarge = RoundedCornerShape(StarRadius.xl),
)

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
    CompositionLocalProvider(LocalStarPalette provides StarPalette(accent), LocalFamilyFace provides familyFace) {
        MaterialTheme(colorScheme = colorScheme(accent), typography = typography(heading, body, familyFace, arabic), shapes = shapes, content = content)
    }
}
