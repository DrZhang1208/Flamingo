package yos.music.player.ui.pages.library.albums

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import yos.music.player.ui.widgets.effects.ARTWORK_TEXTURE_SIZE

// Cache the untinted sample so changing theme never requires reading the cover again.
private val albumSamples = LruCache<Uri, AlbumSample>(96)

internal class AlbumSample(pixels: IntArray, val legacy: Bitmap?) {
    val colors = albumColors(pixels)

    // A small band on either side is where Android draws the clock and icons.
    // Average neighbouring rows so a single line of type cannot flip their colour.
    private val edges = FloatArray(24) { row ->
        var brightness = 0f
        for (y in row - 1..row + 1) {
            for (x in 0..5) {
                val offset = y.coerceIn(0, 23) * 24
                brightness += luma(pixels[offset + x]) + luma(pixels[offset + 23 - x])
            }
        }
        brightness / 36f
    }

    private fun luma(pixel: Int): Float {
        val color = Color(pixel)
        return color.red * 0.213f + color.green * 0.715f + color.blue * 0.072f
    }

    fun iconBand(fraction: Float): Int? {
        if (fraction >= 0.89f) return null // Already on the page background.
        return (fraction * edges.size).toInt().coerceIn(edges.indices)
    }

    fun darkIcons(band: Int, previous: Boolean?): Boolean {
        // Hysteresis around mid-grey avoids switching repeatedly during slow drags.
        return edges[band] > if (previous == true) 0.43f else 0.55f
    }
}

internal class AlbumColors(val light: Color, val dark: Color)

// Score nearby hues together so complementary artwork does not average to grey.
// The pixels meeting the track list carry more weight than the top of the sleeve.
internal fun albumColors(pixels: IntArray): AlbumColors {
    val scores = FloatArray(24)
    var brightness = 0f
    var weight = 0f
    for ((index, argb) in pixels.withIndex()) {
        val color = Color(argb)
        val depth = (index / 24) / 23f
        val w = color.alpha * (0.08f + depth * depth * depth)
        val r = color.red
        val g = color.green
        val b = color.blue
        val peak = maxOf(r, g, b)
        val chroma = peak - minOf(r, g, b)
        brightness += w * (r * 0.213f + g * 0.715f + b * 0.072f)
        weight += w
        if (chroma < 0.04f) continue
        val hue = when (peak) {
            r -> (g - b) / chroma
            g -> (b - r) / chroma + 2f
            else -> (r - g) / chroma + 4f
        }
        val position = (hue + 6f) * 4f
        val bin = position.toInt() % scores.size
        val fraction = position - position.toInt()
        scores[bin] += w * chroma * (1f - fraction)
        scores[(bin + 1) % scores.size] += w * chroma * fraction
    }
    val best = scores.indices.maxBy { i ->
        scores[i] + 0.65f * (scores[(i + 23) % 24] + scores[(i + 1) % 24])
    }
    val left = scores[(best + 23) % 24]
    val right = scores[(best + 1) % 24]
    val cluster = left + scores[best] + right
    val hue = ((best + (right - left) / cluster.coerceAtLeast(0.001f) + 24f) * 15f) % 360f
    val lightness = if (weight > 0f) brightness / weight else 0.5f
    val saturation = (cluster * 2.8f / weight.coerceAtLeast(1f)).coerceIn(0f, 0.65f)
    return AlbumColors(
        light = Color.hsl(hue, saturation, 0.81f + 0.1f * lightness),
        dark = Color.hsl(hue, saturation * 0.74f, 0.125f + 0.09f * lightness)
    )
}

@Composable
internal fun rememberAlbumSample(uri: Uri?): AlbumSample? {
    if (uri == null) return null
    val context = LocalContext.current.applicationContext
    val result by key(uri) {
        produceState<AlbumSample?>(albumSamples.get(uri)) {
            if (value != null) return@produceState
            value = withContext(Dispatchers.Default) {
                // Same software thumbnail as the playback texture. WebDAV scans
                // supply a cached cover URI, never request the audio file here.
                val request = ImageRequest.Builder(context).data(uri)
                    .size(ARTWORK_TEXTURE_SIZE).allowHardware(false).build()
                val drawable = context.imageLoader.execute(request).drawable as? BitmapDrawable
                    ?: return@withContext null
                // The cover painter centre-crops even non-square embedded covers.
                val image = drawable.bitmap
                val side = minOf(image.width, image.height)
                val x = (image.width - side) / 2
                val y = (image.height - side) / 2
                val sample = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
                Canvas(sample).drawBitmap(
                    image, Rect(x, y, x + side, y + side), Rect(0, 0, 24, 24), Paint(Paint.FILTER_BITMAP_FLAG)
                )
                val pixels = IntArray(24 * 24)
                sample.getPixels(pixels, 0, 24, 0, 0, 24, 24)
                AlbumSample(pixels, if (AlbumBlurSupported) null else sample)
                    .also { albumSamples.put(uri, it) }
            }
        }
    }
    return result
}
