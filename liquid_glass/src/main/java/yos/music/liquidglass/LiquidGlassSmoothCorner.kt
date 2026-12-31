package yos.music.liquidglass

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tan

private const val SUPERELLIPSE_OCTANT_GAP: Double = 0.2928932188134524 // 1 - sqrt(0.5)
private const val FLOATS_PER_CUBIC = 8

/**
 * Builds packed cubic Bezier segments `[p0x, p0y, p1x, p1y, p2x, p2y, p3x, p3y, ...]`
 * matching Impeller / Apple `RSuperellipse` (`superellipseOctant` in [LiquidGlassGeometry])
 * in canonical octant coordinates from `(0, a)` to `(meet, meet)` where
 * `meet = a - (1 - sqrt(0.5)) * radius`.
 *
 * Agrees with `LIQUID_GLASS_CORE_SHADER`'s `cornerInset` SDF to `< 0.002 dp` across
 * half-circle pills, tabs, cards, and full-screen sheets while remaining strictly monotone-convex.
 */
internal fun buildSuperellipseOctantCubics(
    a: Double,
    radius: Double,
    segments: Int = 6
): FloatArray {
    if (a <= 1e-3 || radius <= 1e-3) {
        return FloatArray(0)
    }
    val (n, jointAt) = octantFit(a * 2.0 / radius)
    val meet = a - SUPERELLIPSE_OCTANT_GAP * radius

    if (n <= 2.001) {
        // Pure 45-degree circular arc from (0, a) to (meet, meet).
        val k = (4.0 / 3.0) * tan(-PI / 16.0)
        val p0x = 0.0
        val p0y = a
        val p3x = meet
        val p3y = meet
        val p1x = p0x - k * p0y
        val p1y = p0y + k * p0x
        val p2x = p3x + k * p3y
        val p2y = p3y - k * p3x
        return floatArrayOf(
            p0x.toFloat(), p0y.toFloat(),
            p1x.toFloat(), p1y.toFloat(),
            p2x.toFloat(), p2y.toFloat(),
            p3x.toFloat(), p3y.toFloat()
        )
    }

    val segCount = segments.coerceAtLeast(1)
    val out = FloatArray((segCount + 1) * FLOATS_PER_CUBIC)
    val jointX = jointAt * a
    val power = max(1.0, n / 3.0)

    fun evalY(x: Double): Double {
        if (x <= 0.0) return a
        val uPow = (x / a).pow(n).coerceIn(0.0, 1.0 - 1e-12)
        return (1.0 - uPow).pow(1.0 / n) * a
    }

    fun evalSlope(x: Double, y: Double): Double {
        if (x <= 0.0 || y <= 1e-9) return 0.0
        return -(x / y).pow(n - 1.0)
    }

    // Adjacent cubics share their endpoint and slope.
    var x0 = 0.0
    var y0 = a
    var m0 = 0.0
    var offset = 0
    for (i in 0 until segCount) {
        val x1 = jointX * ((i + 1).toDouble() / segCount).pow(1.0 / power)
        val y1 = evalY(x1)
        val m1 = evalSlope(x1, y1)
        val dx = x1 - x0
        val dy = (y0 - y1).coerceAtLeast(0.0)
        val h1 = if (-m0 * dx / 3.0 <= dy) dx / 3.0 else dy / max(-m0, 1e-12)
        val h2 = if (-m1 * dx / 3.0 <= dy) dx / 3.0 else dy / max(-m1, 1e-12)

        out[offset++] = x0.toFloat()
        out[offset++] = y0.toFloat()
        out[offset++] = (x0 + h1).toFloat()
        out[offset++] = (y0 + m0 * h1).toFloat()
        out[offset++] = (x1 - h2).toFloat()
        out[offset++] = (y1 - m1 * h2).toFloat()
        out[offset++] = x1.toFloat()
        out[offset++] = y1.toFloat()
        x0 = x1
        y0 = y1
        m0 = m1
    }

    // Circular join arc from (oct.jointX, oct.jointY) to (meet, meet) centered at (oct.centerX, oct.centerY).
    val oct = fittedSuperellipseOctant(a, radius, n, jointAt)
    val jx = oct.jointX.toDouble()
    val jy = oct.jointY.toDouble()
    val cx = oct.centerX.toDouble()
    val cy = oct.centerY.toDouble()
    val th0 = atan2(jy - cy, jx - cx)
    val th1 = atan2(meet - cy, meet - cx)
    val k = (4.0 / 3.0) * tan((th1 - th0) * 0.25)

    out[offset++] = jx.toFloat()
    out[offset++] = jy.toFloat()
    out[offset++] = (jx - k * (jy - cy)).toFloat()
    out[offset++] = (jy + k * (jx - cx)).toFloat()
    out[offset++] = (meet + k * (meet - cy)).toFloat()
    out[offset++] = (meet - k * (meet - cx)).toFloat()
    out[offset++] = meet.toFloat()
    out[offset] = meet.toFloat()
    return out
}

