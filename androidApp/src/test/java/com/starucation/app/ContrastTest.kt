package com.starucation.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.starucation.app.ui.components.DISC_ON_SOLID
import com.starucation.app.ui.theme.StarAccents
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarThemes
import com.starucation.app.ui.theme.forDark
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WCAG AA for the app's colours (owner, Step C): every pair the screens draw text or icons with has at least 4.5:1,
 * in light and in dark, for the four themes. The pairs are named after where they are used.
 */
class ContrastTest {
    private val problems = mutableListOf<String>()

    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun aa(what: String, text: Color, background: Color) {
        val r = ratio(text, background)
        if (r < AA) problems += "${if (StarColors.dark) "dark" else "light"}: $what is %.2f:1".format(r)
    }

    private fun bothThemes(check: () -> Unit) {
        for (dark in listOf(false, true)) {
            StarColors.dark = dark
            check()
        }
    }

    @After
    fun reset() {
        StarColors.dark = false
    }

    @Test
    fun textOnSurfaces() = bothThemes {
        val c = StarColors
        for ((name, text) in listOf("ink" to c.ink, "textMuted" to c.textMuted, "textFaint" to c.textFaint)) {
            aa("$name on canvas", text, c.canvas)
            aa("$name on surface", text, c.surface)
            aa("$name on surfaceMuted", text, c.surfaceMuted)
            aa("$name on the Needs you today card", text, c.actionSoft)
        }
        aa("status text on its surface (success)", c.emerald, c.emeraldSurface)
        aa("status text on its surface (warning)", c.warning, c.warningSurface)
        aa("status text on its surface (error)", c.error, c.errorSurface)
        aa("success text on surface", c.emerald, c.surface)
        aa("error text on surface", c.error, c.surface)
        aa("Demo badge", c.warning, c.sunSurface)
        assertNone()
    }

    @Test
    fun actions() = bothThemes {
        val c = StarColors
        aa("button label on the main action", c.onSolid, c.action)
        aa("button label on the main action, pressed", c.onSolid, c.actionPressed)
        aa("button label on the main action, hover", c.onSolid, c.actionHover)
        aa("Sign in label on the brand orange (welcome)", c.onSolid, c.brandOrange)
        aa("Sign in label on the brand orange, hover", c.onSolid, c.brandOrangeHover)
        aa("Needs you today title and icons", c.actionInk, c.actionSoft)
        aa("action text (fields, switches) on surface", c.actionText, c.surface)
        aa("action text on canvas", c.actionText, c.canvas)
        aa("text on the action text colour", c.onActionText, c.actionText)
        aa("header count", c.onSolid, c.action)
        assertNone()
    }

    @Test
    fun tilePalette() = bothThemes {
        val c = StarColors
        StarAccents.all.forEachIndexed { i, a ->
            aa("accent $i: white label and icon on its bright tile", c.onSolid, a.solid)
            aa("accent $i: count on its tile (tile colour on the white pill)", a.solid, c.onSolid)
            aa("accent $i: icon on its soft disc", a.strong, a.soft)
            aa("accent $i: icon and text on surface", a.strong, c.surface)
            aa("accent $i: icon and text on canvas", a.strong, c.canvas)
        }
        assertNone()
    }

    @Test
    fun theFourThemes() = bothThemes {
        val c = StarColors
        for ((name, light) in StarThemes.accents) {
            val accent = if (c.dark) light.forDark() else light
            aa("$name: links and quiet buttons on surface", accent.brand, c.surface)
            aa("$name: links and quiet buttons on canvas", accent.brand, c.canvas)
            aa("$name: text on a brand fill", c.surface, accent.brand)
            aa("$name: chosen chip text on its soft fill", accent.brand, accent.brandSoft)
            // Chosen segments and avatars fill with the deep brand colour in both themes, with white text.
            aa("$name: white on the deep brand fill", c.onSolid, light.brand)
        }
        assertNone()
    }

