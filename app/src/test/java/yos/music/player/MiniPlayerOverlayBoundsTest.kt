package yos.music.player

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerOverlayBoundsTest {

    @Test
    fun portraitAlwaysUsesFullWidthWithZeroInsets() {
        val b0 = computeMiniPlayerHorizontalBounds(
            totalWidth = 1080f,
            isLandscape = false,
            restingStartInset = 396f,
            restingEndInset = 120f,
            progress = 0f
        )
        assertEquals(0f, b0.startInset, 1e-4f)
        assertEquals(0f, b0.endInset, 1e-4f)
        assertEquals(1080f, b0.width, 1e-4f)
    }

    @Test
    fun landscapeSubtractsBothRailAndEndInsetsAndExpandsToFullWidth() {
        val collapsed = computeMiniPlayerHorizontalBounds(
            totalWidth = 2400f,
            isLandscape = true,
            restingStartInset = 440f,
            restingEndInset = 120f,
            progress = 0f
        )
        assertEquals(440f, collapsed.startInset, 1e-4f)
        assertEquals(120f, collapsed.endInset, 1e-4f)
        assertEquals(1840f, collapsed.width, 1e-4f)

        val mid = computeMiniPlayerHorizontalBounds(
            totalWidth = 2400f,
            isLandscape = true,
            restingStartInset = 440f,
            restingEndInset = 120f,
            progress = 0.25f
        )
        assertEquals(330f, mid.startInset, 1e-4f)
        assertEquals(90f, mid.endInset, 1e-4f)
        assertEquals(1980f, mid.width, 1e-4f)

        val expanded = computeMiniPlayerHorizontalBounds(
            totalWidth = 2400f,
            isLandscape = true,
            restingStartInset = 440f,
            restingEndInset = 120f,
            progress = 1f
        )
        assertEquals(0f, expanded.startInset, 1e-4f)
        assertEquals(0f, expanded.endInset, 1e-4f)
        assertEquals(2400f, expanded.width, 1e-4f)
    }
}