internal fun buildSuperellipseQuad(
    halfW: Double,
    halfH: Double,
    r: Double
): FloatArray? {
    if (r <= 0.001) return null
    val along = buildSuperellipseOctantCubics(halfW, r)
    val across = if (halfH == halfW) along else buildSuperellipseOctantCubics(halfH, r)
    val alongSegs = along.size / FLOATS_PER_CUBIC
    val acrossSegs = across.size / FLOATS_PER_CUBIC
    val totalSegs = alongSegs + acrossSegs
    if (totalSegs == 0) return null

    val c = (halfW - halfH).toFloat()
    val quad = FloatArray(totalSegs * FLOATS_PER_CUBIC)
    var qOff = 0

    // Forward `along`: (x, y) -> (x, y - c)
    var i = 0
    while (i < along.size) {
        quad[qOff++] = along[i]
        quad[qOff++] = along[i + 1] - c
        quad[qOff++] = along[i + 2]
        quad[qOff++] = along[i + 3] - c
        quad[qOff++] = along[i + 4]
        quad[qOff++] = along[i + 5] - c
        quad[qOff++] = along[i + 6]
        quad[qOff++] = along[i + 7] - c
        i += FLOATS_PER_CUBIC
    }

    // Reversed `across`: (p3 -> p2 -> p1 -> p0) mapped (u, v) -> (v + c, u)
    for (s in acrossSegs - 1 downTo 0) {
        val base = s * FLOATS_PER_CUBIC
        quad[qOff++] = across[base + 7] + c
        quad[qOff++] = across[base + 6]
        quad[qOff++] = across[base + 5] + c
        quad[qOff++] = across[base + 4]
        quad[qOff++] = across[base + 3] + c
        quad[qOff++] = across[base + 2]
        quad[qOff++] = across[base + 1] + c
        quad[qOff++] = across[base]
    }
    return quad
}

/**
 * Appends an exact Impeller / Apple `RSuperellipse` rounded rectangle into [this] path.
 * When `radiusPx >= min(width, height) * 0.5f`, produces a true half-circle smooth pill
 * whose short edges are pure semicircular arcs and whose long-edge shoulders blend smoothly
 * into the straight sides with zero self-intersection or shader-vs-clip drift.
 */
fun Path.addSuperellipseRoundRect(
    rect: Rect,
    radiusPx: Float
) {
    val width = rect.width
    val height = rect.height
    if (width <= 0f || height <= 0f) return

    val halfW = width * 0.5
    val halfH = height * 0.5
    val maxR = min(halfW, halfH)
    val r = radiusPx.toDouble().coerceIn(0.0, maxR)
    val quad = buildSuperellipseQuad(halfW, halfH, r)
    if (quad == null) {
        addRect(rect)
        return
    }
    val totalSegs = quad.size / FLOATS_PER_CUBIC
    val cx = rect.left + halfW.toFloat()
    val cy = rect.top + halfH.toFloat()

    moveTo(cx, rect.top)

    // Top-Right (forward): (qx, qy) -> (cx + qx, cy - qy)
    var idx = 0
    while (idx < quad.size) {
        cubicTo(
            cx + quad[idx + 2], cy - quad[idx + 3],
            cx + quad[idx + 4], cy - quad[idx + 5],
            cx + quad[idx + 6], cy - quad[idx + 7]
        )
        idx += FLOATS_PER_CUBIC
    }

    // Bottom-Right (reverse): (qx, qy) -> (cx + qx, cy + qy)
    for (s in totalSegs - 1 downTo 0) {
        val b = s * FLOATS_PER_CUBIC
        cubicTo(
            cx + quad[b + 4], cy + quad[b + 5],
            cx + quad[b + 2], cy + quad[b + 3],
            cx + quad[b], cy + quad[b + 1]
        )
    }

    // Bottom-Left (forward): (qx, qy) -> (cx - qx, cy + qy)
    idx = 0
    while (idx < quad.size) {
        cubicTo(
            cx - quad[idx + 2], cy + quad[idx + 3],
            cx - quad[idx + 4], cy + quad[idx + 5],
            cx - quad[idx + 6], cy + quad[idx + 7]
        )
        idx += FLOATS_PER_CUBIC
    }

    // Top-Left (reverse): (qx, qy) -> (cx - qx, cy - qy)
    for (s in totalSegs - 1 downTo 0) {
        val b = s * FLOATS_PER_CUBIC
        cubicTo(
            cx - quad[b + 4], cy - quad[b + 5],
            cx - quad[b + 2], cy - quad[b + 3],
            cx - quad[b], cy - quad[b + 1]
        )
    }

    close()
}

