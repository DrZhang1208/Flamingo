package yos.music.player.ui.pages.library.albums

import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.data.download.DownloadRecord
import yos.music.player.data.download.DownloadStatus
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberBatchDownload
import yos.music.player.ui.pages.library.shuffleLibrarySongs

// Metadata refreshes replace the list, and a shuffle changes its order. A matching title or
// just the current track would also match unrelated queues, including the entire library.
@Composable
private fun isAlbumQueue(songs: List<YosMediaItem>): Boolean? {
    val queue = MediaController.playingMusicList.value ?: return false
    if (MediaController.wanderMode.value || songs.isEmpty() || queue.size != songs.size) return false
    if (songs === queue || songs === MediaController.sourceMusicList) return true
    return key(LibraryRef(songs), LibraryRef(queue)) {
        fun matches() = songs.groupingBy { it.uri }.eachCount() == queue.groupingBy { it.uri }.eachCount()
        // Keep play/pause continuous on an ordinary album. Very large, untagged collections
        // are checked off the UI thread with the actions disabled until the result arrives.
        if (songs.size <= 64) remember { matches() }
        else produceState<Boolean?>(null) { value = withContext(Dispatchers.Default) { matches() } }.value
    }
}

// The controls can leave the lazy list while an album is still being queued.
// Keep commands and the batch confirmation alive for the screen's lifetime.
internal class AlbumCommands(
    val songs: List<YosMediaItem>,
    val download: () -> Unit,
    private val scope: CoroutineScope
) {
    var starting by mutableStateOf(false)
        private set

    fun start(random: Boolean) {
        if (starting || songs.isEmpty()) return
        starting = true
        scope.launch {
            try {
                if (random) shuffleLibrarySongs(songs)
                else MediaController.prepare(songs.first(), songs, queueIndex = 0)
            } finally {
                starting = false
            }
        }
    }
}

@Composable
internal fun rememberAlbumCommands(songs: List<YosMediaItem>): AlbumCommands {
    val scope = rememberCoroutineScope()
    val download = rememberBatchDownload("下载整张专辑") {
        val records = OfflineDownloadManager.records.value
        songs.filter { it.serverId != null && it.uri != null && records[it.uri.toString()]?.isActive != true }
            .distinctBy { it.uri }
    }
    return remember(LibraryRef(songs), download, scope) { AlbumCommands(songs, download, scope) }
}

@Composable
internal fun AlbumActions(
    commands: AlbumCommands,
    collapse: () -> Float,
    foreground: Color,
    surface: Color,
    modifier: Modifier = Modifier
) {
    val songs = commands.songs
    val current = isAlbumQueue(songs)
    val starting = commands.starting
    val enabled = songs.isNotEmpty() && current != null && !starting
    val shuffled = current == true && MediaController.shuffleEnabled.value
    val buffering = current == true && MediaViewModelObject.isBuffering.value
    val playing = current == true && (MediaViewModelObject.isPlaying.value || buffering)
    val label = stringResource(if (playing) R.string.download_action_pause else R.string.normal_button_play)
    val secondary = foreground.copy(alpha = 0.085f).compositeOver(surface)
    Layout(modifier = modifier.fillMaxWidth().height(56.dp), content = {
        val shuffleColor by animateColorAsState(if (shuffled) foreground else secondary, label = "shuffle")
        val shuffleInk by animateColorAsState(if (shuffled) surface else foreground, label = "shuffleInk")
        AlbumButton(stringResource(R.string.normal_button_shuffle), shuffleColor, enabled, shuffled,
            onClick = { if (current == true) MediaController.toggleShuffle() else commands.start(true) }) {
            Icon(painterResource(R.drawable.button_icon_shuffle), null, Modifier.size(27.dp), tint = shuffleInk)
        }
        AlbumButton(label, foreground, enabled, onClick = {
            if (current == true) {
                val player = MediaController.commandPlayer()
                if (MediaViewModelObject.isPlaying.value || MediaViewModelObject.isBuffering.value) {
                    player?.fadePause()
                } else {
                    player?.fadePlay()
                }
            } else commands.start(false)
        }) {
            AlbumPlayLabel(playing, buffering || starting, label, surface)
        }
        key(LibraryRef(songs)) { AlbumDownloadButton(songs, foreground, secondary, commands.download) }
    }) { children, constraints ->
        // Only remeasure the controls on scroll. Their touch targets follow the visible shapes.
        val t = collapse().coerceIn(0f, 1f)
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val span = minOf(width, 316.dp.roundToPx())
        val gap = minOf(lerp(16.dp.roundToPx(), 8.dp.roundToPx(), t), span / 8)
        val diameter = minOf(lerp(52.dp.roundToPx(), 44.dp.roundToPx(), t), (span - gap * 2) / 3, height)
        val center = lerp(span - (diameter + gap) * 2, diameter, t)
        val circle = Constraints.fixed(diameter, diameter)
        val shuffle = children[0].measure(circle)
        val play = children[1].measure(Constraints.fixed(center, diameter))
        val download = children[2].measure(circle)
        layout(width, height) {
            val x = (width - center) / 2
            val y = (height - diameter) / 2
            shuffle.placeRelative(x - diameter - gap, y)
            play.placeRelative(x, y)
            download.placeRelative(x + center + gap, y)
        }
    }
}

