package yos.music.player.code.utils.player

/**
 * 「是否已从头连续完整缓存」与尾部后台缓存分块规划的纯逻辑，
 * 独立出来便于单测覆盖边界情况，不依赖 Android 运行时。
 */
object CacheCompletionUtils {
    data class ByteRange(val start: Long, val length: Long) {
        val end: Long get() = start + length
    }

    fun isFullyCached(contentLength: Long, cachedBytesFromStart: Long): Boolean =
        contentLength > 0L && cachedBytesFromStart >= contentLength

    /**
     * 规划尾部后台缓存需要下载的未缓存分块（从文件尾部往前排列）：
     * 1. 跳过已缓存区间，避免重复打开/重下已落盘的分片；
     * 2. 在 [frontBoundary, frontBoundary + frontGuardBytes) 留出前沿保护区，
     *    避开 ExoPlayer 正在持有的 SimpleCache 写锁区间，防止未设 FLAG_BLOCK_ON_CACHE
     *    的后台 CacheDataSource 撞锁后静默绕过缓存直读网络再丢弃，导致死循环消耗流量。
     */
    fun planTailCacheChunks(
        contentLength: Long,
        cachedRanges: List<ByteRange>,
        frontBoundary: Long,
        frontGuardBytes: Long,
        chunkBytes: Long
    ): List<ByteRange> {
        if (contentLength <= 0L || chunkBytes <= 0L) return emptyList()
        val safeFront = frontBoundary.coerceAtLeast(0L)
        val safeGuard = frontGuardBytes.coerceAtLeast(0L)
        val minStart = if (safeFront >= contentLength - safeGuard) contentLength else safeFront + safeGuard
        if (minStart >= contentLength) return emptyList()

        // 裁剪并合并落在 [minStart, contentLength) 内的已缓存区间
        val clipped = cachedRanges.mapNotNull { span ->
            if (span.length <= 0L) return@mapNotNull null
            val s = span.start.coerceAtLeast(minStart)
            val e = span.end.coerceAtMost(contentLength)
            if (e > s) ByteRange(s, e - s) else null
        }.sortedBy { it.start }

        val merged = mutableListOf<ByteRange>()
        for (span in clipped) {
            val last = merged.lastOrNull()
            if (last == null || span.start > last.end) {
                merged.add(span)
            } else if (span.end > last.end) {
                merged[merged.lastIndex] = ByteRange(last.start, span.end - last.start)
            }
        }

        // 求 [minStart, contentLength) 减去已缓存区间的空洞
        val gaps = mutableListOf<ByteRange>()
        var cursor = minStart
        for (span in merged) {
            if (span.start > cursor) {
                gaps.add(ByteRange(cursor, span.start - cursor))
            }
            cursor = maxOf(cursor, span.end)
        }
        if (cursor < contentLength) {
            gaps.add(ByteRange(cursor, contentLength - cursor))
        }

        // 从尾部往前按 chunkBytes 切分
        val chunks = mutableListOf<ByteRange>()
        for (gap in gaps.asReversed()) {
            var end = gap.end
            while (end > gap.start) {
                val start = (end - chunkBytes).coerceAtLeast(gap.start)
                chunks.add(ByteRange(start, end - start))
                end = start
            }
        }
        return chunks
    }
}
