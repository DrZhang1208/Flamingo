package yos.music.player.ui.pages.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.YosPlaybackService
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.UI
import yos.music.player.ui.pages.transitionSafePressHighlight
import yos.music.player.ui.pages.updateCachedMineCacheBytes
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.PopupTriggerScrollDelayMs
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import java.io.File
import java.util.Locale

private val StorageHeroCardShape = YosRoundedCornerShape(16.dp)
private val StorageHeroBadgeShape = YosRoundedCornerShape(12.dp)
private val CacheRowIconShape = YosRoundedCornerShape(9.dp)
private val ProgressBarCapsuleShape = RoundedCornerShape(50)
private val DownloadAccentColor = Color(0xFF10B981)
private val CoverAccentColor = Color(0xFF5E5CE6)
private val DangerAccentColor = Color(0xFFE53935)
private val SegmentedBarSpring = spring<Float>(stiffness = 280f)

private fun Modifier.smoothFill(shape: Shape, color: Color): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
            drawOutline(outline = outline, color = color)
        }
    }

@Immutable
internal data class CacheLimitOption(
    val sizeMb: Int,
    val label: String
)

internal val CACHE_LIMIT_OPTIONS: List<CacheLimitOption> = listOf(
    CacheLimitOption(500, "500 MB"),
    CacheLimitOption(1024, "1 GB"),
    CacheLimitOption(5120, "5 GB"),
    CacheLimitOption(10240, "10 GB"),
    CacheLimitOption(0, "无限制")
)

@Immutable
internal data class StorageBreakdown(
    val audioBytes: Long,
    val coverBytes: Long,
    val totalBytes: Long,
    val audioFraction: Float,
    val coverFraction: Float,
    val limitUsageFraction: Float?,
    val downloadBytes: Long = 0L,
    val downloadFraction: Float = 0f
)

@Immutable
private data class CacheSnapshot(
    val downloadBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val coverBytes: Long = 0L,
    val tagCount: Int = 0
)

@Volatile
private var cachedDownloadAndCacheSnapshot: CacheSnapshot? = null

internal fun formatStorageSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L * 1024L ->
            String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        safe >= 1024L * 1024L ->
            String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        safe >= 1024L ->
            String.format(Locale.US, "%.1f KB", safe / 1024.0)
        else -> "$safe B"
    }
}

