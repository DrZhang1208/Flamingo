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
import yos.music.player.code.utils.player.RadioStation
import yos.music.player.code.utils.player.normalizeGenres
import yos.music.player.code.utils.player.trackDecade
import yos.music.player.data.libraries.LibraryIndexCache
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

sealed interface ReplayScope {
    data object AllTime : ReplayScope
    data object Recent7Days : ReplayScope
    data class Year(val year: Int) : ReplayScope
    data class Month(val year: Int, val month: Int) : ReplayScope
}

@Stable
data class ReplayArtistEntry(
    val name: String,
    val plays: Int,
    val songCount: Int,
    val durationMs: Long,
    val thumb: Uri?
)

@Stable
data class ReplayAlbumEntry(
    val name: String,
    val plays: Int,
    val songCount: Int,
    val durationMs: Long,
    val representative: YosMediaItem
)

@Stable
data class ReplayRadioEntry(
    val stationId: String,
    val title: String,
    val plays: Int,
    val cover: Uri?
)

@Stable
data class ReplayPeriodStats(
    val totalDurationMs: Long,
    val activeDays: Int,
    val totalPlays: Int,
    val distinctSongs: Int,
    val topSongs: List<TopSongEntry>,
    val topArtists: List<ReplayArtistEntry>,
    val topAlbums: List<ReplayAlbumEntry>,
    val topRadios: List<ReplayRadioEntry>
)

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
    val topAlbumsWeek: List<TopAlbumEntry>,
    val monthlySnapshots: List<ListenStatsLibrary.MonthlyBucketSnapshot> = emptyList(),
    val availableYears: List<Int> = emptyList(),
    val monthsByYear: Map<Int, List<Int>> = emptyMap(),
    val currentMonthDurationMs: Long = 0L,
    val currentMonthPlays: Int = 0,
    val totalActiveDays: Int = 0,
    val weekCounts: Map<String, Int> = emptyMap(),
    val weekDurations: Map<String, Long> = emptyMap(),
    val allPlayCounts: Map<String, Int> = emptyMap(),
    val allDurations: Map<String, Long> = emptyMap()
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
    val monthlySnapshots = ListenStatsLibrary.getMonthlySnapshots()
    val noHistory = recentUris.isEmpty() && totalDurationMs <= 0L && monthlySnapshots.isEmpty()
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

    val monthsByYear = LinkedHashMap<Int, MutableList<Int>>()
    var totalActiveDays = 0
    for (snapshot in monthlySnapshots) {
        totalActiveDays += snapshot.activeDayCount
        val list = monthsByYear[snapshot.year] ?: ArrayList<Int>().also { monthsByYear[snapshot.year] = it }
        list.add(snapshot.month)
    }
    val availableYears = monthsByYear.keys.sortedDescending()
    val sortedMonthsByYear = monthsByYear.mapValues { (_, months) -> months.sortedDescending() }
    val currentMonthKey = ListenStatsLibrary.getCurrentMonthKey()
    val currentMonthSnapshot = monthlySnapshots.firstOrNull { it.monthKey == currentMonthKey }

    val twoWeeks = ListenStatsLibrary.getDailyDurations(14)
    val weekDaily = twoWeeks.takeLast(7)
    val artistCovers = LibraryIndexCache.canonicalArtistCovers(songs, playCounts, MusicLibrary.playCountVersion)
    val topArtistsAll = all.topArtists().map { entry ->
        val canonical = artistCovers[entry.name]
        if (canonical != null && canonical != entry.thumb) entry.copy(thumb = canonical) else entry
    }
    val topArtistsWeek = week.topArtists().map { entry ->
        val canonical = artistCovers[entry.name]
        if (canonical != null && canonical != entry.thumb) entry.copy(thumb = canonical) else entry
    }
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
        topArtistsAll = topArtistsAll,
        topArtistsWeek = topArtistsWeek,
        topAlbumsAll = all.topAlbums(),
        topAlbumsWeek = week.topAlbums(),
        monthlySnapshots = monthlySnapshots,
        availableYears = availableYears,
        monthsByYear = sortedMonthsByYear,
        currentMonthDurationMs = currentMonthSnapshot?.totalMs ?: 0L,
        currentMonthPlays = currentMonthSnapshot?.counts?.values?.sum() ?: 0,
        totalActiveDays = totalActiveDays,
        weekCounts = weekCounts,
        weekDurations = weekDurations,
        allPlayCounts = playCounts,
        allDurations = durations
    )
}

