package yos.music.player.ui.pages

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.blankj.utilcode.util.AppUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.SleepTimerManager
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.download.DownloadSummary
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.ui.UI
import yos.music.player.ui.pages.settings.computeTotalFlamingoCacheBytes
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.Title

@Volatile
private var cachedMineServerCount: Int = 0

@Volatile
private var cachedMineCacheBytes: Long = 0L

@Volatile
private var cachedMineStatsUpdatedAtMs: Long = 0L

private const val MINE_CACHE_REFRESH_TTL_MS = 15_000L

internal fun updateCachedMineCacheBytes(bytes: Long) {
    cachedMineCacheBytes = bytes.coerceAtLeast(0L)
    cachedMineStatsUpdatedAtMs = android.os.SystemClock.elapsedRealtime()
}

// 统一复用缓存了 Outline 的平滑圆角（YosRoundedCornerShape），
// 卡片、Logo、图标徽章与统计胶囊全部保持连续曲率平滑圆角。
private val MineHeroShape = YosRoundedCornerShape(22.dp)
private val MineBentoCardShape = YosRoundedCornerShape(18.dp)
private val MineCompactTileShape = YosRoundedCornerShape(16.dp)
private val MineGroupShape = YosRoundedCornerShape(18.dp)
private val MineHeroBadgeShape = YosRoundedCornerShape(14.dp)
private val MineBentoIconShape = YosRoundedCornerShape(11.dp)
private val MineCompactIconShape = YosRoundedCornerShape(10.dp)
private val MineStatChipShape = YosRoundedCornerShape(10.dp)
private val MineRowIconShape = YosRoundedCornerShape(8.5.dp)

private val MineHeroIconBrush = Brush.linearGradient(listOf(Color(0xFFFA2D48), Color(0xFFFF6B7A)))
private val MineAddSourceBrush = Brush.linearGradient(listOf(Color(0xFF0A84FF), Color(0xFF5856D6)))
private val MineDownloadCacheBrush = Brush.linearGradient(listOf(Color(0xFF10B981), Color(0xFF0EA5E9)))
private val MineLibraryOverviewBrush = Brush.linearGradient(listOf(Color(0xFF0A84FF), Color(0xFF5AC8FA)))
private val MineListenStatsBrush = Brush.linearGradient(listOf(Color(0xFFFF375F), Color(0xFFFF7A90)))
private val MineUiSettingBrush = Brush.linearGradient(listOf(Color(0xFF5E5CE6), Color(0xFF9E7BFF)))
private val MineLyricSettingBrush = Brush.linearGradient(listOf(Color(0xFF00B894), Color(0xFF55EFC4)))
private val MineSettingsBrush = Brush.linearGradient(listOf(Color(0xFF636366), Color(0xFF8E8E93)))
private val MineAboutBrush = Brush.linearGradient(listOf(Color(0xFFFA2D48), Color(0xFFFF6B6B)))

