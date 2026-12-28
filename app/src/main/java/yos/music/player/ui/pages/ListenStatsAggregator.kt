package yos.music.player.ui.pages

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.libraries.defaultArtists

// ---------------------------------------------------------------------------
// 数据模型与计算
// ---------------------------------------------------------------------------

@Stable
data class TopSongEntry(val song: YosMediaItem, val plays: Int, val durationMs: Long)

@Stable
data class TopArtistEntry(val name: String, val plays: Int, val thumb: Uri?, val durationMs: Long = 0L)

@Stable
data class TopAlbumEntry(val name: String, val plays: Int, val representative: YosMediaItem)

@Stable
data class ListenStatsUiData(
    val totalDurationMs: Long,
    val totalPlays: Int,
    val totalDistinctSongs: Int,
    val weekDurationMs: Long,
    val lastWeekDurationMs: Long,
    val weekPlays: Int,
    val weekDistinctSongs: Int,
    val weekDaily: List<Pair<Long, Long>>,
    val listenStreakDays: Int,
    val hourHistogramWeek: List<Int>,
    val hourHistogramAll: List<Int>,
    val recentSongs: List<YosMediaItem>,
    val recentAlbums: List<TopAlbumEntry>,
    val recentSongCount: Int,
    val topSongsAll: List<TopSongEntry>,
    val topSongsWeek: List<TopSongEntry>,
    val topArtistsAll: List<TopArtistEntry>,
    val topArtistsWeek: List<TopArtistEntry>,
    val topAlbumsAll: List<TopAlbumEntry>,
    val topAlbumsWeek: List<TopAlbumEntry>
)

/** The library publishes new list instances. Comparing long lists on the UI thread is expensive. */
internal class StatsKey(
    val songs: List<YosMediaItem>,
    val version: Int,
    val countVersion: Long
) {
    private val size = songs.size

    override fun equals(other: Any?): Boolean =
        other is StatsKey && songs === other.songs && size == other.size &&
            version == other.version && countVersion == other.countVersion

    override fun hashCode(): Int =
        31 * (31 * (31 * System.identityHashCode(songs) + size) + version) + countVersion.hashCode()
}

internal fun currentStatsKey() =
    StatsKey(MusicLibrary.songs, ListenStatsLibrary.version, MusicLibrary.playCountVersion)

// Insert after ties to preserve the encounter order of stable sortedByDescending().take(10).
private inline fun <T> MutableList<T>.offerTopTen(
    plays: Int,
    count: (T) -> Int,
    entry: () -> T
) {
    if (size == 10 && plays <= count(last())) return
    if (size == 10) removeAt(lastIndex)
    var at = size
    while (at > 0 && count(this[at - 1]) < plays) at--
    add(at, entry())
}

internal class TopPlays {
    private class Group(val name: String, var representative: YosMediaItem) {
        var plays = 0
        var durationMs = 0L
        private var bestCount = 0

        fun add(song: YosMediaItem, count: Int, duration: Long) {
            plays += count
            durationMs += duration
            val hasArt = song.thumb != null
            val bestHasArt = representative.thumb != null
            if ((hasArt && !bestHasArt) || (hasArt == bestHasArt && count > bestCount)) {
                representative = song
                bestCount = count
            }
        }
    }

    var totalPlays = 0
        private set
    var distinctSongs = 0
        private set
    val songs = ArrayList<TopSongEntry>(10)
    private val artists = LinkedHashMap<String, Group>()
    private val albums = LinkedHashMap<String, Group>()

    fun add(song: YosMediaItem, count: Int, duration: Long) {
        totalPlays += count
        distinctSongs++
        songs.offerTopTen(count, { it.plays }) { TopSongEntry(song, count, duration) }
        for (artist in song.artistsList ?: defaultArtists) {
            artists.getOrPut(artist) { Group(artist, song) }.add(song, count, duration)
        }
        val album = song.album ?: defaultAlbum
        albums.getOrPut(album) { Group(album, song) }.add(song, count, duration)
    }

    private fun best(groups: Map<String, Group>): List<Group> {
        val result = ArrayList<Group>(10)
        for (group in groups.values) result.offerTopTen(group.plays, { it.plays }) { group }
        return result
    }

    fun topArtists() = best(artists).map {
        TopArtistEntry(it.name, it.plays, it.representative.thumb, it.durationMs)
    }

    fun topAlbums() = best(albums).map {
        TopAlbumEntry(it.name, it.plays, it.representative)
    }
}

