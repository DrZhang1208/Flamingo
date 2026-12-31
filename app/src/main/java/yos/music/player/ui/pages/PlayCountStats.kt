package yos.music.player.ui.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberLibrarySearch
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.widgets.basic.FavoriteTrackStar
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.NowPlayingAudioBars
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleSearchConfig
import java.util.Locale

@Stable
data class SongPlayCountEntry(
    val rank: Int,
    val song: YosMediaItem,
    val playCount: Int,
    val listenDurationMs: Long
)

@Stable
internal data class PlayCountSummary(
    val totalSongs: Int,
    val playedSongs: Int,
    val totalPlays: Int
)

@Stable
internal class CachedPlayCountData(
    val entries: List<SongPlayCountEntry>,
    val summary: PlayCountSummary
) {
    // Materialize the playback list once, only if the user starts this ranking.
    val queue: List<YosMediaItem> by lazy { entries.map { it.song } }
}

internal object PlayCountStatsCache {
    private class Snapshot(val key: StatsKey, val data: CachedPlayCountData)

    @Volatile
    private var cache: Snapshot? = null

    fun peek(key: StatsKey): CachedPlayCountData? = cache?.takeIf { it.key == key }?.data

    fun peek(songs: List<YosMediaItem>, version: Int, countVersion: Long = 0L) =
        peek(StatsKey(songs, version, countVersion))

    fun warm(
        songs: List<YosMediaItem>,
        version: Int,
        playCounts: Map<String, Int>,
        durations: Map<String, Long>,
        keyOf: (YosMediaItem) -> String? = { it.uri?.toString() }
    ): CachedPlayCountData = checkNotNull(warm(StatsKey(songs, version, 0L), { true }) {
        rankSongs(songs, playCounts, durations, keyOf)
    })

    // The UI only peeks. Recheck after acquiring the lock and again after ranking:
    // a cancelled or superseded request must never evict the latest result.
    @Synchronized
    fun warm(
        key: StatsKey,
        isCurrent: () -> Boolean,
        build: () -> CachedPlayCountData
    ): CachedPlayCountData? {
        peek(key)?.let { return it }
        if (!isCurrent()) return null
        val built = build()
        if (!isCurrent()) return null
        cache = Snapshot(key, built)
        return built
    }

    @Synchronized
    fun clear() {
        cache = null
    }
}

internal suspend fun prewarmPlayCountStatsCache(key: StatsKey) {
    if (key.songs.isEmpty() || PlayCountStatsCache.peek(key) != null) return
    withContext(Dispatchers.Default) {
        PlayCountStatsCache.warm(key, { isActive && key == currentStatsKey() }) {
            rankSongs(
                key.songs,
                MusicLibrary.getPlayCountSnapshot(),
                ListenStatsLibrary.getDurationSnapshot()
            ) { it.uri?.toString() }
        }
    }
}

private class RankingCandidate(
    val song: YosMediaItem,
    val count: Int,
    val durationMs: Long,
    val key: String
) {
    val title = song.title.orEmpty().lowercase(Locale.ROOT)
}

// Avoid boxing numeric keys or lowercasing titles on every comparison.
private val rankingOrder = Comparator<RankingCandidate> { a, b ->
    var order = b.count.compareTo(a.count)
    if (order == 0) order = b.durationMs.compareTo(a.durationMs)
    if (order == 0) order = a.title.compareTo(b.title)
    if (order == 0) order = a.key.compareTo(b.key)
    order
}

private fun rankSongs(
    songs: List<YosMediaItem>,
    playCounts: Map<String, Int>,
    durations: Map<String, Long>,
    keyOf: (YosMediaItem) -> String?
): CachedPlayCountData {
    val candidates = ArrayList<RankingCandidate>(songs.size)
    val summary = summarizePlays(songs, playCounts, keyOf) { song, key, count ->
        val duration = (key?.let(durations::get) ?: 0L).coerceAtLeast(0L)
        candidates.add(RankingCandidate(song, count, duration, key.orEmpty()))
    }
    candidates.sortWith(rankingOrder)
    val entries = candidates.mapIndexed { index, candidate ->
        SongPlayCountEntry(index + 1, candidate.song, candidate.count, candidate.durationMs)
    }
    return CachedPlayCountData(entries, summary)
}

