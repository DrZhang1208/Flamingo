package yos.music.player.ui.widgets.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ArtworkFluidPaletteTest {

    private fun argb(r: Int, g: Int, b: Int, a: Int = 255): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun vibrantMultiColorCoverExtractsDistinctBasePrimarySecondaryAndHighlight() {
        val pixels = IntArray(32 * 32) { i ->
            val x = i % 32
            val y = i / 32
            when {
                y < 16 && x < 16 -> argb(235, 85, 50)   // 暖珊瑚橙
                y < 16 -> argb(250, 210, 70)            // 亮金色高光
                x < 16 -> argb(25, 45, 130)             // 深海蓝
                else -> argb(170, 45, 155)              // 紫红过渡
            }
        }
        val palette = extractArtworkFluidPaletteFromArgb(pixels)

        // 深底色明显暗于高光色，保证明暗反差
        assertTrue("Base should anchor shadow contrast", palette.base.luma() <= 0.28f)
        assertTrue("Highlight should stay luminous", palette.highlight.luma() >= 0.45f)
        assertTrue(
            "Highlight should be noticeably brighter than base",
            palette.highlight.luma() - palette.base.luma() >= 0.25f
        )
        // 主色与副色之间必须保持明显色差，绝不糊成近似纯色
        val primarySecondaryDist = sqrt(palette.primary.distanceSq(palette.secondary))
        assertTrue(
            "Primary and secondary must remain visually distinct, got $primarySecondaryDist",
            primarySecondaryDist >= 0.20f
        )
    }

    @Test
    fun brightMinimalistCoverWithSmallAccentCapturesAccentAndKeepsLegibleBase() {
        val pixels = IntArray(32 * 32) { i ->
            val x = i % 32
            val y = i / 32
            when {
                x in 12..19 && y in 12..19 -> argb(30, 120, 235) // 6% 面积亮蓝点缀
                x in 14..17 && y in 20..24 -> argb(235, 70, 130) // 2% 面积粉红点缀
                else -> argb(242, 240, 236)                       // 92% 极简米白底
            }
        }
        val palette = extractArtworkFluidPaletteFromArgb(pixels)

        // 白底封面也不能把底色拉到刺眼纯白，保证白色歌词可读
        assertTrue("Base must stay grounded for white lyrics", palette.base.luma() <= 0.28f)
        // 小面积鲜艳点缀必须被最远点 K-Means 抓出
        val maxChroma = maxOf(
            palette.primary.chroma(),
            palette.secondary.chroma(),
            palette.highlight.chroma(),
            palette.accent.chroma()
        )
        assertTrue("Small vibrant accent must survive clustering, got chroma=$maxChroma", maxChroma >= 0.30f)
    }

    @Test
    fun darkCoverRetainsVisibleGlowingContrastInsteadOfPitchBlack() {
        val pixels = IntArray(32 * 32) { i ->
            val x = i % 32
            when {
                x < 20 -> argb(14, 14, 22)   // 深黑夜底
                x < 27 -> argb(75, 18, 28)   // 暗绯红
                else -> argb(30, 48, 95)     // 暗靛蓝
            }
        }
        val palette = extractArtworkFluidPaletteFromArgb(pixels)

        assertTrue("Dark cover highlight should be gently lifted", palette.highlight.luma() >= 0.42f)
        assertTrue("Dark cover base should remain deep", palette.base.luma() <= 0.26f)
    }

    @Test
    fun monochromeCoverProducesTonalDepthWithoutInventingAlienHue() {
        val pixels = IntArray(32 * 32) { i ->
            val v = 30 + (i % 32) * 6
            argb(v, v, v)
        }
        val palette = extractArtworkFluidPaletteFromArgb(pixels)

        for (color in listOf(palette.base, palette.primary, palette.secondary, palette.highlight, palette.accent)) {
            assertTrue("Monochrome cover must not introduce false chroma: $color", color.chroma() < 0.03f)
        }
        assertTrue(
            "Monochrome cover still needs light/shadow separation",
            palette.highlight.luma() - palette.base.luma() >= 0.30f
        )
    }

    @Test
    fun pureSolidBitmapPreservesExactColorWithoutChannelPollution() {
        val solidGreen = IntArray(16 * 16) { argb(0, 255, 0) }
        val palette = extractArtworkFluidPaletteFromArgb(solidGreen)

        assertEquals(0f, palette.primary.r, 0.0001f)
        assertEquals(1f, palette.primary.g, 0.0001f)
        assertEquals(0f, palette.primary.b, 0.0001f)
        assertEquals(palette.base, palette.highlight)
    }
}
