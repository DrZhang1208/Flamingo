package yos.music.player.ui.widgets.basic

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import yos.music.player.R
import yos.music.player.ui.theme.cachedRoundedCornerShape
import yos.music.player.ui.widgets.effects.ShadowType
import yos.music.player.ui.widgets.effects.dropShadow

@Stable
enum class ImageQuality {
    RAW, LOW, HIGH
}

private fun getSizeFromQuality(quality: ImageQuality): Int {
    return when (quality) {
        ImageQuality.RAW -> 0
        ImageQuality.LOW -> 128
        ImageQuality.HIGH -> 400
    }
}

@Composable
fun ShadowImage(
    dataLambda: () -> Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shadowAlpha: Float = 0.23f,
    shadowType: ShadowType = ShadowType.Large,
    shadowOverlay: Boolean = false,
    cornerRadius: Dp = 10.dp,
    imageQuality: ImageQuality
) = YosWrapper {
    val context = LocalContext.current
    val shape = remember(cornerRadius) { cachedRoundedCornerShape(cornerRadius) }
    val url = dataLambda()
    val request = remember(context, url, imageQuality) {
        val cacheKey = url.toString()
        ImageRequest.Builder(context)
            .data(data = url)
            .error(R.drawable.placeholder_music_default_artwork)
            .placeholder(R.drawable.placeholder_music_default_artwork)
            .fallback(R.drawable.placeholder_music_default_artwork)
            .placeholderMemoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .allowHardware(true)
            .crossfade(true)
            .apply {
                if (imageQuality != ImageQuality.RAW) {
                    val size = getSizeFromQuality(imageQuality)
                    this.size(size)
                    if (imageQuality == ImageQuality.LOW) {
                        this.precision(Precision.INEXACT)
                    }
                }
            }
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription.toString(),
        contentScale = ContentScale.Crop,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .dropShadow(shape, shadowAlpha, shadowType, shadowOverlay)
            .graphicsLayer {
                clip = true
                this.shape = shape
            }
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val borderColor = Color.Gray.copy(alpha = 0.14f)
                val borderStroke = Stroke(width = 1.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    drawOutline(
                        outline = outline,
                        color = borderColor,
                        style = borderStroke
                    )
                }
            }

    )
}

internal fun artworkCacheKey(data: Any?, quality: ImageQuality) = "${data}_${quality.name}"

internal fun cachedArtworkThumbnail(
    context: android.content.Context,
    uri: Uri,
    quality: ImageQuality
): android.graphics.Bitmap? {
    if (quality == ImageQuality.RAW) return null
    return context.imageLoader.memoryCache?.get(MemoryCache.Key(artworkCacheKey(uri, quality)))
        ?.bitmap?.takeUnless { it.isRecycled }
}

/** Only reuse the exact tile bitmap. A cache miss must not start another image request. */
internal fun cachedAlbumThumbnail(context: android.content.Context, uri: Uri) =
    cachedArtworkThumbnail(context, uri, ImageQuality.HIGH)

/** Warm just the requested thumbnail size. Never fetch network or full-size artwork here. */
internal suspend fun prefetchLibraryThumbnail(context: android.content.Context, uri: Uri, quality: ImageQuality) {
    if (quality == ImageQuality.RAW) return
    if (uri.scheme != "content" && uri.scheme != "file") return
    val loader = context.imageLoader
    val key = artworkCacheKey(uri, quality)
    if (loader.memoryCache?.get(MemoryCache.Key(key)) != null) return
    loader.execute(
        ImageRequest.Builder(context)
            .data(uri)
            .memoryCacheKey(key)
            .size(getSizeFromQuality(quality))
            .apply { if (quality == ImageQuality.LOW) precision(Precision.INEXACT) }
            .scale(coil.size.Scale.FILL)
            .allowHardware(true)
            .networkCachePolicy(CachePolicy.DISABLED)
            .build()
    )
}

