package yos.music.player.ui.widgets.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Shared left-edge horizontal fade geometry for content sliding inside
 * [yos.music.player.ui.widgets.LandscapePlayerLayout]'s pager.
 */
internal class HorizontalEdgeFade(
    val leftEdgeInRootPx: () -> Float,
    val fadeWidthPx: () -> Float,
    val offsetFraction: () -> Float
) {
    fun strength(): Float = (abs(offsetFraction()) / 0.04f).coerceIn(0f, 1f)
}

internal val LocalHorizontalEdgeFade = staticCompositionLocalOf<HorizontalEdgeFade?> { null }

/**
 * 在 Compose 上实现 Add 的效果。
 *
 * 注意：如果要使用 .alpha() 设置透明度，则必须在该 Modifier 之后，或者使用 .graphicLayer { this.alpha = 0.5f } 类此。
 *
 * —— By Yos-X
 */
@Composable
fun Modifier.overlayEffect(outset: Dp = 0.dp): Modifier {
    val fade = LocalHorizontalEdgeFade.current
    if (fade == null) {
        return this.drawWithCache {
            val overlayPaint = Paint().apply {
                blendMode = BlendMode.Plus
            }
            val padding = outset.toPx().coerceAtLeast(0f)
            val rect = Rect(-padding, -padding, size.width + padding, size.height + padding)

            onDrawWithContent {
                val canvas = this.drawContext.canvas
                canvas.saveLayer(rect, overlayPaint)
                try {
                    drawContent()
                } finally {
                    canvas.restore()
                }
            }
        }
    }

    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this
        .onGloballyPositioned { coords[0] = it }
        .drawWithCache {
            val overlayPaint = Paint().apply {
                blendMode = BlendMode.Plus
            }
            val padding = outset.toPx().coerceAtLeast(0f)
            val rect = Rect(-padding, -padding, size.width + padding, size.height + padding)
            val drawSize = Size(size.width + padding * 2f, size.height + padding * 2f)
            val drawTopLeft = Offset(-padding, -padding)

            onDrawWithContent {
                val canvas = this.drawContext.canvas
                canvas.saveLayer(rect, overlayPaint)
                try {
                    drawContent()
                    // Apply the pager's left-edge fade inside the Plus layer itself so
                    // additive blending remains seamless (D + m(x) * S) with no seam at x = fadeWidth.
                    val s = fade.strength()
                    val layout = coords[0]?.takeIf { it.isAttached }
                    val fadeWidthPx = fade.fadeWidthPx()
                    if (s > 0f && layout != null && fadeWidthPx > 0f) {
                        val fadeLeftLocal = fade.leftEdgeInRootPx() - layout.positionInRoot().x
                        val fadeRightLocal = fadeLeftLocal + fadeWidthPx
                        if (fadeRightLocal > -padding) {
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    0f to Color.Black.copy(alpha = 1f - s),
                                    1f to Color.Black,
                                    startX = fadeLeftLocal,
                                    endX = fadeRightLocal
                                ),
                                topLeft = drawTopLeft,
                                size = drawSize,
                                blendMode = BlendMode.DstIn
                            )
                        }
                    }
                } finally {
                    canvas.restore()
                }
            }
        }
}

/**
 * Applies the active [LocalHorizontalEdgeFade] to non-additive content during swiping.
 */
@Composable
internal fun Modifier.horizontalEdgeFade(): Modifier {
    val fade = LocalHorizontalEdgeFade.current ?: return this
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this
        .onGloballyPositioned { coords[0] = it }
        .drawWithCache {
            val layerPaint = Paint()
            val bounds = Rect(0f, 0f, size.width, size.height)

            onDrawWithContent {
                val s = fade.strength()
                val layout = coords[0]?.takeIf { it.isAttached }
                val fadeWidthPx = fade.fadeWidthPx()
                if (s <= 0f || layout == null || fadeWidthPx <= 0f) {
                    drawContent()
                    return@onDrawWithContent
                }
                val fadeLeftLocal = fade.leftEdgeInRootPx() - layout.positionInRoot().x
                val fadeRightLocal = fadeLeftLocal + fadeWidthPx
                if (fadeRightLocal <= 0f) {
                    drawContent()
                    return@onDrawWithContent
                }
                val canvas = drawContext.canvas
                canvas.saveLayer(bounds, layerPaint)
                try {
                    drawContent()
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = 1f - s),
                            1f to Color.Black,
                            startX = fadeLeftLocal,
                            endX = fadeRightLocal
                        ),
                        topLeft = Offset.Zero,
                        size = size,
                        blendMode = BlendMode.DstIn
                    )
                } finally {
                    canvas.restore()
                }
            }
        }
}
