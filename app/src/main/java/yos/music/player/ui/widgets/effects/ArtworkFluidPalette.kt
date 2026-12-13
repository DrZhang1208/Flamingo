package yos.music.player.ui.widgets.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

internal data class FluidRgb(val r: Float, val g: Float, val b: Float) {
    fun lerp(other: FluidRgb, t: Float): FluidRgb {
        val k = t.coerceIn(0f, 1f)
        return FluidRgb(
            r = r + (other.r - r) * k,
            g = g + (other.g - g) * k,
            b = b + (other.b - b) * k
        )
    }

    fun luma(): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    fun saturation(): Float {
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        return if (maxC <= 0.0001f) 0f else (maxC - minC) / maxC
    }

    fun chroma(): Float = maxOf(r, g, b) - minOf(r, g, b)

    fun distanceSq(other: FluidRgb): Float {
        // 感知加权欧氏距离（红/绿权重更高，更贴近人眼色差）
        val dr = r - other.r
        val dg = g - other.g
        val db = b - other.b
        return 0.30f * dr * dr + 0.59f * dg * dg + 0.11f * db * db
    }
}

/**
 * Apple Music 风格单 Pass 流体网格背景所需的 5 色调色板：
 * - [base]：深色底色锚点（保证明暗对比与白色歌词可读性）
 * - [primary]：主色云团（封面最具代表性的鲜明主色）
 * - [secondary]：强对比副色云团（与主色色差最大的次要色）
 * - [highlight]：高光光斑云团（明亮流动的高光/点缀色）
 * - [accent]：过渡点缀云团（衔接主副色的第 5 股流动色彩）
 */
internal data class ArtworkFluidPalette(
    val base: FluidRgb,
    val primary: FluidRgb,
    val secondary: FluidRgb,
    val highlight: FluidRgb,
    val accent: FluidRgb
) {
    fun lerp(other: ArtworkFluidPalette, t: Float): ArtworkFluidPalette = ArtworkFluidPalette(
        base = base.lerp(other.base, t),
        primary = primary.lerp(other.primary, t),
        secondary = secondary.lerp(other.secondary, t),
        highlight = highlight.lerp(other.highlight, t),
        accent = accent.lerp(other.accent, t)
    )

    companion object {
        val Default = ArtworkFluidPalette(
            base = FluidRgb(0.08f, 0.09f, 0.13f),
            primary = FluidRgb(0.16f, 0.20f, 0.30f),
            secondary = FluidRgb(0.24f, 0.16f, 0.28f),
            highlight = FluidRgb(0.32f, 0.36f, 0.48f),
            accent = FluidRgb(0.14f, 0.24f, 0.32f)
        )

        fun solid(rgb: FluidRgb) = ArtworkFluidPalette(rgb, rgb, rgb, rgb, rgb)
    }
}

private data class ColorCluster(
    val color: FluidRgb,
    val weight: Float
)

private const val PALETTE_SAMPLE_GRID = 32
private const val PALETTE_CLUSTER_COUNT = 6
private const val PALETTE_KMEANS_ITERATIONS = 8

/**
 * 从专辑封面提取 5 个层次分明的流体背景主色（在后台线程运行，< 0.5ms）。
 * 采用确定性最远点初始化的 K-Means 聚类，即使封面只有小面积鲜艳点缀色也能被稳定抓出，
 * 避免简单模糊把封面平均成平淡纯色。
 */
internal fun extractArtworkFluidPalette(source: Bitmap): ArtworkFluidPalette {
    val sampled = sampleCenterCroppedPixels(source, PALETTE_SAMPLE_GRID)
    return extractArtworkFluidPaletteFromArgb(sampled)
}

