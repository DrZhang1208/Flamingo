package yos.music.liquidglass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LiquidGlassGeometryTest {

    @Test
    fun superellipseOctantMatchesCircularLimitAtRatioTwo() {
        val octant = superellipseOctant(a = 20.0, radius = 20.0)
        assertEquals(2.0f, octant.n, 1e-3f)
        assertTrue(octant.radius > 0f)
        assertFalse(octant.centerX.isNaN())
        assertFalse(octant.centerY.isNaN())
    }

    @Test
    fun superellipseOctantProducesZeroForSharpCorners() {
        val sharp = superellipseOctant(a = 50.0, radius = 0.0)
        assertEquals(0f, sharp.n, 1e-6f)
        assertEquals(0f, sharp.radius, 1e-6f)
    }

    @Test
    fun cornerCurvesProduce48FiniteFloats() {
        val curves = liquidGlassCornerCurves(
            widthDp = 240f,
            heightDp = 62f,
            corners = CornerRadiiDp(31f, 31f, 31f, 31f)
        )
        assertEquals(48, curves.size)
        assertTrue(curves.all { it.isFinite() })
    }

    @Test
    fun innerFastPathIsEmptyForLensAndNonEmptyForWideRegularPane() {
        val lensInner = liquidGlassInner(
            widthDp = 120f,
            heightDp = 54f,
            maxCornerRadiusDp = 27f,
            style = LiquidGlassStyle.lens(isDark = false),
            hasRimShine = false
        )
        assertTrue(lensInner.isEmpty)

        val wideInner = liquidGlassInner(
            widthDp = 320f,
            heightDp = 120f,
            maxCornerRadiusDp = 20f,
            style = LiquidGlassStyle.regular(isDark = false),
            hasRimShine = false
        )
        assertFalse(wideInner.isEmpty)
        assertTrue(wideInner.width > 0f && wideInner.height > 0f)
    }

    @Test
    fun styleScaleMaterializesSmoothlyFromAirToFullGlass() {
        val pill = LiquidGlassStyle.pill(isDark = false)
        val zero = pill.scale(0f)
        assertEquals(0f, zero.tint.alpha, 1e-6f)
        assertEquals(0f, zero.refraction, 1e-6f)
        assertEquals(0f, zero.haze, 1e-6f)
        assertEquals(1f, zero.saturation, 1e-6f)
        assertEquals(1f, zero.brightness, 1e-6f)

        val full = pill.scale(1f)
        assertEquals(pill.tint.alpha, full.tint.alpha, 1e-5f)
        assertEquals(pill.refraction, full.refraction, 1e-5f)
        assertEquals(pill.saturation, full.saturation, 1e-5f)
    }

    @Test
    fun standardTierRemovesDispersionAndCollapsesDualHaze() {
        val pill = LiquidGlassStyle.pill(isDark = true)
        assertTrue(pill.haze > 0f)
        val std = pill.standardTier()
        assertEquals(0f, std.haze, 1e-6f)
        assertEquals(0f, std.dispersion, 1e-6f)
        assertEquals(pill.hazeBlur, std.blur, 1e-5f)

        val lens = LiquidGlassStyle.lens(isDark = true)
        assertTrue(lens.dispersion > 0f)
        assertEquals(0f, lens.standardTier().dispersion, 1e-6f)
    }

    @Test
    fun rimUniformsProduceMonotonicTurnsAndValidBands() {
        val rim = LiquidGlassRim.menu(isDark = true)
        val uniforms = computeRimUniforms(rim, widthDp = 240f, heightDp = 300f, radiusDp = 24f)
        assertEquals(8, uniforms.turns.size)
        assertEquals(8, uniforms.lit.size)
        assertEquals(12, uniforms.ends.size)
        assertEquals(12, uniforms.shares.size)
        for (i in 1 until uniforms.turns.size) {
            assertTrue(uniforms.turns[i] >= uniforms.turns[i - 1])
        }
        assertTrue(uniforms.lit[0] > 0f)
        assertEquals(0f, uniforms.lit.last(), 1e-6f)
    }

    @Test
    fun smoothMinBlendsBelowMinimumWhenWithinBlendDistance() {
        val blended = smoothMin(2f, 3f, blend = 8f)
        assertTrue(blended < 2f)
        val separated = smoothMin(0f, 20f, blend = 8f)
        assertEquals(0f, separated, 1e-4f)
    }

    @Test
    fun rubberBandIsBoundedAndSymmetric() {
        val pos = rubberBand(5f, limit = 0.22f)
        val neg = rubberBand(-5f, limit = 0.22f)
        assertTrue(pos > 0f && pos < 0.22f)
        assertEquals(pos, abs(neg), 1e-5f)
    }

    @Test
    fun renderModeRoundTripsKeys() {
        for (mode in LiquidGlassRenderMode.entries) {
            assertEquals(mode, LiquidGlassRenderMode.fromKey(mode.key))
        }
        assertEquals(LiquidGlassRenderMode.GLASS_ULTRA, LiquidGlassRenderMode.fromKey("unknown"))
    }

    @Test
    fun styleLerpInterpolatesMidpoint() {
        val a = LiquidGlassStyle.regular(isDark = false)
        val b = LiquidGlassStyle.tinted(isDark = false, color = Color.Red)
        val mid = LiquidGlassStyle.lerp(a, b, 0.5f)
        assertEquals((a.saturation + b.saturation) * 0.5f, mid.saturation, 1e-4f)
        assertEquals((a.tint.alpha + b.tint.alpha) * 0.5f, mid.tint.alpha, 5e-3f)
    }

    @Test
    fun dockRestingPlatterIsSoftAccentTintInBothThemes() {
        val lightPink = dockRestingPlatterColor(isDark = false, accentColor = Color(0xFFF54047))
        val darkPink = dockRestingPlatterColor(isDark = true, accentColor = Color(0xFFF54047))
        assertTrue(lightPink.alpha in 0.6f..0.9f)
        assertTrue(darkPink.alpha in 0.6f..0.9f)
        // Soft pastel pink in light mode: bright overall with red > green/blue.
        assertTrue(lightPink.red > lightPink.green && lightPink.red > 0.9f)
        // Warm deep rose tint in dark mode: red channel leads green/blue.
        assertTrue(darkPink.red > darkPink.green)
    }

    @Test
    fun quantizeLayerExtentRoundsUpTo32PxBuckets() {
        assertEquals(32, quantizeLayerExtent(1))
        assertEquals(32, quantizeLayerExtent(32))
        assertEquals(64, quantizeLayerExtent(33))
        assertEquals(256, quantizeLayerExtent(256))
        assertEquals(288, quantizeLayerExtent(257))
    }

    @Test
    fun pillUsesClearFlClashGlassWithoutDispersion() {
        for (isDark in listOf(false, true)) {
            val pill = LiquidGlassStyle.pill(isDark = isDark)
            assertEquals(0f, pill.blur, 1e-6f)
            assertEquals(0f, pill.dispersion, 1e-6f)
            assertTrue(pill.haze > 0f)
            assertTrue(pill.hazeBlur > 0f)
        }
    }

    @Test
    fun blurDownscaleDivisorIsPowerOfTwoAndSkipsSmallButtonBlurs() {
        // Small blurs (e.g. LiquidGlassStyle.regular 2.5dp = 7.5–10px) must stay at 1x
        // so native Skia RenderEffect blur runs with zero downscale aliasing flicker.
        assertEquals(1, computeBlurDownscaleDivisor(0f))
        assertEquals(1, computeBlurDownscaleDivisor(2f))
        assertEquals(1, computeBlurDownscaleDivisor(8.75f))
        assertEquals(1, computeBlurDownscaleDivisor(13.9f))
        // Larger blurs step strictly by powers of two (2, 4, 8) for exact 0.5x box pyramids.
        assertEquals(2, computeBlurDownscaleDivisor(14f))
        assertEquals(2, computeBlurDownscaleDivisor(21f))
        assertEquals(4, computeBlurDownscaleDivisor(28f))
        assertEquals(4, computeBlurDownscaleDivisor(48f))
        assertEquals(8, computeBlurDownscaleDivisor(56f))
        assertEquals(4, computeBlurDownscaleDivisor(64f, maxDivisor = 4))
    }

    @Test
    fun mipPyramidSpecCoversFullExtentWithExactPowerOfTwoStages() {
        for (w in listOf(1, 39, 100, 101, 182, 1264)) {
            for (div in listOf(2, 4, 8)) {
                val spec = computeMipPyramidSpec(width = w, height = w + 1, divisor = div)
                assertEquals(div, spec.divisor)
                // Upscaled pyramid must cover [0, w] + 1px margin for ceil-snapped offsets.
                assertTrue(
                    "w=$w div=$div finalW=${spec.finalWidth}",
                    spec.finalWidth * spec.divisor >= w + 1
                )
                assertTrue(
                    "h=${w + 1} div=$div finalH=${spec.finalHeight}",
                    spec.finalHeight * spec.divisor >= w + 2
                )
            }
        }
    }

    @Test
    fun canvasDrawScopeWithStandaloneDensityEvaluatesWithoutRecursion() {
        val scope = CanvasDrawScope()
        scope.drawContext.density = Density(density = 3f, fontScale = 1.15f)
        val safeCopy = Density(density = scope.density, fontScale = scope.fontScale)
        scope.drawContext.density = safeCopy
        assertEquals(3f, scope.density, 1e-6f)
        assertEquals(1.15f, scope.fontScale, 1e-6f)
        assertEquals(21f, with(scope) { 7.dp.toPx() }, 1e-5f)
    }
}
