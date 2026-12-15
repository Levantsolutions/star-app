package com.starucation.app.ui.components

import com.starucation.app.ui.theme.LocalHapticsOn
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.starucation.core.capability.Module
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
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** The shell's shared-transition scope and the current screen's animation, for tile-to-screen transitions. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransition = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalScreenAnimation = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/** The key shared by a feature's home tile and its screen. */
fun tileKey(module: Module): String = "tile-" + module.key

/**
 * Joins a home tile and its screen: the screen grows out of the tile. Nothing happens outside the shell's
 * transitions or when the phone asks for less motion.
 *
 * [growOnly] is for the screen's side: the screen joins its tile only while it is opening. Going back is a plain
 * fade, with no shrink into the tile, so the tile never flies back while Today scrolls; a tile in flight was drawn
 * above the list and left its row when the person scrolled straight after coming back (owner device test of dev.10).
 * A screen left while still growing (Back pressed mid-open) keeps its tile and shrinks back smoothly, so it does not
 * snap to full size. The tile side has no fade of its own on the way home, so it shows with its neighbours.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedTile(key: String, growOnly: Boolean = false): Modifier {
    val shared = LocalSharedTransition.current
    val screen = LocalScreenAnimation.current
    if (shared == null || screen == null || LocalReduceMotion.current) return this
    val leaving = screen.transition.currentState == EnterExitState.Visible && screen.transition.targetState != EnterExitState.Visible
    if (growOnly && leaving) return this
    val enter = if (growOnly) fadeIn() else EnterTransition.None
    return with(shared) {
        this@sharedTile.sharedBounds(rememberSharedContentState(key), screen, enter = enter, boundsTransform = TILE_BOUNDS)
    }
}

/** The tile-to-screen bounds take as long as the screens' fade-through (90 ms out, then 220 ms in), then stop. */
@OptIn(ExperimentalSharedTransitionApi::class)
private val TILE_BOUNDS = BoundsTransform { _, _ -> tween(TILE_BOUNDS_MS) }
const val TILE_BOUNDS_MS = 310

/**
 * A light confirming tap of the phone's vibration, for a key confirmation (sign, approve, save the register, hand
 * in). Only when the app's vibration setting is on (Appearance); the phone's own touch-feedback setting applies too,
 * since Android ignores the request when the person has turned vibration feedback off.
 */
@Composable
fun rememberConfirmHaptic(): () -> Unit {
    val haptic = LocalHapticFeedback.current
    val on = LocalHapticsOn.current
    return remember(haptic, on) { { if (on) haptic.performHapticFeedback(HapticFeedbackType.Confirm) } }
}
