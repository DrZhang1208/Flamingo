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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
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
internal data class CachedPlayCountData(
    val entries: List<SongPlayCountEntry>,
    val summary: PlayCountSummary,
    val queue: List<YosMediaItem>
)

internal object PlayCountStatsCache {
    @Volatile
    private var cache: CachedPlayCountData? = null

    @Volatile
    private var cachedSongsRef: List<YosMediaItem>? = null

    @Volatile
    private var cachedSongsSize: Int = -1

    @Volatile
    private var cachedVersion: Int = Int.MIN_VALUE

    fun peek(songs: List<YosMediaItem>, version: Int): CachedPlayCountData? {
        return if (
            cachedVersion == version &&
            cachedSongsRef === songs &&
            cachedSongsSize == songs.size
        ) {
            cache
        } else {
            null
        }
    }

    fun warm(
        songs: List<YosMediaItem>,
        version: Int,
        playCounts: Map<String, Int>,
        durations: Map<String, Long>,
        keyOf: (YosMediaItem) -> String? = { it.uri?.toString() }
    ): CachedPlayCountData {
        peek(songs, version)?.let { return it }
        val entries = buildSongPlayCountRanking(songs, playCounts, durations, keyOf = keyOf)
        val summary = computePlayCountSummary(songs, playCounts, keyOf = keyOf)
        val built = CachedPlayCountData(
            entries = entries,
            summary = summary,
            queue = entries.map { it.song }
        )
        cache = built
        cachedSongsRef = songs
        cachedSongsSize = songs.size
        cachedVersion = version
        return built
    }

    fun clear() {
        cache = null
        cachedSongsRef = null
        cachedSongsSize = -1
        cachedVersion = Int.MIN_VALUE
    }
}

/**
 * Pure JVM-testable ranking builder for the play-count list.
 * Sorts ALL songs deterministically first so search filtering preserves global rank.
 */
internal fun buildSongPlayCountRanking(
    songs: List<YosMediaItem>,
    playCounts: Map<String, Int>,
    durations: Map<String, Long> = emptyMap(),
    query: String = "",
    keyOf: (YosMediaItem) -> String? = { it.uri?.toString() }
): List<SongPlayCountEntry> {
    if (songs.isEmpty()) return emptyList()

    val sorted = songs.asSequence()
        .map { song ->
            val key = keyOf(song)
            val count = (if (key != null) playCounts[key] ?: 0 else 0).coerceAtLeast(0)
            val durationMs = (if (key != null) durations[key] ?: 0L else 0L).coerceAtLeast(0L)
            Triple(song, count, durationMs)
        }
        .sortedWith(
            compareByDescending<Triple<YosMediaItem, Int, Long>> { it.second }
                .thenByDescending { it.third }
                .thenBy { (it.first.title ?: "").lowercase(Locale.ROOT) }
                .thenBy { keyOf(it.first) ?: "" }
        )
        .mapIndexed { index, (song, count, durationMs) ->
            SongPlayCountEntry(
                rank = index + 1,
                song = song,
                playCount = count,
                listenDurationMs = durationMs
            )
        }

    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return sorted.toList()

    return sorted.filter { entry ->
        val song = entry.song
        (song.title?.contains(normalizedQuery, ignoreCase = true) == true) ||
            (song.album?.contains(normalizedQuery, ignoreCase = true) == true) ||
            (song.artistsList?.any { it.contains(normalizedQuery, ignoreCase = true) } == true) ||
            (song.artists?.contains(normalizedQuery, ignoreCase = true) == true)
    }.toList()
}

internal fun computePlayCountSummary(
    songs: List<YosMediaItem>,
    playCounts: Map<String, Int>,
    keyOf: (YosMediaItem) -> String? = { it.uri?.toString() }
): PlayCountSummary {
    var playedSongs = 0
    var totalPlays = 0
    for (song in songs) {
        val key = keyOf(song) ?: continue
        val count = (playCounts[key] ?: 0).coerceAtLeast(0)
        if (count > 0) {
            playedSongs++
            totalPlays += count
        }
    }
    return PlayCountSummary(
        totalSongs = songs.size,
        playedSongs = playedSongs,
        totalPlays = totalPlays
    )
}

private fun filterSongPlayCountRanking(
    fullRanking: List<SongPlayCountEntry>,
    query: String
): List<SongPlayCountEntry> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return fullRanking

    return fullRanking.filter { entry ->
        val song = entry.song
        (song.title?.contains(normalizedQuery, ignoreCase = true) == true) ||
            (song.album?.contains(normalizedQuery, ignoreCase = true) == true) ||
            (song.artistsList?.any { it.contains(normalizedQuery, ignoreCase = true) } == true) ||
            (song.artists?.contains(normalizedQuery, ignoreCase = true) == true)
    }
}

@Composable
fun PlayCountStatsPage(
    navController: NavController,
    onBack: () -> Unit
) {
    val songs = MusicLibrary.songs
    val statsVersion = ListenStatsLibrary.version
    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val landscapeEndInset = LocalLandscapeEndInset.current
    val isDark = isFlamingoInDarkMode()
    val scope = rememberCoroutineScope()

    var searchText by rememberSaveable { mutableStateOf("") }

    val cachedHit = PlayCountStatsCache.peek(songs, statsVersion)
    val dataState by produceState<CachedPlayCountData?>(
        initialValue = cachedHit,
        key1 = songs,
        key2 = songs.size,
        key3 = statsVersion
    ) {
        val hit = PlayCountStatsCache.peek(songs, statsVersion)
        if (hit != null) {
            value = hit
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val counts = MusicLibrary.getPlayCountSnapshot()
            val durations = ListenStatsLibrary.getDurationSnapshot()
            PlayCountStatsCache.warm(songs, statsVersion, counts, durations)
        }
    }

    val isSearching = searchText.isNotBlank()
    val filteredResult by produceState<Pair<List<SongPlayCountEntry>, List<YosMediaItem>>>(
        initialValue = emptyList<SongPlayCountEntry>() to emptyList(),
        key1 = dataState,
        key2 = searchText
    ) {
        val data = dataState
        if (!isSearching || data == null) {
            value = emptyList<SongPlayCountEntry>() to emptyList()
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            val matched = filterSongPlayCountRanking(data.entries, query = searchText)
            matched to matched.map { it.song }
        }
    }

    val displayedEntries: List<SongPlayCountEntry>
    val playQueue: List<YosMediaItem>
    if (isSearching) {
        displayedEntries = filteredResult.first
        playQueue = filteredResult.second
    } else if (dataState != null) {
        val data = dataState!!
        displayedEntries = data.entries
        playQueue = data.queue
    } else {
        displayedEntries = emptyList()
        playQueue = emptyList()
    }
    val summary = dataState?.summary

    Title(
        title = stringResource(id = R.string.listen_stats_title),
        onBack = onBack
    ) {
        if (songs.isEmpty()) {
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

        if (dataState != null && displayedEntries.isEmpty()) {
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
        } else {
            itemsIndexed(
                items = displayedEntries,
                key = { _, entry -> entry.song.uri?.toString() ?: entry.song.hashCode() },
                contentType = { _, _ -> "play_count_song" }
            ) { index, entry ->
                PlayCountSongRow(
                    entry = entry,
                    isDownloaded = entry.song.uri?.toString() in completedUris,
                    navController = navController,
                    isDark = isDark,
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            MediaController.prepare(entry.song, playQueue)
                        }
                    }
                )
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
    val subtitleText = remember(entry.song.artistsName, entry.song.album) {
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
