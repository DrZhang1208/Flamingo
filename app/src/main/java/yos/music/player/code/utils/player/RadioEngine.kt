package yos.music.player.code.utils.player

import android.net.Uri
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import kotlin.random.Random

/**
 * 电台类型定义，覆盖精选电台（私人漫游 / 我的收藏）、艺人电台、流派电台与年代电台。
 */
sealed class RadioStation(
    val id: String,
    val title: String,
    val subtitle: String
) {
    data object PersonalWander : RadioStation(
        id = "station:wander",
        title = "私人漫游",
        subtitle = "从全部歌曲连续播放"
    )

    data object Favorites : RadioStation(
        id = "station:favorites",
        title = "我的收藏",
        subtitle = "从喜爱的歌曲连续播放"
    )

    data class Artist(
        val artistName: String,
        val trackCount: Int = 0
    ) : RadioStation(
        id = "station:artist:$artistName",
        title = "$artistName 电台",
        subtitle = "与 $artistName 相关的无限播放"
    )

    data class Genre(
        val genreName: String,
        val trackCount: Int = 0
    ) : RadioStation(
        id = "station:genre:$genreName",
        title = "$genreName 电台",
        subtitle = "$trackCount 首相关歌曲"
    )

    data class Decade(
        val startYear: Int,
        val trackCount: Int = 0
    ) : RadioStation(
        id = "station:decade:$startYear",
        title = "${startYear}s 电台",
        subtitle = "$startYear–${startYear + 9} 年代精选"
    )

    companion object {
        fun fromId(id: String): RadioStation? = when {
            id == PersonalWander.id -> PersonalWander
            id == Favorites.id -> Favorites
            id.startsWith("station:artist:") -> {
                val name = id.removePrefix("station:artist:")
                if (name.isNotBlank()) Artist(name) else null
            }
            id.startsWith("station:genre:") -> {
                val name = id.removePrefix("station:genre:")
                if (name.isNotBlank()) Genre(name) else null
            }
            id.startsWith("station:decade:") -> {
                id.removePrefix("station:decade:").toIntOrNull()?.let { Decade(it) }
            }
            else -> null
        }
    }
}

internal data class RadioArtistEntry(
    val name: String,
    val count: Int,
    val cover: Uri?
)

internal data class RadioGenreEntry(
    val name: String,
    val count: Int,
    val cover: Uri?
)

internal data class RadioDecadeEntry(
    val startYear: Int,
    val count: Int,
    val cover: Uri?
)

internal data class RadioCatalog(
    val wanderCover: Uri?,
    val favoriteCover: Uri?,
    val artists: List<RadioArtistEntry>,
    val genres: List<RadioGenreEntry>,
    val decades: List<RadioDecadeEntry>
)

internal data class RadioTrackInfo<T>(
    val item: T,
    val key: String,
    val artists: List<String>,
    val genres: List<String>,
    val decade: Int?
)

internal data class RadioPool<T>(
    val primary: List<RadioTrackInfo<T>>,
    val related: List<RadioTrackInfo<T>>
)

internal data class RadioPickResult<T>(
    val picked: RadioTrackInfo<T>,
    val fromRelated: Boolean
)

private val IgnoredGenres = setOf("unknown", "未知", "other", "其他", "n/a", "none")
private val IgnoredArtists = setOf("unknown", "unknown artist", "未知", "未知艺人", "未知艺术家", "<unknown>")
private val GenreDelimiterRegex = Regex("[/;,、|]+")

/**
 * 拆分多流派标签（保留 R&B 等含 `&` 的常见写法）。
 */
internal fun normalizeGenres(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(GenreDelimiterRegex)
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.lowercase() !in IgnoredGenres }
        .distinctBy { it.lowercase() }
}

internal fun trackDecade(releaseYear: Int?, recordingYear: Int?): Int? {
    val year = releaseYear?.takeIf { it in 1950..2039 }
        ?: recordingYear?.takeIf { it in 1950..2039 }
        ?: return null
    return (year / 10) * 10
}

internal fun YosMediaItem.toRadioTrackInfo(): RadioTrackInfo<YosMediaItem> {
    val key = uri?.toString() ?: mediaId ?: title.orEmpty()
    val artists = artistsList.orEmpty()
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.lowercase() !in IgnoredArtists }
    return RadioTrackInfo(
        item = this,
        key = key,
        artists = artists,
        genres = normalizeGenres(genre),
        decade = trackDecade(releaseYear, recordingYear)
    )
}

