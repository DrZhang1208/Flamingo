package yos.music.player.ui.pages.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import yos.music.player.R
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.displayArtists
import yos.music.player.ui.pages.library.albums.loadAlbumSample
import yos.music.player.ui.pages.musicPress
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache

@Composable
internal fun LibraryPlaybackActions(enabled: Boolean, onPlay: () -> Unit, onShuffle: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current,
            top = 14.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(2) { index ->
            val play = index == 0
            val ink = if (play) Color.White else primary
            val action = if (enabled) Modifier.musicPress(if (play) onPlay else onShuffle)
                else Modifier.alpha(0.48f).semantics { disabled() }
            Row(
                Modifier.weight(1f).height(48.dp).then(action)
                    .clip(CircleShape).background(if (play) primary else primary.copy(alpha = 0.11f))
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(if (play) R.drawable.button_icon_play else R.drawable.button_icon_shuffle),
                    contentDescription = null, modifier = Modifier.size(22.dp), tint = ink)
                Text(stringResource(if (play) R.string.normal_button_play else R.string.normal_button_shuffle),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun LibraryAlbumTile(
    title: String, track: YosMediaItem?, modifier: Modifier = Modifier, count: Int? = null, onClick: () -> Unit
) {
    val artist = remember(track?.albumArtists, track?.artists) {
        (track?.albumArtists?.takeIf { it.isNotBlank() } ?: track?.artists)
            ?.displayArtists()?.takeIf { it.isNotBlank() } ?: defaultArtistsName
    }
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    Column(modifier.musicPress {
        // Start only on selection. Flinging through the grid does no palette work.
        track?.thumb?.let { uri -> scope.launch { loadAlbumSample(context, uri) } }
        onClick()
    }) {
        ShadowImageWithCache(
            dataLambda = { track?.thumb }, contentDescription = null,
            cornerRadius = 12.dp, shadowAlpha = 0f, imageQuality = ImageQuality.HIGH
        )
        Text(title, color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 7.dp), fontSize = 15.sp, lineHeight = 20.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val secondary = MaterialTheme.colorScheme.onSurfaceVariant
        Row(Modifier.fillMaxWidth()) {
            Text(artist, color = secondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (count != null) {
                Text(" · " + stringResource(R.string.page_library_album_desc, count),
                    color = secondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1)
            }
        }
    }
}
