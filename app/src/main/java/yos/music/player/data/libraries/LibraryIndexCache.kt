package yos.music.player.data.libraries

/**
 * Lightweight, thread-safe process cache for precomputed library sort indices.
 *
 * When NavHost pops back to [yos.music.player.ui.pages.library.albums.LocalAlbums],
 * [yos.music.player.ui.pages.library.artists.LocalArtists], or
 * [yos.music.player.ui.pages.library.NormalMusic], Compose recreates their composable
 * state on frame 0 of the pop transition. Peeking this cache gives frame 0 the exact
 * already-sorted list immediately, eliminating blank frames and mid-transition Pinyin
 * re-sort hitches while keeping full background recomputation whenever the song list changes.
 */
internal object LibraryIndexCache {

    private data class SongsFingerprint(
        val identityHash: Int,
        val size: Int,
        val firstUri: String?,
        val lastUri: String?
    )

    private data class SortedSongsKey(
        val fingerprint: SongsFingerprint,
        val sortMode: Int,
        val descending: Boolean
    )

    private val lock = Any()

    @Volatile
    private var albumFingerprint: SongsFingerprint? = null
    @Volatile
    private var albumIndex: LibrarySortIndex<AlbumLibraryEntry, AlbumSort>? = null

    @Volatile
    private var artistFingerprint: SongsFingerprint? = null
    @Volatile
    private var artistIndex: LibrarySortIndex<ArtistLibraryEntry, ArtistSort>? = null

    @Volatile
    private var sortedSongsKey: SortedSongsKey? = null
    @Volatile
    private var sortedSongsResult: List<YosMediaItem>? = null

    private fun fingerprintOf(songs: List<YosMediaItem>): SongsFingerprint =
        SongsFingerprint(
            identityHash = System.identityHashCode(songs),
            size = songs.size,
            firstUri = songs.firstOrNull()?.uri?.toString(),
            lastUri = songs.lastOrNull()?.uri?.toString()
        )

    fun peekAlbumIndex(songs: List<YosMediaItem>): LibrarySortIndex<AlbumLibraryEntry, AlbumSort>? {
        val fp = fingerprintOf(songs)
        return if (albumFingerprint == fp) albumIndex else null
    }

    fun getOrComputeAlbumIndex(songs: List<YosMediaItem>): LibrarySortIndex<AlbumLibraryEntry, AlbumSort> {
        val fp = fingerprintOf(songs)
        if (albumFingerprint == fp) {
            albumIndex?.let { return it }
        }
        val computed = LibrarySortIndex(albumLibraryEntries(songs), AlbumSort.entries, ::sortAlbums)
        synchronized(lock) {
            albumFingerprint = fp
            albumIndex = computed
        }
        return computed
    }

    fun peekArtistIndex(songs: List<YosMediaItem>): LibrarySortIndex<ArtistLibraryEntry, ArtistSort>? {
        val fp = fingerprintOf(songs)
        return if (artistFingerprint == fp) artistIndex else null
    }

    fun getOrComputeArtistIndex(songs: List<YosMediaItem>): LibrarySortIndex<ArtistLibraryEntry, ArtistSort> {
        val fp = fingerprintOf(songs)
        if (artistFingerprint == fp) {
            artistIndex?.let { return it }
        }
        val computed = LibrarySortIndex(artistLibraryEntries(songs), ArtistSort.entries, ::sortArtists)
        synchronized(lock) {
            artistFingerprint = fp
            artistIndex = computed
        }
        return computed
    }

    fun peekSortedSongs(
        songs: List<YosMediaItem>,
        sortMode: Int,
        descending: Boolean
    ): List<YosMediaItem>? {
        val key = SortedSongsKey(fingerprintOf(songs), sortMode, descending)
        return if (sortedSongsKey == key) sortedSongsResult else null
    }

    fun putSortedSongs(
        songs: List<YosMediaItem>,
        sortMode: Int,
        descending: Boolean,
        sorted: List<YosMediaItem>
    ) {
        val key = SortedSongsKey(fingerprintOf(songs), sortMode, descending)
        synchronized(lock) {
            sortedSongsKey = key
            sortedSongsResult = sorted
        }
    }

    fun clear() {
        synchronized(lock) {
            albumFingerprint = null
            albumIndex = null
            artistFingerprint = null
            artistIndex = null
            sortedSongsKey = null
            sortedSongsResult = null
        }
    }
}
