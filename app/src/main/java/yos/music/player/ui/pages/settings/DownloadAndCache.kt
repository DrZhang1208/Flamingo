package yos.music.player.ui.pages.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.YosPlaybackService
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title
import java.io.File
import java.util.Locale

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
    val limitUsageFraction: Float?
)

@Immutable
private data class CacheSnapshot(
    val audioBytes: Long = 0L,
    val coverBytes: Long = 0L,
    val tagCount: Int = 0
)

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
    limitMb: Int
): StorageBreakdown {
    val safeAudio = audioBytes.coerceAtLeast(0L)
    val safeCover = coverBytes.coerceAtLeast(0L)
    val total = safeAudio + safeCover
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
        limitUsageFraction = limitUsage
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
    AUDIO, TAGS_AND_COVERS, LYRICS, ALL
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DownloadAndCache(
    navController: NavController,
    onBack: (() -> Unit)? = null
) = SettingBackground {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isFlamingoInDarkMode()

    var refreshKey by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf(CacheSnapshot()) }
    var selectedLimitMb by remember { mutableIntStateOf(SettingsLibrary.RemoteCacheSizeMB) }
    var clearConfirm by remember { mutableStateOf<CacheClearTarget?>(null) }

    LaunchedEffect(refreshKey) {
        snapshot = withContext(Dispatchers.IO) {
            val activeAudio = YosPlaybackService.getCachedResourceBytes()
            val audioBytes = if (activeAudio > 0L) {
                activeAudio
            } else {
                computeDirectorySizeBytes(File(context.cacheDir, "audio_cache"), excludeMetadata = true)
            }
            val coverBytes = computeDirectorySizeBytes(RemoteTagDatabase.coverDir())
            val tagCount = runCatching { RemoteTagDatabase.count() }.getOrDefault(0)

            CacheSnapshot(
                audioBytes = audioBytes,
                coverBytes = coverBytes,
                tagCount = tagCount
            )
        }
    }

    val breakdown = remember(snapshot.audioBytes, snapshot.coverBytes, selectedLimitMb) {
        computeStorageBreakdown(snapshot.audioBytes, snapshot.coverBytes, selectedLimitMb)
    }

    val audioColor = MaterialTheme.colorScheme.primary
    val coverColor = Color(0xFF5E5CE6)
    val lyricColor = Color(0xFF30B94C)
    val cardSurface = MaterialTheme.colorScheme.surfaceContainer
    val borderColor = (Color.Black withNight Color.White).copy(alpha = if (isDark) 0.08f else 0.06f)

    Title(
        title = stringResource(id = R.string.mine_download_cache),
        onBack = { navController.backOr(onBack) },
        content = {
            item("storage_hero") {
                Spacer(Modifier.height(6.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .clip(YosRoundedCornerShape(20.dp))
                        .background(cardSurface)
                        .border(0.75.dp, borderColor, YosRoundedCornerShape(20.dp))
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(YosRoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF10B981), Color(0xFF0EA5E9))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Storage,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "已占用缓存空间",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f)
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
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(audioColor.copy(alpha = if (isDark) 0.18f else 0.10f))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "上限 $limitLabel",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = audioColor
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Segmented proportional bar
                    val animAudio by animateFloatAsState(
                        targetValue = if (breakdown.totalBytes > 0L) breakdown.audioFraction else 0f,
                        animationSpec = spring(stiffness = 280f),
                        label = "AudioBarFrac"
                    )
                    val animCover by animateFloatAsState(
                        targetValue = if (breakdown.totalBytes > 0L) breakdown.coverFraction else 0f,
                        animationSpec = spring(stiffness = 280f),
                        label = "CoverBarFrac"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(CircleShape)
                            .background((Color.Black withNight Color.White).copy(alpha = 0.08f))
                    ) {
                        if (animAudio > 0.005f) {
                            Box(
                                Modifier
                                    .weight(animAudio.coerceAtLeast(0.02f))
                                    .fillMaxHeight()
                                    .background(audioColor)
                            )
                        }
                        if (animCover > 0.005f) {
                            if (animAudio > 0.005f) Spacer(Modifier.width(2.dp))
                            Box(
                                Modifier
                                    .weight(animCover.coerceAtLeast(0.02f))
                                    .fillMaxHeight()
                                    .background(coverColor)
                            )
                        }
                        val remaining = (1f - animAudio - animCover).coerceAtLeast(0f)
                        if (remaining > 0.005f) {
                            Spacer(Modifier.weight(remaining))
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        StorageLegendChip(
                            color = audioColor,
                            label = "音频缓存",
                            value = formatStorageSize(breakdown.audioBytes),
                            modifier = Modifier.weight(1f)
                        )
                        StorageLegendChip(
                            color = coverColor,
                            label = "封面与标签",
                            value = "${formatStorageSize(breakdown.coverBytes)} · ${snapshot.tagCount} 条",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item("cache_limit_section") {
                GroupSpacer()
                ListHeader("音频缓存上限")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .clip(YosRoundedCornerShape(18.dp))
                        .background(cardSurface)
                        .padding(14.dp)
                ) {
                    Text(
                        text = "播放远程 SMB / WebDAV 歌曲时将自动边听边缓存，超出上限会自动清理最早未播曲目。",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f)
                    )
                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CACHE_LIMIT_OPTIONS.forEach { option ->
                            val selected = selectedLimitMb == option.sizeMb
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) audioColor
                                        else (Color.Black withNight Color.White).copy(alpha = if (isDark) 0.10f else 0.06f)
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        Vibrator.click(context)
                                        selectedLimitMb = option.sizeMb
                                        SettingsLibrary.RemoteCacheSizeMB = option.sizeMb
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = option.label,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            item("cleanup_actions") {
                GroupSpacer()
                ListHeader("缓存清理")
                RoundColumn {
                    CacheActionRow(
                        icon = Icons.Rounded.MusicNote,
                        iconTint = audioColor,
                        title = "清除音频缓存",
                        subtitle = "删除远程歌曲本地缓存文件",
                        trailing = formatStorageSize(breakdown.audioBytes),
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.AUDIO }
                    )
                    Divider()
                    CacheActionRow(
                        icon = Icons.Rounded.Image,
                        iconTint = coverColor,
                        title = "清除标签与封面缓存",
                        subtitle = "清空远程歌曲解析缓存的标签与专辑封面",
                        trailing = "${snapshot.tagCount} 条",
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.TAGS_AND_COVERS }
                    )
                    Divider()
                    CacheActionRow(
                        icon = Icons.Rounded.Subtitles,
                        iconTint = lyricColor,
                        title = "清除歌词缓存",
                        subtitle = "重置已加载的歌词解析缓存",
                        trailing = "内存",
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.LYRICS }
                    )
                    Divider()
                    CacheActionRow(
                        icon = Icons.Rounded.CleaningServices,
                        iconTint = Color(0xFFE53935),
                        title = "一键清理全部缓存",
                        subtitle = "同时释放音频、标签封面与歌词缓存",
                        trailing = formatStorageSize(breakdown.totalBytes),
                        isDestructive = true,
                        isDark = isDark,
                        onClick = { clearConfirm = CacheClearTarget.ALL }
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    )

    clearConfirm?.let { target ->
        val (dialogTitle, dialogSubtitle) = when (target) {
            CacheClearTarget.AUDIO -> "清除音频缓存" to "确定要清除所有已缓存的远程歌曲文件吗？下次播放时将重新从服务器缓冲。"
            CacheClearTarget.TAGS_AND_COVERS -> "清除标签与封面缓存" to "确定要清除远程音乐标签与封面缓存吗？媒体库会在后续浏览时重新解析。"
            CacheClearTarget.LYRICS -> "清除歌词缓存" to "确定要清除当前内存中的歌词缓存吗？"
            CacheClearTarget.ALL -> "清理全部缓存" to "确定要同时清理音频、远程标签封面与歌词缓存吗？本地歌曲文件不会受影响。"
        }
        OptionDialog(
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = Color(0xFFE53935),
                    modifier = Modifier.size(30.dp)
                )
            },
            title = dialogTitle,
            subTitle = dialogSubtitle,
            content = null,
            positiveContent = "清理",
            onPositive = {
                clearConfirm = null
                scope.launch(Dispatchers.IO) {
                    val audioDir = File(context.cacheDir, "audio_cache")
                    when (target) {
                        CacheClearTarget.AUDIO -> clearAudioCacheFiles(audioDir)
                        CacheClearTarget.TAGS_AND_COVERS -> RemoteTagDatabase.clearAll()
                        CacheClearTarget.LYRICS -> LyricsController.clearCache()
                        CacheClearTarget.ALL -> {
                            clearAudioCacheFiles(audioDir)
                            RemoteTagDatabase.clearAll()
                            LyricsController.clearCache()
                        }
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "清理完成", Toast.LENGTH_SHORT).show()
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
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(7.dp))
        Column {
            Text(
                text = label,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f),
                maxLines = 1
            )
            Text(
                text = value,
                fontSize = 13.sp,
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
            .clip(YosRoundedCornerShape(9.dp))
            .background(tint.copy(alpha = if (isDark) 0.22f else 0.12f)),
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CacheRowIcon(icon = icon, tint = iconTint, isDark = isDark)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isDestructive) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = trailing,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.52f)
        )
    }
}
