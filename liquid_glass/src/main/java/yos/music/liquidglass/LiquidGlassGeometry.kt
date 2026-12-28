package yos.music.liquidglass

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorMatrix
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

internal const val HAIRLINE_WIDTH_DP = 0.67f
internal const val RIM_REACH_DP = 10f
internal const val CORNER_GAP = 0.03f
internal const val SHINE_SLOTS = 12
internal const val GOO_MAX_PILLS = 6

private const val SQRT_2 = 1.4142135623730951
private const val SQRT_1_2 = 0.7071067811865476
private const val OCTANT_GAP = 1.0 - SQRT_1_2

internal data class CornerRadiiDp(
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float
) {
    val maxRadius: Float
        get() = max(max(topLeft, topRight), max(bottomRight, bottomLeft))

    fun clampedTo(widthDp: Float, heightDp: Float): CornerRadiiDp {
        val limit = min(widthDp, heightDp) * 0.5f
        return CornerRadiiDp(
            topLeft = topLeft.coerceIn(0f, limit),
            topRight = topRight.coerceIn(0f, limit),
            bottomRight = bottomRight.coerceIn(0f, limit),
            bottomLeft = bottomLeft.coerceIn(0f, limit)
        )
    }
}

internal data class SuperellipseOctant(
    val n: Float,
    val jointX: Float,
    val jointY: Float,
    val centerX: Float,
    val centerY: Float,
    val radius: Float
) {
    companion object {
        val None = SuperellipseOctant(0f, 0f, 0f, 0f, 0f, 0f)
    }
}

private data class OctantFitPoint(val ratio: Double, val n: Double, val k: Double)

private val OctantFits = arrayOf(
    OctantFitPoint(2.0, 2.00000000, 1.13276676),
    OctantFitPoint(2.1, 2.18349805, 1.20311921),
    OctantFitPoint(2.2, 2.33888662, 1.28698796),
    OctantFitPoint(2.3, 2.48660575, 1.36351941),
    OctantFitPoint(2.4, 2.62226596, 1.44717976),
    OctantFitPoint(2.5, 2.75148990, 1.53385819),
    OctantFitPoint(3.0, 3.36298265, 1.98288283),
    OctantFitPoint(3.5, 4.08649929, 2.23811846),
    OctantFitPoint(4.0, 4.85481134, 2.47563463),
    OctantFitPoint(4.5, 5.62945551, 2.72948597),
    OctantFitPoint(5.0, 6.43023796, 2.98020421)
)

internal fun octantFit(ratio: Double): Pair<Double, Double> {
    val last = OctantFits.last()
    val past = ratio - last.ratio
    if (past > 0.0) {
        val n = last.n + 1.559599389 * past
        val jointAt = 1.0 - 1.0 / (last.k + 0.522807185 * past)
        return n to jointAt
    }
    var index = 0
    while (index < OctantFits.size - 2 && ratio > OctantFits[index + 1].ratio) {
        index++
    }
    val p0 = OctantFits[index]
    val p1 = OctantFits[index + 1]
    val t = max(0.0, (ratio - p0.ratio) / (p1.ratio - p0.ratio))
    val n = p0.n + (p1.n - p0.n) * t
    val k = p0.k + (p1.k - p0.k) * t
    return n to (1.0 - 1.0 / k)
}

/**
 * Exact port of Impeller / prism_ui ComputeOctant superellipse corner solver.
 */
internal fun superellipseOctant(a: Double, radius: Double): SuperellipseOctant {
    if (radius <= 1e-3 || a <= 1e-3) {
        return SuperellipseOctant.None
    }
    val (n, jointAt) = octantFit(a * 2.0 / radius)
    return fittedSuperellipseOctant(a, radius, n, jointAt)
}

