package com.vaultx.explorer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.unveilIn
import androidx.compose.animation.veilOut
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEvent
import kotlinx.coroutines.flow.StateFlow

/**
 * Durations and curves. Everything here is a Compose animation, so the phone's own "Remove animations"
 * setting turns all of it off. Movement that follows a finger uses the springs of MaterialTheme.motionScheme.
 */
object Motion {
    /** Swapping one bar for another. */
    const val QUICK = 150
    /** Panels and content that arrives. */
    const val STANDARD = 300
    /** One screen sliding over another. */
    const val SCREEN = 320
    /** Charts filling up. */
    const val CHART = 900
    /** Between one card and the next when a screen builds up. */
    const val STAGGER = 45
    val Arrive = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    /** For what stays in view from start to end. */
    val Glide = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val Leave = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

/**
 * Screens lie on top of each other. A deeper one slides in over the last, which moves a little aside and dims.
 * Going back slides it off again. Both screens stay solid all the way, so there is never an empty moment between them.
 */
@OptIn(ExperimentalAnimationApi::class)
class ScreenMotion(rightToLeft: Boolean) {
    private val side = if (rightToLeft) -1 else 1

    /** Whether the slide that runs now follows the finger. */
    private var swiping = false

    val enter: EnterTransition = slideInHorizontally(spec()) { side * it }
    val exit: ExitTransition = slideOutHorizontally(spec()) { -side * it / COVERED } + veilOut(spec(), Shade)
        get() = field.also { swiping = false }
    val popEnter: EnterTransition = slideInHorizontally(spec()) { -side * it / COVERED } + unveilIn(spec(), Shade)
        get() = field.also { swiping = false }
    val popExit: ExitTransition = slideOutHorizontally(spec()) { side * it }

    /** While the user swipes back, the finger sets the pace, so these run evenly. The screen shrinks and leaves with the finger. */
    val swipeEnter: EnterTransition = unveilIn(even(), Shade)
        get() = field.also { swiping = true }
    fun swipeExit(edge: Int): ExitTransition {
        val away = when (edge) {
            NavigationEvent.EDGE_LEFT -> 1
            NavigationEvent.EDGE_RIGHT -> -1
            else -> side
        }
        return slideOutHorizontally(even()) { away * it } + scaleOut(even(), targetScale = 0.8f)
    }

    /** For content that is not inside the NavHost but moves like the screen below does, 0 in place and 1 aside. */
    fun asideSpec(): FiniteAnimationSpec<Float> = if (swiping) even() else spec()
    fun asideOffset(aside: Float, width: Float) = if (swiping) 0f else -side * aside * width / COVERED

    private fun <T> spec() = tween<T>(Motion.SCREEN, easing = Motion.Glide)
    private fun <T> even() = tween<T>(Motion.SCREEN, easing = LinearEasing)

    private companion object {
        /** The screen below moves by one part in this many of its width. */
        const val COVERED = 5
        val Shade = Color.Black.copy(alpha = 0.35f)
    }
}

val AnimatedVisibilityScope.isMoving: Boolean
    get() = transition.isRunning || transition.currentState != transition.targetState

/**
 * The latest value, except while the screen is sliding: then it keeps the one it started with.
 * Building a list of files in the middle of the slide would make the slide stop and jump.
 */
@Composable
fun <T> StateFlow<T>.collectWhenStill(): State<T> {
    val latest = collectAsStateWithLifecycle()
    val screen = LocalScreen.current
    return remember(latest, screen) {
        var shown = value
        derivedStateOf {
            if (screen?.isMoving != true) shown = latest.value
            shown
        }
    }
}

/** A screen that stays built while others cover it, so that going back to it costs nothing. */
class KeptScreen {
    /** How far aside it has moved, or null while it is covered. */
    var aside by mutableStateOf<State<Float>?>(null)
}

/** Holds the content of [kept], below the NavHost. While covered it is not placed: not drawn, not touchable, not read out. */
@Composable
fun KeptScreenHost(kept: KeptScreen, motion: ScreenMotion, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            // Not being placed is not enough to hide it from a screen reader.
            .then(if (kept.aside == null) Modifier.clearAndSetSemantics {} else Modifier)
            .layout { measurable, constraints ->
                val screen = measurable.measure(constraints)
                layout(screen.width, screen.height) {
                    val aside = kept.aside ?: return@layout
                    screen.placeWithLayer(0, 0) { translationX = motion.asideOffset(aside.value, size.width) }
                }
            },
    ) { content() }
}

/** Takes the place of [kept] in the NavHost. It is see-through, and passes on touches and movement. */
@Composable
fun AnimatedVisibilityScope.KeptScreenSlot(kept: KeptScreen, motion: ScreenMotion) {
    val aside = transition.animateFloat({ motion.asideSpec() }, label = "aside") { if (it == EnterExitState.Visible) 0f else 1f }
    DisposableEffect(aside) {
        kept.aside = aside
        onDispose { if (kept.aside === aside) kept.aside = null }
    }
    Box(Modifier.fillMaxSize().ignoreTouches(transition.targetState == EnterExitState.PostExit))
}

/** Rounds the corners of a screen while it moves. Taps on a screen that is leaving do nothing, so Back can't act twice. */
@Composable
fun AnimatedVisibilityScope.MovingScreen(content: @Composable () -> Unit) {
    val moving = isMoving
    Box(
        Modifier
            .fillMaxSize()
            .preferredFrameRate(FrameRateCategory.High)
            .ignoreTouches(transition.targetState == EnterExitState.PostExit)
            .graphicsLayer {
                clip = moving
                shape = RoundedCornerShape(if (moving) 28.dp else 0.dp)
            },
    ) { content() }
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

val LocalScreen = compositionLocalOf<AnimatedVisibilityScope?> { null }