internal fun computeStorageBreakdown(
    audioBytes: Long,
    coverBytes: Long,
    limitMb: Int,
    downloadBytes: Long = 0L
): StorageBreakdown {
    val safeDownload = downloadBytes.coerceAtLeast(0L)
    val safeAudio = audioBytes.coerceAtLeast(0L)
    val safeCover = coverBytes.coerceAtLeast(0L)
    val total = safeDownload + safeAudio + safeCover
    val downloadFrac = if (total > 0L) (safeDownload.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val audioFrac = if (total > 0L) (safeAudio.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val coverFrac = if (total > 0L) (safeCover.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val limitUsage = if (limitMb > 0) {
        val limitBytes = limitMb.toLong() * 1024L * 1024L
        (safeAudio.toDouble() / limitBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    } else null
    return StorageBreakdown(
        audioBytes = safeAudio,
        coverBytes = safeCover,
        totalBytes = total,
        audioFraction = audioFrac,
        coverFraction = coverFrac,
        limitUsageFraction = limitUsage,
        downloadBytes = safeDownload,
        downloadFraction = downloadFrac
    )
}

internal fun computeDirectorySizeBytes(dir: File?, excludeMetadata: Boolean = false): Long {
    if (dir == null || !dir.exists()) return 0L
    var total = 0L
    dir.walkTopDown().forEach { file ->
        if (file.isFile) {
            if (excludeMetadata && isCacheMetadataFile(file)) return@forEach
            total += file.length().coerceAtLeast(0L)
        }
    }
    return total
}

internal fun computeTotalFlamingoCacheBytes(context: Context): Long {
    val activeCacheBytes = YosPlaybackService.getCachedResourceBytes()
    val audioBytes = if (activeCacheBytes > 0L) {
        activeCacheBytes
    } else {
        computeDirectorySizeBytes(File(context.cacheDir, "audio_cache"), excludeMetadata = true)
    }
    val coverBytes = computeDirectorySizeBytes(RemoteTagDatabase.coverDir())
    return audioBytes + coverBytes
}

private fun isCacheMetadataFile(file: File): Boolean {
    val name = file.name
    return name == "cache.uid" || name.endsWith(".uid") || name == "index" || name.endsWith(".index")
}

private enum class CacheClearTarget {
    AUDIO, TAGS_AND_COVERS, ALL, DOWNLOADS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadAndCache(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    onOpenDownloadsList: (() -> Unit)? = null,
    onOpenDownloadQueue: (() -> Unit)? = null
) = SettingBackground {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isFlamingoInDarkMode()

    val downloadSummary by OfflineDownloadManager.summary.collectAsState()
    val pendingCount = downloadSummary.activeCount + downloadSummary.pausedCount + downloadSummary.failedCount

    var refreshKey by remember { mutableIntStateOf(0) }
    var snapshot by remember {
        mutableStateOf(
            cachedDownloadAndCacheSnapshot ?: CacheSnapshot(
                downloadBytes = downloadSummary.totalDownloadedBytes
            )
        )
    }
    var selectedLimitMb by remember { mutableIntStateOf(SettingsLibrary.RemoteCacheSizeMB) }
    var showCacheLimitMenu by remember { mutableStateOf(false) }
    var cacheLimitAnchor by remember { mutableStateOf(Rect.Zero) }
    val cacheLimitMenuController = rememberFloatingPopupMenuController()
    var clearConfirm by remember { mutableStateOf<CacheClearTarget?>(null) }
    val transitionWork = LocalTransitionWork.current

    LaunchedEffect(refreshKey, downloadSummary.totalDownloadedBytes, downloadSummary.completedCount) {
        // Delay initial disk traversal past NavHost's 420ms slide-in transition so opening feels instant.
        if (refreshKey == 0) {
            delay(460L)
            if (transitionWork != null && transitionWork.moving) {
                snapshotFlow { !transitionWork.moving }.first { it }
            }
        }
        val fresh = withContext(Dispatchers.IO) {
            val downloadBytes = OfflineDownloadManager.computeFreshDiskBytes()
            val activeAudio = YosPlaybackService.getCachedResourceBytes()
            val audioBytes = if (activeAudio > 0L) {
                activeAudio
            } else {
                computeDirectorySizeBytes(File(context.cacheDir, "audio_cache"), excludeMetadata = true)
            }
            val coverBytes = computeDirectorySizeBytes(RemoteTagDatabase.coverDir())
            val tagCount = runCatching { RemoteTagDatabase.count() }.getOrDefault(0)
            CacheSnapshot(
                downloadBytes = downloadBytes,
                audioBytes = audioBytes,
                coverBytes = coverBytes,
                tagCount = tagCount
            )
        }
        cachedDownloadAndCacheSnapshot = fresh
        snapshot = fresh
        updateCachedMineCacheBytes(fresh.audioBytes + fresh.coverBytes)
    }

    val breakdown = remember(snapshot.downloadBytes, snapshot.audioBytes, snapshot.coverBytes, selectedLimitMb) {
        computeStorageBreakdown(
            audioBytes = snapshot.audioBytes,
            coverBytes = snapshot.coverBytes,
            limitMb = selectedLimitMb,
            downloadBytes = snapshot.downloadBytes
        )
    }

    val audioColor = MaterialTheme.colorScheme.primary
    val cardSurface = MaterialTheme.colorScheme.onSecondary
    val trackBgColor = (Color.Black withNight Color.White).copy(alpha = 0.08f)

    // Draw-phase animated bar fractions (zero per-frame layout / recomposition).
    val dlAnim = remember { Animatable(if (breakdown.totalBytes > 0L) breakdown.downloadFraction else 0f) }
    val audioAnim = remember { Animatable(if (breakdown.totalBytes > 0L) breakdown.audioFraction else 0f) }
    val coverAnim = remember { Animatable(if (breakdown.totalBytes > 0L) breakdown.coverFraction else 0f) }
    LaunchedEffect(breakdown.totalBytes, breakdown.downloadFraction, breakdown.audioFraction, breakdown.coverFraction) {
        val targetDl = if (breakdown.totalBytes > 0L) breakdown.downloadFraction else 0f
        val targetAudio = if (breakdown.totalBytes > 0L) breakdown.audioFraction else 0f
        val targetCover = if (breakdown.totalBytes > 0L) breakdown.coverFraction else 0f
        launch { dlAnim.animateTo(targetDl, SegmentedBarSpring) }
        launch { audioAnim.animateTo(targetAudio, SegmentedBarSpring) }
        launch { coverAnim.animateTo(targetCover, SegmentedBarSpring) }
    }

    Title(
        title = stringResource(id = R.string.mine_download_cache),
        onBack = { navController.backOr(onBack) },
        content = {
            item("storage_hero") {
                Spacer(Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .smoothFill(StorageHeroCardShape, cardSurface)
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .smoothFill(StorageHeroBadgeShape, audioColor.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Storage,
                                contentDescription = null,
                                tint = audioColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "已占用存储空间",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatStorageSize(breakdown.totalBytes),
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        val limitLabel = CACHE_LIMIT_OPTIONS.firstOrNull { it.sizeMb == selectedLimitMb }?.label
                            ?: "${selectedLimitMb} MB"
                        Row(
                            modifier = Modifier
                                .smoothFill(SmoothPillShape, audioColor.copy(alpha = if (isDark) 0.18f else 0.10f))
                                .floatingPopupMenuTrigger(
                                    controller = cacheLimitMenuController,
                                    isOpen = { showCacheLimitMenu },
                                    onAnchorBounds = { cacheLimitAnchor = it },
                                    onOpen = { showCacheLimitMenu = true },
                                    holdDelayMs = PopupTriggerScrollDelayMs
                                )
                                .padding(start = 11.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "缓存上限 $limitLabel",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = audioColor
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "调整音频缓存上限",
                                tint = audioColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Single draw-phase 3-segment proportional bar.
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(ProgressBarCapsuleShape)
                            .drawBehind {
                                drawRect(trackBgColor)
                                val barW = size.width
                                val barH = size.height
                                val gap = 2.dp.toPx()
                                val minSeg = barW * 0.02f
                                val rawDl = dlAnim.value
                                val rawAudio = audioAnim.value
                                val rawCover = coverAnim.value
                                val segments = buildList {
                                    if (rawDl > 0.005f) add(DownloadAccentColor to (barW * rawDl).coerceAtLeast(minSeg))
                                    if (rawAudio > 0.005f) add(audioColor to (barW * rawAudio).coerceAtLeast(minSeg))
                                    if (rawCover > 0.005f) add(CoverAccentColor to (barW * rawCover).coerceAtLeast(minSeg))
                                }
                                var x = 0f
                                segments.forEachIndexed { idx, (color, segWidth) ->
                                    val w = segWidth.coerceAtMost((barW - x).coerceAtLeast(0f))
                                    if (w > 0f) {
                                        drawRect(
                                            color = color,
                                            topLeft = Offset(x, 0f),
                                            size = Size(w, barH)
                                        )
                                        x += w
                                        if (idx < segments.lastIndex) x += gap
                                    }
                                }
                            }
                    )

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StorageLegendChip(
                            color = DownloadAccentColor,
                            label = "离线下载",
                            value = "${formatStorageSize(breakdown.downloadBytes)} · ${downloadSummary.completedCount} 首",
                            modifier = Modifier.weight(1f)
                        )
                        StorageLegendChip(
                            color = audioColor,
                            label = "音频缓存",
                            value = formatStorageSize(breakdown.audioBytes),
                            modifier = Modifier.weight(1f)
                        )
                        StorageLegendChip(
                            color = CoverAccentColor,
                            label = "封面与标签",
                            value = formatStorageSize(breakdown.coverBytes),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item("download_management") {
                GroupSpacer()
                ListHeader("下载管理")
                RoundColumn {
                    val queueSubtitle = when {
                        downloadSummary.activeCount > 0 ->
                            "正在下载 ${downloadSummary.activeCount} 首" +
                                if (downloadSummary.pausedCount + downloadSummary.failedCount > 0) {
                                    " · 暂停/失败 ${downloadSummary.pausedCount + downloadSummary.failedCount} 首"
                                } else ""
                        pendingCount > 0 ->
                            "暂停/失败 $pendingCount 首 · 点击查看"
                        else -> "查看正在下载与排队任务"
                    }
                    val rowPressTint = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .transitionSafePressHighlight(tint = rowPressTint) {
                                if (onOpenDownloadQueue != null) onOpenDownloadQueue()
                                else navController.toUI(UI.DownloadQueue)
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CacheRowIcon(
                            icon = Icons.Rounded.Downloading,
                            tint = Color(0xFF0EA5E9),
                            isDark = isDark
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "正在下载",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = queueSubtitle,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (pendingCount > 0) {
                            Box(
                                modifier = Modifier
                                    .smoothFill(SmoothPillShape, DownloadAccentColor.copy(alpha = if (isDark) 0.22f else 0.14f))
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "$pendingCount",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DownloadAccentColor
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Icon(
                            painter = painterResource(id = R.drawable.ic_action_next),
                            contentDescription = null,
                            modifier = Modifier
                                .height(11.dp)
                                .alpha(0.3f),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    Divider()

                    val completedCount = downloadSummary.completedCount
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .transitionSafePressHighlight(tint = rowPressTint) {
                                if (onOpenDownloadsList != null) onOpenDownloadsList()
                                else navController.toUI(UI.Downloads)
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CacheRowIcon(
                            icon = Icons.Rounded.DownloadDone,
                            tint = DownloadAccentColor,
                            isDark = isDark
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "离线音乐",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (completedCount > 0) {
                                    "$completedCount 首可离线播放 · ${formatStorageSize(breakdown.downloadBytes)}"
                                } else {
                                    "尚未下载远程歌曲"
                                },
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (completedCount > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(ProgressBarCapsuleShape)
                                    .background(DownloadAccentColor.copy(alpha = if (isDark) 0.22f else 0.12f))
                                    .clickable {
                                        Vibrator.click(context)
                                        scope.launch(Dispatchers.IO) {
                                            val offlineItems = OfflineDownloadManager.getOfflineMediaItems()
                                            if (offlineItems.isNotEmpty()) {
                                                MediaController.prepare(offlineItems.first(), offlineItems)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = "播放",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DownloadAccentColor
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Icon(
                            painter = painterResource(id = R.drawable.ic_action_next),
                            contentDescription = null,
                            modifier = Modifier
                                .height(11.dp)
                                .alpha(0.3f),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }

            item("download_settings") {
                GroupSpacer()
                ListHeader("下载设置")
                RoundColumn {
                    SwitchItem(
                        title = "仅在 Wi-Fi 下下载",
                        desc = "开启后在移动网络下自动暂停下载任务",
                        onClick = {
                            SettingsLibrary.DownloadWifiOnly = !SettingsLibrary.DownloadWifiOnly
                            OfflineDownloadManager.onWifiOnlySettingChanged()
                        },
                        checkedLambda = { SettingsLibrary.DownloadWifiOnly }
                    )
                }
            }

            item("cleanup_actions") {
                GroupSpacer()
                ListHeader("存储与缓存清理")
                RoundColumn {
                    CacheActionRow(
                        icon = Icons.Rounded.MusicNote,
                        iconTint = audioColor,
                        title = "清除音频缓存",
                        subtitle = "不影响离线音乐",
                        trailing = formatStorageSize(breakdown.audioBytes),
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.AUDIO }
                    )
                    Divider()
                    CacheActionRow(
                        icon = Icons.Rounded.Image,
                        iconTint = CoverAccentColor,
                        title = "清除标签与封面缓存",
                        subtitle = "不影响离线歌曲的本地封面",
                        trailing = "${snapshot.tagCount} 条",
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.TAGS_AND_COVERS }
                    )
                    Divider()
                    CacheActionRow(
                        icon = Icons.Rounded.CleaningServices,
                        iconTint = DangerAccentColor,
                        title = "一键清理全部缓存",
                        subtitle = "释放临时缓存，保留离线音乐",
                        trailing = formatStorageSize(breakdown.audioBytes + breakdown.coverBytes),
                        isDestructive = true,
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.ALL }
                    )
                    Divider()
                    CacheActionRow(
                        icon = Icons.Rounded.DeleteSweep,
                        iconTint = DangerAccentColor,
                        title = "清空全部离线下载",
                        subtitle = "删除所有远程歌曲的离线副本及附件",
                        trailing = "${downloadSummary.completedCount} 首",
                        isDestructive = true,
                        isDark = isDark,
                        onClick = {
                            if (downloadSummary.completedCount > 0 || pendingCount > 0) {
                                clearConfirm = CacheClearTarget.DOWNLOADS
                            } else {
                                Toast.makeText(context, "暂无离线内容", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    )

    if (showCacheLimitMenu) {
        FloatingPopupMenu(
            anchorBounds = cacheLimitAnchor,
            items = CACHE_LIMIT_OPTIONS.map { option ->
                val isSelected = selectedLimitMb == option.sizeMb
                FloatingMenuItem(
                    label = option.label,
                    isSelected = isSelected,
                    trailingIcon = if (isSelected) Icons.Rounded.Check else null,
                    onClick = {
                        Vibrator.click(context)
                        selectedLimitMb = option.sizeMb
                        SettingsLibrary.RemoteCacheSizeMB = option.sizeMb
                    }
                )
            },
            controller = cacheLimitMenuController,
            onDismissRequest = { showCacheLimitMenu = false },
            header = {
                Text(
                    text = "音频缓存上限",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .alpha(0.55f)
                        .padding(horizontal = 2.dp, vertical = 1.dp)
                )
            }
        )
    }

    clearConfirm?.let { target ->
        val (dialogTitle, dialogSubtitle) = when (target) {
            CacheClearTarget.AUDIO -> "清除音频缓存" to "确定要清除所有临时音频缓存吗？离线音乐不会受影响。"
            CacheClearTarget.TAGS_AND_COVERS -> "清除标签与封面缓存" to "确定要清除远程音乐标签与封面缓存吗？离线歌曲的本地封面会继续保留。"
            CacheClearTarget.ALL -> "清理全部缓存" to "确定要清理临时音频与标签封面缓存吗？离线音乐和本地歌曲不会受影响。"
            CacheClearTarget.DOWNLOADS -> "清空全部离线下载" to "确定要删除全部 ${downloadSummary.completedCount} 首离线歌曲及下载任务吗？删除后离线将无法播放。"
        }
        OptionDialog(
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = DangerAccentColor,
                    modifier = Modifier.size(30.dp)
                )
            },
            title = dialogTitle,
            subTitle = dialogSubtitle,
            content = null,
            positiveContent = if (target == CacheClearTarget.DOWNLOADS) "删除" else "清理",
            onPositive = {
                clearConfirm = null
                scope.launch(Dispatchers.IO) {
                    val audioDir = File(context.cacheDir, "audio_cache")
                    when (target) {
                        CacheClearTarget.AUDIO -> clearAudioCacheFiles(audioDir)
                        CacheClearTarget.TAGS_AND_COVERS -> {
                            RemoteTagDatabase.clearAll()
                            OfflineDownloadManager.refreshCoversAfterTagCacheCleared()
                            LyricsController.clearCache()
                        }
                        CacheClearTarget.ALL -> {
                            clearAudioCacheFiles(audioDir)
                            RemoteTagDatabase.clearAll()
                            OfflineDownloadManager.refreshCoversAfterTagCacheCleared()
                            LyricsController.clearCache()
                        }
                        CacheClearTarget.DOWNLOADS -> {
                            OfflineDownloadManager.clearAllDownloads()
                        }
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            if (target == CacheClearTarget.DOWNLOADS) "已清空离线下载" else "清理完成",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshKey++
                    }
                }
            },
            negativeContent = "取消",
            onNegative = { clearConfirm = null },
            onDismissRequest = { clearConfirm = null }
        )
    }
}

private fun clearAudioCacheFiles(audioDir: File) {
    YosPlaybackService.clearCachedResources()
    audioDir.listFiles()?.forEach { file ->
        if (!isCacheMetadataFile(file)) {
            runCatching { file.deleteRecursively() }
        }
    }
}

@Composable
private fun StorageLegendChip(
    color: Color,
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = label,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CacheRowIcon(
    icon: ImageVector,
    tint: Color,
    isDark: Boolean
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .smoothFill(CacheRowIconShape, tint.copy(alpha = if (isDark) 0.22f else 0.12f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun CacheActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    trailing: String,
    isDark: Boolean,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    val rowPressTint = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .transitionSafePressHighlight(tint = rowPressTint, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CacheRowIcon(icon = icon, tint = iconTint, isDark = isDark)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (isDestructive) DangerAccentColor else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = trailing,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
