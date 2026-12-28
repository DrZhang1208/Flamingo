package yos.music.player.ui.pages.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.LocalTransitionWork
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.cormor.overscroll.core.OverscrollController
import com.cormor.overscroll.core.rememberOverscrollController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.albums.NormalButton
import yos.music.player.ui.pages.library.playlists.PlaylistCatalog
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import androidx.compose.ui.geometry.Rect
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.ui.widgets.basic.prefetchSongThumbnail
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import yos.music.player.ui.widgets.basic.SearchTextField
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon

/** 各列表来源对应的独立排序偏好：互不共享，改一个不影响其它入口 */
private fun sortPrefOf(kind: LibraryListKind): Pair<Int, Boolean> = when (kind) {
    LibraryListKind.SONGS -> SettingsLibrary.SongSort to SettingsLibrary.EnableDescending
    LibraryListKind.PLAYLIST -> SettingsLibrary.PlaylistSongSort to SettingsLibrary.PlaylistSongDescending
    LibraryListKind.FOLDER -> SettingsLibrary.FolderSongSort to SettingsLibrary.FolderSongDescending
    LibraryListKind.RECENT_ADDED -> SettingsLibrary.RecentAddedSongSort to SettingsLibrary.RecentAddedSongDescending
    LibraryListKind.RECENT_PLAYED -> SettingsLibrary.RecentPlayedSongSort to SettingsLibrary.RecentPlayedSongDescending
    LibraryListKind.DOWNLOADS -> SettingsLibrary.DownloadsSongSort to SettingsLibrary.DownloadsSongDescending
}

private fun setSortPrefOf(kind: LibraryListKind, sort: Int, descending: Boolean) {
    when (kind) {
        LibraryListKind.SONGS -> {
            SettingsLibrary.SongSort = sort
            SettingsLibrary.EnableDescending = descending
        }
        LibraryListKind.PLAYLIST -> {
            SettingsLibrary.PlaylistSongSort = sort
            SettingsLibrary.PlaylistSongDescending = descending
        }
        LibraryListKind.FOLDER -> {
            SettingsLibrary.FolderSongSort = sort
            SettingsLibrary.FolderSongDescending = descending
        }
        LibraryListKind.RECENT_ADDED -> {
            SettingsLibrary.RecentAddedSongSort = sort
            SettingsLibrary.RecentAddedSongDescending = descending
        }
        LibraryListKind.RECENT_PLAYED -> {
            SettingsLibrary.RecentPlayedSongSort = sort
            SettingsLibrary.RecentPlayedSongDescending = descending
        }
        LibraryListKind.DOWNLOADS -> {
            SettingsLibrary.DownloadsSongSort = sort
            SettingsLibrary.DownloadsSongDescending = descending
        }
    }
}

