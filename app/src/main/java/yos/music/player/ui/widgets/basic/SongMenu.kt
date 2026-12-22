package yos.music.player.ui.widgets.basic

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.PlayListLibrary
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.UI
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI

/** 歌曲菜单的二级对话框页面（浮动菜单关闭后呈现的完整表单/信息对话框） */
private enum class SongDialogPage { PlaylistPicker, CreatePlaylist, Detail }

private val SongMenuHeaderCoverShape = YosRoundedCornerShape(6.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongMenuIcon(
    music: YosMediaItem,
    navController: NavController? = null,
    showArtistMenuItem: Boolean = true,
    showAlbumMenuItem: Boolean = true,
    showRemoveFromPlaylist: Boolean = false,
    forceDarkMenu: Boolean? = null
) {
    var showMenu by remember { mutableStateOf(false) }
    var activeDialogPage by remember { mutableStateOf<SongDialogPage?>(null) }
    var dialogOpenCount by remember { mutableIntStateOf(0) }
    var anchorBounds by remember { mutableStateOf(Rect.Zero) }
    val menuController = rememberFloatingPopupMenuController()
    // 跨页保留：新建歌单的输入内容在页间切换时不丢（工厂需要 MutableState 引用）
    val newPlaylistName = remember { mutableStateOf("") }

    val context = LocalContext.current
    // 横屏挖孔让位：列表行（含横向滚动条目）全宽，仅菜单按钮缩进，
    // 停驻时按钮不落在摄像头开孔下方
    val landscapeEnd = yos.music.player.ui.theme.LocalLandscapeEndInset.current

    Icon(
        painterResource(R.drawable.ic_nowplaying_more), "菜单",
        Modifier
            .padding(end = landscapeEnd)
            .size(20.dp)
            .alpha(0.3f)
            .floatingPopupMenuTrigger(
                controller = menuController,
                isOpen = { showMenu },
                onAnchorBounds = { anchorBounds = it },
                onOpen = { showMenu = true },
                holdDelayMs = PopupTriggerScrollDelayMs
            )
    )

    if (showMenu) {
        val artists = remember(music.artists) { music.artistsList ?: emptyList() }
        val hasMultipleArtists = artists.size > 1
        val songUriKey = music.uri?.toString()
        val downloadRecordFlow = remember(music.serverId, songUriKey) {
            if (music.serverId == null || songUriKey == null) {
                flowOf(null)
            } else {
                OfflineDownloadManager.records
                    .map { it[songUriKey] }
                    .distinctUntilChanged()
            }
        }
        val initialDownloadRecord = remember(music.serverId, songUriKey) {
            if (music.serverId == null || songUriKey == null) null
            else OfflineDownloadManager.getRecord(songUriKey)
        }
        val downloadRecord by downloadRecordFlow.collectAsState(initial = initialDownloadRecord)
        val isFav = FavPlayListLibrary.isFavorite(music)
        val targetPlaylist = remember(showRemoveFromPlaylist) {
            if (showRemoveFromPlaylist) {
                val (playlistTitle, _) = yos.music.player.data.objects.LibraryObject.getTargetListWithTitle()
                PlayListLibrary.playList.find { it.name == playlistTitle }
            } else {
                null
            }
        }

        val menuItems = remember(
            music,
            isFav,
            downloadRecord,
            targetPlaylist,
            showArtistMenuItem,
            showAlbumMenuItem,
            artists,
            hasMultipleArtists,
            navController
        ) {
            buildList {
                add(
                    FloatingMenuItem(
                        label = "添加到歌单",
                        icon = Icons.Filled.Add,
                        onClick = {
                            activeDialogPage = SongDialogPage.PlaylistPicker
                            dialogOpenCount++
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = "下一首播放",
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        onClick = {
                            val currentMusic = MediaController.musicPlaying.value ?: return@FloatingMenuItem
                            val list = MediaController.playingMusicList.value?.toMutableList() ?: return@FloatingMenuItem
                            val currentIdx = list.indexOfFirst { it.uri == currentMusic.uri }
                            if (currentIdx < 0) return@FloatingMenuItem
                            list.add(currentIdx + 1, music)
                            MediaController.playingMusicList.value = list
                            MediaController.mediaControl?.addMediaItem(currentIdx + 1, music.toMediaItem())
                            Toast.makeText(context, "已添加到下一首播放", Toast.LENGTH_SHORT).show()
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = if (isFav) "从喜爱移除" else "添加到喜爱",
                        icon = if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        onClick = {
                            if (FavPlayListLibrary.isFavorite(music)) FavPlayListLibrary.removeMusic(music)
                            else FavPlayListLibrary.addMusic(music)
                        }
                    )
                )
                buildSongDownloadMenuItem(
                    music = music,
                    record = downloadRecord,
                    context = context
                )?.let { add(it) }

                val artistMenuItemLabel = "歌手 · ${music.artistsName ?: defaultArtistsName}"
                if (showArtistMenuItem && hasMultipleArtists && navController != null) {
                    add(
                        FloatingMenuItem(
                            label = artistMenuItemLabel,
                            icon = Icons.Filled.Person,
                            dividerBefore = true,
                            subItems = artists.map { artist ->
                                FloatingMenuItem(
                                    label = artist,
                                    icon = Icons.Filled.Person,
                                    onClick = {
                                        yos.music.player.data.objects.LibraryObject.setTargetArtistName(artist)
                                        navController.toUI(UI.ArtistInfo)
                                    }
                                )
                            }
                        )
                    )
                } else if (showArtistMenuItem && navController != null) {
                    add(
                        FloatingMenuItem(
                            label = artistMenuItemLabel,
                            icon = Icons.Filled.Person,
                            dividerBefore = true,
                            onClick = {
                                artists.firstOrNull()?.let { artist ->
                                    yos.music.player.data.objects.LibraryObject.setTargetArtistName(artist)
                                    navController.toUI(UI.ArtistInfo)
                                }
                            }
                        )
                    )
                }

                if (showAlbumMenuItem && music.album != null && navController != null) {
                    add(
                        FloatingMenuItem(
                            label = "专辑 · ${music.album}",
                            icon = Icons.Filled.Album,
                            dividerBefore = !(showArtistMenuItem && navController != null),
                            onClick = {
                                music.album?.let { album ->
                                    yos.music.player.data.objects.LibraryObject.setTargetAlbumName(album)
                                    navController.toUI(UI.AlbumInfo)
                                }
                            }
                        )
                    )
                }

                add(
                    FloatingMenuItem(
                        label = "详细信息",
                        icon = Icons.Outlined.Info,
                        dividerBefore = true,
                        onClick = {
                            activeDialogPage = SongDialogPage.Detail
                            dialogOpenCount++
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = "编辑信息",
                        icon = Icons.Outlined.Edit,
                        onClick = { SongMetadataEditorHost.open(music, navController) }
                    )
                )

                if (targetPlaylist != null) {
                    add(
                        FloatingMenuItem(
                            label = "从歌单删除",
                            icon = Icons.Outlined.Delete,
                            isDestructive = true,
                            dividerBefore = true,
                            onClick = {
                                PlayListLibrary.run { targetPlaylist.removeMusic(music) }
                                val (title, list) = yos.music.player.data.objects.LibraryObject.getTargetListWithTitle()
                                yos.music.player.data.objects.LibraryObject.setTargetListWithTitle(
                                    title, list.filter { it.uri != music.uri },
                                    yos.music.player.data.objects.LibraryObject.getTargetListKind()
                                )
                                Toast.makeText(context, "已从「${targetPlaylist.name}」删除", Toast.LENGTH_SHORT).show()
                            }
                        )
                    )
                }
            }
        }

        val headerCoverRequest = remember(context, music.thumb) {
            val cacheKey = "${music.thumb}_${ImageQuality.LOW.name}"
            ImageRequest.Builder(context)
                .data(data = music.thumb)
                .error(R.drawable.placeholder_music_default_artwork)
                .placeholder(R.drawable.placeholder_music_default_artwork)
                .fallback(R.drawable.placeholder_music_default_artwork)
                .placeholderMemoryCacheKey(cacheKey)
                .memoryCacheKey(cacheKey)
                .allowHardware(true)
                .crossfade(false)
                .size(128)
                .precision(Precision.INEXACT)
                .build()
        }

        FloatingPopupMenu(
            anchorBounds = anchorBounds,
            items = menuItems,
            onDismissRequest = { showMenu = false },
            forceDark = forceDarkMenu,
            controller = menuController,
            header = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = headerCoverRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(SongMenuHeaderCoverShape)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = music.title ?: defaultTitle,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${music.artistsName ?: defaultArtistsName}${music.album?.let { " · $it" } ?: ""}",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alpha(0.58f)
                        )
                    }
                }
            }
        )
    }

    val dialogPage = activeDialogPage
    if (dialogPage != null) {
        key(dialogOpenCount) {
            val pages = listOf(
                playlistPickerDialogPage(
                    key = SongDialogPage.PlaylistPicker,
                    music = music,
                    context = context,
                    newPlaylistName = newPlaylistName,
                    onCreateClick = { activeDialogPage = SongDialogPage.CreatePlaylist }
                ),
                createPlaylistDialogPage(
                    key = SongDialogPage.CreatePlaylist,
                    music = music,
                    context = context,
                    newPlaylistName = newPlaylistName
                ) { activeDialogPage = SongDialogPage.PlaylistPicker },
                songDetailDialogPage(SongDialogPage.Detail, music)
            )
            OptionDialog(
                pages = pages,
                currentPage = dialogPage,
                onDismissRequest = { activeDialogPage = null }
            )
        }
    }
}


