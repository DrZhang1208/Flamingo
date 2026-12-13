package yos.music.player.code.datasource

import androidx.media3.common.C
import org.junit.Assert.*
import org.junit.Test

class CacheRoutingTest {
    @Test fun remoteSchemesRouteThroughThePlaybackCache() {
        assertTrue(shouldRouteToPlaybackCache("webdav://nas/music/a.flac", "webdav"))
        assertTrue(shouldRouteToPlaybackCache("https://example.com/a.mp3", "https"))
        assertTrue(shouldRouteToPlaybackCache("http://example.com/a.mp3", "http"))
        assertTrue(shouldRouteToPlaybackCache("webdav://nas/music/a.flac", null))
    }

    @Test fun localSourcesReadDirectlyAndNeverTouchTheCache() {
        assertFalse(shouldRouteToPlaybackCache("content://media/external/audio/1", "content"))
        assertFalse(shouldRouteToPlaybackCache("file:///storage/a.mp3", "file"))
        assertFalse(shouldRouteToPlaybackCache("/storage/a.mp3", null))
    }

    @Test fun parsesTotalLengthFromContentRangeHeader() {
        assertEquals(
            31457280L,
            parseTotalLengthFromContentRange(mapOf("Content-Range" to listOf("bytes 0-2097151/31457280")))
        )
        assertEquals(
            123456L,
            parseTotalLengthFromContentRange(mapOf("content-range" to listOf("bytes 0-1023/123456")))
        )
        assertEquals(
            C.LENGTH_UNSET.toLong(),
            parseTotalLengthFromContentRange(mapOf("Content-Range" to listOf("bytes 0-1023/*")))
        )
        assertEquals(
            C.LENGTH_UNSET.toLong(),
            parseTotalLengthFromContentRange(emptyMap())
        )
    }
}
