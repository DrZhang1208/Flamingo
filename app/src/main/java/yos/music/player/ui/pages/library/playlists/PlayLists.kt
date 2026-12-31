package yos.music.player.ui.pages.library.playlists

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberBatchDownload
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastMapNotNull
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.data.backup.FlamingoBackupManager
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.songs
import yos.music.player.data.libraries.PlayList
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.PlayListLibrary.playList
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryDivider
import yos.music.player.ui.pages.library.albums.loadAlbumSample
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.PopupTriggerScrollDelayMs
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.TitleSearchConfig
import yos.music.player.ui.widgets.basic.YosDialogTextField

private val PlayListCoverShape = YosRoundedCornerShape(12.dp)
private val FavoriteCoverBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFFF2D55), Color(0xFFFF6482)),
    start = Offset.Zero,
    end = Offset.Infinite
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayLists(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    // 横屏资料库右栏内打开歌单：非空时点击歌单不走路由
    onOpenPlaylist: ((title: String, id: String?) -> Unit)? = null,
    title: String = stringResource(id = R.string.page_library_playlists)
) {
    val snapshot = LibraryRef(playList)
    val allSongs = songs
    val catalog = remember(LibraryRef(allSongs)) { PlaylistCatalog(allSongs) }
    val countVersion = MusicLibrary.playCountVersion
    val initialSorted = remember(snapshot) {
        if (snapshot.source.size <= 200) snapshot.source.sortedBy { it.name } else emptyList()
    }
    val sorted = remember(snapshot) {
        mutableStateOf(initialSorted, referentialEqualityPolicy())
    }
    if (snapshot.source.size > 200) {
        LaunchedEffect(snapshot) {
            sorted.value = withContext(Dispatchers.Default) { snapshot.source.sortedBy { it.name } }
        }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playLists = sorted.value
    fun openPlaylist(name: String, id: String?, coverUri: Uri? = null) {
        coverUri?.let { uri -> scope.launch { loadAlbumSample(context.applicationContext, uri) } }
        LibraryObject.setTargetListWithTitle(name, emptyList(), LibraryListKind.PLAYLIST, id)
        if (onOpenPlaylist != null) onOpenPlaylist(name, id) else navController.toUI(UI.NormalMusic)
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var pendingExportPlaylist by remember { mutableStateOf<PlayList?>(null) }

    val importM3uLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("无法读取歌单文件")
                    val playlistName = content.lineSequence()
                        .firstOrNull { it.trim().startsWith("#PLAYLIST:", ignoreCase = true) }
                        ?.substringAfter(':')?.trim()?.ifEmpty { null }
                        ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.ifBlank { null }
                        ?: "导入歌单"
                    val entries = FlamingoBackupManager.parseM3u8(content)
                    val matched = FlamingoBackupManager.matchM3uEntries(entries, allSongs)
                    Triple(playlistName, matched, entries.size)
                }
            }
            result.onSuccess { (name, matched, total) ->
                val created = PlayListLibrary.createWithSongs(name, matched.mapNotNull { it.uri })
                Toast.makeText(context, "已导入歌单「${created.name}」（匹配 ${matched.size}/$total 首）", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                Toast.makeText(context, "导入失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val exportM3uLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        val pl = pendingExportPlaylist
        pendingExportPlaylist = null
        if (uri == null || pl == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val m3u = FlamingoBackupManager.exportM3u8(pl.name, catalog.tracks(pl))
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(m3u)
                    } ?: error("无法写入文件")
                }.isSuccess
            }
            Toast.makeText(context, if (ok) "已导出「${pl.name}.m3u8」" else "导出失败", Toast.LENGTH_SHORT).show()
        }
    }

    if (showCreateDialog) {
        OptionDialog(
            icon = { Spacer(Modifier.size(0.dp)) },
            title = "新建歌单",
            content = {
                YosDialogTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = "歌单名称",
                    hint = "输入名称"
                )
            },
            positiveContent = "创建",
            negativeContent = "取消",
            onPositive = {
                if (newPlaylistName.isNotBlank()) {
                    val name = newPlaylistName
                    PlayListLibrary.edit { create(name) }
                    newPlaylistName = ""
                    showCreateDialog = false
                }
            },
            onNegative = { showCreateDialog = false },
            onDismissRequest = { showCreateDialog = false }
        )
    }

    var searchQuery by remember { mutableStateOf("") }
    val favTitle = stringResource(R.string.page_library_playlists_fav_title)
    val showFavorites = searchQuery.isBlank() || favTitle.contains(searchQuery.trim(), ignoreCase = true)
    val filteredPlayLists = remember(playLists, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) playLists else playLists.filter { it.name.contains(q, ignoreCase = true) }
    }

    Title(
        title = title,
        onBack = onBack,
        searchConfig = TitleSearchConfig(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "搜索播放列表"
        ),
        rightBarIcon = {
            TitleBarIcon(
                icon = Icons.Rounded.FileOpen,
                onBack = {
                    runCatching {
                        importM3uLauncher.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "text/*", "*/*"))
                    }.onFailure {
                        Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            Spacer(Modifier.width(8.dp))
            TitleBarIcon(
                icon = Icons.Rounded.Add,
                onBack = { showCreateDialog = true }
            )
        },
        content = {
            if (showFavorites) {
                item("FavList") {
                    FavoritePlayListItem(title = favTitle) {
                        openPlaylist(favTitle, null)
                    }
                    if (filteredPlayLists.isNotEmpty()) {
                        LibraryDivider(start = 98.dp)
                    }
                }
            }

            itemsIndexed(filteredPlayLists, key = { _, pl -> pl.listID }, contentType = { _, _ -> "playlist" }) { index, pl ->
                PlayListItem(
                    playlist = pl,
                    catalog = catalog,
                    countVersion = countVersion,
                    onExportM3u = {
                        pendingExportPlaylist = pl
                        runCatching {
                            exportM3uLauncher.launch("${pl.name}.m3u8")
                        }.onFailure {
                            pendingExportPlaylist = null
                            Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { cover ->
                    openPlaylist(pl.name, pl.listID, cover)
                }
                if (index < filteredPlayLists.lastIndex) LibraryDivider(start = 98.dp)
            }
        }
    )
}

internal class PlaylistPreview(val cover: Uri?, val hasRemote: Boolean, val count: Int)

internal class PlaylistCatalog(source: List<YosMediaItem>) {
    private val byUri by lazy { MusicLibrary.indexSongs(source) }

    fun tracks(playlist: PlayList): List<YosMediaItem> {
        val index = byUri
        return playlist.songDataList.fastMapNotNull(index::get)
    }

    fun preview(playlist: PlayList): PlaylistPreview {
        val index = byUri
        var hasRemote = false
        var cover: Uri? = null
        var count = 0
        var best = -1
        for (uri in playlist.songDataList) {
            val song = index[uri] ?: continue
            count++
            if (song.serverId != null) hasRemote = true
            if (song.thumb == null) continue
            val plays = MusicLibrary.getPlayCount(uri)
            if (plays > best) {
                best = plays
                cover = song.thumb
            }
        }
        return PlaylistPreview(cover, hasRemote, count)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun LazyItemScope.PlayListItem(
    playlist: PlayList,
    catalog: PlaylistCatalog,
    countVersion: Long,
    onExportM3u: () -> Unit,
    itemClick: (Uri?) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var menuAnchor by remember { mutableStateOf(Rect.Zero) }
    val menuController = rememberFloatingPopupMenuController()
    var showRename by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf(playlist.name) }
    val preview by produceState<PlaylistPreview?>(null, catalog, LibraryRef(playlist.songDataList), countVersion) {
        value = withContext(Dispatchers.Default) { catalog.preview(playlist) }
    }
    val coverUri = preview?.cover
    val hasRemoteSongs = preview?.hasRemote == true
    val download = rememberBatchDownload("下载歌单「${playlist.name}」") { catalog.tracks(playlist) }

    Row(
        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null).height(80.dp).fillMaxWidth()
            .clickable { itemClick(coverUri) }
            .padding(start = 20.dp, end = 10.dp + LocalLandscapeEndInset.current),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlaylistCover(coverUri, size = 64.dp)
        PlaylistLabels(playlist.name, preview?.count)
        Icon(
            painterResource(R.drawable.ic_nowplaying_more),
            "菜单",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(44.dp)
                .floatingPopupMenuTrigger(
                    controller = menuController,
                    isOpen = { showMenu },
                    onAnchorBounds = { menuAnchor = it },
                    onOpen = { showMenu = true },
                    holdDelayMs = PopupTriggerScrollDelayMs
                )
                .padding(11.dp)
        )

        // 歌单浮动液态玻璃菜单
        if (showMenu) {
            val menuItems = remember(LibraryRef(playlist), hasRemoteSongs, download, onExportM3u) {
                buildList {
                    if (hasRemoteSongs) {
                        add(
                            FloatingMenuItem(
                                label = "下载歌单",
                                icon = Icons.Rounded.Download,
                                onClick = download
                            )
                        )
                    }
                    add(
                        FloatingMenuItem(
                            label = "导出为 M3U8",
                            icon = Icons.Rounded.UploadFile,
                            onClick = onExportM3u
                        )
                    )
                    add(
                        FloatingMenuItem(
                            label = "重命名",
                            icon = Icons.Outlined.Edit,
                            onClick = {
                                renameText = playlist.name
                                showRename = true
                            }
                        )
                    )
                    add(
                        FloatingMenuItem(
                            label = "删除",
                            icon = Icons.Outlined.Delete,
                            isDestructive = true,
                            dividerBefore = true,
                            onClick = { PlayListLibrary.edit { remove(playlist) } }
                        )
                    )
                }
            }
            FloatingPopupMenu(
                anchorBounds = menuAnchor,
                items = menuItems,
                onDismissRequest = { showMenu = false },
                controller = menuController,
                header = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlaylistCover(coverUri, size = 34.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = playlist.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            )
        }

        // 重命名对话框 — 独立的 OptionDialog，dismiss 后再出现 = 下滑 + 上滑
        if (showRename) {
            OptionDialog(
                icon = { PlaylistCover(coverUri, size = 52.dp) },
                title = "重命名歌单",
                horizontalTitle = true,
                content = {
                    YosDialogTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        label = "歌单名称",
                        hint = "输入新名称"
                    )
                },
                positiveContent = "确定", negativeContent = "取消",
                onPositive = {
                    val name = renameText
                    if (name.isNotBlank()) {
                        PlayListLibrary.edit { playlist.rename(name) }
                        showRename = false
                    }
                },
                onNegative = { showRename = false },
                onDismissRequest = { showRename = false }
            )
        }
    }
}

@Composable
private fun LazyItemScope.FavoritePlayListItem(title: String, itemClick: () -> Unit) {
    Row(
        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
            .fillMaxWidth().height(80.dp).clickable(onClick = itemClick)
            .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlaylistCover(null, size = 64.dp, favorite = true)
        PlaylistLabels(title, FavPlayListLibrary.favPlayList.size)
    }
}

@Composable
private fun RowScope.PlaylistLabels(title: String, count: Int?) {
    Column(Modifier.weight(1f).padding(start = 14.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count != null) {
            Text(stringResource(R.string.page_library_playlists_music_total, count),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PlaylistCover(cover: Uri?, size: Dp, favorite: Boolean = false) {
    val frame = Modifier.size(size).clip(if (size < 64.dp) YosRoundedCornerShape(6.dp) else PlayListCoverShape)
    if (favorite) {
        Box(frame.background(FavoriteCoverBrush), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Star, contentDescription = null,
                modifier = Modifier.size(size * 0.55f), tint = Color.White)
        }
    } else {
        val context = LocalContext.current
        val request = remember(context, cover, size) {
            ImageRequest.Builder(context).data(cover).size(if (size > 64.dp) 480 else 128)
                .placeholder(R.drawable.placeholder_playlist_default)
                .fallback(R.drawable.placeholder_playlist_default)
                .error(R.drawable.placeholder_playlist_default)
                .allowHardware(true).build()
        }
        AsyncImage(model = request, contentDescription = null,
            contentScale = ContentScale.Crop, modifier = frame)
    }
}

internal fun pickPlaylistCover(tracks: List<YosMediaItem>): Uri? {
    var best = -1
    var selected: Uri? = null
    for (track in tracks) {
        val thumb = track.thumb ?: continue
        val plays = MusicLibrary.getPlayCount(track.uri)
        if (plays > best) {
            best = plays
            selected = thumb
        }
    }
    return selected
}
