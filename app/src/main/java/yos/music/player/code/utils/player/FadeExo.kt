package yos.music.player.code.utils.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import androidx.compose.runtime.Stable
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import yos.music.player.data.objects.MediaViewModelObject.isPlaying

@Stable
object FadeExo {
    private var fadeVolumeAnimator: ValueAnimator? = null
    private var fadeAnimationDuration: Long = 200L
    private var targetStatus: Int = 0

    val isFadeRunning: Boolean
        get() = fadeVolumeAnimator?.isRunning == true

    val isPausePending: Boolean
        get() = targetStatus == 0 && isFadeRunning

    private fun fadeVolume(
        player: Player,
        from: Float,
        to: Float,
        duration: Long,
        targetStatus: Int,
        onEnd: (() -> Unit)? = null
    ) {
        FadeExo.targetStatus = targetStatus
        fadeVolumeAnimator?.removeAllListeners()
        fadeVolumeAnimator?.removeAllUpdateListeners()
        fadeVolumeAnimator?.cancel()
        fadeVolumeAnimator = ValueAnimator.ofFloat(from, to)
        fadeVolumeAnimator?.duration = duration
        fadeVolumeAnimator?.addUpdateListener { animation ->
            val volume = animation.animatedValue as Float
            try {
                player.volume = volume
            } catch (e: Exception) {
                animation.cancel()
            }
        }
        fadeVolumeAnimator?.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                onEnd?.invoke()
            }
        })
        fadeVolumeAnimator?.start()
    }

    fun Player.fadePause() {
        setPlaying(0)
        // SessionMediaController -> PlaybackForwardingPlayer.pause() executes the single
        // authoritative fade on ExoPlayer; never start a duplicate controller-side fade.
        if (this !is ExoPlayer) {
            this.pause()
            return
        }
        targetStatus = 0
        if (!yos.music.player.data.libraries.SettingsLibrary.FadePlay || !this.isPlaying || this.volume <= 0.01f) {
            cancelAnimator()
            this.pause()
            return
        }
        val currentVolume = this.volume
        fadeVolume(this, currentVolume, 0f, fadeAnimationDuration, 0) {
            this.pause()
        }
    }

    fun Player.fadePlay() {
        if (mediaItemCount <= 0) {
            // Only the ExoPlayer application looper owns the animator. A UI
            // controller may still be waiting for its first timeline update.
            if (this is ExoPlayer) {
                cancelAnimator()
                targetStatus = 0
            }
            setPlaying(0)
            return
        }
        if (this is ExoPlayer) targetStatus = 1
        setPlaying(1)
        if (playbackState == Player.STATE_ENDED) {
            seekToDefaultPosition()
        }
        if ((playbackState == Player.STATE_IDLE || playerError != null) && mediaItemCount > 0) prepare()
        // Let PlaybackForwardingPlayer.play() run the single authoritative fade-in on ExoPlayer.
        if (this !is ExoPlayer) {
            this.play()
            return
        }
        if (!yos.music.player.data.libraries.SettingsLibrary.FadePlay) {
            cancelAnimator()
            this.volume = 1f
            this.play()
            return
        }
        val currentVolume = this.volume
        if (currentVolume >= 0.99f) {
            cancelAnimator()
            this.volume = 1f
            this.play()
            return
        }
        this.play()
        fadeVolume(this, currentVolume, 1f, fadeAnimationDuration, 1)
    }

    /** 兜底防静音：若播放器已在正常播音且无进行中的渐入/渐出动画，但音量仍停留在 0，则立即恢复为 1。 */
    fun ensureAudibleIfPlaying(player: Player) {
        if (player.isPlaying && !isFadeRunning && !isPausePending && player.volume == 0f) {
            player.volume = 1f
        }
    }

    private fun setPlaying(targetStatus: Int) {
        isPlaying.value = targetStatus == 1
        if (targetStatus == 0) yos.music.player.data.objects.MediaViewModelObject.isBuffering.value = false
    }

    fun cancelAnimator() {
        fadeVolumeAnimator?.removeAllListeners()
        fadeVolumeAnimator?.removeAllUpdateListeners()
        fadeVolumeAnimator?.cancel()
        fadeVolumeAnimator = null
    }
}

internal fun shouldPublishPlaybackState(
    isPlaying: Boolean,
    playWhenReady: Boolean,
    pausePending: Boolean
): Boolean = !pausePending && (isPlaying || !playWhenReady)

/**
 * Single source of truth for reconciling [MediaViewModelObject.isPlaying] from ExoPlayer state:
 * - Explicit fade-out pause (`pausePending`), `!playWhenReady` (manual pause, permanent audio
 *   focus loss, headphone unplug during buffering/playing), `STATE_ENDED` (unless Wander mode
 *   is immediately advancing), `STATE_IDLE` without pending network retry, and any non-NONE
 *   playback suppression (e.g. transient audio focus loss) ALWAYS resolve to `false`.
 * - Active `playerIsPlaying == true` resolves to `true`.
 * - Brief `STATE_BUFFERING` or active network retry with `playWhenReady == true` and no
 *   suppression preserves [currentUiPlaying] so track switches do not shrink artwork or flicker.
 */
internal fun resolveUiPlayingState(
    currentUiPlaying: Boolean,
    playerIsPlaying: Boolean,
    playWhenReady: Boolean,
    playbackState: Int,
    suppressionReason: Int,
    pausePending: Boolean,
    hasPendingNetworkRetry: Boolean = false,
    wanderAutoAdvancing: Boolean = false
): Boolean {
    if (pausePending) return false
    if (!playWhenReady) return false
    if (suppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return false
    if (playbackState == Player.STATE_ENDED) {
        return if (wanderAutoAdvancing) currentUiPlaying else false
    }
    if (playbackState == Player.STATE_IDLE && !hasPendingNetworkRetry) return false
    if (playerIsPlaying) return true
    if (playbackState == Player.STATE_BUFFERING || hasPendingNetworkRetry) return currentUiPlaying
    return false
}
