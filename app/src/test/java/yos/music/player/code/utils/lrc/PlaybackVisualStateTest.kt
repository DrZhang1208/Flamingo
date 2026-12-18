package yos.music.player.code.utils.lrc

import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test
import yos.music.player.code.utils.player.resolveUiPlayingState
import yos.music.player.code.utils.player.shouldPublishPlaybackState

class PlaybackVisualStateTest {
    @Test fun bufferCompletionCannotUndoAnExplicitPauseWhileVolumeFadesOut() {
        assertFalse(shouldPublishPlaybackState(true, true, pausePending = true))
        assertTrue(shouldPublishPlaybackState(false, false, pausePending = false))
        assertFalse(
            resolveUiPlayingState(
                currentUiPlaying = false,
                playerIsPlaying = true,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = true
            )
        )
    }

    @Test fun switchingTracksDoesNotShrinkArtworkButResumingStillExpandsIt() {
        assertFalse(shouldPublishPlaybackState(false, true, pausePending = false))
        assertTrue(shouldPublishPlaybackState(true, true, pausePending = false))
        assertTrue(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_BUFFERING,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false
            )
        )
        assertTrue(
            resolveUiPlayingState(
                currentUiPlaying = false,
                playerIsPlaying = true,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false
            )
        )
    }

    @Test fun pausedWhileBufferingOrFocusLostClearsStuckPlayingButton() {
        // Paused (e.g. permanent audio focus loss or headphone unplug) while buffering:
        // onIsPlayingChanged does not fire because isPlaying was already false, so onEvents
        // must clear UI playing state when playWhenReady becomes false.
        assertFalse(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = false,
                playbackState = Player.STATE_BUFFERING,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false
            )
        )
        // Transient audio focus loss keeps playWhenReady=true while suppressing audio output.
        assertFalse(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
                pausePending = false
            )
        )
    }

    @Test fun endedOrIdleWithoutRetryClearsPlayingExceptWanderAutoAdvance() {
        // Reaching end of playlist keeps playWhenReady=true in ExoPlayer; UI must show paused.
        assertFalse(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_ENDED,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false
            )
        )
        // Wander mode immediately queues the next track on STATE_ENDED; avoid button flicker.
        assertTrue(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_ENDED,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false,
                wanderAutoAdvancing = true
            )
        )
        // Stopped / unplayable error (STATE_IDLE with no retry) must show paused.
        assertFalse(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_IDLE,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false,
                hasPendingNetworkRetry = false
            )
        )
        // Active network retry preserves playing state while waiting spinner is displayed.
        assertTrue(
            resolveUiPlayingState(
                currentUiPlaying = true,
                playerIsPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_IDLE,
                suppressionReason = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                pausePending = false,
                hasPendingNetworkRetry = true
            )
        )
    }
}
