package yos.music.player.ui.pages.library.artists

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.promeg.pinyinhelper.Pinyin
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.BATCH_DOWNLOAD_CONFIRM_THRESHOLD
import yos.music.player.ui.widgets.basic.BatchDownloadConfirmDialog
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.UI
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.triggerBatchDownloadWithFeedback

private class ArtistAlbum(val name: String, val tracks: List<YosMediaItem>, val year: Int?)
private class ArtistDetail(val songs: List<YosMediaItem>, val albums: List<ArtistAlbum>)

// 年份沿用整张专辑的统计口径，封面和数量只取该艺人的歌曲。
// 一次归集相关专辑，避免每个专辑及其可见行都重新遍历曲库。
private fun artistAlbums(tracks: List<YosMediaItem>, library: List<YosMediaItem>): List<ArtistAlbum> {
    val byAlbum = tracks.asSequence().filter { it.album != null }.groupBy { it.album.orEmpty() }
    if (byAlbum.isEmpty()) return emptyList()
    val allTracks = library.asSequence()
        .filter { (it.album ?: defaultAlbum) in byAlbum }
        .groupBy { it.album ?: defaultAlbum }
    return byAlbum.map { (name, songs) ->
        ArtistAlbum(name, songs, MusicLibrary.inferAlbumYear(allTracks[name].orEmpty()))
    }.sortedByDescending { it.year ?: 0 }
}