/**
 * Per-corner variant of Impeller / Apple `RSuperellipse` rounded rectangle.
 * Reuses quadrant cubic arrays when corners share the same radius.
 */
fun Path.addSuperellipseRoundRect(
    rect: Rect,
    topLeftPx: Float,
    topRightPx: Float,
    bottomRightPx: Float,
    bottomLeftPx: Float
) {
    val width = rect.width
    val height = rect.height
    if (width <= 0f || height <= 0f) return

    val halfW = width * 0.5
    val halfH = height * 0.5
    val maxR = min(halfW, halfH)
    val tl = topLeftPx.toDouble().coerceIn(0.0, maxR)
    val tr = topRightPx.toDouble().coerceIn(0.0, maxR)
    val br = bottomRightPx.toDouble().coerceIn(0.0, maxR)
    val bl = bottomLeftPx.toDouble().coerceIn(0.0, maxR)

    if (tl <= 0.001 && tr <= 0.001 && br <= 0.001 && bl <= 0.001) {
        addRect(rect)
        return
    }
    if (tl == tr && tr == br && br == bl) {
        addSuperellipseRoundRect(rect, tl.toFloat())
        return
    }

    val trQuad = buildSuperellipseQuad(halfW, halfH, tr)
    val brQuad = if (br == tr) trQuad else buildSuperellipseQuad(halfW, halfH, br)
    val blQuad = when (bl) {
        br -> brQuad
        tr -> trQuad
        else -> buildSuperellipseQuad(halfW, halfH, bl)
    }
    val tlQuad = when (tl) {
        tr -> trQuad
        bl -> blQuad
        br -> brQuad
        else -> buildSuperellipseQuad(halfW, halfH, tl)
    }

    val cx = rect.left + halfW.toFloat()
    val cy = rect.top + halfH.toFloat()

    moveTo(cx, rect.top)

    // Top-Right (forward): (qx, qy) -> (cx + qx, cy - qy)
    if (trQuad != null) {
        var idx = 0
        while (idx < trQuad.size) {
            cubicTo(
                cx + trQuad[idx + 2], cy - trQuad[idx + 3],
                cx + trQuad[idx + 4], cy - trQuad[idx + 5],
                cx + trQuad[idx + 6], cy - trQuad[idx + 7]
            )
            idx += FLOATS_PER_CUBIC
        }
    } else {
        lineTo(rect.right, rect.top)
        lineTo(rect.right, cy)
    }

    // Bottom-Right (reverse): (qx, qy) -> (cx + qx, cy + qy)
    if (brQuad != null) {
        val segs = brQuad.size / FLOATS_PER_CUBIC
        for (s in segs - 1 downTo 0) {
            val b = s * FLOATS_PER_CUBIC
            cubicTo(
                cx + brQuad[b + 4], cy + brQuad[b + 5],
                cx + brQuad[b + 2], cy + brQuad[b + 3],
                cx + brQuad[b], cy + brQuad[b + 1]
            )
        }
    } else {
        lineTo(rect.right, rect.bottom)
        lineTo(cx, rect.bottom)
    }

    // Bottom-Left (forward): (qx, qy) -> (cx - qx, cy + qy)
    if (blQuad != null) {
        var idx = 0
        while (idx < blQuad.size) {
            cubicTo(
                cx - blQuad[idx + 2], cy + blQuad[idx + 3],
                cx - blQuad[idx + 4], cy + blQuad[idx + 5],
                cx - blQuad[idx + 6], cy + blQuad[idx + 7]
            )
            idx += FLOATS_PER_CUBIC
        }
    } else {
        lineTo(rect.left, rect.bottom)
        lineTo(rect.left, cy)
    }

    // Top-Left (reverse): (qx, qy) -> (cx - qx, cy - qy)
    if (tlQuad != null) {
        val segs = tlQuad.size / FLOATS_PER_CUBIC
        for (s in segs - 1 downTo 0) {
            val b = s * FLOATS_PER_CUBIC
            cubicTo(
                cx - tlQuad[b + 4], cy - tlQuad[b + 5],
                cx - tlQuad[b + 2], cy - tlQuad[b + 3],
                cx - tlQuad[b], cy - tlQuad[b + 1]
            )
        }
    } else {
        lineTo(rect.left, rect.top)
        lineTo(cx, rect.top)
    }

    close()
}

