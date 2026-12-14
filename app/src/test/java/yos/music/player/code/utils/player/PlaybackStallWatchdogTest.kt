package yos.music.player.code.utils.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStallWatchdogTest {

    @Test
    fun advancingPlaybackNeverStalls() {
        val watchdog = PlaybackStallWatchdog()
        val uri = "webdav://srv1/music/song.flac"
        var pos = 10_000L
        for (tick in 0..20) {
            val d = watchdog.onTick(
                nowMs = tick * 500L,
                trackUri = uri,
                isRemote = true,
                shouldMonitor = true,
                positionMs = pos,
                bufferedPositionMs = pos + 500L,
                isLoading = true
            )
            assertEquals(PlaybackStallAction.NONE, d.action)
            assertFalse(d.isStalled)
            pos += 500L
        }
    }

    @Test
    fun frozenRemotePositionEntersStalledAndTriggersRecoveryThenRecovers() {
        val watchdog = PlaybackStallWatchdog()
        val uri = "webdav://srv1/music/song.flac"
        val stuckPos = 82_000L // 1:22

        // Initial baseline at t = 0
        val init = watchdog.onTick(0L, uri, true, true, stuckPos, stuckPos + 200L, true)
        assertEquals(PlaybackStallAction.NONE, init.action)
        assertFalse(init.isStalled)

        // Still below threshold at t = 1000ms
        val beforeThreshold = watchdog.onTick(1_000L, uri, true, true, stuckPos, stuckPos + 200L, true)
        assertEquals(PlaybackStallAction.NONE, beforeThreshold.action)
        assertFalse(beforeThreshold.isStalled)

        // At 1500ms enters stalled state so UI stops extrapolating 3s fake progress
        val stalled = watchdog.onTick(1_500L, uri, true, true, stuckPos, stuckPos + 200L, true)
        assertEquals(PlaybackStallAction.ENTER_STALLED, stalled.action)
        assertTrue(stalled.isStalled)
        assertEquals(stuckPos, stalled.seekPositionMs)

        // Intermediate ticks remain stalled without spamming ENTER_STALLED
        val mid = watchdog.onTick(4_000L, uri, true, true, stuckPos, stuckPos + 200L, true)
        assertEquals(PlaybackStallAction.NONE, mid.action)
        assertTrue(mid.isStalled)

        // At 5500ms triggers RECOVER_STREAM at exact stuck position
        val recover = watchdog.onTick(5_500L, uri, true, true, stuckPos, stuckPos + 200L, true)
        assertEquals(PlaybackStallAction.RECOVER_STREAM, recover.action)
        assertTrue(recover.isStalled)
        assertEquals(stuckPos, recover.seekPositionMs)

        // When stream recovers and playback advances, emits RECOVERED
        val recovered = watchdog.onTick(6_500L, uri, true, true, stuckPos + 300L, stuckPos + 5_000L, true)
        assertEquals(PlaybackStallAction.RECOVERED, recovered.action)
        assertFalse(recovered.isStalled)
    }

    @Test
    fun recoveryCooldownBacksOffAndResetsAfterProgress() {
        val watchdog = PlaybackStallWatchdog()
        val uri = "smb://nas/music/song.flac"
        val stuckPos = 40_000L

        watchdog.onTick(0L, uri, true, true, stuckPos, stuckPos, true)
        // First RECOVER_STREAM at 5_500 (attempt 0 -> next cooldown 8_000 because attempt increments? wait: attempt 0 checked, then incremented to 1)
        // Wait: at t=5_500, recoveryAttempt is 0 -> cooldown is 5_000 (not checked since lastRecoveryAtMs==0), then recoveryAttempt becomes 1.
        // Next cooldown check uses recoveryAttempt=1 -> 8_000ms.
        val r1 = watchdog.onTick(5_500L, uri, true, true, stuckPos, stuckPos, true)
        assertEquals(PlaybackStallAction.RECOVER_STREAM, r1.action)

        // Within 8_000ms cooldown (5_500 + 7_500 = 13_000): must NOT recover again
        val tooSoon = watchdog.onTick(13_000L, uri, true, true, stuckPos, stuckPos, true)
        assertEquals(PlaybackStallAction.NONE, tooSoon.action)
        assertTrue(tooSoon.isStalled)

        // At 5_500 + 8_000 = 13_500: second RECOVER_STREAM (recoveryAttempt 1 -> 2)
        val r2 = watchdog.onTick(13_500L, uri, true, true, stuckPos, stuckPos, true)
        assertEquals(PlaybackStallAction.RECOVER_STREAM, r2.action)

        // Within 12_000ms cooldown (13_500 + 11_000 = 24_500): blocked
        assertEquals(
            PlaybackStallAction.NONE,
            watchdog.onTick(24_500L, uri, true, true, stuckPos, stuckPos, true).action
        )

        // At 13_500 + 12_000 = 25_500: third RECOVER_STREAM (recoveryAttempt 2 -> 3)
        val r3 = watchdog.onTick(25_500L, uri, true, true, stuckPos, stuckPos, true)
        assertEquals(PlaybackStallAction.RECOVER_STREAM, r3.action)

        // Within 15_000ms cooldown (25_500 + 14_000 = 39_500): blocked
        assertEquals(
            PlaybackStallAction.NONE,
            watchdog.onTick(39_500L, uri, true, true, stuckPos, stuckPos, true).action
        )

        // At 25_500 + 15_000 = 40_500: fourth RECOVER_STREAM (capped at 15_000ms)
        val r4 = watchdog.onTick(40_500L, uri, true, true, stuckPos, stuckPos, true)
        assertEquals(PlaybackStallAction.RECOVER_STREAM, r4.action)

        // Progress advances -> backoff resets; future stall recovers at 5_500ms again
        assertEquals(
            PlaybackStallAction.RECOVERED,
            watchdog.onTick(41_000L, uri, true, true, stuckPos + 200L, stuckPos + 5_000L, true).action
        )
        assertEquals(
            PlaybackStallAction.RECOVER_STREAM,
            watchdog.onTick(46_500L, uri, true, true, stuckPos + 200L, stuckPos + 200L, true).action
        )
    }

    @Test
    fun pauseLocalTrackAndSwitchResetStallImmediately() {
        val watchdog = PlaybackStallWatchdog()
        val uriA = "webdav://srv1/a.flac"
        val uriB = "webdav://srv1/b.flac"

        watchdog.onTick(0L, uriA, true, true, 12_000L, 12_000L, true)
        assertEquals(
            PlaybackStallAction.ENTER_STALLED,
            watchdog.onTick(1_500L, uriA, true, true, 12_000L, 12_000L, true).action
        )

        // Pausing immediately clears stall
        val paused = watchdog.onTick(2_000L, uriA, true, false, 12_000L, 12_000L, false)
        assertEquals(PlaybackStallAction.RECOVERED, paused.action)
        assertFalse(paused.isStalled)

        // Local file never triggers stall even if position is unchanged
        watchdog.onTick(3_000L, "file:///sdcard/music/local.flac", false, true, 5_000L, 5_000L, false)
        val localLater = watchdog.onTick(10_000L, "file:///sdcard/music/local.flac", false, true, 5_000L, 5_000L, false)
        assertEquals(PlaybackStallAction.NONE, localLater.action)
        assertFalse(localLater.isStalled)

        // Track switch resets timer anchor cleanly
        watchdog.onTick(11_000L, uriA, true, true, 20_000L, 20_000L, true)
        watchdog.onTick(12_000L, uriB, true, true, 0L, 0L, true)
        val switched = watchdog.onTick(13_000L, uriB, true, true, 0L, 0L, true)
        assertEquals(PlaybackStallAction.NONE, switched.action)
        assertFalse(switched.isStalled)
    }

    @Test
    fun healthyBufferWithoutLoadingDoesNotTriggerFalseStall() {
        val watchdog = PlaybackStallWatchdog()
        val uri = "https://cdn.example.com/song.mp3"
        watchdog.onTick(0L, uri, true, true, 30_000L, 60_000L, false)
        val d = watchdog.onTick(10_000L, uri, true, true, 30_000L, 60_000L, false)
        assertEquals(PlaybackStallAction.NONE, d.action)
        assertFalse(d.isStalled)
    }
}
