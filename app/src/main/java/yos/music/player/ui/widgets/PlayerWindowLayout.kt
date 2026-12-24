package yos.music.player.ui.widgets

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val FREEFORM_TOP_INSET_SETTLE_MS = 900L

/**
 * 自由小窗切入过渡期，部分系统会先清空 statusBars 并在窗口过渡结束后再挂载 captionBar。
 * 在非分栏模式下对瞬时归零做短暂保持，避免顶部抓手条与专辑封面先上窜再下弹。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberStableTopInsetDp(
    splitWindow: Boolean,
    windowWidth: Dp,
    windowHeight: Dp
): Dp {
    val density = LocalDensity.current
    val visibleTopPx = WindowInsets.systemBars.getTop(density)
    val rawTopPx = if (splitWindow) visibleTopPx
        else maxOf(visibleTopPx, WindowInsets.systemBarsIgnoringVisibility.getTop(density))

    var heldTopPx by remember { mutableIntStateOf(rawTopPx) }
    SideEffect {
        if (rawTopPx > 0 || splitWindow) heldTopPx = rawTopPx
    }
    LaunchedEffect(rawTopPx, splitWindow, windowWidth, windowHeight) {
        if (rawTopPx == 0 && !splitWindow && heldTopPx > 0) {
            delay(FREEFORM_TOP_INSET_SETTLE_MS)
            heldTopPx = 0
        }
    }
    val effectivePx = if (rawTopPx > 0 || splitWindow) rawTopPx else heldTopPx
    return with(density) { effectivePx.toDp() }
}

/** Use actual player constraints, including freeform and split-screen windows. */
internal data class PlayerWindowLayout(val compact: Boolean, val split: Boolean) {
    val tabletLandscape: Boolean get() = split && !compact
}

// Transport row plus the two 25dp content margins. A short, wide window
// can fit two panes even when it cannot fit full-size transport buttons.
private const val CompactPaneWidthDp = 3 * 44 + 2 * 20 + 2 * 25
private const val FullPaneWidthDp = 2 * 61 + 58 + 2 * 43 + 2 * 25

internal fun playerWindowLayout(
    widthDp: Float,
    heightDp: Float,
    availableWidthDp: Float = widthDp - 28f,
    availableHeightDp: Float = heightDp
): PlayerWindowLayout {
    val landscape = widthDp > heightDp
    val split = landscape && widthDp >= 480f && availableWidthDp >= 2 * CompactPaneWidthDp
    return PlayerWindowLayout(
        compact = heightDp < 600f || availableHeightDp < 520f ||
            (landscape && availableWidthDp < 2 * FullPaneWidthDp),
        split = split
    )
}

// Phone landscape (split + compact) places only the controls stack in the right pane
// (no artwork above it, no bottom actions row below it), so full-size transport
// buttons fit whenever the pane is wide and tall enough.
private const val SplitFullControlsMinHeightDp = 280f
private const val SplitFullControlsPaneWidthDp = 2 * 61 + 58 + 2 * 24 + 2 * 25

internal fun playerCompactControls(
    layout: PlayerWindowLayout,
    availableWidthDp: Float,
    availableHeightDp: Float
): Boolean {
    if (!layout.split) return layout.compact
    if (layout.tabletLandscape) return false
    return availableHeightDp < SplitFullControlsMinHeightDp ||
        availableWidthDp < 2 * SplitFullControlsPaneWidthDp
}

/** Row assigns the rounding remainder to its first weighted child. */
internal fun lyricPaneWidthPx(widthPx: Int, split: Boolean): Int =
    if (split) (widthPx.coerceAtLeast(0) + 1) / 2 else widthPx

/** 直接挂在横屏歌词视口上，顶部留白和工具按钮不参与渐变计算。 */
internal fun Modifier.lyricPaneEdgeFade(
    topFade: Dp = 32.dp,
    bottomFade: Dp = 48.dp
): Modifier = drawWithCache {
    val height = size.height.coerceAtLeast(1f)
    val topEnd = (topFade.toPx() / height).coerceIn(0f, 0.5f)
    val bottomStart = (1f - bottomFade.toPx() / height).coerceIn(topEnd, 1f)
    val brush = Brush.verticalGradient(
        0f to Color.Transparent,
        topEnd to Color.Black,
        bottomStart to Color.Black,
        1f to Color.Transparent
    )
    val paint = Paint()
    val bounds = Rect(0f, 0f, size.width, size.height)
    onDrawWithContent {
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, paint)
        try {
            clipRect { this@onDrawWithContent.drawContent() }
            drawRect(brush, blendMode = BlendMode.DstIn)
        } finally {
            canvas.restore()
        }
    }
}

/** One fixed-coordinate mask replaces nested full-viewport offscreen passes. */
internal fun Modifier.clipPlayerLyrics(
    enabled: () -> Boolean,
    controlsTop: () -> Float?,
    lyricsTop: () -> Float? = { null },
    bottomMaskAlpha: () -> Float = { if (enabled()) 1f else 0f }
): Modifier = drawWithCache {
    val maskAlpha = bottomMaskAlpha().coerceIn(0f, 1f)
    val controls = controlsTop().takeIf { maskAlpha > 0f }
    val bottom = controls?.let { (it - 8.dp.toPx()).coerceIn(0f, size.height) } ?: size.height
    val fadeStart = if (controls != null) (bottom - 48.dp.toPx()).coerceAtLeast(0f) else bottom
    val top = lyricsTop()?.coerceIn(0f, fadeStart)
    val topEnd = top?.let { (it + 32.dp.toPx()).coerceAtMost(fadeStart) }
    val maskHeight = size.height.coerceAtLeast(1f)
    val bottomColor = Color.Black.copy(alpha = 1f - maskAlpha)
    val stops = buildList {
        add(0f to if (top == null) Color.Black else Color.Transparent)
        if (top != null && topEnd != null) {
            add(top / maskHeight to Color.Transparent)
            add(topEnd / maskHeight to Color.Black)
        }
        add(fadeStart / maskHeight to Color.Black)
        add(bottom / maskHeight to if (controls == null) Color.Black else bottomColor)
        add(1f to if (controls == null) Color.Black else bottomColor)
    }
    val brush = Brush.verticalGradient(colorStops = stops.toTypedArray())
    val paint = Paint()
    val clipBottom = if (controls != null && maskAlpha >= 1f) bottom else size.height
    val bounds = Rect(0f, 0f, size.width, clipBottom)
    onDrawWithContent {
        if (controls == null && top == null) drawContent() else {
            val canvas = drawContext.canvas
            canvas.saveLayer(bounds, paint)
            try {
                clipRect(bottom = clipBottom) { this@onDrawWithContent.drawContent() }
                drawRect(brush, blendMode = BlendMode.DstIn)
            } finally { canvas.restore() }
        }
    }
}
