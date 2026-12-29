package yos.music.player.ui.pages.library.artists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.sortArtistTracks
import yos.music.player.ui.pages.MusicSectionTitle
import yos.music.player.ui.pages.library.LibraryDivider
import yos.music.player.ui.pages.library.LibraryPlaybackActions
import yos.music.player.ui.pages.library.MusicList
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.pages.library.shuffleLibrarySongs
import yos.music.player.ui.pages.library.LibraryDownloadButton
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultAlbum
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.UI
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.Title

private class ArtistAlbum(val name: String, val tracks: List<YosMediaItem>, val year: Int?)
private class ArtistDetail(val songs: List<YosMediaItem>, val albums: List<ArtistAlbum>) {
    val minutes = songs.sumOf { it.duration } / 60000
    val cover = songs.asSequence().filter { it.thumb != null }
        .maxByOrNull { MusicLibrary.getPlayCount(it.uri) }?.thumb
}

// 年份沿用整张专辑的统计口径，封面和数量只取该艺人的歌曲。
// 一次归集相关专辑，避免每个专辑及其可见行都重新遍历曲库。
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

@Composable
fun ArtistInfo(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    paneArtistName: String? = null,
    // 横屏资料库右栏内打开专辑：非空时点击专辑不走路由
    onOpenAlbum: ((String) -> Unit)? = null
) {
    val artistName = paneArtistName ?: rememberSaveable { LibraryObject.getTargetArtistName() }
    val library = MusicLibrary.songs
    val detail by key(artistName) {
        produceState<ArtistDetail?>(null, LibraryRef(library)) {
            value = withContext(Dispatchers.Default) {
                val index = LibraryIndexCache.peekArtists(library)
                val tracks = if (index != null) index[artistName]?.songs.orEmpty()
                    else library.filter { artistName in (it.artistsList ?: defaultArtists) }
                val sorted = sortArtistTracks(tracks)
                ArtistDetail(sorted, artistAlbums(sorted, library))
            }
        }
    }
    val artist = detail
    val songs = artist?.songs.orEmpty()
    val albums = artist?.albums.orEmpty()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val coverRequest = remember(context, artist?.cover) {
        ImageRequest.Builder(context).data(artist?.cover).size(512)
            .placeholder(R.drawable.songcredits_monogram_person)
            .fallback(R.drawable.songcredits_monogram_person)
            .error(R.drawable.songcredits_monogram_person)
            .crossfade(true).build()
    }
    val completedUris by OfflineDownloadManager.completedUris.collectAsState()
    val songCount = songs.size
    val totalMinutes = artist?.minutes ?: 0L
    Title(
        title = artistName,
        onBack = onBack,
        showLargeTitle = false,
        rightBarIcon = { LibraryDownloadButton(songs, completedUris, "下载艺人歌曲") }
    ) {
        item("ArtistHeader") {
            Column(
                Modifier.fillMaxWidth().padding(top = 10.dp, start = 20.dp,
                    end = 20.dp + LocalLandscapeEndInset.current),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AsyncImage(
                    model = coverRequest, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(if (isLandscape()) 112.dp else 168.dp).clip(CircleShape)
                )
                Text(
                    text = artistName, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, lineHeight = 28.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp)
                )
                if (artist != null) {
                    Text(
                        stringResource(R.string.page_library_artist_counts, songCount, albums.size),
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            LibraryPlaybackActions(
                enabled = songs.isNotEmpty(),
                onPlay = {
                    songs.firstOrNull()?.let { first ->
                        scope.launch(Dispatchers.IO) { MediaController.prepare(first, songs, queueIndex = 0) }
                    }
                },
                onShuffle = { scope.launch(Dispatchers.IO) { shuffleLibrarySongs(songs) } }
            )
        }

        item { LibraryDivider(start = 20.dp) }

        itemsIndexed(songs, contentType = { _, _ -> "artist_track" }, key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "artist_song"}" }) { index, music ->
            key(music) {
                MusicList(
                    music = music,
                    artistContext = artistName,
                    isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                ) {
                    scope.launch(Dispatchers.IO) { MediaController.prepare(music, songs, queueIndex = index) }
                }
            }
            if (index < songs.lastIndex) LibraryDivider(start = 82.dp)
        }

        item { LibraryDivider(start = 20.dp) }

        item("ArtistInfo_others") {
            Text(stringResource(R.string.page_library_album_info_others, songCount, totalMinutes), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp).padding(top = 16.dp))
        }

        // 参与专辑
        if (albums.isNotEmpty()) {
            item("ArtistAlbums_header") {
                MusicSectionTitle(stringResource(R.string.page_library_albums))
            }
            itemsIndexed(albums, key = { _, row -> "album_${row.name}" }, contentType = { _, _ -> "album" }) { _, row ->
                val album = row.name
                val albumCover = row.tracks.firstOrNull()?.thumb
                val year = row.year
                Row(
                    Modifier.fillMaxWidth().clickable {
                        if (onOpenAlbum != null) {
                            onOpenAlbum(album)
                        } else {
                            LibraryObject.setTargetAlbumName(album)
                            navController.toUI(UI.AlbumInfo)
                        }
                    }.padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ShadowImageWithCache(
                        dataLambda = { albumCover }, contentDescription = null, modifier = Modifier.size(58.dp),
                        cornerRadius = 11.dp, shadowAlpha = 0f, imageQuality = ImageQuality.LOW
                    )
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(album, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val info = buildString {
                            append("${row.tracks.size} 首")
                            if (year != null) append(" · $year")
                        }
                        Text(info, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}
