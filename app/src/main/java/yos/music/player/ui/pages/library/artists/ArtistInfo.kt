package yos.music.player.ui.pages.library.artists

import android.net.Uri
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cormor.overscroll.core.overScrollHorizontal
import com.cormor.overscroll.core.overScrollVertical
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassIconButton
import yos.music.liquidglass.LiquidGlassRenderMode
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
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.sortArtistTracks
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.rememberAlbumBarColors
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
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
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.FavoriteTrackStar
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.NowPlayingAudioBars
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.captureAnchorBounds

private const val TOP_SONGS_LIMIT = 6

private class ArtistAlbum(val name: String, val tracks: List<YosMediaItem>, val year: Int?)
private class ArtistDetail(
    val songs: List<YosMediaItem>,
    val topSongs: List<YosMediaItem>,
    val albums: List<ArtistAlbum>
) {
    val minutes = songs.sumOf { it.duration } / 60000
    val cover = songs.asSequence().filter { it.thumb != null }
        .maxByOrNull { MusicLibrary.getPlayCount(it.uri) }?.thumb
}

private class ArtistPage(val detail: ArtistDetail, val sample: AlbumSample?)

private fun artistAlbums(tracks: List<YosMediaItem>, library: List<YosMediaItem>): List<ArtistAlbum> {
    val byAlbum = tracks.asSequence().filter { it.album != null }.groupBy { it.album.orEmpty() }
    if (byAlbum.isEmpty()) return emptyList()
    val index = LibraryIndexCache.peekAlbums(library)
    if (index != null) {
        return byAlbum.map { (name, songs) ->
            ArtistAlbum(name, songs, MusicLibrary.inferAlbumYear(index[name]?.songs.orEmpty()))
        }.sortedByDescending { it.year ?: 0 }
    }
    val allTracks = library.asSequence()
        .filter { (it.album ?: defaultAlbum) in byAlbum }
        .groupBy { it.album ?: defaultAlbum }
    return byAlbum.map { (name, songs) ->
        ArtistAlbum(name, songs, MusicLibrary.inferAlbumYear(allTracks[name].orEmpty()))
    }.sortedByDescending { it.year ?: 0 }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)
