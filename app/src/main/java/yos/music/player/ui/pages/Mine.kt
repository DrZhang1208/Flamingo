package yos.music.player.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.player.R
import yos.music.player.appVersionName
import yos.music.player.code.MediaController
import yos.music.player.code.SleepTimerManager
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.settings.SettingsChevron
import yos.music.player.ui.pages.settings.rememberLibraryScan
import yos.music.player.ui.pages.settings.computeTotalFlamingoCacheBytes
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

private var cachedMineCacheBytes by mutableLongStateOf(0L)
private var cachedMineStatsUpdatedAtMs = 0L
private var mineCacheRevision by mutableLongStateOf(0L)
private const val MINE_CACHE_REFRESH_TTL_MS = 15_000L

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Mine(navController: NavController, onOpenPlaylistsTab: (() -> Unit)? = null) {
    val landscape = isLandscape()
    val inset = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)
    val stats = rememberListenStatsUiData()
    val songs = MusicLibrary.songs
    val favorites = FavPlayListLibrary.favPlayList
    LaunchedEffect(stats, LibraryRef(songs), LibraryRef(favorites)) {
        val s = stats ?: return@LaunchedEffect
        delay(400L)
        prewarmDefaultReplayPeriodStats(s, songs, favorites)
    }
    val scan = rememberLibraryScan()
    val context = LocalContext.current
    val refresh = {
        Vibrator.click(context)
        scan.run()
    }

    // The dialog must survive a change from one column to two.
    var showTimer by remember { mutableStateOf(false) }
    val minutes = remember { mutableFloatStateOf(15f) }
    val extend = remember { mutableStateOf(SettingsLibrary.SleepTimerExtendToSongEnd) }
    val openTimer = {
        minutes.floatValue = 15f
        extend.value = if (SleepTimerManager.isActive.value) SleepTimerManager.isExtendToSongEnd.value
            else SettingsLibrary.SleepTimerExtendToSongEnd
        showTimer = true
    }

    Title(title = stringResource(R.string.page_mine_title)) {
        if (landscape) {
            item("mine_wide") {
                Row(inset, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f)) {
                        MineProfile(navController, stats, onOpenPlaylistsTab)
                        MineSources(navController, scan.running, refresh)
                    }
                    Column(Modifier.weight(1f)) {
                        MinePreferences(navController, stats?.totalPlays, openTimer)
                    }
                }
            }
        } else {
            item("mine_profile") {
                Column(inset) { MineProfile(navController, stats, onOpenPlaylistsTab) }
            }
            item("mine_sources") {
                Column(inset) { MineSources(navController, scan.running, refresh) }
            }
            item("mine_preferences") {
                Column(inset) { MinePreferences(navController, stats?.totalPlays, openTimer) }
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
private fun MineProfile(navController: NavController, stats: ListenStatsUiData?, openPlaylists: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val songs = MusicLibrary.songs
    Row(
        Modifier.fillMaxWidth().musicPress { navController.toUI(UI.ListenStats) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(64.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.flamingo_icon), null, Modifier.size(37.dp), tint = Color.White)
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(stringResource(R.string.listen_stats_title),
                fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
            val summary = when {
                !SettingsLibrary.ListenHistory -> stringResource(R.string.listen_stats_disabled)
                stats == null -> stringResource(R.string.app_name)
                else -> {
                    val duration = formatHoursMinutes(context, stats.weekDurationMs)
                    if (stats.listenStreakDays > 0) {
                        stringResource(R.string.mine_listening_week, duration) + " · " +
                            stringResource(R.string.listen_stats_streak_days, stats.listenStreakDays)
                    } else stringResource(R.string.listen_stats_week_and_plays, duration, stats.weekPlays)
                }
            }
            Text(summary, fontSize = 14.sp, lineHeight = 19.sp, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
        }
        SettingsChevron()
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        MineMetric(Modifier.weight(1f), songs.size, stringResource(R.string.page_library_songs)) {
            LibraryObject.setTargetListWithTitle(context.getString(R.string.page_library_songs), songs, LibraryListKind.SONGS)
            navController.toUI(UI.NormalMusic)
        }
        MetricDivider()
        MineMetric(Modifier.weight(1f), FavPlayListLibrary.favPlayList.size, stringResource(R.string.home_quick_favorites)) {
            LibraryObject.setTargetListWithTitle(context.getString(R.string.page_library_playlists_fav_title),
                FavPlayListLibrary.favPlayList, LibraryListKind.PLAYLIST)
            navController.toUI(UI.NormalMusic)
        }
        MetricDivider()
        MineMetric(Modifier.weight(1f), PlayListLibrary.playList.size, stringResource(R.string.page_library_playlists)) {
            if (openPlaylists != null) openPlaylists() else navController.toUI(UI.PlayLists)
        }
    }
}

@Composable
private fun MetricDivider() {
    Spacer(Modifier.width(0.5.dp).height(30.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)))
}

@Composable
private fun MineMetric(modifier: Modifier, count: Int, label: String, onClick: () -> Unit) {
    Column(modifier.musicPress(onClick).padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count.toString(), fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MineSources(navController: NavController, scanning: Boolean, scan: () -> Unit) {
    val remote = MusicLibrary.remoteSongCount
    val local = (MusicLibrary.songs.size - remote).coerceAtLeast(0)
    val servers = RemoteServerManager.getAllServers().size
    MineSection(stringResource(R.string.mine_sources)) {
        MineRow(Icons.Rounded.CloudQueue, stringResource(R.string.mine_network),
            subtitle = if (servers == 0) "SMB · WebDAV · AList" else stringResource(R.string.mine_remote_summary, servers, remote)
        ) { navController.toUI(UI.Settings.RemoteServerManagement) }
        MineDivider()
        MineRow(Icons.Rounded.FolderCopy, stringResource(R.string.settings_library_overview),
            subtitle = stringResource(R.string.mine_local_summary, local, MusicLibrary.allFolders.size)
        ) { navController.toUI(UI.Settings.LibraryOverview) }
        MineDivider()
        MineDownloads { navController.toUI(UI.Settings.DownloadAndCache) }
        MineDivider()
        MineRow(Icons.Rounded.Refresh,
            stringResource(if (scanning) R.string.tip_scanning else R.string.settings_library_refresh_now),
            enabled = !scanning, showChevron = false, onClick = scan)
    }
}

@Composable
private fun MineDownloads(onClick: () -> Unit) {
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
    val downloads = stringResource(R.string.mine_downloaded, summary.completedCount)
    val detail = when {
        summary.activeCount > 0 -> stringResource(R.string.mine_downloading, summary.activeCount)
        cachedMineCacheBytes > 0L -> stringResource(R.string.mine_cache_usage, formatStorageSize(cachedMineCacheBytes))
        summary.totalDownloadedBytes > 0L -> formatStorageSize(summary.totalDownloadedBytes)
        else -> null
    }
    MineRow(Icons.Rounded.CloudDownload, stringResource(R.string.mine_download_cache),
        subtitle = if (detail == null) downloads else "$downloads · $detail", onClick = onClick)
}

@Composable
private fun MinePreferences(navController: NavController, totalPlays: Int?, openTimer: () -> Unit) {
    val glass = if (SettingsLibrary.liquidGlassRenderMode == LiquidGlassRenderMode.GLASS_ULTRA)
        R.string.settings_performance_ui_glass_mode_ultra else R.string.settings_performance_ui_glass_mode_standard
    val context = LocalContext.current
    val version by produceState("") {
        value = withContext(Dispatchers.IO) { context.appVersionName() }
    }
    MineSection(stringResource(R.string.mine_playback_preferences)) {
        MineTimer(openTimer)
        MineDivider()
        MineRow(Icons.Rounded.BarChart, stringResource(R.string.mine_play_counts),
            value = totalPlays?.let { stringResource(R.string.listen_stats_plays_count, it) }
        ) { navController.toUI(UI.PlayCountStats) }
        MineDivider()
        MineRow(Icons.Rounded.AutoAwesome, stringResource(R.string.settings_performance_ui_title),
            value = stringResource(R.string.settings_performance_ui_glass_effect_title) + " · " + stringResource(glass)
        ) { navController.toUI(UI.Settings.UserInterfaceSetting) }
        MineDivider()
        MineRow(Icons.Rounded.Subtitles, stringResource(R.string.settings_performance_lyric_title)) {
            navController.toUI(UI.Settings.LyricSetting)
        }
    }
    Spacer(Modifier.height(16.dp))
    MineGroup {
        MineRow(Icons.Rounded.Settings, stringResource(R.string.page_settings_title)) {
            navController.toUI(UI.Settings.Main)
        }
        MineDivider()
        MineRow(Icons.Rounded.Info, stringResource(R.string.settings_others_about),
            value = version.takeIf { it.isNotEmpty() }?.let { "v$it" }
        ) { navController.toUI(UI.Settings.About) }
    }
    Spacer(Modifier.height(12.dp))
}

// Only this row observes the one-second countdown.
@Composable
private fun MineTimer(openTimer: () -> Unit) {
    val active = SleepTimerManager.isActive.value
    val value = when {
        !active -> stringResource(R.string.mine_timer_off)
        SleepTimerManager.isExtendToSongEnd.value && SleepTimerManager.remainingSeconds.intValue == 0 ->
            stringResource(R.string.mine_song_end)
        else -> SleepTimerManager.getFormattedRemainingTime()
    }
    MineRow(if (active) Icons.Filled.Timer else Icons.Outlined.Timer,
        stringResource(R.string.mine_timer), value = value, highlight = active, onClick = openTimer)
}

@Composable
private fun MineSection(title: String, content: @Composable () -> Unit) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp,
        modifier = Modifier.padding(top = 22.dp, bottom = 10.dp).semantics { heading() })
    MineGroup(content)
}

@Composable
private fun MineGroup(content: @Composable () -> Unit) {
    RoundColumn(modifier = Modifier.fillMaxWidth(), backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
        content = content)
}

@Composable
private fun MineDivider() {
    Spacer(Modifier.fillMaxWidth().padding(start = 52.dp).height(0.5.dp)
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)))
}

@Composable
private fun MineRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val width = LocalConfiguration.current.screenWidthDp
    val compact = width < 350 || (isLandscape() && width < 760)
    val description = subtitle ?: value?.takeIf { compact }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(23.dp),
            tint = if (enabled) colors.primary else colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 13.dp, end = 8.dp)) {
            Text(title, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
            if (description != null) {
                Text(description, fontSize = 13.sp, lineHeight = 18.sp,
                    color = if (highlight) colors.primary else colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (value != null && !compact) {
            Text(value, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (highlight) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 126.dp).padding(end = 8.dp))
        }
        if (showChevron) SettingsChevron()
    }
}
