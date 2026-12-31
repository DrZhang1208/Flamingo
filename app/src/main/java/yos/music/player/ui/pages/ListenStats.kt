package yos.music.player.ui.pages

import android.net.Uri
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.albums.loadAlbumSample
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title
import kotlin.math.abs

@Composable
internal fun AnimatedListenDurationText(ms: Long, fontSize: TextUnit) {
    val context = LocalContext.current
    Text(
        text = remember(context, ms) { formatHoursMinutes(context, ms.coerceAtLeast(0L)) },
        fontSize = fontSize, lineHeight = fontSize * 1.18f, fontWeight = FontWeight.Bold,
        maxLines = 2, overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun ListenStatsPage(navController: NavController) {
    val history = SettingsLibrary.ListenHistory
    val stats = if (history) rememberListenStatsUiData() else null
    var weekMode by rememberSaveable { mutableStateOf(true) }
    val topSongs = (if (weekMode) stats?.topSongsWeek else stats?.topSongsAll).orEmpty()
    val topArtists = (if (weekMode) stats?.topArtistsWeek else stats?.topArtistsAll).orEmpty()
    val topAlbums = (if (weekMode) stats?.topAlbumsWeek else stats?.topAlbumsAll).orEmpty()
    val queue = remember(topSongs) { topSongs.map { it.song } }
    val scope = rememberCoroutineScope()
    fun play(index: Int) {
        scope.launch(Dispatchers.IO) { MediaController.prepare(queue[index], queue, queueIndex = index) }
    }

    Title(title = stringResource(R.string.listen_stats_title), onBack = { navController.popBackStack() }) {
        if (!history) {
            item("listen_stats_disabled") {
                MusicEmptyState(stringResource(R.string.listen_stats_disabled), stringResource(R.string.page_settings_title)) {
                    navController.toUI(UI.Settings.Main)
                }
            }
            return@Title
        }
        if (stats == null) {
            item("listen_stats_empty") { MusicEmptyState(stringResource(R.string.listen_stats_empty)) }
            return@Title
        }

        item("listen_range_selector") { ListenRangeSelector(weekMode) { weekMode = it } }
        item("listen_summary") { ListenSummary(stats, weekMode) }
        if (topSongs.isNotEmpty() || topArtists.isNotEmpty() || topAlbums.isNotEmpty()) {
            item("listen_favorites") {
                ListenHighlights(navController, topSongs.firstOrNull(), topAlbums.firstOrNull(), topArtists.firstOrNull()) {
                    play(0)
                }
            }
        } else {
            item("listen_no_highlights") {
                Text(stringResource(R.string.listen_stats_not_enough_data),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
        if (weekMode) {
            item("listen_week_chart") { ListenWeekChartCard(stats) }
            item("listen_facts") { ListenFactChips(stats) }
            item("listen_time_of_day") { ListenTimeOfDayCard(stats.hourHistogramWeek) }
        }
        if (topSongs.isNotEmpty()) {
            item("listen_top_songs_header") { MusicSectionTitle(stringResource(R.string.listen_stats_top_songs)) }
            itemsIndexed(topSongs, key = { index, row -> row.song.uri ?: index },
                contentType = { _, _ -> "listen_top_song" }) { index, entry ->
                TopSongRow(entry, index + 1) { play(index) }
            }
        }
        if (topArtists.isNotEmpty()) {
            item("listen_top_artists") {
                MusicSectionTitle(stringResource(R.string.listen_stats_top_artists))
                TopArtistRow(navController, topArtists)
            }
        }
        if (topAlbums.isNotEmpty()) {
            item("listen_top_albums") {
                MusicSectionTitle(stringResource(R.string.listen_stats_top_albums))
                TopAlbumRow(navController, topAlbums, showPlays = true)
            }
        }
    }
}

@Composable
private fun ListenRangeSelector(weekMode: Boolean, onSelect: (Boolean) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)) {
        BoxWithConstraints(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().height(44.dp).clip(SmoothPillShape)
                .background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp)
        ) {
            val half = maxWidth / 2
            val x by animateDpAsState(if (weekMode) 0.dp else half, spring(dampingRatio = 0.85f,
                stiffness = 480f), label = "ListeningRange")
            Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.width(half).fillMaxHeight()
                .background(MaterialTheme.colorScheme.background, SmoothPillShape))
            Row(Modifier.fillMaxSize().selectableGroup()) {
                for (week in listOf(true, false)) {
                    val active = weekMode == week
                    Box(Modifier.weight(1f).fillMaxHeight().clip(SmoothPillShape)
                        .selectable(active, role = Role.Tab, onClick = { onSelect(week) }),
                        contentAlignment = Alignment.Center) {
                        Text(stringResource(if (week) R.string.listen_stats_week else R.string.listen_stats_all),
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, fontSize = 15.sp,
                            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListenSummary(stats: ListenStatsUiData, week: Boolean) {
    val duration = if (week) stats.weekDurationMs else stats.totalDurationMs
    val plays = if (week) stats.weekPlays else stats.totalPlays
    val count = if (week) stats.weekDistinctSongs else stats.totalDistinctSongs
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current,
            top = 22.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(stringResource(R.string.listen_stats_listen_duration), color = colors.onSurfaceVariant,
            fontSize = 14.sp, lineHeight = 18.sp)
        AnimatedListenDurationText(duration, 34.sp)
        val caption = stringResource(R.string.listen_stats_songs_count, count) + " · " +
            stringResource(R.string.listen_stats_plays_only, plays)
        Text(caption, fontSize = 14.sp, lineHeight = 19.sp, color = colors.onSurfaceVariant)
        if (week && stats.lastWeekDurationMs > 0 && duration > 0) {
            val delta = ((duration - stats.lastWeekDurationMs) * 100L / stats.lastWeekDurationMs).toInt()
            Text(stringResource(if (delta >= 0) R.string.listen_stats_vs_last_week_up
                else R.string.listen_stats_vs_last_week_down, abs(delta)), color = colors.primary,
                fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}

private fun NavController.openAlbum(name: String) {
    LibraryObject.setTargetAlbumName(name)
    toUI(UI.AlbumInfo)
}

private fun NavController.openArtist(name: String) {
    LibraryObject.setTargetArtistName(name)
    toUI(UI.ArtistInfo)
}

@Composable
private fun ListenHighlights(
    nav: NavController, song: TopSongEntry?, album: TopAlbumEntry?, artist: TopArtistEntry?, play: () -> Unit
) {
    val context = LocalContext.current
    @Composable
    fun details(plays: Int, duration: Long): String {
        val count = stringResource(R.string.listen_stats_plays_only, plays)
        return if (duration > 0) count + " · " + formatHoursMinutes(context, duration) else count
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (song != null) {
            ListenHighlight(Modifier.weight(1f), song.song.thumb, stringResource(R.string.listen_stats_fav_song),
                song.song.title ?: defaultTitle, details(song.plays, song.durationMs), onClick = play)
        }
        if (album != null) {
            ListenHighlight(Modifier.weight(1f), album.representative.thumb, stringResource(R.string.listen_stats_fav_album),
                album.name, stringResource(R.string.listen_stats_album_subtitle,
                    album.representative.artistsName ?: defaultArtistsName, album.plays)) { nav.openAlbum(album.name) }
        }
        if (artist != null) {
            ListenHighlight(Modifier.weight(1f), artist.thumb, stringResource(R.string.listen_stats_fav_artist),
                artist.name, details(artist.plays, artist.durationMs), round = true) { nav.openArtist(artist.name) }
        }
    }
}

@Composable
private fun ListenHighlight(
    modifier: Modifier, thumb: Uri?, label: String, title: String, detail: String, round: Boolean = false, onClick: () -> Unit
) {
    Column(modifier.musicPress(onClick)) {
        BoxWithConstraints(Modifier.widthIn(max = 182.dp).fillMaxWidth()) {
            if (round) ArtistCircleAvatar(thumb, maxWidth)
            else ShadowImageWithCache({ thumb }, null, Modifier.size(maxWidth), cornerRadius = 12.dp,
                shadowAlpha = 0f, imageQuality = ImageQuality.HIGH)
        }
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 9.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TopSongRow(entry: TopSongEntry, rank: Int, onClick: () -> Unit) {
    val song = entry.song
    val playing by remember(song.uri) {
        derivedStateOf { song.uri != null && MediaController.musicPlaying.value?.uri == song.uri }
    }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current).height(68.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(rank.toString(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            color = if (playing || rank <= 3) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.width(30.dp))
        ShadowImageWithCache({ song.thumb }, null, Modifier.size(52.dp), cornerRadius = 10.dp,
            shadowAlpha = 0f, imageQuality = ImageQuality.LOW)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(song.title ?: defaultTitle, fontSize = 16.sp, lineHeight = 21.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing) colors.primary else colors.onSurface)
            Text(song.artistsName ?: defaultArtistsName, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
        }
        Column(Modifier.widthIn(max = 112.dp), horizontalAlignment = Alignment.End) {
            Text(stringResource(R.string.listen_stats_plays_count, entry.plays), fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (entry.durationMs > 0L) Text(formatHoursMinutes(LocalContext.current, entry.durationMs),
                fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun TopArtistRow(navController: NavController, artists: List<TopArtistEntry>) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val playing = MediaController.musicPlaying.value?.artists
    val active = remember(playing) { MediaController.musicPlaying.value?.artistsList.orEmpty() }
    LazyRow(
        state = rememberTransitionListState(nestedCount = 4),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(artists, key = { _, entry -> entry.name }) { _, entry ->
            Column(Modifier.width(96.dp).musicPress {
                entry.thumb?.let { uri -> scope.launch { loadAlbumSample(context, uri) } }
                navController.openArtist(entry.name)
            },
                horizontalAlignment = Alignment.CenterHorizontally) {
                ArtistCircleAvatar(entry.thumb, 94.dp)
                Text(entry.name, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
                    color = if (entry.name in active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.listen_stats_plays_count, entry.plays), fontSize = 12.sp,
                    lineHeight = 16.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ArtistCircleAvatar(thumb: Uri?, diameter: Dp) {
    val context = LocalContext.current
    val request = remember(context, thumb) {
        ImageRequest.Builder(context).data(thumb).size(400).precision(Precision.INEXACT)
            .error(R.drawable.songcredits_monogram_person)
            .placeholder(R.drawable.songcredits_monogram_person)
            .fallback(R.drawable.songcredits_monogram_person)
            .build()
    }
    AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(diameter).clip(CircleShape))
}

@Composable
internal fun TopAlbumRow(navController: NavController, albums: List<TopAlbumEntry>, showPlays: Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = (maxWidth - 40.dp - endInset).coerceAtLeast(1.dp)
        val card = ((available - 28.dp) * 0.44f).coerceIn(112.dp, 164.dp)
        LazyRow(
            state = rememberTransitionListState(nestedCount = 3),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(albums, key = { _, entry -> entry.name }) { _, entry ->
                Column(Modifier.width(card).musicPress {
                    entry.representative.thumb?.let { uri -> scope.launch { loadAlbumSample(context, uri) } }
                    navController.openAlbum(entry.name)
                }) {
                    ShadowImageWithCache({ entry.representative.thumb }, null,
                        Modifier.size(card), cornerRadius = 12.dp, shadowAlpha = 0f, imageQuality = ImageQuality.HIGH)
                    Text(entry.name, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    Text(if (showPlays) stringResource(R.string.listen_stats_plays_count, entry.plays)
                        else entry.representative.artistsName ?: defaultArtistsName,
                        fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
