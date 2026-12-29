package yos.music.player.ui.pages.library.albums

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import yos.music.liquidglass.LiquidGlassBlurDirection
import yos.music.liquidglass.liquidGlassProgressiveBlur
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.displayArtists
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImage
import yos.music.player.ui.widgets.rememberNowPlayingArtwork

internal val AlbumCoverLimit = 540.dp

@Composable
internal fun AlbumHero(
    albumName: String,
    firstTrack: YosMediaItem,
    cover: Uri?,
    year: Int?,
    surface: Color,
    blur: Boolean,
    coverModifier: Modifier = Modifier
) {
    val ink = if (surface.luminance() > 0.5f) Color.Black else Color.White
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
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (isLandscape()) {
            // Leave room for title, actions and mini player on a landscape phone.
            val available = (LocalConfiguration.current.screenHeightDp - 276).coerceAtLeast(88).dp
            ShadowImage(
                dataLambda = { cover }, contentDescription = null,
                modifier = Modifier.padding(top = 18.dp).widthIn(max = minOf(382.dp, available / 0.55f)).fillMaxWidth(0.55f),
                cornerRadius = 8.dp, imageQuality = ImageQuality.RAW
            )
        } else {
            AlbumCover(cover, surface, blur, coverModifier)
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

@Composable
private fun AlbumCover(thumb: Uri?, surface: Color, blur: Boolean, modifier: Modifier) {
    val artwork = rememberLiquidGlassBackdropState()
    Box(
        Modifier.fillMaxWidth().layout { measurable, constraints ->
            val height = minOf(constraints.maxWidth, AlbumCoverLimit.roundToPx(), constraints.maxHeight)
            val image = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
            layout(image.width, image.height) { image.place(0, 0) }
        }
    ) {
        Image(
            painter = key(thumb) { rememberNowPlayingArtwork(thumb) },
            contentDescription = null,
            modifier = Modifier.matchParentSize().then(modifier)
                .liquidGlassSource(artwork, enabled = blur, backgroundColor = surface)
        )
        // Both the source and its bottom strip belong to the same lazy item.
        // Neither the text nor the controls can bleed back into the cover.
        Spacer(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.29f)
                .clipToBounds()
                .drawWithCache {
                    val edge = Brush.verticalGradient(
                        0f to surface.copy(alpha = 0f),
                        0.22f to surface.copy(alpha = 0.035f),
                        0.42f to surface.copy(alpha = 0.16f),
                        0.62f to surface.copy(alpha = 0.47f),
                        0.8f to surface.copy(alpha = 0.82f),
                        0.93f to surface.copy(alpha = 0.98f),
                        1f to surface
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(edge)
                    }
                }
                .then(
                    if (blur) Modifier.liquidGlassProgressiveBlur(
                        backdrop = artwork,
                        maxBlurDp = 16f,
                        curveExponent = 0.94f,
                        direction = LiquidGlassBlurDirection.BOTTOM_TO_TOP,
                        enabledOverride = true
                    ) else Modifier
                )
        )
    }
}
