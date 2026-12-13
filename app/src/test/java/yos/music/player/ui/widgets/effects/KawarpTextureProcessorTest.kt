package yos.music.player.ui.widgets.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class KawarpTextureProcessorTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun red(argb: Int): Float = ((argb ushr 16) and 0xFF) / 255f
    private fun green(argb: Int): Float = ((argb ushr 8) and 0xFF) / 255f
    private fun blue(argb: Int): Float = (argb and 0xFF) / 255f

    /** 与 FLOWING_ARTWORK_SHADER 完全一致的调色链路，便于单测验证实机观感对比度。 */
    private fun simulateShaderGrade(argb: Int, brightness: Float): Triple<Float, Float, Float> {
        var r = red(argb) * brightness
        var g = green(argb) * brightness
        var b = blue(argb) * brightness
        val gray = 0.2126f * r + 0.7152f * g + 0.0722f * b
        r = (gray + (r - gray) * 1.80f).coerceIn(0f, 1f)
        g = (gray + (g - gray) * 1.80f).coerceIn(0f, 1f)
        b = (gray + (b - gray) * 1.80f).coerceIn(0f, 1f)
        r = ((r - 0.5f) * 1.20f + 0.5f).coerceIn(0f, 1f)
        g = ((g - 0.5f) * 1.20f + 0.5f).coerceIn(0f, 1f)
        b = ((b - 0.5f) * 1.20f + 0.5f).coerceIn(0f, 1f)
        return Triple(r, g, b)
    }

    @Test
    fun whiteCoverWithRedFiguresKeepsVividContrastAndMeltsSharpEdges() {
        val size = KAWARP_TEXTURE_SIZE
        val pixels = IntArray(size * size) { rgb(252, 252, 252) }
        // 模拟《毛不易 - 呓语》构图：约 90% 纯白背景 + 居中两个高饱和朱红竖向剪影
        for (y in 38 until 90) {
            for (x in 42 until 58) pixels[y * size + x] = rgb(232, 52, 30)
            for (x in 68 until 84) pixels[y * size + x] = rgb(232, 52, 30)
        }

        val (blurred, meanLuma) = applyKawaseBlurArgb(pixels, size, KAWARP_BLUR_PASSES)
        val brightness = kawarpBrightnessForMeanLuma(meanLuma)

        // 1) 白底封面自动压暗至 ~0.52..0.56，保证白色歌词可读性
        assertTrue("Bright minimalist cover meanLuma=$meanLuma should be high", meanLuma > 0.85f)
        assertTrue("Bright cover brightness=$brightness should be pulled into [0.52, 0.58]", brightness in 0.52f..0.58f)

        // 2) 锐利边缘被 8 轮 Kawase 彻底化开（相邻像素最大跳变极小）
        var maxNeighborDiff = 0f
        for (y in 0 until size) {
            for (x in 1 until size) {
                val a = blurred[y * size + x - 1]
                val b = blurred[y * size + x]
                maxNeighborDiff = maxOf(
                    maxNeighborDiff,
                    abs(red(a) - red(b)),
                    abs(green(a) - green(b)),
                    abs(blue(a) - blue(b))
                )
            }
        }
        assertTrue(
            "Sharp figure boundaries must be completely softened (maxNeighborDiff=$maxNeighborDiff)",
            maxNeighborDiff < 0.03f
        )

        // 3) 两个相邻竖向人物剪影必须融合成单一平滑色云（中间缝隙不出现明显双条凹谷）
        val midRow = size / 2
        val leftFigure = blurred[midRow * size + 50]
        val centerGap = blurred[midRow * size + 63]
        val rightFigure = blurred[midRow * size + 76]
        val leftRedness = red(leftFigure) - blue(leftFigure)
        val centerRedness = red(centerGap) - blue(centerGap)
        val rightRedness = red(rightFigure) - blue(rightFigure)
        assertTrue(
            "Twin vertical silhouettes must fuse into one cloud without a vertical gap stripe " +
                "(left=$leftRedness, center=$centerRedness, right=$rightRedness)",
            centerRedness >= maxOf(leftRedness, rightRedness) * 0.92f
        )

        // 4) 经过 Shader 调色后：中心仍保留鲜明朱红云团，与外围洁净银白形成清晰对比
        val center = simulateShaderGrade(centerGap, brightness)
        val corner = simulateShaderGrade(blurred[4 * size + 4], brightness)
        val centerRedLead = center.first - center.third
        val cornerNeutrality = abs(corner.first - corner.third)
        val regionContrast = abs(center.first - corner.first) + abs(center.third - corner.third)

        assertTrue("Center should keep strong vivid red lead (R-B=$centerRedLead)", centerRedLead > 0.20f)
        assertTrue("Corner should remain clean neutral silver-white (|R-B|=$cornerNeutrality)", cornerNeutrality < 0.03f)
        assertTrue("Center vs corner should have clear visual contrast ($regionContrast)", regionContrast > 0.20f)
    }

    @Test
    fun multiColorCoverPreservesDistinctRegionalClouds() {
        val size = KAWARP_TEXTURE_SIZE
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = when {
                    x < size / 2 && y < size / 2 -> rgb(235, 70, 50)   // 左上：珊瑚红
                    x >= size / 2 && y < size / 2 -> rgb(30, 120, 235) // 右上：钴蓝
                    x < size / 2 -> rgb(35, 195, 130)                  // 左下：翠绿
                    else -> rgb(240, 190, 45)                          // 右下：明黄
                }
            }
        }

        val (blurred, meanLuma) = applyKawaseBlurArgb(pixels, size, KAWARP_BLUR_PASSES)
        // 正常多彩封面保持高通透度（不误伤压暗）
        assertEquals(0.88f, kawarpBrightnessForMeanLuma(meanLuma), 0.05f)

        val tl = blurred[(size / 4) * size + (size / 4)]
        val tr = blurred[(size / 4) * size + (3 * size / 4)]
        val bl = blurred[(3 * size / 4) * size + (size / 4)]
        val br = blurred[(3 * size / 4) * size + (3 * size / 4)]

        assertTrue("Top-left stays distinctly red", red(tl) > blue(tl) + 0.4f && red(tl) > green(tl) + 0.3f)
        assertTrue("Top-right stays distinctly blue", blue(tr) > red(tr) + 0.4f)
        assertTrue("Bottom-left stays distinctly green", green(bl) > red(bl) + 0.3f)
        assertTrue("Bottom-right stays distinctly warm yellow", red(br) > blue(br) + 0.4f && green(br) > blue(br) + 0.3f)
    }

    @Test
    fun solidCoverRemainsCompletelyUniform() {
        val size = KAWARP_TEXTURE_SIZE
        val pixels = IntArray(size * size) { rgb(120, 120, 120) }
        val (blurred, meanLuma) = applyKawaseBlurArgb(pixels, size, KAWARP_BLUR_PASSES)

        assertEquals(0.88f, kawarpBrightnessForMeanLuma(meanLuma), 0.001f)
        val first = blurred[0]
        for (p in blurred) {
            assertEquals("Solid artwork must remain uniform across all pixels", first, p)
        }
    }

    @Test
    fun adaptiveBrightnessOnlyDarkensVeryBrightCovers() {
        assertEquals(0.88f, kawarpBrightnessForMeanLuma(0.10f), 0.001f)
        assertEquals(0.88f, kawarpBrightnessForMeanLuma(0.55f), 0.001f)
        assertTrue(kawarpBrightnessForMeanLuma(0.75f) in 0.63f..0.68f)
        assertEquals(0.52f, kawarpBrightnessForMeanLuma(1.00f), 0.001f)
    }
}
