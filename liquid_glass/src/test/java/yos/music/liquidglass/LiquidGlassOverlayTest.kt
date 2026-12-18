package yos.music.liquidglass

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LiquidGlassOverlayTest {

    @Test
    fun placementAlignsEndAndOpensBelowForTopRightAnchor() {
        val placement = computeFloatingMenuPlacement(
            anchor = Rect(left = 960f, top = 120f, right = 1040f, bottom = 200f),
            menuSize = IntSize(width = 500, height = 600),
            viewportSize = IntSize(width = 1080, height = 2400),
            marginPx = 32,
            anchorGapPx = 12,
            safeTopPx = 80,
            safeBottomPx = 60
        )

        assertTrue(placement.alignsEnd)
        assertTrue(placement.opensBelow)
        assertEquals(1040 - 500, placement.offset.x)
        assertEquals(200 + 12, placement.offset.y)
        assertTrue(placement.transformOrigin.pivotFractionX > 0.7f)
        assertEquals(0f, placement.transformOrigin.pivotFractionY, 0.001f)
    }

    @Test
    fun placementFlipsAboveWhenBottomRoomInsufficient() {
        val placement = computeFloatingMenuPlacement(
            anchor = Rect(left = 940f, top = 2050f, right = 1020f, bottom = 2130f),
            menuSize = IntSize(width = 480, height = 700),
            viewportSize = IntSize(width = 1080, height = 2400),
            marginPx = 32,
            anchorGapPx = 12,
            safeTopPx = 80,
            safeBottomPx = 100
        )

        assertTrue(placement.alignsEnd)
        assertFalse(placement.opensBelow)
        assertEquals(2050 - 12 - 700, placement.offset.y)
        assertEquals(1f, placement.transformOrigin.pivotFractionY, 0.001f)
    }

    @Test
    fun placementAlignsStartAndClampsWithinSafeAreaForLeftAnchor() {
        val placement = computeFloatingMenuPlacement(
            anchor = Rect(left = 10f, top = 300f, right = 90f, bottom = 380f),
            menuSize = IntSize(width = 520, height = 400),
            viewportSize = IntSize(width = 1080, height = 2400),
            marginPx = 32,
            anchorGapPx = 12,
            safeLeftPx = 40
        )

        assertFalse(placement.alignsEnd)
        assertEquals(72, placement.offset.x) // safeLeft (40) + margin (32)
        assertTrue(placement.transformOrigin.pivotFractionX in 0.08f..0.25f)
    }

    @Test
    fun popupMotionFrameSupportsSpringOvershootAndCrispDismiss() {
        val (openStartScale, openStartAlpha) = computePopupMotionFrame(0f, dismissing = false)
        assertEquals(0.24f, openStartScale, 0.001f)
        assertEquals(0f, openStartAlpha, 0.001f)

        val (overshootScale, overshootAlpha) = computePopupMotionFrame(1.04f, dismissing = false)
        assertTrue(overshootScale > 1.0f)
        assertEquals(1f, overshootAlpha, 0.001f)

        val (dismissMidScale, dismissMidAlpha) = computePopupMotionFrame(0.5f, dismissing = true)
        assertEquals(0.90f, dismissMidScale, 0.001f)
        assertEquals(0.5f, dismissMidAlpha, 0.001f)

        val (dismissEndScale, dismissEndAlpha) = computePopupMotionFrame(0f, dismissing = true)
        assertEquals(FlClashMotionSpecs.PopupDismissScale, dismissEndScale, 0.001f)
        assertEquals(0f, dismissEndAlpha, 0.001f)
    }

    @Test
    fun dialogMotionFrameMatchesFlClashAlertEntryAndExit() {
        val (entryStartScale, entryStartAlpha) = computeDialogMotionFrame(0f, dismissing = false)
        assertEquals(FlClashMotionSpecs.AlertEntryScale, entryStartScale, 0.001f)
        assertEquals(0f, entryStartAlpha, 0.001f)

        val (settledScale, settledAlpha) = computeDialogMotionFrame(1f, dismissing = false)
        assertEquals(1f, settledScale, 0.001f)
        assertEquals(1f, settledAlpha, 0.001f)

        val (exitEndScale, exitEndAlpha) = computeDialogMotionFrame(0f, dismissing = true)
        assertEquals(FlClashMotionSpecs.AlertDismissScale, exitEndScale, 0.001f)
        assertEquals(0f, exitEndAlpha, 0.001f)
    }

    @Test
    fun sheetSwipeDownDismissRespectsDistanceAndVelocityProjection() {
        assertFalse(shouldDismissSheetDrag(dragOffsetPx = -20f, velocityY = 0f, sheetHeightPx = 400f, minThresholdPx = 104f))
        assertFalse(shouldDismissSheetDrag(dragOffsetPx = 40f, velocityY = 50f, sheetHeightPx = 400f, minThresholdPx = 104f))
        // Exceeding distance threshold dismisses even at zero release velocity
        assertTrue(shouldDismissSheetDrag(dragOffsetPx = 120f, velocityY = 0f, sheetHeightPx = 400f, minThresholdPx = 104f))
        // Fast downward fling dismisses via velocity projection
        assertTrue(shouldDismissSheetDrag(dragOffsetPx = 30f, velocityY = 1200f, sheetHeightPx = 400f, minThresholdPx = 104f))
    }

    @Test
    fun sheetFloatFactorUnfloatsSmoothlyOnExpandOrKeyboard() {
        // Resting closed keyboard: fully floating (1f)
        assertEquals(1f, computeSheetFloatFactor(0f, imeBottomPx = 0f, keyboardUnfloatPx = 360f), 1e-4f)
        // Halfway upward drag -> half floating
        assertEquals(0.5f, computeSheetFloatFactor(0.5f, imeBottomPx = 0f, keyboardUnfloatPx = 360f), 1e-4f)
        // Fully expanded upward -> zero float (edge-to-edge)
        assertEquals(0f, computeSheetFloatFactor(1f, imeBottomPx = 0f, keyboardUnfloatPx = 360f), 1e-4f)
        // Keyboard halfway up -> half floating; keyboard past 120dp -> edge-to-edge (0f)
        assertEquals(0.5f, computeSheetFloatFactor(0f, imeBottomPx = 180f, keyboardUnfloatPx = 360f), 1e-4f)
        assertEquals(0f, computeSheetFloatFactor(0f, imeBottomPx = 600f, keyboardUnfloatPx = 360f), 1e-4f)
    }

    @Test
    fun sheetFloatScaleAndCornerRadiiMorphToEdgeToEdge() {
        // 400px wide sheet with 8px float inset: floating scale = 1 - 16/400 = 0.96, unfloated = 1.0
        assertEquals(0.96f, computeSheetFloatScale(400f, 8f, floatFactor = 1f), 1e-4f)
        assertEquals(0.98f, computeSheetFloatScale(400f, 8f, floatFactor = 0.5f), 1e-4f)
        assertEquals(1f, computeSheetFloatScale(400f, 8f, floatFactor = 0f), 1e-4f)

        val (topFloat, bottomFloat) = computeSheetCornerRadii(
            baseCornerDp = 34f,
            floatFactor = 1f,
            imeFactor = 0f,
            expandedBottomCornerDp = 40f
        )
        assertEquals(34f, topFloat, 1e-4f)
        assertEquals(34f, bottomFloat, 1e-4f)

        // Default expandedBottomCornerDp keeps all four corners unchanged when dragging up without IME.
        val (topFixed, bottomFixed) = computeSheetCornerRadii(
            baseCornerDp = 34f,
            floatFactor = 0f,
            imeFactor = 0f
        )
        assertEquals(34f, topFixed, 1e-4f)
        assertEquals(34f, bottomFixed, 1e-4f)

        // Expanded upward without IME: bottom stays rounded and expands toward display corner radius.
        val (topExpanded, bottomExpanded) = computeSheetCornerRadii(
            baseCornerDp = 34f,
            floatFactor = 0f,
            imeFactor = 0f,
            expandedBottomCornerDp = 40f
        )
        assertEquals(34f, topExpanded, 1e-4f)
        assertEquals(40f, bottomExpanded, 1e-4f)

        // With IME visible: bottom flattens cleanly to 0dp while top remains rounded.
        val (topIme, bottomIme) = computeSheetCornerRadii(
            baseCornerDp = 34f,
            floatFactor = 0f,
            imeFactor = 1f,
            expandedBottomCornerDp = 40f
        )
        assertEquals(34f, topIme, 1e-4f)
        assertEquals(0f, bottomIme, 1e-4f)
    }

    @Test
    fun elasticEdgePullIsZeroInsideAndSymmetricBoundedOutside() {
        assertEquals(Offset.Zero, computeElasticEdgePull(100f, 150f, 200f, 300f))
        assertEquals(Offset.Zero, computeElasticEdgePull(0f, 0f, 200f, 300f))
        assertEquals(Offset.Zero, computeElasticEdgePull(200f, 300f, 200f, 300f))

        val limit = 200f * (7f / 32f)
        val right = computeElasticEdgePull(450f, 150f, 200f, 300f)
        val left = computeElasticEdgePull(-250f, 150f, 200f, 300f)
        assertTrue(right.x > 0f && right.x < limit)
        assertEquals(right.x, abs(left.x), 1e-4f)
        assertEquals(0f, right.y, 1e-6f)

        val bottom = computeElasticEdgePull(100f, 700f, 200f, 300f)
        val top = computeElasticEdgePull(100f, -400f, 200f, 300f)
        assertTrue(bottom.y > 0f && bottom.y < limit)
        assertEquals(bottom.y, abs(top.y), 1e-4f)
    }

    @Test
    fun elasticPressTransformSwellsAndStretches() {
        val rest = computeElasticPressTransform(200f, 300f, lift = 0f, pullX = 0f, pullY = 0f, maxGrowthPx = 42f)
        assertEquals(1f, rest.scaleX, 1e-5f)
        assertEquals(1f, rest.scaleY, 1e-5f)
        assertEquals(0f, rest.translationX, 1e-5f)
        assertEquals(0f, rest.translationY, 1e-5f)

        val pressed = computeElasticPressTransform(200f, 300f, lift = 1f, pullX = 0f, pullY = 0f, maxGrowthPx = 42f)
        // maxGrowthPx / longest = 42 / 300 = 0.14 < 0.25 -> swell = 1.14
        assertEquals(1.14f, pressed.scaleX, 1e-4f)
        assertEquals(1.14f, pressed.scaleY, 1e-4f)

        val pulled = computeElasticPressTransform(200f, 300f, lift = 1f, pullX = 20f, pullY = -15f, maxGrowthPx = 42f)
        assertTrue(pulled.scaleX > pressed.scaleX)
        assertTrue(pulled.scaleY > pressed.scaleY)
        assertEquals(20f, pulled.translationX, 1e-5f)
        assertEquals(-15f, pulled.translationY, 1e-5f)
    }

    @Test
    fun sheetExpandDragDecisionRespectsFlClashProjection() {
        assertFalse(shouldExpandSheetDrag(expandProgress = 0.2f, velocityY = 0f, expandTravelPx = 840f))
        assertTrue(shouldExpandSheetDrag(expandProgress = 0.55f, velocityY = 0f, expandTravelPx = 840f))
        // Gentle upward swipe on a high-DPI 840px span stays resting instead of jumping to the top.
        assertFalse(shouldExpandSheetDrag(expandProgress = 0.15f, velocityY = -900f, expandTravelPx = 840f))
        // Deliberate fast upward flick projects past midpoint and expands.
        assertTrue(shouldExpandSheetDrag(expandProgress = 0.15f, velocityY = -3200f, expandTravelPx = 840f))
        // Deliberate fast downward flick projects below midpoint and collapses back to floating.
        assertFalse(shouldExpandSheetDrag(expandProgress = 0.80f, velocityY = 3200f, expandTravelPx = 840f))
    }

    @Test
    fun elasticHoldBoundsEnclosesWorstCaseStretchAndPull() {
        val rest = Rect(left = 300f, top = 200f, right = 500f, bottom = 500f)
        val maxGrowthPx = 48f
        val hold = computeElasticHoldBoundsInRoot(rest, maxGrowthPx = maxGrowthPx)

        // Worst-case pull right + down with full lift overshoot (1.1f).
        val extremePull = computeElasticEdgePull(pointerX = 5000f, pointerY = 5000f, widthPx = rest.width, heightPx = rest.height)
        val elastic = computeElasticPressTransform(
            widthPx = rest.width,
            heightPx = rest.height,
            lift = 1.1f,
            pullX = extremePull.x,
            pullY = extremePull.y,
            maxGrowthPx = maxGrowthPx
        )
        val liveBounds = computeTransformedCardBoundsInRoot(
            restBoundsInRoot = rest,
            bloomScale = 1f,
            bloomOrigin = androidx.compose.ui.graphics.TransformOrigin.Center,
            elastic = elastic
        )
        assertTrue("hold=$hold should enclose live=$liveBounds", rectEncloses(hold, liveBounds))
    }

    @Test
    fun transformedCardBoundsCancelsStretchToStayWorldLocked() {
        val rest = Rect(left = 400f, top = 200f, right = 600f, bottom = 500f)
        val elastic = ElasticPressTransform(
            scaleX = 1.08f,
            scaleY = 1.05f,
            translationX = 18f,
            translationY = -12f
        )
        val live = computeTransformedCardBoundsInRoot(
            restBoundsInRoot = rest,
            bloomScale = 1f,
            bloomOrigin = androidx.compose.ui.graphics.TransformOrigin(0.9f, 0f),
            elastic = elastic
        )
        val paneScaleX = live.width / rest.width
        val paneScaleY = live.height / rest.height
        assertEquals(1.08f, paneScaleX, 1e-4f)
        assertEquals(1.05f, paneScaleY, 1e-4f)

        // Verify world pixel P_root maps through inverse held-slot slice + ElasticPress back to P_root.
        val worldX = 512.5f
        val worldY = 340.25f
        val paneLocalX = (worldX - live.left) / paneScaleX
        val paneLocalY = (worldY - live.top) / paneScaleY
        val screenX = live.left + paneLocalX * paneScaleX
        val screenY = live.top + paneLocalY * paneScaleY
        assertEquals(worldX, screenX, 1e-4f)
        assertEquals(worldY, screenY, 1e-4f)
    }

    @Test
    fun recordedBackdropSliceKeyMatchesStaticFramesAndInvalidatesOnChange() {
        val base = RecordedBackdropSliceKey(
            sourceIdentity = 42,
            sourceDrawVersion = 7L,
            layerWidth = 400,
            layerHeight = 120,
            bleedPx = 24f,
            blurPxKey = 160,
            hazePxKey = 320,
            hazeAlphaKey = 128,
            blurDiv = 2,
            hazeDiv = 4,
            quality = LiquidGlassQuality.ULTRA,
            fillColorArgb = 0L,
            transform = BackdropSliceTransform(offsetX = -100f, offsetY = -1800f, invScaleX = 1f, invScaleY = 1f)
        )
        // Identical / sub-quarter-pixel jitter reuses cached blur pyramid.
        assertTrue(base.matches(base.copy(transform = base.transform.copy(offsetX = -100.1f, offsetY = -1799.9f))))
        // Source redraw, movement > 0.25px, quality or blur change invalidates cleanly.
        assertFalse(base.matches(base.copy(sourceDrawVersion = 8L)))
        assertFalse(base.matches(base.copy(transform = base.transform.copy(offsetY = -1801f))))
        assertFalse(base.matches(base.copy(quality = LiquidGlassQuality.STANDARD)))
        assertFalse(base.matches(base.copy(blurPxKey = 180)))
        assertFalse(base.matches(null))
    }
}
