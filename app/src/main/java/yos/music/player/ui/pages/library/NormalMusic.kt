package yos.music.player.ui.pages.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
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
import com.github.promeg.pinyinhelper.Pinyin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.albums.NormalButton
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import androidx.compose.ui.geometry.Rect
import yos.music.player.ui.widgets.basic.BATCH_DOWNLOAD_CONFIRM_THRESHOLD
import yos.music.player.ui.widgets.basic.BatchDownloadConfirmDialog
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.ui.widgets.basic.prefetchSongThumbnail
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import yos.music.player.ui.widgets.basic.SearchTextField
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.basic.triggerBatchDownloadWithFeedback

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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun NormalMusic(
    navController: NavController,
    allSongs: Boolean = false,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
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
        val currentList = if (allSongs) {
            MusicLibrary.songs
        } else if (listKind == LibraryListKind.DOWNLOADS) {
            remember(completedUris) { OfflineDownloadManager.getOfflineMediaItems() }
        } else {
            LibraryObject.getTargetListWithTitle().second
        }

        val searchText = remember("NormalMusic_searchText") {
            mutableStateOf("")
        }

        val showMusic = remember(currentList) {
            derivedStateOf {
                currentList.isEmpty()
            }
        }
        if (showMusic.value) {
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
            val trigger = LibraryObject.refreshTrigger.value
            val (sortValue, sortDescending) = sortPrefOf(listKind)
            // 优先命中进程级排序缓存：返回歌曲页首帧直接渲染有序列表，避免过渡中段重排卡顿
            val initialSorted = remember(currentList, sortValue, sortDescending) {
                LibraryIndexCache.peekSortedSongs(currentList, sortValue, sortDescending) ?: currentList
            }
            val list: MutableState<List<YosMediaItem>> =
                remember { mutableStateOf(initialSorted) }

            // 加入排序和搜索关键字作为 key，确保这些变更时立即重新过滤/排序；
            // 排序偏好按 listKind 各自独立读取，不同入口互不影响
            LaunchedEffect(trigger, currentList, searchText.value, sortValue, sortDescending) {
                val currentMusicList = currentList
                val query = searchText.value
                if (query.isEmpty()) {
                    val cached = LibraryIndexCache.peekSortedSongs(currentMusicList, sortValue, sortDescending)
                    if (cached != null) {
                        list.value = cached
                        return@LaunchedEffect
                    }
                }
                val sorted = withContext(Dispatchers.Default) {
                    val filteredList = if (query.isNotEmpty()) {
                        currentMusicList.asSequence().filter { song ->
                            (song.title ?: defaultTitle).contains(query, ignoreCase = true) ||
                            (song.artistsList ?: defaultArtists).any { it.contains(query, ignoreCase = true) }
                        }.toList()
                    } else {
                        currentMusicList
                    }
                    filteredList.sortX(sortValue, sortDescending)
                }
                if (query.isEmpty()) {
                    LibraryIndexCache.putSortedSongs(currentMusicList, sortValue, sortDescending, sorted)
                }
                list.value = sorted
            }

            val scope = rememberCoroutineScope()

            val showSortDialog = remember { mutableStateOf(false) }
            val showBatchConfirm = remember { mutableStateOf(false) }
            val sortAnchor = remember { mutableStateOf(Rect.Zero) }
            val sortMenuController = rememberFloatingPopupMenuController()

            val hasRemoteSongs = remember(list.value) { list.value.any { it.serverId != null } }
            val allRemoteDownloaded = remember(list.value, completedUris) {
                hasRemoteSongs && list.value.all { it.serverId == null || it.uri?.toString() in completedUris }
            }

            Box(Modifier.fillMaxSize()) {
                if (showBatchConfirm.value) {
                    val pendingBatch = list.value.filter { it.serverId != null && it.uri?.toString() !in completedUris }
                    BatchDownloadConfirmDialog(
                        pendingCount = pendingBatch.size,
                        onConfirm = { triggerBatchDownloadWithFeedback(pendingBatch, context) },
                        onDismiss = { showBatchConfirm.value = false }
                    )
                }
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
                val displayedSongs = list.value
                PrefetchSongCovers(listState, displayedSongs)
                Title(
                    state = listState,
                    title = pageTitle, onBack = onBack,
                    rightBarIcon = {
                        if (listKind == LibraryListKind.DOWNLOADS) {
                            TitleBarIcon(
                                icon = Icons.Rounded.CloudDownload,
                                onBack = { navController.toUI(UI.Settings.DownloadAndCache) }
                            )
                            Spacer(Modifier.width(8.dp))
                        } else if (hasRemoteSongs) {
                            TitleBarIcon(
                                icon = if (allRemoteDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                onBack = {
                                    val pendingBatch = list.value.filter { it.serverId != null && it.uri?.toString() !in completedUris }
                                    if (pendingBatch.size > BATCH_DOWNLOAD_CONFIRM_THRESHOLD) {
                                        showBatchConfirm.value = true
                                    } else {
                                        val target = if (pendingBatch.isNotEmpty()) pendingBatch else list.value.filter { it.serverId != null }
                                        triggerBatchDownloadWithFeedback(target, context)
                                    }
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        TitleBarIcon(
                            modifier = Modifier.floatingPopupMenuTrigger(
                                controller = sortMenuController,
                                isOpen = { showSortDialog.value },
                                onAnchorBounds = { sortAnchor.value = it },
                                onOpen = { showSortDialog.value = true },
                                useInitialPass = true
                            ),
                            icon = Icons.Rounded.Sort,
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
                                val items = list.value
                                if (items.isNotEmpty()) {
                                    scope.launch(Dispatchers.IO) {
                                        MediaController.prepare(
                                            items.first(),
                                            items
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(15.dp))
                            NormalButton(
                                icon = painterResource(id = R.drawable.button_icon_shuffle),
                                label = stringResource(id = R.string.normal_button_shuffle),
                                modifier = Modifier.weight(1f)
                            ) {
                                val items = list.value
                                if (items.isNotEmpty()) {
                                    scope.launch(Dispatchers.IO) {
                                        MediaController.prepare(
                                            items.random(),
                                            items,
                                            shuffleModeEnabled = true
                                        )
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
                                showRemoveFromPlaylist = listKind == LibraryListKind.PLAYLIST,
                                isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                            ) {
                                scope.launch(Dispatchers.IO) {
                                    MediaController.prepare(
                                        music,
                                        list.value
                                    )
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
private fun PrefetchSongCovers(state: LazyListState, songs: List<YosMediaItem>) {
    val context = LocalContext.current
    val work = LocalTransitionWork.current
    LaunchedEffect(state, songs, context, work) {
        var previousFirst = -1
        var backward = false
        snapshotFlow {
            if (work?.moving == true) return@snapshotFlow null
            val layout = state.layoutInfo
            // Title adds one trailing navbar item. The number of heading rows varies by orientation.
            val start = layout.totalItemsCount - songs.size - 1
            val visible = layout.visibleItemsInfo
            if (start < 0 || visible.isEmpty()) null else
                ((visible.first().index - start)..(visible.last().index - start)) to state.isScrollInProgress
        }.collectLatest { window ->
            val (visible, scrolling) = window ?: return@collectLatest
            if (previousFirst >= 0 && visible.first != previousFirst) backward = visible.first < previousFirst
            previousFirst = visible.first
            // A new gesture or transition cancels this batch, including in-flight Coil work.
            if (!scrolling) repeat(2) { withFrameNanos { } }
            for (distance in 1..(if (scrolling) 3 else 6)) {
                if (distance == 3) withFrameNanos { }
                val index = if (backward) visible.first - distance else visible.last + distance
                val thumb = songs.getOrNull(index)?.thumb ?: continue
                prefetchSongThumbnail(context, thumb)
            }
        }
    }
}

private fun List<YosMediaItem>.sortX(sortValue: Int, descending: Boolean): List<YosMediaItem> {
    // 「保持原始顺序」：不参与字段排序，仅按需整体反转（如「最近播放」默认已是时间倒序，
    // 反转即改为正序），用于没有可比较字段、顺序本身就是意义所在的列表
    if (sortValue == SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal) {
        return if (descending) this.reversed() else this
    }
    // Compute each key once. Comparisons must not split artist strings, run
    // pinyin conversion or acquire the play-count lock repeatedly.
    val counts = if (sortValue == SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal)
        MusicLibrary.getPlayCountSnapshot() else emptyMap()
    val keyed = map { song ->
        val key = when (sortValue) {
            SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal -> Pinyin.toPinyin(
                (song.title ?: defaultTitle).firstOrNull() ?: ' '
            )

            SettingsLibrary.SongSortEnum.MUSIC_DURATION.ordinal -> song.duration
            SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal -> Pinyin.toPinyin(
                (song.artistsList ?: defaultArtists).firstOrNull()?.firstOrNull() ?: ' '
            )

            SettingsLibrary.SongSortEnum.MODIFIED_DATE.ordinal -> song.modifiedDate ?: 0
            SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal -> song.addDate ?: 0
            SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal -> Pinyin.toPinyin((song.album?.firstOrNull()) ?: ' ')
            SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal -> counts[song.uri?.toString()] ?: 0
            else -> Pinyin.toPinyin((song.title ?: defaultTitle).firstOrNull() ?: ' ')
        }.toString()
        key to song
    }.sortedBy { it.first }
    return (if (descending) keyed.asReversed() else keyed).map { it.second }
}
