package yos.music.player.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import kotlin.math.roundToInt

/**
 * Centralized iOS-style parallax navigation transitions.
 *
 * Uses a smooth zero-initial-velocity cubic-bezier curve (`420ms`) so push/pop
 * starts gently and glides unhurriedly while settling deterministically without
 * a ~200ms invisible spring tail where NavHost keeps two screens alive.
 */
internal object NavigationTransitions {
    const val PARALLAX_RATIO = 0.28f
    const val SLIDE_DURATION_MS = 420

    val SlideEasing = CubicBezierEasing(0.28f, 0f, 0.20f, 1f)

    val SlideSpec = tween<IntOffset>(
        durationMillis = SLIDE_DURATION_MS,
        easing = SlideEasing
    )

    fun parallaxOffset(fullWidth: Int): Int =
        -(fullWidth * PARALLAX_RATIO).roundToInt()

    val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        slideInHorizontally(SlideSpec) { fullWidth -> fullWidth }
    }

    val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        slideOutHorizontally(SlideSpec, targetOffsetX = ::parallaxOffset)
    }

    val popEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        slideInHorizontally(SlideSpec, initialOffsetX = ::parallaxOffset)
    }

    val popExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        slideOutHorizontally(SlideSpec) { fullWidth -> fullWidth }
    }
}

/**
 * Returns true only when no NavHost transition is currently in flight and the
 * top destination has reached [Lifecycle.State.RESUMED].
 *
 * In `navigation-compose:2.8.5`, calling `navigate()` while a `popBackStack()`
 * animation is still settling flips `ComposeNavigator.isPop` to `false` while
 * `SeekableTransitionState.currentState` is still the outgoing destination,
 * sending the popped screen through `exitTransition` (`-28%`) on top of the
 * destination behind it.
 */
internal fun NavController.canTransitionNavigate(): Boolean {
    val state = currentBackStackEntry?.lifecycle?.currentState
    if (state != null && !state.isAtLeast(Lifecycle.State.RESUMED)) {
        return false
    }
    if (visibleEntries.value.size > 1) {
        return false
    }
    return true
}

/**
 * Pops the back stack only while the current destination is settled,
 * preventing accidental double-pops or animation corruption on rapid back taps.
 */
fun NavController.safePopBackStack(): Boolean {
    if (!canTransitionNavigate()) return false
    return popBackStack()
}
