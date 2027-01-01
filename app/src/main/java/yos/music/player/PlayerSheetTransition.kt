package yos.music.player

import android.os.Build
import android.os.CancellationSignal
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimationControlListener
import android.view.WindowInsetsAnimationController
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import yos.music.liquidglass.addSuperellipseRoundRect

// Cover the corners on the parent canvas, after the child layer has been scaled.
// A pre-scaled clip resamples the edge, and each child can add coverage to it.
internal fun Modifier.playerSheetBackdrop(sheet: PlayerSheetState) = drawWithCache {
    val bounds = size.toRect()
    val outside = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(bounds.inflate(2f))
        // Leave a full device pixel for antialiasing even at the 0.9 minimum scale.
        addSuperellipseRoundRect(bounds.deflate(1.25f), sheet.screenCorner.dp.toPx())
    }
    val paint = Paint().apply {
        isAntiAlias = true
        color = Color.Black
    }
    onDrawWithContent {
        if (sheet.progress > 0f) drawRect(Color.Black)
        drawContent()
        if (sheet.thisShowCorner && sheet.barShowCorner && !sheet.RTCorner) {
            scale(sheet.mainContainerCardScale) {
                drawContext.canvas.drawPath(outside, paint)
            }
        }
    }
}

// Both surfaces meet the status bar at rest. Fade out before the closer of their
// top edges reaches the icons. The full height bounds the player's actual travel.
internal fun playerStatusBarAlpha(
    progress: Float,
    cardScale: Float,
    heightPx: Int,
    statusBarPx: Int
): Float {
    if (heightPx <= 0 || statusBarPx <= 0) return 1f
    val edgePx = heightPx * minOf((1f - cardScale) * 0.5f, 1f - progress)
    return (1f - edgePx / (statusBarPx * 0.2f)).coerceIn(0f, 1f)
}

// System icons live above the app canvas. Keep the shown insets throughout the
// gesture so hiding the icons never moves titles, artwork or the drag handle.
@RequiresApi(Build.VERSION_CODES.R)
@Composable
internal fun PlayerSheetStatusBar(view: View, sheet: PlayerSheetState) {
    val transitioning by remember(sheet) {
        derivedStateOf { sheet.progress > 0f && sheet.progress < 1f }
    }
    if (!transitioning) return

    val scope = rememberCoroutineScope()
    DisposableEffect(view, sheet) {
        val bars = WindowInsets.Type.statusBars()
        if (view.rootWindowInsets?.isVisible(bars) != true) return@DisposableEffect onDispose { }
        val signal = CancellationSignal()
        var active: WindowInsetsAnimationController? = null
        val listener = object : WindowInsetsAnimationControlListener {
            override fun onReady(controller: WindowInsetsAnimationController, types: Int) {
                active = controller
                val statusBarPx = controller.shownStateInsets.top
                scope.launch {
                    snapshotFlow {
                        playerStatusBarAlpha(
                            sheet.progress, sheet.mainContainerCardScale, sheet.parentHeight.intValue, statusBarPx
                        )
                    }.collect { alpha ->
                        if (controller.isReady) controller.setInsetsAndAlpha(null, alpha, alpha)
                    }
                }
            }

            override fun onFinished(controller: WindowInsetsAnimationController) = Unit
            override fun onCancelled(controller: WindowInsetsAnimationController?) = Unit
        }
        view.windowInsetsController?.controlWindowInsetsAnimation(bars, -1L, null, signal, listener)
        onDispose {
            val controller = active
            if (controller != null && controller.isReady) controller.finish(true) else signal.cancel()
        }
    }
}
