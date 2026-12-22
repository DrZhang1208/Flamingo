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

/** 在后台线程计算全部统计数据；没有任何数据时返回 null（UI 隐藏相关区块） */
fun computeListenStatsUiData(songs: List<YosMediaItem>): ListenStatsUiData? {
    val uriToSong = HashMap<String, YosMediaItem>(songs.size * 2)
    for (song in songs) {
        song.uri?.toString()?.let { uriToSong[it] = song }
    }

    val recentUris = ListenStatsLibrary.getRecentUris(200)
    val weekCounts = ListenStatsLibrary.getPlayCountsInRecentDays(7)

    // 全时段播放次数（沿用 incrementPlayCount 的历史数据；一次快照避免逐首加锁）
    val playCountSnapshot = MusicLibrary.getPlayCountSnapshot()
    val countedAll = ArrayList<Pair<YosMediaItem, Int>>(64)
    for (song in songs) {
        val count = song.uri?.toString()?.let { playCountSnapshot[it] } ?: 0
        if (count > 0) countedAll.add(song to count)
    }
    val totalDurationMs = ListenStatsLibrary.getTotalDuration()
    if (countedAll.isEmpty() && recentUris.isEmpty() && totalDurationMs <= 0L) {
        PlayCountStatsCache.warm(songs, ListenStatsLibrary.version, playCountSnapshot, emptyMap())
        return null
    }

    val countedWeek = ArrayList<Pair<YosMediaItem, Int>>(32)
    for ((uri, count) in weekCounts) {
        uriToSong[uri]?.let { countedWeek.add(it to count) }
    }

    fun buildTopSongs(
        counted: List<Pair<YosMediaItem, Int>>,
        durationOf: (String) -> Long
    ): List<TopSongEntry> =
        counted.sortedByDescending { it.second }
            .take(10)
            .map { (song, count) ->
                TopSongEntry(
                    song = song,
                    plays = count,
                    durationMs = durationOf(song.uri?.toString() ?: "")
                )
            }

    fun buildTopArtists(
        counted: List<Pair<YosMediaItem, Int>>,
        durationOf: (String) -> Long
    ): List<TopArtistEntry> {
        val playsByArtist = LinkedHashMap<String, Int>()
        val durationByArtist = HashMap<String, Long>()
        // 代表曲目：优先取有封面的最高播放次数歌曲，否则取最高播放次数歌曲
        val best = HashMap<String, Pair<YosMediaItem, Int>>()
        val bestWithArt = HashMap<String, Pair<YosMediaItem, Int>>()
        for ((song, count) in counted) {
            val songDuration = durationOf(song.uri?.toString() ?: "")
            for (artist in song.artistsList ?: defaultArtists) {
                playsByArtist[artist] = (playsByArtist[artist] ?: 0) + count
                durationByArtist[artist] = (durationByArtist[artist] ?: 0L) + songDuration
                val current = best[artist]
                if (current == null || count > current.second) best[artist] = song to count
                if (song.thumb != null) {
                    val currentArt = bestWithArt[artist]
                    if (currentArt == null || count > currentArt.second) bestWithArt[artist] = song to count
                }
            }
        }
        return playsByArtist.entries
            .sortedByDescending { it.value }
            .take(10)
            .map { (artist, count) ->
                TopArtistEntry(
                    name = artist,
                    plays = count,
                    thumb = bestWithArt[artist]?.first?.thumb ?: best[artist]?.first?.thumb,
                    durationMs = durationByArtist[artist] ?: 0L
                )
            }
    }

    fun buildTopAlbums(counted: List<Pair<YosMediaItem, Int>>): List<TopAlbumEntry> {
        val playsByAlbum = LinkedHashMap<String, Int>()
        val best = HashMap<String, Pair<YosMediaItem, Int>>()
        val bestWithArt = HashMap<String, Pair<YosMediaItem, Int>>()
        for ((song, count) in counted) {
            val album = song.album ?: defaultAlbum
            playsByAlbum[album] = (playsByAlbum[album] ?: 0) + count
            val current = best[album]
            if (current == null || count > current.second) best[album] = song to count
            if (song.thumb != null) {
                val currentArt = bestWithArt[album]
                if (currentArt == null || count > currentArt.second) bestWithArt[album] = song to count
            }
        }
        return playsByAlbum.entries
            .sortedByDescending { it.value }
            .take(10)
            .map { (album, count) ->
                TopAlbumEntry(
                    name = album,
                    plays = count,
                    representative = bestWithArt[album]?.first ?: best[album]?.first ?: counted.first().first
                )
            }
    }

    // 最近播放：歌曲（去重、最新在前，主页两列卡片最多 6 首）与专辑（按最近播放顺序）
    val recentSongs = recentUris.mapNotNull { uriToSong[it] }
    val recentAlbums = ArrayList<TopAlbumEntry>(10)
    val seenAlbums = HashSet<String>()
    for (song in recentSongs) {
        val album = song.album ?: defaultAlbum
        if (seenAlbums.add(album)) {
            recentAlbums.add(TopAlbumEntry(album, 0, song))
            if (recentAlbums.size >= 10) break
        }
    }

    val durationSnapshot = ListenStatsLibrary.getDurationSnapshot()
    PlayCountStatsCache.warm(songs, ListenStatsLibrary.version, playCountSnapshot, durationSnapshot)
    val weekUriDurations = ListenStatsLibrary.getUriDurationsInRecentDays(7)
    val allDurationOf: (String) -> Long = { uri -> durationSnapshot[uri] ?: 0L }
    // 周时长按天分桶数据从启用日起积累；未积累的歌曲先回退累计时长，
    // 列表不出现空时长行，积累后自然切换为周内真实值
    val weekDurationOf: (String) -> Long = { uri ->
        weekUriDurations[uri]?.takeIf { it > 0L } ?: (durationSnapshot[uri] ?: 0L)
    }

    return ListenStatsUiData(
        totalDurationMs = totalDurationMs,
        totalPlays = countedAll.sumOf { it.second },
        totalDistinctSongs = countedAll.size,
        weekDurationMs = ListenStatsLibrary.getDurationInRecentDays(7),
        lastWeekDurationMs = ListenStatsLibrary.getDailyDurations(14).take(7).sumOf { it.second },
        weekPlays = countedWeek.sumOf { it.second },
        weekDistinctSongs = countedWeek.size,
        weekDaily = ListenStatsLibrary.getDailyDurations(7),
        listenStreakDays = ListenStatsLibrary.getActiveDayStreak(),
        hourHistogramWeek = ListenStatsLibrary.getHourHistogram(7).toList(),
        hourHistogramAll = ListenStatsLibrary.getHourHistogram(0).toList(),
        recentSongs = recentSongs.take(12),
        recentAlbums = recentAlbums,
        recentSongCount = recentSongs.size,
        topSongsAll = buildTopSongs(countedAll, allDurationOf),
        topSongsWeek = buildTopSongs(countedWeek, weekDurationOf),
        topArtistsAll = buildTopArtists(countedAll, allDurationOf),
        topArtistsWeek = buildTopArtists(countedWeek, weekDurationOf),
        topAlbumsAll = buildTopAlbums(countedAll),
        topAlbumsWeek = buildTopAlbums(countedWeek)
    )
}

