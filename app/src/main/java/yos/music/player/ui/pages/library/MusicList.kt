package yos.music.player.ui.pages.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.OfflineDownloadedBadge
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.songMenuTrigger
import yos.music.player.ui.theme.withNight

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicList(
    music: YosMediaItem,
    navController: NavController? = null,
    showRemoveFromPlaylist: Boolean = false,
    isDownloaded: Boolean = false,
    itemClick: () -> Unit
) {
    val isPlaying by remember(music.uri) {
        derivedStateOf { MediaController.musicPlaying.value?.uri == music.uri }
    }
    val highlightColor = MaterialTheme.colorScheme.primary
    val normalColor = Color.Black withNight Color.White
    val subtitleText = remember(music.artists, music.album) {
        buildString {
            append(music.artistsName ?: defaultArtistsName)
            music.album?.let { append(" · $it") }
        }
    }

    Row(
        modifier = Modifier
            .height(64.dp).fillMaxWidth()
            .songMenuTrigger(onClick = itemClick, onLongClick = {})
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShadowImageWithCache(
            dataLambda = { music.thumb }, contentDescription = null,
            modifier = Modifier.size(52.dp), cornerRadius = 3.5.dp,
            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
        )
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                text = music.title ?: defaultTitle,
                modifier = Modifier
                    .padding(bottom = 1.dp)
                    .then(
                        if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                        else Modifier
                    ),
                maxLines = 1,
                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                fontSize = 16.sp, lineHeight = 16.sp,
                color = if (isPlaying) highlightColor else normalColor
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isDownloaded) {
                    OfflineDownloadedBadge()
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = subtitleText,
                    modifier = Modifier
                        .then(
                            if (isPlaying) Modifier.graphicsLayer().basicMarquee(iterations = Int.MAX_VALUE)
                            else Modifier
                        ),
                    maxLines = 1,
                    overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                    fontSize = 13.sp, lineHeight = 13.sp,
                    color = if (isPlaying) highlightColor.copy(alpha = 0.35f)
                        else normalColor.copy(alpha = normalColor.alpha * 0.5f)
                )
            }
        }
        SongMenuIcon(music, navController, showRemoveFromPlaylist = showRemoveFromPlaylist)
    }
}