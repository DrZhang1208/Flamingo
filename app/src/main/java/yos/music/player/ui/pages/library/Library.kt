package yos.music.player.ui.pages.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary.songs
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.MusicSectionTitle
import yos.music.player.ui.pages.library.albums.AlbumInfo
import yos.music.player.ui.pages.library.albums.LocalAlbums
import yos.music.player.ui.pages.library.artists.ArtistInfo
import yos.music.player.ui.pages.library.artists.LocalArtists
import yos.music.player.ui.pages.library.playlists.PlayLists
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.LandscapeContentPaneWeight
import yos.music.player.ui.widgets.basic.LandscapeMenuPaneWeight
import yos.music.player.ui.widgets.basic.LocalPageContainerColor
import yos.music.player.ui.widgets.basic.PaneDivider
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title
import androidx.compose.animation.ExperimentalSharedTransitionApi
import java.lang.ref.WeakReference

/** 横屏右栏导航栈的层级：分类列表在栈底，详情页压栈、右栏内切换 */
/** 横屏从整页路由进入分栏时的初始分栏（用于路由→分栏形态映射） */
enum class LibrarySectionPane { Playlists, Artists, Albums, Songs, Downloads }

private sealed interface LibraryPane {
    data object Playlists : LibraryPane
    data object Artists : LibraryPane
    data object Albums : LibraryPane
    data object Songs : LibraryPane
    data object Downloads : LibraryPane
    data class PlaylistSongs(val title: String, val id: String?) : LibraryPane
    data class Artist(val name: String) : LibraryPane
    data class Album(val name: String) : LibraryPane
}

@Composable
fun Library(
    navController: NavController,
    initialPane: LibrarySectionPane = LibrarySectionPane.Songs,
    // 从专辑/艺人/歌单整页路由进入时的详情名（压在初始分栏之上）
    initialDetail: String? = null,
    isActive: Boolean = true
) {
    // 窗口切换时保留分栏历史，不改写竖屏各路由的目标。
    val stack = remember(initialPane, initialDetail) {
        mutableStateListOf(
            when (initialPane) {
                LibrarySectionPane.Playlists -> LibraryPane.Playlists
                LibrarySectionPane.Artists -> LibraryPane.Artists
                LibrarySectionPane.Albums -> LibraryPane.Albums
                LibrarySectionPane.Songs -> LibraryPane.Songs
                LibrarySectionPane.Downloads -> LibraryPane.Downloads
            }
        ).also { st ->
            when (initialPane) {
                LibrarySectionPane.Artists -> initialDetail?.let { st.add(LibraryPane.Artist(it)) }
                LibrarySectionPane.Albums -> initialDetail?.let { st.add(LibraryPane.Album(it)) }
                LibrarySectionPane.Playlists -> initialDetail?.let { st.add(LibraryPane.PlaylistSongs(it, LibraryObject.getTargetPlaylistId())) }
                LibrarySectionPane.Songs, LibrarySectionPane.Downloads -> {}
            }
        }
    }

    if (isLandscape()) {
        LibraryLandscape(navController, stack, isActive)
    } else {
        LibraryPortrait(navController)
    }
}

private const val RecentAlbumLimit = 12

// Restore the list's previous height on the first frame after returning from an
// album. Do not pin a superseded library snapshot just to retain this preview.
private class RecentPreview(source: List<YosMediaItem>, val rows: List<YosMediaItem>) {
    val source = WeakReference(source)
}

private var recentPreview: RecentPreview? = null

// A short, stable top-K avoids grouping or sorting a large remote library just to
// fill the preview. MediaStore uses seconds, some network sources use milliseconds.
internal suspend fun recentLibraryAlbums(library: List<YosMediaItem>): List<YosMediaItem> {
    val context = currentCoroutineContext()
    val rows = ArrayList<YosMediaItem>(RecentAlbumLimit)
    val dates = LongArray(RecentAlbumLimit)
    for ((index, song) in library.withIndex()) {
        if (index % 1024 == 0) context.ensureActive()
        val raw = song.addDate?.takeIf { it > 0L } ?: 0L
        val timestamp = if (raw in 1L until 100_000_000_000L) raw * 1000L else raw
        if (rows.size == RecentAlbumLimit && timestamp <= dates.last()) continue
        val name = song.album ?: defaultAlbum
        val existing = rows.indexOfFirst { (it.album ?: defaultAlbum) == name }
        if (existing >= 0 && timestamp <= dates[existing]) continue
        val last = if (existing >= 0) existing else minOf(rows.size, RecentAlbumLimit - 1)
        if (last == rows.size) rows.add(song)
        var at = last
        while (at > 0 && dates[at - 1] < timestamp) {
            dates[at] = dates[at - 1]
            rows[at] = rows[at - 1]
            at--
        }
        dates[at] = timestamp
        rows[at] = song
    }
    return rows
}

