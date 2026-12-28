package yos.music.player.data.libraries

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem

const val defaultArtistsName = "Unknown Artist"
val defaultArtists = listOf(defaultArtistsName)
const val defaultTitle = "Unknown Work"
const val defaultAlbum = "Unknown Album"

val MediaItem.uri: Uri?
    get() = this.localConfiguration?.uri

val MediaItem.title: String?
    get() = this.mediaMetadata.title?.toString()

val MediaItem.writer: String?
    get() = this.mediaMetadata.writer?.toString()

val MediaItem.compilation: String?
    get() = this.mediaMetadata.compilation?.toString()

val MediaItem.composer: String?
    get() = this.mediaMetadata.composer?.toString()

val MediaItem.artists: List<String>?
    get() = this.mediaMetadata.artist?.toString()?.toMultipleArtists()

val MediaItem.artistsName: String?
    get() = this.mediaMetadata.artist?.toString()?.toMultipleArtists()?.toArtistsString()

val MediaItem.album: String?
    get() = this.mediaMetadata.albumTitle?.toString()

val MediaItem.albumArtists: String?
    get() = this.mediaMetadata.albumArtist?.toString()

val MediaItem.thumb: Uri?
    get() = this.mediaMetadata.artworkUri

val MediaItem.trackNumber: Int?
    get() = this.mediaMetadata.trackNumber

val MediaItem.discNumber: Int?
    get() = this.mediaMetadata.discNumber

val MediaItem.genre: String?
    get() = this.mediaMetadata.genre?.toString()

val MediaItem.recordingDay: Int?
    get() = this.mediaMetadata.recordingDay

val MediaItem.recordingMonth: Int?
    get() = this.mediaMetadata.recordingMonth

val MediaItem.recordingYear: Int?
    get() = this.mediaMetadata.recordingYear

val MediaItem.releaseYear: Int?
    get() = this.mediaMetadata.releaseYear

val MediaItem.extras: Bundle?
    get() = this.mediaMetadata.extras

val MediaItem.artistId: Long?
    get() = this.mediaMetadata.extras?.takeIf { it.containsKey("ArtistId") }?.getLong("ArtistId")

val MediaItem.albumId: Long?
    get() = this.mediaMetadata.extras?.takeIf { it.containsKey("AlbumId") }?.getLong("AlbumId")

val MediaItem.genreId: Long?
    get() = this.mediaMetadata.extras?.takeIf { it.containsKey("GenreId") }?.getLong("GenreId")

val MediaItem.author: String?
    get() = this.mediaMetadata.extras?.getString("Author")

val MediaItem.addDate: Long?
    get() = this.mediaMetadata.extras?.takeIf { it.containsKey("AddDate") }?.getLong("AddDate")

val MediaItem.duration: Long
    get() = this.mediaMetadata.extras?.getLong("Duration") ?: 0

val MediaItem.modifiedDate: Long?
    get() = this.mediaMetadata.extras?.takeIf { it.containsKey("ModifiedDate") }?.getLong("ModifiedDate")

val MediaItem.cdTrackNumber: Int?
    get() = this.mediaMetadata.extras?.getInt("CdTrackNumber")

/*val MediaItem.samplingRate: Int
    get() = this.mediaMetadata.extras?.getInt("SamplingRate")?:0*/

/*
val MediaItem.bitrate: Int
    get() = this.mediaMetadata.extras?.getInt("Bitrate")?:0
*/

private const val ARTIST_DELIMITERS = "、/&;；,"

private fun String.artistDelimiter(): Char? {
    // Most rows have one artist. Only allocate counts when we find a separator.
    var counts: IntArray? = null
    for (ch in this) {
        val index = ARTIST_DELIMITERS.indexOf(ch)
        if (index < 0) continue
        if (counts == null) counts = IntArray(ARTIST_DELIMITERS.length)
        counts[index]++
    }
    if (counts == null) return null
    // Keep the original priority on ties.
    var best = 0
    for (index in 1 until counts.size) if (counts[index] > counts[best]) best = index
    return ARTIST_DELIMITERS[best]
}

fun String.toMultipleArtists(): List<String> {
    val separator = artistDelimiter() ?: return listOf(trim())
    return split(separator).map { it.trim() }
}

internal fun String.displayArtists(): String {
    val separator = artistDelimiter() ?: return trim()
    return split(separator).joinToString("、") { it.trim() }
}

/** Most artist sort keys need only the first non-space character. */
internal fun String.firstArtistInitial(): Char? {
    val ch = firstOrNull { !it.isWhitespace() } ?: return null
    return if (ch in ARTIST_DELIMITERS && ch == artistDelimiter()) null else ch
}

internal fun String.containsArtist(query: String): Boolean {
    if (!contains(query, ignoreCase = true)) return false
    // A match cannot cross a split unless it contains a separator. Leading
    // and trailing spaces still require the original per-artist trim.
    if (query.isEmpty() || (!query.first().isWhitespace() && !query.last().isWhitespace() &&
            query.none { it in ARTIST_DELIMITERS })) return true
    return toMultipleArtists().any { it.contains(query, ignoreCase = true) }
}

fun List<String>.toArtistsString(): String {
    return this.joinToString("、")
}
