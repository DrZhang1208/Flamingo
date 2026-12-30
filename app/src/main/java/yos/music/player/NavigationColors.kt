package yos.music.player

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.navigation.NavController
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.player.ui.NavigationTransitions
import yos.music.player.ui.UI

internal val LocalNavigationColors = staticCompositionLocalOf<NavigationColors?> { null }

/** Each composed album owns a separate slot, even when reopening the same album. */
@Stable
internal class AlbumBarColors(val visibility: State<Float>) {
    var surface by mutableStateOf<Color?>(null)
    var readiness by mutableStateOf<State<Float>?>(null)
    var darkStatusIcons by mutableStateOf<Boolean?>(null)
    val weight get() = (visibility.value * (readiness?.value ?: 1f)).coerceIn(0f, 1f)
    val glass by derivedStateOf {
        surface?.let { albumDockStyle(it) }
    }
}

@Stable
internal class NavigationColors {
    private val albums = mutableStateListOf<AlbumBarColors>()

    // Resolve ownership once at the crossing. Never recompose the glass on every slide frame.
    private val active by derivedStateOf(referentialEqualityPolicy()) {
        albums.lastOrNull { it.weight >= 0.5f }
    }
    val backgroundVisibility get() = albums.fold(1f) { remaining, page -> remaining * (1f - page.weight) }
    val surface get() = active?.surface
    val darkStatusIcons get() = active?.darkStatusIcons

    // Blend in composition order. During a quick pop/push both albums may be
    // moving, and disposing the outgoing one at zero weight changes nothing.
    fun glassStyle(base: LiquidGlassStyle): LiquidGlassStyle = albums.fold(base) { under, album ->
        val over = album.glass ?: return@fold under
        when (val weight = album.weight) {
            0f -> under
            1f -> over
            else -> LiquidGlassStyle.lerp(under, over, weight)
        }
    }

    fun background(base: Color, card: Boolean = false): Color = albums.fold(base) { under, album ->
        val surface = album.surface ?: return@fold under
        val target = if (card) albumDockCard(surface) else surface
        lerp(under, target, album.weight)
    }

    fun attach(album: AlbumBarColors) { albums.add(album) }
    fun detach(album: AlbumBarColors) { albums.remove(album) }
}

// Follow the page spring to rest. An interrupted transition reverses from
// its current value, including when the predictive back gesture is cancelled.
internal val albumVisibilitySpec = spring<Float>(
    dampingRatio = NavigationTransitions.SlideSpec.dampingRatio,
    stiffness = NavigationTransitions.SlideSpec.stiffness,
    visibilityThreshold = 0.001f
)

@Composable
internal fun rememberAlbumBarColors(
    scope: AnimatedContentScope?, isActive: Boolean, pane: Boolean, navController: NavController
): AlbumBarColors {
    // Landscape tabs retain their panes while hidden.
    val host = LocalNavigationColors.current.takeIf { isActive }
    val visibility = if (scope == null) remember { mutableFloatStateOf(1f) } else {
        scope.transition.animateFloat(
            transitionSpec = {
                when {
                    pane -> tween(if (targetState == EnterExitState.Visible) 220 else 160)
                    navController.currentDestination?.route == UI.Search -> tween(170)
                    else -> albumVisibilitySpec
                }
            }, label = "AlbumBarVisibility"
        ) { if (it == EnterExitState.Visible) 1f else 0f }
    }
    val album = remember(visibility) { AlbumBarColors(visibility) }
    // Register before loading the album. A slow cover cannot reorder overlapping pages.
    DisposableEffect(host, album) {
        host?.attach(album)
        onDispose { host?.detach(album) }
    }
    return album
}