internal fun computeReplayPeriodStats(
    scope: ReplayScope,
    songs: List<YosMediaItem>,
    stats: ListenStatsUiData,
    favorites: List<YosMediaItem> = emptyList(),
    songKey: (YosMediaItem) -> String? = { it.uri?.toString() }
): ReplayPeriodStats {
    val totalDurationMs: Long
    var activeDays: Int
    val counts = HashMap<String, Int>()
    val durations = HashMap<String, Long>()
    val radioMap = HashMap<String, Pair<String, Int>>()

    fun mergeRadios(radios: Map<String, ListenStatsLibrary.RadioStatRecord>) {
        for ((id, rec) in radios) {
            if (rec.plays <= 0) continue
            val prev = radioMap[id]
            val title = rec.title.ifBlank { prev?.first.orEmpty() }
            radioMap[id] = title to ((prev?.second ?: 0) + rec.plays)
        }
    }

    fun mergeBucket(bucket: ListenStatsLibrary.MonthlyBucketSnapshot) {
        for ((uri, c) in bucket.counts) if (c > 0) counts[uri] = (counts[uri] ?: 0) + c
        for ((uri, ms) in bucket.durations) if (ms > 0L) durations[uri] = (durations[uri] ?: 0L) + ms
        mergeRadios(bucket.radioPlays)
    }

    when (scope) {
        is ReplayScope.Month -> {
            val bucket = stats.monthlySnapshots.firstOrNull { it.year == scope.year && it.month == scope.month }
            if (bucket != null) {
                totalDurationMs = bucket.totalMs
                activeDays = bucket.activeDayCount
                mergeBucket(bucket)
            } else {
                totalDurationMs = 0L
                activeDays = 0
            }
        }
        is ReplayScope.Year -> {
            val yearBuckets = stats.monthlySnapshots.filter { it.year == scope.year }
            totalDurationMs = yearBuckets.sumOf { it.totalMs }
            activeDays = yearBuckets.sumOf { it.activeDayCount }
            yearBuckets.forEach(::mergeBucket)
        }
        is ReplayScope.Recent7Days -> {
            totalDurationMs = stats.weekDurationMs
            activeDays = stats.weekDaily.count { it.second > 0L }
            for ((uri, c) in stats.weekCounts) if (c > 0) counts[uri] = c
            for ((uri, ms) in stats.weekDurations) if (ms > 0L) durations[uri] = ms
        }
        is ReplayScope.AllTime -> {
            totalDurationMs = maxOf(stats.totalDurationMs, stats.monthlySnapshots.sumOf { it.totalMs })
            activeDays = stats.totalActiveDays
            for ((uri, c) in stats.allPlayCounts) if (c > 0) counts[uri] = c
            for ((uri, ms) in stats.allDurations) if (ms > 0L) durations[uri] = ms
            stats.monthlySnapshots.forEach { mergeRadios(it.radioPlays) }
        }
    }

    if (totalDurationMs > 0L && activeDays == 0) activeDays = 1

    class Group(val name: String, var representative: YosMediaItem) {
        var plays = 0
        var durationMs = 0L
        var songCount = 0
        private var bestPlays = -1

        fun add(song: YosMediaItem, songPlays: Int, songDuration: Long) {
            plays += songPlays
            durationMs += songDuration
            songCount++
            val hasArt = song.thumb != null
            val bestHasArt = representative.thumb != null
            if ((hasArt && !bestHasArt) || (hasArt == bestHasArt && songPlays > bestPlays)) {
                representative = song
                bestPlays = songPlays
            }
        }
    }

    val byUri = HashMap<String, YosMediaItem>(songs.size)
    for (song in songs) {
        val key = songKey(song) ?: continue
        if (!byUri.containsKey(key)) byUri[key] = song
    }

    val allKeys = HashSet<String>(counts.size + durations.size)
    allKeys.addAll(counts.keys)
    allKeys.addAll(durations.keys)

    val songEntries = ArrayList<TopSongEntry>()
    val artistGroups = LinkedHashMap<String, Group>()
    val albumGroups = LinkedHashMap<String, Group>()

    for (key in allKeys) {
        val song = byUri[key] ?: continue
        val plays = counts[key] ?: 0
        val dur = durations[key] ?: 0L
        if (plays <= 0 && dur <= 0L) continue
        songEntries.add(TopSongEntry(song, plays, dur))
        for (artist in song.artistsList ?: defaultArtists) {
            val g = artistGroups[artist] ?: Group(artist, song).also { artistGroups[artist] = it }
            g.add(song, plays, dur)
        }
        val album = song.album ?: defaultAlbum
        val g = albumGroups[album] ?: Group(album, song).also { albumGroups[album] = it }
        g.add(song, plays, dur)
    }

    songEntries.sortWith(compareByDescending<TopSongEntry> { it.plays }.thenByDescending { it.durationMs })
    val topSongs = if (songEntries.size > 100) songEntries.subList(0, 100).toList() else songEntries

    val canonicalArtistCovers = HashMap<String, Uri>()
    val canonicalBestPlays = HashMap<String, Int>()
    for (song in songs) {
        val thumb = song.thumb ?: continue
        val key = songKey(song)
        val plays = if (key != null) stats.allPlayCounts[key] ?: 0 else 0
        for (artist in song.artistsList ?: defaultArtists) {
            val prev = canonicalBestPlays[artist]
            if (prev == null || plays > prev) {
                canonicalBestPlays[artist] = plays
                canonicalArtistCovers[artist] = thumb
            }
        }
    }

    val topArtists = artistGroups.values
        .sortedWith(compareByDescending<Group> { it.plays }.thenByDescending { it.durationMs })
        .take(50)
        .map {
            ReplayArtistEntry(
                it.name,
                it.plays,
                it.songCount,
                it.durationMs,
                canonicalArtistCovers[it.name] ?: it.representative.thumb
            )
        }

    val topAlbums = albumGroups.values
        .sortedWith(compareByDescending<Group> { it.plays }.thenByDescending { it.durationMs })
        .take(50)
        .map { ReplayAlbumEntry(it.name, it.plays, it.songCount, it.durationMs, it.representative) }

    fun resolveRadioCover(stationId: String): Uri? {
        return when (val station = RadioStation.fromId(stationId)) {
            is RadioStation.PersonalWander -> topSongs.firstOrNull { it.song.thumb != null }?.song?.thumb
                ?: songs.firstNotNullOfOrNull { it.thumb }
            is RadioStation.Favorites -> favorites.firstNotNullOfOrNull { it.thumb }
            is RadioStation.Artist -> canonicalArtistCovers[station.artistName]
                ?: artistGroups[station.artistName]?.representative?.thumb
                ?: songs.firstOrNull { s ->
                    s.thumb != null && s.artistsList.orEmpty().any { it.equals(station.artistName, ignoreCase = true) }
                }?.thumb
            is RadioStation.Genre -> songs.firstOrNull { s ->
                s.thumb != null && normalizeGenres(s.genre).any { it.equals(station.genreName, ignoreCase = true) }
            }?.thumb
            is RadioStation.Decade -> songs.firstOrNull { s ->
                s.thumb != null && trackDecade(s.releaseYear, s.recordingYear) == station.startYear
            }?.thumb
            null -> null
        }
    }

    val topRadios = radioMap.entries
        .sortedByDescending { it.value.second }
        .take(20)
        .map { (id, pair) ->
            val fallbackTitle = RadioStation.fromId(id)?.title ?: id
            ReplayRadioEntry(
                stationId = id,
                title = pair.first.ifBlank { fallbackTitle },
                plays = pair.second,
                cover = resolveRadioCover(id)
            )
        }

    val totalPlays = counts.values.sum()
    return ReplayPeriodStats(
        totalDurationMs = totalDurationMs,
        activeDays = activeDays,
        totalPlays = totalPlays,
        distinctSongs = songEntries.size,
        topSongs = topSongs,
        topArtists = topArtists,
        topAlbums = topAlbums,
        topRadios = topRadios
    )
}

