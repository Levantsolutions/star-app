package com.starucation.app.ui.theme

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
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
import androidx.compose.ui.unit.sp

/**
 * STARUCATION theme. Colours come only from the generated token file (palette gate).
 * Themes repaint only the accent family (brand, hover, soft, on-dark muted).
 *
 * Fonts: Plus Jakarta Sans (interface), Nunito (family and student screens) and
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
    private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

    fun load(context: Context): StarFontSet =
        StarFontSet(ui = find(context, UI), family = find(context, FAMILY), arabic = find(context, ARABIC))

    // Looked up by name because the files arrive through the Import fonts PR, after this code.
    // Each face is one variable font; Compose sets its weight axis from the FontWeight (API 26+).
    @SuppressLint("DiscouragedApi")
    private fun find(context: Context, name: String): FontFamily {
        val id = context.resources.getIdentifier(name, "font", context.packageName)
        return if (id == 0) FontFamily.SansSerif else FontFamily(weights.map { Font(id, it) })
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
    val context = LocalContext.current
    val fonts = remember(context) { StarFonts.load(context) }
    val family = when {
        arabic -> fonts.arabic
        familyFace -> fonts.family
        else -> fonts.ui
    }
    CompositionLocalProvider(LocalStarPalette provides StarPalette(accent), LocalFamilyFace provides familyFace) {
        MaterialTheme(colorScheme = colorScheme(accent), typography = typography(family), content = content)
    }
}
