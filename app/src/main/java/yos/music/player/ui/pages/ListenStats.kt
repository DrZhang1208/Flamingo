package yos.music.player.ui.pages

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.outlined.ClockArrowCirclepath
import io.github.alexzhirkevich.cupertino.icons.outlined.MusicNote
import io.github.alexzhirkevich.cupertino.icons.outlined.MusicNoteList
import io.github.alexzhirkevich.cupertino.icons.outlined.Person2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title
import kotlin.math.abs

// ---------------------------------------------------------------------------
// 格式化与听歌统计详情页
// ---------------------------------------------------------------------------

/** 听歌时长文本：直接静态展示，避免每次进主页逐帧重组数字动画带来无谓开销 */
@Composable
fun AnimatedListenDurationText(
    ms: Long,
    fontSize: TextUnit,
    fontWeight: FontWeight? = FontWeight.Bold,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    val context = LocalContext.current
    val safeMs = ms.coerceAtLeast(0L)
    val formatted = remember(safeMs) { formatHoursMinutes(context, safeMs) }
    Text(
        text = formatted,
        fontSize = fontSize,
        lineHeight = fontSize,
        fontWeight = fontWeight,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
fun ListenStatsPage(navController: NavController) {
    val stats = rememberListenStatsUiData()
    var weekMode by rememberSaveable { mutableStateOf(true) }

    Title(
        title = stringResource(id = R.string.listen_stats_title),
        onBack = { navController.popBackStack() }
    ) {
        if (!SettingsLibrary.ListenHistory) {
            item("listen_stats_disabled") {
                ListenStatsTip(text = stringResource(id = R.string.listen_stats_disabled))
            }
        } else if (stats == null) {
            item("listen_stats_empty") {
                ListenStatsTip(text = stringResource(id = R.string.listen_stats_empty))
            }
        } else {
            item("listen_range_selector") {
                ListenRangeSelector(
                    weekMode = weekMode,
                    onSelect = { weekMode = it }
                )
            }

            item("listen_stat_grid") {
                ListenStatGrid(stats, weekMode)
            }

            if (weekMode) {
                item("listen_week_chart") {
                    ListenWeekChartCard(stats)
                }
                item("listen_fact_chips") {
                    ListenFactChips(stats)
                }
                item("listen_time_of_day") {
                    ListenTimeOfDayCard(stats.hourHistogramWeek)
                }
            }

            val topSongs = if (weekMode) stats.topSongsWeek else stats.topSongsAll
            if (topSongs.isNotEmpty()) {
                item("listen_top_songs_header") {
                    ListenSectionHeader(text = stringResource(id = R.string.listen_stats_top_songs))
                }
                itemsIndexed(topSongs, key = { _, entry -> entry.song.uri ?: entry.song.hashCode() }) { index, entry ->
                    TopSongRow(
                        entry = entry,
                        rank = index + 1,
                        queue = topSongs.map { it.song }
                    )
                }
            }

            val topArtists = if (weekMode) stats.topArtistsWeek else stats.topArtistsAll
            if (topArtists.isNotEmpty()) {
                item("listen_top_artists_header") {
                    ListenSectionHeader(text = stringResource(id = R.string.listen_stats_top_artists))
                }
                item("listen_top_artists_row") {
                    TopArtistRow(navController, topArtists)
                }
            }

            val topAlbums = if (weekMode) stats.topAlbumsWeek else stats.topAlbumsAll
            if (topAlbums.isNotEmpty()) {
                item("listen_top_albums_header") {
                    ListenSectionHeader(text = stringResource(id = R.string.listen_stats_top_albums))
                }
                item("listen_top_albums_row") {
                    TopAlbumRow(navController, topAlbums, showPlays = true)
                }
            }
        }
    }
}

@Composable
private fun ListenStatsTip(text: String) {
    Text(
        text = text,
        fontSize = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .alpha(0.6f)
    )
}

/** 周一……iOS 风格的分段切换（本周 / 全部） */
@Composable
private fun ListenRangeSelector(weekMode: Boolean, onSelect: (Boolean) -> Unit) {
    val shape = YosRoundedCornerShape(12.dp)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .height(38.dp)
            .clip(shape)
            .background((Color.Black withNight Color.White).copy(alpha = 0.07f))
    ) {
        val halfWidth = maxWidth / 2
        val indicatorX by animateDpAsState(
            targetValue = if (weekMode) 0.dp else halfWidth,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "listen_range_indicator"
        )
        Box(
            Modifier
                .padding(3.dp)
                .offset(x = indicatorX)
                .width(halfWidth - 6.dp)
                .height(32.dp)
                .clip(YosRoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.primary)
        )

        Row(Modifier.fillMaxSize()) {
            SelectorOption(
                text = stringResource(id = R.string.listen_stats_week),
                selected = weekMode,
                modifier = Modifier.weight(1f)
            ) { onSelect(true) }
            SelectorOption(
                text = stringResource(id = R.string.listen_stats_all),
                selected = !weekMode,
                modifier = Modifier.weight(1f)
            ) { onSelect(false) }
        }
    }
}

@Composable
private fun SelectorOption(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val textColor by animateColorAsState(
        targetValue = if (selected) Color.White else (Color.Black withNight Color.White).copy(alpha = 0.55f),
        animationSpec = tween(200),
        label = "selector_text_color"
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = textColor,
            maxLines = 1
        )
    }
}

