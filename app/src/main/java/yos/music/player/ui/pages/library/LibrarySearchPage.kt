package yos.music.player.ui.pages.library

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawWithCache
import yos.music.player.ui.pages.MusicSectionTitle
import yos.music.player.ui.pages.musicPress
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.cormor.overscroll.core.overScrollHorizontal
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.filled.Star
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.LibrarySearch
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayList
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.appendRecentSearch
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.matchesSong
import yos.music.player.data.libraries.parseRecentSearches
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.ui.UI
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.SearchTextField
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title

private enum class SearchSection(
    val label: Int,
    val icon: Int,
    val tint: Color,
    val route: String,
    val vectorIcon: ImageVector? = null
) {
    Songs(R.string.page_library_songs, R.drawable.ic_library_link_icon_songs, Color(0xFFB3204E), UI.NormalMusic),
    Albums(R.string.page_library_albums, R.drawable.ic_library_link_icon_album, Color(0xFF4B42AB), UI.LocalAlbums),
    Artists(R.string.page_library_artists, R.drawable.ic_library_link_icon_artists, Color(0xFF126879), UI.LocalArtists),
    Playlists(R.string.page_library_playlists, R.drawable.ic_library_link_icon_playlists, Color(0xFFAD4622), UI.PlayLists),
    Favorites(R.string.page_library_playlists_fav_title, 0, Color(0xFF922B7C), UI.NormalMusic, vectorIcon = CupertinoIcons.Filled.Star),
    Downloads(R.string.page_library_downloads, R.drawable.ic_library_link_icon_downloads, Color(0xFF25559B), UI.Downloads)
}

@Composable
private fun SearchSection.painter(): Painter =
    vectorIcon?.let { rememberVectorPainter(it) } ?: painterResource(icon)

private val searchSections = listOf(SearchSection.Songs, SearchSection.Albums, SearchSection.Artists, SearchSection.Playlists)
private const val PREVIEW_COUNT = 3

private class SearchLink(val title: String, val cover: Uri? = null, val playlistId: String? = null)
private class SearchResults(
    val query: String,
    val section: SearchSection?,
    val songs: List<YosMediaItem>,
    val groups: Map<SearchSection, List<SearchLink>>
)

// Search the visible snapshot directly. Building and sorting both full catalog
// indexes for a single query is expensive on large network libraries.
private suspend fun groupSearch(
    songs: List<YosMediaItem>,
    playlists: List<PlayList>,
    term: String,
    favorites: String,
    selected: SearchSection?,
    canonicalArtists: Map<String, Uri>? = null
): SearchResults {
    val context = currentCoroutineContext()
    val albums = linkedMapOf<String, SearchLink>()
    val artists = linkedMapOf<String, SearchLink>()
    val lists = mutableListOf<SearchLink>()
    // Only resolve one extra hit to tell whether a section can expand.
    fun limit(section: SearchSection) = when (selected) {
        null -> PREVIEW_COUNT + 1
        section -> Int.MAX_VALUE
        else -> 0
    }
    val albumLimit = limit(SearchSection.Albums)
    val artistLimit = limit(SearchSection.Artists)
    val playlistLimit = limit(SearchSection.Playlists)
    for ((i, song) in songs.withIndex()) {
        if (albums.size >= albumLimit && artists.size >= artistLimit) break
        if (i % 256 == 0) context.ensureActive()
        val album = song.album ?: defaultAlbum
        if (albums.size < albumLimit && album.contains(term, true)) {
            val prev = albums[album]
            if (prev == null || (prev.cover == null && song.thumb != null)) {
                albums[album] = SearchLink(album, song.thumb)
            }
        }
        if (artists.size < artistLimit && (song.artists ?: defaultArtistsName).contains(term, true)) {
            for (artist in song.artistsList ?: defaultArtists) {
                if (artist.contains(term, true)) {
                    val prev = artists[artist]
                    val resolvedThumb = canonicalArtists?.get(artist) ?: song.thumb
                    if (prev == null || (prev.cover == null && resolvedThumb != null)) {
                        artists[artist] = SearchLink(artist, resolvedThumb)
                    }
                }
            }
        }
    }
    if (playlistLimit > 0 && favorites.contains(term, true)) lists += SearchLink(favorites)
    for ((i, playlist) in playlists.withIndex()) {
        if (lists.size >= playlistLimit) break
        if (i % 256 == 0) context.ensureActive()
        if (playlist.name.contains(term, true)) lists += SearchLink(playlist.name, playlistId = playlist.listID)
    }
    return SearchResults(term, selected, songs, mapOf(
        SearchSection.Albums to albums.values.toList(), SearchSection.Artists to artists.values.toList(),
        SearchSection.Playlists to lists
    ))
}

