package yos.music.player.ui.pages.library.albums

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import yos.music.player.ui.widgets.basic.ShadowImage
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.theme.isLandscape
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.utils.lrc.LyricCardBackground
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.displayArtists
import yos.music.player.ui.widgets.effects.ARTWORK_TEXTURE_SIZE
import yos.music.player.ui.widgets.rememberNowPlayingArtwork

// Cache the untinted sample so changing theme never requires reading the cover again.
private val albumTints = LruCache<Uri, Int>(96)

@Composable
internal fun rememberAlbumSurface(firstTrack: YosMediaItem, dark: Boolean): Color {
    val neutral = if (dark) Color(0xFF101014) else Color(0xFFF8F7F9)
    val uri = firstTrack.thumb ?: return neutral
    val context = LocalContext.current.applicationContext
    val tint by key(uri) {
        produceState<Int?>(albumTints.get(uri)) {
            if (value != null) return@produceState
            value = withContext(Dispatchers.Default) {
                // Same software thumbnail as the playback texture. WebDAV scans
                // supply a cached cover URI, never request the audio file here.
                val request = ImageRequest.Builder(context).data(uri)
                    .size(ARTWORK_TEXTURE_SIZE).allowHardware(false).build()
                val drawable = context.imageLoader.execute(request).drawable as? BitmapDrawable
                    ?: return@withContext null
                val sample = Bitmap.createScaledBitmap(drawable.bitmap, 24, 24, true)
                val pixels = IntArray(24 * 24)
                sample.getPixels(pixels, 0, 24, 0, 0, 24, 24)
                val corners = LyricCardBackground.palette(pixels, 24, 24).corners
                val top = ColorUtils.blendARGB(corners[0], corners[1], 0.5f)
                val bottom = ColorUtils.blendARGB(corners[2], corners[3], 0.5f)
                ColorUtils.blendARGB(top, bottom, 0.56f).also { albumTints.put(uri, it) }
            }
        }
    }
    return tint?.let { Color(it).copy(alpha = if (dark) 0.21f else 0.23f).compositeOver(neutral) }
        ?: neutral
}

@Composable
internal fun AlbumHero(
    albumName: String,
    firstTrack: YosMediaItem,
    year: Int?,
    surface: Color,
    modifier: Modifier = Modifier
) {
    val ink = if (surface.luminance() > 0.5f) Color.Black else Color.White
    val bars = WindowInsets.statusBars
    val artist = remember(firstTrack.albumArtists, firstTrack.artists) {
        (firstTrack.albumArtists?.takeIf { it.isNotBlank() } ?: firstTrack.artists)
            ?.displayArtists()?.takeIf { it.isNotBlank() } ?: defaultArtistsName
    }
    val quality = when (firstTrack.mimeType?.lowercase()) {
        "audio/flac", "audio/x-flac", "audio/alac", "audio/ape" -> stringResource(R.string.music_quality_lossless)
        else -> null
    }
    val caption = remember(firstTrack.genre, year, quality) {
        listOfNotNull(firstTrack.genre?.trim()?.takeIf { it.isNotEmpty() }, year?.toString(), quality)
            .joinToString(" · ")
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (isLandscape()) {
            // Leave room for title, actions and mini player on a landscape phone.
            val available = (LocalConfiguration.current.screenHeightDp - 276).coerceAtLeast(88).dp
            ShadowImage(
                dataLambda = { firstTrack.thumb }, contentDescription = null,
                modifier = Modifier.padding(top = 18.dp).widthIn(max = minOf(382.dp, available / 0.55f)).fillMaxWidth(0.55f),
                cornerRadius = 8.dp, imageQuality = ImageQuality.RAW
            )
        } else {
            Image(
                painter = key(firstTrack.thumb) { rememberNowPlayingArtwork(firstTrack.thumb) },
                contentDescription = null,
                modifier = Modifier.fillMaxWidth()
                    .layout { measurable, constraints ->
                        val height = minOf(constraints.maxWidth, 540.dp.roundToPx(), constraints.maxHeight)
                        val image = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                        layout(image.width, image.height) { image.place(0, 0) }
                    }
                    .drawWithCache {
                        // Fade to a completely solid surface before the text. Printed
                        // titles on the cover must never show through the album title.
                        val clear = surface.copy(alpha = 0f)
                        val status = (bars.getTop(this) / size.height.coerceAtLeast(1f)).coerceIn(0.01f, 0.28f)
                        val fade = Brush.verticalGradient(
                            0f to surface.copy(alpha = 0.9f),
                            status to surface.copy(alpha = 0.75f),
                            status + 0.09f to clear,
                            0.68f to clear,
                            0.8f to surface.copy(alpha = 0.12f),
                            0.93f to surface.copy(alpha = 0.76f),
                            1f to surface
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(fade)
                        }
                    }
            )
        }
        Text(
            text = albumName, color = ink, fontSize = 21.sp, lineHeight = 27.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp, start = 20.dp, end = 20.dp)
        )
        Text(
            text = artist, color = ink, fontSize = 17.sp, lineHeight = 23.sp,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp, start = 20.dp, end = 20.dp)
        )
        if (caption.isNotEmpty()) {
            Text(
                text = caption, color = ink.copy(alpha = 0.7f), fontSize = 12.sp, lineHeight = 17.sp,
                fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp, start = 18.dp, end = 18.dp)
            )
        }
    }
}
