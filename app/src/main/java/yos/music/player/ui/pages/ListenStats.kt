package yos.music.player.ui.pages

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.cormor.overscroll.core.overScrollHorizontal
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.utils.player.RadioStation
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.albums.loadAlbumSample
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.artworkCacheKey
import yos.music.player.ui.widgets.basic.cachedArtworkThumbnail
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import java.util.Calendar
import kotlin.math.abs

private val ReplayBannerShape = YosRoundedCornerShape(22.dp)
private val ReplayRankCoverShape = YosRoundedCornerShape(8.dp)
private val TopRadioCardShape = YosRoundedCornerShape(14.dp)
private val TopRadioFallbackBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF424A63), Color(0xFF1F2536)),
    start = Offset.Zero,
    end = Offset.Infinite
)
private val TopRadioBottomScrim = Brush.verticalGradient(
    0.45f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.38f)
)
private val ReplayBannerGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF5D0D3B), Color(0xFFB41350), Color(0xFFE11D5A)),
    start = Offset.Zero,
    end = Offset.Infinite
)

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
    val songs = MusicLibrary.songs
    val favorites = FavPlayListLibrary.favPlayList
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentCalendarYear = remember { Calendar.getInstance().get(Calendar.YEAR) }

    val defaultSelection = remember(stats) { defaultReplaySelection(stats) }
    var initialized by rememberSaveable { mutableStateOf(stats != null) }
    var selectedYear by rememberSaveable { mutableStateOf(defaultSelection.first) }
    var selectedSubMode by rememberSaveable { mutableStateOf(defaultSelection.second) }

    LaunchedEffect(stats?.availableYears) {
        val years = stats?.availableYears.orEmpty()
        if (!initialized && stats != null) {
            initialized = true
            val (firstYear, subMode) = defaultReplaySelection(stats)
            selectedYear = firstYear
            selectedSubMode = subMode
        } else if (selectedYear != null && years.isNotEmpty() && selectedYear !in years) {
            val (firstYear, subMode) = defaultReplaySelection(stats)
            selectedYear = firstYear
            selectedSubMode = subMode
        }
    }

    val activeScope: ReplayScope = remember(selectedYear, selectedSubMode) {
        resolveReplayScope(selectedYear, selectedSubMode)
    }

    val periodLabel = remember(activeScope) {
        when (activeScope) {
            ReplayScope.AllTime -> "历年"
            ReplayScope.Recent7Days -> "近 7 天"
            is ReplayScope.Year -> "${activeScope.year} 年"
            is ReplayScope.Month -> "${activeScope.year} 年 ${activeScope.month} 月"
        }
    }

    val cachedPeriod = stats?.let { ReplayPeriodStatsCache.peek(activeScope, it, songs, favorites) }
    val periodStats by produceState<ReplayPeriodStats?>(
        initialValue = cachedPeriod,
        keys = arrayOf(stats, activeScope, LibraryRef(songs), LibraryRef(favorites))
    ) {
        val s = stats ?: run { value = null; return@produceState }
        if (cachedPeriod != null) {
            value = cachedPeriod
            return@produceState
        }
        val computed = withContext(Dispatchers.Default) {
            computeReplayPeriodStats(activeScope, songs, s, favorites)
        }
        ReplayPeriodStatsCache.put(activeScope, s, songs, favorites, computed)
        value = computed
    }

    val yearMenuController = rememberFloatingPopupMenuController()
    var showYearMenu by remember { mutableStateOf(false) }
    var yearMenuAnchor by remember { mutableStateOf(Rect.Zero) }

    val moreMenuController = rememberFloatingPopupMenuController()
    var showMoreMenu by remember { mutableStateOf(false) }
    var moreMenuAnchor by remember { mutableStateOf(Rect.Zero) }

    var showReplayStory by remember { mutableStateOf(false) }

    val topSongQueue = remember(periodStats?.topSongs) { periodStats?.topSongs?.map { it.song }.orEmpty() }
    fun playTopSongAt(index: Int) {
        if (index !in topSongQueue.indices) return
        scope.launch(Dispatchers.IO) {
            MediaController.prepare(topSongQueue[index], topSongQueue, queueIndex = index)
        }
    }
    fun shuffleTopSongs() {
        if (topSongQueue.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val shuffled = topSongQueue.shuffled()
            MediaController.prepare(shuffled.first(), shuffled, queueIndex = 0)
        }
    }

    Title(
        title = stringResource(R.string.listen_stats_title),
        onBack = { navController.safePopBackStack() },
        rightBarIcon = if (history && stats != null) {
            {
                val colors = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .clip(SmoothPillShape)
                        .background(colors.surfaceVariant)
                        .floatingPopupMenuTrigger(
                            controller = yearMenuController,
                            isOpen = { showYearMenu },
                            onAnchorBounds = { yearMenuAnchor = it },
                            onOpen = { showYearMenu = true },
                            useInitialPass = true
                        )
                        .padding(start = 13.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (selectedYear != null) "$selectedYear 年" else "历年",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换年份",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        } else null
    ) {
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

        val currentYearMonths = selectedYear?.let { stats.monthsByYear[it] }.orEmpty()
        if (selectedYear != null) {
            item("replay_period_chips") {
                ReplayPeriodChipStrip(
                    months = currentYearMonths,
                    showWeekChip = selectedYear == currentCalendarYear,
                    selectedSubMode = selectedSubMode,
                    onSelect = { selectedSubMode = it }
                )
            }
        }

        val period = periodStats
        if (period != null) {
            item("replay_hero_banner") {
                ReplayHeroBanner(
                    periodLabel = periodLabel,
                    period = period,
                    vsLastWeekPercent = if (
                        activeScope is ReplayScope.Recent7Days &&
                        stats.lastWeekDurationMs > 0L &&
                        period.totalDurationMs > 0L
                    ) {
                        ((period.totalDurationMs - stats.lastWeekDurationMs) * 100L / stats.lastWeekDurationMs).toInt()
                    } else null,
                    onOpenStory = { showReplayStory = true }
                )
            }

            if (period.topSongs.isNotEmpty()) {
                item("replay_action_bar") {
                    ReplayActionBar(
                        songCount = period.topSongs.size,
                        totalPlays = period.totalPlays,
                        moreMenuController = moreMenuController,
                        isMoreOpen = { showMoreMenu },
                        onMoreAnchor = { moreMenuAnchor = it },
                        onOpenMore = { showMoreMenu = true },
                        onPlay = { playTopSongAt(0) }
                    )
                }
            }

            if (activeScope is ReplayScope.Recent7Days) {
                item("listen_week_chart") { ListenWeekChartCard(stats) }
                item("listen_facts") { ListenFactChips(stats) }
                item("listen_time_of_day") { ListenTimeOfDayCard(stats.hourHistogramWeek) }
            }

            val hasRankings = period.topSongs.isNotEmpty() || period.topArtists.isNotEmpty() ||
                period.topAlbums.isNotEmpty() || period.topRadios.isNotEmpty()
            if (hasRankings) {
                if (period.topSongs.isNotEmpty()) {
                    val shownSongs = period.topSongs.take(5)
                    item("replay_top_songs_header") {
                        ReplaySectionHeader(
                            title = "常听歌曲",
                            count = period.topSongs.size,
                            showSeeAll = period.topSongs.size > 5,
                            onSeeAll = {
                                LibraryObject.setTargetListWithTitle(
                                    "$periodLabel · 常听歌曲",
                                    period.topSongs.map { it.song },
                                    LibraryListKind.REPLAY_TOP
                                )
                                navController.toUI(UI.NormalMusic)
                            }
                        )
                    }
                    itemsIndexed(
                        shownSongs,
                        key = { index, entry -> "replay_song_${entry.song.uri ?: index}" },
                        contentType = { _, _ -> "replay_top_song" }
                    ) { index, entry ->
                        ReplaySongRankRow(index + 1, entry) { playTopSongAt(index) }
                        if (index < shownSongs.lastIndex) ReplayHairlineDivider()
                    }
                }
                if (period.topArtists.isNotEmpty()) {
                    item("replay_top_artists") {
                        val horizontalArtists = remember(period.topArtists) {
                            period.topArtists.take(15).map {
                                TopArtistEntry(it.name, it.plays, it.thumb, it.durationMs)
                            }
                        }
                        MusicSectionTitle("常听艺人")
                        TopArtistRow(navController, horizontalArtists)
                    }
                }
                if (period.topAlbums.isNotEmpty()) {
                    item("replay_top_albums") {
                        val horizontalAlbums = remember(period.topAlbums) {
                            period.topAlbums.take(15).map {
                                TopAlbumEntry(it.name, it.plays, it.representative)
                            }
                        }
                        MusicSectionTitle("常听专辑")
                        TopAlbumRow(navController, horizontalAlbums, showPlays = true)
                    }
                }
                if (period.topRadios.isNotEmpty()) {
                    item("replay_top_radios") {
                        MusicSectionTitle("常听电台")
                        TopRadioRow(period.topRadios.take(15)) { entry ->
                            val station = RadioStation.fromId(entry.stationId)
                            if (station != null) {
                                scope.launch(Dispatchers.IO) {
                                    val started = MediaController.startRadio(station)
                                    if (!started) {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(context, "暂无可播放的电台歌曲", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                item("listen_no_highlights") {
                    Text(
                        stringResource(R.string.listen_stats_not_enough_data),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                    )
                }
            }

            if (activeScope is ReplayScope.AllTime) {
                item("listen_time_of_day_all") { ListenTimeOfDayCard(stats.hourHistogramAll) }
            }
        }
    }

    if (showYearMenu && stats != null) {
        val menuItems = buildList {
            for (y in stats.availableYears) {
                val isSelected = selectedYear == y
                add(
                    FloatingMenuItem(
                        label = "$y 年",
                        isSelected = isSelected,
                        trailingIcon = if (isSelected) Icons.Rounded.Check else null,
                        onClick = {
                            selectedYear = y
                            val months = stats.monthsByYear[y].orEmpty()
                            selectedSubMode = if (months.isNotEmpty()) "month:${months.first()}" else "year"
                        }
                    )
                )
            }
            val isAll = selectedYear == null
            add(
                FloatingMenuItem(
                    label = "历年",
                    isSelected = isAll,
                    trailingIcon = if (isAll) Icons.Rounded.Check else null,
                    dividerBefore = stats.availableYears.isNotEmpty(),
                    onClick = { selectedYear = null }
                )
            )
        }
        FloatingPopupMenu(
            anchorBounds = yearMenuAnchor,
            items = menuItems,
            controller = yearMenuController,
            onDismissRequest = { showYearMenu = false }
        )
    }

    if (showMoreMenu && periodStats != null && topSongQueue.isNotEmpty()) {
        val currentPeriodLabel = periodLabel
        val menuItems = listOf(
            FloatingMenuItem(
                label = "随机播放榜单",
                icon = Icons.Rounded.Shuffle,
                onClick = { shuffleTopSongs() }
            ),
            FloatingMenuItem(
                label = "存为歌单",
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                onClick = {
                    val uris = topSongQueue.mapNotNull { it.uri }
                    if (uris.isEmpty()) return@FloatingMenuItem
                    scope.launch(Dispatchers.IO) {
                        val created = PlayListLibrary.createWithSongs("${currentPeriodLabel}常听", uris)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "已创建歌单：${created.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
        )
        FloatingPopupMenu(
            anchorBounds = moreMenuAnchor,
            items = menuItems,
            controller = moreMenuController,
            onDismissRequest = { showMoreMenu = false }
        )
    }

    val storyPeriod = periodStats
    if (showReplayStory && storyPeriod != null) {
        ReplayStoryDialog(
            periodLabel = periodLabel,
            period = storyPeriod,
            navController = navController,
            onPlayTopSongs = { playTopSongAt(0) },
            onPlaySong = { playTopSongAt(it) },
            onDismiss = { showReplayStory = false }
        )
    }
}

@Composable
private fun ReplayPeriodChipStrip(
    months: List<Int>,
    showWeekChip: Boolean,
    selectedSubMode: String,
    onSelect: (String) -> Unit
) {
    val chips = remember(months, showWeekChip) {
        buildList {
            add("year" to "全年")
            months.forEach { m -> add("month:$m" to "$m 月") }
            if (showWeekChip) add("week" to "近 7 天")
        }
    }
    val rowState = rememberTransitionListState(nestedCount = 4)
    val overscroll = rememberOverscrollController()
    LazyRow(
        state = rowState,
        modifier = Modifier
            .fillMaxWidth()
            .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false),
        flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { rowState },
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp + LocalLandscapeEndInset.current,
            top = 4.dp,
            bottom = 14.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(chips, key = { it.first }) { (key, label) ->
            val active = selectedSubMode == key
            val colors = MaterialTheme.colorScheme
            val bg = if (active) {
                colors.primary.copy(alpha = 0.14f) withNight colors.primary.copy(alpha = 0.24f)
            } else {
                colors.surfaceVariant
            }
            Box(
                modifier = Modifier
                    .musicPress { onSelect(key) }
                    .background(bg, SmoothPillShape)
                    .padding(horizontal = 15.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) colors.primary else colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ReplayHeroBanner(
    periodLabel: String,
    period: ReplayPeriodStats,
    vsLastWeekPercent: Int?,
    onOpenStory: () -> Unit
) {
    val totalMinutes = (period.totalDurationMs / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val durationText = remember(hours, minutes) {
        buildAnnotatedString {
            when {
                hours > 0 && minutes > 0 -> {
                    withStyle(SpanStyle(fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)) { append("$hours") }
                    withStyle(SpanStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)) { append(" 小时 ") }
                    withStyle(SpanStyle(fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)) { append("$minutes") }
                    withStyle(SpanStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)) { append(" 分钟") }
                }
                hours > 0 -> {
                    withStyle(SpanStyle(fontSize = 42.sp, fontWeight = FontWeight.ExtraBold)) { append("$hours") }
                    withStyle(SpanStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)) { append(" 小时") }
                }
                else -> {
                    withStyle(SpanStyle(fontSize = 42.sp, fontWeight = FontWeight.ExtraBold)) { append("$minutes") }
                    withStyle(SpanStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)) { append(" 分钟") }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)
            .clip(ReplayBannerShape)
            .background(ReplayBannerGradient)
    ) {
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val h = size.height
                    val triHeight = h * 0.68f
                    val triWidth = triHeight * 0.84f
                    val cy = h * 0.50f
                    val baseRight = size.width - h * 0.14f
                    val stroke = Stroke(width = 24.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

                    fun buildTri(offsetX: Float): Path {
                        val left = baseRight - triWidth - offsetX
                        return Path().apply {
                            moveTo(left, cy - triHeight / 2f)
                            lineTo(left + triWidth, cy)
                            lineTo(left, cy + triHeight / 2f)
                            close()
                        }
                    }
                    val tris = arrayOf(
                        buildTri(48.dp.toPx()) to 0.16f,
                        buildTri(24.dp.toPx()) to 0.34f,
                        buildTri(0f) to 0.88f
                    )
                    onDrawBehind {
                        for ((path, alpha) in tris) {
                            val tint = Color.White.copy(alpha = alpha)
                            drawPath(path, color = tint)
                            drawPath(path, color = tint, style = stroke)
                        }
                    }
                }
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 22.dp)
        ) {
            Text(
                text = "$periodLabel · 聆听时长",
                color = Color.White.copy(alpha = 0.86f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = durationText,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            val statsLine = buildString {
                append("听歌 ${period.activeDays} 天 · 播放 ${period.totalPlays} 次")
                if (vsLastWeekPercent != null) {
                    append(" · ")
                    append(if (vsLastWeekPercent >= 0) "较上周 +$vsLastWeekPercent%" else "较上周 -${abs(vsLastWeekPercent)}%")
                }
            }
            Text(
                text = statsLine,
                color = Color.White.copy(alpha = 0.86f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .clip(SmoothPillShape)
                    .background(Color.White)
                    .clickable(onClick = onOpenStory)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color(0xFF1A1A1A),
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "精彩回放",
                    color = Color(0xFF1A1A1A),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ReplayActionBar(
    songCount: Int,
    totalPlays: Int,
    moreMenuController: yos.music.player.ui.widgets.basic.FloatingPopupMenuController,
    isMoreOpen: () -> Boolean,
    onMoreAnchor: (Rect) -> Unit,
    onOpenMore: () -> Unit,
    onPlay: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 20.dp,
                end = 20.dp + LocalLandscapeEndInset.current,
                top = 16.dp,
                bottom = 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .clip(SmoothPillShape)
                .background(colors.primary.copy(alpha = 0.12f) withNight colors.primary.copy(alpha = 0.22f))
                .clickable(onClick = onPlay)
                .padding(horizontal = 15.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "播放榜单",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = "榜内 $songCount 首 · $totalPlays 次播放",
            fontSize = 13.5.sp,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.surfaceVariant)
                .floatingPopupMenuTrigger(
                    controller = moreMenuController,
                    isOpen = isMoreOpen,
                    onAnchorBounds = onMoreAnchor,
                    onOpen = onOpenMore
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = "更多操作",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun ReplaySectionHeader(
    title: String,
    count: Int,
    showSeeAll: Boolean,
    onSeeAll: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 20.dp,
                end = 20.dp + LocalLandscapeEndInset.current,
                top = 20.dp,
                bottom = 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 21.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "$count",
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (showSeeAll && onSeeAll != null) {
            Text(
                text = "查看全部",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(SmoothPillShape)
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ReplayHairlineDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 104.dp, end = 20.dp + LocalLandscapeEndInset.current)
            .height(0.5.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
    )
}

@Composable
internal fun ReplaySongRankRow(rank: Int, entry: TopSongEntry, onClick: () -> Unit) {
    val song = entry.song
    val playing by remember(song.uri) {
        derivedStateOf { song.uri != null && MediaController.musicPlaying.value?.uri == song.uri }
    }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val subtitle = buildString {
        append(song.artistsName ?: defaultArtistsName)
        if (entry.durationMs >= 60_000L) {
            append(" · ")
            append(formatHoursMinutes(context, entry.durationMs))
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(
                start = 20.dp,
                end = 20.dp + LocalLandscapeEndInset.current,
                top = 7.dp,
                bottom = 7.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$rank",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (playing || rank == 1) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.width(26.dp)
        )
        ShadowImageWithCache(
            dataLambda = { song.thumb },
            contentDescription = null,
            modifier = Modifier.size(46.dp).clip(ReplayRankCoverShape),
            cornerRadius = 8.dp,
            shadowAlpha = 0f,
            imageQuality = ImageQuality.LOW
        )
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                text = song.title ?: defaultTitle,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (playing) colors.primary else colors.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariant
            )
        }
        Text(
            text = "${entry.plays} 次",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

@Composable
private fun TopRadioRow(radios: List<ReplayRadioEntry>, onPlay: (ReplayRadioEntry) -> Unit) {
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = (maxWidth - 40.dp - endInset).coerceAtLeast(1.dp)
        val card = ((available - 28.dp) * 0.44f).coerceIn(112.dp, 164.dp)
        val rowState = rememberTransitionListState(nestedCount = 3)
        val overscroll = rememberOverscrollController()
        LazyRow(
            state = rowState,
            modifier = Modifier
                .fillMaxWidth()
                .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false),
            flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { rowState },
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(radios, key = { _, entry -> "top_radio_${entry.stationId}" }) { _, entry ->
                Column(Modifier.width(card).musicPress { onPlay(entry) }) {
                    Box(modifier = Modifier.size(card)) {
                        if (entry.cover != null) {
                            ShadowImageWithCache(
                                dataLambda = { entry.cover },
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                cornerRadius = 14.dp,
                                shadowAlpha = 0f,
                                imageQuality = ImageQuality.HIGH
                            )
                            Spacer(
                                Modifier
                                    .fillMaxSize()
                                    .drawWithCache {
                                        val outline = TopRadioCardShape.createOutline(size, layoutDirection, this)
                                        onDrawBehind {
                                            drawOutline(outline = outline, brush = TopRadioBottomScrim)
                                        }
                                    }
                            )
                        } else {
                            Spacer(
                                Modifier
                                    .fillMaxSize()
                                    .drawWithCache {
                                        val outline = TopRadioCardShape.createOutline(size, layoutDirection, this)
                                        onDrawBehind {
                                            drawOutline(outline = outline, brush = TopRadioFallbackBrush)
                                        }
                                    }
                            )
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_tab_radio),
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(38.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFF1A1A1A),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = entry.title,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        text = stringResource(R.string.listen_stats_plays_count, entry.plays),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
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
internal fun ArtistCircleAvatar(thumb: Uri?, diameter: Dp) {
    val context = LocalContext.current
    val cached = remember(context, thumb) {
        thumb?.let { cachedArtworkThumbnail(context, it, ImageQuality.HIGH) }
    }
    if (cached != null) {
        Image(
            bitmap = cached.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(diameter).clip(CircleShape)
        )
        return
    }
    val request = remember(context, thumb) {
        val key = artworkCacheKey(thumb, ImageQuality.HIGH)
        ImageRequest.Builder(context).data(thumb).size(400).precision(Precision.INEXACT)
            .memoryCacheKey(key)
            .placeholderMemoryCacheKey(key)
            .allowHardware(true)
            .error(R.drawable.songcredits_monogram_person)
            .placeholder(R.drawable.songcredits_monogram_person)
            .fallback(R.drawable.songcredits_monogram_person)
            .build()
    }
    AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(diameter).clip(CircleShape))
}

@Composable
internal fun TopArtistRow(navController: NavController, artists: List<TopArtistEntry>) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val playing = MediaController.musicPlaying.value?.artists
    val active = remember(playing) { MediaController.musicPlaying.value?.artistsList.orEmpty() }
    val rowState = rememberTransitionListState(nestedCount = 4)
    val overscroll = rememberOverscrollController()
    LazyRow(
        state = rowState,
        modifier = Modifier
            .fillMaxWidth()
            .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false),
        flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { rowState },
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
internal fun TopAlbumRow(navController: NavController, albums: List<TopAlbumEntry>, showPlays: Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = (maxWidth - 40.dp - endInset).coerceAtLeast(1.dp)
        val card = ((available - 28.dp) * 0.44f).coerceIn(112.dp, 164.dp)
        val rowState = rememberTransitionListState(nestedCount = 3)
        val overscroll = rememberOverscrollController()
        LazyRow(
            state = rowState,
            modifier = Modifier
                .fillMaxWidth()
                .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false),
            flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { rowState },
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
