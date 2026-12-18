package yos.music.player.code.utils.player

import kotlin.math.abs

/**
 * 纯 JVM 可测的 AudioSink 就绪状态保护器：
 *
 * Media3 1.9.x 将 `DecoderAudioRenderer.isReady()` 与 `MediaCodecAudioRenderer.isReady()`
 * 改为仅返回 `audioSink.hasPendingData()`。在高延迟蓝牙路由（如 A2DP 150~300ms）或
 * 切歌/音频处理器启动瞬间，`AudioTrackPositionTracker` 的时钟外推可能短暂追平甚至超过
 * `writtenFrames`，导致 `hasPendingData()` 瞬时返回 `false`；ExoPlayer 随即掉入
 * `STATE_BUFFERING` 并调用 `audioTrack.pause()`，重置位置追踪器，16ms 后又恢复 `STATE_READY`
 * 并调用 `audioTrack.play()`，陷入每 ~140~280ms 反复 pause/play 的无声死循环。
 *
 * 借鉴 Media3 上游后续引入的宽限期思路：仅在本次流已稳定就绪且处于播放态、且尚未
 * 进入流末尾（EOS）时，对瞬时 `hasPendingData() == false` 给予短暂宽限（默认 500ms），
 * 让渲染器继续向 AudioTrack 喂帧；若真实网络断流超过宽限期则正常返回 `false` 进入缓冲。
 */
internal class AudioSinkReadinessTracker(
    private val gracePeriodMs: Long = DEFAULT_UNDERRUN_GRACE_MS
) {
    private var hasBeenReady: Boolean = false
    private var isPlaying: Boolean = false
    private var endOfStreamQueued: Boolean = false
    private var firstNotReadyAtMs: Long = UNSET_MS

    fun onPlay() {
        isPlaying = true
        firstNotReadyAtMs = UNSET_MS
    }

    fun onPause() {
        isPlaying = false
        firstNotReadyAtMs = UNSET_MS
    }

    fun onBufferHandled() {
        endOfStreamQueued = false
    }

    fun onEndOfStream() {
        endOfStreamQueued = true
    }

    fun onFlush() {
        hasBeenReady = false
        endOfStreamQueued = false
        firstNotReadyAtMs = UNSET_MS
    }

    fun onReset() {
        isPlaying = false
        onFlush()
    }

    fun hasPendingData(delegateHasPendingData: Boolean, nowMs: Long): Boolean {
        if (delegateHasPendingData) {
            hasBeenReady = true
            firstNotReadyAtMs = UNSET_MS
            return true
        }
        if (endOfStreamQueued || !hasBeenReady || !isPlaying) {
            firstNotReadyAtMs = UNSET_MS
            return false
        }
        if (firstNotReadyAtMs == UNSET_MS) {
            firstNotReadyAtMs = nowMs
            return true
        }
        return (nowMs - firstNotReadyAtMs) < gracePeriodMs
    }

    companion object {
        private const val UNSET_MS = -1L
        const val DEFAULT_UNDERRUN_GRACE_MS = 500L
    }
}

internal data class BufferingThrashDecision(
    val shouldResetAudioSink: Boolean,
    val seekPositionMs: Long = 0L
)

/**
 * 纯 JVM 可测的 `STATE_READY ↔ STATE_BUFFERING` 高频抖动兜底检测器：
 * 当已具备充裕缓冲（`bufferedPositionMs > positionMs + 1500ms`）且用户意图播放，
 * 但短窗口内反复在 `STATE_READY` 与 `STATE_BUFFERING` 之间抖动且真实进度停滞时，
 * 说明底层 `AudioTrack` / 音频路由可能已进入异常卡死状态，触发一次带冷却与上限保护的
 * 原位 `seekTo(positionMs)` 以重建 `AudioTrack`。
 */