/** 进程级统计缓存与互斥锁：主页/我的同时订阅时只计算一次，避免并发重复全量聚合 */
private val listenStatsComputeMutex = Mutex()

@Volatile
private var listenStatsCache: ListenStatsUiData? = null

@Volatile
private var listenStatsCacheVersion: Int = Int.MIN_VALUE

@Volatile
private var listenStatsCacheSongsRef: List<YosMediaItem>? = null

@Volatile
private var listenStatsCacheSongsSize: Int = -1

/** 订阅歌曲库与统计版本号，在后台线程计算；无数据时为 null */
@Composable
fun rememberListenStatsUiData(): ListenStatsUiData? {
    val songs = MusicLibrary.songs
    val version = ListenStatsLibrary.version
    val cacheHit = listenStatsCacheVersion == version &&
        listenStatsCacheSongsRef === songs &&
        listenStatsCacheSongsSize == songs.size
    if (cacheHit) {
        return listenStatsCache
    }
    return produceState<ListenStatsUiData?>(listenStatsCache, version, songs) {
        val fresh = listenStatsComputeMutex.withLock {
            if (listenStatsCacheVersion == version &&
                listenStatsCacheSongsRef === songs &&
                listenStatsCacheSongsSize == songs.size
            ) {
                listenStatsCache
            } else {
                withContext(Dispatchers.Default) {
                    runCatching { computeListenStatsUiData(songs) }.getOrNull()
                }.also { computed ->
                    listenStatsCache = computed
                    listenStatsCacheVersion = version
                    listenStatsCacheSongsRef = songs
                    listenStatsCacheSongsSize = songs.size
                }
            }
        }
        value = fresh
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