/** 渐变统计卡（横屏一行四张 / 竖屏 2×2）：时长 / 最爱专辑 / 最爱艺人 / 最爱歌曲 */
@Composable
private fun ListenStatGrid(stats: ListenStatsUiData, weekMode: Boolean) {
    if (isLandscape()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ListenDurationCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
            ListenFavAlbumCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
            ListenFavArtistCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
            ListenFavSongCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
        }
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ListenDurationCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
        ListenFavAlbumCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ListenFavArtistCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
        ListenFavSongCard(stats, weekMode, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun ListenDurationCard(stats: ListenStatsUiData, weekMode: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val durationMs = if (weekMode) stats.weekDurationMs else stats.totalDurationMs
    ListenGradientStatCard(
        colors = listOf(Color(0xFFF54047), Color(0xFFFF7A6B)),
        painter = rememberVectorPainter(CupertinoIcons.Outlined.ClockArrowCirclepath),
        title = stringResource(id = R.string.listen_stats_listen_duration),
        modifier = modifier
    ) {
        Text(
            text = formatHoursMinutes(context, durationMs),
            fontSize = 19.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (weekMode && stats.lastWeekDurationMs > 0L && stats.weekDurationMs > 0L) {
            val deltaPercent =
                ((stats.weekDurationMs - stats.lastWeekDurationMs) * 100L / stats.lastWeekDurationMs).toInt()
            ListenDeltaChip(deltaPercent)
        }
    }
}

@Composable
private fun ListenFavAlbumCard(stats: ListenStatsUiData, weekMode: Boolean, modifier: Modifier = Modifier) {
    val topAlbum = (if (weekMode) stats.topAlbumsWeek else stats.topAlbumsAll).firstOrNull()
    ListenGradientStatCard(
        colors = listOf(Color(0xFF30B94C), Color(0xFF5ED8A6)),
        painter = rememberVectorPainter(CupertinoIcons.Outlined.MusicNoteList),
        title = stringResource(id = R.string.listen_stats_fav_album),
        modifier = modifier
    ) {
        if (topAlbum != null) {
            Text(
                text = topAlbum.name,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(
                    id = R.string.listen_stats_album_subtitle,
                    topAlbum.representative.artistsName ?: defaultArtistsName,
                    topAlbum.plays
                ),
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .alpha(0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            ListenStatCardPlaceholder()
        }
    }
}

@Composable
private fun ListenFavArtistCard(stats: ListenStatsUiData, weekMode: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val topArtist = (if (weekMode) stats.topArtistsWeek else stats.topArtistsAll).firstOrNull()
    ListenGradientStatCard(
        colors = listOf(Color(0xFFFF375F), Color(0xFFFF7B9C)),
        painter = rememberVectorPainter(CupertinoIcons.Outlined.Person2),
        title = stringResource(id = R.string.listen_stats_fav_artist),
        modifier = modifier
    ) {
        if (topArtist != null) {
            Text(
                text = topArtist.name,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(id = R.string.listen_stats_plays_only, topArtist.plays) +
                    if (topArtist.durationMs > 0L)
                        " · " + formatHoursMinutes(context, topArtist.durationMs) else "",
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .alpha(0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            ListenStatCardPlaceholder()
        }
    }
}

@Composable
private fun ListenFavSongCard(stats: ListenStatsUiData, weekMode: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val topSong = (if (weekMode) stats.topSongsWeek else stats.topSongsAll).firstOrNull()
    ListenGradientStatCard(
        colors = listOf(Color(0xFF5E5CE6), Color(0xFF8E7CFF)),
        painter = rememberVectorPainter(CupertinoIcons.Outlined.MusicNote),
        title = stringResource(id = R.string.listen_stats_fav_song),
        modifier = modifier
    ) {
        if (topSong != null) {
            Text(
                text = topSong.song.title ?: defaultTitle,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(id = R.string.listen_stats_plays_only, topSong.plays) +
                    if (topSong.durationMs > 0L)
                        " · " + formatHoursMinutes(context, topSong.durationMs) else "",
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .alpha(0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            ListenStatCardPlaceholder()
        }
    }
}

@Composable
private fun ListenGradientStatCard(
    colors: List<Color>,
    painter: Painter,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier
            .clip(YosRoundedCornerShape(20.dp))
            .background(Brush.linearGradient(colors))
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // 渐变底上的所有文字统一白色，副文本再以透明度分层
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Icon(
                painter = painter,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 10.dp)
            )
            Column(Modifier.padding(top = 3.dp), content = content)
        }
    }
}

@Composable
private fun ListenStatCardPlaceholder() {
    Text(
        text = stringResource(id = R.string.listen_stats_not_enough_data),
        fontSize = 12.5.sp,
        color = Color.White,
        modifier = Modifier.alpha(0.8f)
    )
}

@Composable
private fun ListenDeltaChip(deltaPercent: Int) {
    val up = deltaPercent >= 0
    Row(
        Modifier
            .padding(top = 7.dp)
            .clip(YosRoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.22f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_action_next),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .height(10.dp)
                .graphicsLayer {
                    rotationZ = if (up) -45f else 45f
                    scaleY = if (up) 1f else -1f
                }
        )
        Text(
            text = stringResource(
                id = if (up) R.string.listen_stats_vs_last_week_up else R.string.listen_stats_vs_last_week_down,
                abs(deltaPercent)
            ),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            modifier = Modifier.padding(start = 3.dp)
        )
    }
}

@Composable
private fun ListenSectionHeader(text: String) {
    Text(
        text = text,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 20.sp,
        modifier = Modifier.padding(start = 20.dp, top = 26.dp, bottom = 6.dp)
    )
}

@Composable
private fun TopSongRow(entry: TopSongEntry, rank: Int, queue: List<YosMediaItem>) {
    val scope = rememberCoroutineScope()
    val isPlaying = MediaController.musicPlaying.value?.uri == entry.song.uri
    val highlightColor = MaterialTheme.colorScheme.primary
    val normalColor = Color.Black withNight Color.White
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                scope.launch(Dispatchers.IO) {
                    MediaController.prepare(entry.song, queue)
                }
            }
            .padding(horizontal = 20.dp)
            .height(62.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            color = if (isPlaying) highlightColor else normalColor.copy(alpha = 0.35f),
            modifier = Modifier.width(20.dp),
            textAlign = TextAlign.Center
        )
        ShadowImageWithCache(
            dataLambda = { entry.song.thumb }, contentDescription = null,
            modifier = Modifier.size(50.dp), cornerRadius = 6.dp,
            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
        )
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = entry.song.title ?: defaultTitle,
                fontSize = 15.5.sp,
                lineHeight = 15.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) highlightColor else normalColor
            )
            Text(
                text = entry.song.artistsName ?: defaultArtistsName,
                fontSize = 12.5.sp,
                lineHeight = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .alpha(0.5f)
                    .padding(top = 3.dp),
                color = if (isPlaying) highlightColor.copy(alpha = 0.7f) else normalColor
            )
        }
        // 次数与时长双指标：次数为主，时长次行弱化
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = stringResource(id = R.string.listen_stats_plays_count, entry.plays),
                fontSize = 11.5.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                color = normalColor.copy(alpha = 0.55f),
                fontWeight = FontWeight.Medium
            )
            if (entry.durationMs > 0L) {
                Text(
                    text = formatHoursMinutes(context, entry.durationMs),
                    fontSize = 11.5.sp,
                    lineHeight = 13.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .alpha(0.45f),
                    color = normalColor
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopArtistRow(navController: NavController, artists: List<TopArtistEntry>) {
    val itemWidth = rememberAdaptive(82)
    val avatarDiameter = rememberAdaptive(76)
    val prefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 4) }
    val listState = rememberLazyListState(prefetchStrategy = prefetchStrategy)
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        itemsIndexed(
            artists,
            key = { _, entry -> entry.name },
            contentType = { _, _ -> "top_artist" }
        ) { _, entry ->
            Column(
                Modifier
                    .width(itemWidth)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        LibraryObject.setTargetArtistName(entry.name)
                        navController.toUI(UI.ArtistInfo)
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ArtistCircleAvatar(
                    thumb = entry.thumb,
                    diameter = avatarDiameter,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Text(
                    text = entry.name,
                    fontSize = 12.5.sp,
                    lineHeight = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 8.dp),
                    color = if (MediaController.musicPlaying.value?.artistsList?.contains(entry.name) == true)
                        MaterialTheme.colorScheme.primary else (Color.Black withNight Color.White)
                )
                Text(
                    text = stringResource(id = R.string.listen_stats_plays_count, entry.plays),
                    fontSize = 11.sp,
                    lineHeight = 11.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .alpha(0.45f),
                    color = Color.Black withNight Color.White
                )
            }
        }
    }
}

