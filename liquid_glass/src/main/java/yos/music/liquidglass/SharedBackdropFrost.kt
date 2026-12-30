package yos.music.liquidglass

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.IntSize

/** One source-space blur for panes with the same frost. Each pane still applies its own optics. */
internal class SharedBackdropFrost(
    private val currentStyle: State<LiquidGlassStyle>,
    private val context: GraphicsContext
) {
    private var bakedOpacity = -1f
    private val slot = DownscaledBlurSlot()
    private var version = -1L
    private var size = IntSize.Zero
    private var blurPx = 0f
    private var top = 0

    @RequiresApi(Build.VERSION_CODES.S)
    fun prepare(
        scope: DrawScope,
        source: LiquidGlassBackdropState,
        pane: LiquidGlassStyle,
        transform: BackdropSliceTransform
    ): SharedBackdropFrost? {
        // Changing the dock tone should not detach every pane from the source.
        val style = currentStyle.value
        val radius = if (style.haze > 0f) style.hazeBlur else style.blur
        val opacity = if (style.haze > 0f) style.haze else 1f
        // Never overwrite a layer referenced by another pane with different optics.
        if (pane.haze > 0f) {
            if (pane.blur > 0f || pane.hazeBlur != radius || pane.haze != opacity) return null
        } else if (pane.blur != radius || opacity != 1f) return null
        val px = radius * scope.density
        if (px < 14f) return null
        val div = frostDivisor(px).coerceAtMost(4)
        val full = source.sourceSize
        // Keep a stable bottom band during expansion, including the filter halo.
        // Use a local capture above it, e.g. in landscape or during a long drag.
        val origin = (full.height - (265f * scope.density).toInt()).coerceAtLeast(0) / div * div
        if (origin > 0 && -transform.offsetY / transform.invScaleY < origin + 3f * px) return null
        if (version == source.sourceDrawVersion && blurPx == px && bakedOpacity == opacity && size == full) return this

        // Use the same 2x box filters as local captures. Skipping source pixels
        // here causes shimmer when small text scrolls behind the bottom bars.
        val layer = slot.recordPyramid(
            scope, context, source, full.width, full.height - origin, div,
            BackdropSliceTransform(0f, -origin.toFloat(), 1f, 1f), targetAlpha = opacity
        )
        val sigma = px / div
        slot.applyBlur(layer, sigma, sigma)
        version = source.sourceDrawVersion
        blurPx = px
        bakedOpacity = opacity
        size = full
        top = origin
        return this
    }

    fun draw(scope: DrawScope, transform: BackdropSliceTransform) {
        scope.drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(transform.offsetX, transform.offsetY + top * transform.invScaleY)
            canvas.scale(transform.invScaleX, transform.invScaleY)
            slot.drawUpscaledTo(scope)
            canvas.restore()
        }
    }

    fun release() = slot.release(context)
}

// Large shared or held blurs can run at a smaller size. Keep >= 4 texels per sigma.
internal fun frostDivisor(blurPx: Float): Int = when {
    blurPx >= 32f -> 8
    blurPx >= 16f -> 4
    else -> computeBlurDownscaleDivisor(blurPx)
}
