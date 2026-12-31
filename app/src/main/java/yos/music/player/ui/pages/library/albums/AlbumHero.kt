package yos.music.player.ui.pages.library.albums

import android.graphics.ComposeShader
import android.graphics.Paint
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlin.math.roundToInt
import yos.music.liquidglass.LiquidGlassBlurDirection
import yos.music.liquidglass.liquidGlassProgressiveBlur
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.displayArtists
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.widgets.effects.ShadowType
import yos.music.player.ui.widgets.effects.dropShadow
import yos.music.player.ui.widgets.nowPlayingArtworkRequest
import yos.music.player.ui.widgets.nowPlayingArtworkWidth

internal val AlbumCoverLimit = 540.dp

// The extra height belongs to the backdrop only. The title stays 10dp below the square.
internal const val AlbumBleed = 0.10f
internal const val AlbumFadeHeight = 0.32f
internal const val AlbumBlurHeight = 0.29f
// The inexpensive colour wash extends well past the blur, even for a one-line title.
internal const val AlbumTintTail = 0.50f

internal fun albumBackdropHeight(side: Int, extra: Float = AlbumBleed) =
    side + (side * extra).roundToInt()

// A quintic curve flattens at both ends, including the join with the title background.
internal fun albumFade(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (10f + x * (6f * x - 15f))
}

// Keep the tint continuous when the first item leaves the lazy list. A short
// title (no caption, small font) can end before the last blurred row.
internal fun albumTintAlpha(heroHeight: Int, offset: Int, side: Float, bleed: Float): Float {
    val title = (heroHeight - side).coerceAtLeast(1f)
    val distance = maxOf(title - side * bleed, title * 0.5f)
    return albumFade((heroHeight + offset) / distance)
}

private val fadeAlphas = List(25) { albumFade(it / 24f) }

@Composable
internal fun AlbumHero(
    albumName: String,
    firstTrack: YosMediaItem,
    cover: Uri?,
    year: Int?,
    sample: AlbumSample?,
    statusInset: Dp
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
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val coverSize = if (landscape) {
            val available = (screenHeightDp - 276).coerceAtLeast(88).dp
            minOf(maxWidth * 0.52f, available, 240.dp)
        } else {
            minOf(maxWidth * 0.66f, 288.dp)
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(statusInset + if (landscape) 18.dp else 72.dp))
            AlbumArtworkCard(cover, sample, coverSize)
            Text(
                text = albumName, color = ink, fontSize = 22.sp, lineHeight = 28.sp,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 18.dp, start = 20.dp, end = 20.dp)
            )
            Text(
                text = artist, color = ink.copy(alpha = 0.88f), fontSize = 17.sp, lineHeight = 23.sp,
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
}

@Composable
private fun AlbumArtworkCard(cover: Uri?, sample: AlbumSample?, size: Dp) {
    val context = LocalContext.current
    val shape = remember { YosRoundedCornerShape(14.dp) }
    val request = remember(context, cover) {
        nowPlayingArtworkRequest(context, cover, nowPlayingArtworkWidth(context))
    }
    val preview = remember(sample) {
        sample?.preview?.get()?.takeUnless { it.isRecycled }?.let { BitmapPainter(it.asImageBitmap()) }
    } ?: painterResource(R.drawable.placeholder_music_default_artwork)
    AsyncImage(
        model = request,
        placeholder = preview,
        error = preview,
        fallback = preview,
        contentScale = ContentScale.Crop,
        contentDescription = null,
        modifier = Modifier
            .size(size)
            .dropShadow(shape, 0.22f, ShadowType.Large, false)
            .graphicsLayer {
                clip = true
                this.shape = shape
            }
            .drawWithCache {
                val outline = shape.createOutline(this.size, layoutDirection, this)
                val border = Color.White.copy(alpha = 0.10f)
                val stroke = Stroke(width = 0.75.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    drawOutline(outline = outline, color = border, style = stroke)
                }
            }
    )
}

internal fun Modifier.albumCoverSize(extra: Float = 0f): Modifier = fillMaxWidth().layout { measurable, constraints ->
    val side = minOf(constraints.maxWidth, AlbumCoverLimit.roundToPx())
    val height = minOf(albumBackdropHeight(side, extra), constraints.maxHeight)
    val image = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(image.width, image.height) { image.place(0, 0) }
}

