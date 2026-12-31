package yos.music.player.ui.pages.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.normalizeGenres
import yos.music.player.code.utils.player.trackDecade
import yos.music.player.data.libraries.Folder
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.TitleSearchConfig
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import java.util.Locale

enum class LibraryCategory(
    val id: String,
    val label: String,
    val defaultHidden: Boolean
) {
    PLAYLISTS("playlists", "播放列表", false),
    ARTISTS("artists", "艺人", false),
    ALBUMS("albums", "专辑", false),
    SONGS("songs", "歌曲", false),
    GENRES("genres", "流派", false),
    DECADES("decades", "年代", false),
    FOLDERS("folders", "文件夹", false),
    DOWNLOADS("downloads", "离线音乐", false),
    COMPOSERS("composers", "作曲家", true),
    FAVORITES("favorites", "喜爱歌曲", true),
    RECENT_ADDED("recent_added", "最近添加", true)
}

internal fun LibraryCategory.icon(): ImageVector = when (this) {
    LibraryCategory.PLAYLISTS -> Icons.AutoMirrored.Rounded.QueueMusic
    LibraryCategory.ARTISTS -> Icons.Rounded.Person
    LibraryCategory.ALBUMS -> Icons.Rounded.Album
    LibraryCategory.SONGS -> Icons.Rounded.MusicNote
    LibraryCategory.GENRES -> Icons.Rounded.Style
    LibraryCategory.DECADES -> Icons.Rounded.CalendarMonth
    LibraryCategory.FOLDERS -> Icons.Rounded.Folder
    LibraryCategory.DOWNLOADS -> Icons.Rounded.DownloadForOffline
    LibraryCategory.COMPOSERS -> Icons.Rounded.EditNote
    LibraryCategory.FAVORITES -> Icons.Rounded.Star
    LibraryCategory.RECENT_ADDED -> Icons.Rounded.History
}

data class LibraryCategoryItem(
    val category: LibraryCategory,
    val visible: Boolean
)

internal fun resolveLibraryCategories(orderCsv: String, hiddenCsv: String): List<LibraryCategoryItem> {
    val byId = HashMap<String, LibraryCategory>(LibraryCategory.entries.size)
    for (cat in LibraryCategory.entries) byId[cat.id] = cat

    val ordered = ArrayList<LibraryCategory>(LibraryCategory.entries.size)
    val seen = HashSet<LibraryCategory>(LibraryCategory.entries.size)
    if (orderCsv.isNotBlank()) {
        for (raw in orderCsv.split(',')) {
            val cat = byId[raw.trim()] ?: continue
            if (seen.add(cat)) ordered.add(cat)
        }
    }
    for (cat in LibraryCategory.entries) {
        if (seen.add(cat)) ordered.add(cat)
    }

    val hiddenSet: Set<String> = if (hiddenCsv.isBlank()) {
        emptySet()
    } else {
        hiddenCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
    }

    val items = ordered.mapTo(ArrayList(ordered.size)) { cat ->
        LibraryCategoryItem(cat, cat.id !in hiddenSet)
    }
    if (items.none { it.visible }) {
        val songsIdx = items.indexOfFirst { it.category == LibraryCategory.SONGS }.coerceAtLeast(0)
        items[songsIdx] = items[songsIdx].copy(visible = true)
    }
    return items
}

internal fun serializeCategoryOrder(items: List<LibraryCategoryItem>): String =
    items.joinToString(",") { it.category.id }

internal fun serializeHiddenCategories(items: List<LibraryCategoryItem>): String =
    items.filter { !it.visible }.joinToString(",") { it.category.id }

internal data class CategorySongGroup(
    val name: String,
    val songs: List<YosMediaItem>,
    val albumCount: Int,
    val sortKey: Int = 0
)

internal enum class CategorySortMode { NAME, SONGS, ALBUMS }

private val ComposerSplitRegex = Regex("[/;,、|]+")

