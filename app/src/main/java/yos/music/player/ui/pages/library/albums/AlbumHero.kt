package yos.music.player.ui.pages.library.albums

import android.graphics.ComposeShader
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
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
import yos.music.player.ui.widgets.nowPlayingArtworkRequest
import yos.music.player.ui.widgets.nowPlayingArtworkWidth

internal val AlbumCoverLimit = 540.dp

@Composable
internal fun AlbumHero(
    albumName: String,
    firstTrack: YosMediaItem,
    cover: Uri?,
    year: Int?
) {
    val ink = LocalContentColor.current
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
    val landscape = isLandscape()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (landscape) {
            // Leave room for title, actions and mini player on a landscape phone.
            val available = (LocalConfiguration.current.screenHeightDp - 276).coerceAtLeast(88).dp
            ShadowImage(
                dataLambda = { cover }, contentDescription = null,
                modifier = Modifier.padding(top = 18.dp).widthIn(max = minOf(382.dp, available / 0.55f)).fillMaxWidth(0.55f),
                cornerRadius = 8.dp, imageQuality = ImageQuality.RAW
            )
        } else {
            Spacer(Modifier.albumCoverSize())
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

private fun Modifier.albumCoverSize(): Modifier = fillMaxWidth().layout { measurable, constraints ->
    val height = minOf(constraints.maxWidth, AlbumCoverLimit.roundToPx(), constraints.maxHeight)
    val image = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(image.width, image.height) { image.place(0, 0) }
}

/** Match normal scroll exactly. Elastic travel belongs only to the foreground list. */
@Composable
internal fun AlbumBackdrop(
    state: LazyListState, cover: Uri?, surface: Color, sample: AlbumSample?,
    blur: Boolean, coverModifier: Modifier
) {
    // Keep the cover painter and its blur layers alive across the first-item boundary.
    // Match the actual title block, including wrapped titles and system font scaling.
    val heroHeight = remember(state) {
        derivedStateOf { state.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.size ?: 0 }
    }
    val colors = sample?.colors
    val edge = remember(colors, surface) {
        // Before API 28 a ComposeShader cannot combine two linear gradients.
        if (colors == null || Build.VERSION.SDK_INT < 28) null
        else colors.edge.map { surface.albumEdge(it) }
    }
    Column(
        Modifier.fillMaxWidth().wrapContentHeight(align = Alignment.Top, unbounded = true)
            .graphicsLayer {
                val visible = state.firstVisibleItemIndex == 0
                alpha = if (visible) 1f else 0f
                translationY = if (visible) -state.firstVisibleItemScrollOffset.toFloat() else -size.height
            }
    ) {
        AlbumCover(cover, sample, surface, edge, blur, coverModifier)
        if (edge != null) {
            Spacer(Modifier.fillMaxWidth().layout { measurable, constraints ->
                val coverHeight = minOf(constraints.maxWidth, AlbumCoverLimit.roundToPx())
                val height = (heroHeight.value - coverHeight).coerceAtLeast(0)
                val strip = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
                layout(strip.width, strip.height) { strip.place(0, 0) }
            }.drawWithCache {
                val band = Brush.horizontalGradient(edge)
                val fade = Brush.verticalGradient(
                    0f to surface.copy(alpha = 0f),
                    0.52f to surface.copy(alpha = 0.68f),
                    0.82f to surface.copy(alpha = 0.94f),
                    1f to surface
                )
                onDrawBehind {
                    drawRect(band)
                    drawRect(fade)
                }
            })
        }
    }
}

@Composable
private fun AlbumCover(
    thumb: Uri?, sample: AlbumSample?, surface: Color, edge: List<Color>?, blur: Boolean, modifier: Modifier
) {
    val artwork = rememberLiquidGlassBackdropState()
    val context = LocalContext.current
    val request = remember(context, thumb) {
        nowPlayingArtworkRequest(context, thumb, nowPlayingArtworkWidth(context))
    }
    val preview = remember(sample) {
        sample?.preview?.get()?.takeUnless { it.isRecycled }?.let { BitmapPainter(it.asImageBitmap()) }
    } ?: painterResource(R.drawable.placeholder_music_default_artwork)
    // The cover, its progressive blur and colour wash move as one. Reuse
    // their composite when scrolling or sampling the top glass buttons.
    val composite = if (blur) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        else Modifier
    Box(Modifier.albumCoverSize().then(composite)) {
        AsyncImage(
            model = request, placeholder = preview, error = preview,
            contentScale = ContentScale.Crop,
            contentDescription = null,
            modifier = Modifier.matchParentSize().then(modifier)
                .liquidGlassSource(artwork, enabled = blur, backgroundColor = surface)
        )
        // The artwork and its bottom strip share the same background layer.
        // Neither the text nor the controls can bleed back into the cover.
        if (blur) {
            Spacer(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.36f)
                    .clipToBounds()
                    .liquidGlassProgressiveBlur(
                        backdrop = artwork,
                        maxBlurDp = 16f,
                        curveExponent = 1.22f,
                        direction = LiquidGlassBlurDirection.BOTTOM_TO_TOP,
                        enabledOverride = true
                    )
            )
        }
        // Widen the colour blend independently of the more expensive blur.
        Spacer(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.52f)
                .drawWithCache {
                    val fade = LinearGradientShader(
                        from = Offset.Zero, to = Offset(0f, size.height),
                        colors = listOf(0f, 0.025f, 0.13f, 0.4f, 0.76f, 0.95f, 1f)
                            .map { surface.copy(alpha = it) },
                        colorStops = listOf(0f, 0.12f, 0.26f, 0.46f, 0.70f, 0.88f, 1f)
                    )
                    val tint = ShaderBrush(if (edge == null) fade else {
                        val band = LinearGradientShader(Offset.Zero, Offset(size.width, 0f), edge)
                        ComposeShader(band, fade, PorterDuff.Mode.DST_IN)
                    })
                    onDrawBehind { drawRect(tint) }
                }
        )
    }
}