/** 歌单选择页：菜单内页复用（SongMenu / NowPlaying 更多菜单） */
internal fun playlistPickerDialogPage(
    key: Any,
    music: YosMediaItem,
    context: android.content.Context,
    newPlaylistName: androidx.compose.runtime.MutableState<String>,
    onCreateClick: () -> Unit
): OptionDialogPage = OptionDialogPage(
    key = key,
    title = "添加到歌单",
    icon = { Spacer(Modifier.size(0.dp)) },
    content = { dismiss ->
        val playlists = PlayListLibrary.playList
        // 预计算封面 URI，避免在 remember 中访问 MusicLibrary.songs 阻塞 UI
        var coverUris by remember { mutableStateOf(emptyMap<String, Uri?>()) }
        LaunchedEffect(playlists) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val allSongs = yos.music.player.data.libraries.MusicLibrary.songs
                playlists.associate { pl ->
                    pl.name to pl.songDataList
                        .mapNotNull { uri -> allSongs.find { it.uri == uri } }
                        .maxByOrNull { MusicLibrary.getPlayCount(it.uri) }
                        ?.thumb
                }
            }.let { coverUris = it }
        }
        Column(
            Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                .clip(YosRoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.onSecondary)
        ) {
            Row(
                Modifier.fillMaxWidth().clickable { onCreateClick() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Add, null, Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text("新建歌单", fontSize = 15.sp)
            }
            if (playlists.isEmpty()) {
                Spacer(Modifier.fillMaxWidth().alpha(0.08f).height(0.5.dp).background(Color.Black withNight Color.White))
                Text(
                    "暂无歌单，先创建一个吧", fontSize = 14.sp,
                    modifier = Modifier.alpha(0.5f).padding(16.dp)
                )
            } else {
                playlists.forEachIndexed { index, pl ->
                    if (index > 0) Spacer(Modifier.fillMaxWidth().alpha(0.08f).height(0.5.dp).background(Color.Black withNight Color.White))
                    val coverUri = coverUris[pl.name]
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            PlayListLibrary.run { pl.addMusic(music) }
                            Toast.makeText(context, "已添加到${pl.name}", Toast.LENGTH_SHORT).show()
                            dismiss()
                        }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (coverUri != null) {
                            AsyncImage(
                                model = ImageRequest.Builder(LocalContext.current).data(coverUri).size(64).build(),
                                contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(4.dp))
                            )
                        } else {
                            Image(
                                painter = painterResource(R.drawable.placeholder_playlist_default),
                                contentDescription = null,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(pl.name, fontSize = 15.sp)
                    }
                }
            }
        }
    },
    positiveContent = "关闭",
    onPositive = {}
)

