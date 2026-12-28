package yos.music.player.code.utils.player

import androidx.media3.common.Player

/**
 * 持久化播放位置清洗：
 * - 负数归零
 * - 播放器已处于 STATE_ENDED 时归零，避免下次恢复后停在末尾、一点播放就立即跳歌或无法重播
 * - 距曲目结尾不足 [endThresholdMs] 时归零（视为已播完）
 */
internal fun sanitizePersistedPositionMs(
    positionMs: Long,
    durationMs: Long,
    playbackState: Int,
    endThresholdMs: Long = 1000L
): Long {
    if (positionMs <= 0L) return 0L
    if (playbackState == Player.STATE_ENDED) return 0L
    if (durationMs > 0L) {
        val cutoff = (durationMs - endThresholdMs).coerceAtLeast(0L)
        if (positionMs >= cutoff) return 0L
    }
    return positionMs
}

// Moving a paused item to the head may only emit TIMELINE_CHANGED. The old
// slot can contain a second copy of the same URI in the new shuffled order.
internal fun playerMatchesQueuePosition(
    queueSize: Int,
    queueIndex: Int,
    playerSize: Int,
    playerIndex: Int
): Boolean = queueSize == 0 || (playerSize == queueSize && playerIndex == queueIndex)

/**
 * 以本地 ExoPlayer 的当前曲目 URI 为权威基准，解析应持久化的完整曲目对象。
 * 避免在自动切歌瞬间因 UI 状态 [musicPlaying] 尚未经 Handler.post 更新而误存上一首歌。
 */
internal inline fun <T> resolvePersistedTrack(
    playerUri: String?,
    musicPlaying: T?,
    playingList: List<T>?,
    currentIndex: Int,
    fallbackItem: () -> T?,
    uriOf: (T) -> String?
): T? {
    if (playerUri.isNullOrBlank()) return null
    val indexed = playingList?.getOrNull(currentIndex)
    // Session commands and the service timeline can be one callback apart.
    // Never pair the old player position with a newly published queue.
    if (!playingList.isNullOrEmpty() && (indexed == null || uriOf(indexed) != playerUri)) return null
    if (musicPlaying != null && uriOf(musicPlaying) == playerUri) return musicPlaying
    return indexed ?: fallbackItem()?.takeIf { uriOf(it) == playerUri }
}