/** 在后台线程计算全部统计数据；没有任何数据时返回 null（UI 隐藏相关区块） */
fun computeListenStatsUiData(songs: List<YosMediaItem>): ListenStatsUiData? {
    val recentUris = ListenStatsLibrary.getRecentUris(200)
    val playCounts = MusicLibrary.getPlayCountSnapshot()
    val totalDurationMs = ListenStatsLibrary.getTotalDuration()
    val noHistory = recentUris.isEmpty() && totalDurationMs <= 0L
    if (noHistory && playCounts.isEmpty()) return null

    // The home page only needs the top ten. Full library ranking is built on demand.
    val weekCounts = ListenStatsLibrary.getPlayCountsInRecentDays(7)
    val durations = ListenStatsLibrary.getDurationSnapshot()
    val wanted = recentUris.toHashSet().apply { addAll(weekCounts.keys) }
    val recentByUri = HashMap<String, YosMediaItem>(wanted.size)
    val all = TopPlays()
    for (song in songs) {
        val uri = song.uri?.toString() ?: continue
        if (uri in wanted) recentByUri[uri] = song
        val count = playCounts[uri] ?: continue
        if (count > 0) all.add(song, count, durations[uri] ?: 0L)
    }
    if (noHistory && all.distinctSongs == 0) return null

    val week = TopPlays()
    val weekDurations = ListenStatsLibrary.getUriDurationsInRecentDays(7)
    for ((uri, count) in weekCounts) {
        val song = recentByUri[uri] ?: continue
        // 周时长按天分桶数据从启用日起积累；未积累的歌曲先回退累计时长。
        val duration = weekDurations[uri]?.takeIf { it > 0L } ?: durations[uri] ?: 0L
        week.add(song, count, duration)
    }

    val recentSongs = recentUris.mapNotNull { recentByUri[it] }
    val recentAlbums = ArrayList<TopAlbumEntry>(10)
    val seenAlbums = HashSet<String>()
    for (song in recentSongs) {
        val album = song.album ?: defaultAlbum
        if (seenAlbums.add(album)) {
            recentAlbums.add(TopAlbumEntry(album, 0, song))
            if (recentAlbums.size >= 10) break
        }
    }

    val twoWeeks = ListenStatsLibrary.getDailyDurations(14)
    val weekDaily = twoWeeks.takeLast(7)
    return ListenStatsUiData(
        totalDurationMs = totalDurationMs,
        totalPlays = all.totalPlays,
        totalDistinctSongs = all.distinctSongs,
        weekDurationMs = weekDaily.sumOf { it.second },
        lastWeekDurationMs = twoWeeks.take(7).sumOf { it.second },
        weekPlays = week.totalPlays,
        weekDistinctSongs = week.distinctSongs,
        weekDaily = weekDaily,
        listenStreakDays = ListenStatsLibrary.getActiveDayStreak(),
        hourHistogramWeek = ListenStatsLibrary.getHourHistogram(7).toList(),
        hourHistogramAll = ListenStatsLibrary.getHourHistogram(0).toList(),
        recentSongs = recentSongs.take(12),
        recentAlbums = recentAlbums,
        recentSongCount = recentSongs.size,
        topSongsAll = all.songs,
        topSongsWeek = week.songs,
        topArtistsAll = all.topArtists(),
        topArtistsWeek = week.topArtists(),
        topAlbumsAll = all.topAlbums(),
        topAlbumsWeek = week.topAlbums()
    )
}

/** 主页/我的同时订阅时只计算一次；单个不可变快照也能缓存空结果。 */
private val listenStatsComputeMutex = Mutex()
private class ListenStatsSnapshot(val key: StatsKey, val data: ListenStatsUiData?)

@Volatile
private var listenStatsCache: ListenStatsSnapshot? = null

@Composable
fun rememberListenStatsUiData(): ListenStatsUiData? {
    val key = currentStatsKey()
    val cached = listenStatsCache
    if (cached?.key == key) return cached.data
    return produceState(cached?.data, key) {
        listenStatsComputeMutex.withLock {
            val hit = listenStatsCache
            if (hit?.key == key) {
                value = hit.data
                return@withLock
            }
            val computed = withContext(Dispatchers.Default) {
                runCatching { computeListenStatsUiData(key.songs) }
            }.getOrElse {
                android.util.Log.e("Flamingo", "听歌统计计算失败", it)
                return@withLock
            }
            if (key == currentStatsKey()) {
                listenStatsCache = ListenStatsSnapshot(key, computed)
                value = computed
            }
        }
    }.value
}

/** "xx 小时 xx 分钟"；整小时省略分钟，不足一小时只给分钟 */
internal fun formatHoursMinutes(context: Context, ms: Long): String {
    val totalMinutes = (ms / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 ->
            context.getString(R.string.listen_stats_hours_minutes, hours, minutes)
        hours > 0 -> context.getString(R.string.listen_stats_hours_only, hours)
        else -> context.getString(R.string.listen_stats_minutes_only, minutes)
    }
}
