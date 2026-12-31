package yos.music.player.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import yos.music.liquidglass.addSuperellipseRoundRect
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

private val StandardRoundedShapeCache = HashMap<Float, YosRoundedCornerShape>()

internal fun cachedRoundedCornerShape(roundSize: Dp): YosRoundedCornerShape =
    StandardRoundedShapeCache.getOrPut(roundSize.value) { YosRoundedCornerShape(roundSize) }

private class CachedOutlineSlot(
    var size: Size = Size.Unspecified,
    var topStart: Float = Float.NaN,
    var topEnd: Float = Float.NaN,
    var bottomEnd: Float = Float.NaN,
    var bottomStart: Float = Float.NaN,
    var layoutDirection: LayoutDirection? = null,
    var outline: Outline? = null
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
    private val outlineSlots = Array(8) { CachedOutlineSlot() }
    private var nextSlot = 0

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection
    ): Outline {
        val width = (mSize?.width ?: size.width).coerceAtLeast(0f)
        val height = (mSize?.height ?: size.height).coerceAtLeast(0f)
        val targetRect = Rect(mOffset.x, mOffset.y, mOffset.x + width, mOffset.y + height)
        if (topStart + topEnd + bottomEnd + bottomStart <= 0.001f || width <= 0f || height <= 0f) {
            return Outline.Rectangle(targetRect)
        }
        for (i in outlineSlots.indices) {
            val slot = outlineSlots[i]
            val existing = slot.outline
            if (existing != null &&
                slot.size == size &&
                slot.topStart == topStart &&
                slot.topEnd == topEnd &&
                slot.bottomEnd == bottomEnd &&
                slot.bottomStart == bottomStart &&
                slot.layoutDirection == layoutDirection
            ) {
                return existing
            }
        }
        val tl = if (layoutDirection == LayoutDirection.Ltr) topStart else topEnd
        val tr = if (layoutDirection == LayoutDirection.Ltr) topEnd else topStart
        val br = if (layoutDirection == LayoutDirection.Ltr) bottomEnd else bottomStart
        val bl = if (layoutDirection == LayoutDirection.Ltr) bottomStart else bottomEnd
        val built = Outline.Generic(
            Path().apply {
                addSuperellipseRoundRect(
                    rect = targetRect,
                    topLeftPx = tl,
                    topRightPx = tr,
                    bottomRightPx = br,
                    bottomLeftPx = bl
                )
            }
        )
        val slot = outlineSlots[nextSlot]
        nextSlot = (nextSlot + 1) and 7
        slot.size = size
        slot.topStart = topStart
        slot.topEnd = topEnd
        slot.bottomEnd = bottomEnd
        slot.bottomStart = bottomStart
        slot.layoutDirection = layoutDirection
        slot.outline = built
        return built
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
