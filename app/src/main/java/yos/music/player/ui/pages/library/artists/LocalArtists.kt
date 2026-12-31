package yos.music.player.ui.pages.library.artists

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
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import yos.music.player.ui.pages.library.albums.loadAlbumSample
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import yos.music.player.ui.pages.library.LibraryDivider
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import yos.music.player.R
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.library.rememberCatalogRows
import yos.music.player.ui.pages.library.rememberLibrarySearch
import yos.music.player.data.libraries.ArtistLibraryEntry
import yos.music.player.data.libraries.ArtistSort
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.SearchTextField
import androidx.compose.ui.geometry.Rect
import yos.music.player.ui.widgets.basic.AlphabetIndexBar
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.buildAlphabetIndexMap
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController

@Composable
fun LocalArtists(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    // 横屏资料库右栏内打开艺人：非空时点击不走路由
    onOpenArtist: ((String) -> Unit)? = null
) {
    Column(
        Modifier
            .fillMaxSize()
        /*.statusBarsPadding()*/
    ) {
        val librarySongs = MusicLibrary.songs
        val context = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        val listState = rememberTransitionListState()
        val searchText = remember { mutableStateOf("") }
        val showSort = remember { mutableStateOf(false) }
        val sortAnchor = remember { mutableStateOf(Rect.Zero) }
        val sortMenuController = rememberFloatingPopupMenuController()
        val sortMode = SettingsLibrary.ArtistSortMode
        val descending = SettingsLibrary.ArtistSortDescending
        if (showSort.value) {
            LibrarySortDialog(
                options = listOf(stringResource(R.string.library_sort_artist), stringResource(R.string.library_sort_songs), stringResource(R.string.library_sort_albums)),
                selected = sortMode, descending = descending,
                anchorBounds = sortAnchor.value,
                controller = sortMenuController,
                onSelect = { mode, reversed ->
                    SettingsLibrary.ArtistSortMode = mode
                    SettingsLibrary.ArtistSortDescending = reversed
                    listState.requestScrollToItem(0)
                },
                onDismiss = { showSort.value = false }
            )
        }
        if (librarySongs.isEmpty()) {
            val message =
                stringResource(
                    id = R.string.tip_no_song
                )
            Title(
                title = stringResource(id = R.string.page_library_artists), onBack = onBack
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
            val mode = ArtistSort.entries.getOrElse(sortMode) { ArtistSort.NAME }
            val ordered = rememberCatalogRows(
                librarySongs, mode, descending, LibraryIndexCache.peekArtistIndex(librarySongs)
            ) { LibraryIndexCache.getOrComputeArtistIndex(librarySongs) }
            val list = rememberLibrarySearch(ordered, searchText) { entry, query ->
                query.isBlank() || entry.name.contains(query, ignoreCase = true)
            }

            val showIndexBar = searchText.value.isBlank() && list.size >= 24 && mode == ArtistSort.NAME
            val indexSections = remember(LibraryRef(list), showIndexBar) {
                if (!showIndexBar) emptyMap()
                else buildAlphabetIndexMap(list) { it.name }
            }

            Box(Modifier.fillMaxSize()) {
            Title(
                title = stringResource(id = R.string.page_library_artists), onBack = onBack,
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
                item("SearchField") {
                    val keyboardController = LocalSoftwareKeyboardController.current

                    SearchTextField(
                        text = searchText.value,
                        placeholder = stringResource(id = R.string.page_library_search_artists),
                        onValueChange = {
                            searchText.value = it
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 5.dp, bottom = 12.dp)
                            .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current),
                        onSearch = {
                            if (searchText.value.isNotEmpty()) {
                                keyboardController?.hide()
                            }
                        })
                }

                itemsIndexed(
                    list,
                    key = { _, artist -> "artist_${artist.name}" },
                    contentType = { _, _ -> "artist" }
                ) { index, artist ->
                    ArtistItem(entry = artist) {
                        artist.songs.firstOrNull()?.thumb?.let { uri ->
                            scope.launch { loadAlbumSample(context, uri) }
                        }
                        if (onOpenArtist != null) {
                            onOpenArtist(artist.name)
                        } else {
                            LibraryObject.setTargetArtistName(artist.name)
                            navController.toUI(UI.ArtistInfo)
                        }
                    }

                    if (index < list.lastIndex) LibraryDivider(start = 84.dp)
                }
            }
            if (showIndexBar) {
                AlphabetIndexBar(
                    sections = indexSections,
                    listState = listState,
                    headerItemCount = 2
                )
            }
            }
        }
    }
}

@Composable
private fun LazyItemScope.ArtistItem(
    modifier: Modifier = Modifier,
    entry: ArtistLibraryEntry,
    onClick: () -> Unit
) =
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(68.dp)
            .clickable(onClick = onClick)
            // 横屏挖孔让位：行内容缩进
            .padding(start = 20.dp, end = 20.dp + yos.music.player.ui.theme.LocalLandscapeEndInset.current),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val artistName = entry.name
        val songs = entry.songs
        val albumCount = entry.albumCount
        val context = LocalContext.current
        val thumb = songs.firstOrNull()?.thumb
        val request = remember(context, thumb) {
            ImageRequest.Builder(context)
                .data(thumb)
                .error(R.drawable.songcredits_monogram_person)
                .placeholder(R.drawable.songcredits_monogram_person)
                .fallback(R.drawable.songcredits_monogram_person)
                .allowHardware(true)
                .precision(Precision.INEXACT)
                .size(128)
                .build()
        }
        AsyncImage(
            model = request, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp).clip(CircleShape)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Text(
                text = artistName,
                fontSize = 17.sp, fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 20.sp
            )
            Text(
                text = stringResource(R.string.page_library_artist_counts, songs.size, albumCount),
                fontSize = 13.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        Icon(
            painter = painterResource(id = R.drawable.ic_action_next), contentDescription = null,
            modifier = Modifier
                .height(12.dp)
                .alpha(0.3f), tint = MaterialTheme.colorScheme.onBackground
        )
    }
