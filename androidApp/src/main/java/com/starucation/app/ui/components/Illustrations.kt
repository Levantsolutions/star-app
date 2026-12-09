package com.starucation.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.app.ui.theme.TagColors
import com.starucation.app.ui.theme.StarTags
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.ui.theme.StarThemes

/*
 * Simple flat drawings for empty states and confirmations, drawn in code from brand colours: no downloads, no
 * gradients. The welcome picture is a vector resource instead. They are decorative, so screen readers skip them; the words next to them say everything.
 * Each drawing works on a 100 x 100 grid scaled to its size.
 */

private val brandBlue = StarThemes.accents.getValue(StarThemeName.CLASSIC).brand

/** The pictures keep their bright light colours in both themes, like the mark: never dark fills. */
private val L = StarLightColors

/** Tag pairs as in the light theme, whatever the theme in use. */
private object LightTag {
    private fun light(t: TagColors) = if (StarColors.dark) TagColors(t.soft, t.text) else t
    val blue get() = light(StarTags.blue)
    val emerald get() = light(StarTags.emerald)
    val violet get() = light(StarTags.violet)
    val rose get() = light(StarTags.rose)
}

private fun DrawScope.u(v: Float) = v * size.minDimension / 100f
private fun DrawScope.p(x: Float, y: Float) = Offset(u(x), u(y))
private fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, color: Color, r: Float = 0f) =
    drawRoundRect(color, p(x, y), Size(u(w), u(h)), CornerRadius(u(r)))

/** A four-point sparkle, the drawings' only decoration. */
private fun DrawScope.sparkle(cx: Float, cy: Float, r: Float, color: Color) {
    val path = Path().apply {
        moveTo(u(cx), u(cy - r)); quadraticTo(u(cx), u(cy), u(cx + r), u(cy))
        quadraticTo(u(cx), u(cy), u(cx), u(cy + r)); quadraticTo(u(cx), u(cy), u(cx - r), u(cy))
        quadraticTo(u(cx), u(cy), u(cx), u(cy - r)); close()
    }
    drawPath(path, color)
}

/**
 * Welcome: the school drawing with the STARUCATION mark in the gable above the door (Step D). It is a vector
 * resource (res/drawable/welcome_school.xml) in the v3 palette, so the website and stores can reuse the same art.
 * The sun is the picture's one warm accent; the picture keeps its light colours in both themes, like the mark.
 */
@Composable
fun WelcomePicture(size: Dp = 200.dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.welcome_school), contentDescription = null, modifier = modifier.size(size).clearAndSetSemantics { })
}

/** Nothing waiting: an empty tray with a tick floating above it. */
@Composable
fun NothingWaitingPicture(size: Dp = 120.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        drawCircle(LightTag.emerald.soft, u(44f), p(50f, 52f))
        sparkle(22f, 26f, 5f, LightTag.violet.text)
        sparkle(80f, 30f, 3.5f, LightTag.blue.text)
        // tray
        val tray = Path().apply {
            moveTo(u(22f), u(62f)); lineTo(u(36f), u(62f)); lineTo(u(40f), u(70f)); lineTo(u(60f), u(70f))
            lineTo(u(64f), u(62f)); lineTo(u(78f), u(62f)); lineTo(u(74f), u(80f)); lineTo(u(26f), u(80f)); close()
        }
        drawPath(tray, L.surface)
        drawPath(tray, L.emerald, style = Stroke(u(2.2f)))
        // tick
        drawCircle(L.emerald, u(11f), p(50f, 40f))
        val tick = Path().apply { moveTo(u(45f), u(40.5f)); lineTo(u(49f), u(44.5f)); lineTo(u(56f), u(36.5f)) }
        drawPath(tick, L.surface, style = Stroke(u(2.6f), cap = StrokeCap.Round))
    }
}

/** All sent: a paper with a tick and an envelope, for "signed" and "paid" confirmations. */
@Composable
fun AllDonePicture(size: Dp = 120.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        drawCircle(LightTag.rose.soft, u(44f), p(50f, 52f))
        sparkle(80f, 22f, 5f, LightTag.blue.text)
        sparkle(18f, 40f, 3.5f, LightTag.violet.text)
        box(30f, 22f, 36f, 48f, L.surface, 4f)
        drawRoundRect(LightTag.rose.text, p(30f, 22f), Size(u(36f), u(48f)), CornerRadius(u(4f)), style = Stroke(u(2f)))
        box(36f, 32f, 24f, 3f, L.line, 1.5f)
        box(36f, 39f, 18f, 3f, L.line, 1.5f)
        val tick = Path().apply { moveTo(u(38f), u(54f)); lineTo(u(44f), u(60f)); lineTo(u(56f), u(47f)) }
        drawPath(tick, L.emerald, style = Stroke(u(3f), cap = StrokeCap.Round))
        // envelope
        box(52f, 58f, 28f, 20f, LightTag.blue.soft, 3f)
        val flap = Path().apply { moveTo(u(52f), u(59f)); lineTo(u(66f), u(70f)); lineTo(u(80f), u(59f)) }
        drawPath(flap, LightTag.blue.text, style = Stroke(u(1.8f), cap = StrokeCap.Round))
    }
}
