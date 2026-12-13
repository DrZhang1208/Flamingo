package yos.music.player.ui.widgets.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

internal const val KAWARP_TEXTURE_SIZE = 128
internal const val KAWARP_BLUR_PASSES = 8

internal data class KawarpPreparedTexture(
    val bitmap: Bitmap,
    val brightnessGain: Float
)

/**
 * 参考业界广受好评的 Kawarp / Apple Music 管线：
 * 在后台线程一次性将封面中心裁剪到 128×128，经 8 轮可分离 Kawase 模糊（等效 σ ≈ 13.1px，
 * 既能把相邻竖向人物/文字剪影彻底融合为柔和圆润色云，又完整保留原图不同象限的鲜明色块反差），
 * 并按原图平均亮度计算自适应压暗系数（仅拉低纯白/极亮封面以护航白色歌词可读性，正常与暗色封面保持通透）。
 */
internal fun prepareKawarpTexture(source: Bitmap, passes: Int = KAWARP_BLUR_PASSES): KawarpPreparedTexture {
    val size = KAWARP_TEXTURE_SIZE
    val sizeF = size.toFloat()
    val scale = sizeF / minOf(source.width, source.height).coerceAtLeast(1)
    val width = source.width * scale
    val height = source.height * scale
    val small = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    Canvas(small).apply {
        drawColor(Color.rgb(24, 24, 30))
        drawBitmap(
            source,
            null,
            RectF((sizeF - width) * 0.5f, (sizeF - height) * 0.5f, (sizeF + width) * 0.5f, (sizeF + height) * 0.5f),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
    }
    val pixels = IntArray(size * size)
    small.getPixels(pixels, 0, size, 0, 0, size, size)
    small.recycle()

    val (blurredPixels, meanLuma) = applyKawaseBlurArgb(pixels, size, passes)
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    out.setPixels(blurredPixels, 0, size, 0, 0, size, size)
    return KawarpPreparedTexture(
        bitmap = out,
        brightnessGain = kawarpBrightnessForMeanLuma(meanLuma)
    )
}

/**
 * 纯 JVM 可测的可分离多轮 Kawase 模糊核心：
 * 每轮等效于 GPU 半像素偏移 4 采样（±(pass+0.5)）产生的 16 邻域均值，
 * 拆为水平 4 采样 + 垂直 4 采样，数学完全等价且耗时减半（128×128×7 轮约 1~2ms）。
 * 返回 (模糊后 ARGB 数组, 原图平均亮度)。
 */
internal fun applyKawaseBlurArgb(
    argbPixels: IntArray,
    size: Int,
    passes: Int = KAWARP_BLUR_PASSES
): Pair<IntArray, Float> {
    val n = size * size
    require(argbPixels.size == n) { "Expected $n pixels, got ${argbPixels.size}" }
    var bufA = FloatArray(n * 3)
    var bufB = FloatArray(n * 3)

    // 极暗阴影微调（Kawarp 经典暗部润色：只对极暗区域轻推深靛蓝，不污染亮部与鲜艳色）
    val tintR = 0.11f
    val tintG = 0.12f
    val tintB = 0.18f
    val tintStrength = 0.10f

    var sumLuma = 0f
    for (i in 0 until n) {
        val p = argbPixels[i]
        val r = ((p ushr 16) and 0xFF) / 255f
        val g = ((p ushr 8) and 0xFF) / 255f
        val b = (p and 0xFF) / 255f
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        sumLuma += luma
        val t = (luma * 2.5f).coerceIn(0f, 1f)
        val k = (1f - t * t * (3f - 2f * t)) * tintStrength
        val o = i * 3
        bufA[o] = r + (tintR - r) * k
        bufA[o + 1] = g + (tintG - g) * k
        bufA[o + 2] = b + (tintB - b) * k
    }
    val meanLuma = sumLuma / n.coerceAtLeast(1)

    for (pass in 0 until passes.coerceAtLeast(0)) {
        kawaseHorizontalPass(bufA, bufB, size, pass)
        kawaseVerticalPass(bufB, bufA, size, pass)
    }

    val out = IntArray(n)
    for (i in 0 until n) {
        val o = i * 3
        val r = (bufA[o] * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (bufA[o + 1] * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (bufA[o + 2] * 255f + 0.5f).toInt().coerceIn(0, 255)
        out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    return out to meanLuma
}

/**
 * 自适应亮度系数：
 * - 常规及彩色封面（平均亮度 ≤ 0.56）：保持 0.88 高通透度；
 * - 纯白/高调极简封面（如 90% 白底封面，平均亮度 ~0.92）：平滑压至 ~0.52..0.54，
 *   配合 Shader 先压亮再增饱和的顺序，避免红色/高光通道过早裁切，
 *   既保留洁净银白与鲜明主体色的强烈反差，又保障白色歌词清晰可读。
 */
internal fun kawarpBrightnessForMeanLuma(meanLuma: Float): Float {
    val luma = meanLuma.coerceIn(0f, 1f)
    val base = 0.88f
    val ceiling = 0.56f
    if (luma <= ceiling) return base
    return (base * (ceiling / luma)).coerceIn(0.52f, base)
}

private fun kawaseHorizontalPass(src: FloatArray, dst: FloatArray, size: Int, pass: Int) {
    val o0 = -(pass + 1)
    val o1 = -pass
    val o2 = pass
    val o3 = pass + 1
    val maxIdx = size - 1
    for (y in 0 until size) {
        val row = y * size
        for (x in 0 until size) {
            val i0 = (row + (x + o0).coerceIn(0, maxIdx)) * 3
            val i1 = (row + (x + o1).coerceIn(0, maxIdx)) * 3
            val i2 = (row + (x + o2).coerceIn(0, maxIdx)) * 3
            val i3 = (row + (x + o3).coerceIn(0, maxIdx)) * 3
            val out = (row + x) * 3
            dst[out] = (src[i0] + src[i1] + src[i2] + src[i3]) * 0.25f
            dst[out + 1] = (src[i0 + 1] + src[i1 + 1] + src[i2 + 1] + src[i3 + 1]) * 0.25f
            dst[out + 2] = (src[i0 + 2] + src[i1 + 2] + src[i2 + 2] + src[i3 + 2]) * 0.25f
        }
    }
}

private fun kawaseVerticalPass(src: FloatArray, dst: FloatArray, size: Int, pass: Int) {
    val o0 = -(pass + 1)
    val o1 = -pass
    val o2 = pass
    val o3 = pass + 1
    val maxIdx = size - 1
    for (y in 0 until size) {
        val r0 = (y + o0).coerceIn(0, maxIdx) * size
        val r1 = (y + o1).coerceIn(0, maxIdx) * size
        val r2 = (y + o2).coerceIn(0, maxIdx) * size
        val r3 = (y + o3).coerceIn(0, maxIdx) * size
        val row = y * size
        for (x in 0 until size) {
            val i0 = (r0 + x) * 3
            val i1 = (r1 + x) * 3
            val i2 = (r2 + x) * 3
            val i3 = (r3 + x) * 3
            val out = (row + x) * 3
            dst[out] = (src[i0] + src[i1] + src[i2] + src[i3]) * 0.25f
            dst[out + 1] = (src[i0 + 1] + src[i1 + 1] + src[i2 + 1] + src[i3 + 1]) * 0.25f
            dst[out + 2] = (src[i0 + 2] + src[i1 + 2] + src[i2 + 2] + src[i3 + 2]) * 0.25f
        }
    }
}