@Composable
fun ArtistInfo(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    paneArtistName: String? = null,
    // 横屏资料库右栏内打开专辑：非空时点击专辑不走路由
    onOpenAlbum: ((String) -> Unit)? = null
) {
    val artistName = paneArtistName ?: rememberSaveable { LibraryObject.getTargetArtistName() }
    val library = MusicLibrary.songs
    val rawSongs = remember(artistName, library) { MusicLibrary.Artist[artistName] }
    val detail by produceState(ArtistDetail(rawSongs, emptyList()), rawSongs, library) {
        value = withContext(Dispatchers.Default) {
            val sorted = rawSongs.map { song ->
                val title = song.title ?: defaultTitle
                val key = buildString(title.length * 2) {
                    for (ch in title) append(Pinyin.toPinyin(ch))
                }
                song to key
            }.sortedBy { it.second }.map { it.first }
            ArtistDetail(sorted, artistAlbums(sorted, library))
        }
    }
    val songs = detail.songs
    val albums = detail.albums
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val showBatchConfirm = remember { mutableStateOf(false) }
    val hasRemoteSongs = remember(songs) { songs.any { it.serverId != null } }
    val allRemoteDownloaded = remember(songs, completedUris) {
        hasRemoteSongs && songs.all { it.serverId == null || it.uri?.toString() in completedUris }
    }

    if (showBatchConfirm.value) {
        val pendingBatch = songs.filter { it.serverId != null && it.uri?.toString() !in completedUris }
        BatchDownloadConfirmDialog(
            pendingCount = pendingBatch.size,
            title = "下载艺人歌曲",
            onConfirm = { triggerBatchDownloadWithFeedback(pendingBatch, context) },
            onDismiss = { showBatchConfirm.value = false }
        )
    }

    val (songCount, totalMinutes) = remember(songs) {
        val totalDuration = songs.sumOf { it.duration }
        val totalMinutes = totalDuration / 60000
        val songCount = songs.size
        songCount to totalMinutes
    }

    Title(
        title = artistName,
        onBack = onBack,
        showLargeTitle = false,
        rightBarIcon = if (hasRemoteSongs) {
            {
                TitleBarIcon(
                    icon = if (allRemoteDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                    onBack = {
                        val pendingBatch = songs.filter { it.serverId != null && it.uri?.toString() !in completedUris }
                        if (pendingBatch.size > BATCH_DOWNLOAD_CONFIRM_THRESHOLD) {
                            showBatchConfirm.value = true
                        } else {
                            val target = if (pendingBatch.isNotEmpty()) pendingBatch else songs.filter { it.serverId != null }
                            triggerBatchDownloadWithFeedback(target, context)
                        }
                    }
                )
            }
        } else null
    ) {
        item("ArtistHeader") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 9.5.dp)
                    .padding(horizontal = 18.dp)
                    .statusBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        // 横屏右栏更窄，头像明显缩小
                        .size(if (isLandscape()) 118.dp else 170.dp)
                        .drawBehind {
                            val blur = 24.dp.toPx()
                            val paint = Paint().apply {
                                color = Color.Black.copy(alpha = 0.25f)
                                asFrameworkPaint().maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
                            }
                            val inset = blur / 2f
                            drawContext.canvas.drawCircle(center, size.minDimension / 2f - inset, paint)
                        }
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(songs.maxByOrNull { MusicLibrary.getPlayCount(it.uri) }?.thumb)
                            .crossfade(true).build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = artistName,
                    fontSize = 17.5.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 23.5.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth()
                    .padding(bottom = 15.dp)
                    // 横屏挖孔让位：播放/随机按钮行右缘缩进
                    .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current)
                ) {
                    NormalButton(painterResource(id = R.drawable.button_icon_play), stringResource(id = R.string.normal_button_play), Modifier.weight(1f)) {
                        val items = songs
                        if (items.isNotEmpty()) scope.launch(Dispatchers.IO) { MediaController.prepare(items.first(), items) }
                    }
                    Spacer(Modifier.width(15.dp))
                    NormalButton(painterResource(id = R.drawable.button_icon_shuffle), stringResource(id = R.string.normal_button_shuffle), Modifier.weight(1f)) {
                        val items = songs
                        if (items.isNotEmpty()) scope.launch(Dispatchers.IO) { MediaController.prepare(items.random(), items, shuffleModeEnabled = true) }
                    }
                }
            }
        }

        item { ArtistDivider() }

        itemsIndexed(songs, key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "artist_song"}" }) { index, music ->
            key(music) {
                ArtistSongsItem(
                    music = music,
                    artistName = artistName,
                    isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                ) {
                    scope.launch(Dispatchers.IO) { MediaController.prepare(music, songs) }
                }
            }
            key(index) {
                if (index < songs.size - 1) {
                    Spacer(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp).alpha(0.25f).height(0.5.dp).background(Color.Black withNight Color.White))
                }
            }
        }

        item { ArtistDivider() }

        item("ArtistInfo_others") {
            Text("$songCount 首歌曲，约 $totalMinutes 分钟", fontSize = 15.sp, modifier = Modifier.alpha(0.4f).padding(horizontal = 18.dp).padding(top = 18.dp))
        }

        // 参与专辑
        if (albums.isNotEmpty()) {
            item("ArtistAlbums_header") {
                Spacer(Modifier.height(24.dp))
                ArtistDivider()
                Text("专辑", fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 8.dp))
            }
            itemsIndexed(albums, key = { _, row -> row.name }) { _, row ->
                val album = row.name
                val albumCover = row.tracks.firstOrNull()?.thumb
                val year = row.year
                Row(
                    Modifier.fillMaxWidth().clickable {
                        if (onOpenAlbum != null) {
                            onOpenAlbum(album)
                        } else {
                            yos.music.player.data.objects.LibraryObject.setTargetAlbumName(album)
                            navController.toUI(UI.AlbumInfo)
                        }
                    }.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current).data(albumCover).size(96).build(),
                        contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(5.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(album, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val info = buildString {
                            append("${row.tracks.size} 首")
                            if (year != null) append(" · $year")
                        }
                        Text(info, fontSize = 12.sp, modifier = Modifier.alpha(0.4f).padding(top = 2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun NormalButton(icon: Painter, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier.background((Color.LightGray withNight Color.DarkGray).copy(alpha = 0.25f), shape).clip(shape).clickable(onClick = onClick).height(44.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, fontSize = 17.sp)
    }
}

@Composable
private fun ArtistDivider() = Spacer(Modifier.fillMaxWidth().padding(horizontal = 18.dp).alpha(0.2f).height(0.5.dp).background(Color.Black withNight Color.White))

@Composable
private fun ArtistSongsItem(
    music: YosMediaItem,
    artistName: String,
    isDownloaded: Boolean = false,
    onClick: () -> Unit
) {
    val isPlaying = MediaController.musicPlaying.value?.uri == music.uri
    val highlightColor = MaterialTheme.colorScheme.primary
    val normalColor = Color.Black withNight Color.White

    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(music.thumb).size(80).build(),
            contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(4.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                music.title ?: defaultTitle, fontSize = 16.sp, maxLines = 1,
                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                modifier = if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE) else Modifier,
                lineHeight = 20.sp, color = if (isPlaying) highlightColor else normalColor
            )
            val subtitle = buildString {
                val hasArtist = music.artistsName?.let { it != artistName } == true
                if (hasArtist) append(music.artistsName!!)
                music.album?.let { if (hasArtist) append(" · $it") else append(it) }
            }
            if (subtitle.isNotEmpty() || isDownloaded) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isDownloaded) {
                        OfflineDownloadedBadge()
                        Spacer(Modifier.width(4.dp))
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            subtitle, fontSize = 11.sp, maxLines = 1,
                            overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                            modifier = Modifier.alpha(0.4f).then(
                                if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                                else Modifier
                            ),
                            lineHeight = 16.sp, color = if (isPlaying) highlightColor.copy(alpha = 0.7f) else normalColor.copy(alpha = 0.7f)
                        )
                    } else {
                        Text(
                            "已下载", fontSize = 11.sp,
                            color = Color(0xFF10B981).copy(alpha = 0.85f),
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
        SongMenuIcon(music, showArtistMenuItem = false, showAlbumMenuItem = false)
    }
}