@Composable
private fun LibraryPortrait(navController: NavController) {
    val library = songs
    val cached = recentPreview?.takeIf { it.source.get() === library }?.rows
    val recent by produceState(cached.orEmpty(), LibraryRef(library)) {
        value = cached ?: withContext(Dispatchers.Default) { recentLibraryAlbums(library) }
            .also { recentPreview = RecentPreview(library, it) }
    }
    Title(title = stringResource(R.string.page_library_title)) {
        item("Library") {
            Column(Modifier.fillMaxWidth()) {
                SmallLabelItem(painterResource(R.drawable.ic_library_link_icon_playlists),
                    stringResource(R.string.page_library_playlists)) { navController.toUI(UI.PlayLists) }
                LibraryDivider(start = 66.dp)
                SmallLabelItem(painterResource(R.drawable.ic_library_link_icon_artists),
                    stringResource(R.string.page_library_artists)) { navController.toUI(UI.LocalArtists) }
                LibraryDivider(start = 66.dp)
                SmallLabelItem(painterResource(R.drawable.ic_library_link_icon_album),
                    stringResource(R.string.page_library_albums)) { navController.toUI(UI.LocalAlbums) }
                LibraryDivider(start = 66.dp)
                val songsLabel = stringResource(R.string.page_library_songs)
                SmallLabelItem(painterResource(R.drawable.ic_library_link_icon_songs), songsLabel) {
                    LibraryObject.setTargetListWithTitle(songsLabel, library, LibraryListKind.SONGS)
                    navController.toUI(UI.NormalMusic)
                }
                LibraryDivider(start = 66.dp)
                val summary by OfflineDownloadManager.summary.collectAsState()
                SmallLabelItem(painterResource(R.drawable.ic_library_link_icon_downloads),
                    stringResource(R.string.page_library_downloads),
                    trailingText = if (summary.activeCount > 0) "${summary.activeCount} 首下载中" else null
                ) { navController.toUI(UI.Downloads) }
            }
        }
        if (recent.isNotEmpty() && library.isNotEmpty()) {
            item("recent_heading") {
                LibraryDivider(start = 20.dp)
                MusicSectionTitle(stringResource(R.string.home_quick_recent_added))
            }
            items((recent.size + 1) / 2, key = { "recent_row_$it" }, contentType = { "recent_albums" }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    repeat(2) { column ->
                        val track = recent.getOrNull(row * 2 + column)
                        if (track != null) {
                            val name = track.album ?: defaultAlbum
                            LibraryAlbumTile(name, track, Modifier.weight(1f)) {
                                LibraryObject.setTargetAlbumName(name)
                                navController.toUI(UI.AlbumInfo)
                            }
                        } else Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** 横屏：左列分类菜单（竖屏同款行 + 选中态），右栏为内容栈，
 *  点专辑/艺人/歌单在右栏内切换，各栏独立滚动互不带动 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LibraryLandscape(
    navController: NavController,
    stack: SnapshotStateList<LibraryPane>,
    isActive: Boolean
) {
    val downloadsTitle = stringResource(id = R.string.page_library_downloads)

    // 其他入口可能在分栏隐藏时切换全局歌单，不把新歌单挂到旧的详情下。
    val detail = stack.last()
    val targetChanged = detail is LibraryPane.PlaylistSongs &&
        (detail.title != LibraryObject.getTargetListWithTitle().first ||
            detail.id != LibraryObject.getTargetPlaylistId())
    if (targetChanged) {
        SideEffect {
            if (stack.last() == detail) stack.removeAt(stack.lastIndex)
        }
    }

    // 右栏切换方向：push（列表→详情/切分类）从右入，pop 从左入。
    // 不能用 indexOf 比较——pop 后旧页面已出栈会误判成前进方向
    var panePushing by remember { mutableStateOf(true) }
    val popWithDirection: () -> Unit = {
        panePushing = false
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
    BackHandler(enabled = isActive && stack.size > 1, onBack = popWithDirection)
    val select: (LibraryPane) -> Unit = { pane ->
        panePushing = true
        stack.clear()
        stack.add(pane)
    }
    val pushDetail: (LibraryPane) -> Unit = { pane ->
        panePushing = true
        stack.add(pane)
    }

    // 分栏：左栏与右栏都用原版 Title 顶栏样式（大标题随滚动收起、
    // 上滑出现顶栏并在顶栏显示标题），各栏独立滚动；竖线全高。
    // 页面底色与设置一致（secondary=浅灰/近黑），菜单卡保持默认白色容器
    val paneContainerColor = MaterialTheme.colorScheme.secondary
    CompositionLocalProvider(LocalPageContainerColor provides paneContainerColor) {
    Row(
        Modifier
            .fillMaxSize()
            .background(paneContainerColor)
    ) {
        Box(
            Modifier
                .weight(LandscapeMenuPaneWeight)
                .fillMaxHeight()
        ) {
            Title(
                title = stringResource(id = R.string.page_library_title)
            ) {
                item("library_menu") {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(6.dp))
                        // 与设置左列同款：圆角矩形分组卡内的菜单行（默认白底容器）
                        RoundColumn {
                            SmallLabelItem(
                                icon = painterResource(id = R.drawable.ic_library_link_icon_playlists),
                                label = stringResource(id = R.string.page_library_playlists),
                                selected = detail.matches(LibraryPane.Playlists)
                            ) { select(LibraryPane.Playlists) }

                            MenuRowDivider()

                            SmallLabelItem(
                                icon = painterResource(id = R.drawable.ic_library_link_icon_artists),
                                label = stringResource(id = R.string.page_library_artists),
                                selected = detail.matches(LibraryPane.Artists)
                            ) { select(LibraryPane.Artists) }

                            MenuRowDivider()

                            SmallLabelItem(
                                icon = painterResource(id = R.drawable.ic_library_link_icon_album),
                                label = stringResource(id = R.string.page_library_albums),
                                selected = detail.matches(LibraryPane.Albums)
                            ) { select(LibraryPane.Albums) }

                            MenuRowDivider()

                            SmallLabelItem(
                                icon = painterResource(id = R.drawable.ic_library_link_icon_songs),
                                label = stringResource(id = R.string.page_library_songs),
                                selected = detail.matches(LibraryPane.Songs)
                            ) { select(LibraryPane.Songs) }

                            MenuRowDivider()

                            val downloadSummary by OfflineDownloadManager.summary.collectAsState()
                            val badgeText = if (downloadSummary.activeCount > 0) {
                                "${downloadSummary.activeCount} 首下载中"
                            } else null
                            SmallLabelItem(
                                icon = painterResource(id = R.drawable.ic_library_link_icon_downloads),
                                label = downloadsTitle,
                                selected = detail.matches(LibraryPane.Downloads),
                                trailingText = badgeText
                            ) { select(LibraryPane.Downloads) }
                        }
                    }
                }
            }
        }
        PaneDivider()
        Box(
            Modifier
                .weight(LandscapeContentPaneWeight)
                .fillMaxHeight()
        ) {
            AnimatedContent(
                targetState = if (targetChanged) LibraryPane.Playlists else detail,
                transitionSpec = {
                    if (panePushing) {
                        (slideInHorizontally(tween(220)) { it / 3 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(220)) { -it / 3 } + fadeOut(tween(160)))
                    } else {
                        (slideInHorizontally(tween(220)) { -it / 3 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(160)))
                    }
                },
                label = "library_pane"
            ) { pane ->
                when (pane) {
                    LibraryPane.Playlists -> PlayLists(
                        navController,
                        onOpenPlaylist = { title, id ->
                            pushDetail(LibraryPane.PlaylistSongs(title, id))
                        }
                    )
                    LibraryPane.Artists -> LocalArtists(
                        navController,
                        onOpenArtist = { name ->
                            pushDetail(LibraryPane.Artist(name))
                        }
                    )
                    LibraryPane.Albums -> LocalAlbums(
                        navController,
                        onOpenAlbum = { name ->
                            pushDetail(LibraryPane.Album(name))
                        }
                    )
                    LibraryPane.Songs -> NormalMusic(navController, allSongs = true)
                    LibraryPane.Downloads -> DownloadsPage(navController)
                    is LibraryPane.PlaylistSongs -> NormalMusic(
                        navController,
                        onBack = popWithDirection,
                        animatedContentScope = this,
                        isActive = isActive
                    )
                    is LibraryPane.Artist -> ArtistInfo(
                        navController,
                        animatedContentScope = this,
                        isActive = isActive,
                        paneArtistName = pane.name,
                        onBack = popWithDirection,
                        onOpenAlbum = { name ->
                            pushDetail(LibraryPane.Album(name))
                        }
                    )
                    is LibraryPane.Album -> AlbumInfo(
                        navController,
                        animatedContentScope = this,
                        isActive = isActive,
                        paneAlbumName = pane.name,
                        onBack = popWithDirection,
                        onOpenArtist = { name ->
                            pushDetail(LibraryPane.Artist(name))
                        }
                    )
                }
            }
        }
    }
    }
}

/** 左栏菜单行之间的分割线，与设置分组内分割线同款 */
@Composable
private fun MenuRowDivider() =
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 50.dp, end = 12.dp)
            .alpha(0.2f)
            .height(0.3.dp)
            .background(Color.Black withNight Color.White)
    )

/** 栈顶内容是否属于给定分类（含其详情层级），用于左栏菜单高亮联动 */
private fun LibraryPane.matches(section: LibraryPane): Boolean = when (section) {
    LibraryPane.Playlists -> this is LibraryPane.Playlists || this is LibraryPane.PlaylistSongs
    LibraryPane.Artists -> this is LibraryPane.Artists || this is LibraryPane.Artist
    LibraryPane.Albums -> this is LibraryPane.Albums || this is LibraryPane.Album
    LibraryPane.Songs -> this is LibraryPane.Songs
    LibraryPane.Downloads -> this is LibraryPane.Downloads
    else -> false
}