// Resolve only the active playlist. Reopening a different playlist (even one
// with the same title) cancels old results and never exposes its removal action.
@Composable
internal fun rememberPlaylistSongs(id: String?): List<YosMediaItem>? {
    if (id == null) return FavPlayListLibrary.favPlayList
    // Capture the same snapshots in both the effect keys and its remembered lambda.
    val playlists = LibraryRef(PlayListLibrary.playList)
    val songs = LibraryRef(MusicLibrary.songs)
    val rows = remember(id) {
        mutableStateOf<List<YosMediaItem>?>(null, referentialEqualityPolicy())
    }
    LaunchedEffect(id, playlists, songs) {
        val previous = rows.value
        rows.value = withContext(Dispatchers.Default) {
            val target = playlists.source.firstOrNull { it.listID == id }
            if (target == null || target.songDataList.isEmpty()) return@withContext emptyList()
            val updated = PlaylistCatalog(songs.source).tracks(target)
            // Unrelated edits must not restart sorting or search on this playlist.
            if (updated == previous) previous else updated
        }
    }
    return rows.value
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun NormalMusic(
    navController: NavController,
    allSongs: Boolean = false,
    onBack: (() -> Unit)? = null
) {
    // 捕获首次进入时的标题和列表来源类别，后续 refreshTrigger 变化不改变这两者
    // （类别决定用哪一套独立排序偏好，不随同一次停留在页面内的刷新而改变）
    val pageTitle = if (allSongs) stringResource(R.string.page_library_songs)
        else rememberSaveable { LibraryObject.getTargetListWithTitle().first }
    val listKind = if (allSongs) LibraryListKind.SONGS else rememberSaveable { LibraryObject.getTargetListKind() }

    Column(
        Modifier
            .fillMaxSize()
        /*.statusBarsPadding()*/
    ) {
        val completedUris by OfflineDownloadManager.completedUris.collectAsState()
        val playlistId = if (listKind == LibraryListKind.PLAYLIST) LibraryObject.getTargetPlaylistId() else null
        val currentList = when (listKind) {
            LibraryListKind.SONGS -> MusicLibrary.songs
            LibraryListKind.PLAYLIST -> rememberPlaylistSongs(playlistId)
            LibraryListKind.DOWNLOADS -> OfflineDownloadManager.offlineMediaItems.collectAsState().value
            else -> LibraryObject.getTargetListWithTitle().second
        }

        val searchText = remember("NormalMusic_searchText") {
            mutableStateOf("")
        }

        if (currentList == null) {
            Title(title = pageTitle, onBack = onBack) {}
        } else if (currentList.isEmpty()) {
            val message = if (listKind == LibraryListKind.DOWNLOADS) {
                "暂无已下载的离线歌曲"
            } else {
                stringResource(id = R.string.tip_no_song)
            }
            Title(
                title = pageTitle,
                onBack = onBack,
                rightBarIcon = if (listKind == LibraryListKind.DOWNLOADS) {
                    {
                        TitleBarIcon(
                            icon = Icons.Rounded.CloudDownload,
                            onBack = { navController.toUI(UI.Settings.DownloadAndCache) }
                        )
                    }
                } else null
            ) {
                item("tip_no_song") {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp),
                    ) {
                        Text(text = message, fontSize = 18.sp, modifier = Modifier.alpha(0.6f))
                    }
                }
            }
        } else {
            val (sortValue, sortDescending) = sortPrefOf(listKind)
            val displayedSongs = rememberDisplayedSongs(currentList, sortValue, sortDescending, searchText)
            val scope = rememberCoroutineScope()

            val showSortDialog = remember { mutableStateOf(false) }
            val sortAnchor = remember { mutableStateOf(Rect.Zero) }
            val sortMenuController = rememberFloatingPopupMenuController()

            Box(Modifier.fillMaxSize()) {
                if (showSortDialog.value) {
                    // 「最近播放」额外提供“最近播放时间”选项，「已下载」提供“下载时间”选项
                    val sortOptions = remember(listKind) {
                        buildList {
                            if (listKind == LibraryListKind.RECENT_PLAYED) {
                                add(SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to "最近播放时间")
                            } else if (listKind == LibraryListKind.DOWNLOADS) {
                                add(SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to "下载时间")
                            }
                            add(SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal to "标题")
                            add(SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal to "专辑")
                            add(SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal to "艺术家")
                            add(SettingsLibrary.SongSortEnum.MODIFIED_DATE.ordinal to "修改日期")
                            add(SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal to "添加时间")
                            add(SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal to "播放次数")
                        }
                    }
                    LibrarySortDialog(
                        options = sortOptions.map { it.second },
                        selected = sortOptions.indexOfFirst { it.first == sortValue },
                        descending = sortDescending,
                        anchorBounds = sortAnchor.value,
                        controller = sortMenuController,
                        onSelect = { index, descending ->
                            setSortPrefOf(listKind, sortOptions[index].first, descending)
                        },
                        onDismiss = { showSortDialog.value = false }
                    )
                }

                val listState = rememberTransitionListState()
                val overscrollController = rememberOverscrollController()
                PrefetchSongCovers(listState, overscrollController, displayedSongs)
                Title(
                    state = listState,
                    overscrollController = overscrollController,
                    title = pageTitle, onBack = onBack,
                    rightBarIcon = {
                        if (listKind == LibraryListKind.DOWNLOADS) {
                            TitleBarIcon(
                                icon = Icons.Rounded.CloudDownload,
                                onBack = { navController.toUI(UI.Settings.DownloadAndCache) }
                            )
                            Spacer(Modifier.width(8.dp))
                        } else {
                            LibraryDownloadButton(displayedSongs, completedUris, addSpacing = true)
                        }
                        TitleBarIcon(
                            modifier = Modifier.floatingPopupMenuTrigger(
                                controller = sortMenuController,
                                isOpen = { showSortDialog.value },
                                onAnchorBounds = { sortAnchor.value = it },
                                onOpen = { showSortDialog.value = true },
                                useInitialPass = true
                            ),
                            icon = Icons.AutoMirrored.Rounded.Sort,
                            onBack = {
                                showSortDialog.value = true
                            }
                        )
                    }
                ) {
                    item("SearchField") {
                        val keyboardController = LocalSoftwareKeyboardController.current

                        SearchTextField(
                            text = searchText.value,
                            placeholder = stringResource(id = R.string.page_library_search_songs),
                            onValueChange = {
                                searchText.value = it
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp)
                                .padding(top = 5.dp)
                                // 横屏挖孔让位
                                .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current),
                            onSearch = {
                                if (searchText.value.isNotEmpty()) {
                                    keyboardController?.hide()
                                }
                            })
                    }
                    item("Options") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp)
                                .padding(top = 12.dp, bottom = 15.dp)
                                // 横屏挖孔让位：播放/随机按钮行右缘缩进
                                .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current)
                        ) {
                            NormalButton(
                                icon = painterResource(id = R.drawable.button_icon_play),
                                label = stringResource(id = R.string.normal_button_play),
                                modifier = Modifier.weight(1f)
                            ) {
                                val items = displayedSongs
                                if (items.isNotEmpty()) {
                                    scope.launch(Dispatchers.IO) {
                                        MediaController.prepare(items.first(), items, queueIndex = 0)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(15.dp))
                            NormalButton(
                                icon = painterResource(id = R.drawable.button_icon_shuffle),
                                label = stringResource(id = R.string.normal_button_shuffle),
                                modifier = Modifier.weight(1f)
                            ) {
                                val items = displayedSongs
                                if (items.isNotEmpty()) {
                                    scope.launch(Dispatchers.IO) {
                                        shuffleLibrarySongs(items)
                                    }
                                }
                            }
                        }
                    }

                        itemsIndexed(
                            displayedSongs,
                            contentType = { _, _ -> "song" },
                            key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "music"}" }
                        ) { index, music ->
                            MusicList(
                                music,
                                navController,
                                showRemoveFromPlaylist = playlistId != null,
                                isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                            ) {
                                scope.launch(Dispatchers.IO) {
                                    MediaController.prepare(music, displayedSongs, queueIndex = index)
                                }
                            }

                            if (index < displayedSongs.lastIndex) {
                                Spacer(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 88.dp)
                                        .height(0.5.dp)
                                        .background((Color.Black withNight Color.White).copy(alpha = 0.15f))
                                )
                            }
                        }

                /*item("blank") {
                    Spacer(modifier = Modifier.navigationBarsHeight(15.dp))
                }*/
                }
            }
        }
    }
}