@Composable
fun ShadowImageWithCache(
    dataLambda: () -> Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shadowAlpha: Float = 0.23f,
    shadowType: ShadowType = ShadowType.Large,
    shadowOverlay: Boolean = false,
    cornerRadius: Dp = 8.dp,
    imageQuality: ImageQuality
) = YosWrapper {
    val context = LocalContext.current
    val shape = remember(cornerRadius) { cachedRoundedCornerShape(cornerRadius) }
    val url = dataLambda()
    val cacheKey = remember(url, imageQuality) { artworkCacheKey(url, imageQuality) }
    // Synchronous memory cache lookup avoids a Coil request and crossfade on warm rows
    // (including remote covers already decoded once in this session).
    val initialThumb = remember(context, url, imageQuality) {
        if (imageQuality != ImageQuality.RAW && url != null) {
            context.imageLoader.memoryCache?.get(MemoryCache.Key(cacheKey))?.bitmap
                ?.takeUnless { it.isRecycled }
        } else null
    }
    var loadedBitmap by remember(context, cacheKey) { mutableStateOf(initialThumb) }
    val activeBitmap = loadedBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
    val useDirectOutline = shadowAlpha == 0f && contentDescription == null && imageQuality != ImageQuality.RAW && url != null
    val square = modifier
        .fillMaxWidth()
        .aspectRatio(1f)
    if (activeBitmap != null && shadowAlpha == 0f && contentDescription == null) {
        // Decorative library thumbnails have a fixed square layout. Fill the smooth
        // outline directly instead of clipping a separate image layer on every replay.
        Spacer(square.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val scale = maxOf(size.width / activeBitmap.width, size.height / activeBitmap.height)
            val shader = BitmapShader(activeBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shader.setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(
                    (size.width - activeBitmap.width * scale) * 0.5f,
                    (size.height - activeBitmap.height * scale) * 0.5f
                )
            })
            val brush = ShaderBrush(shader)
            val stroke = Stroke(width = 0.5.dp.toPx())
            val border = Color.Gray.copy(alpha = 0.14f)
            onDrawBehind {
                drawOutline(outline, brush)
                drawOutline(outline, border, style = stroke)
            }
        })
        return@YosWrapper
    }
    val coverModifier = square
        .dropShadow(shape, shadowAlpha, shadowType, shadowOverlay)
        .graphicsLayer {
            clip = true
            this.shape = shape
        }
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val borderColor = Color.Gray.copy(alpha = 0.14f)
            val borderStroke = Stroke(width = 1.dp.toPx())
            onDrawWithContent {
                drawContent()
                drawOutline(
                    outline = outline,
                    color = borderColor,
                    style = borderStroke
                )
            }
        }
    if (url == null) {
        Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.placeholder_music_default_artwork),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = coverModifier
        )
    } else if (activeBitmap != null) {
        Image(
            bitmap = activeBitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = coverModifier
        )
    } else {
        val request = remember(context, url, imageQuality) {
            ImageRequest.Builder(context)
                .data(data = url)
                .error(R.drawable.placeholder_music_default_artwork)
                .placeholder(R.drawable.placeholder_music_default_artwork)
                .fallback(R.drawable.placeholder_music_default_artwork)
                .placeholderMemoryCacheKey(cacheKey)
                .memoryCacheKey(cacheKey)
                .allowHardware(true)
                .crossfade(false)
                .apply {
                    if (imageQuality != ImageQuality.RAW) {
                        val size = getSizeFromQuality(imageQuality)
                        this.size(size)
                        if (imageQuality == ImageQuality.LOW) {
                            this.precision(Precision.INEXACT)
                        }
                    } else {
                        this.precision(Precision.EXACT)
                        this.size(coil.size.Size.ORIGINAL)
                    }
                }
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onSuccess = if (useDirectOutline) {
                { state ->
                    (state.result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                        ?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
                        ?.let { loadedBitmap = it }
                }
            } else null,
            modifier = coverModifier
        )
    }
}
