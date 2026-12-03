package com.starucation.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * STARUCATION theme. Colours come only from the generated token file (palette gate).
 * Themes repaint only the accent family (brand, hover, soft, on-dark muted).
 *
 * Fonts: Plus Jakarta Sans (interface), Nunito (family and student screens) and
 * Noto Sans Arabic (Arabic) are bundled OFL fonts. Until the font files are added to
 * res/font (docs/HANDOFF.md, owner action: copy from the platform's app/fonts), the
 * system sans-serif is used so the build stays green.
 */
data class StarPalette(val accent: ThemeAccentColors)

val LocalStarPalette = staticCompositionLocalOf { StarPalette(StarThemes.accents.getValue(StarThemes.default)) }
val LocalFamilyFace = staticCompositionLocalOf { false }

object StarFonts {
    val ui: FontFamily = FontFamily.SansSerif
    val family: FontFamily = FontFamily.SansSerif
    val arabic: FontFamily = FontFamily.SansSerif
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
    outline = StarColors.divider,
    outlineVariant = StarColors.line,
    error = StarColors.error,
    onError = StarColors.onDark,
    errorContainer = StarColors.errorSurface,
    onErrorContainer = StarColors.error,
)

private fun typography(family: FontFamily): Typography {
    fun style(size: Int, line: Int, weight: FontWeight) =
        TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, color = StarColors.ink)
    return Typography(
        headlineMedium = style(28, 36, FontWeight.Bold),
        headlineSmall = style(22, 30, FontWeight.Bold),
        titleLarge = style(22, 30, FontWeight.Bold),
        titleMedium = style(18, 26, FontWeight.Bold),
        titleSmall = style(16, 24, FontWeight.SemiBold),
        bodyLarge = style(16, 24, FontWeight.Normal),
        bodyMedium = style(16, 24, FontWeight.Normal),
        bodySmall = style(14, 20, FontWeight.Normal),
        labelLarge = style(18, 24, FontWeight.Bold),
        labelMedium = style(14, 20, FontWeight.SemiBold),
        labelSmall = style(13, 18, FontWeight.Medium),
    )
}

@Composable
fun StarTheme(theme: StarThemeName, familyFace: Boolean, arabic: Boolean, content: @Composable () -> Unit) {
    val accent = StarThemes.accents.getValue(theme)
    val family = when {
        arabic -> StarFonts.arabic
        familyFace -> StarFonts.family
        else -> StarFonts.ui
    }
    CompositionLocalProvider(LocalStarPalette provides StarPalette(accent), LocalFamilyFace provides familyFace) {
        MaterialTheme(colorScheme = colorScheme(accent), typography = typography(family), content = content)
    }
}
