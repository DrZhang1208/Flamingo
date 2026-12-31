package yos.music.player.ui.pages

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.R
import yos.music.player.appVersionName
import yos.music.player.peekAppVersionName
import yos.music.player.code.MediaController
import yos.music.player.code.SleepTimerManager
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.settings.SettingsChevron
import yos.music.player.ui.pages.settings.computeTotalFlamingoCacheBytes
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.pages.settings.rememberLibraryScan
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon

private var cachedMineCacheBytes by mutableLongStateOf(0L)
private var cachedMineStatsUpdatedAtMs = 0L
private var mineCacheRevision by mutableLongStateOf(0L)
private const val MINE_CACHE_REFRESH_TTL_MS = 15_000L

private val MineHeroShape = YosRoundedCornerShape(24.dp)
private val MineHeroBottomStripShape = YosRoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
private val MineHeroTopPressShape = YosRoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
private val MineHeroBottomStartPressShape = YosRoundedCornerShape(bottomStart = 24.dp)
private val MineHeroBottomEndPressShape = YosRoundedCornerShape(bottomEnd = 24.dp)
private val MineCardShape = YosRoundedCornerShape(20.dp)
private val MineCardTopRowShape = YosRoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
private val MineCardBottomRowShape = YosRoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
private val MineIconBadgeShape = YosRoundedCornerShape(10.dp)
private val MineRowBadgeShape = YosRoundedCornerShape(9.dp)
private val MineCoverMainShape = YosRoundedCornerShape(13.dp)
private val MineCoverBackShape = YosRoundedCornerShape(11.dp)
private val MineHeroEmptyBadgeShape = YosRoundedCornerShape(18.dp)

private val MineHeroGradientLight = Brush.linearGradient(
    colors = listOf(Color(0xFF7A1542), Color(0xFFCC2055), Color(0xFFF24B63)),
    start = Offset.Zero,
    end = Offset.Infinite
)
private val MineHeroGradientDark = Brush.linearGradient(
    colors = listOf(Color(0xFF590E32), Color(0xFFA6184B), Color(0xFFD92E57)),
    start = Offset.Zero,
    end = Offset.Infinite
)

private val MineTimerAccentLight = Color(0xFF5856D6)
private val MineTimerAccentDark = Color(0xFF6E6CF0)
private val MineDownloadsAccent = Color(0xFF10B981)
private val MineNetworkAccent = Color(0xFF0A84FF)
private val MineLibraryAccent = Color(0xFFFF9500)
private val MineRefreshAccent = Color(0xFF0EA5E9)
private val MineUiAccent = Color(0xFFAF52DE)
private val MineLyricAccent = Color(0xFFFF2D55)
private val MineSettingsAccentLight = Color(0xFF636366)
private val MineSettingsAccentDark = Color(0xFF8E8E93)
private val MineOnlineDotColor = Color(0xFF34C759)

internal fun updateCachedMineCacheBytes(bytes: Long) {
    cachedMineCacheBytes = bytes.coerceAtLeast(0L)
    cachedMineStatsUpdatedAtMs = android.os.SystemClock.elapsedRealtime()
}

// The disk deletion may finish after the settings screen has been dismissed.
internal suspend fun invalidateCachedMineCacheBytes() {
    withContext(NonCancellable + Dispatchers.Main.immediate) {
        cachedMineCacheBytes = 0L
        cachedMineStatsUpdatedAtMs = 0L
        mineCacheRevision++
    }
}

internal fun formatMineDurationShort(durationMs: Long): String {
    val safeMs = durationMs.coerceAtLeast(0L)
    val totalMinutes = safeMs / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours} 小时"
        totalMinutes > 0L -> "${totalMinutes} 分钟"
        else -> "0 分钟"
    }
}

internal fun <T : Any> selectDistinctHeroCovers(
    primary: Sequence<T?>,
    fallback: Sequence<T?>,
    limit: Int = 2
): List<T> {
    if (limit <= 0) return emptyList()
    val result = ArrayList<T>(limit)
    val seen = HashSet<T>(limit * 2)
    fun collect(source: Sequence<T?>) {
        for (item in source) {
            if (result.size >= limit) return
            if (item != null && seen.add(item)) {
                result.add(item)
            }
        }
    }
    collect(primary)
    if (result.size < limit) collect(fallback)
    return result
}

