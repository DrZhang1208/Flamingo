package yos.music.player.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCacheInvalidationTest {

    @Test
    fun neverRecordedIdentityDoesNotForceInvalidation() {
        // 第一次播放还没有比对基准，交给正常的首次提取流程，不强制失效
        assertFalse(RemoteCacheInvalidation.shouldInvalidate(null, RemoteFileIdentity(etag = "abc")))
    }

    @Test
    fun matchingIdentityDoesNotInvalidate() {
        val cached = RemoteFileIdentity(etag = "abc", size = 100L)
        val current = RemoteFileIdentity(etag = "abc", size = 100L)
        assertFalse(RemoteCacheInvalidation.shouldInvalidate(cached, current))
    }

    @Test
    fun changedEtagInvalidates() {
        val cached = RemoteFileIdentity(etag = "abc")
        val current = RemoteFileIdentity(etag = "xyz")
        assertTrue(RemoteCacheInvalidation.shouldInvalidate(cached, current))
    }

    @Test
    fun unknownCurrentIdentityDoesNotInvalidate() {
        // 调用方应该已经用 current.isUnknown 过滤掉请求失败的情况再调用这里，
        // 但即使直接传入未知指纹，matches() 的保守策略也不会触发失效。
        val cached = RemoteFileIdentity(etag = "abc")
        val current = RemoteFileIdentity()
        assertFalse(RemoteCacheInvalidation.shouldInvalidate(cached, current))
    }

    @Test
    fun changedSizeWithoutEtagInvalidates() {
        val cached = RemoteFileIdentity(lastModified = 100L, size = 10L)
        val current = RemoteFileIdentity(lastModified = 100L, size = 20L)
        assertTrue(RemoteCacheInvalidation.shouldInvalidate(cached, current))
    }
}