private fun sortCategoryGroups(
    groups: List<CategorySongGroup>,
    mode: CategorySortMode,
    descending: Boolean,
    useSortKeyForName: Boolean = false
): List<CategorySongGroup> {
    val comparator = when (mode) {
        CategorySortMode.NAME -> if (useSortKeyForName) {
            if (descending) compareByDescending<CategorySongGroup> { it.sortKey }.thenBy { it.name.lowercase(Locale.getDefault()) }
            else compareBy<CategorySongGroup> { if (it.sortKey < 0) Int.MAX_VALUE else it.sortKey }.thenBy { it.name.lowercase(Locale.getDefault()) }
        } else {
            if (descending) compareByDescending<CategorySongGroup> { it.name.lowercase(Locale.getDefault()) }
            else compareBy<CategorySongGroup> { it.name.lowercase(Locale.getDefault()) }
        }
        CategorySortMode.SONGS -> if (descending) {
            compareByDescending<CategorySongGroup> { it.songs.size }.thenBy { it.name.lowercase(Locale.getDefault()) }
        } else {
            compareBy<CategorySongGroup> { it.songs.size }.thenBy { it.name.lowercase(Locale.getDefault()) }
        }
        CategorySortMode.ALBUMS -> if (descending) {
            compareByDescending<CategorySongGroup> { it.albumCount }.thenByDescending { it.songs.size }.thenBy { it.name.lowercase(Locale.getDefault()) }
        } else {
            compareBy<CategorySongGroup> { it.albumCount }.thenBy { it.songs.size }.thenBy { it.name.lowercase(Locale.getDefault()) }
        }
    }
    return groups.sortedWith(comparator)
}

private class RawCategoryGroupsCache(
    val source: List<YosMediaItem>,
    val groups: List<CategorySongGroup>
)

@Volatile private var cachedRawGenres: RawCategoryGroupsCache? = null
@Volatile private var cachedRawDecades: RawCategoryGroupsCache? = null
@Volatile private var cachedRawComposers: RawCategoryGroupsCache? = null

internal fun peekGenreGroups(
    songs: List<YosMediaItem>,
    mode: CategorySortMode = CategorySortMode.NAME,
    descending: Boolean = false
): List<CategorySongGroup>? =
    cachedRawGenres?.takeIf { it.source === songs }?.groups?.let {
        sortCategoryGroups(it, mode, descending)
    }

internal fun peekDecadeGroups(
    songs: List<YosMediaItem>,
    mode: CategorySortMode = CategorySortMode.NAME,
    descending: Boolean = true
): List<CategorySongGroup>? =
    cachedRawDecades?.takeIf { it.source === songs }?.groups?.let {
        sortCategoryGroups(it, mode, descending, useSortKeyForName = true)
    }

internal fun peekComposerGroups(
    songs: List<YosMediaItem>,
    mode: CategorySortMode = CategorySortMode.NAME,
    descending: Boolean = false
): List<CategorySongGroup>? =
    cachedRawComposers?.takeIf { it.source === songs }?.groups?.let {
        sortCategoryGroups(it, mode, descending)
    }

internal fun buildGenreGroups(
    songs: List<YosMediaItem>,
    mode: CategorySortMode = CategorySortMode.NAME,
    descending: Boolean = false
): List<CategorySongGroup> {
    val raw = cachedRawGenres?.takeIf { it.source === songs }?.groups ?: run {
        val map = HashMap<String, Pair<String, MutableList<YosMediaItem>>>()
        for (song in songs) {
            val genres = normalizeGenres(song.genre)
            val labels = if (genres.isEmpty()) listOf("未分类") else genres
            for (label in labels) {
                val key = label.lowercase(Locale.getDefault())
                val pair = map[key] ?: (label to ArrayList<YosMediaItem>()).also { map[key] = it }
                pair.second.add(song)
            }
        }
        map.values.map { (name, list) ->
            val albums = list.mapTo(HashSet()) { it.album ?: defaultAlbum }.size
            CategorySongGroup(name = name, songs = list, albumCount = albums)
        }.also { cachedRawGenres = RawCategoryGroupsCache(songs, it) }
    }
    return sortCategoryGroups(raw, mode, descending)
}

