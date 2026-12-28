package yos.music.player.data.libraries

import com.github.promeg.pinyinhelper.Pinyin
import java.util.Locale
import yos.music.player.data.libraries.SettingsLibrary.SongSortEnum

internal enum class ArtistSort { NAME, SONG_COUNT, ALBUM_COUNT }
internal enum class AlbumSort { NAME, YEAR, UPDATED, ARTIST, TRACK_COUNT }

internal data class ArtistLibraryEntry(val name: String, val songs: List<YosMediaItem>) {
    val albumCount = if (songs.size <= 1) songs.size else songs.mapTo(HashSet()) { it.album ?: defaultAlbum }.size
    val sortName = libraryNameKey(name)
}

internal data class AlbumLibraryEntry(val name: String, val songs: List<YosMediaItem>) {
    val sortName = libraryNameKey(name)
    val year = if (songs.size == 1) {
        (songs[0].releaseYear ?: songs[0].recordingYear)?.takeIf { it > 0 }
    } else songs.asSequence().mapNotNull { it.releaseYear ?: it.recordingYear }.filter { it > 0 }
        .groupingBy { it }.eachCount().entries
        .minWithOrNull(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })?.key
    val updated = songs.maxOfOrNull {
        normalizedDate(it.modifiedDate?.takeIf { date -> date > 0 } ?: it.addDate)
    }?.takeIf { it > 0 }
    // Parsing every artist and transliterating every name is only needed for artist order.
    val sortArtist by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val albumArtist = if (songs.size == 1) {
            songs[0].albumArtists?.trim()?.takeIf(String::isNotEmpty)
        } else songs.asSequence().mapNotNull { it.albumArtists?.trim()?.takeIf(String::isNotEmpty) }
            .groupingBy { it }.eachCount().entries
            .minWithOrNull(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { libraryNameKey(it.key) })?.key
        albumArtist?.let(::libraryNameKey) ?: if (songs.size == 1) {
            (songs[0].artistsList ?: defaultArtists).minOfOrNull(::libraryNameKey).orEmpty()
        } else songs.asSequence().flatMap { it.artistsList ?: defaultArtists }.minOfOrNull(::libraryNameKey).orEmpty()
    }
}

internal fun libraryNameKey(name: String): String {
    if (name.all { it.code < 128 }) return name.lowercase(Locale.ROOT)
    return buildString(name.length) {
        for (ch in name) if (ch.code < 128) append(ch) else append(Pinyin.toPinyin(ch))
    }.lowercase(Locale.ROOT)
}

// MediaStore stores seconds, remote mounts can store milliseconds.
private fun normalizedDate(value: Long?): Long = when {
    value == null || value <= 0 -> 0
    value < 100_000_000_000L -> value * 1000L
    else -> value
}

internal fun sortSongs(
    source: List<YosMediaItem>,
    mode: SongSortEnum,
    descending: Boolean,
    playCounts: Map<String, Int> = emptyMap()
): List<YosMediaItem> {
    if (source.size < 2) return source
    return when (mode) {
        SongSortEnum.ORIGINAL_ORDER -> if (descending) source.asReversed() else source
        SongSortEnum.MUSIC_TITLE -> source.orderByInitial(descending) { (it.title ?: defaultTitle).firstOrNull() }
        SongSortEnum.ARTIST_NAME -> source.orderByInitial(descending) {
            (it.artists ?: defaultArtistsName).firstArtistInitial()
        }
        SongSortEnum.MUSIC_ALBUM -> source.orderByInitial(descending) { it.album?.firstOrNull() }
        SongSortEnum.MUSIC_DURATION -> source.orderByKey(descending) { it.duration }
        SongSortEnum.MODIFIED_DATE -> source.orderByKey(descending) { normalizedDate(it.modifiedDate) }
        SongSortEnum.MUSIC_ADD_DATE -> source.orderByKey(descending) { normalizedDate(it.addDate) }
        SongSortEnum.PLAY_COUNT -> source.orderByKey(descending) { playCounts[it.uri?.toString()] ?: 0 }
    }
}

private val asciiInitials = Array(128) { it.toChar().toString() }

// The song and downloads pages group by the pinyin of the first character, reversing
// the whole sequence for descending order. Only the distinct group keys need sorting.
private inline fun List<YosMediaItem>.orderByInitial(
    descending: Boolean,
    firstChar: (YosMediaItem) -> Char?
): List<YosMediaItem> {
    val groups = HashMap<String, MutableList<YosMediaItem>>()
    var previous = ""
    var ordered = true
    for (song in this) {
        val initial = firstChar(song) ?: ' '
        val key = asciiInitials.getOrNull(initial.code) ?: Pinyin.toPinyin(initial)
        if (ordered && key < previous) ordered = false
        previous = key
        groups.getOrPut(key) { ArrayList() }.add(song)
    }
    val sorted = if (ordered) this else ArrayList<YosMediaItem>(size).apply {
        for (key in groups.keys.sorted()) addAll(groups.getValue(key))
    }
    return if (descending) sorted.asReversed() else sorted
}

