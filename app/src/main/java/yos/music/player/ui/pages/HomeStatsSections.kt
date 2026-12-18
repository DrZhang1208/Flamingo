package yos.music.player.ui.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.outlined.CalendarBadgePlus
import io.github.alexzhirkevich.cupertino.icons.outlined.ClockArrowCirclepath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon

// ---------------------------------------------------------------------------
// 主页区块
// ---------------------------------------------------------------------------

private val HomeQuickCardShape = YosRoundedCornerShape(14.dp)
private val HomeStatsCardShape = YosRoundedCornerShape(20.dp)
private val HomeRecentSongItemShape = YosRoundedCornerShape(12.dp)

private val HomeShuffleBrush = Brush.linearGradient(listOf(Color(0xFFF54047), Color(0xFFFF7A6B)))
private val HomeFavBrush = Brush.linearGradient(listOf(Color(0xFFFF375F), Color(0xFFFF7B9C)))
private val HomeRecentBrush = Brush.linearGradient(listOf(Color(0xFF5E5CE6), Color(0xFF8E7CFF)))
private val HomeAddedBrush = Brush.linearGradient(listOf(Color(0xFF30B94C), Color(0xFF5ED8A6)))

/** 主页快捷入口：两列渐变卡片（漫游 / 收藏 / 最近播放 / 最近添加） */
@Composable
fun HomeQuickEntries(
    navController: NavController,
    songs: List<YosMediaItem>,
    stats: ListenStatsUiData?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val favCount = FavPlayListLibrary.favPlayList.size

    fun openListPage(
        title: String,
        kind: LibraryListKind = LibraryListKind.SONGS,
        load: () -> List<YosMediaItem>
    ) {
        scope.launch(Dispatchers.IO) {
            val list = runCatching { load() }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                LibraryObject.setTargetListWithTitle(title, list, kind)
                navController.toUI(UI.NormalMusic)
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuickCard(
                brush = HomeShuffleBrush,
                painter = painterResource(id = R.drawable.button_icon_shuffle),
                title = stringResource(id = R.string.home_quick_shuffle),
                subtitle = stringResource(id = R.string.home_quick_shuffle_desc),
                modifier = Modifier.weight(1f)
            ) {
                scope.launch(Dispatchers.IO) {
                    MediaController.startWander()
                }
            }
            QuickCard(
                brush = HomeFavBrush,
                painter = painterResource(id = R.drawable.ic_nowplaying_favorite),
                title = stringResource(id = R.string.home_quick_favorites),
                subtitle = stringResource(id = R.string.home_entry_songs_count, favCount),
                modifier = Modifier.weight(1f)
            ) {
                openListPage(context.getString(R.string.page_library_playlists_fav_title)) {
                    FavPlayListLibrary.favPlayList
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuickCard(
                brush = HomeRecentBrush,
                painter = rememberVectorPainter(CupertinoIcons.Outlined.ClockArrowCirclepath),
                title = stringResource(id = R.string.listen_stats_recent_songs),
                subtitle = stringResource(
                    id = R.string.home_entry_songs_count, stats?.recentSongCount ?: 0
                ),
                modifier = Modifier.weight(1f)
            ) {
                openListPage(
                    context.getString(R.string.listen_stats_recent_songs),
                    kind = LibraryListKind.RECENT_PLAYED
                ) {
                    val uriToSong = HashMap<String, YosMediaItem>()
                    for (song in MusicLibrary.songs) {
                        song.uri?.toString()?.let { uriToSong[it] = song }
                    }
                    ListenStatsLibrary.getRecentUris(200).mapNotNull { uriToSong[it] }
                }
            }
            QuickCard(
                brush = HomeAddedBrush,
                painter = rememberVectorPainter(CupertinoIcons.Outlined.CalendarBadgePlus),
                title = stringResource(id = R.string.home_quick_recent_added),
                subtitle = stringResource(id = R.string.home_entry_songs_count, songs.size),
                modifier = Modifier.weight(1f)
            ) {
                openListPage(
                    context.getString(R.string.home_quick_recent_added),
                    kind = LibraryListKind.RECENT_ADDED
                ) {
                    MusicLibrary.songs.sortedByDescending { it.addDate ?: 0L }
                }
            }
        }
    }
}

/** 渐变色块 + 图标 + 标题/数量副标题 的入口卡片 */
@Composable
private fun QuickCard(
    brush: Brush,
    painter: Painter,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(rememberAdaptive(64))
            .clip(HomeQuickCardShape)
            .background((Color.Black withNight Color.White).copy(alpha = 0.05f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .width(rememberAdaptive(64))
                .background(brush),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painter,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                lineHeight = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.Black withNight Color.White
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                lineHeight = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .alpha(0.5f),
                color = Color.Black withNight Color.White
            )
        }
    }
}

/** 入场动画只在进程首次进入主页时播放；之后返回主页直接呈现，避免区块重复淡入被看成闪烁 */
private var homeEntrancePlayed = false

/** 区块入场动画：淡入 + 轻微上移，按顺序错开（仅首次） */
@Composable
fun HomeSectionEntrance(index: Int, content: @Composable () -> Unit) {
    if (homeEntrancePlayed) {
        content()
        return
    }
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(Unit) {
        // 最后一项动画结束后置位，之后返回主页不再重播
        delay(600L + index * 90L)
        homeEntrancePlayed = true
    }
    AnimatedVisibility(
        visibleState = state,
        enter = fadeIn(
            animationSpec = tween(durationMillis = 400, delayMillis = index * 90, easing = FastOutSlowInEasing)
        ) + slideInVertically(
            animationSpec = tween(durationMillis = 400, delayMillis = index * 90, easing = FastOutSlowInEasing),
            initialOffsetY = { it / 10 }
        )
    ) {
        content()
    }
}

@Composable
private fun HomeSectionTitle(text: String) {
    Text(
        text = text,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 20.sp,
        modifier = Modifier.padding(horizontal = 20.dp)
    )
}

/** 主页听歌统计概览卡片 */
@Composable
fun HomeListenStatsCard(navController: NavController, stats: ListenStatsUiData) {
    val primary = MaterialTheme.colorScheme.primary
    val cardBrush = remember(primary) {
        Brush.linearGradient(
            colors = listOf(
                primary.copy(alpha = 0.13f),
                primary.copy(alpha = 0.04f)
            )
        )
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .clip(HomeStatsCardShape)
            .background(cardBrush)
            .border(0.5.dp, Color.DarkGray.copy(alpha = 0.10f), HomeStatsCardShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                navController.toUI(UI.ListenStats)
            }
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(id = R.string.listen_stats_title),
                fontSize = 15.sp,
                lineHeight = 15.sp,
                color = (Color.Black withNight Color.White).copy(alpha = 0.60f),
                modifier = Modifier.weight(1f)
            )
            Icon(
                painter = painterResource(id = R.drawable.ic_action_next),
                contentDescription = null,
                modifier = Modifier
                    .height(12.dp)
                    .alpha(0.30f),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Row(
            Modifier.padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                AnimatedListenDurationText(
                    ms = stats.totalDurationMs,
                    fontSize = 26.sp
                )
                val weekDurationText = formatHoursMinutes(
                    LocalContext.current, stats.weekDurationMs
                )
                Text(
                    text = stringResource(
                        id = R.string.listen_stats_week_and_plays,
                        weekDurationText,
                        stats.weekPlays
                    ),
                    fontSize = 12.sp,
                    lineHeight = 12.sp,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .alpha(0.50f),
                    color = Color.Black withNight Color.White
                )
            }
            ListenBarsChart(
                daily = stats.weekDaily,
                modifier = Modifier.width(rememberAdaptive(110)),
                barHeight = 44.dp,
                barWidth = rememberAdaptive(6),
                animate = false
            )
        }
    }
}

