package yos.music.player.ui.pages.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.cormor.overscroll.core.OverscrollController
import com.cormor.overscroll.core.overScrollVertical
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassBox
import yos.music.liquidglass.LiquidGlassIconButton
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.liquidglass.LiquidGlassShadow
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.liquidglass.SmoothPillShape
import yos.music.liquidglass.liquidGlassProgressiveBlur
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.libraries.matchesSong
import yos.music.player.data.libraries.sortSongs
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.AlbumBarColors
import yos.music.player.rememberAlbumBarColors
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.TrackTransition
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.albums.AlbumActions
import yos.music.player.ui.pages.library.albums.AlbumBackdrop
import yos.music.player.ui.pages.library.albums.AlbumBlurSupported
import yos.music.player.ui.pages.library.albums.AlbumCoverLimit
import yos.music.player.ui.pages.library.albums.AlbumSample
import yos.music.player.ui.pages.library.albums.albumCoverSize
import yos.music.player.ui.pages.library.albums.albumHighlight
import yos.music.player.ui.pages.library.albums.albumInk
import yos.music.player.ui.pages.library.albums.albumTopBlurAlpha
import yos.music.player.ui.pages.library.albums.awaitAlbumSample
import yos.music.player.ui.pages.library.albums.legacyAlbumBlur
import yos.music.player.ui.pages.library.albums.loadAlbumSample
import yos.music.player.ui.pages.library.albums.rememberAlbumCommands
import yos.music.player.ui.pages.library.albums.sameQueueTracks
import yos.music.player.ui.pages.library.playlists.PlaylistCatalog
import yos.music.player.ui.pages.library.playlists.PlaylistCover
import yos.music.player.ui.pages.library.playlists.pickPlaylistCover
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.AlphabetIndexBar
import yos.music.player.ui.widgets.basic.FavoriteTrackStar
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.ui.widgets.basic.NowPlayingAudioBars
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.TitleSearchConfig
import yos.music.player.ui.widgets.basic.buildAlphabetIndexMap
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.prefetchLibraryThumbnail
import yos.music.player.ui.widgets.basic.rememberAlphabetIndexMap
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController

/** 各列表来源对应的独立排序偏好：互不共享，改一个不影响其它入口 */
private fun sortPrefOf(kind: LibraryListKind): Pair<Int, Boolean> = when (kind) {
    LibraryListKind.SONGS -> SettingsLibrary.SongSort to SettingsLibrary.EnableDescending
    LibraryListKind.PLAYLIST -> SettingsLibrary.PlaylistSongSort to SettingsLibrary.PlaylistSongDescending
    LibraryListKind.FOLDER -> SettingsLibrary.FolderSongSort to SettingsLibrary.FolderSongDescending
    LibraryListKind.RECENT_ADDED -> SettingsLibrary.RecentAddedSongSort to SettingsLibrary.RecentAddedSongDescending
    LibraryListKind.RECENT_PLAYED -> SettingsLibrary.RecentPlayedSongSort to SettingsLibrary.RecentPlayedSongDescending
    LibraryListKind.DOWNLOADS -> SettingsLibrary.DownloadsSongSort to SettingsLibrary.DownloadsSongDescending
    LibraryListKind.UNPLAYED -> SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal to true
    LibraryListKind.REPLAY_TOP -> SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to false
    LibraryListKind.CATEGORY -> SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal to false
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
        LibraryListKind.UNPLAYED, LibraryListKind.REPLAY_TOP, LibraryListKind.CATEGORY -> Unit
    }
}

