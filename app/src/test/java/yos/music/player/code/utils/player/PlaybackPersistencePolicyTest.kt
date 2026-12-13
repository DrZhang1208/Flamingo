package yos.music.player.code.utils.player

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackPersistencePolicyTest {

    private data class FakeTrack(val uri: String, val title: String, val artist: String = "")

    @Test
    fun `sanitizePersistedPositionMs keeps mid-track position`() {
        assertEquals(
            45_000L,
            sanitizePersistedPositionMs(45_000L, 180_000L, Player.STATE_READY)
        )
    }

    @Test
    fun `sanitizePersistedPositionMs resets ended state to zero`() {
        assertEquals(
            0L,
            sanitizePersistedPositionMs(180_000L, 180_000L, Player.STATE_ENDED)
        )
    }

    @Test
    fun `sanitizePersistedPositionMs resets near-end position to zero`() {
        assertEquals(
            0L,
            sanitizePersistedPositionMs(179_200L, 180_000L, Player.STATE_READY)
        )
        assertEquals(
            0L,
            sanitizePersistedPositionMs(180_500L, 180_000L, Player.STATE_READY)
        )
    }

    @Test
    fun `sanitizePersistedPositionMs handles negative and unknown duration`() {
        assertEquals(0L, sanitizePersistedPositionMs(-500L, 180_000L, Player.STATE_READY))
        assertEquals(12_000L, sanitizePersistedPositionMs(12_000L, 0L, Player.STATE_READY))
        assertEquals(12_000L, sanitizePersistedPositionMs(12_000L, -1L, Player.STATE_READY))
    }

    @Test
    fun `resolvePersistedTrack prefers player uri over stale musicPlaying`() {
        val songA = FakeTrack("file:///a.flac", "A")
        val songB = FakeTrack("file:///b.flac", "B")
        val fallbackB = FakeTrack("file:///b.flac", "B-fallback")

        // Auto transition just happened: player is on B while musicPlaying is still A.
        val resolved = resolvePersistedTrack(
            playerUri = "file:///b.flac",
            musicPlaying = songA,
            playingList = listOf(songA, songB),
            fallbackItem = fallbackB,
            uriOf = { it.uri }
        )
        assertEquals(songB, resolved)
    }

    @Test
    fun `resolvePersistedTrack prefers enriched musicPlaying when uris match`() {
        val listB = FakeTrack("file:///b.flac", "B")
        val enrichedB = listB.copy(artist = "Artist B")

        val resolved = resolvePersistedTrack(
            playerUri = "file:///b.flac",
            musicPlaying = enrichedB,
            playingList = listOf(listB),
            fallbackItem = listB,
            uriOf = { it.uri }
        )
        assertEquals(enrichedB, resolved)
    }

    @Test
    fun `resolvePersistedTrack falls back when not in list and returns null when player has no uri`() {
        val fallback = FakeTrack("file:///c.flac", "C")
        assertEquals(
            fallback,
            resolvePersistedTrack("file:///c.flac", null, emptyList(), fallback) { it.uri }
        )
        assertNull(resolvePersistedTrack(null, fallback, listOf(fallback), fallback) { it.uri })
    }
}
