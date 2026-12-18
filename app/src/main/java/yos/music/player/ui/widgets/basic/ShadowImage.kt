package yos.music.player.ui.widgets.basic

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import yos.music.player.R
import yos.music.player.ui.theme.YosRoundedCornerShape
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
    val shape = remember(cornerRadius) { YosRoundedCornerShape(cornerRadius) }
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
    val shape = remember(cornerRadius) { YosRoundedCornerShape(cornerRadius) }
    val url = dataLambda()
    val request = remember(context, url, imageQuality) {
        val cacheKey = "${url}_${imageQuality.name}"
        ImageRequest.Builder(context)
            .data(data = url)
            .error(R.drawable.placeholder_music_default_artwork)
            .placeholder(R.drawable.placeholder_music_default_artwork)
            .fallback(R.drawable.placeholder_music_default_artwork)
            .placeholderMemoryCacheKey(cacheKey)
            .memoryCacheKey(cacheKey)
            .allowHardware(true)
            .crossfade(true)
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