/** 主页/我的同时订阅时只计算一次；单个不可变快照也能缓存空结果。 */
private val listenStatsComputeMutex = Mutex()
private class ListenStatsSnapshot(val key: StatsKey, val data: ListenStatsUiData?)

@Volatile
private var listenStatsCache: ListenStatsSnapshot? = null

internal fun defaultReplaySelection(stats: ListenStatsUiData?): Pair<Int?, String> {
    val firstYear = stats?.availableYears?.firstOrNull()
    val firstMonth = firstYear?.let { stats.monthsByYear[it]?.firstOrNull() }
    val subMode = if (firstMonth != null) "month:$firstMonth" else "year"
    return firstYear to subMode
}

internal fun resolveReplayScope(selectedYear: Int?, selectedSubMode: String): ReplayScope {
    val year = selectedYear ?: return ReplayScope.AllTime
    return when {
        selectedSubMode == "week" -> ReplayScope.Recent7Days
        selectedSubMode.startsWith("month:") -> {
            val m = selectedSubMode.removePrefix("month:").toIntOrNull()
            if (m != null && m in 1..12) ReplayScope.Month(year, m) else ReplayScope.Year(year)
        }
        else -> ReplayScope.Year(year)
    }
}

internal suspend fun prewarmDefaultReplayPeriodStats(
    stats: ListenStatsUiData,
    songs: List<YosMediaItem>,
    favorites: List<YosMediaItem>
) {
    val (year, subMode) = defaultReplaySelection(stats)
    val scope = resolveReplayScope(year, subMode)
    if (ReplayPeriodStatsCache.peek(scope, stats, songs, favorites) != null) return
    val computed = withContext(Dispatchers.Default) {
        computeReplayPeriodStats(scope, songs, stats, favorites)
    }
    ReplayPeriodStatsCache.put(scope, stats, songs, favorites, computed)
}

