package yos.music.player.ui.pages.library.playlists

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberBatchDownload
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastMapNotNull
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.songs
import yos.music.player.data.libraries.PlayList
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.PlayListLibrary.playList
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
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

private val PlayListCoverShape = YosRoundedCornerShape(4.dp)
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
                    placeholder = "歌单名称"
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
                    Spacer(Modifier.fillMaxWidth().padding(start = 86.dp).alpha(0.15f).height(0.5.dp).background(Color.Black withNight Color.White))
                }
            }

            itemsIndexed(playLists, key = { _, pl -> pl.listID }, contentType = { _, _ -> "playlist" }) { index, pl ->
                PlayListItem(playlist = pl, catalog = catalog, countVersion = countVersion) {
                    openPlaylist(pl.name, pl.listID)
                }
                key(index) {
                    if (index < playLists.size - 1) {
                        Spacer(Modifier.fillMaxWidth().padding(start = 86.dp).alpha(0.15f).height(0.5.dp).background(Color.Black withNight Color.White))
                    }
                }
            }
        }
    )
}

internal class PlaylistPreview(val cover: Uri?, val hasRemote: Boolean)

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
        var best = -1
        for (uri in playlist.songDataList) {
            val song = index[uri] ?: continue
            if (song.serverId != null) hasRemote = true
            val plays = MusicLibrary.getPlayCount(uri)
            if (plays > best) {
                best = plays
                cover = song.thumb
            }
        }
        return PlaylistPreview(cover, hasRemote)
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
    val context = LocalContext.current
    val preview by produceState<PlaylistPreview?>(null, catalog, LibraryRef(playlist.songDataList), countVersion) {
        value = withContext(Dispatchers.Default) { catalog.preview(playlist) }
    }
    val coverUri = preview?.cover
    val hasRemoteSongs = preview?.hasRemote == true
    val download = rememberBatchDownload("下载歌单「${playlist.name}」") { catalog.tracks(playlist) }

    Row(
        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null).height(80.dp).fillMaxWidth()
            .clickable { itemClick() }
            .padding(start = 22.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val shape = PlayListCoverShape
        if (coverUri != null) {
            AsyncImage(model = ImageRequest.Builder(LocalContext.current).data(coverUri).size(128).build(),
                contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp).clip(shape))
        } else {
            Image(painter = painterResource(R.drawable.placeholder_playlist_default), contentDescription = null,
                modifier = Modifier.size(64.dp).clip(shape)
                    .drawWithCache {
                        val o = shape.createOutline(size, layoutDirection, this)
                        val borderColor = Color.Gray.copy(alpha = 0.14f)
                        val borderStroke = Stroke(width = 1.dp.toPx())
                        onDrawWithContent {
                            drawContent()
                            drawOutline(o, borderColor, style = borderStroke)
                        }
                    })
        }
        Column(Modifier.padding(start = 16.dp).weight(1f)) {
            Text(playlist.name, modifier = Modifier.padding(bottom = 1.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, lineHeight = 16.sp)
        }
        Icon(
            painterResource(R.drawable.ic_nowplaying_more),
            "菜单",
            Modifier
                // 横屏挖孔让位：菜单按钮不落在摄像头开孔下
                .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current)
                .size(20.dp)
                .alpha(0.3f)
                .floatingPopupMenuTrigger(
                    controller = menuController,
                    isOpen = { showMenu },
                    onAnchorBounds = { menuAnchor = it },
                    onOpen = { showMenu = true },
                    holdDelayMs = PopupTriggerScrollDelayMs
                )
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
            val headerCoverRequest = remember(context, coverUri) {
                if (coverUri == null) null
                else ImageRequest.Builder(context)
                    .data(coverUri)
                    .size(128)
                    .crossfade(false)
                    .allowHardware(true)
                    .build()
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
                        if (headerCoverRequest != null) {
                            AsyncImage(
                                model = headerCoverRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(34.dp).clip(YosRoundedCornerShape(6.dp))
                            )
                        } else {
                            Image(
                                painter = painterResource(R.drawable.placeholder_playlist_default),
                                contentDescription = null,
                                modifier = Modifier.size(34.dp).clip(YosRoundedCornerShape(6.dp))
                            )
                        }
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
                icon = {
                    if (coverUri != null) {
                        AsyncImage(model = ImageRequest.Builder(LocalContext.current).data(coverUri).size(128).build(),
                            contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(52.dp).clip(YosRoundedCornerShape(6.dp)))
                    } else {
                        Image(painter = painterResource(R.drawable.placeholder_playlist_default), contentDescription = null,
                            modifier = Modifier.size(52.dp).clip(YosRoundedCornerShape(6.dp)))
                    }
                },
                title = "重命名歌单",
                horizontalTitle = true,
                content = {
                    YosDialogTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        placeholder = "歌单名称"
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
    val borderColor = Color.Black.copy(alpha = 0.06f) withNight Color.White.copy(alpha = 0.12f)
    Row(
        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null).height(80.dp).fillMaxWidth()
            .clickable { itemClick() }.padding(start = 22.dp, end = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val shape = PlayListCoverShape
        Box(
            modifier = Modifier.size(64.dp).clip(shape)
                .background(FavoriteCoverBrush, shape)
                .drawWithCache {
                    val o = shape.createOutline(size, layoutDirection, this)
                    val borderStroke = Stroke(width = 0.5.dp.toPx())
                    onDrawWithContent {
                        drawContent()
                        drawOutline(o, borderColor, style = borderStroke)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = Color.White
            )
        }
        Column(Modifier.padding(start = 16.dp).weight(1f)) {
            Text(title, modifier = Modifier.padding(bottom = 1.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, lineHeight = 16.sp)
        }
    }
}

