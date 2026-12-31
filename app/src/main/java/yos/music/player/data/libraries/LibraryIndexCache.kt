package yos.music.player.data.libraries

import android.net.Uri
import yos.music.player.code.utils.player.RadioCatalog
import yos.music.player.code.utils.player.buildRadioCatalog
import yos.music.player.ui.pages.library.buildComposerGroups
import yos.music.player.ui.pages.library.buildDecadeGroups
import yos.music.player.ui.pages.library.buildGenreGroups
import yos.music.player.ui.widgets.basic.prewarmAlphabetIndexMap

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

    private class ArtistCoverCache(
        val source: List<YosMediaItem>,
        val countVersion: Long,
        val covers: Map<String, Uri>
    )

    private class AlbumCoverCache(
        val source: List<YosMediaItem>,
        val covers: Map<String, Uri>
    )

    private class RadioCatalogCache(
        val source: List<YosMediaItem>,
        val favorites: List<YosMediaItem>,
        val topArtistScores: Map<String, Int>,
        val countVersion: Long,
        val catalog: RadioCatalog
    )

    @Volatile private var albums: Catalog<AlbumLibraryEntry, AlbumSort>? = null
    @Volatile private var artists: Catalog<ArtistLibraryEntry, ArtistSort>? = null
    @Volatile private var order: SongOrder? = null
    @Volatile private var artistCovers: ArtistCoverCache? = null
    @Volatile private var albumCovers: AlbumCoverCache? = null
    @Volatile private var radioCatalog: RadioCatalogCache? = null

    fun peekAlbumIndex(songs: List<YosMediaItem>) = albums?.takeIf { it.source === songs }?.index

    fun peekArtistIndex(songs: List<YosMediaItem>) = artists?.takeIf { it.source === songs }?.index

    fun peekAlbums(songs: List<YosMediaItem>) = albums?.takeIf { it.source === songs }?.byName

    fun peekArtists(songs: List<YosMediaItem>) = artists?.takeIf { it.source === songs }?.byName

    fun peekArtistCovers(songs: List<YosMediaItem>): Map<String, Uri>? =
        artistCovers?.takeIf { it.source === songs }?.covers

    fun peekAlbumCovers(songs: List<YosMediaItem>): Map<String, Uri>? =
        albumCovers?.takeIf { it.source === songs }?.covers

    /**
     * Single source of truth for every artist's avatar across the app:
     * picks the non-null cover from the track with the highest all-time play count,
     * tie-broken by first encounter order (matching ArtistInfo and RadioEngine).
     */
    fun canonicalArtistCovers(
        songs: List<YosMediaItem>,
        playCounts: Map<String, Int>,
        countVersion: Long
    ): Map<String, Uri> {
        artistCovers?.takeIf { it.source === songs && it.countVersion == countVersion }?.let { return it.covers }
        val result = HashMap<String, Uri>()
        val bestPlays = HashMap<String, Int>()
        for (song in songs) {
            val thumb = song.thumb ?: continue
            val plays = song.uri?.toString()?.let { playCounts[it] } ?: 0
            for (artist in song.artistsList ?: defaultArtists) {
                val prev = bestPlays[artist]
                if (prev == null || plays > prev) {
                    bestPlays[artist] = plays
                    result[artist] = thumb
                }
            }
        }
        artistCovers = ArtistCoverCache(songs, countVersion, result)
        return result
    }

    fun getOrComputeArtistCovers(songs: List<YosMediaItem>): Map<String, Uri> {
        val version = MusicLibrary.playCountVersion
        artistCovers?.takeIf { it.source === songs && it.countVersion == version }?.let { return it.covers }
        return canonicalArtistCovers(songs, MusicLibrary.getPlayCountSnapshot(), version)
    }

    fun canonicalAlbumCovers(songs: List<YosMediaItem>): Map<String, Uri> {
        albumCovers?.takeIf { it.source === songs }?.let { return it.covers }
        val result = HashMap<String, Uri>()
        for (song in songs) {
            val thumb = song.thumb ?: continue
            val album = song.album ?: defaultAlbum
            if (!result.containsKey(album)) {
                result[album] = thumb
            }
        }
        albumCovers = AlbumCoverCache(songs, result)
        return result
    }

    fun peekRadioCatalog(
        songs: List<YosMediaItem>,
        favorites: List<YosMediaItem>,
        topArtistScores: Map<String, Int>,
        countVersion: Long
    ): RadioCatalog? = radioCatalog?.takeIf {
        it.source === songs && it.favorites === favorites &&
            it.countVersion == countVersion && it.topArtistScores == topArtistScores
    }?.catalog

    fun getOrComputeRadioCatalog(
        songs: List<YosMediaItem>,
        favorites: List<YosMediaItem>,
        topArtistScores: Map<String, Int>,
        countVersion: Long
    ): RadioCatalog {
        peekRadioCatalog(songs, favorites, topArtistScores, countVersion)?.let { return it }
        val built = buildRadioCatalog(
            songs = songs,
            favorites = favorites,
            topArtistScores = topArtistScores,
            playCounts = MusicLibrary.getPlayCountSnapshot()
        )
        radioCatalog = RadioCatalogCache(songs, favorites, topArtistScores, countVersion, built)
        return built
    }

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
        artistCovers = null
        albumCovers = null
        radioCatalog = null
    }

    /**
     * Populates song/album/artist sort indexes, pinyin alphabet index maps,
     * canonical artist covers, and raw category groups on a background thread
     * after startup so the first visit to any library list renders immediately.
     */
    fun prewarmForStartup(
        songs: List<YosMediaItem>,
        songSort: Int,
        songDesc: Boolean,
        albumSort: Int,
        albumDesc: Boolean,
        artistSort: Int,
        artistDesc: Boolean,
        playCounts: Map<String, Int>? = null,
        playCountVersion: Long? = null
    ) {
        if (songs.isEmpty()) return
        val songMode = SettingsLibrary.SongSortEnum.entries.getOrElse(songSort) {
            SettingsLibrary.SongSortEnum.MUSIC_TITLE
        }
        val effectiveCountVersion = playCountVersion ?: if (songMode == SettingsLibrary.SongSortEnum.PLAY_COUNT) {
            MusicLibrary.playCountVersion
        } else 0L
        val songCountVersion = if (songMode == SettingsLibrary.SongSortEnum.PLAY_COUNT) effectiveCountVersion else 0L
        val sortedSongs = peekSortedSongs(songs, songSort, songDesc, songCountVersion) ?: run {
            val counts = if (songMode == SettingsLibrary.SongSortEnum.PLAY_COUNT) {
                playCounts ?: MusicLibrary.getPlayCountSnapshot()
            } else emptyMap()
            sortSongs(songs, songMode, songDesc, counts).also {
                putSortedSongs(songs, songSort, songDesc, it, songCountVersion)
            }
        }
        if (songMode == SettingsLibrary.SongSortEnum.MUSIC_TITLE ||
            songMode == SettingsLibrary.SongSortEnum.ARTIST_NAME ||
            songMode == SettingsLibrary.SongSortEnum.MUSIC_ALBUM
        ) {
            prewarmAlphabetIndexMap(sortedSongs, keySalt = songSort) { song ->
                when (songMode) {
                    SettingsLibrary.SongSortEnum.ARTIST_NAME -> song.artists
                    SettingsLibrary.SongSortEnum.MUSIC_ALBUM -> song.album
                    else -> song.title
                }
            }
        }

        if (playCounts != null && playCountVersion != null) {
            canonicalArtistCovers(songs, playCounts, playCountVersion)
        } else {
            getOrComputeArtistCovers(songs)
        }

        val albumMode = AlbumSort.entries.getOrElse(albumSort) { AlbumSort.NAME }
        getOrComputeAlbumIndex(songs).ordered(albumMode, albumDesc)

        val artistMode = ArtistSort.entries.getOrElse(artistSort) { ArtistSort.NAME }
        val orderedArtists = getOrComputeArtistIndex(songs).ordered(artistMode, artistDesc)
        if (artistMode == ArtistSort.NAME) {
            prewarmAlphabetIndexMap(orderedArtists) { it.name }
        }

        buildGenreGroups(songs)
        buildDecadeGroups(songs)
        buildComposerGroups(songs)
    }
}
