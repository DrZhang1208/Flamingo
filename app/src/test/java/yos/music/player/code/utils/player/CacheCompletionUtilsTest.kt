package yos.music.player.code.utils.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import yos.music.player.code.utils.player.CacheCompletionUtils.ByteRange

class CacheCompletionUtilsTest {

    @Test
    fun exactlyEqualLengthIsFullyCached() {
        assertTrue(CacheCompletionUtils.isFullyCached(contentLength = 100L, cachedBytesFromStart = 100L))
    }

    @Test
    fun moreCachedThanContentLengthIsFullyCached() {
        // 边界：理论上不应多缓存，但防御性地不因为"多一点"而判定未完成
        assertTrue(CacheCompletionUtils.isFullyCached(contentLength = 100L, cachedBytesFromStart = 101L))
    }

    @Test
    fun lessCachedThanContentLengthIsNotFullyCached() {
        assertFalse(CacheCompletionUtils.isFullyCached(contentLength = 100L, cachedBytesFromStart = 99L))
    }

    @Test
    fun unknownContentLengthIsNeverFullyCached() {
        assertFalse(CacheCompletionUtils.isFullyCached(contentLength = -1L, cachedBytesFromStart = 0L))
        assertFalse(CacheCompletionUtils.isFullyCached(contentLength = 0L, cachedBytesFromStart = 0L))
    }

    @Test
    fun zeroCachedBytesIsNotFullyCached() {
        assertFalse(CacheCompletionUtils.isFullyCached(contentLength = 100L, cachedBytesFromStart = 0L))
    }

    @Test
    fun tailPlanSkipsFrontGuardAndCachedSpansFromTailToFront() {
        // 20MB 文件，前 2MB 已缓存，5MB 前沿保护区 -> 仅规划 [7MB, 20MB)
        // 其中 [14MB, 17MB) 已缓存 -> 仅下载 [17MB, 20MB) 和 [7MB, 14MB)
        val mb = 1024L * 1024L
        val chunks = CacheCompletionUtils.planTailCacheChunks(
            contentLength = 20 * mb,
            cachedRanges = listOf(ByteRange(0, 2 * mb), ByteRange(14 * mb, 3 * mb)),
            frontBoundary = 2 * mb,
            frontGuardBytes = 5 * mb,
            chunkBytes = 3 * mb
        )
        assertEquals(
            listOf(
                ByteRange(17 * mb, 3 * mb),
                ByteRange(11 * mb, 3 * mb),
                ByteRange(8 * mb, 3 * mb),
                ByteRange(7 * mb, 1 * mb)
            ),
            chunks
        )
    }

    @Test
    fun tailPlanReturnsEmptyOnceTailOutsideGuardIsCached() {
        val mb = 1024L * 1024L
        val chunks = CacheCompletionUtils.planTailCacheChunks(
            contentLength = 20 * mb,
            cachedRanges = listOf(ByteRange(0, 2 * mb), ByteRange(7 * mb, 13 * mb)),
            frontBoundary = 2 * mb,
            frontGuardBytes = 5 * mb,
            chunkBytes = 2 * mb
        )
        assertTrue(chunks.isEmpty())
    }

    @Test
    fun tailPlanReturnsEmptyWhenFileFitsInsideFrontGuard() {
        val mb = 1024L * 1024L
        val chunks = CacheCompletionUtils.planTailCacheChunks(
            contentLength = 4 * mb,
            cachedRanges = listOf(ByteRange(0, 1 * mb)),
            frontBoundary = 1 * mb,
            frontGuardBytes = 5 * mb,
            chunkBytes = 1 * mb
        )
        assertTrue(chunks.isEmpty())
    }
}
