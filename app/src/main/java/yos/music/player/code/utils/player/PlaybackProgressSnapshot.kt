package yos.music.player.code.utils.player

import yos.music.player.data.remote.RemoteUri

// Downloads keep the original library URI, but playback reads the local file.
internal fun playbackBufferKey(trackKey: String?, completedUris: Set<String>): String? =
    trackKey?.takeIf { it !in completedUris && RemoteUri.parseServerId(it) != null }

internal data class PlaybackProgressSnapshot(
    val positionMs: Long,
    val durationMs: Long,
    val bufferedPositionMs: Long = 0L
)

/** A real zero is authoritative; only an absent player may use the startup preview. */
internal fun playbackProgressSnapshot(
    playerPositionMs: Long?,
    playerDurationMs: Long?,
    savedPositionMs: Long,
    songDurationMs: Long,
    playerBufferedPositionMs: Long? = null
): PlaybackProgressSnapshot {
    val duration = playerDurationMs?.takeIf { it > 0L } ?: songDurationMs.coerceAtLeast(0L)
    val position = (playerPositionMs ?: savedPositionMs).coerceAtLeast(0L)
    val boundedPosition = if (duration > 0L) position.coerceAtMost(duration) else position
    // 没有播放器（如恢复态预览）时无缓冲信息可言，退化为与播放位置一致，
    // 缓冲层与播放填充重合、不额外绘制，视觉上等价于「没有缓冲条」
    val buffered = (playerBufferedPositionMs ?: boundedPosition).coerceAtLeast(boundedPosition)
    val boundedBuffered = if (duration > 0L) buffered.coerceAtMost(duration) else buffered
    return PlaybackProgressSnapshot(boundedPosition, duration, boundedBuffered)
}