internal fun fittedSuperellipseOctant(
    a: Double,
    radius: Double,
    n: Double,
    jointAt: Double
): SuperellipseOctant {
    val jointX = jointAt * a
    val jointY = (1.0 - jointAt.pow(n)).coerceAtLeast(1e-9).pow(1.0 / n) * a
    val tangent = (jointX / max(jointY, 1e-9)).pow(n - 1.0)
    val diagonal = (jointX - tangent * jointY) / (1.0 - tangent)
    val meet = a - OCTANT_GAP * radius
    val arc = (meet - diagonal) * SQRT_2
    val chordX = meet - jointX
    val chordY = meet - jointY
    val chordDistSq = chordX * chordX + chordY * chordY
    val chordDist = sqrt(max(chordDistSq, 1e-12))
    val reach = sqrt(max(0.0, arc * arc - chordDistSq * 0.25))
    val centerX = (jointX + meet) * 0.5 + (chordY / chordDist) * reach
    val centerY = (jointY + meet) * 0.5 - (chordX / chordDist) * reach
    return SuperellipseOctant(
        n = n.toFloat(),
        jointX = jointX.toFloat(),
        jointY = jointY.toFloat(),
        centerX = centerX.toFloat(),
        centerY = centerY.toFloat(),
        radius = arc.toFloat()
    )
}

/**
 * Returns 48 floats (12 vec4s) for uCurves[12] in LIQUID_GLASS_CORE_SHADER.
 */
internal fun liquidGlassCornerCurves(
    widthDp: Float,
    heightDp: Float,
    corners: CornerRadiiDp
): FloatArray {
    val result = FloatArray(48)
    val halfW = widthDp * 0.5
    val halfH = heightDp * 0.5
    for (i in 0 until 4) {
        val radius = when (i) {
            0 -> corners.topLeft
            1 -> corners.topRight
            2 -> corners.bottomRight
            else -> corners.bottomLeft
        }
        val base = i * 12
        // Pills and the expanding player share one radius across all four corners.
        if (i > 0 && radius == corners.topLeft) {
            result.copyInto(result, destinationOffset = base, endIndex = 12)
            continue
        }
        val r = radius.toDouble()
        val along = superellipseOctant(halfW, r)
        val across = if (halfH == halfW) along else superellipseOctant(halfH, r)
        result[base] = along.n
        result[base + 1] = along.jointX
        result[base + 2] = along.jointY
        result[base + 3] = along.radius
        result[base + 4] = across.n
        result[base + 5] = across.jointX
        result[base + 6] = across.jointY
        result[base + 7] = across.radius
        result[base + 8] = along.centerX
        result[base + 9] = along.centerY
        result[base + 10] = across.centerX
        result[base + 11] = across.centerY
    }
    return result
}

private data class ShineStop(val along: Double, val down: Double, val lit: Float)
internal data class ShineBand(val depth: Float, val width: Float, val lit: Float)

private val ShineAround = arrayOf(
    ShineStop(1.53, 0.0, 0.68f),
    ShineStop(1.0, 0.0, 0.48f),
    ShineStop(0.3, 0.3, 0.38f),
    ShineStop(0.0, 1.0, 0.17f),
    ShineStop(0.0, 1.5, 0.07f),
    ShineStop(0.0, 2.0, 0.03f)
)

internal val ShineBands = arrayOf(
    ShineBand(0f, 1f / 3f, 1.0f),
    ShineBand(1f / 3f, 1f / 3f, 0.7f),
    ShineBand(2f / 3f, 1f / 3f, 0.47f),
    ShineBand(1f, 2f / 3f, 0.18f),
    ShineBand(5f / 3f, 2f / 3f, 0.12f),
    ShineBand(7f / 3f, 2f / 3f, 0.085f),
    ShineBand(3f, 2f / 3f, 0.065f),
    ShineBand(11f / 3f, 2f / 3f, 0.045f),
    ShineBand(13f / 3f, 2f / 3f, 0.035f)
)