internal fun findNumericSpans(text: String): List<IntRange> {
    val spans = ArrayList<IntRange>(2)
    var start = -1
    for (i in text.indices) {
        val isDigit = text[i] in '0'..'9'
        if (isDigit && start == -1) {
            start = i
        } else if (!isDigit && start != -1) {
            spans.add(start until i)
            start = -1
        }
    }
    if (start != -1) {
        spans.add(start until text.length)
    }
    return spans
}

private fun buildHeroDurationText(formatted: String): AnnotatedString {
    val spans = findNumericSpans(formatted)
    if (spans.isEmpty()) {
        return buildAnnotatedString {
            pushStyle(SpanStyle(fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Color.White))
            append(formatted)
            pop()
        }
    }
    return buildAnnotatedString {
        append(formatted)
        addStyle(
            SpanStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.88f)
            ),
            start = 0,
            end = formatted.length
        )
        for (range in spans) {
            addStyle(
                SpanStyle(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                ),
                start = range.first,
                end = range.last + 1
            )
        }
    }
}

private fun Modifier.smoothVectorSurface(
    shape: Shape,
    backgroundColor: Color,
    borderColor: Color = Color.Transparent,
    borderWidth: Dp = 0.dp
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val stroke = if (borderWidth > 0.dp && borderColor.alpha > 0f) Stroke(width = borderWidth.toPx()) else null
    onDrawBehind {
        drawOutline(outline = outline, color = backgroundColor)
        if (stroke != null) {
            drawOutline(outline = outline, color = borderColor, style = stroke)
        }
    }
}

private fun Modifier.smoothVectorBorderOverlay(
    shape: Shape,
    borderColor: Color,
    borderWidth: Dp
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val stroke = Stroke(width = borderWidth.toPx())
    onDrawWithContent {
        drawContent()
        drawOutline(outline = outline, color = borderColor, style = stroke)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Mine(navController: NavController, onOpenPlaylistsTab: (() -> Unit)? = null) {
    val landscape = isLandscape()
    val inset = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)
    val stats = rememberListenStatsUiData()
    val songs = MusicLibrary.songs
    val favorites = FavPlayListLibrary.favPlayList
    LaunchedEffect(stats, LibraryRef(songs), LibraryRef(favorites)) {
        delay(400L)
        if (stats != null) {
            prewarmDefaultReplayPeriodStats(stats, songs, favorites)
        }
        if (songs.isNotEmpty()) {
            prewarmPlayCountStatsCache(currentStatsKey())
        }
    }
    val scan = rememberLibraryScan()
    val context = LocalContext.current
    val refresh = {
        Vibrator.click(context)
        scan.run()
    }

    // The dialog must survive a change from one column to two.
    var showTimer by remember { mutableStateOf(false) }
    val minutes = remember { mutableFloatStateOf(rememberedSleepTimerMinutes()) }
    val extend = remember { mutableStateOf(SettingsLibrary.SleepTimerExtendToSongEnd) }
    val openTimer = {
        minutes.floatValue = rememberedSleepTimerMinutes()
        extend.value = SettingsLibrary.SleepTimerExtendToSongEnd
        showTimer = true
    }

    Title(
        title = stringResource(R.string.page_mine_title),
        rightBarIcon = {
            TitleBarIcon(icon = Icons.Rounded.Settings) {
                navController.toUI(UI.Settings.Main)
            }
        }
    ) {
        if (landscape) {
            item("mine_wide") {
                Row(
                    inset.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        MineHeroCard(navController, stats, songs, onOpenPlaylistsTab)
                        Spacer(Modifier.height(14.dp))
                        MineBentoGrid(navController, stats, openTimer)
                    }
                    Column(Modifier.weight(1f)) {
                        MineLibrarySection(navController, scan.running, refresh, firstInColumn = true)
                        MineAppearanceAndAppSections(navController)
                    }
                }
            }
        } else {
            item("mine_hero") {
                Column(inset.padding(top = 4.dp)) {
                    MineHeroCard(navController, stats, songs, onOpenPlaylistsTab)
                }
            }
            item("mine_bento") {
                Column(inset.padding(top = 14.dp)) {
                    MineBentoGrid(navController, stats, openTimer)
                }
            }
            item("mine_library") {
                Column(inset) {
                    MineLibrarySection(navController, scan.running, refresh)
                }
            }
            item("mine_preferences") {
                Column(inset) {
                    MineAppearanceAndAppSections(navController)
                }
            }
        }
    }
    if (showTimer) {
        val page = sleepTimerDialogPage(
            key = "mine_sleep_timer", context = context,
            currentSongUri = MediaController.musicPlaying.value?.uri?.toString(),
            minutes = minutes, extendToSongEnd = extend
        )
        OptionDialog(page = page, onDismissRequest = { showTimer = false })
    }
}

