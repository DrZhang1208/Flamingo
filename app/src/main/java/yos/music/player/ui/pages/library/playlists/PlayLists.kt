package yos.music.player.ui.pages.library.playlists

import android.net.Uri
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
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberBatchDownload
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastMapNotNull
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import yos.music.player.R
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
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.isLandscape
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
    val sorted = remember { mutableStateOf(emptyList<PlayList>(), referentialEqualityPolicy()) }
    LaunchedEffect(snapshot) {
        sorted.value = withContext(Dispatchers.Default) { snapshot.source.sortedBy { it.name } }
    }
    val playLists = sorted.value
    fun openPlaylist(name: String, id: String?) {
        LibraryObject.setTargetListWithTitle(name, emptyList(), LibraryListKind.PLAYLIST, id)
        if (onOpenPlaylist != null) onOpenPlaylist(name, id) else navController.toUI(UI.NormalMusic)
    }

    val context = LocalContext.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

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

    Title(
        title = title,
        onBack = onBack,
        rightBarIcon = {
            TitleBarIcon(
                icon = Icons.Rounded.Add,
                onBack = { showCreateDialog = true }
            )
        },
        content = {
            item("FavList") {
                FavoritePlayListItem(
                    title = context.getString(R.string.page_library_playlists_fav_title)
                ) {
                    openPlaylist(context.getString(R.string.page_library_playlists_fav_title), null)
                }
                if (playLists.isNotEmpty()) {
                    LibraryDivider(start = 98.dp)
                }
            }

            itemsIndexed(playLists, key = { _, pl -> pl.listID }, contentType = { _, _ -> "playlist" }) { index, pl ->
                PlayListItem(playlist = pl, catalog = catalog, countVersion = countVersion) {
                    openPlaylist(pl.name, pl.listID)
                }
                if (index < playLists.lastIndex) LibraryDivider(start = 98.dp)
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
    itemClick: () -> Unit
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
            .clickable { itemClick() }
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
            val menuItems = remember(LibraryRef(playlist), hasRemoteSongs, download) {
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
private fun PlaylistCover(cover: Uri?, size: Dp, favorite: Boolean = false) {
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

@Composable
internal fun rememberPlaylistCover(id: String, tracks: List<YosMediaItem>): State<Uri?> {
    val source = LibraryRef(tracks)
    val cover = remember(id) { mutableStateOf<Uri?>(null) }
    LaunchedEffect(id, source) {
        cover.value = withContext(Dispatchers.Default) {
            var best = -1
            var selected: Uri? = null
            for ((index, track) in source.source.withIndex()) {
                if (index % 1024 == 0) ensureActive()
                val thumb = track.thumb ?: continue
                val plays = MusicLibrary.getPlayCount(track.uri)
                if (plays > best) {
                    best = plays
                    selected = thumb
                }
            }
            selected
        }
    }
    return cover
}

@Composable
internal fun PlaylistHeader(title: String, count: Int, cover: Uri?, favorite: Boolean) {
    val inset = Modifier.fillMaxWidth()
        .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current, bottom = 12.dp)
    if (isLandscape()) {
        Row(inset, verticalAlignment = Alignment.CenterVertically) {
            PlaylistCover(cover, 76.dp, favorite)
            PlaylistLabels(title, count)
        }
    } else {
        Column(inset, horizontalAlignment = Alignment.CenterHorizontally) {
            PlaylistCover(cover, 168.dp, favorite)
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 2, lineHeight = 28.sp, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp))
            Text(stringResource(R.string.page_library_playlists_music_total, count),
                fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}