@Composable
internal fun LibrarySearchPage(navController: NavController, query: State<String>, onQueryChange: (String) -> Unit) {
    val songs = LibraryRef(MusicLibrary.songs)
    val playlists = LibraryRef(PlayListLibrary.playList)
    val favorites = stringResource(R.string.page_library_playlists_fav_title)
    val needle = query.value.trim()
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = remember(selectedName) {
        selectedName?.let { name -> SearchSection.entries.firstOrNull { it.name == name } }
    }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    val state = rememberTransitionListState()
    val loadingState = rememberTransitionListState()
    val restoring = remember { state.firstVisibleItemIndex > 0 && needle.isNotEmpty() }
    // The prefix cache belongs to a single collector. collectLatest joins a
    // cancelled lookup before the next one reuses its completed prefixes.
    LaunchedEffect(songs, playlists, favorites, query) {
        val session = LibrarySearch(songs.source) { song, term ->
            matchesSong(song, term) || (song.album ?: defaultAlbum).contains(term, true)
        }
        snapshotFlow { query.value.trim() to selectedName }.collectLatest { (term, sectionName) ->
            val section = sectionName?.let { name -> SearchSection.entries.firstOrNull { it.name == name } }
            if (term.isEmpty()) {
                if (results != null) state.requestScrollToItem(0)
                results = null
                selectedName = null
                return@collectLatest
            }
            if (results != null && (results?.query != term || results?.section != section)) {
                state.requestScrollToItem(0)
            }
            results = withContext(Dispatchers.Default) {
                val rows = if (section == SearchSection.Playlists) emptyList() else session.filter(term)
                val canonicalArtists = yos.music.player.data.libraries.LibraryIndexCache.peekArtistCovers(songs.source)
                groupSearch(rows, playlists.source, term, favorites, section, canonicalArtists)
            }
        }
    }
    val wide = isLandscape()
    val endInset = LocalLandscapeEndInset.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(state, keyboard) {
        snapshotFlow { state.isScrollInProgress }.collect { moving ->
            if (moving) keyboard?.hide()
        }
    }
    val downloaded by OfflineDownloadManager.completedUris.collectAsState()
    // Only use local cover references from a bounded sample. Opening search
    // must not build a URI index or read audio from a private server.
    val artwork = remember(songs) {
        songs.source.asSequence().take(128).distinctBy { it.album }.mapNotNull { it.thumb }
            .distinct().take(6).toList()
    }
    val recentSearches = remember(SettingsLibrary.RecentSearchQueries) {
        parseRecentSearches(SettingsLibrary.RecentSearchQueries)
    }
    val recordSearch: (String) -> Unit = { term ->
        if (term.isNotBlank()) {
            SettingsLibrary.RecentSearchQueries = appendRecentSearch(SettingsLibrary.RecentSearchQueries, term)
        }
    }
    val matches = results?.takeIf { it.query == needle && it.section == selected }

    fun open(section: SearchSection, label: String, hit: SearchLink? = null) {
        keyboard?.hide()
        if (hit != null && needle.isNotEmpty()) recordSearch(needle)
        when (section) {
            SearchSection.Songs -> LibraryObject.setTargetListWithTitle(label, songs.source)
            SearchSection.Albums -> if (hit != null) LibraryObject.setTargetAlbumName(hit.title)
            SearchSection.Artists -> if (hit != null) LibraryObject.setTargetArtistName(hit.title)
            SearchSection.Playlists, SearchSection.Favorites -> if (hit != null || section == SearchSection.Favorites) {
                LibraryObject.setTargetListWithTitle(hit?.title ?: label, emptyList(), LibraryListKind.PLAYLIST, hit?.playlistId)
            }
            SearchSection.Downloads -> Unit
        }
        navController.toUI(if (hit == null) section.route else when (section) {
            SearchSection.Albums -> UI.AlbumInfo
            SearchSection.Artists -> UI.ArtistInfo
            else -> UI.NormalMusic
        })
    }

    Box(Modifier.fillMaxSize().imePadding()) {
        Title(
            title = stringResource(R.string.search_tab),
            // Keep the saved list position intact while a popped route reloads.
            state = if (restoring && needle.isNotEmpty() && results == null) loadingState else state,
            bottomPadding = if (wide) 84.dp else 145.dp
        ) {
            if (wide) {
                item("field") {
                    SearchTextField(query.value, stringResource(R.string.search_hint), onQueryChange,
                        onSearch = {
                            recordSearch(needle)
                            keyboard?.hide()
                        },
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + endInset, bottom = 8.dp))
                }
            }
            if (needle.isEmpty()) {
                if (recentSearches.isNotEmpty()) {
                    item("recent_searches") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + endInset, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("最近搜索", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                "清除",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(SmoothPillShape)
                                    .clickable { SettingsLibrary.RecentSearchQueries = "" }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        val recentScrollState = rememberScrollState()
                        val recentOverscroll = rememberOverscrollController()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .overScrollHorizontal(controller = recentOverscroll, nestedScrollToParent = false)
                                .horizontalScroll(
                                    state = recentScrollState,
                                    flingBehavior = rememberOverscrollFlingBehavior(controller = recentOverscroll) { recentScrollState }
                                )
                                .padding(start = 20.dp, end = 20.dp + endInset, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            recentSearches.forEach { term ->
                                Row(
                                    Modifier
                                        .musicPress {
                                            recordSearch(term)
                                            onQueryChange(term)
                                        }
                                        .background(MaterialTheme.colorScheme.surfaceVariant, SmoothPillShape)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = term,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                item("browse") {
                    MusicSectionTitle(stringResource(R.string.search_browse))
                }
                items(SearchSection.entries.size / 2, key = { "cards-$it" }) { row ->
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + endInset, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(2) { column ->
                            val section = SearchSection.entries[row * 2 + column]
                            val label = stringResource(section.label)
                            BrowseCard(section, label, artwork.getOrNull(row * 2 + column), Modifier.weight(1f)) {
                                open(section, label)
                            }
                        }
                    }
                }
            } else {
                item("categories") {
                    SearchFilters(selected) { selectedName = it?.name }
                }
                if (matches == null) {
                    item("pending") {
                        Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                } else {
                    var found = false
                    for (section in searchSections) {
                        if (selected != null && selected != section) continue
                        val links = matches.groups[section].orEmpty()
                        val count = if (section == SearchSection.Songs) matches.songs.size else links.size
                        if (count == 0) continue
                        found = true
                        val more = selected == null && count > PREVIEW_COUNT
                        if (selected == null) item("heading-$section") {
                            Row(Modifier.then(if (more) Modifier.clickable { selectedName = section.name } else Modifier)
                                .padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(section.label), fontWeight = FontWeight.Bold, fontSize = 21.sp)
                                if (more) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                            }
                        }
                        items(if (more) PREVIEW_COUNT else count, contentType = { section },
                            key = { index -> if (section == SearchSection.Songs) "song-$index-${matches.songs[index].uri}"
                                else "$section-${links[index].playlistId ?: links[index].title}" }) { index ->
                            Box(Modifier.padding(end = endInset)) {
                                if (section == SearchSection.Songs) {
                                    val song = matches.songs[index]
                                    MusicList(song, navController,
                                        isDownloaded = song.serverId != null && song.uri?.toString() in downloaded) {
                                        recordSearch(needle)
                                        keyboard?.hide()
                                        scope.launch(Dispatchers.IO) {
                                            MediaController.prepare(song, matches.songs, queueIndex = index)
                                        }
                                    }
                                } else {
                                    val hit = links[index]
                                    SearchLinkRow(section, hit) { open(section, hit.title, hit) }
                                }
                            }
                            if (index + 1 < count && (!more || index + 1 < PREVIEW_COUNT)) LibraryDivider()
                        }
                    }
                    if (!found) item("empty") {
                        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.search_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseCard(section: SearchSection, label: String, cover: Uri?, modifier: Modifier, onClick: () -> Unit) {
    val brush = remember(section) { Brush.linearGradient(listOf(section.tint, section.tint.copy(alpha = 0.78f))) }
    Box(modifier.height(106.dp).musicPress(onClick).clip(YosRoundedCornerShape(14.dp)).background(brush)) {
        val tile = Modifier.align(Alignment.BottomEnd).offset(x = 9.dp, y = 17.dp).rotate(14f).size(80.dp)
        if (cover != null) {
            ShadowImageWithCache({ cover }, null, tile, cornerRadius = 9.dp, shadowAlpha = 0f,
                imageQuality = ImageQuality.HIGH)
        } else {
            Icon(section.painter(), null, tint = Color.White.copy(alpha = 0.44f), modifier = tile)
        }
        // A light cover must never wash out a two-line category name.
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val veil = Brush.verticalGradient(0f to section.tint, 0.3f to section.tint.copy(alpha = 0.94f),
                0.74f to section.tint.copy(alpha = 0f))
            onDrawBehind { drawRect(veil) }
        })
        Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun SearchFilters(current: SearchSection?, select: (SearchSection?) -> Unit) {
    val scrollState = rememberScrollState()
    val overscroll = rememberOverscrollController()
    Row(
        Modifier
            .fillMaxWidth()
            .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false)
            .horizontalScroll(
                state = scrollState,
                flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { scrollState }
            )
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (section in listOf(null) + searchSections) {
            val active = section == current
            val colors = MaterialTheme.colorScheme
            val tint by animateColorAsState(if (active) colors.background else colors.onBackground, label = "FilterInk")
            val fill by animateColorAsState(if (active) colors.onBackground else colors.surfaceVariant, label = "FilterFill")
            Text(stringResource(section?.label ?: R.string.search_all), fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp, color = tint,
                modifier = Modifier.semantics { selected = active }.musicPress { select(section) }
                    .background(fill, SmoothPillShape).padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun SearchLinkRow(section: SearchSection, hit: SearchLink, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val shape = if (section == SearchSection.Artists) CircleShape else YosRoundedCornerShape(10.dp)
        if (hit.cover != null) {
            ShadowImageWithCache({ hit.cover }, null, Modifier.size(48.dp).clip(shape), shadowAlpha = 0f,
                cornerRadius = 10.dp, imageQuality = ImageQuality.LOW)
        } else {
            Icon(section.painter(), null, Modifier.size(48.dp).clip(shape)
                .background(section.tint.copy(alpha = 0.13f)).padding(if (section.vectorIcon != null) 10.dp else 3.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        Text(hit.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
            modifier = Modifier.weight(1f).padding(horizontal = 14.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
