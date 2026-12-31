package yos.music.player.ui.pages.library.albums

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import yos.music.player.ui.UI
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.toUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.rememberAlbumBarColors
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.widgets.basic.FavoriteTrackStar
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.NowPlayingAudioBars
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.artworkCacheKey

private class AlbumDetail(tracks: List<YosMediaItem>) {
    val songs = tracks.sortedWith { a, b ->
        (a.discNumber ?: 1).compareTo(b.discNumber ?: 1).takeIf { it != 0 }
            ?: (a.trackNumber ?: 0).compareTo(b.trackNumber ?: 0).takeIf { it != 0 }
            ?: compareValues(a.title, b.title)
    }
    val cover = songs.firstNotNullOfOrNull { it.thumb }
    val discs = songs.groupBy { it.discNumber ?: 1 }
    val lastDisc = songs.lastOrNull()?.discNumber ?: 1
    val artists = songs.flatMapTo(HashSet()) { it.artistsList.orEmpty() }.sorted()
    val year = MusicLibrary.inferAlbumYear(tracks)
    val minutes = songs.sumOf { it.duration } / 60000
}

private class AlbumPage(val detail: AlbumDetail, val sample: AlbumSample?)

// Publish the controls and their colours together during the first part of the slide.
// A slow content provider must not hold up navigation or cause a second decode.
internal suspend fun awaitAlbumSample(
    onSlowCover: () -> Unit,
    load: suspend () -> AlbumSample?
): AlbumSample? = coroutineScope {
    val fallback = launch {
        delay(80)
        onSlowCover()
    }
    try {
        load()
    } finally {
        fallback.cancel()
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AlbumInfo(
    navController: NavController,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedContentScope: AnimatedContentScope? = null,
    isActive: Boolean = true,
    onBack: (() -> Unit)? = null,
    paneAlbumName: String? = null,
    // 横屏资料库右栏内打开艺人：非空时点击艺人不走路由
    onOpenArtist: ((String) -> Unit)? = null
) =
    Box(
        Modifier
            .fillMaxSize()
    ) {
        val barColors = rememberAlbumBarColors(animatedContentScope, isActive, paneAlbumName != null, navController)
        val albumName = paneAlbumName ?: rememberSaveable { LibraryObject.getTargetAlbumName() }
        val library = MusicLibrary.songs
        val source = LibraryRef(library)
        val context = LocalContext.current.applicationContext
        val page by key(albumName) {
            produceState<AlbumPage?>(null, source) {
                val detail = withContext(Dispatchers.Default) {
                    val index = LibraryIndexCache.peekAlbums(library)
                    val tracks = when {
                        albumName.isEmpty() -> emptyList()
                        index != null -> index[albumName]?.songs.orEmpty()
                        else -> library.filter { (it.album ?: defaultAlbum) == albumName }
                    }
                    AlbumDetail(tracks)
                }
                val sample = detail.cover?.let { uri ->
                    awaitAlbumSample(onSlowCover = {
                        if (value == null) value = AlbumPage(detail, null)
                    }) { loadAlbumSample(context, uri) }
                }
                value = AlbumPage(detail, sample)
            }
        }
        val current = page ?: return@Box
        val album = current.detail
        if (album.songs.isEmpty()) {
            val message = stringResource(id = R.string.tip_no_album_info)
            Title(
                title = stringResource(id = R.string.page_library_album_info_title), onBack = onBack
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
            val songs = album.songs
            val discGroups = album.discs
            val isMultiDisc = discGroups.size > 1
            val mainArtists = remember(album) { songs.first().artistsList ?: defaultArtists }
            val albumArtists = album.artists

            val credits by key(album) {
                produceState<Map<String, List<YosMediaItem>>>(emptyMap(), source) {
                    if (albumArtists.isEmpty()) return@produceState
                    value = withContext(Dispatchers.Default) {
                        val index = LibraryIndexCache.peekArtists(library)
                        if (index != null) {
                            return@withContext albumArtists.associateWith { index[it]?.songs.orEmpty() }
                        }
                        val participants = albumArtists.associateWith { mutableListOf<YosMediaItem>() }
                        for (song in library) {
                            for (name in song.artistsList ?: defaultArtists) {
                                val tracks = participants[name] ?: continue
                                if (tracks.lastOrNull() !== song) tracks.add(song)
                            }
                        }
                        participants
                    }
                }
            }
            val songCount = songs.size
            val totalMinutes = album.minutes
            val scope = rememberCoroutineScope()
            val completedUris by OfflineDownloadManager.completedUris.collectAsState()
            fun openArtist(name: String) {
                if (onOpenArtist != null) onOpenArtist(name)
                else {
                    LibraryObject.setTargetArtistName(name)
                    navController.toUI(UI.ArtistInfo)
                }
            }
            AlbumScreen(
                albumName, songs, album.cover, album.year, navController,
                sample = current.sample,
                barColors = barColors,
                onBack = onBack ?: { navController.safePopBackStack(); Unit },
                onOpenArtist = ::openArtist
            ) { highlight ->
                item {
                    AlbumDivider()
                }

                // 按碟号分组展示，多碟专辑显示碟片标题
                var nextDiscStart = 0
                discGroups.forEach { (disc, discSongs) ->
                    val discStart = nextDiscStart
                    nextDiscStart += discSongs.size
                    if (isMultiDisc) {
                        item("disc_header_$disc") {
                            Text(
                                text = "碟片 $disc",
                                fontSize = 15.sp,
                                modifier = Modifier
                                    .padding(horizontal = 20.dp)
                                    .padding(top = 12.dp, bottom = 6.dp)
                                    .alpha(0.5f)
                            )
                        }
                    }
                    itemsIndexed(
                        discSongs,
                        contentType = { _, _ -> "album_track" },
                        key = { idx, music -> "disc${disc}_${idx}_${music.uri?.toString() ?: music.mediaId ?: "album_song"}" }
                    ) { index, music ->
                        AlbumSongsItem(
                            music = music,
                            mainArtists = mainArtists,
                            highlightColor = highlight,
                            isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                        ) {
                            scope.launch(Dispatchers.IO) {
                                MediaController.prepare(music, songs, queueIndex = discStart + index)
                            }
                        }
                        if (disc != album.lastDisc || index != discSongs.lastIndex) {
                            val ink = LocalContentColor.current
                            Spacer(
                                Modifier.fillMaxWidth().padding(start = 54.dp, end = 20.dp)
                                    .height(0.5.dp).background(ink.copy(alpha = ink.alpha * 0.25f))
                            )
                        }
                    }
                }

                item {
                    AlbumDivider()
                }

                item("AlbumInfo_others") {
                    Text(
                        text = "$songCount 首歌曲，约 $totalMinutes 分钟",
                        fontSize = 15.sp, modifier = Modifier
                            .alpha(0.62f)
                            .padding(horizontal = 20.dp)
                            .padding(top = 18.dp)
                    )
                }

                // 参与歌手
                if (albumArtists.isNotEmpty()) {
                    item("AlbumArtists_header") {
                        Spacer(Modifier.height(24.dp))
                        AlbumDivider()
                        Text(stringResource(R.string.page_library_artists), fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 8.dp))
                    }
                    itemsIndexed(albumArtists, key = { _, artist -> "artist_$artist" }, contentType = { _, _ -> "artist" }) { _, artist ->
                        val artistSongs = credits[artist].orEmpty()
                        val artistCover = LibraryIndexCache.peekArtistCovers(library)?.get(artist)
                            ?: artistSongs.firstNotNullOfOrNull { it.thumb }
                        val context = LocalContext.current
                        val avatarRequest = remember(context, artistCover) {
                            val key = artworkCacheKey(artistCover, ImageQuality.LOW)
                            ImageRequest.Builder(context)
                                .data(artistCover)
                                .size(128)
                                .precision(Precision.INEXACT)
                                .allowHardware(true)
                                .memoryCacheKey(key)
                                .placeholderMemoryCacheKey(key)
                                .error(R.drawable.songcredits_monogram_person)
                                .placeholder(R.drawable.songcredits_monogram_person)
                                .fallback(R.drawable.songcredits_monogram_person)
                                .build()
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                openArtist(artist)
                            }.padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = avatarRequest,
                                contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(52.dp).clip(CircleShape)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(artist, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (credits.containsKey(artist)) "${artistSongs.size} 首" else "", fontSize = 12.sp, modifier = Modifier.alpha(0.4f).padding(top = 2.dp))
                            }
                        }
                    }
                }
            }
        }
    }