internal class BufferingThrashDetector(
    private val windowMs: Long = THRASH_WINDOW_MS,
    private val minBufferingTransitions: Int = MIN_BUFFERING_TRANSITIONS,
    private val maxProgressDriftMs: Long = MAX_PROGRESS_DRIFT_MS,
    private val healthyBufferMarginMs: Long = HEALTHY_BUFFER_MARGIN_MS,
    private val maxRecoveriesPerTrack: Int = MAX_RECOVERIES_PER_TRACK
) {
    private var lastTrackUri: String? = null
    private var lastWasReady: Boolean = false
    private var windowStartMs: Long = UNSET_MS
    private var windowAnchorPositionMs: Long = UNSET_MS
    private var bufferingTransitionsInWindow: Int = 0
    private var recoveryCountForTrack: Int = 0
    private var lastRecoveryAtMs: Long = UNSET_MS

    fun reset() {
        lastTrackUri = null
        lastWasReady = false
        clearWindow()
        recoveryCountForTrack = 0
        lastRecoveryAtMs = UNSET_MS
    }

    private fun clearWindow() {
        windowStartMs = UNSET_MS
        windowAnchorPositionMs = UNSET_MS
        bufferingTransitionsInWindow = 0
    }

    fun onStateSample(
        nowMs: Long,
        trackUri: String?,
        playWhenReady: Boolean,
        pausePending: Boolean,
        isReady: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        bufferedPositionMs: Long
    ): BufferingThrashDecision {
        if (trackUri.isNullOrEmpty() || !playWhenReady || pausePending) {
            lastWasReady = false
            clearWindow()
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        if (trackUri != lastTrackUri) {
            lastTrackUri = trackUri
            lastWasReady = isReady
            clearWindow()
            recoveryCountForTrack = 0
            lastRecoveryAtMs = UNSET_MS
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        val droppedToBuffering = lastWasReady && isBuffering
        lastWasReady = isReady

        if (!droppedToBuffering) {
            if (windowAnchorPositionMs != UNSET_MS &&
                positionMs - windowAnchorPositionMs >= maxProgressDriftMs
            ) {
                // 播放进度已经实质向前推进，清空抖动窗口并恢复重建配额
                clearWindow()
                recoveryCountForTrack = 0
            }
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        val safePos = positionMs.coerceAtLeast(0L)
        if (bufferedPositionMs <= safePos + healthyBufferMarginMs) {
            // 缓冲本身不足，属于正常网络重缓冲，不计入 AudioSink 异常抖动
            clearWindow()
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        if (windowStartMs == UNSET_MS ||
            nowMs - windowStartMs > windowMs ||
            abs(safePos - windowAnchorPositionMs) >= maxProgressDriftMs
        ) {
            windowStartMs = nowMs
            windowAnchorPositionMs = safePos
            bufferingTransitionsInWindow = 1
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        bufferingTransitionsInWindow++
        if (bufferingTransitionsInWindow < minBufferingTransitions) {
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        if (recoveryCountForTrack >= maxRecoveriesPerTrack) {
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        val cooldownMs = recoveryCooldownMs(recoveryCountForTrack)
        if (lastRecoveryAtMs != UNSET_MS && nowMs - lastRecoveryAtMs < cooldownMs) {
            return BufferingThrashDecision(shouldResetAudioSink = false)
        }

        recoveryCountForTrack++
        lastRecoveryAtMs = nowMs
        clearWindow()
        return BufferingThrashDecision(
            shouldResetAudioSink = true,
            seekPositionMs = safePos
        )
    }

    private fun recoveryCooldownMs(attempt: Int): Long = when (attempt) {
        0 -> 3_000L
        1 -> 6_000L
        else -> 12_000L
    }

    companion object {
        private const val UNSET_MS = -1L
        const val THRASH_WINDOW_MS = 3_000L
        const val MIN_BUFFERING_TRANSITIONS = 4
        const val MAX_PROGRESS_DRIFT_MS = 1_500L
        const val HEALTHY_BUFFER_MARGIN_MS = 1_500L
        const val MAX_RECOVERIES_PER_TRACK = 3
    }
}