internal fun computePlayCountSummary(
    songs: List<YosMediaItem>,
    playCounts: Map<String, Int>,
    keyOf: (YosMediaItem) -> String? = { it.uri?.toString() }
): PlayCountSummary = summarizePlays(songs, playCounts, keyOf) { _, _, _ -> }

private inline fun summarizePlays(
    songs: List<YosMediaItem>,
    playCounts: Map<String, Int>,
    keyOf: (YosMediaItem) -> String?,
    accept: (YosMediaItem, String?, Int) -> Unit
): PlayCountSummary {
    var playedSongs = 0
    var totalPlays = 0
    for (song in songs) {
        val key = keyOf(song)
        val count = (key?.let(playCounts::get) ?: 0).coerceAtLeast(0)
        if (count > 0) {
            playedSongs++
            totalPlays += count
        }
        accept(song, key, count)
    }
    return PlayCountSummary(songs.size, playedSongs, totalPlays)
}

private fun matchesRanking(entry: SongPlayCountEntry, query: String): Boolean {
    val song = entry.song
    // Individual artists are trimmed substrings of the original artist field.
    return song.title?.contains(query, ignoreCase = true) == true ||
        song.album?.contains(query, ignoreCase = true) == true ||
        song.artists?.contains(query, ignoreCase = true) == true
}

/** Filtering preserves each song's global rank. */
internal fun buildSongPlayCountRanking(
    songs: List<YosMediaItem>,
    playCounts: Map<String, Int>,
    durations: Map<String, Long> = emptyMap(),
    query: String = "",
    keyOf: (YosMediaItem) -> String? = { it.uri?.toString() }
): List<SongPlayCountEntry> {
    val entries = rankSongs(songs, playCounts, durations, keyOf).entries
    val text = query.trim()
    return if (text.isEmpty()) entries else entries.filter { matchesRanking(it, text) }
}