/** 新建歌单页：创建成功后由 dismissOnPositive 直接收卡；onCancel 由宿主决定（一般回歌单选择页） */
internal fun createPlaylistDialogPage(
    key: Any,
    music: YosMediaItem,
    context: android.content.Context,
    newPlaylistName: androidx.compose.runtime.MutableState<String>,
    onCancel: () -> Unit
): OptionDialogPage = OptionDialogPage(
    key = key,
    title = "新建歌单",
    icon = { Spacer(Modifier.size(0.dp)) },
    content = {
        YosDialogTextField(
            value = newPlaylistName.value,
            onValueChange = { newPlaylistName.value = it },
            placeholder = "歌单名称"
        )
    },
    positiveContent = "创建并添加",
    negativeContent = "取消",
    dismissOnNegative = false,
    onPositive = {
        val name = newPlaylistName.value.trim()
        if (name.isNotBlank()) {
            PlayListLibrary.create(name)
            PlayListLibrary.playList.firstOrNull { it.name == name }
                ?.let { created -> PlayListLibrary.run { created.addMusic(music) } }
            Toast.makeText(context, "已添加到$name", Toast.LENGTH_SHORT).show()
            newPlaylistName.value = ""
        }
    },
    onNegative = onCancel
)

/** 歌曲信息页 */
internal fun songDetailDialogPage(key: Any, music: YosMediaItem): OptionDialogPage = OptionDialogPage(
    key = key,
    title = "歌曲信息",
    icon = { Spacer(Modifier.size(0.dp)) },
    content = { SongDetailContent(music) },
    positiveContent = "关闭",
    onPositive = {}
)

