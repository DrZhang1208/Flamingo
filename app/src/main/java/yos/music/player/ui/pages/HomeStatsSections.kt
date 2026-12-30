package yos.music.player.ui.pages

import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.outlined.CalendarBadgePlus
import io.github.alexzhirkevich.cupertino.icons.outlined.ClockArrowCirclepath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon

// Let clickable create the interaction source and animation only on first use.
internal fun Modifier.musicPress(onClick: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = MusicPress, role = Role.Button, onClick = onClick)

private data object MusicPress : IndicationNodeFactory {
    private val spec = spring<Float>(dampingRatio = 0.78f, stiffness = 610f)

    override fun create(interactionSource: InteractionSource): Modifier.Node = object : Modifier.Node(), DrawModifierNode {
        private lateinit var zoom: Animatable<Float, *>

        override fun onAttach() {
            zoom = Animatable(1f)
            coroutineScope.launch {
                interactionSource.interactions.filterIsInstance<PressInteraction>().collectLatest {
                    zoom.animateTo(if (it is PressInteraction.Press) 0.955f else 1f, spec)
                }
            }
        }

        override fun ContentDrawScope.draw() {
            val factor = zoom.value
            if (factor == 1f) drawContent()
            else scale(factor) { this@draw.drawContent() }
        }
    }
}

@Composable
internal fun MusicSectionTitle(text: String) {
    Text(
        text = text, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current,
            top = 24.dp, bottom = 10.dp).semantics { heading() }
    )
}

@Composable
internal fun MusicEmptyState(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current,
            top = 34.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(painterResource(R.drawable.ic_library_link_icon_songs), null, Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary)
        Text(text, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) TextButton(onClick = onAction) {
            Text(action, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
}

@Composable
internal fun HomeQuickEntries(navController: NavController, songs: List<YosMediaItem>, stats: ListenStatsUiData?) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val favorites = FavPlayListLibrary.favPlayList.size

    fun openList(title: String, kind: LibraryListKind, load: () -> List<YosMediaItem>) {
        scope.launch {
            val tracks = withContext(Dispatchers.Default) { load() }
            LibraryObject.setTargetListWithTitle(title, tracks, kind)
            navController.toUI(UI.NormalMusic)
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)) {
        val showCounts = maxWidth >= 520.dp
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            QuickEntry(
                painterResource(R.drawable.button_icon_shuffle), stringResource(R.string.home_quick_shuffle),
                stringResource(R.string.home_quick_shuffle_desc), showCounts, Modifier.weight(1f), highlighted = true
            ) { scope.launch(Dispatchers.IO) { MediaController.startWander() } }
            QuickEntry(
                painterResource(R.drawable.ic_nowplaying_favorited), stringResource(R.string.home_quick_favorites),
                stringResource(R.string.home_entry_songs_count, favorites), showCounts, Modifier.weight(1f)
            ) {
                LibraryObject.setTargetListWithTitle(context.getString(R.string.page_library_playlists_fav_title),
                    emptyList(), LibraryListKind.PLAYLIST)
                navController.toUI(UI.NormalMusic)
            }
            QuickEntry(
                rememberVectorPainter(CupertinoIcons.Outlined.ClockArrowCirclepath),
                stringResource(R.string.listen_stats_recent_songs),
                stringResource(R.string.home_entry_songs_count, stats?.recentSongCount ?: 0), showCounts, Modifier.weight(1f)
            ) {
                openList(context.getString(R.string.listen_stats_recent_songs), LibraryListKind.RECENT_PLAYED) {
                    val recent = ListenStatsLibrary.getRecentUris(200)
                    if (recent.isEmpty()) emptyList() else {
                        val byUri = MusicLibrary.indexSongs(MusicLibrary.songs)
                        recent.mapNotNull { byUri[Uri.parse(it)] }
                    }
                }
            }
            QuickEntry(
                rememberVectorPainter(CupertinoIcons.Outlined.CalendarBadgePlus),
                stringResource(R.string.home_quick_recent_added), stringResource(R.string.home_entry_songs_count, songs.size),
                showCounts, Modifier.weight(1f)
            ) {
                openList(context.getString(R.string.home_quick_recent_added), LibraryListKind.RECENT_ADDED) {
                    MusicLibrary.songs.sortedByDescending { it.addDate ?: 0L }
                }
            }
        }
    }
}

@Composable
private fun QuickEntry(
    painter: Painter, title: String, subtitle: String, showCounts: Boolean,
    modifier: Modifier, highlighted: Boolean = false, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.musicPress(onClick).semantics { if (!showCounts) stateDescription = subtitle }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            painter = painter, contentDescription = null,
            tint = if (highlighted) Color.White else colors.primary,
            modifier = Modifier.size(48.dp)
                .background(if (highlighted) colors.primary else colors.surfaceVariant, CircleShape)
                .padding(12.dp)
        )
        Text(title, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 7.dp))
        if (showCounts) Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
    }
}

@Composable
internal fun HomeListenStatsCard(navController: NavController, stats: ListenStatsUiData) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current,
        top = 24.dp, bottom = 10.dp).musicPress { navController.toUI(UI.ListenStats) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.listen_stats_title), fontSize = 21.sp, lineHeight = 26.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.primary)
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                AnimatedListenDurationText(stats.totalDurationMs, fontSize = 26.sp)
                Text(stringResource(R.string.listen_stats_week_and_plays,
                    formatHoursMinutes(LocalContext.current, stats.weekDurationMs), stats.weekPlays),
                    fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp))
            }
            ListenBarsChart(stats.weekDaily, Modifier.width(100.dp), barHeight = 46.dp, barWidth = 8.dp, animate = false)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeSongsSection(navController: NavController, songs: List<YosMediaItem>) {
    if (songs.isEmpty()) return
    val scope = rememberCoroutineScope()
    val columns = remember(songs) { songs.chunked(3) }
    val listState = rememberTransitionListState(nestedCount = 3)
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Measure the actual content pane, including when a rail or cutout
        // occupies one side of a narrow landscape window.
        val available = (maxWidth - 40.dp - endInset).coerceAtLeast(1.dp)
        val visible = (available / 286.dp).toInt().coerceIn(1, 4)
        val peek = if (columns.size > visible) 22.dp else 0.dp
        val columnWidth = (available - 20.dp * (visible - 1) - peek).coerceAtLeast(1.dp) / visible
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            flingBehavior = rememberSnapFlingBehavior(listState, SnapPosition.Start)
        ) {
            itemsIndexed(columns, key = { i, _ -> i }, contentType = { _, _ -> "recent_column" }) { i, column ->
                Column(Modifier.width(columnWidth).heightIn(min = 66.dp * minOf(3, songs.size))) {
                    column.forEachIndexed { row, song ->
                        RecentSongItem(song, navController) {
                            scope.launch(Dispatchers.IO) {
                                MediaController.prepare(song, songs, queueIndex = i * 3 + row)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentSongItem(song: YosMediaItem, navController: NavController, onClick: () -> Unit) {
    val isPlaying by remember(song.uri) {
        derivedStateOf { song.uri != null && MediaController.musicPlaying.value?.uri == song.uri }
    }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(66.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShadowImageWithCache(
            dataLambda = { song.thumb }, contentDescription = null,
            modifier = Modifier.size(52.dp), cornerRadius = 10.dp,
            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
        )
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(
                text = song.title ?: defaultTitle, fontSize = 16.sp, lineHeight = 20.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) colors.primary else colors.onSurface
            )
            Text(
                text = song.artistsName ?: defaultArtistsName, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant
            )
        }
        SongMenuIcon(music = song, navController = navController)
    }
}