internal fun computeDynamicLensCornerRadiusPx(
    lensWidthPx: Float,
    lensHeightPx: Float,
    baseInnerHeightPx: Float,
    baseInnerRadiusPx: Float
): Float {
    val maxR = min(lensWidthPx, lensHeightPx) * 0.5f
    if (maxR <= 0f) return 0f
    if (baseInnerRadiusPx < 0f) return maxR
    val growthDelta = ((lensHeightPx - baseInnerHeightPx) * 0.5f).coerceAtLeast(0f)
    return (baseInnerRadiusPx + growthDelta).coerceIn(0f, maxR)
}

/**
 * Exact Impeller / Apple `RSuperellipse` shape extending [CornerBasedShape] so
 * `LiquidGlassModifier.resolveCornerRadiiDp` extracts the exact corner radius in dp
 * for AGSL shaders. Supports optional [mSize]/[mOffset] overrides for draw-phase
 * morphing animations (such as `MiniPlayerOverlay`).
 */
@Stable
class SmoothRoundedCornerShape(
    corner: CornerSize,
    private val mSize: Size? = null,
    private val mOffset: Offset = Offset.Zero
) : CornerBasedShape(
    topStart = corner,
    topEnd = corner,
    bottomEnd = corner,
    bottomStart = corner
) {
    constructor(
        cornerRadius: Dp,
        mSize: Size? = null,
        mOffset: Offset = Offset.Zero
    ) : this(CornerSize(cornerRadius), mSize, mOffset)

    constructor(
        percent: Int,
        mSize: Size? = null,
        mOffset: Offset = Offset.Zero
    ) : this(CornerSize(percent), mSize, mOffset)

    private var cachedSize: Size = Size.Unspecified
    private var cachedRadiusPx: Float = Float.NaN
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
        val w = (mSize?.width ?: size.width).coerceAtLeast(0f)
        val h = (mSize?.height ?: size.height).coerceAtLeast(0f)
        val targetRect = Rect(mOffset.x, mOffset.y, mOffset.x + w, mOffset.y + h)
        if (topStart <= 0.001f || w <= 0f || h <= 0f) {
            return Outline.Rectangle(targetRect)
        }
        val radiusPx = topStart
        val existing = cachedOutline
        if (existing != null &&
            cachedSize == size &&
            cachedRadiusPx == radiusPx &&
            cachedLayoutDirection == layoutDirection
        ) {
            return existing
        }
        val path = Path().apply {
            addSuperellipseRoundRect(
                rect = targetRect,
                radiusPx = radiusPx
            )
        }
        val built = Outline.Generic(path)
        cachedSize = size
        cachedRadiusPx = radiusPx
        cachedLayoutDirection = layoutDirection
        cachedOutline = built
        return built
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize
    ): CornerBasedShape = SmoothRoundedCornerShape(
        corner = topStart,
        mSize = mSize,
        mOffset = mOffset
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmoothRoundedCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart &&
            mSize == other.mSize &&
            mOffset == other.mOffset
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        result = 31 * result + (mSize?.hashCode() ?: 0)
        result = 31 * result + mOffset.hashCode()
        return result
    }
}

val SmoothPillShape: SmoothRoundedCornerShape = SmoothRoundedCornerShape(percent = 50)