/**
 * Formats milliseconds into a crisp short Chinese duration label for the Mine hub.
 */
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Mine(
    navController: NavController,
    onOpenPlaylistsTab: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isFlamingoInDarkMode()
    val landscape = isLandscape()
    val landscapeEndInset = if (landscape) LocalLandscapeEndInset.current else 0.dp

    val songs = MusicLibrary.songs
    val favCount = FavPlayListLibrary.favPlayList.size
    val playlistCount = PlayListLibrary.playList.size
    val folderCount = MusicLibrary.allFolders.size
    val listenStats = rememberListenStatsUiData()
    val appVersion = remember { runCatching { AppUtils.getAppVersionName() }.getOrDefault("1.0") }

    val remoteSongCount = remember(songs.size) { songs.count { !it.serverId.isNullOrBlank() } }
    val localSongCount = (songs.size - remoteSongCount).coerceAtLeast(0)

    var serverCount by remember {
        mutableIntStateOf(
            if (cachedMineStatsUpdatedAtMs == 0L) {
                runCatching { RemoteServerManager.getAllServers().size }
                    .getOrDefault(cachedMineServerCount)
                    .also { cachedMineServerCount = it }
            } else {
                cachedMineServerCount
            }
        )
    }
    var totalCacheBytes by remember { mutableLongStateOf(cachedMineCacheBytes) }
    val downloadSummary by OfflineDownloadManager.summary.collectAsState()
    var isScanning by remember { mutableStateOf(false) }

    // Sleep timer dialog state (hosted inline on Mine via FlClash floating OptionDialog)
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    val timerMinutes = remember { mutableFloatStateOf(15f) }
    val timerExtend = remember { mutableStateOf(SettingsLibrary.SleepTimerExtendToSongEnd) }

    LaunchedEffect(songs.size) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (cachedMineStatsUpdatedAtMs != 0L && now - cachedMineStatsUpdatedAtMs < MINE_CACHE_REFRESH_TTL_MS) {
            return@LaunchedEffect
        }
        // 避开 Tab 切换滑入期，防止首帧切入动画中途触发磁盘遍历与重组
        delay(if (cachedMineStatsUpdatedAtMs == 0L) 260L else 360L)
        val (servers, cacheBytes) = withContext(Dispatchers.IO) {
            val sCount = runCatching { RemoteServerManager.getAllServers().size }.getOrDefault(0)
            val cBytes = runCatching { computeTotalFlamingoCacheBytes(context) }.getOrDefault(0L)
            sCount to cBytes
        }
        cachedMineServerCount = servers
        cachedMineCacheBytes = cacheBytes
        cachedMineStatsUpdatedAtMs = android.os.SystemClock.elapsedRealtime()
        serverCount = servers
        totalCacheBytes = cacheBytes
    }

    val isTimerActive = SleepTimerManager.isActive.value
    val timerSubtitle = if (isTimerActive) {
        if (SleepTimerManager.isExtendToSongEnd.value && SleepTimerManager.remainingSeconds.intValue == 0) {
            "播完当前歌曲"
        } else {
            "剩余 ${SleepTimerManager.getFormattedRemainingTime()}"
        }
    } else {
        "未开启"
    }

    val glassModeLabel = when (SettingsLibrary.liquidGlassRenderMode) {
        LiquidGlassRenderMode.GLASS_ULTRA -> "液态玻璃 · 极致"
        LiquidGlassRenderMode.GLASS_STANDARD -> "液态玻璃 · 标准"
        LiquidGlassRenderMode.LEGACY_BLUR -> "毛玻璃"
        LiquidGlassRenderMode.OFF -> "关闭"
    }

    val surfaceCardColor = if (isDark) Color(0xFF1C1C1E) else Color(0xFFF6F6F8)
    val surfaceBorderColor = (Color.Black withNight Color.White).copy(alpha = if (isDark) 0.08f else 0.05f)
    val primaryColor = MaterialTheme.colorScheme.primary

    fun openAllSongs() {
        val title = context.getString(R.string.page_library_songs)
        LibraryObject.setTargetListWithTitle(title, songs, LibraryListKind.SONGS)
        navController.toUI(UI.NormalMusic)
    }

    fun openFavorites() {
        val title = context.getString(R.string.page_library_playlists_fav_title)
        LibraryObject.setTargetListWithTitle(title, FavPlayListLibrary.favPlayList, LibraryListKind.PLAYLIST)
        navController.toUI(UI.NormalMusic)
    }

    fun triggerScan() {
        if (isScanning) return
        Vibrator.click(context)
        isScanning = true
        val scanningToast = Toast.makeText(context, R.string.tip_scanning, Toast.LENGTH_SHORT)
        scanningToast.show()
        scope.launch {
            withContext(Dispatchers.IO) {
                MusicLibrary.scanMedia(context)
            }
            scanningToast.cancel()
            val count = MediaController.mainMusicList.size
            val doneMsg = if (count == 0) {
                context.getString(R.string.tip_no_song)
            } else {
                context.getString(R.string.tip_scan_finished, count)
            }
            Toast.makeText(context, doneMsg, Toast.LENGTH_SHORT).show()
            isScanning = false
        }
    }

    Title(
        title = stringResource(id = R.string.page_mine_title),
        content = {
            if (landscape) {
                item("mine_landscape_top") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp + landscapeEndInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(Modifier.weight(1.15f)) {
                            MineHeroCard(
                                localSongCount = localSongCount,
                                remoteSongCount = remoteSongCount,
                                totalSongs = songs.size,
                                favCount = favCount,
                                playlistCount = playlistCount,
                                weekDurationMs = listenStats?.weekDurationMs ?: 0L,
                                streakDays = listenStats?.listenStreakDays ?: 0,
                                appVersion = appVersion,
                                isDark = isDark,
                                onSongsClick = ::openAllSongs,
                                onFavClick = ::openFavorites,
                                onPlaylistsClick = {
                                    if (onOpenPlaylistsTab != null) onOpenPlaylistsTab()
                                    else navController.toUI(UI.PlayLists)
                                },
                                onStatsClick = { navController.toUI(UI.ListenStats) },
                                onVersionClick = { navController.toUI(UI.Settings.About) }
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            MineCoreBentoRow(
                                serverCount = serverCount,
                                totalCacheBytes = totalCacheBytes,
                                downloadSummary = downloadSummary,
                                surfaceColor = surfaceCardColor,
                                borderColor = surfaceBorderColor,
                                isDark = isDark,
                                onAddSource = { navController.toUI(UI.Settings.RemoteServerManagement) },
                                onDownloadCache = { navController.toUI(UI.Settings.DownloadAndCache) }
                            )
                            MineQuickToolsRow(
                                isTimerActive = isTimerActive,
                                timerSubtitle = timerSubtitle,
                                isScanning = isScanning,
                                surfaceColor = surfaceCardColor,
                                borderColor = surfaceBorderColor,
                                primaryColor = primaryColor,
                                isDark = isDark,
                                onSleepTimerClick = {
                                    timerMinutes.floatValue = 15f
                                    timerExtend.value = if (SleepTimerManager.isActive.value) {
                                        SleepTimerManager.isExtendToSongEnd.value
                                    } else {
                                        SettingsLibrary.SleepTimerExtendToSongEnd
                                    }
                                    showSleepTimerDialog = true
                                },
                                onScanClick = ::triggerScan
                            )
                        }
                    }
                }
            } else {
                item("mine_hero") {
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        MineHeroCard(
                            localSongCount = localSongCount,
                            remoteSongCount = remoteSongCount,
                            totalSongs = songs.size,
                            favCount = favCount,
                            playlistCount = playlistCount,
                            weekDurationMs = listenStats?.weekDurationMs ?: 0L,
                            streakDays = listenStats?.listenStreakDays ?: 0,
                            appVersion = appVersion,
                            isDark = isDark,
                            onSongsClick = ::openAllSongs,
                            onFavClick = ::openFavorites,
                            onPlaylistsClick = {
                                if (onOpenPlaylistsTab != null) onOpenPlaylistsTab()
                                else navController.toUI(UI.PlayLists)
                            },
                            onStatsClick = { navController.toUI(UI.ListenStats) },
                            onVersionClick = { navController.toUI(UI.Settings.About) }
                        )
                    }
                }

                item("mine_core_bento") {
                    Spacer(Modifier.height(14.dp))
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        MineCoreBentoRow(
                            serverCount = serverCount,
                            totalCacheBytes = totalCacheBytes,
                            downloadSummary = downloadSummary,
                            surfaceColor = surfaceCardColor,
                            borderColor = surfaceBorderColor,
                            isDark = isDark,
                            onAddSource = { navController.toUI(UI.Settings.RemoteServerManagement) },
                            onDownloadCache = { navController.toUI(UI.Settings.DownloadAndCache) }
                        )
                    }
                }

                item("mine_quick_tools") {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        MineQuickToolsRow(
                            isTimerActive = isTimerActive,
                            timerSubtitle = timerSubtitle,
                            isScanning = isScanning,
                            surfaceColor = surfaceCardColor,
                            borderColor = surfaceBorderColor,
                            primaryColor = primaryColor,
                            isDark = isDark,
                            onSleepTimerClick = {
                                timerMinutes.floatValue = 15f
                                timerExtend.value = if (SleepTimerManager.isActive.value) {
                                    SleepTimerManager.isExtendToSongEnd.value
                                } else {
                                    SettingsLibrary.SleepTimerExtendToSongEnd
                                }
                                showSleepTimerDialog = true
                            },
                            onScanClick = ::triggerScan
                        )
                    }
                }
            }

            item("mine_section_media") {
                Spacer(Modifier.height(20.dp))
                MineSectionTitle("媒体与个性", landscapeEndInset)
                Spacer(Modifier.height(8.dp))
                MineGroupCard(
                    surfaceColor = surfaceCardColor,
                    borderColor = surfaceBorderColor,
                    endInset = landscapeEndInset
                ) {
                    MineListRow(
                        icon = Icons.Rounded.FolderCopy,
                        iconBrush = MineLibraryOverviewBrush,
                        title = stringResource(id = R.string.settings_library_overview),
                        badge = if (folderCount > 0) "$folderCount 个文件夹" else "管理目录",
                        onClick = { navController.toUI(UI.Settings.LibraryOverview) }
                    )
                    MineRowDivider(isDark)
                    MineListRow(
                        icon = Icons.Rounded.BarChart,
                        iconBrush = MineListenStatsBrush,
                        title = stringResource(id = R.string.mine_stats_title),
                        badge = listenStats?.let { "播放 ${it.totalPlays} 次" } ?: "查看统计",
                        onClick = { navController.toUI(UI.PlayCountStats) }
                    )
                    MineRowDivider(isDark)
                    MineListRow(
                        icon = Icons.Rounded.AutoAwesome,
                        iconBrush = MineUiSettingBrush,
                        title = stringResource(id = R.string.settings_performance_ui_title),
                        badge = glassModeLabel,
                        onClick = { navController.toUI(UI.Settings.UserInterfaceSetting) }
                    )
                    MineRowDivider(isDark)
                    MineListRow(
                        icon = Icons.Rounded.Subtitles,
                        iconBrush = MineLyricSettingBrush,
                        title = stringResource(id = R.string.settings_performance_lyric_title),
                        badge = null,
                        onClick = { navController.toUI(UI.Settings.LyricSetting) }
                    )
                }
            }

            item("mine_section_app") {
                Spacer(Modifier.height(18.dp))
                MineSectionTitle("应用", landscapeEndInset)
                Spacer(Modifier.height(8.dp))
                MineGroupCard(
                    surfaceColor = surfaceCardColor,
                    borderColor = surfaceBorderColor,
                    endInset = landscapeEndInset
                ) {
                    MineListRow(
                        icon = Icons.Rounded.Settings,
                        iconBrush = MineSettingsBrush,
                        title = stringResource(id = R.string.page_settings_title),
                        badge = "音频 · 播放 · 通知",
                        onClick = { navController.toUI(UI.Settings.Main) }
                    )
                    MineRowDivider(isDark)
                    MineListRow(
                        icon = Icons.Rounded.Info,
                        iconBrush = MineAboutBrush,
                        title = stringResource(id = R.string.settings_others_about),
                        badge = "v$appVersion",
                        onClick = { navController.toUI(UI.Settings.About) }
                    )
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    )

    if (showSleepTimerDialog) {
        val currentSongUri = MediaController.musicPlaying.value?.uri?.toString()
        val page = sleepTimerDialogPage(
            key = "mine_sleep_timer",
            context = context,
            currentSongUri = currentSongUri,
            minutes = timerMinutes,
            extendToSongEnd = timerExtend
        )
        OptionDialog(
            page = page,
            onDismissRequest = { showSleepTimerDialog = false }
        )
    }
}

