package yos.music.player.code.utils.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import androidx.compose.runtime.Stable
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import yos.music.player.data.objects.MediaViewModelObject.isPlaying

@Stable
object FadeExo {
    private var fadeVolumeAnimator: ValueAnimator? = null
    private var fadeAnimationDuration: Long = 200L
    @Volatile var targetStatus: Int = 0

    val isPausePending: Boolean
        get() = targetStatus == 0 && fadeVolumeAnimator?.isRunning == true

    private fun fadeVolume(
        player: ExoPlayer,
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

    private fun fadeVolume(
        player: MediaController,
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

    fun MediaController.fadePause() {
        setPlaying(0)
        if (!yos.music.player.data.libraries.SettingsLibrary.FadePlay) {
            this.pause()
            this.volume = 0f
            return
        }
        val currentVolume = this.volume
        fadeVolume(this, currentVolume, 0f, fadeAnimationDuration, 0) {
            this.pause()
        }
    }

    fun MediaController.fadePlay() {
        setPlaying(1)
        if ((playbackState == androidx.media3.common.Player.STATE_IDLE || playerError != null) && mediaItemCount > 0) prepare()
        if (!yos.music.player.data.libraries.SettingsLibrary.FadePlay) {
            this.play()
            this.volume = 1f
            return
        }
        val currentVolume = this.volume
        this.play()
        fadeVolume(this, currentVolume, 1f, fadeAnimationDuration, 1)
    }

    fun ExoPlayer.fadePause() {
        setPlaying(0)
        if (!yos.music.player.data.libraries.SettingsLibrary.FadePlay) {
            this.pause()
            this.volume = 0f
            return
        }
        val currentVolume = this.volume
        fadeVolume(this, currentVolume, 0f, fadeAnimationDuration, 0) {
            this.pause()
        }
    }

    fun ExoPlayer.fadePlay() {
        setPlaying(1)
        if ((playbackState == androidx.media3.common.Player.STATE_IDLE || playerError != null) && mediaItemCount > 0) prepare()
        if (!yos.music.player.data.libraries.SettingsLibrary.FadePlay) {
            this.play()
            this.volume = 1f
            return
        }
        val currentVolume = this.volume
        this.play()
        fadeVolume(this, currentVolume, 1f, fadeAnimationDuration, 1)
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
