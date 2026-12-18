package yos.music.player.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

// Yos-X tips: By Kyant

fun YosRoundedCornerShape(
    percent: Int,
    n: Float = 0.5f,
    mSize: Size? = null
) = YosRoundedCornerShape(PercentCornerSize(percent), n, mSize)

fun YosRoundedCornerShape(
    roundSize: Dp,
    n: Float = 0.5f,
    mSize: Size? = null,
    mOffset: Offset = Offset.Zero
) = YosRoundedCornerShape(
    topStart = CornerSize(roundSize),
    topEnd = CornerSize(roundSize),
    bottomEnd = CornerSize(roundSize),
    bottomStart = CornerSize(roundSize),
    n = n,
    mSize = mSize,
    mOffset = mOffset
)

fun YosRoundedCornerShape(
    corner: CornerSize,
    n: Float = 0.5f,
    mSize: Size? = null
) = YosRoundedCornerShape(corner, corner, corner, corner, n, mSize)

fun YosRoundedCornerShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
    n: Float = 0.5f,
    mSize: Size? = null
) = YosRoundedCornerShape(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
    n = n,
    mSize = mSize
)

@Stable
class YosRoundedCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    private val n: Float = 0.5f,
    private val mSize: Size? = null,
    private val mOffset: Offset = Offset.Zero
) : CornerBasedShape(
    topStart = topStart,
    topEnd = topEnd,
    bottomStart = bottomStart,
    bottomEnd = bottomEnd
) {
    private var cachedSize: Size = Size.Unspecified
    private var cachedTopStart: Float = Float.NaN
    private var cachedTopEnd: Float = Float.NaN
    private var cachedBottomEnd: Float = Float.NaN
    private var cachedBottomStart: Float = Float.NaN
    private var cachedLayoutDirection: LayoutDirection? = null
    private var cachedOutline: Outline? = null

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection
    ): Outline {
        if (topStart + topEnd + bottomEnd + bottomStart == 0f) {
            return Outline.Rectangle(size.toRect().translate(mOffset))
        }
        val existing = cachedOutline
        if (existing != null &&
            cachedSize == size &&
            cachedTopStart == topStart &&
            cachedTopEnd == topEnd &&
            cachedBottomEnd == bottomEnd &&
            cachedBottomStart == bottomStart &&
            cachedLayoutDirection == layoutDirection
        ) {
            return existing
        }
        val built = Outline.Generic(
            Path().apply {
                val width = mSize?.width ?: size.width
                val height = mSize?.height ?: size.height
                val maxExtent = minOf(width, height) * 0.5f
                val (aa1, bb1, cc1, dd1, ee1, ff1, gg1) = calcCoordinates(topStart, maxExtent)
                val (aa2, bb2, cc2, dd2, ee2, ff2, gg2) = calcCoordinates(bottomStart, maxExtent)
                val (aa3, bb3, cc3, dd3, ee3, ff3, gg3) = calcCoordinates(bottomEnd, maxExtent)
                val (aa4, bb4, cc4, dd4, ee4, ff4, gg4) = calcCoordinates(topEnd, maxExtent)

                moveTo(aa1, 0f)
                if (topStart != 0f) {
                    cubicTo(bb1, 0f, cc1, 0f, dd1, ee1)
                    if (n != 1f) {
                        cubicTo(gg1, ff1, ff1, gg1, ee1, dd1)
                    }
                    cubicTo(0f, cc1, 0f, bb1, 0f, aa1)
                }
                lineTo(0f, height - aa2)
                if (bottomStart != 0f) {
                    cubicTo(0f, height - bb2, 0f, height - cc2, ee2, height - dd2)
                    if (n != 1f) {
                        cubicTo(ff2, height - gg2, gg2, height - ff2, dd2, height - ee2)
                    }
                    cubicTo(cc2, height, bb2, height, aa2, height)
                }
                lineTo(width - aa3, height)
                if (bottomEnd != 0f) {
                    cubicTo(width - bb3, height, width - cc3, height, width - dd3, height - ee3)
                    if (n != 1f) {
                        cubicTo(
                            width - gg3,
                            height - ff3,
                            width - ff3,
                            height - gg3,
                            width - ee3,
                            height - dd3
                        )
                    }
                    cubicTo(width, height - cc3, width, height - bb3, width, height - aa3)
                }
                lineTo(width, aa4)
                if (topEnd != 0f) {
                    cubicTo(width, bb4, width, cc4, width - ee4, dd4)
                    if (n != 1f) {
                        cubicTo(width - ff4, gg4, width - gg4, ff4, width - dd4, ee4) // circle part
                    }
                    cubicTo(width - cc4, 0f, width - bb4, 0f, width - aa4, 0f)
                }
                lineTo(aa1, 0f)
                close()
                translate(mOffset)
            }
        )
        cachedSize = size
        cachedTopStart = topStart
        cachedTopEnd = topEnd
        cachedBottomEnd = bottomEnd
        cachedBottomStart = bottomStart
        cachedLayoutDirection = layoutDirection
        cachedOutline = built
        return built
    }

    private fun calcCoordinates(rad: Float, maxExtent: Float): FloatArray {
        if (rad <= 0f || maxExtent <= 0f) {
            return floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
        val clampedRad = rad.coerceAtMost(maxExtent)
        val effN = resolveClampedSmoothness(clampedRad, n, maxExtent)
        return computeSmoothCornerCoords(clampedRad, effN)
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize
    ) = YosRoundedCornerShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomStart = bottomStart,
        bottomEnd = bottomEnd
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is YosRoundedCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart &&
            n == other.n &&
            mSize == other.mSize &&
            mOffset == other.mOffset
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        result = 31 * result + n.hashCode()
        result = 31 * result + (mSize?.hashCode() ?: 0)
        result = 31 * result + mOffset.hashCode()
        return result
    }
}