internal data class RimUniforms(
    val turns: FloatArray,   // 8 floats -> uShineTurns[2]
    val lit: FloatArray,     // 8 floats -> uShineLit[2]
    val ends: FloatArray,    // 12 floats -> uShineEnds[3]
    val shares: FloatArray   // 12 floats -> uShineShares[3]
) {
    companion object {
        val Empty = RimUniforms(
            turns = FloatArray(8),
            lit = FloatArray(8),
            ends = FloatArray(SHINE_SLOTS),
            shares = FloatArray(SHINE_SLOTS)
        )
    }
}

internal fun computeRimUniforms(
    rim: LiquidGlassRim?,
    widthDp: Float,
    heightDp: Float,
    radiusDp: Float
): RimUniforms {
    if (rim == null || rim.shine <= 0f || widthDp <= 0f || heightDp <= 0f) {
        return RimUniforms.Empty
    }
    val round = radiusDp.coerceIn(0f, min(widthDp, heightDp) * 0.5f).toDouble()
    val halfW = widthDp * 0.5
    val halfH = heightDp * 0.5

    val turns = FloatArray(8)
    val lit = FloatArray(8)
    turns[0] = 0f
    lit[0] = rim.shine
    var prevTurn = 0.0
    for (i in ShineAround.indices) {
        val stop = ShineAround[i]
        val raw = atan2(
            halfW - min(stop.along * round, halfW),
            halfH - min(stop.down * round, halfH)
        )
        val clamped = max(prevTurn, raw)
        prevTurn = clamped
        turns[i + 1] = clamped.toFloat()
        lit[i + 1] = rim.shine * stop.lit
    }
    turns[7] = (PI * 0.5).toFloat()
    lit[7] = 0f

    val ends = FloatArray(SHINE_SLOTS)
    val shares = FloatArray(SHINE_SLOTS)
    val lastEnd = ShineBands.last().depth + ShineBands.last().width
    for (i in 0 until SHINE_SLOTS) {
        if (i < ShineBands.size) {
            ends[i] = ShineBands[i].depth + ShineBands[i].width
            shares[i] = ShineBands[i].lit
        } else {
            ends[i] = lastEnd
            shares[i] = 0f
        }
    }
    return RimUniforms(turns = turns, lit = lit, ends = ends, shares = shares)
}

/**
 * Interior rectangle (in dp) where bevel, rim highlight, dispersion, and
 * hairline cannot reach, allowing the fragment shader to take the fast path.
 */
internal fun liquidGlassInner(
    widthDp: Float,
    heightDp: Float,
    maxCornerRadiusDp: Float,
    style: LiquidGlassStyle,
    hasRimShine: Boolean
): Rect {
    if (style.refraction < 0f || style.endShade != 0f || widthDp <= 0f || heightDp <= 0f) {
        return Rect.Zero
    }
    val halfMinor = min(widthDp, heightDp) * 0.5f
    var rimReach = max(RIM_REACH_DP, HAIRLINE_WIDTH_DP + style.rimWidth)
    if (hasRimShine) {
        rimReach = max(rimReach, ShineBands.last().depth + ShineBands.last().width)
    }
    val shaderBevel = min(style.bevel, halfMinor * 0.5f)
    val depth = max(shaderBevel, rimReach + CORNER_GAP * halfMinor) + 0.01f
    val withinCornerArc = max(maxCornerRadiusDp - depth, 0f) * (1f - SQRT_1_2.toFloat())
    val inset = depth + withinCornerArc
    val left = inset
    val top = inset
    val right = widthDp - inset
    val bottom = heightDp - inset
    return if (right > left && bottom > top) Rect(left, top, right, bottom) else Rect.Zero
}

/**
 * Chooses a power-of-two blur downscale divisor (`1`, `2`, `4`, or `8`) for
 * [DownscaledBlurSlot]'s iterative 2x box-filter mip pyramid.
 *
 * - Small blurs (`blurPx < 14px`, e.g. `LiquidGlassStyle.regular` / `tinted`
 *   `2.5dp` buttons on 2x–4x displays) stay at `1` so Skia's native
 *   `RenderEffect.createBlurEffect` runs directly on the pane layer with zero
 *   extra FBOs and zero downscale aliasing.
 * - Larger blurs (`>= 14px`, e.g. `mediaControl`, `menu`, `alert`, `pill` haze)
 *   step down strictly by powers of two (`2`, `4`, `8`) so each mip stage runs
 *   an exact `0.5x` 2x2 box average (zero skipped source pixels and zero
 *   periodic scroll flicker).
 */
