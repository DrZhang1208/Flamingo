package yos.music.player.ui.widgets.basic

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.filled.ArrowDownCircle
import io.github.alexzhirkevich.cupertino.icons.filled.Star
import yos.music.player.data.download.DownloadRecord
import yos.music.player.data.download.DownloadStatus
import yos.music.player.data.download.EnqueueOutcome
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.YosMediaItem

private val DownloadDialogColor = Color(0xFF10B981)
internal const val BATCH_DOWNLOAD_CONFIRM_THRESHOLD = 10

internal fun buildSongDownloadMenuItem(
    music: YosMediaItem,
    record: DownloadRecord?,
    context: Context
): FloatingMenuItem? {
    if (music.serverId == null) return null
    val uri = music.uri?.toString() ?: return null
    return when (record?.status) {
        null -> FloatingMenuItem(
            label = "下载离线",
            icon = Icons.Rounded.Download,
            onClick = {
                OfflineDownloadManager.enqueue(music) { outcome ->
                    when (outcome) {
                        EnqueueOutcome.ENQUEUED ->
                            Toast.makeText(context, "已加入下载队列", Toast.LENGTH_SHORT).show()
                        EnqueueOutcome.PAUSED_FOR_WIFI ->
                            Toast.makeText(context, "当前非 Wi-Fi，已加入队列等待下载", Toast.LENGTH_SHORT).show()
                        EnqueueOutcome.ALREADY_DOWNLOADED ->
                            Toast.makeText(context, "歌曲可离线播放", Toast.LENGTH_SHORT).show()
                        EnqueueOutcome.ALREADY_QUEUED ->
                            Toast.makeText(context, "歌曲已在下载队列中", Toast.LENGTH_SHORT).show()
                        EnqueueOutcome.SKIPPED_LOCAL -> Unit
                    }
                }
            }
        )
        DownloadStatus.QUEUED -> FloatingMenuItem(
            label = "等待下载 · 取消",
            icon = Icons.Rounded.Downloading,
            onClick = {
                OfflineDownloadManager.cancel(uri)
                Toast.makeText(context, "已取消下载", Toast.LENGTH_SHORT).show()
            }
        )
        DownloadStatus.DOWNLOADING -> {
            val pct = (record.progressFraction * 100f).toInt().coerceIn(0, 100)
            FloatingMenuItem(
                label = "下载中 $pct%",
                icon = Icons.Rounded.Downloading,
                subItems = listOf(
                    FloatingMenuItem(
                        label = "暂停下载",
                        icon = Icons.Rounded.Pause,
                        onClick = { OfflineDownloadManager.pause(uri) }
                    ),
                    FloatingMenuItem(
                        label = "取消下载",
                        icon = Icons.Rounded.Close,
                        isDestructive = true,
                        onClick = {
                            OfflineDownloadManager.cancel(uri)
                            Toast.makeText(context, "已取消下载", Toast.LENGTH_SHORT).show()
                        }
                    )
                )
            )
        }
        DownloadStatus.PAUSED -> FloatingMenuItem(
            label = "继续下载",
            icon = Icons.Rounded.PlayArrow,
            subItems = listOf(
                FloatingMenuItem(
                    label = "继续下载",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = { OfflineDownloadManager.resume(uri) }
                ),
                FloatingMenuItem(
                    label = "取消下载",
                    icon = Icons.Rounded.Close,
                    isDestructive = true,
                    onClick = {
                        OfflineDownloadManager.cancel(uri)
                        Toast.makeText(context, "已取消下载", Toast.LENGTH_SHORT).show()
                    }
                )
            )
        )
        DownloadStatus.FAILED -> FloatingMenuItem(
            label = "重试下载",
            icon = Icons.Rounded.Refresh,
            onClick = {
                OfflineDownloadManager.retry(uri)
                Toast.makeText(context, "已重新加入下载队列", Toast.LENGTH_SHORT).show()
            }
        )
        DownloadStatus.COMPLETED -> FloatingMenuItem(
            label = "删除离线下载",
            icon = Icons.Rounded.DeleteOutline,
            isDestructive = true,
            onClick = {
                OfflineDownloadManager.removeDownload(uri)
                Toast.makeText(context, "已删除离线文件", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

internal suspend fun triggerBatchDownloadWithFeedback(
    songs: List<YosMediaItem>,
    context: Context
) {
    val result = OfflineDownloadManager.enqueueBatch(songs)
    val message = when {
        result.enqueuedCount > 0 && result.pausedForWifiOnly ->
            "已加入 ${result.enqueuedCount} 首，等待 Wi-Fi 后自动下载"
        result.enqueuedCount > 0 ->
            "已将 ${result.enqueuedCount} 首歌曲加入下载队列"
        result.alreadyQueuedCount > 0 ->
            "相关歌曲已在下载队列中"
        result.alreadyDownloadedCount > 0 ->
            "所有远程歌曲均可离线播放"
        else ->
            "没有可下载的远程歌曲"
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchDownloadConfirmDialog(
    pendingCount: Int,
    title: String = "批量下载离线音乐",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    OptionDialog(
        icon = {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = null,
                tint = DownloadDialogColor,
                modifier = Modifier.size(30.dp)
            )
        },
        title = title,
        subTitle = "确定要将 $pendingCount 首未下载的远程歌曲加入离线下载队列吗？",
        content = null,
        positiveContent = "开始下载",
        onPositive = {
            onConfirm()
            onDismiss()
        },
        negativeContent = "取消",
        onNegative = onDismiss,
        onDismissRequest = onDismiss
    )
}

@Composable
fun OfflineDownloadedBadge(modifier: Modifier = Modifier) {
    Icon(
        imageVector = CupertinoIcons.Filled.ArrowDownCircle,
        contentDescription = "可离线播放",
        tint = LocalContentColor.current.copy(alpha = 0.44f),
        modifier = modifier.size(15.dp)
    )
}

@Composable
fun FavoriteTrackStar(
    isFavorite: Boolean,
    tint: Color = LocalContentColor.current.copy(alpha = 0.68f),
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.width(14.dp), contentAlignment = Alignment.Center) {
        if (isFavorite) {
            Icon(
                imageVector = CupertinoIcons.Filled.Star,
                contentDescription = "已收藏",
                tint = tint,
                modifier = Modifier.size(9.dp)
            )
        }
    }
}

private val AudioBarDurationsMs = intArrayOf(460, 380, 520, 420, 490)
private val AudioBarMinFractions = floatArrayOf(0.24f, 0.34f, 0.22f, 0.30f, 0.24f)
private val AudioBarMaxFractions = floatArrayOf(0.86f, 1.00f, 0.72f, 0.94f, 0.68f)

@Composable
fun NowPlayingAudioBars(
    isActivelyPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val barModifier = modifier.size(width = 16.dp, height = 14.dp)
    if (!isActivelyPlaying) {
        Canvas(barModifier) {
            val count = AudioBarDurationsMs.size
            val barW = 2.dp.toPx()
            val gap = (size.width - barW * count) / (count - 1).coerceAtLeast(1)
            val corner = CornerRadius(barW / 2f, barW / 2f)
            val h = size.height * 0.24f
            val y = (size.height - h) / 2f
            for (i in 0 until count) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(i * (barW + gap), y),
                    size = Size(barW, h),
                    cornerRadius = corner
                )
            }
        }
        return
    }
    val transition = rememberInfiniteTransition(label = "NowPlayingBars")
    val bar0 by transition.animateFloat(
        initialValue = AudioBarMinFractions[0],
        targetValue = AudioBarMaxFractions[0],
        animationSpec = infiniteRepeatable(tween(AudioBarDurationsMs[0], easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar0"
    )
    val bar1 by transition.animateFloat(
        initialValue = AudioBarMaxFractions[1],
        targetValue = AudioBarMinFractions[1],
        animationSpec = infiniteRepeatable(tween(AudioBarDurationsMs[1], easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar1"
    )
    val bar2 by transition.animateFloat(
        initialValue = AudioBarMinFractions[2],
        targetValue = AudioBarMaxFractions[2],
        animationSpec = infiniteRepeatable(tween(AudioBarDurationsMs[2], easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar2"
    )
    val bar3 by transition.animateFloat(
        initialValue = AudioBarMaxFractions[3],
        targetValue = AudioBarMinFractions[3],
        animationSpec = infiniteRepeatable(tween(AudioBarDurationsMs[3], easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar3"
    )
    val bar4 by transition.animateFloat(
        initialValue = AudioBarMinFractions[4],
        targetValue = AudioBarMaxFractions[4],
        animationSpec = infiniteRepeatable(tween(AudioBarDurationsMs[4], easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar4"
    )
    Canvas(barModifier) {
        val barW = 2.dp.toPx()
        val gap = (size.width - barW * 5) / 4f
        val corner = CornerRadius(barW / 2f, barW / 2f)
        val heights = floatArrayOf(bar0, bar1, bar2, bar3, bar4)
        for (i in 0 until 5) {
            val h = size.height * heights[i]
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barW + gap), (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = corner
            )
        }
    }
}