@Composable
private fun MineHeroCard(
    localSongCount: Int,
    remoteSongCount: Int,
    totalSongs: Int,
    favCount: Int,
    playlistCount: Int,
    weekDurationMs: Long,
    streakDays: Int,
    appVersion: String,
    isDark: Boolean,
    onSongsClick: () -> Unit,
    onFavClick: () -> Unit,
    onPlaylistsClick: () -> Unit,
    onStatsClick: () -> Unit,
    onVersionClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val shape = MineHeroShape
    val heroBrush = remember(isDark, primary) {
        if (isDark) {
            Brush.linearGradient(
                listOf(
                    primary.copy(alpha = 0.22f),
                    Color(0xFF231922),
                    Color(0xFF1C1C20)
                )
            )
        } else {
            Brush.linearGradient(
                listOf(
                    primary.copy(alpha = 0.11f),
                    Color(0xFFFFF3F5),
                    Color(0xFFF9F6FA)
                )
            )
        }
    }
    val heroBorder = primary.copy(alpha = if (isDark) 0.22f else 0.14f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(heroBrush)
            .border(0.85.dp, heroBorder, shape)
            .padding(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(MineHeroBadgeShape)
                    .background(MineHeroIconBrush),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.flamingo_icon),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "我的音乐空间",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (streakDays > 0) {
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(primary.copy(alpha = if (isDark) 0.24f else 0.12f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocalFireDepartment,
                                contentDescription = null,
                                tint = primary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(
                                text = "${streakDays}天",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = primary
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                val subtitle = when {
                    remoteSongCount > 0 -> "本地 $localSongCount 首 · 远程 $remoteSongCount 首"
                    localSongCount > 0 -> "本地曲库 $localSongCount 首 · 纯净离线聆听"
                    else -> "添加本地目录或远程服务器开始聆听"
                }
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background((Color.Black withNight Color.White).copy(alpha = if (isDark) 0.12f else 0.06f))
                    .clickable(onClick = onVersionClick)
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "v$appVersion",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.6.dp)
                .background((Color.Black withNight Color.White).copy(alpha = if (isDark) 0.10f else 0.07f))
        )

        Spacer(Modifier.height(13.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MineStatMetric(
                value = totalSongs.toString(),
                label = "歌曲",
                modifier = Modifier.weight(1f),
                onClick = onSongsClick
            )
            MineStatMetricDivider(isDark)
            MineStatMetric(
                value = favCount.toString(),
                label = "喜爱",
                modifier = Modifier.weight(1f),
                onClick = onFavClick
            )
            MineStatMetricDivider(isDark)
            MineStatMetric(
                value = playlistCount.toString(),
                label = "歌单",
                modifier = Modifier.weight(1f),
                onClick = onPlaylistsClick
            )
            MineStatMetricDivider(isDark)
            MineStatMetric(
                value = formatMineDurationShort(weekDurationMs),
                label = "本周听歌",
                modifier = Modifier.weight(1.25f),
                onClick = onStatsClick
            )
        }
    }
}

@Composable
private fun MineStatMetric(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(MineStatChipShape)
            .clickable(onClick = onClick)
            .padding(vertical = 3.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            maxLines = 1
        )
    }
}

@Composable
private fun MineStatMetricDivider(isDark: Boolean) {
    Box(
        modifier = Modifier
            .width(0.6.dp)
            .height(24.dp)
            .background((Color.Black withNight Color.White).copy(alpha = if (isDark) 0.12f else 0.08f))
    )
}

@Composable
private fun MineCoreBentoRow(
    serverCount: Int,
    totalCacheBytes: Long,
    downloadSummary: DownloadSummary,
    surfaceColor: Color,
    borderColor: Color,
    isDark: Boolean,
    onAddSource: () -> Unit,
    onDownloadCache: () -> Unit
) {
    val downloadCacheSubtitle = when {
        downloadSummary.activeCount > 0 ->
            "正在下载 ${downloadSummary.activeCount} 首 · 已下 ${downloadSummary.completedCount} 首"
        downloadSummary.completedCount > 0 && totalCacheBytes > 0L ->
            "已下 ${downloadSummary.completedCount} 首 · 缓存 ${formatStorageSize(totalCacheBytes)}"
        downloadSummary.completedCount > 0 ->
            "已下载 ${downloadSummary.completedCount} 首 · ${formatStorageSize(downloadSummary.totalDownloadedBytes)}"
        totalCacheBytes > 0L ->
            "已用缓存 ${formatStorageSize(totalCacheBytes)}"
        else -> "离线下载与缓存管理"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MineBentoCard(
            icon = Icons.Rounded.CloudQueue,
            iconBrush = MineAddSourceBrush,
            title = stringResource(id = R.string.mine_add_source),
            subtitle = if (serverCount > 0) "已配置 $serverCount 个服务器" else "SMB · WebDAV",
            surfaceColor = surfaceColor,
            borderColor = borderColor,
            modifier = Modifier.weight(1f),
            onClick = onAddSource
        )
        MineBentoCard(
            icon = Icons.Rounded.CloudDownload,
            iconBrush = MineDownloadCacheBrush,
            title = stringResource(id = R.string.mine_download_cache),
            subtitle = downloadCacheSubtitle,
            surfaceColor = surfaceColor,
            borderColor = borderColor,
            modifier = Modifier.weight(1f),
            onClick = onDownloadCache
        )
    }
}

@Composable
private fun MineQuickToolsRow(
    isTimerActive: Boolean,
    timerSubtitle: String,
    isScanning: Boolean,
    surfaceColor: Color,
    borderColor: Color,
    primaryColor: Color,
    isDark: Boolean,
    onSleepTimerClick: () -> Unit,
    onScanClick: () -> Unit
) {
    val activeBorder = if (isTimerActive) primaryColor.copy(alpha = 0.45f) else borderColor
    val activeBg = if (isTimerActive) {
        primaryColor.copy(alpha = if (isDark) 0.14f else 0.07f)
    } else surfaceColor

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MineCompactToolTile(
            icon = if (isTimerActive) Icons.Filled.Timer else Icons.Outlined.Timer,
            iconTint = if (isTimerActive) primaryColor else Color(0xFFAF52DE),
            title = "睡眠定时",
            subtitle = timerSubtitle,
            highlightSubtitle = isTimerActive,
            surfaceColor = activeBg,
            borderColor = activeBorder,
            isDark = isDark,
            modifier = Modifier.weight(1f),
            onClick = onSleepTimerClick
        )
        MineCompactToolTile(
            icon = Icons.Rounded.Refresh,
            iconTint = Color(0xFFFF9500),
            title = "扫描媒体库",
            subtitle = if (isScanning) "正在刷新…" else "更新本地与远程",
            highlightSubtitle = isScanning,
            surfaceColor = surfaceColor,
            borderColor = borderColor,
            isDark = isDark,
            modifier = Modifier.weight(1f),
            onClick = onScanClick
        )
    }
}

@Composable
private fun MineBentoCard(
    icon: ImageVector,
    iconBrush: Brush,
    title: String,
    subtitle: String,
    surfaceColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = MineBentoCardShape
    Column(
        modifier = modifier
            .clip(shape)
            .background(surfaceColor)
            .border(0.75.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(MineBentoIconShape)
                    .background(iconBrush),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.54f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MineCompactToolTile(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    highlightSubtitle: Boolean,
    surfaceColor: Color,
    borderColor: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = MineCompactTileShape
    Row(
        modifier = modifier
            .clip(shape)
            .background(surfaceColor)
            .border(0.75.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(MineCompactIconShape)
                .background(iconTint.copy(alpha = if (isDark) 0.22f else 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                fontWeight = if (highlightSubtitle) FontWeight.Medium else FontWeight.Normal,
                color = if (highlightSubtitle) iconTint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.52f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MineSectionTitle(
    text: String,
    endInset: androidx.compose.ui.unit.Dp
) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f),
        modifier = Modifier.padding(start = 26.dp, end = 20.dp + endInset)
    )
}

@Composable
private fun MineGroupCard(
    surfaceColor: Color,
    borderColor: Color,
    endInset: androidx.compose.ui.unit.Dp,
    content: @Composable () -> Unit
) {
    val shape = MineGroupShape
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp + endInset)
            .clip(shape)
            .background(surfaceColor)
            .border(0.75.dp, borderColor, shape)
    ) {
        content()
    }
}

@Composable
private fun MineListRow(
    icon: ImageVector,
    iconBrush: Brush,
    title: String,
    badge: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 12.5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(MineRowIconShape)
                .background(iconBrush),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!badge.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = badge,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.46f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun MineRowDivider(isDark: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 57.dp)
            .height(0.5.dp)
            .background((Color.Black withNight Color.White).copy(alpha = if (isDark) 0.08f else 0.06f))
    )
}