private class PlaylistPage(
    val tracks: List<YosMediaItem>,
    val sortedSongs: List<YosMediaItem>,
    val cover: Uri?,
    val sample: AlbumSample?,
    val matchedQueue: List<YosMediaItem>?,
    val queueMatches: Boolean
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun NormalMusic(
    navController: NavController,
    allSongs: Boolean = false,
    onBack: (() -> Unit)? = null,
    animatedContentScope: AnimatedContentScope? = null,
    isActive: Boolean = true
) = Box(Modifier.fillMaxSize()) {
    val pageTitle = if (allSongs) stringResource(R.string.page_library_songs)
        else rememberSaveable { LibraryObject.getTargetListWithTitle().first }
    val listKindName = if (allSongs) {
        LibraryListKind.SONGS.name
    } else {
        rememberSaveable { LibraryObject.getTargetListKind().name }
    }
    val listKind = remember(listKindName) {
        LibraryListKind.entries.firstOrNull { it.name == listKindName } ?: LibraryListKind.SONGS
    }

    if (listKind == LibraryListKind.PLAYLIST) {
        PlaylistRoute(
            pageTitle = pageTitle,
            navController = navController,
            onBack = onBack,
            animatedContentScope = animatedContentScope,
            isActive = isActive
        )
        return@Box
    }

    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val currentList = when (listKind) {
        LibraryListKind.SONGS -> MusicLibrary.songs
        LibraryListKind.DOWNLOADS -> OfflineDownloadManager.offlineMediaItems.collectAsState().value
        else -> LibraryObject.getTargetListWithTitle().second
    }

    val searchText = remember("NormalMusic_searchText") { mutableStateOf("") }

    if (currentList.isEmpty()) {
        val message = if (listKind == LibraryListKind.DOWNLOADS) {
            "暂无离线歌曲"
        } else {
            stringResource(id = R.string.tip_no_song)
        }
        Title(
            title = pageTitle,
            onBack = onBack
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
        val isTransientSort = listKind == LibraryListKind.UNPLAYED ||
            listKind == LibraryListKind.REPLAY_TOP ||
            listKind == LibraryListKind.CATEGORY
        val defaultSort = sortPrefOf(listKind)
        val transientSortValue = rememberSaveable(listKind) { mutableStateOf(defaultSort.first) }
        val transientSortDescending = rememberSaveable(listKind) { mutableStateOf(defaultSort.second) }
        val sortValue = if (isTransientSort) transientSortValue.value else defaultSort.first
        val sortDescending = if (isTransientSort) transientSortDescending.value else defaultSort.second
        val displayedSongs = rememberDisplayedSongs(currentList, sortValue, sortDescending, searchText)
        val scope = rememberCoroutineScope()
        val showSortDialog = remember { mutableStateOf(false) }
        val sortAnchor = remember { mutableStateOf(Rect.Zero) }
        val sortMenuController = rememberFloatingPopupMenuController()
        val listState = rememberTransitionListState()
        val overscrollController = rememberOverscrollController()

        val sortOptions = remember(listKind) {
            buildList {
                if (listKind == LibraryListKind.RECENT_PLAYED) {
                    add(SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to "最近播放时间")
                } else if (listKind == LibraryListKind.DOWNLOADS) {
                    add(SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to "下载时间")
                } else if (listKind == LibraryListKind.REPLAY_TOP) {
                    add(SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to "榜单顺序")
                }
                add(SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal to "标题")
                add(SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal to "专辑")
                add(SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal to "艺术家")
                add(SettingsLibrary.SongSortEnum.MODIFIED_DATE.ordinal to "修改日期")
                add(SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal to "添加时间")
                add(SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal to "播放次数")
            }
        }

        PrefetchSongCovers(listState, overscrollController, displayedSongs)

        val showIndexBar = searchText.value.isBlank() &&
            displayedSongs.size >= 24 &&
            (sortValue == SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal ||
                sortValue == SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal ||
                sortValue == SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal)
        val indexSections = rememberAlphabetIndexMap(
            items = displayedSongs,
            enabled = showIndexBar,
            keySalt = sortValue
        ) { song ->
            when (sortValue) {
                SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal -> song.artists
                SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal -> song.album
                else -> song.title
            }
        }
        val songSearchPlaceholder = stringResource(id = R.string.page_library_search_songs)
        Title(
            state = listState,
            showLargeTitle = true,
            overscrollController = overscrollController,
            title = pageTitle, onBack = onBack,
            searchConfig = TitleSearchConfig(
                query = searchText.value,
                onQueryChange = { searchText.value = it },
                placeholder = songSearchPlaceholder
            ),
            rightBarIcon = {
                TitleBarIcon(
                    modifier = Modifier.floatingPopupMenuTrigger(
                        controller = sortMenuController,
                        isOpen = { showSortDialog.value },
                        onAnchorBounds = { sortAnchor.value = it },
                        onOpen = { showSortDialog.value = true },
                        useInitialPass = true
                    ),
                    icon = Icons.AutoMirrored.Rounded.Sort,
                    onBack = { showSortDialog.value = true }
                )
            }
        ) {
            item("Options") {
                LibraryPlaybackActions(
                    enabled = displayedSongs.isNotEmpty() || (searchText.value.isEmpty() && currentList.isNotEmpty()),
                    onPlay = {
                        val targets = displayedSongs.ifEmpty { currentList }
                        targets.firstOrNull()?.let { first ->
                            scope.launch(Dispatchers.IO) {
                                MediaController.prepare(first, targets, queueIndex = 0)
                            }
                        }
                    },
                    onShuffle = {
                        val targets = displayedSongs.ifEmpty { currentList }
                        scope.launch(Dispatchers.IO) { shuffleLibrarySongs(targets) }
                    }
                )
            }

            itemsIndexed(
                displayedSongs,
                contentType = { _, _ -> "song" },
                key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "music"}" }
            ) { index, music ->
                MusicList(
                    music,
                    navController,
                    showRemoveFromPlaylist = false,
                    isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                ) {
                    scope.launch(Dispatchers.IO) {
                        MediaController.prepare(music, displayedSongs, queueIndex = index)
                    }
                }

                if (index < displayedSongs.lastIndex) LibraryDivider(start = 82.dp)
            }
        }
        if (showIndexBar) {
            AlphabetIndexBar(
                sections = indexSections,
                listState = listState,
                headerItemCount = if (isLandscape()) 1 else 2
            )
        }

        if (showSortDialog.value) {
            LibrarySortDialog(
                options = sortOptions.map { it.second },
                selected = sortOptions.indexOfFirst { it.first == sortValue },
                descending = sortDescending,
                anchorBounds = sortAnchor.value,
                controller = sortMenuController,
                onSelect = { index, descending ->
                    val selectedSort = sortOptions[index].first
                    if (isTransientSort) {
                        transientSortValue.value = selectedSort
                        transientSortDescending.value = descending
                    } else {
                        setSortPrefOf(listKind, selectedSort, descending)
                    }
                },
                onDismiss = { showSortDialog.value = false }
            )
        }
    }
}

private val FavoriteLightSurface = Color(0xFFFFF0F3)
private val FavoriteDarkSurface = Color(0xFF240911)
private val FavoriteHeroTop = Color(0xFFFF2D55)
private val FavoriteHeroMid = Color(0xFFD91B4A)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun PlaylistRoute(
    pageTitle: String,
    navController: NavController,
    onBack: (() -> Unit)?,
    animatedContentScope: AnimatedContentScope?,
    isActive: Boolean
) {
    val playlistId = rememberSaveable { LibraryObject.getTargetPlaylistId().orEmpty() }.ifEmpty { null }
    val barColors = rememberAlbumBarColors(
        animatedContentScope, isActive, onBack != null && isLandscape(), navController
    )
    val playlists = LibraryRef(PlayListLibrary.playList)
    val source = LibraryRef(MusicLibrary.songs)
    val favorites = LibraryRef(FavPlayListLibrary.favPlayList)
    val (sortValue, sortDescending) = sortPrefOf(LibraryListKind.PLAYLIST)
    val sortMode = SettingsLibrary.SongSortEnum.entries.getOrElse(sortValue) {
        SettingsLibrary.SongSortEnum.MUSIC_TITLE
    }
    val countVersion = if (sortMode == SettingsLibrary.SongSortEnum.PLAY_COUNT) MusicLibrary.playCountVersion else 0L
    val context = LocalContext.current.applicationContext

    // Load tracks, sort order, cover, queue match, and palette together so the action bar never flashes.
    val page by key(playlistId) {
        produceState<PlaylistPage?>(null, playlists, source, favorites, sortValue, sortDescending, countVersion) {
            val prepared = withContext(Dispatchers.Default) {
                val rawTracks = if (playlistId == null) favorites.source else {
                    val target = playlists.source.firstOrNull { it.listID == playlistId }
                    if (target == null || target.songDataList.isEmpty()) emptyList()
                    else PlaylistCatalog(source.source).tracks(target)
                }
                val ordered = if (rawTracks.isEmpty()) emptyList() else {
                    LibraryIndexCache.peekSortedSongs(rawTracks, sortValue, sortDescending, countVersion) ?: run {
                        val counts = if (sortMode == SettingsLibrary.SongSortEnum.PLAY_COUNT) {
                            MusicLibrary.getPlayCountSnapshot()
                        } else emptyMap()
                        sortSongs(rawTracks, sortMode, sortDescending, counts).also {
                            LibraryIndexCache.putSortedSongs(rawTracks, sortValue, sortDescending, it, countVersion)
                        }
                    }
                }
                val bestCover = if (playlistId == null) null else pickPlaylistCover(rawTracks)
                val activeQueue = MediaController.playingMusicList.value
                val queueMatches = !MediaController.wanderMode.value && activeQueue != null &&
                    sameQueueTracks(ordered, activeQueue)
                PlaylistPage(rawTracks, ordered, bestCover, null, activeQueue, queueMatches)
            }
            val sample = if (playlistId != null && prepared.cover != null) {
                awaitAlbumSample(onSlowCover = {
                    if (value == null) value = prepared
                }) { loadAlbumSample(context, prepared.cover) }
            } else null
            value = PlaylistPage(
                prepared.tracks, prepared.sortedSongs, prepared.cover, sample,
                prepared.matchedQueue, prepared.queueMatches
            )
        }
    }

    val current = page ?: return
    if (current.tracks.isEmpty()) {
        val message = stringResource(id = R.string.tip_no_song)
        Title(title = pageTitle, onBack = onBack) {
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
        return
    }

    val searchText = remember("NormalMusic_searchText") { mutableStateOf("") }
    val displayedSongs = rememberLibrarySearch(current.sortedSongs, searchText, ::matchesSong)
    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val showSortDialog = remember { mutableStateOf(false) }
    val sortAnchor = remember { mutableStateOf(Rect.Zero) }
    val sortMenuController = rememberFloatingPopupMenuController()
    val listState = rememberTransitionListState()
    val overscrollController = rememberOverscrollController()
    val sortOptions = remember {
        listOf(
            SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal to "标题",
            SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal to "专辑",
            SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal to "艺术家",
            SettingsLibrary.SongSortEnum.MODIFIED_DATE.ordinal to "修改日期",
            SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal to "添加时间",
            SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal to "播放次数"
        )
    }

    PrefetchSongCovers(listState, overscrollController, displayedSongs)

    val usePrecomputed = displayedSongs === current.sortedSongs
    ImmersivePlaylistScreen(
        pageTitle = pageTitle,
        playlistId = playlistId,
        totalSongs = current.tracks,
        displayedSongs = displayedSongs,
        cover = current.cover,
        sample = current.sample,
        barColors = barColors,
        precomputedQueue = if (usePrecomputed) current.matchedQueue else null,
        precomputedQueueMatch = if (usePrecomputed) current.queueMatches else null,
        completedUris = completedUris,
        sortValue = sortValue,
        searchText = searchText,
        listState = listState,
        overscrollController = overscrollController,
        sortAnchor = sortAnchor,
        sortMenuController = sortMenuController,
        onOpenSort = { showSortDialog.value = true },
        isSortOpen = { showSortDialog.value },
        onBack = onBack,
        navController = navController
    )

    if (showSortDialog.value) {
        LibrarySortDialog(
            options = sortOptions.map { it.second },
            selected = sortOptions.indexOfFirst { it.first == sortValue },
            descending = sortDescending,
            anchorBounds = sortAnchor.value,
            controller = sortMenuController,
            onSelect = { index, descending ->
                setSortPrefOf(LibraryListKind.PLAYLIST, sortOptions[index].first, descending)
            },
            onDismiss = { showSortDialog.value = false }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImmersivePlaylistScreen(
    pageTitle: String,
    playlistId: String?,
    totalSongs: List<YosMediaItem>,
    displayedSongs: List<YosMediaItem>,
    cover: Uri?,
    sample: AlbumSample?,
    barColors: AlbumBarColors,
    precomputedQueue: List<YosMediaItem>?,
    precomputedQueueMatch: Boolean?,
    completedUris: Set<String>,
    sortValue: Int,
    searchText: MutableState<String>,
    listState: LazyListState,
    overscrollController: OverscrollController,
    sortAnchor: MutableState<Rect>,
    sortMenuController: yos.music.player.ui.widgets.basic.FloatingPopupMenuController,
    onOpenSort: () -> Unit,
    isSortOpen: () -> Boolean,
    onBack: (() -> Unit)?,
    navController: NavController
) {
    val isFavorite = playlistId == null
    val wide = isLandscape()
    val safeEnd = LocalLandscapeEndInset.current
    val dark = isFlamingoInDarkMode()
    val targetSurface = when {
        isFavorite -> if (dark) FavoriteDarkSurface else FavoriteLightSurface
        dark -> sample?.colors?.dark ?: Color(0xFF101014)
        else -> sample?.colors?.light ?: Color(0xFFF8F7F9)
    }
    val surface by key(dark) {
        animateColorAsState(targetSurface, animationSpec = tween(200), label = "PlaylistSurface")
    }
    val density = LocalDensity.current
    val ink = surface.albumInk()
    val darkSurface = ink == Color.White
    val accent = MaterialTheme.colorScheme.primary
    val highlight = remember(surface, accent) { surface.albumHighlight(accent) }
    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationOnPage = !wide || WindowInsets.navigationBars.getRight(density, LayoutDirection.Ltr) > 0
    val readyFlag = isFavorite || cover == null || sample != null
    val readiness = animateFloatAsState(if (readyFlag) 1f else 0f, tween(200), label = "PlaylistBarReadiness")
    if (navigationOnPage && readyFlag) {
        DisposableEffect(barColors, targetSurface, readiness) {
            barColors.surface = targetSurface
            barColors.readiness = readiness
            onDispose {
                barColors.surface = null
                barColors.readiness = null
            }
        }
    }

    val mode = SettingsLibrary.liquidGlassRenderMode
    val glass = mode.isLiquidGlass
    val effects = mode != LiquidGlassRenderMode.OFF
    val blur = AlbumBlurSupported && effects
    val hasCoverBackdrop = !wide && !isFavorite && cover != null
    val extend = effects && (AlbumBlurSupported || sample?.legacy != null)

    if (hasCoverBackdrop && statusInset > 0.dp && sample != null) {
        val middle = with(density) { statusInset.toPx() / 2f }
        val limit = with(density) { AlbumCoverLimit.toPx() }
        LaunchedEffect(listState, barColors, sample, limit, middle, darkSurface, extend) {
            try {
                snapshotFlow {
                    val height = minOf(listState.layoutInfo.viewportSize.width.toFloat(), limit)
                    if (height <= 0 || listState.firstVisibleItemIndex != 0) null
                    else sample!!.iconBand((listState.firstVisibleItemScrollOffset + middle) / height, extend)
                }.collect { band ->
                    barColors.darkStatusIcons = band?.let { sample!!.darkIcons(it, barColors.darkStatusIcons) } ?: !darkSurface
                }
            } finally {
                barColors.darkStatusIcons = null
            }
        }
    }

    val topHeight = statusInset + 68.dp
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val backdrop = rememberLiquidGlassBackdropState(
        compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
    )
    val commands = rememberAlbumCommands(displayedSongs, downloadTitle = "下载歌单")
    val totalMinutes = remember(totalSongs) { totalSongs.sumOf { it.duration } / 60000 }
    val dividerColor = ink.copy(alpha = if (darkSurface) 0.14f else 0.10f)
    val resolvedBack: () -> Unit = onBack ?: { navController.safePopBackStack() }
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    var showSearch by rememberSaveable { mutableStateOf(false) }

    val showIndexBar = !showSearch && searchText.value.isBlank() &&
        displayedSongs.size >= 24 &&
        (sortValue == SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal ||
            sortValue == SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal ||
            sortValue == SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal)
    val indexSections = rememberAlphabetIndexMap(
        items = displayedSongs,
        enabled = showIndexBar,
        keySalt = sortValue
    ) { song ->
        when (sortValue) {
            SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal -> song.artists
            SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal -> song.album
            else -> song.title
        }
    }
    val hasTopArtworkBackdrop = hasCoverBackdrop || (isFavorite && !wide)
    val needsLiveTopBackdrop by remember(listState, glass, blur, hasTopArtworkBackdrop) {
        derivedStateOf {
            (glass || blur) && (hasTopArtworkBackdrop || listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
        }
    }

    CompositionLocalProvider(LocalContentColor provides ink) {
        Box(
            Modifier.fillMaxSize()
                .then(if (safeEnd > 0.dp) Modifier.background(surface) else Modifier)
                .padding(end = safeEnd)
        ) {
            Box(
                Modifier.fillMaxSize().clipToBounds().then(
                    if (glass || blur) Modifier.liquidGlassSource(
                        backdrop,
                        enabled = needsLiveTopBackdrop,
                        maxCaptureHeight = topHeight + 48.dp
                    ) else Modifier
                ).background(surface)
            ) {
                if (hasCoverBackdrop) {
                    val coverModifier = if (effects && !AlbumBlurSupported) {
                        Modifier.legacyAlbumBlur(sample?.legacy, {
                            if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else Int.MAX_VALUE
                        }, topHeight)
                    } else Modifier
                    AlbumBackdrop(listState, cover, surface, sample, extend, coverModifier)
                } else if (isFavorite && !wide) {
                    val favBackdrop = remember(surface) {
                        Brush.verticalGradient(
                            0f to FavoriteHeroTop,
                            0.42f to FavoriteHeroMid.copy(alpha = 0.72f),
                            0.80f to surface.copy(alpha = 0.25f),
                            1f to surface
                        )
                    }
                    Spacer(
                        Modifier.fillMaxWidth().height(340.dp).graphicsLayer {
                            translationY = if (listState.firstVisibleItemIndex == 0) {
                                -listState.firstVisibleItemScrollOffset * 0.55f
                            } else -2000f
                        }.background(favBackdrop)
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().overScrollVertical(controller = overscrollController),
                    flingBehavior = rememberOverscrollFlingBehavior(controller = overscrollController) { listState },
                    contentPadding = PaddingValues(bottom = bottom + if (wide) 88.dp else 152.dp)
                ) {
                    item("playlistHero") {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when {
                                hasCoverBackdrop -> Spacer(Modifier.albumCoverSize())
                                isFavorite && !wide -> {
                                    Spacer(Modifier.height(statusInset + 72.dp))
                                    Box(
                                        Modifier
                                            .size(148.dp)
                                            .clip(YosRoundedCornerShape(28.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(Color(0xFFFF2D55), Color(0xFFFF6482)),
                                                    start = Offset.Zero,
                                                    end = Offset.Infinite
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Star,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(78.dp)
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                }
                                else -> {
                                    Spacer(Modifier.height(statusInset + 72.dp))
                                    PlaylistCover(cover, if (wide) 124.dp else 156.dp, favorite = isFavorite)
                                    Spacer(Modifier.height(10.dp))
                                }
                            }
                            Text(
                                text = pageTitle,
                                color = ink,
                                fontSize = 26.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp)
                            )
                            Text(
                                text = stringResource(R.string.page_library_album_info_others, totalSongs.size, totalMinutes),
                                fontSize = 14.sp,
                                color = ink.copy(alpha = 0.7f),
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }

                    item("playlistActions") {
                        AlbumActions(
                            commands = commands,
                            foreground = ink,
                            surface = surface,
                            modifier = Modifier.padding(top = 18.dp, bottom = 20.dp),
                            precomputedQueue = precomputedQueue,
                            precomputedQueueMatch = precomputedQueueMatch
                        )
                    }

                    itemsIndexed(
                        displayedSongs,
                        contentType = { _, _ -> "playlist_track" },
                        key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "pl_song"}" }
                    ) { index, music ->
                        val isPlaying by remember(music.uri) {
                            derivedStateOf { music.uri != null && MediaController.musicPlaying.value?.uri == music.uri }
                        }
                        val downloaded = music.serverId != null && music.uri?.toString() in completedUris
                        val subtitle = remember(music.artists, music.album) {
                            listOfNotNull(
                                music.artistsName ?: defaultArtistsName,
                                music.album?.takeIf { it.isNotBlank() }
                            ).joinToString(" · ")
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clickable {
                                    scope.launch(Dispatchers.IO) {
                                        MediaController.prepare(music, displayedSongs, queueIndex = index)
                                    }
                                }
                                .padding(start = 6.dp, end = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FavoriteTrackStar(
                                isFavorite = FavPlayListLibrary.isFavorite(music),
                                tint = ink.copy(alpha = 0.68f)
                            )
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                ShadowImageWithCache(
                                    dataLambda = { music.thumb },
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    cornerRadius = 10.dp,
                                    shadowAlpha = 0f,
                                    imageQuality = ImageQuality.LOW
                                )
                                if (isPlaying) {
                                    Box(
                                        Modifier
                                            .matchParentSize()
                                            .clip(YosRoundedCornerShape(10.dp))
                                            .background(Color.Black.copy(alpha = 0.42f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        NowPlayingAudioBars(
                                            isActivelyPlaying = MediaViewModelObject.isPlaying.value,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
                                Text(
                                    text = music.title ?: defaultTitle,
                                    color = if (isPlaying) highlight else ink,
                                    fontSize = 16.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                                    modifier = if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE) else Modifier
                                )
                                if (subtitle.isNotEmpty()) {
                                    Text(
                                        text = subtitle,
                                        color = ink.copy(alpha = 0.66f),
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (downloaded) OfflineDownloadedBadge(Modifier.padding(start = 6.dp, end = 2.dp))
                            SongMenuIcon(
                                music = music,
                                navController = navController,
                                showRemoveFromPlaylist = playlistId != null,
                                forceDarkMenu = darkSurface
                            )
                        }
                        if (index < displayedSongs.lastIndex) {
                            Spacer(
                                Modifier.fillMaxWidth().padding(start = 80.dp, end = 20.dp)
                                    .height(0.5.dp).background(dividerColor)
                            )
                        }
                    }
                }
            }

            if (showIndexBar) {
                AlphabetIndexBar(
                    sections = indexSections,
                    listState = listState,
                    headerItemCount = 2
                )
            }

            val opacity = remember(listState, density, topHeight) {
                val reveal = with(density) { topHeight.toPx() }
                derivedStateOf {
                    if (listState.firstVisibleItemIndex == 0)
                        albumTopBlurAlpha(listState.firstVisibleItemScrollOffset, reveal) else 1f
                }
            }
            val showBlur by remember(opacity) { derivedStateOf { opacity.value > 0f } }
            if (blur) {
                Spacer(
                    Modifier.fillMaxWidth().height(topHeight)
                        .graphicsLayer {
                            clip = true
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            alpha = opacity.value
                        }
                        .liquidGlassProgressiveBlur(
                            backdrop = backdrop,
                            maxBlurDp = 15f,
                            curveExponent = 1.24f,
                            enabledOverride = true,
                            progressProvider = { if (showBlur) 1f else 0f }
                        )
                )
            }
            Spacer(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp + bottom)
                    .drawWithCache {
                        val shade = Brush.verticalGradient(
                            0f to surface.copy(alpha = 0f),
                            0.66f to surface.copy(alpha = 0.48f),
                            1f to surface
                        )
                        onDrawBehind { drawRect(shade) }
                    }
            )
            PlaylistTopBar(
                dark = darkSurface,
                ink = ink,
                backdrop = backdrop.takeIf { glass && needsLiveTopBackdrop },
                showSearch = showSearch,
                query = searchText.value,
                placeholder = stringResource(id = R.string.page_library_search_songs),
                onQueryChange = { searchText.value = it },
                onOpenSearch = { showSearch = true },
                onCloseSearch = {
                    showSearch = false
                    searchText.value = ""
                    keyboardController?.hide()
                },
                sortAnchor = sortAnchor,
                sortMenuController = sortMenuController,
                isSortOpen = isSortOpen,
                onOpenSort = onOpenSort,
                onBack = resolvedBack
            )
        }
    }
}

@Composable
private fun PlaylistTopBar(
    dark: Boolean,
    ink: Color,
    backdrop: LiquidGlassBackdropState?,
    showSearch: Boolean,
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    sortAnchor: MutableState<Rect>,
    sortMenuController: yos.music.player.ui.widgets.basic.FloatingPopupMenuController,
    isSortOpen: () -> Boolean,
    onOpenSort: () -> Unit,
    onBack: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    BackHandler(enabled = showSearch, onBack = onCloseSearch)

    val expandProgress by animateFloatAsState(
        targetValue = if (showSearch) 1f else 0f,
        animationSpec = if (showSearch) {
            tween(durationMillis = 300, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
        } else {
            tween(durationMillis = 230, easing = FastOutSlowInEasing)
        },
        label = "PlaylistSearchExpand"
    )
    val searchActive = showSearch || expandProgress > 0.001f
    val normalAlpha = (1f - expandProgress * 2.4f).coerceIn(0f, 1f)
    val style = LiquidGlassStyle.regular(dark, if (dark) Color(0xFF28282B) else Color.White)
    TrackTransition { expandProgress > 0.001f && expandProgress < 0.999f }

    Box(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).height(56.dp),
        contentAlignment = Alignment.Center
    ) {
        if (!searchActive) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LiquidGlassIconButton(
                    onClick = onBack,
                    backdrop = backdrop,
                    isDark = dark,
                    size = 46.dp,
                    styleOverride = style
                ) {
                    Icon(Icons.Rounded.ArrowBackIosNew, "返回", Modifier.size(23.dp), tint = ink)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LiquidGlassIconButton(onOpenSearch, backdrop, dark, size = 46.dp, styleOverride = style) {
                        Icon(Icons.Rounded.Search, "搜索", Modifier.size(22.dp), tint = ink)
                    }
                    LiquidGlassIconButton(
                        onClick = onOpenSort,
                        backdrop = backdrop,
                        isDark = dark,
                        modifier = Modifier.floatingPopupMenuTrigger(
                            controller = sortMenuController,
                            isOpen = isSortOpen,
                            onAnchorBounds = { sortAnchor.value = it },
                            onOpen = onOpenSort,
                            useInitialPass = true
                        ),
                        size = 46.dp,
                        styleOverride = style
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, "排序", Modifier.size(23.dp), tint = ink)
                    }
                }
            }
        } else if (normalAlpha > 0.01f) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                LiquidGlassIconButton(
                    onClick = onBack,
                    backdrop = backdrop,
                    isDark = dark,
                    enabled = false,
                    shadowsOverride = emptyList(),
                    size = 46.dp,
                    styleOverride = style,
                    modifier = Modifier.graphicsLayer {
                        val s = 0.72f + 0.28f * normalAlpha
                        scaleX = s
                        scaleY = s
                    }
                ) {
                    Icon(
                        Icons.Rounded.ArrowBackIosNew,
                        "返回",
                        Modifier.size(23.dp).graphicsLayer { alpha = normalAlpha },
                        tint = ink
                    )
                }
            }
        }

        if (searchActive) {
            LaunchedEffect(showSearch) {
                if (showSearch) {
                    withFrameNanos { }
                    runCatching { focusRequester.requestFocus() }
                    keyboardController?.show()
                }
            }
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterEnd
            ) {
                val p = expandProgress.coerceIn(0f, 1f)
                val closeSlot = 56.dp
                val maxPillWidth = (maxWidth - closeSlot).coerceAtLeast(46.dp)
                val pillWidth = lerp(46.dp, maxPillWidth, p)
                val fieldAlpha = ((p - 0.14f) / 0.66f).coerceIn(0f, 1f)
                val iconStartPad = lerp(13.dp, 14.dp, p)
                val closeIconP = ((p - 0.15f) / 0.85f).coerceIn(0f, 1f)
                LiquidGlassBox(
                    backdrop = backdrop,
                    style = style,
                    shape = SmoothPillShape,
                    shadows = LiquidGlassShadow.barButtonShadows(dark),
                    pressGlow = false,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = closeSlot)
                        .width(pillWidth)
                        .height(46.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(start = iconStartPad, end = if (p > 0.25f) 14.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = ink.copy(alpha = 0.72f + 0.28f * (1f - p)),
                            modifier = Modifier.size(20.dp)
                        )
                        if (fieldAlpha > 0.01f) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier.weight(1f).graphicsLayer { alpha = fieldAlpha },
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = placeholder,
                                        fontSize = 15.sp,
                                        color = ink.copy(alpha = 0.55f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = onQueryChange,
                                    singleLine = true,
                                    textStyle = TextStyle(color = ink, fontSize = 15.sp),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                                )
                            }
                            if (query.isNotEmpty() && fieldAlpha > 0.2f) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Cancel,
                                    contentDescription = "清除",
                                    tint = ink.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .clickable { onQueryChange("") }
                                )
                            }
                        }
                    }
                }
                LiquidGlassIconButton(
                    onClick = onCloseSearch,
                    backdrop = backdrop,
                    isDark = dark,
                    size = 46.dp,
                    styleOverride = style,
                    modifier = Modifier.align(Alignment.CenterEnd)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭搜索",
                        tint = ink,
                        modifier = Modifier.size(22.dp).graphicsLayer {
                            alpha = closeIconP
                            val s = 0.65f + 0.35f * closeIconP
                            scaleX = s
                            scaleY = s
                            rotationZ = (1f - closeIconP) * -90f
                        }
                    )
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
                    prefetchLibraryThumbnail(context, thumb, ImageQuality.LOW)
                }
            }
        }
    }
}