internal fun buildRadioCatalog(
    songs: List<YosMediaItem>,
    favorites: List<YosMediaItem>,
    topArtistScores: Map<String, Int> = emptyMap(),
    playCounts: Map<String, Int>? = null
): RadioCatalog {
    if (songs.isEmpty()) {
        return RadioCatalog(
            wanderCover = null,
            favoriteCover = favorites.firstNotNullOfOrNull { it.thumb },
            artists = emptyList(),
            genres = emptyList(),
            decades = emptyList()
        )
    }

    var bestWanderPlays = -1
    var wanderCover: Uri? = null

    class Bucket {
        var count = 0
        var bestPlays = -1
        var cover: Uri? = null
        fun add(plays: Int, thumb: Uri?) {
            count++
            if (thumb != null && plays > bestPlays) {
                bestPlays = plays
                cover = thumb
            } else if (cover == null && thumb != null) {
                cover = thumb
            }
        }
    }

    val artistBuckets = HashMap<String, Bucket>()
    val genreBuckets = HashMap<String, Pair<String, Bucket>>()
    val decadeBuckets = HashMap<Int, Bucket>()

    val resolvedPlayCounts = playCounts ?: MusicLibrary.getPlayCountSnapshot()
    for (song in songs) {
        val plays = song.uri?.toString()?.let { resolvedPlayCounts[it] } ?: 0
        val thumb = song.thumb
        if (thumb != null && (plays > bestWanderPlays || wanderCover == null)) {
            if (plays > bestWanderPlays) {
                bestWanderPlays = plays
                wanderCover = thumb
            } else if (wanderCover == null) {
                wanderCover = thumb
            }
        }

        val info = song.toRadioTrackInfo()
        for (artist in info.artists) {
            val bucket = artistBuckets[artist] ?: Bucket().also { artistBuckets[artist] = it }
            bucket.add(plays, thumb)
        }
        for (genre in info.genres) {
            val k = genre.lowercase()
            val entry = genreBuckets[k] ?: (genre to Bucket()).also { genreBuckets[k] = it }
            entry.second.add(plays, thumb)
        }
        info.decade?.let { decade ->
            val bucket = decadeBuckets[decade] ?: Bucket().also { decadeBuckets[decade] = it }
            bucket.add(plays, thumb)
        }
    }

    val artists = artistBuckets.entries
        .map { (name, bucket) ->
            Triple(name, bucket, topArtistScores[name] ?: 0)
        }
        .sortedWith(
            compareByDescending<Triple<String, Bucket, Int>> { it.third }
                .thenByDescending { it.second.count }
                .thenBy { it.first }
        )
        .take(16)
        .map { (name, bucket, _) ->
            RadioArtistEntry(name = name, count = bucket.count, cover = bucket.cover)
        }

    val genres = genreBuckets.values
        .sortedWith(compareByDescending<Pair<String, Bucket>> { it.second.count }.thenBy { it.first })
        .take(12)
        .map { (name, bucket) ->
            RadioGenreEntry(name = name, count = bucket.count, cover = bucket.cover)
        }

    val decades = decadeBuckets.entries
        .filter { it.value.count >= 2 }
        .sortedByDescending { it.key }
        .map { (year, bucket) ->
            RadioDecadeEntry(startYear = year, count = bucket.count, cover = bucket.cover)
        }

    return RadioCatalog(
        wanderCover = wanderCover ?: songs.firstNotNullOfOrNull { it.thumb },
        favoriteCover = favorites.firstNotNullOfOrNull { it.thumb },
        artists = artists,
        genres = genres,
        decades = decades
    )
}

internal fun <T> buildRadioPool(
    station: RadioStation,
    all: List<RadioTrackInfo<T>>,
    favorites: List<RadioTrackInfo<T>>
): RadioPool<T> = when (station) {
    is RadioStation.PersonalWander -> RadioPool(primary = all, related = emptyList())
    is RadioStation.Favorites -> RadioPool(primary = favorites, related = emptyList())
    is RadioStation.Artist -> {
        val target = station.artistName
        val targetLower = target.lowercase()
        val primary = ArrayList<RadioTrackInfo<T>>()
        val coArtists = HashSet<String>()
        val seedGenres = HashSet<String>()
        val seedDecades = HashSet<Int>()

        for (track in all) {
            if (track.artists.any { it.equals(target, ignoreCase = true) }) {
                primary.add(track)
                for (artist in track.artists) {
                    val lower = artist.lowercase()
                    if (lower != targetLower) coArtists.add(lower)
                }
                for (genre in track.genres) seedGenres.add(genre.lowercase())
                track.decade?.let { seedDecades.add(it) }
            }
        }

        val byCoArtist = ArrayList<RadioTrackInfo<T>>()
        val byGenre = ArrayList<RadioTrackInfo<T>>()
        val byDecade = ArrayList<RadioTrackInfo<T>>()

        if (primary.isNotEmpty()) {
            for (track in all) {
                if (track.artists.any { it.equals(target, ignoreCase = true) }) continue
                when {
                    coArtists.isNotEmpty() && track.artists.any { it.lowercase() in coArtists } ->
                        byCoArtist.add(track)
                    seedGenres.isNotEmpty() && track.genres.any { it.lowercase() in seedGenres } ->
                        byGenre.add(track)
                    seedDecades.isNotEmpty() && track.decade != null && track.decade in seedDecades ->
                        byDecade.add(track)
                }
            }
        }
        val related = ArrayList<RadioTrackInfo<T>>(byCoArtist.size + byGenre.size + byDecade.size)
        related.addAll(byCoArtist)
        related.addAll(byGenre)
        related.addAll(byDecade)
        RadioPool(primary = primary, related = related)
    }
    is RadioStation.Genre -> {
        val targetLower = station.genreName.lowercase()
        RadioPool(
            primary = all.filter { track -> track.genres.any { it.lowercase() == targetLower } },
            related = emptyList()
        )
    }
    is RadioStation.Decade -> {
        RadioPool(
            primary = all.filter { it.decade == station.startYear },
            related = emptyList()
        )
    }
}