    /**
     * Count badges (owner, Step B2): the badge shape stands out from what it sits on (3:1) and its number reads on the
     * badge (4.5:1). On a bright tile: a white badge with the number in the tile's colour. On staff tiles and the
     * header: the action blue with a white number.
     */
    @Test
    fun countBadges() = bothThemes {
        val c = StarColors
        StarAccents.all.forEachIndexed { i, a ->
            shape("accent $i: white badge on its bright tile", c.onSolid, a.solid)
            shape("accent $i: white icon on its tile's icon disc", c.onSolid, a.solid.blendTowardsWhite(DISC_ON_SOLID))
            aa("accent $i: number in the tile's colour on the white badge", a.solid, c.onSolid)
        }
        shape("blue badge on a staff tile and the header", c.action, c.surface)
        aa("white number on the blue badge", c.onSolid, c.action)
        assertNone()
    }

    private fun shape(what: String, badge: Color, background: Color) {
        val r = ratio(badge, background)
        if (r < SHAPE) problems += "${if (StarColors.dark) "dark" else "light"}: $what is %.2f:1".format(r)
    }

    @Test
    fun attendanceSegments() = bothThemes {
        val c = StarColors
        aa("Present, chosen", c.onSolid, StarAccents.green.solid)
        aa("Absent, chosen", c.onSolid, StarAccents.red.solid)
        aa("Late, chosen", c.onSolid, StarAccents.orange.solid)
        // Excused fills with the deep brand colour of the theme, which tilePalette checks for every theme.
        assertNone()
    }

    /** Accessibility pass (9e, D-100): an unchosen chip or segment shows its edge on every surface it sits on. */
    @Test
    fun unchosenChipEdges() = bothThemes {
        val c = StarColors
        for ((name, bg) in listOf("surface" to c.surface, "canvas" to c.canvas, "surfaceMuted" to c.surfaceMuted)) {
            shape("unchosen chip edge (textFaint) on $name", c.textFaint, bg)
        }
        assertNone()
    }

    /**
     * Material's own colour roles (StarTheme's colour scheme): the text and icons Material components draw on each
     * container, the snackbar's inverse pair, and the field edge and focus colour against the surfaces (D-171).
     */
    @Test
    fun materialRoles() = bothThemes {
        val c = StarColors
        aa("onPrimary on primary (a filled Material button, a chosen switch's thumb)", c.onActionText, c.actionText)
        aa("onPrimaryContainer on primaryContainer", c.actionInk, c.actionSoft)
        aa("onTertiary on tertiary", c.surface, c.emerald)
        aa("onTertiaryContainer on tertiaryContainer", c.emerald, c.emeraldSurface)
        aa("onBackground on background", c.ink, c.canvas)
        aa("onSurfaceVariant on surfaceVariant (field labels, helper text)", c.textMuted, c.surfaceMuted)
        aa("onError on error", c.surface, c.error)
        aa("onErrorContainer on errorContainer", c.error, c.errorSurface)
        aa("inverseOnSurface on inverseSurface (snackbars)", c.canvas, c.ink)
        for ((name, bg) in listOf("surface" to c.surface, "canvas" to c.canvas, "surfaceMuted" to c.surfaceMuted)) {
            shape("outline (a field's edge) on $name", c.textFaint, bg)
            shape("primary (a focused field's edge, a switch, progress) on $name", c.actionText, bg)
        }
        aa("the wordmark's Powered by line (emerald) on canvas", c.emerald, c.canvas)
        // BrandLockup(onBlue = true): no screen uses it today; checked so it can be used safely.
        aa("the wordmark on the action blue", c.onDark, c.action)
        aa("the wordmark's Powered by line on the action blue", c.ldsOnBlue, c.action)
        assertNone()
    }

    /** The four themes' secondary roles: Material's secondary text on its container (onSecondary on the secondary fill
     * is theFourThemes' "text on a brand fill"). */
    @Test
    fun materialSecondaryRoles() = bothThemes {
        val c = StarColors
        for ((name, light) in StarThemes.accents) {
            val accent = if (c.dark) light.forDark() else light
            aa("$name: onSecondaryContainer on secondaryContainer", c.ink, accent.brandSoft)
        }
        assertNone()
    }

    /** The icon disc on a bright tile: white at [alpha] over the tile's colour (Kit.kt, DISC_ON_SOLID). */
    private fun Color.blendTowardsWhite(alpha: Float) =
        Color(red + (1f - red) * alpha, green + (1f - green) * alpha, blue + (1f - blue) * alpha)

    private fun assertNone() = assertTrue(problems.joinToString("\n"), problems.isEmpty())
}

private const val AA = 4.5

/** WCAG 1.4.11, non-text contrast: a shape against what is next to it. */
private const val SHAPE = 3.0