/** 圆形歌手头像，与资料库歌手列表相同的裁剪与描边方式 */
@Composable
private fun ArtistCircleAvatar(thumb: Uri?, diameter: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(context, thumb) {
        ImageRequest.Builder(context)
            .data(data = thumb)
            .crossfade(true)
            .error(R.drawable.songcredits_monogram_person)
            .placeholder(R.drawable.songcredits_monogram_person)
            .fallback(R.drawable.songcredits_monogram_person)
            .allowHardware(true)
            .precision(Precision.INEXACT)
            .size(256)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(diameter)
            .graphicsLayer {
                clip = true
                this.shape = CircleShape
            }
            .drawWithCache {
                val outline = CircleShape.createOutline(size, layoutDirection, this)
                val borderColor = Color.DarkGray.copy(alpha = 0.14f)
                val borderStroke = Stroke(width = 1.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    drawOutline(
                        outline = outline,
                        color = borderColor,
                        style = borderStroke
                    )
                }
            }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TopAlbumRow(
    navController: NavController,
    albums: List<TopAlbumEntry>,
    showPlays: Boolean,
    topPadding: Dp = 0.dp
) {
    val cardWidth = rememberAdaptive(140)
    val prefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 4) }
    val listState = rememberLazyListState(prefetchStrategy = prefetchStrategy)
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = topPadding),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        itemsIndexed(
            albums,
            key = { _, entry -> entry.name },
            contentType = { _, _ -> "top_album" }
        ) { _, entry ->
            Column(
                Modifier
                    .width(cardWidth)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        LibraryObject.setTargetAlbumName(entry.name)
                        navController.toUI(UI.AlbumInfo)
                    }
            ) {
                ShadowImageWithCache(
                    dataLambda = { entry.representative.thumb }, contentDescription = null,
                    modifier = Modifier.width(cardWidth), cornerRadius = 12.dp,
                    shadowAlpha = 0f, imageQuality = ImageQuality.HIGH
                )
                Text(
                    text = entry.name,
                    fontSize = 13.5.sp,
                    lineHeight = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                    color = Color.Black withNight Color.White
                )
                if (showPlays) {
                    Text(
                        text = stringResource(id = R.string.listen_stats_plays_count, entry.plays),
                        fontSize = 11.sp,
                        lineHeight = 11.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .alpha(0.45f),
                        color = Color.Black withNight Color.White
                    )
                } else {
                    Text(
                        text = entry.representative.artistsName ?: defaultArtistsName,
                        fontSize = 11.sp,
                        lineHeight = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .alpha(0.45f),
                        color = Color.Black withNight Color.White
                    )
                }
            }
        }
    }
}