@Composable
fun ArtistInfo(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    paneArtistName: String? = null,
    onOpenAlbum: ((String) -> Unit)? = null,
    animatedContentScope: AnimatedContentScope? = null,
    isActive: Boolean = true
) = Box(Modifier.fillMaxSize()) {
    val artistName = paneArtistName ?: rememberSaveable { LibraryObject.getTargetArtistName() }
    val library = MusicLibrary.songs
    val source = LibraryRef(library)
    val context = LocalContext.current.applicationContext
    val barColors = rememberAlbumBarColors(animatedContentScope, isActive, paneArtistName != null, navController)

    val page by key(artistName) {
        produceState<ArtistPage?>(null, source) {
            val detail = withContext(Dispatchers.Default) {
                val index = LibraryIndexCache.peekArtists(library)
                val tracks = if (index != null) index[artistName]?.songs.orEmpty()
                else library.filter { artistName in (it.artistsList ?: defaultArtists) }
                val sorted = sortArtistTracks(tracks)
                val topSorted = sorted.sortedByDescending { MusicLibrary.getPlayCount(it.uri) }
                ArtistDetail(sorted, topSorted, artistAlbums(sorted, library))
            }
            val sample = detail.cover?.let { uri ->
                awaitAlbumSample(onSlowCover = {
                    if (value == null) value = ArtistPage(detail, null)
                }) { loadAlbumSample(context, uri) }
            }
            value = ArtistPage(detail, sample)
        }
    }

    val current = page ?: return@Box
    val artist = current.detail
    val sample = current.sample
    val topSongs = artist.topSongs
    val albums = artist.albums
    val cover = artist.cover
    val songCount = topSongs.size
    val totalMinutes = artist.minutes

    var expandedAllSongs by rememberSaveable(artistName) { mutableStateOf(false) }
    val visibleSongs = remember(topSongs, expandedAllSongs) {
        if (expandedAllSongs || topSongs.size <= TOP_SONGS_LIMIT) topSongs else topSongs.take(TOP_SONGS_LIMIT)
    }

    val state = rememberTransitionListState()
    val wide = isLandscape()
    val safeEnd = LocalLandscapeEndInset.current
    val dark = isFlamingoInDarkMode()
    val targetSurface = if (dark) sample?.colors?.dark ?: Color(0xFF101014)
        else sample?.colors?.light ?: Color(0xFFF8F7F9)
    val surface by key(dark) {
        animateColorAsState(targetSurface, animationSpec = tween(200), label = "ArtistSurface")
    }
    val density = LocalDensity.current
    val ink = surface.albumInk()
    val darkSurface = ink == Color.White
    val accent = MaterialTheme.colorScheme.primary
    val highlight = remember(surface, accent) { surface.albumHighlight(accent) }
    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationOnArtist = !wide || WindowInsets.navigationBars.getRight(density, LayoutDirection.Ltr) > 0
    val readiness = animateFloatAsState(
        if (sample == null) 0f else 1f, tween(200), label = "ArtistBarReadiness"
    )
    if (navigationOnArtist && sample != null) {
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
    val hasHeroBackdrop = !wide && cover != null
    val extend = effects && (AlbumBlurSupported || sample?.legacy != null)

    if (hasHeroBackdrop && statusInset > 0.dp && sample != null) {
        val middle = with(density) { statusInset.toPx() / 2f }
        val limit = with(density) { AlbumCoverLimit.toPx() }
        LaunchedEffect(state, barColors, sample, limit, middle, darkSurface, extend) {
            try {
                snapshotFlow {
                    val height = minOf(state.layoutInfo.viewportSize.width.toFloat(), limit)
                    if (height <= 0 || state.firstVisibleItemIndex != 0) null
                    else sample.iconBand((state.firstVisibleItemScrollOffset + middle) / height, extend)
                }.collect { band ->
                    barColors.darkStatusIcons = band?.let { sample.darkIcons(it, barColors.darkStatusIcons) } ?: !darkSurface
                }
            } finally {
                barColors.darkStatusIcons = null
            }
        }
    }

    val topHeight = statusInset + 68.dp
    val commands = rememberAlbumCommands(topSongs)
    val overscroll = rememberOverscrollController()
    val backdrop = rememberLiquidGlassBackdropState(
        compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
    )
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val scope = rememberCoroutineScope()
    val dividerColor = ink.copy(alpha = if (darkSurface) 0.14f else 0.10f)
    val resolvedBack: () -> Unit = onBack ?: { navController.safePopBackStack() }

    CompositionLocalProvider(LocalContentColor provides ink) {
        Box(
            Modifier.fillMaxSize()
                .then(if (safeEnd > 0.dp) Modifier.background(surface) else Modifier)
                .padding(end = safeEnd)
        ) {
            Box(
                Modifier.fillMaxSize().clipToBounds().then(
                    if (glass || blur) Modifier.liquidGlassSource(backdrop, maxCaptureHeight = topHeight + 48.dp) else Modifier
                ).background(surface)
            ) {
                if (hasHeroBackdrop) {
                    val coverModifier = if (effects && !AlbumBlurSupported) {
                        Modifier.legacyAlbumBlur(sample?.legacy, {
                            if (state.firstVisibleItemIndex == 0) state.firstVisibleItemScrollOffset else Int.MAX_VALUE
                        }, topHeight)
                    } else Modifier
                    AlbumBackdrop(state, cover, surface, sample, extend, coverModifier)
                }

                LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxSize().overScrollVertical(controller = overscroll),
                    flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { state },
                    contentPadding = PaddingValues(bottom = bottom + if (wide) 88.dp else 152.dp)
                ) {
                    item("artistHero") {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (hasHeroBackdrop) {
                                Spacer(Modifier.albumCoverSize())
                            } else {
                                Spacer(Modifier.height(statusInset + 72.dp))
                                val avatarReq = remember(context, cover) {
                                    ImageRequest.Builder(context).data(cover).size(512)
                                        .placeholder(R.drawable.songcredits_monogram_person)
                                        .fallback(R.drawable.songcredits_monogram_person)
                                        .error(R.drawable.songcredits_monogram_person)
                                        .crossfade(true).build()
                                }
                                AsyncImage(
                                    model = avatarReq,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(if (wide) 112.dp else 136.dp).clip(CircleShape)
                                )
                            }
                            Text(
                                text = artistName,
                                color = ink,
                                fontSize = 28.sp,
                                lineHeight = 34.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 12.dp, start = 20.dp, end = 20.dp)
                            )
                            Text(
                                text = stringResource(R.string.page_library_artist_counts, songCount, albums.size),
                                fontSize = 14.sp,
                                color = ink.copy(alpha = 0.7f),
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }

                    item("artistActions") {
                        AlbumActions(
                            commands = commands,
                            foreground = ink,
                            surface = surface,
                            modifier = Modifier.padding(top = 18.dp, bottom = 22.dp)
                        )
                    }

                    if (topSongs.isNotEmpty()) {
                        item("topSongsHeader") {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (expandedAllSongs) "全部歌曲" else "热门歌曲",
                                    color = ink,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (topSongs.size > TOP_SONGS_LIMIT) {
                                    Text(
                                        text = if (expandedAllSongs) "收起" else "查看全部",
                                        color = highlight,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(SmoothPillShape)
                                            .clickable { expandedAllSongs = !expandedAllSongs }
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        itemsIndexed(
                            visibleSongs,
                            contentType = { _, _ -> "artist_track" },
                            key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "artist_song"}" }
                        ) { index, music ->
                            val isPlaying by remember(music.uri) {
                                derivedStateOf { music.uri != null && MediaController.musicPlaying.value?.uri == music.uri }
                            }
                            val downloaded = music.serverId != null && music.uri?.toString() in completedUris
                            val subtitle = remember(music.artists, music.album, artistName) {
                                val otherArtist = music.artistsName?.takeUnless { it == artistName }
                                listOfNotNull(otherArtist, music.album?.takeIf { it.isNotBlank() }).joinToString(" · ")
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(64.dp)
                                    .clickable {
                                        scope.launch(Dispatchers.IO) {
                                            MediaController.prepare(music, topSongs, queueIndex = index)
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
                                    showArtistMenuItem = false,
                                    showAlbumMenuItem = true,
                                    forceDarkMenu = darkSurface
                                )
                            }
                            if (index < visibleSongs.lastIndex) {
                                Spacer(
                                    Modifier.fillMaxWidth().padding(start = 80.dp, end = 20.dp)
                                        .height(0.5.dp).background(dividerColor)
                                )
                            }
                        }

                        if (topSongs.size > TOP_SONGS_LIMIT && !expandedAllSongs) {
                            item("expandAllSongs") {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 12.dp)
                                        .height(40.dp)
                                        .clip(SmoothPillShape)
                                        .background(ink.copy(alpha = if (darkSurface) 0.12f else 0.07f))
                                        .clickable { expandedAllSongs = true },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "查看全部 $songCount 首歌曲",
                                        color = ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    if (albums.isNotEmpty()) {
                        item("artistAlbums") {
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = stringResource(R.string.page_library_albums),
                                color = ink,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                            )
                            val albumsRowState = rememberTransitionListState(nestedCount = 3)
                            val albumsOverscroll = rememberOverscrollController()
                            LazyRow(
                                state = albumsRowState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .overScrollHorizontal(controller = albumsOverscroll, nestedScrollToParent = false),
                                flingBehavior = rememberOverscrollFlingBehavior(controller = albumsOverscroll) { albumsRowState },
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(albums, key = { it.name }) { row ->
                                    val albumCover = row.tracks.firstOrNull()?.thumb
                                    val info = buildString {
                                        if (row.year != null) append("${row.year} · ")
                                        append("${row.tracks.size} 首")
                                    }
                                    Column(
                                        Modifier
                                            .width(152.dp)
                                            .clickable {
                                                if (onOpenAlbum != null) onOpenAlbum(row.name)
                                                else {
                                                    LibraryObject.setTargetAlbumName(row.name)
                                                    navController.toUI(UI.AlbumInfo)
                                                }
                                            }
                                    ) {
                                        ShadowImageWithCache(
                                            dataLambda = { albumCover },
                                            contentDescription = null,
                                            modifier = Modifier.size(152.dp),
                                            cornerRadius = 12.dp,
                                            shadowAlpha = 0f,
                                            imageQuality = ImageQuality.HIGH
                                        )
                                        Text(
                                            text = row.name,
                                            color = ink,
                                            fontSize = 14.sp,
                                            lineHeight = 19.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 8.dp)
                                        )
                                        Text(
                                            text = info,
                                            color = ink.copy(alpha = 0.68f),
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item("artistFooter") {
                        Text(
                            text = stringResource(R.string.page_library_album_info_others, songCount, totalMinutes),
                            fontSize = 13.sp,
                            color = ink.copy(alpha = 0.62f),
                            modifier = Modifier.padding(horizontal = 20.dp).padding(top = 22.dp)
                        )
                    }
                }
            }

            val opacity = remember(state, density, topHeight) {
                val reveal = with(density) { topHeight.toPx() }
                derivedStateOf {
                    if (state.firstVisibleItemIndex == 0)
                        albumTopBlurAlpha(state.firstVisibleItemScrollOffset, reveal) else 1f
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
            ArtistTopBar(
                dark = darkSurface,
                ink = ink,
                backdrop = backdrop.takeIf { glass },
                onBack = resolvedBack,
                nav = navController
            )
        }
    }
}

@Composable
private fun ArtistTopBar(
    dark: Boolean,
    ink: Color,
    backdrop: LiquidGlassBackdropState?,
    onBack: () -> Unit,
    nav: NavController
) {
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val style = LiquidGlassStyle.regular(dark, if (dark) Color(0xFF28282B) else Color.White)
        LiquidGlassIconButton(onBack, backdrop, dark, size = 46.dp, styleOverride = style) {
            Icon(Icons.Rounded.ArrowBackIosNew, "返回", Modifier.size(23.dp), tint = ink)
        }
        LiquidGlassIconButton(
            onClick = { expanded = true },
            backdrop = backdrop,
            isDark = dark,
            modifier = Modifier.captureAnchorBounds { anchor = it },
            size = 46.dp,
            styleOverride = style
        ) {
            Icon(Icons.Rounded.MoreHoriz, "更多选项", Modifier.size(26.dp), tint = ink)
        }
    }
    if (expanded) {
        FloatingPopupMenu(
            anchorBounds = anchor,
            items = listOf(
                FloatingMenuItem("下载管理", Icons.Rounded.Download) { nav.toUI(UI.Settings.DownloadAndCache) }
            ),
            onDismissRequest = { expanded = false }
        )
    }
}
