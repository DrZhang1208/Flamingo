package yos.music.player.ui.pages.library.albums

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import yos.music.player.ui.UI
import yos.music.player.ui.toUI
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.BATCH_DOWNLOAD_CONFIRM_THRESHOLD
import yos.music.player.ui.widgets.basic.BatchDownloadConfirmDialog
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.ShadowImage
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.basic.triggerBatchDownloadWithFeedback
import yos.music.player.ui.widgets.effects.ShadowType

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AlbumInfo(
    navController: NavController,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedContentScope: AnimatedContentScope? = null,
    onBack: (() -> Unit)? = null,
    paneAlbumName: String? = null,
    // 横屏资料库右栏内打开艺人：非空时点击艺人不走路由
    onOpenArtist: ((String) -> Unit)? = null
) =
    Box(
        Modifier
            .fillMaxSize()
        /*.statusBarsPadding()*/
    ) {
        val albumName = paneAlbumName ?: rememberSaveable { LibraryObject.getTargetAlbumName() }
        val library = MusicLibrary.songs
        val rawSongs = remember(albumName, library) {
            if (albumName.isEmpty()) emptyList() else MusicLibrary.Album[albumName]
        }
        val hideMusic = albumName.isEmpty() || rawSongs.isEmpty()
        if (hideMusic) {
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
            val songs = remember(rawSongs) {
                rawSongs.sortedWith(
                    compareBy<YosMediaItem>({ it.discNumber ?: 1 }, { it.trackNumber ?: 0 }, { it.title })
                )
            }
            val discGroups = remember(songs) {
                songs.groupBy { it.discNumber ?: 1 }.toSortedMap()
            }
            val isMultiDisc = discGroups.size > 1

            val mainArtists = remember(songs) { songs.firstOrNull()?.artistsList ?: defaultArtists }
            val albumArtists = remember(songs) { songs.flatMap { it.artistsList ?: emptyList() }.distinct().sorted() }

            val credits by produceState<Map<String, List<YosMediaItem>>>(emptyMap(), albumArtists, library) {
                if (albumArtists.isEmpty()) return@produceState
                value = withContext(Dispatchers.Default) {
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

            val (songCount, totalMinutes) = remember(songs) {
                val totalDuration = songs.sumOf { it.duration }
                val totalMinutes = totalDuration / 60000
                val songCount = songs.size
                songCount to totalMinutes
            }

            val scope = rememberCoroutineScope()
            val context = LocalContext.current
            val completedUris by OfflineDownloadManager.completedUris.collectAsState()
            val showBatchConfirm = remember { mutableStateOf(false) }
            val hasRemoteSongs = remember(songs) { songs.any { it.serverId != null } }
            val allRemoteDownloaded = remember(songs, completedUris) {
                hasRemoteSongs && songs.all { it.serverId == null || it.uri?.toString() in completedUris }
            }

            if (showBatchConfirm.value) {
                val pendingBatch = songs.filter { it.serverId != null && it.uri?.toString() !in completedUris }
                BatchDownloadConfirmDialog(
                    pendingCount = pendingBatch.size,
                    title = "下载整张专辑",
                    onConfirm = { triggerBatchDownloadWithFeedback(pendingBatch, context) },
                    onDismiss = { showBatchConfirm.value = false }
                )
            }

            Title(
                title = albumName,
                onBack = onBack,
                showLargeTitle = false,
                rightBarIcon = if (hasRemoteSongs) {
                    {
                        TitleBarIcon(
                            icon = if (allRemoteDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            onBack = {
                                val pendingBatch = songs.filter { it.serverId != null && it.uri?.toString() !in completedUris }
                                if (pendingBatch.size > BATCH_DOWNLOAD_CONFIRM_THRESHOLD) {
                                    showBatchConfirm.value = true
                                } else {
                                    val target = if (pendingBatch.isNotEmpty()) pendingBatch else songs.filter { it.serverId != null }
                                    triggerBatchDownloadWithFeedback(target, context)
                                }
                            }
                        )
                    }
                } else null
            ) {
                item("AlbumInfo") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 9.5.dp)
                            .padding(horizontal = 18.dp)
                            .statusBarsPadding(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        /*with(sharedTransitionScope) {*/
                        ShadowImage(
                            modifier = if (isLandscape()) {
                                // 依据右栏实际可用宽度缩放，避免固定边距挤掉整个封面。
                                Modifier.widthIn(max = 382.dp).fillMaxWidth(0.55f)
                            } else Modifier.fillMaxWidth().padding(horizontal = 54.5.dp)
                            /*.sharedElement(
                                sharedTransitionScope.rememberSharedContentState(key = "image-$albumName"),
                                animatedVisibilityScope = animatedContentScope
                            )*/,
                            dataLambda = { songs.getOrNull(0)?.thumb },
                            contentDescription = null,
                            cornerRadius = 7.dp,
                            imageQuality = ImageQuality.RAW,
                            shadowType = ShadowType.Medium
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            text = albumName,
                            fontSize = 17.5.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 23.5.sp,
                            color = MaterialTheme.colorScheme.primary
                        )

                        val albumYear = remember(rawSongs) { MusicLibrary.inferAlbumYear(rawSongs) }
                        Text(
                            text = if (albumYear != null) "ALBUM · $albumYear" else "ALBUM",
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .alpha(0.4f)
                                .padding(top = 2.dp)
                        )

                        YosWrapper {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp, bottom = 15.dp)
                                    // 横屏挖孔让位：播放/随机按钮行右缘缩进
                                    .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current)
                            ) {

                                NormalButton(
                                    icon = painterResource(id = R.drawable.button_icon_play),
                                    label = stringResource(id = R.string.normal_button_play),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (songs.isNotEmpty()) {
                                        scope.launch(Dispatchers.IO) {
                                            MediaController.prepare(
                                                songs.first(),
                                                songs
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
                                    if (songs.isNotEmpty()) {
                                        scope.launch(Dispatchers.IO) {
                                            MediaController.prepare(
                                                songs.random(),
                                                songs,
                                                shuffleModeEnabled = true
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    AlbumDivider()
                }

                // 按碟号分组展示，多碟专辑显示碟片标题
                discGroups.forEach { (disc, discSongs) ->
                    if (isMultiDisc) {
                        item("disc_header_$disc") {
                            Text(
                                text = "碟片 $disc",
                                fontSize = 15.sp,
                                modifier = Modifier
                                    .padding(horizontal = 18.dp)
                                    .padding(top = 12.dp, bottom = 6.dp)
                                    .alpha(0.5f)
                            )
                        }
                    }
                    val discSongsSorted = discSongs.sortedWith(compareBy({ it.trackNumber ?: 0 }, { it.title }))
                    itemsIndexed(
                        discSongsSorted,
                        key = { idx, music -> "disc${disc}_${idx}_${music.uri?.toString() ?: music.mediaId ?: "album_song"}" }
                    ) { index, music ->
                        key(music) {
                            AlbumSongsItem(
                                music = music,
                                mainArtists = mainArtists,
                                isDownloaded = music.serverId != null && music.uri?.toString() in completedUris
                            ) {
                                scope.launch(Dispatchers.IO) {
                                    MediaController.prepare(
                                        music,
                                        songs
                                    )
                                }
                            }
                        }

                        key(index) {
                            val isLastInDisc = index == discSongs.size - 1
                            val isLastOverall = disc == discGroups.keys.last() && isLastInDisc
                            if (!isLastOverall) {
                                Spacer(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 50.dp, end = 18.dp)
                                        .alpha(0.25f)
                                        .height(0.5.dp)
                                        .background(Color.Black withNight Color.White)
                                )
                            }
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
                            .alpha(0.4f)
                            .padding(horizontal = 18.dp)
                            .padding(top = 18.dp)
                    )
                }

                // 参与歌手
                if (albumArtists.isNotEmpty()) {
                    item("AlbumArtists_header") {
                        Spacer(Modifier.height(24.dp))
                        AlbumDivider()
                        Text("歌手", fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 8.dp))
                    }
                    itemsIndexed(albumArtists, key = { _, artist -> artist }) { _, artist ->
                        val artistSongs = credits[artist].orEmpty()
                        val artistCover = artistSongs.firstOrNull()?.thumb
                        Row(
                            Modifier.fillMaxWidth() .clickable {
                                if (onOpenArtist != null) {
                                    onOpenArtist(artist)
                                } else {
                                    yos.music.player.data.objects.LibraryObject.setTargetArtistName(artist)
                                    navController.toUI(UI.ArtistInfo)
                                }
                            }.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(LocalContext.current).data(artistCover).size(96).build(),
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

                item("album_bottom_navbar") {
                    Spacer(modifier = Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp))
                }
            }
        }
    }

@Composable
fun NormalButton(icon: Painter, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .background(
                color = (Color.LightGray withNight Color.DarkGray).copy(alpha = 0.25f),
                shape = shape
            )
            .clip(shape)
            .clickable(onClick = onClick)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            fontSize = 17.sp
        )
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
            .padding(horizontal = 18.dp)
            .alpha(0.2f)
            .height(0.5.dp)
            .background(Color.Black withNight Color.White)
    )

@Composable
private fun AlbumSongsItem(
    modifier: Modifier = Modifier,
    music: YosMediaItem,
    mainArtists: List<String>,
    isDownloaded: Boolean = false,
    onClick: () -> Unit
) {
    val isPlaying = MediaController.musicPlaying.value?.uri == music.uri
    val highlightColor = MaterialTheme.colorScheme.primary
    val normalColor = Color.Black withNight Color.White

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            contentAlignment = Alignment.TopCenter, modifier = Modifier
                .width(24.dp)
                .fillMaxHeight()
        ) {
            Text(
                text = "${music.trackNumber?:"-"}",
                fontSize = 16.sp,
                modifier = Modifier.alpha(0.4f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) highlightColor else normalColor
            )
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
            YosWrapper {
                val needShowArtists = remember(music) {
                    derivedStateOf {
                        !mainArtists.containsAll(music.artistsList ?: defaultArtists)
                    }
                }
                if (needShowArtists.value || isDownloaded) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isDownloaded) {
                            OfflineDownloadedBadge()
                            Spacer(Modifier.width(4.dp))
                        }
                        if (needShowArtists.value) {
                            Text(
                                text = music.artistsName ?: defaultArtistsName,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .alpha(0.4f)
                                    .then(
                                        if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                                        else Modifier
                                    ),
                                lineHeight = 16.sp,
                                color = if (isPlaying) highlightColor.copy(alpha = 0.7f) else normalColor.copy(alpha = 0.7f)
                            )
                        } else {
                            Text(
                                text = "已下载",
                                fontSize = 11.sp,
                                color = Color(0xFF10B981).copy(alpha = 0.85f),
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }
        SongMenuIcon(music, showArtistMenuItem = false, showAlbumMenuItem = false)
    }
}