/**
 * 专辑页面的横向分割线
 */
@Composable
private fun AlbumDivider(modifier: Modifier = Modifier) =
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .alpha(0.2f)
            .height(0.5.dp)
            .background(LocalContentColor.current)
    )

@Composable
private fun AlbumSongsItem(
    modifier: Modifier = Modifier,
    music: YosMediaItem,
    mainArtists: List<String>,
    highlightColor: Color,
    isDownloaded: Boolean = false,
    onClick: () -> Unit
) {
    val isPlaying by remember(music.uri) {
        derivedStateOf { music.uri != null && MediaController.musicPlaying.value?.uri == music.uri }
    }
    val normalColor = LocalContentColor.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FavoriteTrackStar(
            isFavorite = FavPlayListLibrary.isFavorite(music),
            tint = normalColor.copy(alpha = 0.68f)
        )
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
            if (isPlaying) {
                NowPlayingAudioBars(
                    isActivelyPlaying = MediaViewModelObject.isPlaying.value,
                    color = normalColor
                )
            } else {
                Text(
                    text = music.trackNumber?.toString() ?: "-",
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = normalColor.copy(alpha = normalColor.alpha * 0.45f)
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))

        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                text = music.title ?: defaultTitle,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                modifier = if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE) else Modifier,
                lineHeight = 20.sp,
                color = if (isPlaying) highlightColor else normalColor
            )
            val needShowArtists = remember(music.artists, mainArtists) {
                !mainArtists.containsAll(music.artistsList ?: defaultArtists)
            }
            if (needShowArtists) {
                Text(
                    text = music.artistsName ?: defaultArtistsName,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                    modifier = if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                        else Modifier,
                    lineHeight = 16.sp,
                    color = normalColor.copy(alpha = 0.64f)
                )
            }
        }
        if (isDownloaded) OfflineDownloadedBadge(Modifier.padding(start = 6.dp, end = 2.dp))
        SongMenuIcon(music, showArtistMenuItem = false, showAlbumMenuItem = false)
    }
}