/** Keep one sequential, cancellable prefetch just ahead of the visible song rows. */
@Composable
private fun PrefetchSongCovers(
    state: LazyListState,
    controller: OverscrollController,
    songs: List<YosMediaItem>
) {
    val context = LocalContext.current
    val work = LocalTransitionWork.current
    LaunchedEffect(state, controller, LibraryRef(songs), context, work) {
        var previousFirst: Int? = null
        var backward = false
        fun visibleRange(): IntRange? {
            val layout = state.layoutInfo
            // Title adds one trailing navbar item. The number of heading rows varies by orientation.
            val start = layout.totalItemsCount - songs.size - 1
            val visible = layout.visibleItemsInfo
            return if (start < 0 || visible.isEmpty()) null else
                (visible.first().index - start)..(visible.last().index - start)
        }
        snapshotFlow {
            if (work?.moving == true) null else state.isScrollInProgress || controller.isFlingInProgress
        }.collectLatest { scrolling ->
            if (scrolling == null) return@collectLatest
            if (!scrolling) repeat(2) { withFrameNanos { } }
            // Finish the current thumbnail when rows move, then jump straight to the latest window.
            // A transition or change of scroll mode can still cancel in-flight Coil work.
            snapshotFlow { visibleRange() }.conflate().collect { visible ->
                if (visible == null) return@collect
                val previous = previousFirst
                if (previous != null && visible.first != previous) backward = visible.first < previous
                previousFirst = visible.first
                for (distance in 1..(if (scrolling) 3 else 6)) {
                    if (distance == 3) withFrameNanos { }
                    if (visibleRange() != visible) break
                    val index = if (backward) visible.first - distance else visible.last + distance
                    val thumb = songs.getOrNull(index)?.thumb ?: continue
                    prefetchSongThumbnail(context, thumb)
                }
            }
        }
    }
}
