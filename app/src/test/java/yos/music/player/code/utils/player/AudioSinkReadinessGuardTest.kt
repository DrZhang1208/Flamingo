package yos.music.player.code.utils.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSinkReadinessGuardTest {

    @Test
    fun readinessTrackerDoesNotFakeReadinessBeforeInitialDataOrWhilePaused() {
        val tracker = AudioSinkReadinessTracker(gracePeriodMs = 500L)

        // Before AudioSink ever has pending data, false must pass straight through
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 100L))
        tracker.onPlay()
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 120L))

        // Once ready and playing, pausing immediately disables grace period
        assertTrue(tracker.hasPendingData(delegateHasPendingData = true, nowMs = 200L))
        tracker.onPause()
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 210L))
    }

    @Test
    fun readinessTrackerAbsorbsBriefUnderrunAndTransitionsToBufferingOnSustainedStarvation() {
        val tracker = AudioSinkReadinessTracker(gracePeriodMs = 500L)
        tracker.onPlay()

        // Stream becomes ready
        assertTrue(tracker.hasPendingData(delegateHasPendingData = true, nowMs = 1_000L))

        // Momentary false dip (e.g. Bluetooth A2DP timestamp jitter or track-switch startup):
        // must stay ready inside the 500ms grace window so ExoPlayer does not pause AudioTrack
        assertTrue(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 1_100L))
        assertTrue(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 1_350L))
        assertTrue(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 1_599L))

        // Genuine starvation reaching gracePeriodMs cleanly surfaces false -> STATE_BUFFERING
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 1_600L))

        // Recovering data resets the grace timer for any future brief dip
        assertTrue(tracker.hasPendingData(delegateHasPendingData = true, nowMs = 2_000L))
        assertTrue(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 2_100L))
        assertTrue(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 2_599L))
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 2_600L))
    }

    @Test
    fun readinessTrackerEndsImmediatelyOnEndOfStreamAndClearsOnGaplessNextBufferOrFlush() {
        val tracker = AudioSinkReadinessTracker(gracePeriodMs = 500L)
        tracker.onPlay()
        assertTrue(tracker.hasPendingData(delegateHasPendingData = true, nowMs = 500L))

        // End of stream must never be delayed by the underrun grace period
        tracker.onEndOfStream()
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 510L))

        // Gapless next track supplies a new buffer -> clears endOfStreamQueued
        tracker.onBufferHandled()
        assertTrue(tracker.hasPendingData(delegateHasPendingData = true, nowMs = 600L))
        assertTrue(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 650L))

        // Flush (seek / manual track switch) clears hasBeenReady until new audio arrives
        tracker.onFlush()
        assertFalse(tracker.hasPendingData(delegateHasPendingData = false, nowMs = 700L))
    }

    @Test
    fun thrashDetectorTriggersAudioSinkResetOnRapidReadyBufferingOscillationWithHealthyBuffer() {
        val detector = BufferingThrashDetector()
        val uri = "webdav://srv1/music/track.flac"
        var t = 1_000L

        // Simulate 4 rapid READY -> BUFFERING flashes (~280ms apart) stuck at 1_000ms with 40s buffered
        repeat(3) {
            assertFalse(
                detector.onStateSample(t, uri, true, false, isReady = true, isBuffering = false, 1_000L, 40_000L)
                    .shouldResetAudioSink
            )
            t += 260L
            assertFalse(
                detector.onStateSample(t, uri, true, false, isReady = false, isBuffering = true, 1_000L, 40_000L)
                    .shouldResetAudioSink
            )
            t += 20L
        }

        // 4th READY -> BUFFERING drop within 3s window triggers reset at stuck position
        assertFalse(
            detector.onStateSample(t, uri, true, false, isReady = true, isBuffering = false, 1_000L, 40_000L)
                .shouldResetAudioSink
        )
        t += 260L
        val triggered = detector.onStateSample(
            t, uri, true, false, isReady = false, isBuffering = true, 1_000L, 40_000L
        )
        assertTrue(triggered.shouldResetAudioSink)
        assertEquals(1_000L, triggered.seekPositionMs)
    }

    @Test
    fun thrashDetectorIgnoresStarvedNetworkBufferAndNormalAdvancingPlayback() {
        val detector = BufferingThrashDetector()
        val uri = "webdav://srv1/music/track.flac"
        var t = 0L

        // Genuine network underrun (bufferedPosition <= position + 1500ms) must NEVER trigger sink reset
        repeat(6) {
            detector.onStateSample(t, uri, true, false, isReady = true, isBuffering = false, 5_000L, 5_300L)
            t += 200L
            val d = detector.onStateSample(t, uri, true, false, isReady = false, isBuffering = true, 5_000L, 5_300L)
            assertFalse(d.shouldResetAudioSink)
            t += 100L
        }

        // Advancing playback across window never triggers even with healthy buffer
        var pos = 10_000L
        repeat(6) {
            detector.onStateSample(t, uri, true, false, isReady = true, isBuffering = false, pos, pos + 30_000L)
            t += 500L
            pos += 2_000L
            val d = detector.onStateSample(t, uri, true, false, isReady = false, isBuffering = true, pos, pos + 30_000L)
            assertFalse(d.shouldResetAudioSink)
            t += 50L
        }
    }

    @Test
    fun thrashDetectorCapsRecoveriesPerTrackAndResetsOnTrackSwitch() {
        val detector = BufferingThrashDetector(maxRecoveriesPerTrack = 2)
        val uriA = "webdav://srv1/music/a.flac"
        val uriB = "webdav://srv1/music/b.flac"
        var t = 1_000L

        fun runBurst(uri: String): Boolean {
            var fired = false
            repeat(4) {
                detector.onStateSample(t, uri, true, false, isReady = true, isBuffering = false, 1_000L, 40_000L)
                t += 200L
                val d = detector.onStateSample(t, uri, true, false, isReady = false, isBuffering = true, 1_000L, 40_000L)
                if (d.shouldResetAudioSink) fired = true
                t += 20L
            }
            return fired
        }

        // 1st recovery succeeds
        assertTrue(runBurst(uriA))
        // Still within cooldown (6s for 2nd recovery): suppressed
        t += 1_000L
        assertFalse(runBurst(uriA))
        // After cooldown (6s+): 2nd recovery succeeds
        t += 6_000L
        assertTrue(runBurst(uriA))
        // Exceeded maxRecoveriesPerTrack (2): suppressed even after long cooldown
        t += 20_000L
        assertFalse(runBurst(uriA))

        // Switching track resets quota cleanly
        t += 100L
        assertTrue(runBurst(uriB))
    }
}
