package yos.music.player.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberLibrarySearch
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.SearchTextField
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.songMenuTrigger
import java.util.Locale

private val PlayCountBadgeShape = YosRoundedCornerShape(8.dp)
private val PlayCountNoticeShape = YosRoundedCornerShape(12.dp)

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
    val isDark = isFlamingoInDarkMode()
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

    Title(
        title = stringResource(id = R.string.listen_stats_title),
        onBack = onBack
    ) {
        if (noSongs) {
            item("play_count_no_song") {
                Text(
                    text = stringResource(id = R.string.tip_no_song),
                    fontSize = 18.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 24.dp)
                        .alpha(0.6f)
                )
            }
            return@Title
        }

        if (!SettingsLibrary.ListenHistory) {
            item("play_count_disabled_hint") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp + landscapeEndInset, top = 4.dp, bottom = 6.dp)
                        .clip(PlayCountNoticeShape)
                        .background((Color.Black withNight Color.White).copy(alpha = if (isDark) 0.08f else 0.05f))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = stringResource(id = R.string.play_count_history_disabled_hint),
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        color = (Color.Black withNight Color.White).copy(alpha = 0.65f)
                    )
                }
            }
        }

        item("play_count_search") {
            val keyboardController = LocalSoftwareKeyboardController.current
            SearchTextField(
                text = searchText,
                placeholder = stringResource(id = R.string.page_library_search_songs),
                onValueChange = { searchText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 4.dp)
                    .padding(end = landscapeEndInset),
                onSearch = {
                    if (searchText.isNotEmpty()) {
                        keyboardController?.hide()
                    }
                }
            )
        }

        item("play_count_header") {
            Text(
                text = if (summary != null) {
                    stringResource(
                        id = R.string.play_count_summary,
                        summary.playedSongs,
                        summary.totalSongs,
                        summary.totalPlays
                    )
                } else {
                    ""
                },
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = (Color.Black withNight Color.White).copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 20.dp,
                        end = 20.dp + landscapeEndInset,
                        top = 10.dp,
                        bottom = 8.dp
                    )
            )
        }

        val displayedEntries = visible?.entries.orEmpty()
        if (visible != null && displayedEntries.isEmpty()) {
            item("play_count_empty_filtered") {
                Text(
                    text = stringResource(id = R.string.play_count_empty_search),
                    fontSize = 15.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 28.dp)
                        .alpha(0.55f),
                    textAlign = TextAlign.Center
                )
            }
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
                        navController = navController,
                        isDark = isDark,
                        onClick = {
                            scope.launch(Dispatchers.Default) {
                                MediaController.prepare(entry.song, visible.queue, queueIndex = index)
                            }
                        }
                    )
                }
                if (index < displayedEntries.lastIndex) {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 106.dp, end = 22.dp + landscapeEndInset)
                            .alpha(0.12f)
                            .height(0.5.dp)
                            .background(Color.Black withNight Color.White)
                    )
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
    isDark: Boolean,
    onClick: () -> Unit
) {
    val isPlaying by remember(entry.song.uri) {
        derivedStateOf { MediaController.musicPlaying.value?.uri == entry.song.uri }
    }
    val highlightColor = MaterialTheme.colorScheme.primary
    val normalColor = Color.Black withNight Color.White
    val subtitleText = remember(entry.song.artists, entry.song.album) {
        buildString {
            append(entry.song.artistsName ?: defaultArtistsName)
            entry.song.album?.let { append(" · $it") }
        }
    }
    val isTopThree = entry.playCount > 0 && entry.rank <= 3
    val badgeBg = if (entry.playCount > 0) {
        highlightColor.copy(alpha = if (isDark) 0.18f else 0.10f)
    } else {
        normalColor.copy(alpha = 0.05f)
    }
    val badgeTextColor = if (entry.playCount > 0) {
        highlightColor
    } else {
        normalColor.copy(alpha = 0.40f)
    }

    Row(
        modifier = Modifier
            .height(64.dp)
            .fillMaxWidth()
            .songMenuTrigger(onClick = onClick, onLongClick = {})
            .padding(start = 18.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = entry.rank.toString(),
            fontSize = if (isTopThree) 15.sp else 13.5.sp,
            fontWeight = if (isTopThree) FontWeight.Bold else FontWeight.Medium,
            color = when {
                isPlaying -> highlightColor
                isTopThree -> highlightColor
                else -> normalColor.copy(alpha = 0.42f)
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.width(32.dp)
        )
        ShadowImageWithCache(
            dataLambda = { entry.song.thumb },
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            cornerRadius = 6.dp,
            shadowAlpha = 0f,
            imageQuality = ImageQuality.LOW
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 8.dp)
        ) {
            Text(
                text = entry.song.title ?: defaultTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 15.5.sp,
                lineHeight = 16.sp,
                color = if (isPlaying) highlightColor else normalColor
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 3.dp)
            ) {
                if (isDownloaded) {
                    OfflineDownloadedBadge()
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = subtitleText,
                    modifier = Modifier.alpha(0.5f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.5.sp,
                    lineHeight = 13.sp,
                    color = if (isPlaying) highlightColor.copy(alpha = 0.7f) else normalColor
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(PlayCountBadgeShape)
                .background(badgeBg)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(id = R.string.play_count_times, entry.playCount),
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = if (entry.playCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                color = badgeTextColor,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(8.dp))
        SongMenuIcon(entry.song, navController)
    }
}