operator fun FloatArray.component6(): Float = this[5]
operator fun FloatArray.component7(): Float = this[6]

internal fun smoothCornerExtent(rad: Float, smoothness: Float): Float {
    val s = smoothness.coerceIn(0f, 1f)
    val x = s * rad * 2f / 3f
    val sq = sqrt(1f + s * s)
    val p1 = sq * x
    val p2 = s * x / sq
    val p4 = p2 + rad / sq
    val p5 = p4 * (1f - s)
    return p5 + p1 * 4f
}

/**
 * 约束平滑系数使角切线延伸 `p7 <= maxExtent`（参照 Figma/iOS 连续曲率收缩），
 * 避免高圆角按钮或小尺寸图标出现路径自交折角。
 */
internal fun resolveClampedSmoothness(rad: Float, desiredN: Float, maxExtent: Float): Float {
    val target = desiredN.coerceIn(0f, 1f)
    if (rad <= 0f || maxExtent <= 0f || target <= 0f) return 0f
    if (smoothCornerExtent(rad, target) <= maxExtent) return target
    if (rad >= maxExtent) return 0f
    var lo = 0f
    var hi = target
    repeat(8) {
        val mid = (lo + hi) * 0.5f
        if (smoothCornerExtent(rad, mid) <= maxExtent) lo = mid else hi = mid
    }
    return lo
}

internal fun computeSmoothCornerCoords(rad: Float, smoothness: Float): FloatArray {
    val s = smoothness.coerceIn(0f, 1f)
    val x = s * rad * 2f / 3f
    val sq = sqrt(1f + s * s)
    val p1 = sq * x
    val p2 = s * x / sq
    val p3 = p2 * s
    val p4 = p2 + rad / sq
    val p5 = p4 * (1f - s)
    val p7 = p5 + p1 * 4f
    val p8 = p5 + p1 * 2f
    val p9 = p5 + p1
    val p10 = p5 + p3
    val dx = rad / sq * (1f - s)
    val d = sqrt((rad * rad - dx * dx / 2f).coerceAtLeast(0f))
    val handle = if (dx > 1e-6f) (rad - d) / dx * sqrt(2f) * 4f / 3f else 0f
    val p11 = rad / sq * s
    val p12 = rad / sq
    val p13 = p2 + p11 * handle
    val p14 = p10 - p12 * handle
    return floatArrayOf(p7, p8, p9, p10, p2, p13, p14)
}

private data class PercentCornerSize(private val percent: Int) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float {
        return percent / 100f * minOf(shapeSize.width, shapeSize.height) / 2f
    }
}