internal fun buildDecadeGroups(
    songs: List<YosMediaItem>,
    mode: CategorySortMode = CategorySortMode.NAME,
    descending: Boolean = true
): List<CategorySongGroup> {
    val raw = cachedRawDecades?.takeIf { it.source === songs }?.groups ?: run {
        val map = HashMap<Int, MutableList<YosMediaItem>>()
        for (song in songs) {
            val decade = trackDecade(song.releaseYear, song.recordingYear) ?: -1
            val list = map[decade] ?: ArrayList<YosMediaItem>().also { map[decade] = it }
            list.add(song)
        }
        map.entries.map { (decade, list) ->
            val albums = list.mapTo(HashSet()) { it.album ?: defaultAlbum }.size
            val label = if (decade > 0) "$decade 年代" else "未知年代"
            CategorySongGroup(name = label, songs = list, albumCount = albums, sortKey = decade)
        }.also { cachedRawDecades = RawCategoryGroupsCache(songs, it) }
    }
    return sortCategoryGroups(raw, mode, descending, useSortKeyForName = true)
}

internal fun buildComposerGroups(
    songs: List<YosMediaItem>,
    mode: CategorySortMode = CategorySortMode.NAME,
    descending: Boolean = false
): List<CategorySongGroup> {
    val raw = cachedRawComposers?.takeIf { it.source === songs }?.groups ?: run {
        val map = HashMap<String, Pair<String, MutableList<YosMediaItem>>>()
        for (song in songs) {
            val rawName = song.composer?.trim().orEmpty()
            if (rawName.isEmpty()) continue
            val names = rawName.split(ComposerSplitRegex).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            for (name in names) {
                val key = name.lowercase(Locale.getDefault())
                val pair = map[key] ?: (name to ArrayList<YosMediaItem>()).also { map[key] = it }
                pair.second.add(song)
            }
        }
        map.values.map { (name, list) ->
            val albums = list.mapTo(HashSet()) { it.album ?: defaultAlbum }.size
            CategorySongGroup(name = name, songs = list, albumCount = albums)
        }.also { cachedRawComposers = RawCategoryGroupsCache(songs, it) }
    }
    return sortCategoryGroups(raw, mode, descending)
}

internal fun sortFolderList(
    folders: List<Folder>,
    sortBySongs: Boolean,
    descending: Boolean
): List<Folder> {
    val comparator = if (sortBySongs) {
        if (descending) compareByDescending<Folder> { it.songs.size }.thenBy { it.name.lowercase(Locale.getDefault()) }
        else compareBy<Folder> { it.songs.size }.thenBy { it.name.lowercase(Locale.getDefault()) }
    } else {
        if (descending) compareByDescending<Folder> { it.name.lowercase(Locale.getDefault()) }
        else compareBy<Folder> { it.name.lowercase(Locale.getDefault()) }
    }
    return folders.sortedWith(comparator)
}

