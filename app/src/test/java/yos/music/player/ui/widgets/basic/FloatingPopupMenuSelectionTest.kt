package yos.music.player.ui.widgets.basic

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPopupMenuSelectionTest {

    @Test
    fun controllerBuffersMoveBeforeAttachAndHonorsMovedFlagOnRelease() {
        val controller = FloatingPopupMenuController()
        val events = mutableListOf<String>()

        controller.startCarry()
        controller.moveCarry(Offset(10f, 20f))
        controller.moveCarry(Offset(30f, 40f))
        assertTrue(controller.isCarrying)

        controller.attach(
            onMove = { events += "move:${it.x.toInt()},${it.y.toInt()}" },
            onRelease = { events += "release:${it.x.toInt()},${it.y.toInt()}" },
            onCancel = { events += "cancel" }
        )
        assertEquals(listOf("move:30,40"), events)

        // Release without moving leaves the menu open (cancels selection instead of picking).
        controller.releaseCarry(Offset(30f, 40f), moved = false)
        assertFalse(controller.isCarrying)
        assertEquals(listOf("move:30,40", "cancel"), events)

        // Second carry that moves past slop activates on release.
        controller.startCarry()
        controller.moveCarry(Offset(50f, 80f))
        controller.releaseCarry(Offset(50f, 80f), moved = true)
        assertEquals(listOf("move:30,40", "cancel", "move:50,80", "release:50,80"), events)
    }

    @Test
    fun dwellOpensSubmenuSetsLandedAndRequiresMoveToPickChild() = runBlocking {
        var currentHit = 2
        val triggered = mutableListOf<Int>()
        var ticks = 0
        val selection = MenuSelectionState(
            scope = this,
            onHapticTick = { ticks++ },
            hitTest = { currentHit },
            isDwellToggleable = { it == 2 || it == MenuBackHeaderIndex },
            onToggleOrActivate = { triggered += it },
            dwellDelayMs = 40L
        )

        selection.onMove(Offset(0f, 100f), unlandSlopPx = 10f)
        assertEquals(2, selection.highlightedIndex)
        assertEquals(1, ticks)

        delay(80L)
        assertTrue(selection.didDwellInGesture)
        assertEquals(listOf(2), triggered)
        assertEquals(MenuNoHitIndex, selection.highlightedIndex)

        // Submenu opened underneath the stationary finger; slight jitter must not clear landed.
        currentHit = 0
        selection.onMove(Offset(0f, 104f), unlandSlopPx = 10f)
        assertEquals(MenuNoHitIndex, selection.highlightedIndex)

        // Releasing while landed does not accidentally pick the item under the finger.
        selection.onRelease(Offset(0f, 104f))
        assertEquals(listOf(2), triggered)

        // Start a fresh drag, dwell to open submenu, then move past unlandSlop to pick child.
        currentHit = 2
        selection.onStart(Offset(0f, 100f))
        delay(80L)
        assertEquals(listOf(2, 2), triggered)
        currentHit = 1
        selection.onMove(Offset(0f, 130f), unlandSlopPx = 10f)
        assertEquals(1, selection.highlightedIndex)
        selection.onRelease(Offset(0f, 130f))
        assertEquals(listOf(2, 2, 1), triggered)
    }

    @Test
    fun dwellDoesNotTriggerOnLeafItemAndCancelsWhenSlidingAway() = runBlocking {
        var currentHit = 0
        val triggered = mutableListOf<Int>()
        val selection = MenuSelectionState(
            scope = this,
            onHapticTick = {},
            hitTest = { currentHit },
            isDwellToggleable = { it == 2 },
            onToggleOrActivate = { triggered += it },
            dwellDelayMs = 50L
        )

        selection.onStart(Offset(0f, 10f))
        delay(80L)
        assertTrue(triggered.isEmpty())

        // Enter submenu item, slide off before dwell expires.
        currentHit = 2
        selection.onMove(Offset(0f, 60f), unlandSlopPx = 10f)
        delay(15L)
        currentHit = 1
        selection.onMove(Offset(0f, 35f), unlandSlopPx = 10f)
        delay(70L)
        assertTrue(triggered.isEmpty())
        selection.onCancel()
    }
}
