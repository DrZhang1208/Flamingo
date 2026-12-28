package yos.music.player.data.libraries

/**
 * Library updates publish new list instances. Keep each source and its result
 * together so a late worker can evict a hit but never serve another library's rows.
 */
internal object LibraryIndexCache {
    private class Catalog<T, M>(
        val source: List<YosMediaItem>,
        val index: LibrarySortIndex<T, M>,
        val byName: Map<String, T>
    )

    private class SongOrder(
        val source: List<YosMediaItem>,
        val mode: Int,
        val descending: Boolean,
        val countVersion: Long,
        val rows: List<YosMediaItem>
    )

    @Volatile private var albums: Catalog<AlbumLibraryEntry, AlbumSort>? = null
    @Volatile private var artists: Catalog<ArtistLibraryEntry, ArtistSort>? = null
    @Volatile private var order: SongOrder? = null

    fun peekAlbumIndex(songs: List<YosMediaItem>) = albums?.takeIf { it.source === songs }?.index

    fun peekArtistIndex(songs: List<YosMediaItem>) = artists?.takeIf { it.source === songs }?.index

    fun peekAlbums(songs: List<YosMediaItem>) = albums?.takeIf { it.source === songs }?.byName

    fun peekArtists(songs: List<YosMediaItem>) = artists?.takeIf { it.source === songs }?.byName

    fun getOrComputeAlbumIndex(songs: List<YosMediaItem>): LibrarySortIndex<AlbumLibraryEntry, AlbumSort> {
        peekAlbumIndex(songs)?.let { return it }
        val entries = albumLibraryEntries(songs)
        val index = LibrarySortIndex(entries, AlbumSort.entries, ::sortAlbums)
        albums = Catalog(songs, index, entries.associateBy { it.name })
        return index
    }

    fun getOrComputeArtistIndex(songs: List<YosMediaItem>): LibrarySortIndex<ArtistLibraryEntry, ArtistSort> {
        peekArtistIndex(songs)?.let { return it }
        val entries = artistLibraryEntries(songs)
        val index = LibrarySortIndex(entries, ArtistSort.entries, ::sortArtists)
        artists = Catalog(songs, index, entries.associateBy { it.name })
        return index
    }

    fun peekSortedSongs(
        songs: List<YosMediaItem>,
        sortMode: Int,
        descending: Boolean,
        countVersion: Long = 0
    ): List<YosMediaItem>? = order?.takeIf {
        it.source === songs && it.mode == sortMode && it.descending == descending &&
            it.countVersion == countVersion
    }?.rows

    fun putSortedSongs(
        songs: List<YosMediaItem>,
        sortMode: Int,
        descending: Boolean,
        sorted: List<YosMediaItem>,
        countVersion: Long = 0
    ) {
        order = SongOrder(songs, sortMode, descending, countVersion, sorted)
    }

    fun clear() {
        albums = null
        artists = null
        order = null
    }
}
