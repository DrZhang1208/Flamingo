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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.outlined.CalendarBadgePlus
import io.github.alexzhirkevich.cupertino.icons.outlined.ClockArrowCirclepath
import io.github.alexzhirkevich.cupertino.icons.outlined.Shuffle
import io.github.alexzhirkevich.cupertino.icons.outlined.Star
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
import yos.music.player.ui.pages.settings.SettingsChevron
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon

private val HomeCardShape = YosRoundedCornerShape(16.dp)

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
internal fun MusicSectionTitle(text: String, onClick: (() -> Unit)? = null) {
    val paddingModifier = Modifier.padding(
        start = 20.dp,
        end = 20.dp + LocalLandscapeEndInset.current,
        top = 24.dp,
        bottom = 10.dp
    )
    if (onClick == null) {
        Text(
            text = text, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp,
            modifier = paddingModifier.semantics { heading() }
        )
    } else {
        Row(
            modifier = paddingModifier
                .clip(YosRoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp,
                modifier = Modifier.semantics { heading() }
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp).size(22.dp)
            )
        }
    }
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

private data class QuickEntryData(
    val painter: Painter,
    val title: String,
    val subtitle: String,
    val highlighted: Boolean = false,
    val onClick: () -> Unit
)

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

    val entries = listOf(
        QuickEntryData(
            painter = rememberVectorPainter(CupertinoIcons.Outlined.Shuffle),
            title = stringResource(R.string.home_quick_shuffle),
            subtitle = stringResource(R.string.home_quick_shuffle_desc),
            highlighted = true
        ) { scope.launch(Dispatchers.IO) { MediaController.startWander() } },
        QuickEntryData(
            painter = rememberVectorPainter(CupertinoIcons.Outlined.Star),
            title = stringResource(R.string.home_quick_favorites),
            subtitle = stringResource(R.string.home_entry_songs_count, favorites)
        ) {
            LibraryObject.setTargetListWithTitle(
                context.getString(R.string.page_library_playlists_fav_title),
                emptyList(),
                LibraryListKind.PLAYLIST
            )
            navController.toUI(UI.NormalMusic)
        },
        QuickEntryData(
            painter = rememberVectorPainter(CupertinoIcons.Outlined.ClockArrowCirclepath),
            title = stringResource(R.string.listen_stats_recent_songs),
            subtitle = stringResource(R.string.home_entry_songs_count, stats?.recentSongCount ?: 0)
        ) {
            openList(context.getString(R.string.listen_stats_recent_songs), LibraryListKind.RECENT_PLAYED) {
                val recent = ListenStatsLibrary.getRecentUris(200)
                if (recent.isEmpty()) emptyList() else {
                    val byUri = MusicLibrary.indexSongs(MusicLibrary.songs)
                    recent.mapNotNull { byUri[Uri.parse(it)] }
                }
            }
        },
        QuickEntryData(
            painter = rememberVectorPainter(CupertinoIcons.Outlined.CalendarBadgePlus),
            title = stringResource(R.string.home_quick_recent_added),
            subtitle = stringResource(R.string.home_entry_songs_count, songs.size)
        ) {
            openList(context.getString(R.string.home_quick_recent_added), LibraryListKind.RECENT_ADDED) {
                MusicLibrary.songs.sortedByDescending { it.addDate ?: 0L }
            }
        }
    )

    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current, top = 2.dp)
    ) {
        if (maxWidth >= 640.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                entries.forEach { entry ->
                    QuickEntryCard(entry, Modifier.weight(1f))
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickEntryCard(entries[0], Modifier.weight(1f))
                    QuickEntryCard(entries[1], Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickEntryCard(entries[2], Modifier.weight(1f))
                    QuickEntryCard(entries[3], Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickEntryCard(entry: QuickEntryData, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val cardBackground = if (entry.highlighted) {
        colors.primary.copy(alpha = 0.10f) withNight colors.primary.copy(alpha = 0.18f)
    } else {
        colors.surfaceVariant
    }
    val badgeBackground = if (entry.highlighted) {
        colors.primary.copy(alpha = 0.14f) withNight colors.primary.copy(alpha = 0.24f)
    } else {
        Color.White withNight Color(0xFF2C2C2E)
    }
    Row(
        modifier
            .musicPress(entry.onClick)
            .clip(HomeCardShape)
            .background(cardBackground)
            .heightIn(min = 62.dp)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).background(badgeBackground, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = entry.painter,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = entry.title,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.onSurface
            )
            Text(
                text = entry.subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
internal fun HomeListenStatsCard(navController: NavController, stats: ListenStatsUiData) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current, top = 24.dp, bottom = 10.dp)
            .musicPress { navController.toUI(UI.ListenStats) }
            .clip(HomeCardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                stringResource(R.string.listen_stats_title),
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            SettingsChevron()
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                AnimatedListenDurationText(stats.totalDurationMs, fontSize = 26.sp)
                Text(
                    stringResource(
                        R.string.listen_stats_week_and_plays,
                        formatHoursMinutes(LocalContext.current, stats.weekDurationMs),
                        stats.weekPlays
                    ),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            ListenBarsChart(stats.weekDaily, Modifier.width(104.dp), barHeight = 46.dp, barWidth = 8.dp, animate = false)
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
                        if (row < column.lastIndex) {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 64.dp)
                                    .height(0.5.dp)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                            )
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
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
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
