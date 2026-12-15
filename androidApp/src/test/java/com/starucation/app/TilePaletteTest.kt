package com.starucation.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.theme.StarColors
import com.starucation.core.capability.Module
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The home tiles (owner device test of dev.10, finding 5, D-110): light, and clearly different from each other.
 * 1. Every tile solid is as light as white text allows: under 5:1 against white. ContrastTest keeps it at 4.5:1 or more.
 * 2. Any two tile families are at least 20 degrees apart in hue, so neighbours never look alike, and every tile is as
 *    far from the main action blue, so a tile never looks like the screen's button. The grey (slate) has almost no hue
 *    and differs from the others by being grey.
 * Both checks run in light and in dark.
 */
class TilePaletteTest {
    private fun solids(): List<Color> = Module.entries.map { TileAccents.of(it).solid }.distinct()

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
    fun tilesAreLight() = bothThemes {
        val heavy = solids().filter { ratioToWhite(it) >= LIGHT_LIMIT }.map { "${hex(it)} is %.2f:1".format(ratioToWhite(it)) }
        assertTrue("tile solids darker than they need to be:\n" + heavy.joinToString("\n"), heavy.isEmpty())
    }

    @Test
    fun tileHuesAreApart() = bothThemes {
        val coloured = solids().filter { saturation(it) >= GREY_SATURATION } + StarColors.action
        val close = mutableListOf<String>()
        for ((i, a) in coloured.withIndex()) {
            for (b in coloured.drop(i + 1)) {
                val d = abs(hue(a) - hue(b)).let { min(it, 360f - it) }
                if (d < MIN_HUE_APART) close += "${hex(a)} and ${hex(b)} are %.0f degrees apart".format(d)
            }
        }
        assertTrue("tile families too alike:\n" + close.joinToString("\n"), close.isEmpty())
        assertTrue("there are tile families to compare", coloured.size >= 2)
    }

    private fun ratioToWhite(c: Color) = 1.05 / (c.luminance() + 0.05)

    private fun hue(c: Color): Float {
        val hi = max(c.red, max(c.green, c.blue))
        val d = hi - min(c.red, min(c.green, c.blue))
        if (d == 0f) return 0f
        val h = when (hi) {
            c.red -> ((c.green - c.blue) / d).mod(6f)
            c.green -> (c.blue - c.red) / d + 2f
            else -> (c.red - c.green) / d + 4f
        }
        return h * 60f
    }

    /** HSL saturation. */
    private fun saturation(c: Color): Float {
        val hi = max(c.red, max(c.green, c.blue))
        val lo = min(c.red, min(c.green, c.blue))
        val l = (hi + lo) / 2f
        return if (hi == lo) 0f else (hi - lo) / (1f - abs(2f * l - 1f))
    }

    private fun hex(c: Color) = "#%06X".format(
        (Math.round(c.red * 255) shl 16) or (Math.round(c.green * 255) shl 8) or Math.round(c.blue * 255),
    )

    private companion object {
        const val LIGHT_LIMIT = 5.0
        const val MIN_HUE_APART = 20f
        const val GREY_SATURATION = 0.3f
    }
}