@Composable
private fun MineHeroCard(
    navController: NavController,
    stats: ListenStatsUiData?,
    songs: List<YosMediaItem>,
    openPlaylists: (() -> Unit)?
) {
    val context = LocalContext.current
    val isDark = isFlamingoInDarkMode()
    val favorites = FavPlayListLibrary.favPlayList
    val playlists = PlayListLibrary.playList
    val gradient = if (isDark) MineHeroGradientDark else MineHeroGradientLight
    val heroCovers = remember(stats, LibraryRef(songs)) {
        val primary = sequence {
            if (stats != null) {
                for (entry in stats.topAlbumsWeek) yield(entry.representative.thumb)
                for (entry in stats.topAlbumsAll) yield(entry.representative.thumb)
                for (entry in stats.recentAlbums) yield(entry.representative.thumb)
                for (entry in stats.topSongsAll) yield(entry.song.thumb)
            }
        }
        val fallback = songs.asSequence().take(24).map { it.thumb }
        selectDistinctHeroCovers(primary, fallback, limit = 2)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithCache {
                val outline = MineHeroShape.createOutline(size, layoutDirection, this)
                val glowBrush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFFA3B8).copy(alpha = 0.24f), Color.Transparent),
                    center = Offset(size.width * 0.90f, size.height * 0.14f),
                    radius = size.maxDimension * 0.56f
                )
                val borderStroke = Stroke(width = 0.75.dp.toPx())
                val borderColor = Color.White.copy(alpha = 0.20f)
                onDrawWithContent {
                    drawOutline(outline = outline, brush = gradient)
                    drawOutline(outline = outline, brush = glowBrush)
                    drawContent()
                    drawOutline(outline = outline, color = borderColor, style = borderStroke)
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .transitionSafePressHighlight(tint = Color.White.copy(alpha = 0.14f), shape = MineHeroTopPressShape) {
                    navController.toUI(UI.ListenStats)
                }
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .smoothVectorSurface(SmoothPillShape, Color.White.copy(alpha = 0.18f))
                            .padding(start = 8.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.flamingo_icon),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.listen_stats_title),
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (SettingsLibrary.ListenHistory && (stats?.listenStreakDays ?: 0) > 0) {
                        Text(
                            text = stringResource(R.string.listen_stats_streak_days, stats!!.listenStreakDays),
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.92f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .smoothVectorSurface(SmoothPillShape, Color.Black.copy(alpha = 0.20f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                when {
                    !SettingsLibrary.ListenHistory -> {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontSize = 26.sp,
                            lineHeight = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.listen_stats_disabled),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    stats != null && (stats.weekDurationMs > 0L || stats.totalDurationMs > 0L) -> {
                        val showWeek = stats.weekDurationMs > 0L
                        val displayMs = if (showWeek) stats.weekDurationMs else stats.totalDurationMs
                        val formatted = remember(context, displayMs) { formatHoursMinutes(context, displayMs) }
                        val richDuration = remember(formatted) { buildHeroDurationText(formatted) }
                        Text(
                            text = richDuration,
                            lineHeight = 34.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val label = stringResource(if (showWeek) R.string.mine_hero_week_label else R.string.listen_stats_total)
                        val plays = stringResource(
                            R.string.listen_stats_plays_count,
                            if (showWeek) stats.weekPlays else stats.totalPlays
                        )
                        Text(
                            text = "$label · $plays",
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = Color.White.copy(alpha = 0.80f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.mine_hero_empty_title),
                            fontSize = 22.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.listen_stats_empty),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
            }

            MineHeroArtworkCollage(heroCovers)
        }

        Spacer(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.16f)))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .smoothVectorSurface(MineHeroBottomStripShape, Color.Black.copy(alpha = 0.18f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val songsTitle = stringResource(R.string.page_library_songs)
            val favTitle = stringResource(R.string.page_library_playlists_fav_title)
            MineHeroMetric(Modifier.weight(1f), songs.size, songsTitle, pressShape = MineHeroBottomStartPressShape) {
                LibraryObject.setTargetListWithTitle(songsTitle, songs, LibraryListKind.SONGS)
                navController.toUI(UI.NormalMusic)
            }
            MineHeroMetricDivider()
            MineHeroMetric(Modifier.weight(1f), favorites.size, stringResource(R.string.home_quick_favorites)) {
                LibraryObject.setTargetListWithTitle(favTitle, favorites, LibraryListKind.PLAYLIST)
                navController.toUI(UI.NormalMusic)
            }
            MineHeroMetricDivider()
            MineHeroMetric(Modifier.weight(1f), playlists.size, stringResource(R.string.page_library_playlists), pressShape = MineHeroBottomEndPressShape) {
                if (openPlaylists != null) openPlaylists() else navController.toUI(UI.PlayLists)
            }
        }
    }
}

@Composable
private fun MineHeroArtworkCollage(covers: List<Uri>) {
    Box(
        modifier = Modifier.size(width = 86.dp, height = 72.dp),
        contentAlignment = Alignment.Center
    ) {
        when (covers.size) {
            0 -> {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .smoothVectorSurface(
                            shape = MineHeroEmptyBadgeShape,
                            backgroundColor = Color.White.copy(alpha = 0.16f),
                            borderColor = Color.White.copy(alpha = 0.24f),
                            borderWidth = 1.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.flamingo_icon),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            1 -> {
                ShadowImageWithCache(
                    dataLambda = { covers[0] },
                    contentDescription = null,
                    modifier = Modifier
                        .size(64.dp)
                        .graphicsLayer { rotationZ = 3f }
                        .smoothVectorBorderOverlay(MineCoverMainShape, Color.White.copy(alpha = 0.45f), 1.2.dp),
                    cornerRadius = 13.dp,
                    shadowAlpha = 0f,
                    imageQuality = ImageQuality.LOW
                )
            }
            else -> {
                ShadowImageWithCache(
                    dataLambda = { covers[1] },
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = 0.dp, y = (-4).dp)
                        .size(50.dp)
                        .graphicsLayer { rotationZ = -9f }
                        .smoothVectorBorderOverlay(MineCoverBackShape, Color.White.copy(alpha = 0.28f), 1.dp),
                    cornerRadius = 11.dp,
                    shadowAlpha = 0f,
                    imageQuality = ImageQuality.LOW
                )
                ShadowImageWithCache(
                    dataLambda = { covers[0] },
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = 0.dp, y = 2.dp)
                        .size(62.dp)
                        .graphicsLayer { rotationZ = 4f }
                        .smoothVectorBorderOverlay(MineCoverMainShape, Color.White.copy(alpha = 0.48f), 1.2.dp),
                    cornerRadius = 13.dp,
                    shadowAlpha = 0f,
                    imageQuality = ImageQuality.LOW
                )
            }
        }
    }
}

@Composable
private fun MineHeroMetricDivider() {
    Spacer(Modifier.width(0.5.dp).height(24.dp).background(Color.White.copy(alpha = 0.16f)))
}

@Composable
private fun MineHeroMetric(
    modifier: Modifier,
    count: Int,
    label: String,
    pressShape: Shape = RectangleShape,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .transitionSafePressHighlight(tint = Color.White.copy(alpha = 0.14f), shape = pressShape, onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = count.toString(),
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp)
        )
    }
}

