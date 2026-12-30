package yos.music.player.ui.pages.library.albums

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt

/** Pre-RenderEffect fallback. The artwork moves with the item and only the mask follows the viewport. */
internal fun Modifier.legacyAlbumBlur(sample: Bitmap?, scroll: () -> Int, topHeight: Dp): Modifier {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || sample == null || sample.isRecycled) return this
    return drawWithCache {
        val height = minOf(topHeight.toPx(), size.height)
        if (height <= 0f || size.width <= 0f) return@drawWithCache onDrawWithContent { drawContent() }

        // Average each 2x2 block of the 24px sample once, then bilinearly upscale.
        val blurred = Bitmap.createScaledBitmap(sample, 12, 12, true)
        val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        val side = maxOf(size.width, size.height)
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val destination = RectF(left, top, left + side, top + side)
        val mask = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height,
                intArrayOf(Color.BLACK, 0xDC000000.toInt(), 0x5C000000, Color.TRANSPARENT),
                floatArrayOf(0f, 0.23f, 0.58f, 1f), Shader.TileMode.CLAMP
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        onDrawWithContent {
            drawContent()
            val offset = scroll()
            if (offset <= 0 || offset >= size.height) return@onDrawWithContent
            filter.alpha = (255 * albumTopBlurAlpha(offset, height)).roundToInt()
            val y = offset.toFloat()
            val bottom = minOf(y + height, size.height)
            val canvas = drawContext.canvas.nativeCanvas
            val save = canvas.save()
            try {
                canvas.clipRect(0f, y, size.width, bottom)
                canvas.saveLayer(0f, y, size.width, bottom, null)
                canvas.drawBitmap(blurred, null, destination, filter)
                canvas.translate(0f, y)
                canvas.drawRect(0f, 0f, size.width, bottom - y, mask)
            } finally {
                canvas.restoreToCount(save)
            }
        }
    }
}
