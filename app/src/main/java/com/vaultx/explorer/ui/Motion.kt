package com.vaultx.explorer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * Durations and curves. Everything here is a Compose animation, so the phone's own "Remove animations"
 * setting turns all of it off. Movement that follows a finger uses the springs of MaterialTheme.motionScheme.
 */
object Motion {
    /** Swapping one bar for another. */
    const val QUICK = 150
    /** Screens, panels and content that arrives. */
    const val STANDARD = 300
    /** Charts filling up. */
    const val CHART = 900
    /** Between one card and the next when a screen builds up. */
    const val STAGGER = 45
    val Arrive = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val Leave = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

/** Deeper screens come in from the end and push the last one a little aside. Going back is the same in reverse. */
class ScreenMotion(rightToLeft: Boolean) {
    private val side = if (rightToLeft) -1 else 1
    private fun arrive(from: Int): EnterTransition =
        slideInHorizontally(tween(Motion.STANDARD, easing = Motion.Arrive)) { from * it / 8 } + fadeIn(tween(Motion.STANDARD - 90, 60))
    private fun leave(to: Int): ExitTransition =
        slideOutHorizontally(tween(Motion.STANDARD, easing = Motion.Arrive)) { to * it / 8 } + fadeOut(tween(90))

    val enter = arrive(side)
    val exit = leave(-side)
    val popEnter = arrive(-side)
    val popExit = leave(side)
}

/** Fades in and rises a little, once. Coming back to the screen does not play it again. */
@Composable
fun Modifier.appear(order: Int = 0): Modifier {
    var played by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        played = true
        progress.animateTo(1f, tween(Motion.STANDARD, order * Motion.STAGGER, Motion.Arrive))
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 16.dp.toPx()
    }
}

/** Gives way slightly under the finger. */
@Composable
fun Modifier.pressScale(source: InteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Something on its way out must not react to a second tap. */
fun Modifier.ignoreTouches(ignore: Boolean): Modifier = if (!ignore) this else pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

/** A bottom panel that slides up while there is a [value], and keeps showing the last one while it slides away. */
@Composable
fun <T : Any> SlidingPanel(value: T?, content: @Composable (T) -> Unit) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    AnimatedVisibility(
        visible = value != null,
        enter = expandVertically(tween(Motion.STANDARD, easing = Motion.Arrive), Alignment.Top) + fadeIn(tween(Motion.QUICK)),
        exit = shrinkVertically(tween(Motion.QUICK, easing = Motion.Leave), Alignment.Top) + fadeOut(tween(Motion.QUICK)),
    ) {
        @Suppress("UNCHECKED_CAST")
        Box(Modifier.ignoreTouches(value == null)) { (last[0] as T?)?.let { content(it) } }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransition = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalScreen = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** The icon tapped on one screen travels to the element with the same [key] on the next. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.travels(key: String): Modifier {
    val shared = LocalSharedTransition.current ?: return this
    val screen = LocalScreen.current ?: return this
    return with(shared) { this@travels.sharedElement(rememberSharedContentState(key), screen) }
}