@Composable
private fun MineBentoGrid(
    navController: NavController,
    stats: ListenStatsUiData?,
    openTimer: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MineTimerBentoCard(Modifier.weight(1f), openTimer)
            MinePlayCountsBentoCard(Modifier.weight(1f), stats?.totalPlays) {
                navController.toUI(UI.PlayCountStats)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MineDownloadsBentoCard(Modifier.weight(1f)) {
                navController.toUI(UI.Settings.DownloadAndCache)
            }
            MineNetworkBentoCard(Modifier.weight(1f)) {
                navController.toUI(UI.Settings.RemoteServerManagement)
            }
        }
    }
}

// Isolated so the 1-second timer countdown only recomposes this card.
@Composable
private fun MineTimerBentoCard(modifier: Modifier, onClick: () -> Unit) {
    val isDark = isFlamingoInDarkMode()
    val active = SleepTimerManager.isActive.value
    val accent = if (isDark) MineTimerAccentDark else MineTimerAccentLight
    val label = if (active) {
        val extend = SleepTimerManager.isExtendToSongEnd.value
        if (extend && SleepTimerManager.remainingSeconds.intValue == 0) {
            stringResource(R.string.mine_song_end)
        } else {
            val extendShort = stringResource(
                if (extend) R.string.mine_timer_extend_short_on else R.string.mine_timer_extend_short_off
            )
            "${SleepTimerManager.getFormattedRemainingTime()} · $extendShort"
        }
    } else {
        stringResource(
            if (SettingsLibrary.SleepTimerExtendToSongEnd) R.string.mine_timer_extend_on
            else R.string.mine_timer_extend_off
        )
    }
    MineBentoCard(
        modifier = modifier,
        icon = if (active) Icons.Filled.Timer else Icons.Outlined.Timer,
        accent = accent,
        value = stringResource(R.string.mine_timer),
        label = label,
        highlighted = active,
        statusDotColor = if (active) accent else null,
        onClick = onClick
    )
}

