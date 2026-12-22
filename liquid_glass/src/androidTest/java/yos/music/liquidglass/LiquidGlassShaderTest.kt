package yos.music.liquidglass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 33)
class LiquidGlassShaderTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun movingShadowLeavesTheGrowingInteriorClearAndFadesInPlace() {
        val bottom = mutableFloatStateOf(0.5f)
        val alpha = mutableFloatStateOf(1f)
        compose.setContent {
            Box(
                Modifier.size(160.dp).testTag("sheet").background(Color.White)
                    .morphingOutsideShadows(
                        shadows = listOf(LiquidGlassShadow(Color.Black, 10.dp)),
                        rectProvider = { size ->
                            Rect(size.width * 0.2f, size.height * 0.2f, size.width * 0.8f, size.height * bottom.floatValue)
                        },
                        cornerRadiusPxProvider = { 12.dp.toPx() },
                        alphaProvider = { alpha.floatValue }
                    )
            )
        }
        fun brightnessAt(yFraction: Float): Float {
            val pixels = compose.onNodeWithTag("sheet").captureToImage().toPixelMap()
            return pixels[pixels.width / 2, (pixels.height * yFraction).toInt()].red
        }
        assertEquals(1f, brightnessAt(0.4f), 0.02f)
        assertTrue(brightnessAt(0.52f) < 0.9f)
        compose.runOnIdle { bottom.floatValue = 0.75f }
        assertEquals(1f, brightnessAt(0.52f), 0.02f)
        val outside = brightnessAt(0.77f)
        assertTrue(outside < 0.9f)
        compose.runOnIdle { alpha.floatValue = 0.5f }
        assertEquals((outside + 1f) / 2f, brightnessAt(0.77f), 0.05f)
    }

    @Test
    fun expandingGlassSamplesTheSameBackdropPosition() {
        val origin = mutableStateOf(Offset.Zero)
        val left = mutableFloatStateOf(0.3f)
        compose.setContent {
            val backdrop = rememberLiquidGlassBackdropState()
            Box(Modifier.size(200.dp, 120.dp).testTag("sheet")
                .onGloballyPositioned { origin.value = it.positionInRoot() }) {
                Row(Modifier.fillMaxSize().liquidGlassSource(backdrop)) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(Color.Red))
                    Box(Modifier.weight(1f).fillMaxHeight().background(Color.Blue))
                }
                // Hide the source so only a correctly aligned glass sample can show the split.
                Box(Modifier.fillMaxSize().background(Color.White).morphingLiquidGlass(
                    backdrop = backdrop,
                    style = LiquidGlassStyle(tint = Color.Transparent, blur = 0f, refraction = 0f),
                    fallbackColor = Color.White,
                    rectProvider = { size -> Rect(size.width * left.floatValue, 0f, size.width, size.height) },
                    cornerRadiusPxProvider = { 12.dp.toPx() },
                    placementProvider = { size ->
                        MorphGlassPlacement(origin.value.x + size.width * left.floatValue, origin.value.y, 1f, 1f)
                    },
                    glassAlphaProvider = { 0.6f }
                ))
            }
        }
        for (edge in listOf(0.3f, 0.1f)) {
            compose.runOnIdle { left.floatValue = edge }
            val pixels = compose.onNodeWithTag("sheet").captureToImage().toPixelMap()
            val red = pixels[pixels.width * 2 / 5, pixels.height / 2]
            val blue = pixels[pixels.width * 3 / 5, pixels.height / 2]
            assertTrue(red.red > red.blue + 0.2f)
            assertTrue(blue.blue > blue.red + 0.2f)
        }
    }

    @Test
    fun coreAndGooShadersCompileAndBindAllUniforms() {
        val core = RuntimeShader(LIQUID_GLASS_CORE_SHADER)
        val style = LiquidGlassStyle.regular(isDark = false)
        val corners = CornerRadiiDp(24f, 24f, 24f, 24f)
        val curves = liquidGlassCornerCurves(240f, 64f, corners)
        val rimUniforms = computeRimUniforms(LiquidGlassRim.menu(isDark = false), 240f, 64f, 24f)
        val inner = liquidGlassInner(240f, 64f, 24f, style, hasRimShine = true)

        core.setFloatUniform("uBackdropSizePx", 720f, 192f)
        core.setFloatUniform("uBleedPx", 48f)
        core.setFloatUniform("uDensity", 3f)
        core.setFloatUniform("uPreBlurPx", 7.5f)
        core.setFloatUniform("uShape", 240f, 64f, style.bevel, style.blur)
        core.setFloatUniform("uCorners", corners.topLeft, corners.topRight, corners.bottomRight, corners.bottomLeft)
        core.setFloatUniform("uCurves", curves)
        core.setFloatUniform("uOptics", style.refraction, style.saturation, style.brightness)
        core.setFloatUniform("uTint", style.tint.red, style.tint.green, style.tint.blue, style.tint.alpha)
        core.setFloatUniform("uLight", style.rim, style.rimWidth, style.endShade)
        core.setFloatUniform("uGlow", 120f, 32f, 0.2f, style.contrast)
        core.setFloatUniform("uGlowSpread", 100f, 0.25f)
        core.setFloatUniform("uEdge", style.hairline, style.dispersion, style.rimBlur)
        core.setFloatUniform("uGround", style.ground.red, style.ground.green, style.ground.blue)
        core.setFloatUniform("uRim", style.rimTail, style.rimFocus, style.rimAdded, style.effectiveHairlineSide)
        core.setFloatUniform("uInner", inner.left, inner.top, inner.right, inner.bottom)
        core.setFloatUniform("uShineTurns", rimUniforms.turns)
        core.setFloatUniform("uShineLit", rimUniforms.lit)
        core.setFloatUniform("uShineEnds", rimUniforms.ends)
        core.setFloatUniform("uShineShares", rimUniforms.shares)

        val coreEffect = RenderEffect.createRuntimeShaderEffect(core, "uBackdrop")
        assertNotNull(coreEffect)

        val goo = RuntimeShader(LIQUID_GLASS_GOO_SHADER)
        goo.setFloatUniform("uBackdropSizePx", 720f, 192f)
        goo.setFloatUniform("uBleedPx", 48f)
        goo.setFloatUniform("uDensity", 3f)
        goo.setFloatUniform("uShape", 240f, 64f, style.bevel, style.blur)
        goo.setFloatUniform("uOptics", style.refraction, style.saturation, style.brightness)
        goo.setFloatUniform("uTint", style.tint.red, style.tint.green, style.tint.blue, style.tint.alpha)
        goo.setFloatUniform("uLight", style.rim, style.rimWidth, style.endShade)
        goo.setFloatUniform("uGlow", 120f, 32f, 0.1f, style.contrast)
        goo.setFloatUniform("uGlowSpread", 90f, 0.2f)
        goo.setFloatUniform("uEdge", style.hairline, style.dispersion, style.rimBlur)
        goo.setFloatUniform("uRim", style.rimTail, style.rimFocus, style.rimAdded, style.effectiveHairlineSide)
        goo.setFloatUniform(
            "uPills",
            floatArrayOf(
                80f, 32f, 40f, 22f,
                160f, 32f, 40f, 22f,
                0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f
            )
        )
        goo.setFloatUniform("uGoo", floatArrayOf(2f, 12f, 0f, 0f, 0f, 0f, 22f, 0f))

        val gooEffect = RenderEffect.createRuntimeShaderEffect(goo, "uBackdrop")
        assertNotNull(gooEffect)

        val preH = RuntimeShader(LIQUID_GLASS_PROGRESSIVE_PREFILTER_H_SHADER)
        preH.setFloatUniform("uSizePx", 1080f, 240f)
        preH.setFloatUniform("uParams", 60f, 0f, 1.0f)
        val effectPreH = RenderEffect.createRuntimeShaderEffect(preH, "uContent")

        val preV = RuntimeShader(LIQUID_GLASS_PROGRESSIVE_PREFILTER_V_SHADER)
        preV.setFloatUniform("uSizePx", 1080f, 240f)
        preV.setFloatUniform("uParams", 60f, 0f, 1.0f)
        val effectPreV = RenderEffect.createRuntimeShaderEffect(preV, "uPreH")
        val preChain = RenderEffect.createChainEffect(effectPreV, effectPreH)

        val progH = RuntimeShader(LIQUID_GLASS_PROGRESSIVE_BLUR_H_SHADER)
        progH.setFloatUniform("uSizePx", 1080f, 240f)
        progH.setFloatUniform("uParams", 60f, 0f, 1.0f)
        val effectH = RenderEffect.createRuntimeShaderEffect(progH, "uContent")
        val passHChain = RenderEffect.createChainEffect(effectH, preChain)

        val progV = RuntimeShader(LIQUID_GLASS_PROGRESSIVE_BLUR_V_SHADER)
        progV.setFloatUniform("uSizePx", 1080f, 240f)
        progV.setFloatUniform("uParams", 60f, 0f, 1.0f)
        progV.setFloatUniform("uVeil", 1f, 1f, 1f, 0.58f)
        val effectV = RenderEffect.createRuntimeShaderEffect(progV, "uPassH")

        val chainedProg = RenderEffect.createChainEffect(effectV, passHChain)
        assertNotNull(chainedProg)

        val veil = RuntimeShader(LIQUID_GLASS_PROGRESSIVE_VEIL_SHADER)
        veil.setFloatUniform("uSizePx", 270f, 60f)
        veil.setFloatUniform("uParams", 1.0f, 0f, 1.0f)
        veil.setFloatUniform("uVeil", 1f, 1f, 1f, 0.58f)
        val veilEffect = RenderEffect.createRuntimeShaderEffect(veil, "uBlurred")
        val blurEffect = RenderEffect.createBlurEffect(15f, 15f, android.graphics.Shader.TileMode.CLAMP)
        assertNotNull(RenderEffect.createChainEffect(veilEffect, blurEffect))
    }

    @Test
    fun liquidGlassBoxRendersRefractedGlassOverBackdrop() {
        compose.setContent {
            val backdrop = rememberLiquidGlassBackdropState()
            CompositionLocalProvider(
                LocalLiquidGlassConfig provides LiquidGlassConfig(
                    enabled = true,
                    quality = LiquidGlassQuality.ULTRA
                )
            ) {
                Box(
                    modifier = Modifier
                        .size(240.dp, 120.dp)
                        .testTag("scene")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .liquidGlassSource(backdrop)
                    ) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(Color(0xFFE63946))
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(Color(0xFF1D3557))
                        )
                    }

                    LiquidGlassBox(
                        backdrop = backdrop,
                        style = LiquidGlassStyle.regular(isDark = false),
                        shape = RoundedCornerShape(24.dp),
                        rim = LiquidGlassRim.menu(isDark = false),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(160.dp, 56.dp)
                            .testTag("pane")
                    ) {
                        BasicText("Glass")
                    }
                }
            }
        }

        compose.waitForIdle()
        val pixels = compose.onNodeWithTag("pane").captureToImage().toPixelMap()
        assertTrue(pixels.width > 0 && pixels.height > 0)
        val leftSample = pixels[pixels.width / 4, pixels.height / 2]
        val rightSample = pixels[pixels.width * 3 / 4, pixels.height / 2]
        assertEquals(1f, leftSample.alpha, 0.05f)
        assertEquals(1f, rightSample.alpha, 0.05f)
        assertTrue("Left pane should pick up red backdrop", leftSample.red > rightSample.red)
        assertTrue("Right pane should pick up blue backdrop", rightSample.blue > leftSample.blue)
    }

    @Test
    fun liquidGlassDockRendersAndSwitchesSelectionRoundTrip() {
        val selected = mutableIntStateOf(0)
        val callbackCount = mutableIntStateOf(0)
        val labels = listOf("Home", "Library", "Settings")

        compose.setContent {
            val backdrop = rememberLiquidGlassBackdropState()
            CompositionLocalProvider(
                LocalLiquidGlassConfig provides LiquidGlassConfig(
                    enabled = true,
                    quality = LiquidGlassQuality.ULTRA
                )
            ) {
                Box(
                    modifier = Modifier
                        .size(320.dp, 180.dp)
                        .testTag("dock_scene")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .liquidGlassSource(backdrop, backgroundColor = Color.White)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .background(Color(0xFF2A9D8F))
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .background(Color(0xFFE9C46A))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .liquidGlassProgressiveBlur(
                                backdrop = backdrop,
                                veilColor = Color.White,
                                maxBlurDp = 20f,
                                progress = 1f
                            )
                            .testTag("prog_header")
                    ) {
                        LiquidGlassIconButton(
                            onClick = { callbackCount.intValue++ },
                            backdrop = backdrop,
                            isDark = false,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 12.dp)
                                .testTag("glass_icon_btn")
                        ) {
                            BasicText("<")
                        }
                    }

                    LiquidGlassDock(
                        itemCount = labels.size,
                        selectedIndex = selected.intValue,
                        onSelect = {
                            selected.intValue = it
                            callbackCount.intValue++
                        },
                        backdrop = backdrop,
                        isDark = false,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .fillMaxWidth()
                            .height(58.dp)
                            .testTag("dock"),
                        itemContent = { index, _ ->
                            BasicText(labels[index])
                        }
                    )
                }
            }
        }

        compose.waitForIdle()
        val dockPixels = compose.onNodeWithTag("dock").captureToImage().toPixelMap()
        assertTrue(dockPixels.width > 0 && dockPixels.height > 0)

        val headerPixels = compose.onNodeWithTag("prog_header").captureToImage().toPixelMap()
        assertTrue(headerPixels.width > 0 && headerPixels.height > 0)

        // 0 -> 1 (Library)
        compose.onNodeWithText("Library").performClick()
        compose.waitForIdle()
        assertEquals(1, selected.intValue)

        // 1 -> 0 (Home — regression check for stale pointerInput closure!)
        compose.onNodeWithText("Home").performClick()
        compose.waitForIdle()
        assertEquals(0, selected.intValue)

        // 0 -> 2 -> 0
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        assertEquals(2, selected.intValue)

        compose.onNodeWithText("Home").performClick()
        compose.waitForIdle()
        assertEquals(0, selected.intValue)

        // Top bar LiquidGlassIconButton click
        val beforeBtnClicks = callbackCount.intValue
        compose.onNodeWithTag("glass_icon_btn").performClick()
        compose.waitForIdle()
        assertEquals(beforeBtnClicks + 1, callbackCount.intValue)
    }
}
