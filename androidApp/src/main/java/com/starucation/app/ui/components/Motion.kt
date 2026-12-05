package com.starucation.app.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.starucation.app.ui.theme.LocalReduceMotion

/*
 * Motion is small and quiet: a slight press on tap, short fades between screens, a gentle tick after signing or
 * paying. When the phone asks for less motion (LocalReduceMotion), every animation here becomes instant.
 */

/** A tween, or an instant change when the phone asks for less motion. */
@Composable
fun <T> starTween(millis: Int = 220): AnimationSpec<T> = if (LocalReduceMotion.current) snap() else tween(millis)

/** Tap feedback: the pressed element sinks slightly (to 97%) and springs back. Nothing moves with reduced motion. */
@Composable
fun Modifier.pressFeedback(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduce) 0.97f else 1f,
        animationSpec = if (reduce) snap() else spring(dampingRatio = 0.7f, stiffness = 700f),
        label = "press",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}