@Composable
private fun MinePlayCountsBentoCard(modifier: Modifier, totalPlays: Int?, onClick: () -> Unit) {
    MineBentoCard(
        modifier = modifier,
        icon = Icons.Rounded.BarChart,
        accent = MaterialTheme.colorScheme.primary,
        value = stringResource(R.string.mine_bento_listen_stats),
        label = stringResource(R.string.listen_stats_plays_count, totalPlays ?: 0),
        onClick = onClick
    )
}

// Isolated so download progress and cache scan updates stay scoped to this card.
@Composable
private fun MineDownloadsBentoCard(modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val summary by OfflineDownloadManager.summary.collectAsState()
    val revision = mineCacheRevision
    LaunchedEffect(revision) {
        val lastUpdate = cachedMineStatsUpdatedAtMs
        if (lastUpdate != 0L && android.os.SystemClock.elapsedRealtime() - lastUpdate < MINE_CACHE_REFRESH_TTL_MS) {
            return@LaunchedEffect
        }
        delay(300L)
        val bytes = withContext(Dispatchers.IO) {
            runCatching { computeTotalFlamingoCacheBytes(context) }.getOrNull()
        }
        // Ignore scans begun before a clear or a newer snapshot from settings.
        if (bytes != null && revision == mineCacheRevision && lastUpdate == cachedMineStatsUpdatedAtMs) {
            updateCachedMineCacheBytes(bytes)
        }
    }
    val hasActive = summary.activeCount > 0
    val totalBytes = cachedMineCacheBytes + summary.totalDownloadedBytes
    val sizeText = formatStorageSize(totalBytes)
    val label = if (hasActive) {
        "$sizeText · ${stringResource(R.string.mine_downloading, summary.activeCount)}"
    } else {
        sizeText
    }
    MineBentoCard(
        modifier = modifier,
        icon = Icons.Rounded.CloudDownload,
        accent = MineDownloadsAccent,
        value = stringResource(R.string.mine_download_cache),
        label = label,
        highlighted = hasActive,
        statusDotColor = if (hasActive) MineDownloadsAccent else null,
        onClick = onClick
    )
}

