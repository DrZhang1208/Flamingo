package yos.music.player.ui.widgets

import androidx.compose.runtime.staticCompositionLocalOf
import yos.music.player.code.MediaController

internal class PlaybackFrameSample(
    val positionMs: Long?,
    val playing: Boolean,
    val speed: Float
)

/**
 * Controls and lyrics can be mounted independently. Both read the same sample
 * from the main thread and advance their own presentation clocks between reads.
 * No collector or ticker runs when neither surface is active.
 */
internal class PlaybackFrameSampler(
    private val read: () -> PlaybackFrameSample = {
        val player = MediaController.livePlayer()
        PlaybackFrameSample(
            player?.takeIf { it.currentMediaItem != null }?.currentPosition,
            MediaController.isActivelyPlaying(player),
            player?.playbackParameters?.speed ?: 1f
        )
    }
) {
    private var lastFrameMs = -1L
    private var sample: PlaybackFrameSample? = null

    fun at(frameMs: Long): PlaybackFrameSample {
        val previous = sample
        if (previous != null && frameMs - lastFrameMs in 0L until 80L) return previous
        lastFrameMs = frameMs
        return read().also { sample = it }
    }
}

internal val LocalPlaybackFrameSampler = staticCompositionLocalOf<PlaybackFrameSampler?> { null }
