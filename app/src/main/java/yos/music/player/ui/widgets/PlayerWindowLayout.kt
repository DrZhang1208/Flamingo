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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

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
internal fun playerWindowLayout(widthDp: Float, heightDp: Float) = PlayerWindowLayout(
    compact = heightDp < 600f,
    split = widthDp >= 480f && widthDp > heightDp
)

/** Keep the host coordinate space so shared-element bounds remain comparable. */
internal fun Modifier.playerWindowPane(start: Float, fraction: Float): Modifier = layout { measurable, constraints ->
    val width = (constraints.maxWidth * fraction).roundToInt().coerceAtLeast(1)
    val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, child.height) {
        child.place((constraints.maxWidth * start).roundToInt(), 0)
    }
}

/** 横屏歌词面板的顶/底渐变：歌词滚出容器边缘时淡出而非硬切。 */
internal fun Modifier.verticalEdgeFade(topFade: Dp = 24.dp, bottomFade: Dp = 24.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val height = size.height.coerceAtLeast(1f)
            val top = (topFade.toPx() / height).coerceIn(0f, 0.5f)
            val bottom = (bottomFade.toPx() / height).coerceIn(0f, 0.5f)
            val brush = Brush.verticalGradient(
                0f to Color.Transparent,
                top to Color.Black,
                (1f - bottom).coerceAtLeast(top) to Color.Black,
                1f to Color.Transparent
            )
            onDrawWithContent {
                drawContent()
                drawRect(brush, blendMode = BlendMode.DstIn)
            }
        }

/** 横屏歌词面板顶/底渐变（saveLayer+DstIn，与竖屏 clipPlayerLyrics 同机制——
 *  Offscreen 图层变体在该面板上不生效）。顶部先让过 Lyric 的 16dp 固定垫高
 *  （insetsHandled），渐变从内容真实顶缘起 32dp 淡入；底部在面板底缘上方
 *  48dp 淡出，与竖屏底缘过渡同宽。 */
internal fun Modifier.lyricPaneEdgeFade(
    contentTopInset: Dp = 16.dp,
    topFade: Dp = 32.dp,
    bottomFade: Dp = 48.dp
): Modifier = drawWithCache {
    val height = size.height.coerceAtLeast(1f)
    val contentTop = contentTopInset.toPx().coerceAtMost(height * 0.5f)
    val topEnd = (contentTop + topFade.toPx()).coerceAtMost(height)
    val bottomStart = (height - bottomFade.toPx()).coerceAtLeast(topEnd)
    val brush = Brush.verticalGradient(
        0f to Color.Transparent,
        contentTop / height to Color.Transparent,
        topEnd / height to Color.Black,
        bottomStart / height to Color.Black,
        1f to Color.Transparent
    )
    val paint = Paint()
    val bounds = Rect(0f, 0f, size.width, size.height)
    onDrawWithContent {
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, paint)
        try {
            drawContent()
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
