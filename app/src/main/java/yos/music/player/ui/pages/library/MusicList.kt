package yos.music.player.ui.pages.library

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.LocalBackgroundUiPaused
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.widgets.basic.FavoriteTrackStar
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.NowPlayingAudioBars
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import kotlin.math.abs

private val MusicRowCoverShape = YosRoundedCornerShape(10.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicList(
    music: YosMediaItem,
    navController: NavController? = null,
    showRemoveFromPlaylist: Boolean = false,
    isDownloaded: Boolean = false,
    artistContext: String? = null,
    itemClick: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val isPlaying by remember(music.uri) {
        derivedStateOf { music.uri != null && MediaController.musicPlaying.value?.uri == music.uri }
    }
    val highlightColor = MaterialTheme.colorScheme.primary
    val normalColor = MaterialTheme.colorScheme.onBackground
    val rowBg = MaterialTheme.colorScheme.background
    val subtitleText = remember(music.artists, music.album, artistContext) {
        val artist = if (artistContext == null) music.artistsName ?: defaultArtistsName
            else music.artistsName?.takeUnless { it == artistContext }
        listOfNotNull(artist, music.album?.takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    val offsetX = remember(music.uri) { Animatable(0f) }
    val maxPullPx = with(density) { 88.dp.toPx() }
    val thresholdPx = with(density) { 60.dp.toPx() }
    val isFav by remember(music.uri) { derivedStateOf { FavPlayListLibrary.isFavorite(music) } }
    val showSwipeBg by remember(offsetX) { derivedStateOf { abs(offsetX.value) > 1f } }
    val swipePositive by remember(offsetX) { derivedStateOf { offsetX.value > 0f } }
    val marqueeActive = isPlaying && !LocalBackgroundUiPaused.current.value

    Box(Modifier.fillMaxWidth().height(66.dp).clipToBounds()) {
        if (showSwipeBg) {
            if (swipePositive) {
                Row(
                    Modifier
                        .matchParentSize()
                        .background(highlightColor)
                        .padding(start = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("下一首", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Row(
                    Modifier
                        .matchParentSize()
                        .background(Color(0xFFFF2D55))
                        .padding(end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        if (isFav) "取消喜爱" else "喜爱",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isFav) Icons.Filled.FavoriteBorder else Icons.Filled.Favorite,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .height(66.dp).fillMaxWidth()
                .graphicsLayer { translationX = offsetX.value }
                .drawBehind { if (abs(offsetX.value) > 0.5f) drawRect(rowBg) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        val next = (offsetX.value + delta * 0.72f).coerceIn(-maxPullPx, maxPullPx)
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            offsetX.snapTo(next)
                        }
                    },
                    onDragStopped = {
                        val finalOffset = offsetX.value
                        if (finalOffset >= thresholdPx) {
                            Vibrator.click(context)
                            MediaController.playNext(music) {
                                Toast.makeText(context, "已添加到下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        } else if (finalOffset <= -thresholdPx) {
                            Vibrator.click(context)
                            val wasFav = FavPlayListLibrary.isFavorite(music)
                            FavPlayListLibrary.toggle(music)
                            Toast.makeText(
                                context,
                                if (wasFav) "已从喜爱移除" else "已添加到喜爱",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        scope.launch {
                            offsetX.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 500f))
                        }
                    }
                )
                .clickable(onClick = itemClick)
                .padding(start = 6.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FavoriteTrackStar(isFavorite = isFav, tint = highlightColor)
            Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
                ShadowImageWithCache(
                    dataLambda = { music.thumb }, contentDescription = null,
                    modifier = Modifier.size(50.dp), cornerRadius = 10.dp,
                    shadowAlpha = 0f, imageQuality = ImageQuality.LOW
                )
                if (isPlaying) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .clip(MusicRowCoverShape)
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
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = music.title ?: defaultTitle,
                    modifier = Modifier
                        .padding(bottom = 1.dp)
                        .then(
                            if (marqueeActive) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                            else Modifier
                        ),
                    maxLines = 1,
                    overflow = if (marqueeActive) TextOverflow.Visible else TextOverflow.Ellipsis,
                    fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium,
                    color = if (isPlaying) highlightColor else normalColor
                )
                if (subtitleText.isNotEmpty()) {
                    Text(
                        text = subtitleText,
                        modifier = Modifier
                            .then(
                                if (marqueeActive) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                                else Modifier
                            ),
                        maxLines = 1,
                        overflow = if (marqueeActive) TextOverflow.Visible else TextOverflow.Ellipsis,
                        fontSize = 13.sp, lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (isDownloaded) OfflineDownloadedBadge(Modifier.padding(start = 6.dp, end = 2.dp))
            SongMenuIcon(
                music, navController, showArtistMenuItem = artistContext == null,
                showAlbumMenuItem = artistContext == null, showRemoveFromPlaylist = showRemoveFromPlaylist
            )
        }
    }
}