/** Match normal scroll exactly. Elastic travel belongs only to the foreground list. */
@Composable
internal fun AlbumBackdrop(
    state: LazyListState, cover: Uri?, surface: Color, sample: AlbumSample?,
    extend: Boolean, coverModifier: Modifier
) {
    val colors = sample?.colors
    val edge = remember(colors, surface) {
        colors?.edge?.map { surface.albumEdge(it) }
    }
    val bleed = if (extend) AlbumBleed else 0f
    Box(
        Modifier.fillMaxWidth().wrapContentHeight(align = Alignment.Top, unbounded = true)
            .graphicsLayer {
                val hero = state.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }
                translationY = hero?.offset?.toFloat() ?: -size.height
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = if (hero == null) 0f else
                    albumTintAlpha(hero.size, hero.offset, minOf(size.width, AlbumCoverLimit.toPx()), bleed)
            }
            .albumCoverSize(if (edge == null) bleed else AlbumTintTail)
            .albumTint(surface, edge, bleed)
    ) {
        AlbumCover(cover, sample, surface, bleed, coverModifier)
    }
}

// Both ramps start inside the artwork. The first obscures the image by the
// last blurred row, while the second keeps blending across it in one draw.
private fun Modifier.albumTint(surface: Color, edge: List<Color>?, bleed: Float) = drawWithCache {
    val side = minOf(size.width.toInt(), AlbumCoverLimit.roundToPx())
    if (side <= 0) return@drawWithCache onDrawWithContent { drawContent() }
    val end = albumBackdropHeight(side, bleed).toFloat()
    val start = end - side * AlbumFadeHeight
    val from = Offset(0f, start)
    val ramp = fadeAlphas.map { surface.copy(alpha = it) }
    val paint = Paint(Paint.DITHER_FLAG).apply {
        shader = when {
            edge == null -> LinearGradientShader(from, Offset(0f, end), ramp)
            Build.VERSION.SDK_INT < 28 -> {
                // Older GPUs cannot nest ComposeShaders. Sample the centre colour
                // and both curves into a single vertical gradient instead.
                val middle = edge[edge.size / 2]
                val colors = List(65) { i ->
                    val t = i / 64f
                    val opacity = albumFade(t * (size.height - start) / (end - start))
                    lerp(middle, surface, albumFade(t)).copy(alpha = opacity)
                }
                LinearGradientShader(from, Offset(0f, size.height), colors)
            }
            else -> {
                val band = LinearGradientShader(Offset.Zero, Offset(size.width, 0f), edge)
                val settle = LinearGradientShader(from, Offset(0f, size.height), ramp)
                val wash = ComposeShader(band, settle, PorterDuff.Mode.SRC_OVER)
                val mask = LinearGradientShader(from, Offset(0f, end), ramp)
                ComposeShader(wash, mask, PorterDuff.Mode.DST_IN)
            }
        }
    }
    onDrawWithContent {
        drawContent()
        drawContext.canvas.nativeCanvas.drawRect(0f, start, size.width, size.height, paint)
    }
}

// Extend just the last few rows into the blur, so the filter sees artwork across
// the join without reflecting recognisable text or changing the original crop.
private fun Modifier.extendAlbumEdge() = drawWithContent {
    drawContent()
    val bottom = size.height
    val end = albumBackdropHeight(bottom.roundToInt()).toFloat()
    if (end > bottom) {
        clipRect(top = bottom, bottom = end) {
            scale(1f, -(end - bottom) / 3.dp.toPx(), Offset(0f, bottom)) {
                this@drawWithContent.drawContent()
            }
        }
    }
}

@Composable
private fun AlbumCover(
    thumb: Uri?, sample: AlbumSample?, surface: Color, bleed: Float, modifier: Modifier
) {
    val artwork = rememberLiquidGlassBackdropState()
    val context = LocalContext.current
    val request = remember(context, thumb) {
        nowPlayingArtworkRequest(context, thumb, nowPlayingArtworkWidth(context))
    }
    val preview = remember(sample) {
        sample?.preview?.get()?.takeUnless { it.isRecycled }?.let { BitmapPainter(it.asImageBitmap()) }
    } ?: painterResource(R.drawable.placeholder_music_default_artwork)
    // Only the artwork and blur need an offscreen target, not the long tint.
    val blur = bleed > 0f && AlbumBlurSupported
    val composite = if (blur) Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        else Modifier
    Box(Modifier.albumCoverSize(bleed).then(composite)) {
        Box(Modifier.matchParentSize().liquidGlassSource(artwork, enabled = blur, backgroundColor = surface)) {
            AsyncImage(
                model = request, placeholder = preview, error = preview,
                contentScale = ContentScale.Crop,
                contentDescription = null,
                modifier = Modifier.albumCoverSize().then(modifier)
                    .then(if (blur) Modifier.extendAlbumEdge() else Modifier)
            )
        }
        // The artwork and its bottom strip share the same background layer.
        // Neither the text nor the controls can bleed back into the cover.
        if (blur) {
            Spacer(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(AlbumBlurHeight / (1f + bleed))
                    .clipToBounds()
                    .liquidGlassProgressiveBlur(
                        backdrop = artwork,
                        maxBlurDp = 16f,
                        curveExponent = 1.55f,
                        direction = LiquidGlassBlurDirection.BOTTOM_TO_TOP,
                        enabledOverride = true
                    )
            )
        }
    }
}