@Composable
fun PlayCountStatsPage(
    navController: NavController,
    onBack: () -> Unit
) {
    val stats = currentStatsKey()
    val noSongs = stats.songs.isEmpty()
    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val landscapeEndInset = LocalLandscapeEndInset.current
    val scope = rememberCoroutineScope()

    var searchText by rememberSaveable { mutableStateOf("") }

    val dataState by produceState(PlayCountStatsCache.peek(stats), stats) {
        val loaded = PlayCountStatsCache.peek(stats) ?: withContext(Dispatchers.Default) {
            PlayCountStatsCache.warm(stats, { isActive && stats == currentStatsKey() }) {
                rankSongs(
                    stats.songs, MusicLibrary.getPlayCountSnapshot(),
                    ListenStatsLibrary.getDurationSnapshot()
                ) { it.uri?.toString() }
            }
        }
        if (stats == currentStatsKey()) value = loaded
    }
    val query = remember { derivedStateOf { searchText.trim() } }
    val data = dataState
    val filtered = rememberLibrarySearch(data?.entries.orEmpty(), query, ::matchesRanking)
    val visible = remember(data, LibraryRef(filtered)) {
        if (data == null || filtered === data.entries) data else CachedPlayCountData(filtered, data.summary)
    }
    val summary = data?.summary

    val songSearchPlaceholder = stringResource(R.string.page_library_search_songs)
    Title(
        title = stringResource(R.string.mine_bento_listen_stats),
        onBack = onBack,
        searchConfig = if (!noSongs) {
            TitleSearchConfig(
                query = searchText,
                onQueryChange = { searchText = it },
                placeholder = songSearchPlaceholder
            )
        } else null
    ) {
        if (noSongs) {
            item("play_count_no_song") { MusicEmptyState(stringResource(R.string.tip_no_song)) }
            return@Title
        }

        if (!SettingsLibrary.ListenHistory) {
            item("play_count_disabled_hint") {
                Text(
                    text = stringResource(R.string.play_count_history_disabled_hint),
                    fontSize = 13.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp + landscapeEndInset, top = 10.dp)
                )
            }
        }

        if (summary != null) {
            item("play_count_header") {
                Text(
                    text = stringResource(
                        R.string.play_count_summary,
                        summary.playedSongs, summary.totalSongs, summary.totalPlays
                    ),
                    fontSize = 14.sp, lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp + landscapeEndInset, top = 2.dp, bottom = 12.dp)
                )
            }
        }

        val displayedEntries = visible?.entries.orEmpty()
        if (visible != null && displayedEntries.isEmpty()) {
            item("play_count_empty_filtered") { MusicEmptyState(stringResource(R.string.play_count_empty_search)) }
        } else if (visible != null) {
            itemsIndexed(
                items = displayedEntries,
                key = { _, entry -> entry.rank },
                contentType = { _, _ -> "play_count_song" }
            ) { index, entry ->
                key(entry.song.uri ?: entry.song.mediaId) {
                    PlayCountSongRow(
                        entry = entry,
                        isDownloaded = entry.song.uri?.toString() in completedUris,
                        navController = navController
                    ) {
                        scope.launch(Dispatchers.Default) {
                            MediaController.prepare(entry.song, visible.queue, queueIndex = index)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayCountSongRow(
    entry: SongPlayCountEntry,
    isDownloaded: Boolean,
    navController: NavController,
    onClick: () -> Unit
) {
    val song = entry.song
    val isPlaying by remember(song.uri) {
        derivedStateOf { song.uri != null && MediaController.musicPlaying.value?.uri == song.uri }
    }
    val colors = MaterialTheme.colorScheme
    val subtitle = remember(song.artists, song.album) {
        buildString {
            append(song.artistsName ?: defaultArtistsName)
            song.album?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
        }
    }
    val isTopThree = entry.playCount > 0 && entry.rank <= 3
    Row(
        // SongMenuIcon applies the landscape cutout inset itself.
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(start = 6.dp, end = 20.dp).heightIn(min = 68.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FavoriteTrackStar(
            isFavorite = FavPlayListLibrary.isFavorite(song),
            tint = colors.primary
        )
        Box(
            modifier = Modifier.widthIn(min = 30.dp).padding(end = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (isPlaying) {
                NowPlayingAudioBars(
                    isActivelyPlaying = MediaViewModelObject.isPlaying.value,
                    color = colors.primary
                )
            } else {
                Text(
                    text = entry.rank.toString(),
                    fontSize = if (entry.rank < 100) 16.sp else 13.sp,
                    fontWeight = if (isTopThree) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isTopThree) colors.primary else colors.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        ShadowImageWithCache(
            dataLambda = { song.thumb },
            contentDescription = null,
            modifier = Modifier.size(52.dp),
            cornerRadius = 10.dp,
            shadowAlpha = 0f,
            imageQuality = ImageQuality.LOW
        )
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(
                text = song.title ?: defaultTitle,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 16.sp, lineHeight = 21.sp,
                color = if (isPlaying) colors.primary else colors.onSurface
            )
            Text(
                text = subtitle,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp, lineHeight = 18.sp,
                color = colors.onSurfaceVariant
            )
        }
        Text(
            text = stringResource(R.string.play_count_times, entry.playCount),
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
            color = if (entry.playCount > 0) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 90.dp)
        )
        if (isDownloaded) OfflineDownloadedBadge(Modifier.padding(start = 6.dp, end = 2.dp))
        SongMenuIcon(song, navController)
    }
}