/** 纯 JVM 可测入口：从 ARGB 像素数组提取 5 色流体调色板。 */
internal fun extractArtworkFluidPaletteFromArgb(argbPixels: IntArray): ArtworkFluidPalette {
    if (argbPixels.isEmpty()) return ArtworkFluidPalette.Default
    val count = argbPixels.size
    val rs = FloatArray(count)
    val gs = FloatArray(count)
    val bs = FloatArray(count)
    var valid = 0
    var minR = 1f; var maxR = 0f
    var minG = 1f; var maxG = 0f
    var minB = 1f; var maxB = 0f

    for (pixel in argbPixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 16) continue
        val r = ((pixel ushr 16) and 0xFF) / 255f
        val g = ((pixel ushr 8) and 0xFF) / 255f
        val b = (pixel and 0xFF) / 255f
        rs[valid] = r
        gs[valid] = g
        bs[valid] = b
        if (r < minR) minR = r; if (r > maxR) maxR = r
        if (g < minG) minG = g; if (g > maxG) maxG = g
        if (b < minB) minB = b; if (b > maxB) maxB = b
        valid++
    }
    if (valid == 0) return ArtworkFluidPalette.Default

    // 完全单色输入（如纯色占位图或单色回归测试图）：严格保持原色不注入杂色
    val spread = maxOf(maxR - minR, maxG - minG, maxB - minB)
    if (spread < 0.006f) {
        return ArtworkFluidPalette.solid(FluidRgb(rs[0], gs[0], bs[0]))
    }

    val clusters = runDeterministicKMeans(rs, gs, bs, valid, PALETTE_CLUSTER_COUNT, PALETTE_KMEANS_ITERATIONS)
    if (clusters.isEmpty()) return ArtworkFluidPalette.Default

    return assignFluidPaletteRoles(clusters)
}