@Composable
private fun MineNetworkBentoCard(modifier: Modifier, onClick: () -> Unit) {
    val servers = RemoteServerManager.getAllServers().size
    val remote = MusicLibrary.remoteSongCount
    MineBentoCard(
        modifier = modifier,
        icon = Icons.Rounded.CloudQueue,
        accent = MineNetworkAccent,
        value = stringResource(R.string.mine_bento_remote_servers),
        label = stringResource(R.string.page_library_playlists_music_total, remote),
        statusDotColor = if (servers > 0) MineOnlineDotColor else null,
        onClick = onClick
    )
}

@Composable
private fun MineBentoCard(
    modifier: Modifier,
    icon: ImageVector,
    accent: Color,
    value: String,
    label: String,
    highlighted: Boolean = false,
    statusDotColor: Color? = null,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val isDark = isFlamingoInDarkMode()
    val surfaceBg = if (highlighted) {
        accent.copy(alpha = if (isDark) 0.16f else 0.10f)
    } else {
        colors.surfaceVariant
    }
    val borderColor = when {
        highlighted -> accent.copy(alpha = if (isDark) 0.36f else 0.28f)
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> Color.Black.copy(alpha = 0.05f)
    }
    Column(
        modifier = modifier
            .heightIn(min = 108.dp)
            .musicPress(onClick)
            .smoothVectorSurface(
                shape = MineCardShape,
                backgroundColor = surfaceBg,
                borderColor = borderColor,
                borderWidth = 0.5.dp
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .smoothVectorSurface(
                        shape = MineIconBadgeShape,
                        backgroundColor = accent.copy(alpha = if (isDark) 0.22f else 0.13f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(19.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (statusDotColor != null) {
                    Spacer(Modifier.size(7.dp).background(statusDotColor, CircleShape))
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant.copy(alpha = 0.48f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Column(Modifier.padding(top = 12.dp)) {
            Text(
                text = value,
                fontSize = 16.5.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
                color = if (highlighted) accent else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun MineLibrarySection(
    navController: NavController,
    scanning: Boolean,
    refresh: () -> Unit,
    firstInColumn: Boolean = false
) {
    MineSectionEyebrow(
        title = stringResource(R.string.mine_section_library),
        topPadding = if (firstInColumn) 2.dp else 22.dp
    )
    MineCardGroup {
        MineRow(
            icon = Icons.Rounded.FolderCopy,
            accent = MineLibraryAccent,
            title = stringResource(R.string.settings_library_overview),
            pressShape = MineCardTopRowShape
        ) { navController.toUI(UI.Settings.LibraryOverview) }
        MineDivider()
        MineRow(
            icon = Icons.Rounded.Refresh,
            accent = MineRefreshAccent,
            title = stringResource(if (scanning) R.string.tip_scanning else R.string.settings_library_refresh_now),
            pressShape = MineCardBottomRowShape,
            enabled = !scanning,
            showChevron = false,
            trailingIndicator = if (scanning) {
                {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MineRefreshAccent
                    )
                }
            } else null,
            onClick = refresh
        )
    }
}

@Composable
private fun MineAppearanceAndAppSections(navController: NavController) {
    val isDark = isFlamingoInDarkMode()
    val glass = if (SettingsLibrary.liquidGlassRenderMode == LiquidGlassRenderMode.GLASS_ULTRA)
        R.string.settings_performance_ui_glass_mode_ultra else R.string.settings_performance_ui_glass_mode_standard
    val context = LocalContext.current
    val cachedVersion = remember { peekAppVersionName() }
    val version by produceState(initialValue = cachedVersion.orEmpty()) {
        if (cachedVersion == null) {
            value = withContext(Dispatchers.IO) { context.appVersionName() }
        }
    }
    MineSectionEyebrow(title = stringResource(R.string.mine_playback_preferences), topPadding = 22.dp)
    MineCardGroup {
        MineRow(
            icon = Icons.Rounded.AutoAwesome,
            accent = MineUiAccent,
            title = stringResource(R.string.settings_performance_ui_title),
            value = stringResource(glass),
            pressShape = MineCardTopRowShape
        ) { navController.toUI(UI.Settings.UserInterfaceSetting) }
        MineDivider()
        MineRow(
            icon = Icons.Rounded.Subtitles,
            accent = MineLyricAccent,
            title = stringResource(R.string.settings_performance_lyric_title),
            pressShape = MineCardBottomRowShape
        ) { navController.toUI(UI.Settings.LyricSetting) }
    }
    Spacer(Modifier.height(16.dp))
    MineCardGroup {
        MineRow(
            icon = Icons.Rounded.Settings,
            accent = if (isDark) MineSettingsAccentDark else MineSettingsAccentLight,
            title = stringResource(R.string.page_settings_title),
            pressShape = MineCardTopRowShape
        ) { navController.toUI(UI.Settings.Main) }
        MineDivider()
        MineRow(
            icon = Icons.Rounded.Info,
            accent = if (isDark) MineTimerAccentDark else MineTimerAccentLight,
            title = stringResource(R.string.settings_others_about),
            value = version.takeIf { it.isNotEmpty() }?.let { "v$it" },
            valueAsPill = true,
            pressShape = MineCardBottomRowShape
        ) { navController.toUI(UI.Settings.About) }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun MineSectionEyebrow(title: String, topPadding: Dp = 22.dp) {
    Text(
        text = title,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 6.dp, top = topPadding, bottom = 8.dp)
            .semantics { heading() }
    )
}

@Composable
private fun MineCardGroup(content: @Composable () -> Unit) {
    val isDark = isFlamingoInDarkMode()
    val borderColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .smoothVectorSurface(
                shape = MineCardShape,
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                borderColor = borderColor,
                borderWidth = 0.5.dp
            )
    ) {
        content()
    }
}

@Composable
private fun MineDivider() {
    val isDark = isFlamingoInDarkMode()
    Spacer(
        Modifier
            .fillMaxWidth()
            .padding(start = 60.dp)
            .height(0.5.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.10f else 0.08f))
    )
}

@Composable
private fun MineRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    valueAsPill: Boolean = false,
    pressShape: Shape = RectangleShape,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    trailingIndicator: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val isDark = isFlamingoInDarkMode()
    val width = LocalConfiguration.current.screenWidthDp
    val compact = width < 350 || (isLandscape() && width < 760)
    val description = subtitle ?: value?.takeIf { compact && !valueAsPill }
    val badgeBg = if (enabled) {
        accent.copy(alpha = if (isDark) 0.22f else 0.13f)
    } else {
        colors.onSurface.copy(alpha = 0.08f)
    }
    val rowPressTint = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .transitionSafePressHighlight(enabled = enabled, tint = rowPressTint, shape = pressShape, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .smoothVectorSurface(shape = MineRowBadgeShape, backgroundColor = badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (enabled) accent else colors.onSurfaceVariant
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(
                text = title,
                fontSize = 15.5.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant
            )
            if (description != null) {
                Text(
                    text = description,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
        if (value != null && (valueAsPill || !compact)) {
            if (valueAsPill) {
                Text(
                    text = value,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(end = if (showChevron) 8.dp else 0.dp)
                        .smoothVectorSurface(SmoothPillShape, colors.onSurface.copy(alpha = 0.07f))
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                )
            } else {
                Text(
                    text = value,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier
                        .widthIn(max = 126.dp)
                        .padding(end = if (showChevron) 8.dp else 0.dp)
                )
            }
        }
        if (trailingIndicator != null) {
            Box(Modifier.padding(end = if (showChevron) 8.dp else 2.dp)) {
                trailingIndicator()
            }
        }
        if (showChevron) SettingsChevron()
    }
}