@Composable
private fun AlbumButton(
    label: String, fill: Color, enabled: Boolean, active: Boolean? = null,
    onClick: () -> Unit, content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val zoom by animateFloatAsState(if (pressed) 0.91f else 1f,
        spring(dampingRatio = 0.68f, stiffness = 720f), label = "albumPress")
    Box(
        Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom }
            .clip(CircleShape).background(fill)
            .semantics {
                contentDescription = label
                if (active != null) selected = active
            }
            .clickable(source, indication = null, enabled = enabled, role = Role.Button) {
                Vibrator.click(context)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun AlbumPlayLabel(playing: Boolean, buffering: Boolean, label: String, ink: Color) {
    Layout(modifier = Modifier.fillMaxSize(), content = {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            if (buffering) CircularProgressIndicator(Modifier.size(19.dp), color = ink, strokeWidth = 2.dp)
            else Crossfade(playing, label = "albumPlay") { pause ->
                Icon(
                    painterResource(if (pause) R.drawable.ic_nowplaying_mp_pause else R.drawable.ic_nowplaying_mp_play),
                    null, Modifier.fillMaxSize(), tint = ink
                )
            }
        }
        Text(label, color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }) { children, constraints ->
        // Keep the label's intrinsic width while fading it, even at large system font scales.
        val icon = children[0].measure(Constraints())
        val text = children[1].measure(Constraints())
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val labelWidth = text.width + 4.dp.roundToPx()
        val extra = width - 44.dp.roundToPx()
        val alpha = ((extra - labelWidth) / 36.dp.toPx()).coerceIn(0f, 1f)
        layout(width, height) {
            val x = (width - icon.width - (labelWidth * alpha).toInt()) / 2
            icon.placeRelative(x, (height - icon.height) / 2)
            text.placeRelativeWithLayer(x + icon.width + 4.dp.roundToPx(), (height - text.height) / 2) {
                this.alpha = alpha
            }
        }
    }
}

private data class AlbumDownload(val status: DownloadStatus?, val progress: Float = 0f, val label: String)

private fun albumDownload(uris: Set<String>, records: Map<String, DownloadRecord>): AlbumDownload {
    var done = 0
    var active = 0
    var partial = 0f
    var failed = false
    var paused = false
    for (uri in uris) {
        val record = records[uri] ?: continue
        when {
            record.isCompleted -> done++
            record.isActive -> {
                active++
                partial += record.progressFraction
            }
            record.status == DownloadStatus.FAILED -> failed = true
            record.status == DownloadStatus.PAUSED -> paused = true
        }
    }
    val progress = (done + partial) / uris.size
    return when {
        done == uris.size -> AlbumDownload(DownloadStatus.COMPLETED, 1f, "整张专辑可离线播放")
        active > 0 && done + active == uris.size -> AlbumDownload(DownloadStatus.DOWNLOADING, progress,
            "正在下载，已完成 $done/${uris.size} 首")
        failed -> AlbumDownload(DownloadStatus.FAILED, progress, "下载失败，重试下载")
        paused -> AlbumDownload(DownloadStatus.PAUSED, progress, "下载已暂停，继续下载")
        else -> AlbumDownload(null, progress, "下载整张专辑")
    }
}

@Composable
private fun AlbumDownloadButton(
    songs: List<YosMediaItem>, ink: Color, fill: Color, download: () -> Unit
) {
    val context = LocalContext.current
    // A restored album has no confirmed state until the first snapshot. Never
    // animate from a download arrow or accept a tap while that check is pending.
    val state = produceState<AlbumDownload?>(null) {
        withContext(Dispatchers.Default) {
            val uris = songs.mapNotNullTo(HashSet()) { if (it.serverId != null) it.uri?.toString() else null }
            if (uris.isEmpty()) value = AlbumDownload(DownloadStatus.COMPLETED, 1f, "已储存在本机")
            else OfflineDownloadManager.records.collect { value = albumDownload(uris, it) }
        }
    }.value
    if (state == null) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(fill))
        return
    }
    AlbumButton(state.label, fill, enabled = state.status != DownloadStatus.COMPLETED, onClick = {
        if (state.status == DownloadStatus.DOWNLOADING) {
            Toast.makeText(context, state.label, Toast.LENGTH_SHORT).show()
        } else download()
    }) {
        Crossfade(state.status, label = "albumDownload") { status ->
            if (status == DownloadStatus.DOWNLOADING) {
                if (state.progress > 0f) {
                    CircularProgressIndicator(
                        progress = { state.progress }, modifier = Modifier.size(23.dp),
                        color = ink, trackColor = ink.copy(alpha = 0.2f), strokeWidth = 2.5.dp
                    )
                } else CircularProgressIndicator(Modifier.size(23.dp), color = ink, strokeWidth = 2.5.dp)
            } else {
                val icon = when (status) {
                    DownloadStatus.COMPLETED -> Icons.Rounded.Check
                    DownloadStatus.PAUSED -> Icons.Rounded.Pause
                    DownloadStatus.FAILED -> Icons.Rounded.Refresh
                    else -> Icons.Rounded.ArrowDownward
                }
                Icon(icon, null, Modifier.size(26.dp), tint = ink)
            }
        }
    }
}