private fun sampleCenterCroppedPixels(source: Bitmap, grid: Int): IntArray {
    val size = grid.toFloat()
    val scale = size / minOf(source.width, source.height).coerceAtLeast(1)
    val width = source.width * scale
    val height = source.height * scale
    val small = Bitmap.createBitmap(grid, grid, Bitmap.Config.ARGB_8888)
    Canvas(small).apply {
        drawColor(Color.rgb(28, 28, 32))
        drawBitmap(
            source,
            null,
            RectF((size - width) * 0.5f, (size - height) * 0.5f, (size + width) * 0.5f, (size + height) * 0.5f),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
    }
    val pixels = IntArray(grid * grid)
    small.getPixels(pixels, 0, grid, 0, 0, grid, grid)
    small.recycle()
    return pixels
}

private fun runDeterministicKMeans(
    rs: FloatArray,
    gs: FloatArray,
    bs: FloatArray,
    valid: Int,
    k: Int,
    iterations: Int
): List<ColorCluster> {
    val actualK = min(k, valid)
    val cr = FloatArray(actualK)
    val cg = FloatArray(actualK)
    val cb = FloatArray(actualK)

    // 种子 0：选饱和度与亮度均衡的代表色（避免纯黑/纯白角点占第一种子）
    var firstIdx = 0
    var bestSeedScore = -1f
    for (i in 0 until valid) {
        val r = rs[i]; val g = gs[i]; val b = bs[i]
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val chroma = maxC - minC
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val score = chroma * 1.4f + (1f - abs(luma - 0.5f) * 1.6f).coerceAtLeast(0f) * 0.4f
        if (score > bestSeedScore) {
            bestSeedScore = score
            firstIdx = i
        }
    }
    cr[0] = rs[firstIdx]; cg[0] = gs[firstIdx]; cb[0] = bs[firstIdx]

    // 确定性最远点播种（Furthest-Point Seeding）：小面积撞色点缀也能独立成簇
    val minDistSq = FloatArray(valid) { Float.MAX_VALUE }
    for (c in 1 until actualK) {
        val prevR = cr[c - 1]; val prevG = cg[c - 1]; val prevB = cb[c - 1]
        var farthestIdx = 0
        var farthestDist = -1f
        for (i in 0 until valid) {
            val dr = rs[i] - prevR
            val dg = gs[i] - prevG
            val db = bs[i] - prevB
            val d = 0.30f * dr * dr + 0.59f * dg * dg + 0.11f * db * db
            if (d < minDistSq[i]) minDistSq[i] = d
            if (minDistSq[i] > farthestDist) {
                farthestDist = minDistSq[i]
                farthestIdx = i
            }
        }
        cr[c] = rs[farthestIdx]; cg[c] = gs[farthestIdx]; cb[c] = bs[farthestIdx]
    }

    val sumR = FloatArray(actualK)
    val sumG = FloatArray(actualK)
    val sumB = FloatArray(actualK)
    val counts = IntArray(actualK)

    repeat(iterations) {
        sumR.fill(0f); sumG.fill(0f); sumB.fill(0f); counts.fill(0)
        for (i in 0 until valid) {
            val r = rs[i]; val g = gs[i]; val b = bs[i]
            var bestC = 0
            var bestDist = Float.MAX_VALUE
            for (c in 0 until actualK) {
                val dr = r - cr[c]
                val dg = g - cg[c]
                val db = b - cb[c]
                val d = 0.30f * dr * dr + 0.59f * dg * dg + 0.11f * db * db
                if (d < bestDist) {
                    bestDist = d
                    bestC = c
                }
            }
            sumR[bestC] += r
            sumG[bestC] += g
            sumB[bestC] += b
            counts[bestC]++
        }
        for (c in 0 until actualK) {
            if (counts[c] > 0) {
                cr[c] = sumR[c] / counts[c]
                cg[c] = sumG[c] / counts[c]
                cb[c] = sumB[c] / counts[c]
            }
        }
    }

    val invTotal = 1f / valid.toFloat()
    val result = ArrayList<ColorCluster>(actualK)
    for (c in 0 until actualK) {
        if (counts[c] > 0) {
            result += ColorCluster(FluidRgb(cr[c], cg[c], cb[c]), counts[c] * invTotal)
        }
    }
    return result
}

private fun assignFluidPaletteRoles(clusters: List<ColorCluster>): ArtworkFluidPalette {
    val isMostlyMonochrome = clusters.maxOf { it.color.chroma() } < 0.08f

    // 1) Primary：兼顾面积与鲜艳度的核心主色
    val primaryCluster = clusters.maxBy { c ->
        val lumaPenalty = if (c.color.luma() > 0.88f || c.color.luma() < 0.06f) 0.45f else 1f
        (c.weight.pow(0.55f)) * (0.35f + c.color.saturation() * 1.15f + c.color.chroma() * 0.65f) * lumaPenalty
    }

    // 2) Secondary：与 Primary 色差最大的强对比副色
    val secondaryCluster = clusters
        .filter { it !== primaryCluster }
        .maxByOrNull { c ->
            val dist = sqrt(c.color.distanceSq(primaryCluster.color))
            val weightFactor = (0.35f + sqrt(c.weight) * 0.85f)
            val vibrancy = 0.45f + c.color.saturation() * 0.9f + c.color.chroma() * 0.5f
            dist * weightFactor * vibrancy
        } ?: primaryCluster

    // 3) Highlight：封面中偏亮且有色彩张力的高光色块
    val highlightCluster = clusters
        .filter { it !== primaryCluster && it !== secondaryCluster }
        .maxByOrNull { c ->
            val dist = minOf(
                sqrt(c.color.distanceSq(primaryCluster.color)),
                sqrt(c.color.distanceSq(secondaryCluster.color))
            )
            val lumaScore = c.color.luma().coerceIn(0.15f, 0.92f)
            val chromaBoost = 0.55f + c.color.chroma() * 1.1f
            (lumaScore * 0.75f + dist * 0.85f) * chromaBoost
        } ?: clusters.maxBy { it.color.luma() }

    // 4) Accent：与前三者综合距离最远的第 4 股流动色
    val chosen = listOf(primaryCluster, secondaryCluster, highlightCluster)
    val accentCluster = clusters
        .filter { it !in chosen }
        .maxByOrNull { c ->
            val minDist = chosen.minOf { sqrt(c.color.distanceSq(it.color)) }
            minDist * (0.5f + c.color.saturation() * 0.7f + sqrt(c.weight) * 0.5f)
        } ?: secondaryCluster

    // 5) Base：从最深色簇提取并锚定到柔和深色区间，形成 Apple Music 式的深邃光影底色
    val darkestCluster = clusters.minBy { it.color.luma() + (if (it.weight < 0.03f) 0.25f else 0f) }

    val baseRaw = if (darkestCluster.color.luma() > 0.36f) primaryCluster.color else darkestCluster.color
    val base = tuneColor(
        color = baseRaw,
        satBoost = if (isMostlyMonochrome) 1.0f else 1.20f,
        minLuma = 0.09f,
        maxLuma = 0.25f
    )
    val primary = tuneColor(
        color = primaryCluster.color,
        satBoost = if (isMostlyMonochrome) 1.0f else 1.24f,
        minLuma = 0.28f,
        maxLuma = 0.66f
    )
    val secondary = tuneColor(
        color = secondaryCluster.color,
        satBoost = if (isMostlyMonochrome) 1.0f else 1.28f,
        minLuma = 0.26f,
        maxLuma = 0.68f
    )
    val highlight = tuneColor(
        color = highlightCluster.color,
        satBoost = if (isMostlyMonochrome) 1.0f else 1.22f,
        minLuma = 0.46f,
        maxLuma = 0.82f
    )
    val accent = tuneColor(
        color = accentCluster.color,
        satBoost = if (isMostlyMonochrome) 1.0f else 1.26f,
        minLuma = 0.30f,
        maxLuma = 0.70f
    )

    // 兜底：若整张封面色域极窄（例如大面积近似同色但非纯色），拉开明暗阶梯保证流动光影层次
    val maxPairDist = maxOf(
        sqrt(primary.distanceSq(secondary)),
        sqrt(primary.distanceSq(highlight)),
        sqrt(secondary.distanceSq(accent))
    )
    if (maxPairDist < 0.14f) {
        return ArtworkFluidPalette(
            base = scaleLumaPreservingHue(base, 0.12f),
            primary = scaleLumaPreservingHue(primary, 0.44f),
            secondary = scaleLumaPreservingHue(secondary, 0.28f),
            highlight = scaleLumaPreservingHue(highlight, 0.72f),
            accent = scaleLumaPreservingHue(accent, 0.56f)
        )
    }

    return ArtworkFluidPalette(
        base = base,
        primary = primary,
        secondary = secondary,
        highlight = highlight,
        accent = accent
    )
}

private fun tuneColor(color: FluidRgb, satBoost: Float, minLuma: Float, maxLuma: Float): FluidRgb {
    val luma0 = color.luma()
    // 1) 轻柔提饱和度（围绕自身亮度展开，避免色相偏移）
    var r = (luma0 + (color.r - luma0) * satBoost).coerceIn(0f, 1f)
    var g = (luma0 + (color.g - luma0) * satBoost).coerceIn(0f, 1f)
    var b = (luma0 + (color.b - luma0) * satBoost).coerceIn(0f, 1f)
    val boosted = FluidRgb(r, g, b)
    val luma = boosted.luma()
    return when {
        luma < minLuma -> scaleLumaPreservingHue(boosted, minLuma)
        luma > maxLuma -> scaleLumaPreservingHue(boosted, maxLuma)
        else -> boosted
    }
}

private fun scaleLumaPreservingHue(color: FluidRgb, targetLuma: Float): FluidRgb {
    val target = targetLuma.coerceIn(0.02f, 0.95f)
    val current = color.luma()
    if (current < 0.005f) {
        // 近黑像素抬亮时保留微量冷暖倾向，否则沿中性灰抬升
        return FluidRgb(target, target, target)
    }
    if (target <= current) {
        val k = target / current
        return FluidRgb(
            (color.r * k).coerceIn(0f, 1f),
            (color.g * k).coerceIn(0f, 1f),
            (color.b * k).coerceIn(0f, 1f)
        )
    }
    // 提亮：优先等比缩放保留色度；接近上限时再柔和混入白色避免硬裁切变色
    val maxChannel = maxOf(color.r, color.g, color.b).coerceAtLeast(0.001f)
    val maxScale = 1f / maxChannel
    val neededScale = target / current
    if (neededScale <= maxScale) {
        return FluidRgb(
            (color.r * neededScale).coerceIn(0f, 1f),
            (color.g * neededScale).coerceIn(0f, 1f),
            (color.b * neededScale).coerceIn(0f, 1f)
        )
    }
    val scaled = FluidRgb(color.r * maxScale, color.g * maxScale, color.b * maxScale)
    val scaledLuma = scaled.luma()
    val mixWhite = ((target - scaledLuma) / (1f - scaledLuma).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
    return scaled.lerp(FluidRgb(1f, 1f, 1f), mixWhite * 0.85f)
}
