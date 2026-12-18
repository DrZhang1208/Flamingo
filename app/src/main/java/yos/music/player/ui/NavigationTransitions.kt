package yos.music.player.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import kotlin.math.roundToInt

/**
 * Centralized, critically damped iOS/FlClash-style parallax navigation transitions.
 *
 * Using critically damped motion (`dampingRatio = 1f`, `stiffness = 460f`) avoids
 * long underdamped settle tails where NavHost keeps two full screens alive and
 * double-drawn, while the 28% background parallax keeps pushes and pops crisp.
 */
internal object NavigationTransitions {
    const val PARALLAX_RATIO = 0.28f

    val SlideSpec = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 460f,
        visibilityThreshold = IntOffset(1, 1)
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
 * Pops the back stack only while the current destination is still [Lifecycle.State.RESUMED],
 * preventing accidental double-pops or animation restarts on rapid back taps.
 */
fun NavController.safePopBackStack(): Boolean {
    val state = currentBackStackEntry?.lifecycle?.currentState
    if (state != null && !state.isAtLeast(Lifecycle.State.RESUMED)) {
        return false
    }
    return popBackStack()
}