internal object ReplayPeriodStatsCache {
    private val lock = Any()
    private var ownerStats: ListenStatsUiData? = null
    private var ownerSongs: List<YosMediaItem>? = null
    private var ownerFavorites: List<YosMediaItem>? = null
    private val entries = LinkedHashMap<ReplayScope, ReplayPeriodStats>(8, 0.75f, true)

    fun peek(
        scope: ReplayScope,
        stats: ListenStatsUiData,
        songs: List<YosMediaItem>,
        favorites: List<YosMediaItem>
    ): ReplayPeriodStats? = synchronized(lock) {
        if (ownerStats === stats && ownerSongs === songs && ownerFavorites === favorites) {
            entries[scope]
        } else null
    }

    fun put(
        scope: ReplayScope,
        stats: ListenStatsUiData,
        songs: List<YosMediaItem>,
        favorites: List<YosMediaItem>,
        value: ReplayPeriodStats
    ) = synchronized(lock) {
        if (ownerStats !== stats || ownerSongs !== songs || ownerFavorites !== favorites) {
            entries.clear()
            ownerStats = stats
            ownerSongs = songs
            ownerFavorites = favorites
        }
        entries[scope] = value
        while (entries.size > 8) {
            val eldest = entries.entries.iterator()
            if (eldest.hasNext()) {
                eldest.next()
                eldest.remove()
            } else break
        }
    }
}

internal suspend fun prewarmListenStatsUiData(): ListenStatsUiData? {
    val key = currentStatsKey()
    listenStatsCache?.takeIf { it.key == key }?.let { return it.data }
    return listenStatsComputeMutex.withLock {
        val hit = listenStatsCache
        if (hit?.key == key) return@withLock hit.data
        val computed = withContext(Dispatchers.Default) {
            runCatching { computeListenStatsUiData(key.songs) }
        }.getOrElse {
            android.util.Log.e("Flamingo", "听歌统计预热失败", it)
            return@withLock null
        }
        if (key == currentStatsKey()) {
            listenStatsCache = ListenStatsSnapshot(key, computed)
        }
        computed
    }
}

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