// Artist detail has always used the entire title.
internal fun sortArtistTracks(source: List<YosMediaItem>): List<YosMediaItem> =
    source.orderByKey(descending = false) { song ->
        val title = song.title ?: defaultTitle
        if (title.all { it.code < 128 }) title else buildString(title.length * 2) {
            for (ch in title) append(Pinyin.toPinyin(ch))
        }
    }

// Compute expensive keys once, preserve source order on ties, and reuse already ordered sources.
private inline fun <K : Comparable<K>> List<YosMediaItem>.orderByKey(
    descending: Boolean,
    key: (YosMediaItem) -> K
): List<YosMediaItem> {
    val keyed = mapTo(ArrayList(size)) { key(it) to it }
    val comparator: Comparator<Pair<K, YosMediaItem>> = if (descending) compareByDescending { it.first }
        else compareBy { it.first }
    for (i in 1 until keyed.size) {
        if (comparator.compare(keyed[i - 1], keyed[i]) > 0) {
            keyed.sortWith(comparator)
            return keyed.map { it.second }
        }
    }
    return this
}

internal fun artistLibraryEntries(songs: List<YosMediaItem>): List<ArtistLibraryEntry> {
    val groups = linkedMapOf<String, MutableList<YosMediaItem>>()
    songs.forEach { song ->
        val artists = song.artistsList ?: defaultArtists
        val names = if (artists.size <= 1) artists else artists.distinct()
        for (artist in names) groups.getOrPut(artist) { mutableListOf() }.add(song)
    }
    return groups.map { (name, tracks) -> ArtistLibraryEntry(name, tracks) }
}

internal fun albumLibraryEntries(songs: List<YosMediaItem>): List<AlbumLibraryEntry> =
    songs.groupBy { it.album ?: defaultAlbum }.map { (name, tracks) -> AlbumLibraryEntry(name, tracks) }

internal fun sortArtists(entries: List<ArtistLibraryEntry>, mode: ArtistSort, descending: Boolean): List<ArtistLibraryEntry> =
    entries.sortedIfNeeded { a, b ->
        val primary = when (mode) {
            ArtistSort.NAME -> a.sortName.compareTo(b.sortName)
            ArtistSort.SONG_COUNT -> a.songs.size.compareTo(b.songs.size)
            ArtistSort.ALBUM_COUNT -> a.albumCount.compareTo(b.albumCount)
        }
        if (primary != 0) {
            if (descending) -primary else primary
        } else compareNames(a.sortName, b.sortName, a.name, b.name)
    }

/** Unknown dates stay last in either direction; equal values have stable name ordering. */
private fun <T : Comparable<T>> compareOptional(a: T?, b: T?, descending: Boolean): Int = when {
    a == null && b == null -> 0
    a == null -> 1
    b == null -> -1
    descending -> b.compareTo(a)
    else -> a.compareTo(b)
}

internal fun sortAlbums(entries: List<AlbumLibraryEntry>, mode: AlbumSort, descending: Boolean): List<AlbumLibraryEntry> =
    entries.sortedIfNeeded { a, b ->
        val primary = when (mode) {
            AlbumSort.YEAR -> compareOptional(a.year, b.year, descending)
            AlbumSort.UPDATED -> compareOptional(a.updated, b.updated, descending)
            else -> {
                val value = when (mode) {
                    AlbumSort.NAME -> a.sortName.compareTo(b.sortName)
                    AlbumSort.ARTIST -> a.sortArtist.compareTo(b.sortArtist)
                    else -> a.songs.size.compareTo(b.songs.size)
                }
                if (descending) -value else value
            }
        }
        if (primary != 0) primary else compareNames(a.sortName, b.sortName, a.name, b.name)
    }

private fun compareNames(keyA: String, keyB: String, a: String, b: String): Int {
    val primary = keyA.compareTo(keyB)
    return if (primary != 0) primary else a.compareTo(b)
}

private fun <T> List<T>.sortedIfNeeded(comparator: Comparator<T>): List<T> {
    for (i in 1 until size) {
        if (comparator.compare(this[i - 1], this[i]) > 0) return sortedWith(comparator)
    }
    return this
}

/** Compute only requested orders. UI reads never wait for a worker sorting a different order. */
internal class LibrarySortIndex<T, M>(
    private val entries: List<T>, modes: List<M>, private val sort: (List<T>, M, Boolean) -> List<T>
) {
    private val nameMode = modes.first()
    @Volatile private var orders = emptyMap<Pair<M, Boolean>, List<T>>()

    fun peek(mode: M, descending: Boolean): List<T>? = orders[mode to descending]

    @Synchronized
    fun ordered(mode: M, descending: Boolean): List<T> {
        peek(mode, descending)?.let { return it }
        // Name order is the tie-break for every other mode, so reuse it when available.
        val rows = sort(peek(nameMode, false) ?: entries, mode, descending)
        orders = orders + ((mode to descending) to rows)
        return rows
    }
}
