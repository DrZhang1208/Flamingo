package yos.music.player.ui.pages.library.albums

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.flow.collectLatest
import yos.music.player.R
import yos.music.player.data.libraries.AlbumLibraryEntry
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.pages.library.LibraryAlbumTile
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberCatalogRows
import yos.music.player.ui.pages.library.rememberLibrarySearch
import yos.music.player.data.libraries.AlbumSort
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.rememberTransitionGridState
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.prefetchLibraryThumbnail
import yos.music.player.ui.widgets.basic.SearchTextField
import androidx.compose.ui.geometry.Rect
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.TitleWithLazyVerticalGrid
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LocalAlbums(
    navController: NavController,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedContentScope: AnimatedContentScope? = null,
    onBack: (() -> Unit)? = null,
    // 横屏资料库右栏内打开专辑：非空时点击不走路由
    onOpenAlbum: ((String) -> Unit)? = null
) {
    Column(
        Modifier
            .fillMaxSize()
        /*.statusBarsPadding()*/
    ) {
        val librarySongs = MusicLibrary.songs
        val listState = rememberTransitionGridState()
        val searchText = remember { mutableStateOf("") }
        val showSort = remember { mutableStateOf(false) }
        val sortAnchor = remember { mutableStateOf(Rect.Zero) }
        val sortMenuController = rememberFloatingPopupMenuController()
        val sortMode = SettingsLibrary.AlbumSortMode
        val descending = SettingsLibrary.AlbumSortDescending
        if (showSort.value) {
            LibrarySortDialog(
                options = listOf(stringResource(R.string.library_sort_album), stringResource(R.string.library_sort_year), stringResource(R.string.library_sort_updated), stringResource(R.string.library_sort_artist), stringResource(R.string.library_sort_tracks)),
                selected = sortMode, descending = descending,
                anchorBounds = sortAnchor.value,
                controller = sortMenuController,
                onSelect = { mode, reversed ->
                    SettingsLibrary.AlbumSortMode = mode
                    SettingsLibrary.AlbumSortDescending = reversed
                    listState.requestScrollToItem(0)
                },
                onDismiss = { showSort.value = false }
            )
        }
        val albumColumns = if (isLandscape()) 3 else 2
        if (librarySongs.isEmpty()) {
            val message =
                stringResource(
                    id = R.string.tip_no_song
                )
            Title(
                title = stringResource(id = R.string.page_library_albums), onBack = onBack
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
            val mode = AlbumSort.entries.getOrElse(sortMode) { AlbumSort.NAME }
            val ordered = rememberCatalogRows(
                librarySongs, mode, descending, LibraryIndexCache.peekAlbumIndex(librarySongs)
            ) { LibraryIndexCache.getOrComputeAlbumIndex(librarySongs) }
            val list = rememberLibrarySearch(ordered, searchText) { entry, query ->
                query.isBlank() || entry.name.contains(query, ignoreCase = true)
            }

            PrefetchAlbumRow(listState, list, albumColumns)
            TitleWithLazyVerticalGrid(
                title = stringResource(id = R.string.page_library_albums), onBack = onBack,
                columns = { albumColumns },
                state = listState,
                rightBarIcon = {
                    TitleBarIcon(
                        modifier = Modifier.floatingPopupMenuTrigger(
                            controller = sortMenuController,
                            isOpen = { showSort.value },
                            onAnchorBounds = { sortAnchor.value = it },
                            onOpen = { showSort.value = true },
                            useInitialPass = true
                        ),
                        icon = Icons.AutoMirrored.Rounded.Sort,
                        onBack = { showSort.value = true }
                    )
                }
            ) {
                item("SearchField", span = { GridItemSpan(maxLineSpan) }) {
                    val keyboardController = LocalSoftwareKeyboardController.current

                    SearchTextField(
                        text = searchText.value,
                        placeholder = stringResource(id = R.string.page_library_search_album),
                        onValueChange = {
                            searchText.value = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                        onSearch = {
                            if (searchText.value.isNotEmpty()) {
                                keyboardController?.hide()
                            }
                        })
                }
                itemsIndexed(
                    list,
                    key = { _, album -> "album_${album.name}" },
                    contentType = { _, _ -> "album" }
                ) { _, album ->
                    LibraryAlbumTile(
                        title = album.name, track = album.songs.firstOrNull(),
                        modifier = Modifier.fillMaxWidth(), count = album.songs.size
                    ) {
                        if (onOpenAlbum != null) {
                            onOpenAlbum(album.name)
                        } else {
                            LibraryObject.setTargetAlbumName(album.name)
                            navController.toUI(UI.AlbumInfo)
                        }
                    }
                }
            }
        }
    }
}

/** Decode at most the next row, sequentially. Drop stale work on a fling or navigation. */
@Composable
private fun PrefetchAlbumRow(state: LazyGridState, albums: List<AlbumLibraryEntry>, columns: Int) {
    if (albums.isEmpty()) return
    val context = LocalContext.current
    val work = LocalTransitionWork.current
    LaunchedEffect(state, LibraryRef(albums), columns, context, work) {
        snapshotFlow {
            if (work?.moving == true) return@snapshotFlow null
            val layout = state.layoutInfo
            val visible = layout.visibleItemsInfo
            // TitleWithLazyVerticalGrid appends one navigation spacer after the albums.
            val start = layout.totalItemsCount - albums.size - 1
            if (start < 0 || visible.isEmpty()) return@snapshotFlow null
            // Observe just the leading edge so the trailing row leaving the screen
            // doesn't cancel a decode. Reverse as soon as the gesture changes direction.
            if (state.lastScrolledBackward && state.canScrollBackward) {
                val first = visible.first().index - start
                first - 1 downTo first - columns
            } else {
                val last = visible.last().index - start
                last + 1..last + columns
            }
        }.collectLatest { nextRow ->
            if (nextRow == null) return@collectLatest
            for (index in nextRow) {
                val uri = albums.getOrNull(index)?.songs?.firstOrNull()?.thumb ?: continue
                prefetchLibraryThumbnail(context, uri, ImageQuality.HIGH)
            }
        }
    }
}
