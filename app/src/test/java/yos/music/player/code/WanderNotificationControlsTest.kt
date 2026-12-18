package yos.music.player.code

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WanderNotificationControlsTest {

    @Test
    fun wanderModeExposesNextAndHidesPreviousEvenForSingleItemQueue() {
        // Single-item queue with REPEAT_MODE_OFF omits next commands in ExoPlayer's base set.
        val singleItemBase = setOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        )

        val wanderCommands = resolveWanderCommandSet(singleItemBase, wanderMode = true)
        assertTrue(Player.COMMAND_PLAY_PAUSE in wanderCommands)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT in wanderCommands)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM in wanderCommands)
        assertFalse(Player.COMMAND_SEEK_TO_PREVIOUS in wanderCommands)
        assertFalse(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM in wanderCommands)

        assertTrue(resolveWanderCommandAvailable(Player.COMMAND_SEEK_TO_NEXT, wanderMode = true) { false })
        assertTrue(resolveWanderCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, wanderMode = true) { false })
        assertFalse(resolveWanderCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS, wanderMode = true) { true })
        assertFalse(resolveWanderCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, wanderMode = true) { true })
        assertTrue(shouldReservePrevNotificationSlot(wanderMode = true))
    }

    @Test
    fun normalModePreservesBaseCommandsAndClearsPrevSlotReservation() {
        val base = setOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT
        )

        val normalCommands = resolveWanderCommandSet(base, wanderMode = false)
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS in normalCommands)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT in normalCommands)
        assertTrue(resolveWanderCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS, wanderMode = false) { true })
        assertFalse(resolveWanderCommandAvailable(Player.COMMAND_SEEK_TO_NEXT, wanderMode = false) { false })
        assertFalse(shouldReservePrevNotificationSlot(wanderMode = false))
    }
}
