package yos.music.player.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFileIdentityTest {

    @Test
    fun sameEtagMatchesRegardlessOfOtherFields() {
        val a = RemoteFileIdentity(etag = "abc", lastModified = 100L, size = 10L)
        val b = RemoteFileIdentity(etag = "abc", lastModified = 999L, size = 999L)
        assertTrue(a.matches(b))
    }

    @Test
    fun differentEtagNeverMatches() {
        val a = RemoteFileIdentity(etag = "abc")
        val b = RemoteFileIdentity(etag = "def")
        assertFalse(a.matches(b))
    }

    @Test
    fun fallsBackToLastModifiedAndSizeWhenNoEtag() {
        val a = RemoteFileIdentity(lastModified = 100L, size = 10L)
        val sameVersion = RemoteFileIdentity(lastModified = 100L, size = 10L)
        val changed = RemoteFileIdentity(lastModified = 200L, size = 10L)
        assertTrue(a.matches(sameVersion))
        assertFalse(a.matches(changed))
    }

    @Test
    fun unknownIdentityOnEitherSideIsConservativelyAMatch() {
        val known = RemoteFileIdentity(etag = "abc")
        val unknown = RemoteFileIdentity()
        assertTrue(known.matches(unknown))
        assertTrue(unknown.matches(known))
        assertTrue(unknown.matches(null))
    }

    @Test
    fun mixedEtagPresenceFallsBackToLastModifiedAndSize() {
        // 一方有 ETag 一方没有（比如服务器中途才开始返回 ETag）：不能武断判定不一致，
        // 退回 lastModified+size 比对。
        val withEtag = RemoteFileIdentity(etag = "abc", lastModified = 100L, size = 10L)
        val withoutEtag = RemoteFileIdentity(lastModified = 100L, size = 10L)
        assertTrue(withEtag.matches(withoutEtag))
    }
}
