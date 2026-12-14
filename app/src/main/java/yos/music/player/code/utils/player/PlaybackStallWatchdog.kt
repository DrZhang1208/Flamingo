package yos.music.player.code.utils.player

import kotlin.math.abs

internal enum class PlaybackStallAction {
    NONE,
    ENTER_STALLED,
    RECOVER_STREAM,
    RECOVERED
}

internal data class PlaybackStallDecision(
    val action: PlaybackStallAction,
    val isStalled: Boolean,
    val seekPositionMs: Long = 0L
)

/**
 * 纯 JVM 可测的远程卡死看门狗：
 * 打破 Media3 1.4.0 在高延迟/蓝牙路由下 `AudioTrackPositionTracker.hasPendingData()`
 * 误判导致长期滞留在 `STATE_READY (isPlaying=true)` 却无声卡死的僵尸态，
 * 及时显示缓冲态并暂停后台尾部扫荡，必要时受退避冷却保护触发网络重建与重连。
 */
internal class PlaybackStallWatchdog {

    private var lastUri: String? = null
    private var anchorPositionMs: Long = -1L
    private var stalledSinceMs: Long = -1L
    private var isStalled: Boolean = false
    private var recoveryAttempt: Int = 0
    private var lastRecoveryAtMs: Long = 0L

    fun reset() {
        lastUri = null
        anchorPositionMs = -1L
        stalledSinceMs = -1L
        isStalled = false
        recoveryAttempt = 0
        lastRecoveryAtMs = 0L
    }

    fun onTick(
        nowMs: Long,
        trackUri: String?,
        isRemote: Boolean,
        shouldMonitor: Boolean,
        positionMs: Long,
        bufferedPositionMs: Long,
        isLoading: Boolean
    ): PlaybackStallDecision {
        if (!isRemote || trackUri.isNullOrEmpty() || !shouldMonitor) {
            val wasStalled = isStalled
            reset()
            return PlaybackStallDecision(
                action = if (wasStalled) PlaybackStallAction.RECOVERED else PlaybackStallAction.NONE,
                isStalled = false
            )
        }

        if (trackUri != lastUri || anchorPositionMs < 0L) {
            lastUri = trackUri
            anchorPositionMs = positionMs
            stalledSinceMs = nowMs
            recoveryAttempt = 0
            lastRecoveryAtMs = 0L
            isStalled = false
            return PlaybackStallDecision(
                action = PlaybackStallAction.NONE,
                isStalled = false,
                seekPositionMs = positionMs.coerceAtLeast(0L)
            )
        }

        if (abs(positionMs - anchorPositionMs) >= POSITION_PROGRESS_EPSILON_MS) {
            val wasStalled = isStalled
            anchorPositionMs = positionMs
            stalledSinceMs = nowMs
            recoveryAttempt = 0
            isStalled = false
            return PlaybackStallDecision(
                action = if (wasStalled) PlaybackStallAction.RECOVERED else PlaybackStallAction.NONE,
                isStalled = false,
                seekPositionMs = positionMs.coerceAtLeast(0L)
            )
        }

        // 仅在仍在加载或前置缓冲已几乎见底时才判定为欠载卡死，避免误伤本地充裕缓冲场景
        if (!isLoading && bufferedPositionMs > positionMs + BUFFER_LOW_MARGIN_MS) {
            val wasStalled = isStalled
            stalledSinceMs = nowMs
            isStalled = false
            return PlaybackStallDecision(
                action = if (wasStalled) PlaybackStallAction.RECOVERED else PlaybackStallAction.NONE,
                isStalled = false,
                seekPositionMs = positionMs.coerceAtLeast(0L)
            )
        }

        val stalledMs = (nowMs - stalledSinceMs).coerceAtLeast(0L)
        val cooldown = recoveryCooldownMs(recoveryAttempt)
        if (stalledMs >= STALL_RECOVER_MS && (lastRecoveryAtMs == 0L || nowMs - lastRecoveryAtMs >= cooldown)) {
            isStalled = true
            lastRecoveryAtMs = nowMs
            recoveryAttempt++
            return PlaybackStallDecision(
                action = PlaybackStallAction.RECOVER_STREAM,
                isStalled = true,
                seekPositionMs = positionMs.coerceAtLeast(0L)
            )
        }

        if (stalledMs >= STALL_INDICATE_MS && !isStalled) {
            isStalled = true
            return PlaybackStallDecision(
                action = PlaybackStallAction.ENTER_STALLED,
                isStalled = true,
                seekPositionMs = positionMs.coerceAtLeast(0L)
            )
        }

        return PlaybackStallDecision(
            action = PlaybackStallAction.NONE,
            isStalled = isStalled,
            seekPositionMs = positionMs.coerceAtLeast(0L)
        )
    }

    private fun recoveryCooldownMs(attempt: Int): Long = when (attempt) {
        0 -> 5_000L
        1 -> 8_000L
        2 -> 12_000L
        else -> 15_000L
    }

    companion object {
        const val POSITION_PROGRESS_EPSILON_MS = 50L
        const val BUFFER_LOW_MARGIN_MS = 1_500L
        const val STALL_INDICATE_MS = 1_500L
        const val STALL_RECOVER_MS = 5_500L
    }
}