@Composable
private fun CategoryGroupListPage(
    title: String,
    searchPlaceholder: String,
    sortOptions: List<String>,
    sortMode: Int,
    descending: Boolean,
    onSortChange: (Int, Boolean) -> Unit,
    emptyText: String,
    badgeIcon: ImageVector,
    groups: List<CategorySongGroup>,
    onBack: (() -> Unit)?,
    onOpenGroup: (CategorySongGroup) -> Unit
) {
    val listState = rememberTransitionListState()
    val searchText = remember(title) { mutableStateOf("") }
    val showSort = remember { mutableStateOf(false) }
    val sortAnchor = remember { mutableStateOf(Rect.Zero) }
    val sortMenuController = rememberFloatingPopupMenuController()

    val filtered = remember(groups, searchText.value) {
        val q = searchText.value.trim()
        if (q.isEmpty()) groups else groups.filter { it.name.contains(q, ignoreCase = true) }
    }

    if (showSort.value) {
        LibrarySortDialog(
            options = sortOptions,
            selected = sortMode.coerceIn(0, sortOptions.lastIndex),
            descending = descending,
            anchorBounds = sortAnchor.value,
            controller = sortMenuController,
            onSelect = { idx, reversed ->
                onSortChange(idx, reversed)
                listState.requestScrollToItem(0)
            },
            onDismiss = { showSort.value = false }
        )
    }

    Title(
        title = title,
        onBack = onBack,
        state = listState,
        searchConfig = if (groups.isNotEmpty()) {
            TitleSearchConfig(
                query = searchText.value,
                onQueryChange = { searchText.value = it },
                placeholder = searchPlaceholder
            )
        } else null,
        rightBarIcon = if (groups.isNotEmpty()) {
            {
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
        } else null
    ) {
        if (groups.isEmpty()) {
            item("empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text(emptyText, fontSize = 17.sp, modifier = Modifier.alpha(0.6f))
                }
            }
        } else {
            itemsIndexed(
                filtered,
                key = { _, g -> g.name },
                contentType = { _, _ -> "category_group" }
            ) { index, group ->
                val thumb = group.songs.firstOrNull { it.thumb != null }?.thumb
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clickable { onOpenGroup(group) }
                        .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (thumb != null) {
                        ShadowImageWithCache(
                            dataLambda = { thumb },
                            contentDescription = null,
                            modifier = Modifier.size(50.dp),
                            cornerRadius = 10.dp,
                            shadowAlpha = 0f,
                            imageQuality = ImageQuality.LOW
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(YosRoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) withNight MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(badgeIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = group.name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${group.songs.size} 首歌曲 · ${group.albumCount} 张专辑",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_action_next),
                        contentDescription = null,
                        modifier = Modifier.height(12.dp).alpha(0.3f),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                if (index < filtered.lastIndex) LibraryDivider(start = 82.dp)
            }
        }
    }
}

@Composable
fun LocalGenres(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    onOpenCategorySongs: ((String) -> Unit)? = null
) {
    val songs = MusicLibrary.songs
    val sortMode = SettingsLibrary.GenreSortMode
    val descending = SettingsLibrary.GenreSortDescending
    val mode = CategorySortMode.entries.getOrElse(sortMode) { CategorySortMode.NAME }
    val cachedGroups = remember(LibraryRef(songs), mode, descending) {
        peekGenreGroups(songs, mode, descending)
    }
    val groups by produceState(cachedGroups.orEmpty(), LibraryRef(songs), mode, descending) {
        if (cachedGroups != null) {
            value = cachedGroups
            return@produceState
        }
        value = withContext(Dispatchers.Default) { buildGenreGroups(songs, mode, descending) }
    }
    CategoryGroupListPage(
        title = "流派",
        searchPlaceholder = "搜索流派",
        sortOptions = listOf("流派名称", "歌曲数量", "专辑数量"),
        sortMode = sortMode,
        descending = descending,
        onSortChange = { idx, rev ->
            SettingsLibrary.GenreSortMode = idx
            SettingsLibrary.GenreSortDescending = rev
        },
        emptyText = "暂无流派信息",
        badgeIcon = Icons.Rounded.Style,
        groups = groups,
        onBack = onBack,
        onOpenGroup = { group ->
            LibraryObject.setTargetListWithTitle(group.name, group.songs, LibraryListKind.CATEGORY)
            if (onOpenCategorySongs != null) onOpenCategorySongs(group.name) else navController.toUI(UI.NormalMusic)
        }
    )
}

@Composable
fun LocalDecades(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    onOpenCategorySongs: ((String) -> Unit)? = null
) {
    val songs = MusicLibrary.songs
    val sortMode = SettingsLibrary.DecadeSortMode
    val descending = SettingsLibrary.DecadeSortDescending
    val mode = CategorySortMode.entries.getOrElse(sortMode) { CategorySortMode.NAME }
    val cachedGroups = remember(LibraryRef(songs), mode, descending) {
        peekDecadeGroups(songs, mode, descending)
    }
    val groups by produceState(cachedGroups.orEmpty(), LibraryRef(songs), mode, descending) {
        if (cachedGroups != null) {
            value = cachedGroups
            return@produceState
        }
        value = withContext(Dispatchers.Default) { buildDecadeGroups(songs, mode, descending) }
    }
    CategoryGroupListPage(
        title = "年代",
        searchPlaceholder = "搜索年代",
        sortOptions = listOf("年代顺序", "歌曲数量", "专辑数量"),
        sortMode = sortMode,
        descending = descending,
        onSortChange = { idx, rev ->
            SettingsLibrary.DecadeSortMode = idx
            SettingsLibrary.DecadeSortDescending = rev
        },
        emptyText = "暂无年代信息",
        badgeIcon = Icons.Rounded.CalendarMonth,
        groups = groups,
        onBack = onBack,
        onOpenGroup = { group ->
            LibraryObject.setTargetListWithTitle(group.name, group.songs, LibraryListKind.CATEGORY)
            if (onOpenCategorySongs != null) onOpenCategorySongs(group.name) else navController.toUI(UI.NormalMusic)
        }
    )
}

@Composable
fun LocalComposers(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    onOpenCategorySongs: ((String) -> Unit)? = null
) {
    val songs = MusicLibrary.songs
    val sortMode = SettingsLibrary.ComposerSortMode
    val descending = SettingsLibrary.ComposerSortDescending
    val mode = CategorySortMode.entries.getOrElse(sortMode) { CategorySortMode.NAME }
    val cachedGroups = remember(LibraryRef(songs), mode, descending) {
        peekComposerGroups(songs, mode, descending)
    }
    val groups by produceState(cachedGroups.orEmpty(), LibraryRef(songs), mode, descending) {
        if (cachedGroups != null) {
            value = cachedGroups
            return@produceState
        }
        value = withContext(Dispatchers.Default) { buildComposerGroups(songs, mode, descending) }
    }
    CategoryGroupListPage(
        title = "作曲家",
        searchPlaceholder = "搜索作曲家",
        sortOptions = listOf("名称", "歌曲数量", "专辑数量"),
        sortMode = sortMode,
        descending = descending,
        onSortChange = { idx, rev ->
            SettingsLibrary.ComposerSortMode = idx
            SettingsLibrary.ComposerSortDescending = rev
        },
        emptyText = "暂无作曲家标签",
        badgeIcon = Icons.Rounded.EditNote,
        groups = groups,
        onBack = onBack,
        onOpenGroup = { group ->
            LibraryObject.setTargetListWithTitle(group.name, group.songs, LibraryListKind.CATEGORY)
            if (onOpenCategorySongs != null) onOpenCategorySongs(group.name) else navController.toUI(UI.NormalMusic)
        }
    )
}

@Composable
fun LocalFolders(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    onOpenFolder: ((String) -> Unit)? = null
) {
    val allFolders = MusicLibrary.sortedFolders
    val sortMode = SettingsLibrary.FolderListSortMode
    val descending = SettingsLibrary.FolderListSortDescending
    val listState = rememberTransitionListState()
    val searchText = remember { mutableStateOf("") }
    val showSort = remember { mutableStateOf(false) }
    val sortAnchor = remember { mutableStateOf(Rect.Zero) }
    val sortMenuController = rememberFloatingPopupMenuController()

    val sorted = remember(allFolders, sortMode, descending) {
        sortFolderList(allFolders, sortBySongs = sortMode == 1, descending = descending)
    }
    val filtered = remember(sorted, searchText.value) {
        val q = searchText.value.trim()
        if (q.isEmpty()) sorted else sorted.filter {
            it.name.contains(q, ignoreCase = true) || it.path.contains(q, ignoreCase = true)
        }
    }

    if (showSort.value) {
        LibrarySortDialog(
            options = listOf("文件夹名称", "歌曲数量"),
            selected = sortMode.coerceIn(0, 1),
            descending = descending,
            anchorBounds = sortAnchor.value,
            controller = sortMenuController,
            onSelect = { idx, reversed ->
                SettingsLibrary.FolderListSortMode = idx
                SettingsLibrary.FolderListSortDescending = reversed
                listState.requestScrollToItem(0)
            },
            onDismiss = { showSort.value = false }
        )
    }

    Title(
        title = "文件夹",
        onBack = onBack,
        state = listState,
        searchConfig = if (allFolders.isNotEmpty()) {
            TitleSearchConfig(
                query = searchText.value,
                onQueryChange = { searchText.value = it },
                placeholder = "搜索文件夹"
            )
        } else null,
        rightBarIcon = if (allFolders.isNotEmpty()) {
            {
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
        } else null
    ) {
        if (allFolders.isEmpty()) {
            item("empty_folders") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text("暂无文件夹", fontSize = 17.sp, modifier = Modifier.alpha(0.6f))
                }
            }
        } else {
            itemsIndexed(
                filtered,
                key = { _, f -> "${f.serverId.orEmpty()}:${f.path}" },
                contentType = { _, _ -> "folder_row" }
            ) { index, folder ->
                val thumb = folder.songs.firstOrNull { it.thumb != null }?.thumb
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clickable {
                            LibraryObject.openFolder(folder)
                            if (onOpenFolder != null) onOpenFolder(folder.name) else navController.toUI(UI.NormalMusic)
                        }
                        .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (thumb != null) {
                        ShadowImageWithCache(
                            dataLambda = { thumb },
                            contentDescription = null,
                            modifier = Modifier.size(50.dp),
                            cornerRadius = 10.dp,
                            shadowAlpha = 0f,
                            imageQuality = ImageQuality.LOW
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(YosRoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) withNight MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = folder.name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val source = if (folder.serverId != null) "远程 · ${folder.songs.size} 首歌曲" else "${folder.songs.size} 首歌曲"
                        Text(
                            text = source,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_action_next),
                        contentDescription = null,
                        modifier = Modifier.height(12.dp).alpha(0.3f),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                if (index < filtered.lastIndex) LibraryDivider(start = 82.dp)
            }
        }
    }
}

internal fun moveCategory(list: MutableList<LibraryCategoryItem>, from: Int, to: Int): Boolean {
    if (from == to || from !in list.indices || to !in list.indices) return false
    val moved = list.removeAt(from)
    list.add(to, moved)
    return true
}

@Composable
internal fun UnifiedLibraryCategoryList(
    compact: Boolean,
    isEditing: Boolean,
    items: SnapshotStateList<LibraryCategoryItem>,
    selectedCategory: LibraryCategory? = null,
    downloadsBadge: String? = null,
    onCategoryClick: (LibraryCategory) -> Unit,
    onCommit: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    val isDark = isFlamingoInDarkMode()
    val rowHeight = if (compact) 48.dp else 56.dp
    val dividerHeight = 0.5.dp
    val stepPx = with(density) { (rowHeight + dividerHeight).toPx() }
    val baseHorizontalPad = if (compact) 12.dp else 20.dp
    val elevatedColor = Color.White withNight Color(0xFF28282B)
    val dragShape = YosRoundedCornerShape(16.dp)

    var draggingId by remember { mutableStateOf<String?>(null) }
    var settlingId by remember { mutableStateOf<String?>(null) }
    val dragOffset = remember { Animatable(0f) }
    val siblingOffsets = remember { HashMap<String, Animatable<Float, AnimationVector1D>>() }
    val swapSpring = remember { spring<Float>(dampingRatio = 0.85f, stiffness = 520f) }

    fun handleDragStart(catId: String) {
        if (!isEditing || draggingId != null) return
        settlingId = null
        draggingId = catId
        scope.launch { dragOffset.snapTo(0f) }
        Vibrator.click(context)
    }

    fun handleDragDelta(catId: String, dy: Float) {
        if (draggingId != catId) return
        val nextOffset = dragOffset.value + dy
        scope.launch { dragOffset.snapTo(nextOffset) }
        var currentIndex = items.indexOfFirst { it.category.id == catId }
        if (currentIndex < 0) return

        var adjustedOffset = nextOffset
        while (adjustedOffset > stepPx * 0.5f && currentIndex < items.lastIndex) {
            val displacedId = items[currentIndex + 1].category.id
            if (moveCategory(items, currentIndex, currentIndex + 1)) {
                adjustedOffset -= stepPx
                currentIndex++
                val anim = siblingOffsets[displacedId] ?: Animatable(0f).also { siblingOffsets[displacedId] = it }
                scope.launch {
                    anim.snapTo(stepPx)
                    anim.animateTo(0f, swapSpring)
                }
                Vibrator.click(context)
                onCommit()
            } else break
        }
        while (adjustedOffset < -stepPx * 0.5f && currentIndex > 0) {
            val displacedId = items[currentIndex - 1].category.id
            if (moveCategory(items, currentIndex, currentIndex - 1)) {
                adjustedOffset += stepPx
                currentIndex--
                val anim = siblingOffsets[displacedId] ?: Animatable(0f).also { siblingOffsets[displacedId] = it }
                scope.launch {
                    anim.snapTo(-stepPx)
                    anim.animateTo(0f, swapSpring)
                }
                Vibrator.click(context)
                onCommit()
            } else break
        }
        if (adjustedOffset != nextOffset) {
            scope.launch { dragOffset.snapTo(adjustedOffset) }
        }
    }

    fun handleDragEnd(catId: String) {
        if (draggingId != catId) return
        settlingId = catId
        onCommit()
        scope.launch {
            dragOffset.animateTo(0f, spring(dampingRatio = 0.88f, stiffness = 520f))
            if (draggingId == catId) draggingId = null
            if (settlingId == catId) settlingId = null
        }
    }

    val visibleCount = items.count { it.visible }
    val lastShownIndex = if (isEditing) items.lastIndex else items.indexOfLast { it.visible }
    val editProgress by animateFloatAsState(
        targetValue = if (isEditing) 1f else 0f,
        animationSpec = tween(180),
        label = "CategoryEditProgress"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        for (index in items.indices) {
            val item = items[index]
            val catId = item.category.id
            key(catId) {
                val isDragging = draggingId == catId
                val isLifted = isDragging && settlingId != catId
                val rawLift by animateFloatAsState(
                    targetValue = if (isLifted) 1f else 0f,
                    animationSpec = spring(dampingRatio = 1f, stiffness = 500f),
                    label = "CategoryDragLift"
                )
                val lift = rawLift.coerceIn(0f, 1f)
                val rowAlpha by animateFloatAsState(
                    targetValue = if (!isEditing || item.visible) 1f else 0.46f,
                    animationSpec = tween(180),
                    label = "CategoryRowAlpha"
                )
                val siblingAnim = siblingOffsets[catId]
                val isSelected = !isEditing && selectedCategory == item.category
                val liftInset = ((if (compact) 4.dp else 10.dp) * lift).coerceAtLeast(0.dp)

                AnimatedVisibility(
                    visible = item.visible || isEditing,
                    enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(200)) + fadeOut(tween(140))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 10f else 0f)
                            .graphicsLayer {
                                if (isDragging) {
                                    translationY = dragOffset.value
                                    val s = 1f + 0.014f * lift
                                    scaleX = s
                                    scaleY = s
                                } else {
                                    translationY = siblingAnim?.value ?: 0f
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = liftInset)
                                .graphicsLayer {
                                    shape = dragShape
                                    shadowElevation = (lift * 6.dp.toPx()).coerceAtLeast(0f)
                                    ambientShadowColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.08f)
                                    spotShadowColor = Color.Black.copy(alpha = if (isDark) 0.34f else 0.12f)
                                    clip = lift > 0.01f
                                }
                                .then(
                                    if (lift > 0.01f) {
                                        Modifier
                                            .background(elevatedColor.copy(alpha = lift), dragShape)
                                            .border(
                                                width = 0.5.dp,
                                                color = colors.onSurface.copy(alpha = 0.07f * lift),
                                                shape = dragShape
                                            )
                                    } else if (isSelected) {
                                        Modifier.background(colors.primary.copy(alpha = 0.11f))
                                    } else Modifier
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rowHeight)
                                    .pointerInput(catId, isEditing) {
                                        if (!isEditing) return@pointerInput
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { handleDragStart(catId) },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                handleDragDelta(catId, dragAmount.y)
                                            },
                                            onDragEnd = { handleDragEnd(catId) },
                                            onDragCancel = { handleDragEnd(catId) }
                                        )
                                    }
                                    .clickable(enabled = draggingId == null) {
                                        if (isEditing) {
                                            val currentIdx = items.indexOfFirst { it.category.id == catId }
                                            if (currentIdx >= 0) {
                                                val cur = items[currentIdx]
                                                if (!cur.visible || visibleCount > 1) {
                                                    items[currentIdx] = cur.copy(visible = !cur.visible)
                                                    Vibrator.click(context)
                                                    onCommit()
                                                }
                                            }
                                        } else {
                                            onCategoryClick(item.category)
                                        }
                                    }
                                    .padding(
                                        start = (baseHorizontalPad - liftInset).coerceAtLeast(8.dp),
                                        end = if (compact) 4.dp else 8.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AnimatedVisibility(
                                    visible = isEditing,
                                    enter = expandHorizontally(tween(220), expandFrom = Alignment.Start) + fadeIn(tween(180)),
                                    exit = shrinkHorizontally(tween(180), shrinkTowards = Alignment.Start) + fadeOut(tween(140))
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .then(
                                                    if (item.visible) {
                                                        Modifier.background(colors.primary)
                                                    } else {
                                                        Modifier.border(
                                                            width = 1.5.dp,
                                                            color = colors.onSurfaceVariant.copy(alpha = 0.35f),
                                                            shape = CircleShape
                                                        )
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (item.visible) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .size(if (compact) 28.dp else 32.dp)
                                        .graphicsLayer { alpha = rowAlpha },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = item.category.icon(),
                                        contentDescription = null,
                                        tint = colors.primary,
                                        modifier = Modifier.size(if (compact) 21.dp else 23.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = item.category.label,
                                    fontSize = if (compact) 16.sp else 18.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (isSelected) colors.primary else colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer { alpha = rowAlpha }
                                )

                                Box(
                                    modifier = Modifier
                                        .height(rowHeight)
                                        .widthIn(min = 44.dp),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    if (editProgress < 0.99f) {
                                        Row(
                                            modifier = Modifier
                                                .padding(end = if (compact) 8.dp else 12.dp)
                                                .graphicsLayer { alpha = 1f - editProgress },
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (item.category == LibraryCategory.DOWNLOADS && !downloadsBadge.isNullOrBlank()) {
                                                Text(
                                                    text = downloadsBadge,
                                                    fontSize = 13.sp,
                                                    color = colors.onSurfaceVariant,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(end = 8.dp)
                                                )
                                            }
                                            Icon(
                                                painter = painterResource(R.drawable.ic_action_next),
                                                contentDescription = null,
                                                modifier = Modifier.height(12.dp),
                                                tint = if (isSelected) colors.primary else colors.onBackground.copy(alpha = 0.34f)
                                            )
                                        }
                                    }
                                    if (editProgress > 0.01f) {
                                        Box(
                                            modifier = Modifier
                                                .size(width = 44.dp, height = rowHeight)
                                                .pointerInput(catId, isEditing) {
                                                    if (!isEditing) return@pointerInput
                                                    detectDragGestures(
                                                        onDragStart = { handleDragStart(catId) },
                                                        onDrag = { change, dragAmount ->
                                                            change.consume()
                                                            handleDragDelta(catId, dragAmount.y)
                                                        },
                                                        onDragEnd = { handleDragEnd(catId) },
                                                        onDragCancel = { handleDragEnd(catId) }
                                                    )
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DragHandle,
                                                contentDescription = "拖动排序",
                                                tint = colors.onSurfaceVariant.copy(alpha = if (isLifted) 0.9f else 0.5f),
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .graphicsLayer {
                                                        alpha = editProgress
                                                        val s = 0.85f + 0.15f * editProgress
                                                        scaleX = s
                                                        scaleY = s
                                                    }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (index < lastShownIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = baseHorizontalPad + (if (compact) 40.dp else 44.dp),
                                        end = if (compact) 12.dp else 0.dp
                                    )
                                    .height(dividerHeight)
                                    .graphicsLayer { alpha = (1f - lift).coerceIn(0f, 1f) }
                                    .background(colors.onSurface.copy(alpha = 0.08f))
                            )
                        } else {
                            Spacer(Modifier.height(dividerHeight))
                        }
                    }
                }
            }
        }
    }
}
