package yos.music.player.ui.pages.library.albums

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import yos.music.player.ui.widgets.basic.cachedAlbumThumbnail
import yos.music.player.ui.widgets.effects.BackgroundAssetStore
import yos.music.player.ui.widgets.effects.ARTWORK_TEXTURE_SIZE
import java.lang.ref.WeakReference
import kotlin.math.hypot

private const val SAMPLE_SIZE = 24

// Cache both palettes so changing theme never requires reading the cover again.
private val albumSamples = BackgroundAssetStore<AlbumSample>(
    96, CoroutineScope(Dispatchers.Default + SupervisorJob())
)

internal class AlbumSample(pixels: IntArray, val legacy: Bitmap?, preview: Bitmap? = null) {
    // Coil owns the thumbnail. The palette cache must not pin 96 cover bitmaps.
    val preview = WeakReference(preview)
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

    fun iconBand(fraction: Float, extended: Boolean = true): Int? {
        val end = if (extended) 1f + AlbumBleed else 1f
        if (fraction >= end - AlbumFadeHeight / 2f) return null
        return (fraction * edges.size).toInt().coerceIn(edges.indices)
    }

    fun darkIcons(band: Int, previous: Boolean?): Boolean {
        // Hysteresis around mid-grey avoids switching repeatedly during slow drags.
        return edges[band] > if (previous == true) 0.43f else 0.55f
    }
}

internal class AlbumColors(val light: Color, val dark: Color, val edge: List<Color>)

// The cover can be dark even when the rest of the app is light.
internal fun Color.albumInk(): Color = if (luminance() < 0.18f) Color.White else Color.Black

private fun Color.hasContrastWith(other: Color): Boolean {
    val a = luminance() + 0.05f
    val b = other.luminance() + 0.05f
    return maxOf(a, b) >= 4.5f * minOf(a, b)
}

// Only pull a bright or dark patch towards the page if it would wash out
// the title. Both sides of the cover/title seam use the same adjusted stops.
internal fun Color.albumEdge(zone: Color): Color {
    val ink = albumInk()
    // At the first title line up to 12% of the blurred picture still shows.
    // Check even the least favourable case (white behind white text, or black behind black).
    val residual = ink.copy(alpha = 0.12f)
    val band = lerp(this, zone, 0.26f)
    if (residual.compositeOver(band).hasContrastWith(ink)) return band
    return lerp(this, zone, 0.13f).takeIf { residual.compositeOver(it).hasContrastWith(ink) } ?: this
}

internal fun Color.albumHighlight(accent: Color): Color {
    val ink = albumInk()
    // A red track title can otherwise disappear on a red sleeve.
    for (step in 0..9) {
        val candidate = lerp(accent, ink, step * 0.1f)
        if (hasContrastWith(candidate)) return candidate
    }
    return ink
}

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
        val lower = depth * depth * depth * depth
        val weight = lower * lower * border
        page.add(color, 0.003f + weight)
        // Overlap adjacent regions to keep local colour without copying detail.
        for (i in zones.indices) {
            val distance = (x + 0.5f - i * spacing) / (SAMPLE_SIZE * 0.375f)
            val kernel = (1f - distance * distance).coerceAtLeast(0f)
            zones[i].add(color, kernel * kernel * weight)
        }
    }
    val base = page.color(Color.Gray)
    // Keep dark sleeves dark in both themes. Only lift midtones that need
    // more contrast, and avoid a bright surface in night mode.
    val (lightness, a, b) = base.convert(ColorSpaces.Oklab)
    val chroma = hypot(a, b).coerceAtLeast(0.001f)
    fun tone(target: Float, limit: Float): Color {
        val scale = minOf(1f, limit / chroma)
        return Color(target, a * scale, b * scale, colorSpace = ColorSpaces.Oklab)
            .convert(ColorSpaces.Srgb)
    }
    return AlbumColors(
        light = if (base.albumInk() == Color.White) tone(lightness.coerceIn(0.24f, 0.46f), 0.13f)
            else tone(lightness.coerceIn(0.74f, 0.96f), 0.08f),
        dark = tone((lightness * 0.84f).coerceIn(0.18f, 0.38f), 0.11f),
        edge = zones.map { it.color(base) }
    )
}

/** A tap and the incoming page can share a single conversion of the same artwork. */
internal suspend fun loadAlbumSample(context: Context, uri: Uri): AlbumSample? =
    albumSamples.getOrLoad(uri.toString()) {
        val tile = cachedAlbumThumbnail(context, uri)
        val image = when {
            tile == null -> {
                // Other entry points (search, song menu) may never have drawn a tile.
                // Match the small software texture used by the player.
                val request = ImageRequest.Builder(context).data(uri)
                    .size(ARTWORK_TEXTURE_SIZE).allowHardware(false).build()
                (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
            }
            Build.VERSION.SDK_INT >= 26 && tile.config == Bitmap.Config.HARDWARE ->
                tile.copy(Bitmap.Config.ARGB_8888, false)
            else -> tile
        } ?: return@getOrLoad null
        currentCoroutineContext().ensureActive()

        // The cover painter centre-crops even non-square embedded covers.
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
        AlbumSample(pixels, if (AlbumBlurSupported) null else sample, tile ?: image)
    }