/**
 * 主页“最近播放”歌曲：横向滑动的分列布局——每列 3 行（从上到下、从左到右），
 * 仅露出下一列封面起始侧的 12–16dp，所有列均吸附到相同的起始位置（RTL 镜像）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeRecentSongsSection(navController: NavController, stats: ListenStatsUiData) {
    val songs = stats.recentSongs
    if (songs.isEmpty()) return
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(vertical = 10.dp)) {
        HomeSectionTitle(text = stringResource(id = R.string.listen_stats_recent_songs))
        // 横屏一页两列：列宽减半后单列信息密度低，每页并排两列（各三行）
        val columnsPerPage = if (isLandscape()) 2 else 1
        val columns = remember(songs) { songs.chunked(3) }
        val pages = remember(columns, columnsPerPage) {
            if (columnsPerPage == 1) columns.map { listOf(it) }
            else columns.chunked(columnsPerPage)
        }
        val rowHeight = 60.dp
        val rowSpacing = 6.dp
        // 按实际出现的最大行数（最多 3 行）固定整块横滑区域和每一列的高度，
        // 避免滑到不足 3 行的尾列时 LazyRow 高度塌陷导致下方区块跳动。
        val maxRows = songs.size.coerceAtMost(3)
        val gridHeight = rowHeight * maxRows + rowSpacing * (maxRows - 1)
        val prefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 3) }
        val listState = rememberLazyListState(prefetchStrategy = prefetchStrategy)
        val startPadding = rememberAdaptive(20)
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .padding(top = 14.dp)
        ) {
            // 视口贴满屏幕宽，每页自带起始留白：吸附按页布局边界对齐 0，
            // 吸附后内容左缘（含页内留白）与第一页起点一致。条目封面另有 8dp 内边距。
            val peek = 24.dp
            val pageWidth = with(LocalDensity.current) {
                if (columnsPerPage == 1)
                    (constraints.maxWidth - startPadding.roundToPx() - peek.roundToPx())
                        .coerceAtLeast(0).toDp()
                else
                    (constraints.maxWidth - peek.roundToPx()).coerceAtLeast(0).toDp()
            }
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(gridHeight),
                state = listState,
                flingBehavior = rememberSnapFlingBehavior(
                    lazyListState = listState,
                    snapPosition = SnapPosition.Start
                )
            ) {
                itemsIndexed(
                    pages,
                    key = { _, page ->
                        page.firstOrNull()?.firstOrNull()?.uri?.toString() ?: page.hashCode().toString()
                    },
                    contentType = { _, _ -> "recent_song_page" }
                ) { index, page ->
                    // 尾页仍占满视口宽以保证末页吸附；右侧只留与左侧一致的留白，
                    // 其余宽度并入歌曲行，菜单按钮比普通页更靠右但不贴边。
                    val lastPage = index == pages.lastIndex
                    Row(
                        Modifier
                            .width(if (lastPage) maxWidth else pageWidth)
                            .height(gridHeight)
                    ) {
                        page.forEach { column ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .height(gridHeight)
                                    .padding(start = startPadding, end = if (lastPage && column === page.last()) startPadding else 0.dp),
                                verticalArrangement = Arrangement.spacedBy(rowSpacing)
                            ) {
                                column.forEach { song ->
                                    RecentSongGridItem(song, navController) {
                                        scope.launch(Dispatchers.IO) {
                                            MediaController.prepare(song, songs)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentSongGridItem(song: YosMediaItem, navController: NavController?, onClick: () -> Unit) {
    val isPlaying by remember(song.uri) {
        derivedStateOf { MediaController.musicPlaying.value?.uri == song.uri }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(HomeRecentSongItemShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShadowImageWithCache(
            dataLambda = { song.thumb }, contentDescription = null,
            modifier = Modifier.size(46.dp), cornerRadius = 8.dp,
            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 10.dp, end = 2.dp)
        ) {
            Text(
                text = song.title ?: defaultTitle,
                fontSize = 13.5.sp,
                lineHeight = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) MaterialTheme.colorScheme.primary else (Color.Black withNight Color.White)
            )
            Text(
                text = song.artistsName ?: defaultArtistsName,
                fontSize = 11.sp,
                lineHeight = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .alpha(0.45f),
                color = if (isPlaying) MaterialTheme.colorScheme.primary else (Color.Black withNight Color.White)
            )
        }
        SongMenuIcon(music = song, navController = navController)
    }
}

/** 主页“最近播放的专辑”横滑列表 */
@Composable
fun HomeRecentAlbumsSection(navController: NavController, stats: ListenStatsUiData) {
    Column(Modifier.padding(vertical = 10.dp)) {
        HomeSectionTitle(text = stringResource(id = R.string.listen_stats_recent_albums))
        TopAlbumRow(navController, stats.recentAlbums, showPlays = false, topPadding = 12.dp)
    }
}