internal fun computeBlurDownscaleDivisor(
    blurPx: Float,
    maxDivisor: Int = 8
): Int {
    val cap = maxDivisor.coerceAtLeast(1)
    if (blurPx < 14f || cap < 2) return 1
    var div = 1
    while (div * 2 <= cap && blurPx / (div * 2) >= 7f) {
        div *= 2
    }
    return div
}

/**
 * Computes how many dp outside the pane bounds need real backdrop pixels
 * for outward lens refraction, dispersion, and blur.
 */
internal fun computeBackdropBleedDp(
    style: LiquidGlassStyle,
    quality: LiquidGlassQuality
): Float {
    val effective = if (quality == LiquidGlassQuality.STANDARD) style.standardTier() else style
    val outwardRefraction = max(0f, -effective.refraction)
    val maxBlur = max(effective.blur, if (effective.haze > 0f) effective.hazeBlur else 0f)
    val blurPad = min(maxBlur * 1.5f, 24f)
    return (outwardRefraction + effective.dispersion + blurPad + 2f).coerceIn(0f, 36f)
}

/**
 * The blur pyramid keeps its full apron. Once it has been filtered, an inward
 * lens with no extra frost or dispersion only samples inside the pane, plus
 * the shader's 1dp antialiasing fringe and a bilinear guard texel. Crop an
 * integer number of pixels on each side so the sampling grid stays aligned.
 */
internal fun postBlurCropPx(
    style: LiquidGlassStyle,
    bleedPx: Float,
    density: Float,
    backdropAlreadyBlurred: Boolean
): Int {
    if (!backdropAlreadyBlurred || style.refraction < 0f || style.rimBlur != 0f ||
        style.dispersion != 0f) return 0
    val guard = ceil(density + 1f).toInt()
    return (bleedPx.toInt() - guard).coerceAtLeast(0)
}

/**
 * Color matrix matching prism_ui's _optics(saturation, brightness) for Tier-2 fallback.
 */
internal fun opticsColorMatrix(saturation: Float, brightness: Float): ColorMatrix {
    val r = 0.2126f * brightness
    val g = 0.7152f * brightness
    val b = 0.0722f * brightness
    val rest = 1f - saturation
    val kept = saturation * brightness
    return ColorMatrix(
        floatArrayOf(
            r * rest + kept, g * rest, b * rest, 0f, 0f,
            r * rest, g * rest + kept, b * rest, 0f, 0f,
            r * rest, g * rest, b * rest + kept, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
}

/** Smooth minimum for Goo multi-pill liquid blending. */
internal fun smoothMin(a: Float, b: Float, blend: Float): Float {
    if (blend <= 1e-4f) return min(a, b)
    val h = (0.5f + 0.5f * (b - a) / blend).coerceIn(0f, 1f)
    return b * (1f - h) + a * h - blend * h * (1f - h)
}

internal fun roundedBoxDistance(px: Float, py: Float, halfW: Float, halfH: Float, radius: Float): Float {
    val r = min(radius, min(halfW, halfH))
    val qx = abs(px) - halfW + r
    val qy = abs(py) - halfH + r
    val outX = max(qx, 0f)
    val outY = max(qy, 0f)
    return sqrt(outX * outX + outY * outY) + min(max(qx, qy), 0f) - r
}

/** Rubber-band curve matching prism_ui NavigationDock overdrag physics. */
internal fun rubberBand(overshoot: Float, limit: Float): Float {
    if (limit <= 0f) return 0f
    val pull = 1f - 1f / (abs(overshoot) * 0.55f / limit + 1f)
    val sign = if (overshoot < 0f) -1f else 1f
    return limit * pull * sign
}