private const val RADIO_PRIMARY_PROBABILITY = 0.70f
private const val RADIO_RECENT_WINDOW = 12

/**
 * 无限电台选曲核心函数：
 * - 首曲若主池非空必从主池抽取（例如点进某艺人电台第一首必为该艺人）；
 * - 若存在扩展池（艺人电台方案 A），约 70% 主池 / 30% 扩展池，且绝不连续两首扩展曲；
 * - 桶内播完一轮后自动重置，同时尽量避开最近播过的曲目和上一首艺人，永不断流。
 */
internal fun <T> pickNextRadioItem(
    pool: RadioPool<T>,
    playedPrimaryKeys: MutableSet<String>,
    playedRelatedKeys: MutableSet<String>,
    recentKeys: ArrayDeque<String>,
    lastArtist: String?,
    lastWasRelated: Boolean,
    isInitial: Boolean,
    random: Random = Random.Default
): RadioPickResult<T>? {
    if (pool.primary.isEmpty() && pool.related.isEmpty()) return null

    val useRelated = when {
        isInitial && pool.primary.isNotEmpty() -> false
        pool.related.isEmpty() -> false
        pool.primary.isEmpty() -> true
        lastWasRelated -> false
        else -> random.nextFloat() >= RADIO_PRIMARY_PROBABILITY
    }

    val bucket = if (useRelated) pool.related else pool.primary
    val playedSet = if (useRelated) playedRelatedKeys else playedPrimaryKeys

    val chosen = chooseFromBucket(bucket, playedSet, recentKeys, lastArtist, random)
    playedSet.add(chosen.key)
    recentKeys.addLast(chosen.key)
    while (recentKeys.size > RADIO_RECENT_WINDOW) {
        recentKeys.removeFirst()
    }
    return RadioPickResult(picked = chosen, fromRelated = useRelated)
}

private fun <T> chooseFromBucket(
    bucket: List<RadioTrackInfo<T>>,
    playedSet: MutableSet<String>,
    recentKeys: ArrayDeque<String>,
    lastArtist: String?,
    random: Random
): RadioTrackInfo<T> {
    if (bucket.size == 1) return bucket[0]

    val unplayedDifferentArtist = ArrayList<RadioTrackInfo<T>>()
    val unplayedAny = ArrayList<RadioTrackInfo<T>>()
    for (track in bucket) {
        if (track.key !in playedSet) {
            unplayedAny.add(track)
            val mainArtist = track.artists.firstOrNull()
            if (lastArtist == null || mainArtist == null || !mainArtist.equals(lastArtist, ignoreCase = true)) {
                unplayedDifferentArtist.add(track)
            }
        }
    }

    if (unplayedDifferentArtist.isNotEmpty()) {
        return unplayedDifferentArtist.random(random)
    }
    if (unplayedAny.isNotEmpty()) {
        return unplayedAny.random(random)
    }

    // 本轮已全部播完：清空已播集合开启下一轮，并尽力避开最近播过的若干首
    playedSet.clear()
    val avoidCount = minOf(recentKeys.size, bucket.size - 1)
    val recentAvoid = HashSet<String>(avoidCount)
    for (i in 0 until avoidCount) {
        recentAvoid.add(recentKeys[recentKeys.size - 1 - i])
    }
    val fresh = bucket.filter { it.key !in recentAvoid }
    val freshDifferentArtist = fresh.filter {
        val mainArtist = it.artists.firstOrNull()
        lastArtist == null || mainArtist == null || !mainArtist.equals(lastArtist, ignoreCase = true)
    }
    return when {
        freshDifferentArtist.isNotEmpty() -> freshDifferentArtist.random(random)
        fresh.isNotEmpty() -> fresh.random(random)
        else -> bucket.random(random)
    }
}
