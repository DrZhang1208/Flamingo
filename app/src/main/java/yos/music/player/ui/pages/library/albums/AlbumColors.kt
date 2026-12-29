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
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import yos.music.player.ui.widgets.effects.ARTWORK_TEXTURE_SIZE
import kotlin.math.hypot

private const val SAMPLE_SIZE = 24

// Cache both palettes so changing theme never requires reading the cover again.
private val albumSamples = LruCache<Uri, AlbumSample>(96)

internal class AlbumSample(pixels: IntArray, val legacy: Bitmap?) {
    val colors = albumColors(pixels)

    // A small band on either side is where Android draws the clock and icons.
    // Average neighbouring rows so a single line of type cannot flip their colour.
    private val edges = FloatArray(SAMPLE_SIZE) { row ->
        var brightness = 0f
        for (y in row - 1..row + 1) {
            val offset = y.coerceIn(0, SAMPLE_SIZE - 1) * SAMPLE_SIZE
            for (x in 0..5) {
                brightness += luma(pixels[offset + x]) + luma(pixels[offset + SAMPLE_SIZE - 1 - x])
            }
        }
        brightness / 36f
    }

    private fun luma(pixel: Int): Float {
        val color = Color(pixel)
        return color.red * 0.213f + color.green * 0.715f + color.blue * 0.072f
    }

    fun iconBand(fraction: Float): Int? {
        if (fraction >= 0.81f) return null // The page colour dominates the blend here.
        return (fraction * edges.size).toInt().coerceIn(edges.indices)
    }

    fun darkIcons(band: Int, previous: Boolean?): Boolean {
        // Hysteresis around mid-grey avoids switching repeatedly during slow drags.
        return edges[band] > if (previous == true) 0.43f else 0.55f
    }
}

internal class AlbumColors(val light: Color, val dark: Color, val edge: List<Color>)

private class SampleMean {
    private var r = 0f
    private var g = 0f
    private var b = 0f
    private var weight = 0f

    fun add(color: Color, amount: Float) {
        val w = amount * color.alpha
        r += color.red * w
        g += color.green * w
        b += color.blue * w
        weight += w
    }

    fun color(fallback: Color): Color =
        if (weight <= 0f) fallback else Color(r / weight, g / weight, b / weight)
}

// Keep the hue and relative brightness of the lower artwork. A bright label
// or a thin border on the last row shouldn't decide the entire page colour.
internal fun albumColors(pixels: IntArray): AlbumColors {
    val page = SampleMean()
    val zones = Array(7) { SampleMean() }
    val spacing = SAMPLE_SIZE.toFloat() / zones.lastIndex
    for ((index, argb) in pixels.withIndex()) {
        val x = index % SAMPLE_SIZE
        val y = index / SAMPLE_SIZE
        val color = Color(argb)
        val depth = (y + 0.5f) / SAMPLE_SIZE
        val border = if (y == SAMPLE_SIZE - 1 || x == 0 || x == SAMPLE_SIZE - 1) 0.32f else 1f
        val weight = depth * depth * depth * depth * border
        page.add(color, 0.01f + weight)
        // Overlap adjacent regions to keep local colour without copying detail.
        for (i in zones.indices) {
            val distance = (x + 0.5f - i * spacing) / (SAMPLE_SIZE * 0.375f)
            val kernel = (1f - distance * distance).coerceAtLeast(0f)
            zones[i].add(color, kernel * kernel * weight)
        }
    }
    val base = page.color(Color.Gray)
    // Adjust lightness separately so dark artwork keeps its hue on a light
    // page. Limit chroma for vivid covers without amplifying neutral tones.
    val (lightness, a, b) = base.convert(ColorSpaces.Oklab)
    val chroma = hypot(a, b)
    val scale = minOf(0.68f, 0.065f / chroma.coerceAtLeast(0.001f))
    fun tone(target: Float) = Color(
        target, a * scale, b * scale, colorSpace = ColorSpaces.Oklab
    ).convert(ColorSpaces.Srgb)
    return AlbumColors(
        light = tone(0.825f + 0.105f * lightness),
        dark = tone(0.218f + 0.155f * lightness),
        edge = zones.map { it.color(base) }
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
                val sample = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888)
                Canvas(sample).drawBitmap(
                    image, Rect(x, y, x + side, y + side), Rect(0, 0, SAMPLE_SIZE, SAMPLE_SIZE),
                    Paint(Paint.FILTER_BITMAP_FLAG)
                )
                val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
                sample.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
                AlbumSample(pixels, if (AlbumBlurSupported) null else sample)
                    .also { albumSamples.put(uri, it) }
            }
        }
    }
    return result
}