/** 详细信息页主体：菜单页内与独立弹窗共用 */
@Composable
private fun SongDetailContent(music: YosMediaItem) {
    val filePath = music.uri?.path
    val rawUriString = music.uri?.toString()
    var info by remember(filePath) { mutableStateOf<yos.music.player.code.AudioMetadataUtils.AudioFileInfo?>(null) }
    var yearFromFile by remember(filePath) { mutableStateOf<Int?>(null) }
    var cachedTags by remember(music.uri) { mutableStateOf<yos.music.player.data.remote.CachedTags?>(null) }
    var offlineSizeBytes by remember(music.uri) { mutableStateOf<Long?>(null) }
    val playCount = remember(music.uri) {
        yos.music.player.data.libraries.MusicLibrary.getPlayCount(music.uri)
    }

    LaunchedEffect(filePath, rawUriString) {
        if (filePath != null) {
            val (remoteCached, fileInfo, year, downloadedBytes) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (music.serverId != null) {
                    val uriStr = rawUriString ?: ""
                    val cached = yos.music.player.data.remote.RemoteTagDatabase.get(uriStr)
                    val dlFile = OfflineDownloadManager.getDownloadedFile(uriStr)
                    val dlRecord = if (dlFile != null) OfflineDownloadManager.getRecord(uriStr) else null
                    val localInfo = dlFile?.let {
                        runCatching { yos.music.player.code.AudioMetadataUtils.getAudioFileInfo(it.absolutePath) }.getOrNull()
                    }
                    // 远程歌曲：优先读缓存/离线文件信息，不访问网络
                    val format = music.mimeType?.substringAfterLast("/")?.uppercase()
                        ?: music.uri?.path?.substringAfterLast(".")?.uppercase()
                        ?: localInfo?.format
                        ?: ""
                    val sourceLabel = yos.music.player.data.remote.RemoteUri.parseServerId(uriStr)
                        ?.let { sid -> yos.music.player.data.remote.RemoteServerManager.getServer(sid) }
                        ?.let { cfg -> if (cfg.type == yos.music.player.data.remote.ServerType.SMB) "SMB" else "WebDAV" }
                        ?: "远程"
                    val resolvedInfo = yos.music.player.code.AudioMetadataUtils.AudioFileInfo(
                        bitrate = yos.music.player.code.AudioMetadataUtils.reliableBitrateKbps(
                            cached?.bitrate ?: dlRecord?.bitrate ?: localInfo?.bitrate ?: music.bitrate,
                            dlFile?.length() ?: cached?.fileSize ?: music.fileSize,
                            cached?.duration ?: dlRecord?.duration ?: music.duration
                        ),
                        sampleRate = cached?.sampleRate ?: dlRecord?.sampleRate ?: localInfo?.sampleRate ?: music.sampleRate,
                        channels = cached?.channels ?: dlRecord?.channels ?: localInfo?.channels ?: music.channels,
                        bitsPerSample = localInfo?.bitsPerSample,
                        fileSize = dlFile?.length() ?: 0L,
                        format = format,
                        source = sourceLabel
                    )
                    DetailTuple(cached, resolvedInfo, cached?.year ?: dlRecord?.releaseYear ?: music.releaseYear ?: music.recordingYear, dlFile?.length())
                } else {
                    DetailTuple(
                        null,
                        yos.music.player.code.AudioMetadataUtils.getAudioFileInfo(filePath),
                        yos.music.player.code.AudioMetadataUtils.getYear(filePath),
                        null
                    )
                }
            }
            cachedTags = remoteCached
            info = fileInfo
            yearFromFile = year
            offlineSizeBytes = downloadedBytes
        }
    }

    Column(Modifier.padding(horizontal = 16.dp)) {
                val cached = cachedTags
                DetailRow("标题", cached?.title ?: music.title ?: defaultTitle)
                DetailRow("艺术家", cached?.artist ?: music.artistsName ?: "未知艺术家")
                (cached?.album ?: music.album)?.let { DetailRow("专辑", it) }
                (cached?.albumArtist ?: music.albumArtists)?.let { DetailRow("专辑艺人", it) }
                (cached?.genre ?: music.genre)?.let { DetailRow("流派", it) }
                (cached?.composer ?: music.composer)?.let { DetailRow("作曲", it) }
                DetailRow("时长", formatDuration(music.duration))
                DetailRow("播放次数", "${playCount}")
                val itemYear = cached?.year ?: music.releaseYear ?: music.recordingYear ?: yearFromFile
                if (itemYear != null) DetailRow("年份", "$itemYear")
                (cached?.trackNumber ?: music.trackNumber)?.let { DetailRow("音轨号", "$it") }
                (cached?.discNumber ?: music.discNumber)?.let { DetailRow("碟号", "$it") }
                val fileInfo = info
                if (fileInfo != null) {
                    if (fileInfo.bitrate != null && fileInfo.bitrate > 0) DetailRow("比特率", "${fileInfo.bitrate} kbps")
                    if (fileInfo.sampleRate != null && fileInfo.sampleRate > 0) DetailRow("采样率", "${"%.1f".format(fileInfo.sampleRate / 1000.0)} kHz")
                    if (fileInfo.bitsPerSample != null && fileInfo.bitsPerSample > 0) DetailRow("位深", "${fileInfo.bitsPerSample} bit")
                    if (fileInfo.channels != null && fileInfo.channels > 0) DetailRow("声道", "${fileInfo.channels}")
                    DetailRow("文件格式", fileInfo.format)
                    DetailRow("文件来源", fileInfo.source)
                    offlineSizeBytes?.let { size ->
                        DetailRow("离线状态", "已下载 (${yos.music.player.ui.pages.settings.formatStorageSize(size)})")
                    }
                }
    }
}

private data class DetailTuple(
    val cached: yos.music.player.data.remote.CachedTags?,
    val info: yos.music.player.code.AudioMetadataUtils.AudioFileInfo,
    val year: Int?,
    val offlineSizeBytes: Long?
)

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, fontSize = 13.sp, modifier = Modifier.alpha(0.5f).width(60.dp))
        Text(value, fontSize = 13.sp)
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    return "${totalSec / 60}:${(totalSec % 60).toString().padStart(2, '0')}"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.songMenuTrigger(
    onClick: () -> Unit,
    onLongClick: () -> Unit
): Modifier = this.combinedClickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = LocalIndication.current,
    onClick = onClick,
    onLongClick = onLongClick
)
