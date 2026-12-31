package yos.music.liquidglass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize

/**
 * Holds a single hardware-backed [GraphicsLayer] recorded from the backdrop
 * content (e.g. AppNavHost, page list/grid, or FlowingArtworkBackground) and
 * notifies attached [Modifier.liquidGlass] and [Modifier.liquidGlassProgressiveBlur]
 * consumers whenever the source redraws.
 */
@Stable
class LiquidGlassBackdropState internal constructor(
    internal val graphicsLayer: GraphicsLayer,
    internal val sharedFrost: SharedBackdropFrost? = null,
    internal val sharedPill: State<LiquidGlassStyle>? = null
) {
    internal var sourceCoordinates: LayoutCoordinates? = null
    internal var sourcePositionInRoot: Offset = Offset.Zero
    internal var sourceBoundsInRoot: Rect = Rect.Zero
    internal var sourceSize: IntSize = IntSize.Zero
    internal var hasRecordedContent: Boolean = false
    internal var isRecording: Boolean = false
    internal var sourceDrawVersion: Long = 0L

    private val listeners = LinkedHashSet<() -> Unit>()
    private val moveListeners = LinkedHashMap<() -> Unit, () -> Unit>()
    private var sourceInvalidator: (() -> Unit)? = null

    internal val hasConsumers: Boolean
        get() = listeners.isNotEmpty()

    internal fun attachSourceInvalidator(invalidator: () -> Unit) {
        sourceInvalidator = invalidator
    }

    internal fun detachSourceInvalidator(invalidator: () -> Unit) {
        if (sourceInvalidator === invalidator) {
            sourceInvalidator = null
        }
    }

    internal fun addListener(
        onSourceDrawn: () -> Unit,
        onSourceMoved: () -> Unit = onSourceDrawn
    ) {
        val wasEmpty = listeners.isEmpty()
        listeners.add(onSourceDrawn)
        moveListeners[onSourceDrawn] = onSourceMoved
        if (wasEmpty && !hasRecordedContent) {
            sourceInvalidator?.invoke()
        }
    }

    internal fun removeListener(onSourceDrawn: () -> Unit) {
        listeners.remove(onSourceDrawn)
        moveListeners.remove(onSourceDrawn)
        if (listeners.isEmpty()) {
            hasRecordedContent = false
        }
    }

    internal fun notifySourceDrawn() {
        if (listeners.isEmpty()) return
        for (listener in listeners) {
            listener()
        }
    }

    internal fun notifySourceMoved() {
        if (moveListeners.isEmpty()) return
        for (listener in moveListeners.values) {
            listener()
        }
    }
}

@Composable
fun rememberLiquidGlassBackdropState(
    compositingStrategy: CompositingStrategy = CompositingStrategy.Auto,
    sharedPill: State<LiquidGlassStyle>? = null
): LiquidGlassBackdropState {
    val graphicsLayer = rememberGraphicsLayer()
    if (graphicsLayer.compositingStrategy != compositingStrategy) {
        graphicsLayer.compositingStrategy = compositingStrategy
    }
    val frost = if (sharedPill != null && android.os.Build.VERSION.SDK_INT >= 33) {
        val context = LocalGraphicsContext.current
        val cache = remember(sharedPill, context) { SharedBackdropFrost(sharedPill, context) }
        DisposableEffect(cache) { onDispose(cache::release) }
        cache
    } else null
    return remember(graphicsLayer, frost, sharedPill) { LiquidGlassBackdropState(graphicsLayer, frost, sharedPill) }
}

// Read the shared style only while drawing. All three pills sample the
// same frame without rebuilding the navigation or player composition.
internal fun LiquidGlassStyle.forDraw(
    backdrop: LiquidGlassBackdropState?, quality: LiquidGlassQuality
): LiquidGlassStyle {
    if (isDockPill) backdrop?.sharedPill?.let { return it.value }
    return if (quality == LiquidGlassQuality.STANDARD) standardTier() else this
}

/**
 * Ambient active [LiquidGlassBackdropState] for surfaces and overlays (such as
 * floating menus and dialogs) to sample live content behind them.
 */
val LocalLiquidGlassBackdrop = compositionLocalOf<LiquidGlassBackdropState?> { null }

/**
 * Captures this composable's rendered output into [state] for downstream
 * [Modifier.liquidGlass] and [Modifier.liquidGlassProgressiveBlur] surfaces
 * to refract and frost without CPU readback.
 *
 * Supplying an opaque [backgroundColor] fills the recorded layer behind
 * sparse content (such as LazyColumn/LazyVerticalGrid gaps) so glass shaders
 * never sample premultiplied transparent black `(0, 0, 0, 0)`.
 */
fun Modifier.liquidGlassSource(
    state: LiquidGlassBackdropState,
    enabled: Boolean = true,
    backgroundColor: Color = Color.Unspecified,
    refreshKey: Any? = null,
    maxCaptureHeight: Dp = Dp.Unspecified,
    enabledProvider: (() -> Boolean)? = null
): Modifier = this then LiquidGlassSourceElement(
    state = state,
    enabled = enabled,
    backgroundColor = backgroundColor,
    refreshKey = refreshKey,
    maxCaptureHeight = maxCaptureHeight,
    enabledProvider = enabledProvider
)

private data class LiquidGlassSourceElement(
    val state: LiquidGlassBackdropState,
    val enabled: Boolean,
    val backgroundColor: Color,
    val refreshKey: Any?,
    val maxCaptureHeight: Dp,
    val enabledProvider: (() -> Boolean)?
) : ModifierNodeElement<LiquidGlassSourceNode>() {
    override fun create(): LiquidGlassSourceNode = LiquidGlassSourceNode(
        state = state,
        enabled = enabled,
        backgroundColor = backgroundColor,
        refreshKey = refreshKey,
        maxCaptureHeight = maxCaptureHeight,
        enabledProvider = enabledProvider
    )

    override fun update(node: LiquidGlassSourceNode) {
        val prevState = node.state
        val wasEnabled = node.enabled
        val changed = prevState !== state ||
            wasEnabled != enabled ||
            node.backgroundColor != backgroundColor ||
            node.refreshKey != refreshKey ||
            node.maxCaptureHeight != maxCaptureHeight ||
            node.enabledProvider != enabledProvider
        if (prevState !== state && node.isAttached) {
            node.rebindState(state)
        } else {
            node.state = state
        }
        node.enabled = enabled
        node.backgroundColor = backgroundColor
        node.refreshKey = refreshKey
        node.maxCaptureHeight = maxCaptureHeight
        node.enabledProvider = enabledProvider
        if (!enabled && wasEnabled) {
            state.hasRecordedContent = false
            state.notifySourceDrawn()
        }
        if (changed && node.isAttached) {
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassSource"
        properties["enabled"] = enabled
        properties["backgroundColor"] = backgroundColor
        properties["refreshKey"] = refreshKey
        properties["maxCaptureHeight"] = maxCaptureHeight
    }
}

internal fun LayoutCoordinates.unclippedBoundsInRoot(topLeft: Offset = localToRoot(Offset.Zero)): Rect {
    val bottomRight = localToRoot(Offset(size.width.toFloat(), size.height.toFloat()))
    return Rect(
        left = minOf(topLeft.x, bottomRight.x),
        top = minOf(topLeft.y, bottomRight.y),
        right = maxOf(topLeft.x, bottomRight.x),
        bottom = maxOf(topLeft.y, bottomRight.y)
    )
}

/**
 * Records drawing commands into [layer] using an explicit standalone [Density]
 * rather than Compose 1.7.x's `DrawScope.record` extension.
 *
 * In Compose UI 1.7.3 (`b/362678791`), `DrawScope.record(layer, size, block)`
 * forwards `density = this` (a `CanvasDrawScope`) into `GraphicsLayer.record`,
 * and `DrawScope$record$1` then writes that `CanvasDrawScope` back into its
 * own `drawParams.density`, causing an infinite `StackOverflowError` in
 * `CanvasDrawScope.getDensity()` whenever any code inside the block reads
 * `density` or calls `toPx()`.
 */
internal fun DrawScope.recordLayerSafely(
    layer: GraphicsLayer,
    size: IntSize,
    block: DrawScope.() -> Unit
) {
    val safeDensity = Density(density = density, fontScale = fontScale)
    layer.record(
        density = safeDensity,
        layoutDirection = layoutDirection,
        size = size,
        block = block
    )
}

/**
 * Records this [ContentDrawScope]'s content (including `drawContent()`) into
 * [layer] without triggering Compose 1.7.3's `CanvasDrawScope.getDensity()`
 * self-recursion (`b/362678791`).
 */
internal fun ContentDrawScope.recordContentSafely(
    layer: GraphicsLayer,
    size: IntSize = this.size.toIntSize(),
    block: ContentDrawScope.() -> Unit
) {
    val safeDensity = Density(density = density, fontScale = fontScale)
    val outer = this
    val prevDensity = outer.drawContext.density
    val prevLayoutDirection = outer.drawContext.layoutDirection
    val prevCanvas = outer.drawContext.canvas
    val prevSize = outer.drawContext.size
    val prevGraphicsLayer = outer.drawContext.graphicsLayer
    layer.record(
        density = safeDensity,
        layoutDirection = layoutDirection,
        size = size
    ) {
        val layerCanvas = drawContext.canvas
        val layerSize = drawContext.size
        val layerGraphicsLayer = drawContext.graphicsLayer
        outer.drawContext.apply {
            density = safeDensity
            layoutDirection = prevLayoutDirection
            canvas = layerCanvas
            this.size = layerSize
            graphicsLayer = layerGraphicsLayer
        }
        layerCanvas.save()
        try {
            outer.block()
        } finally {
            layerCanvas.restore()
            outer.drawContext.apply {
                density = prevDensity
                layoutDirection = prevLayoutDirection
                canvas = prevCanvas
                this.size = prevSize
                graphicsLayer = prevGraphicsLayer
            }
        }
    }
}

private class LiquidGlassSourceNode(
    var state: LiquidGlassBackdropState,
    var enabled: Boolean,
    var backgroundColor: Color,
    var refreshKey: Any?,
    var maxCaptureHeight: Dp,
    var enabledProvider: (() -> Boolean)?
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {

    private var fullLayer: GraphicsLayer? = null
    private var attachedGraphicsContext: GraphicsContext? = null

    private val invalidator: () -> Unit = {
        if (isAttached) {
            invalidateDraw()
        }
    }

    private fun ensureFullLayer(): GraphicsLayer {
        val ctx = currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }
        fullLayer?.let { return it }
        return ctx.createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Auto
            clip = false
        }.also { fullLayer = it }
    }

    private fun releaseFullLayer() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        val layer = fullLayer
        fullLayer = null
        if (layer != null && ctx != null) {
            ctx.releaseGraphicsLayer(layer)
        }
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    override fun onAttach() {
        state.attachSourceInvalidator(invalidator)
    }

    override fun onDetach() {
        state.sourceCoordinates = null
        state.detachSourceInvalidator(invalidator)
        releaseFullLayer()
    }

    override fun onReset() {
        releaseFullLayer()
    }

    fun rebindState(newState: LiquidGlassBackdropState) {
        state.sourceCoordinates = null
        state.detachSourceInvalidator(invalidator)
        state = newState
        if (isAttached) {
            state.attachSourceInvalidator(invalidator)
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        state.sourceCoordinates = coordinates
        val newPos = coordinates.positionInRoot()
        val newBounds = coordinates.unclippedBoundsInRoot(newPos)
        val newSize = coordinates.size
        val sizeChanged = newSize != state.sourceSize
        val posChanged = newPos != state.sourcePositionInRoot || newBounds != state.sourceBoundsInRoot
        state.sourcePositionInRoot = newPos
        state.sourceBoundsInRoot = newBounds
        state.sourceSize = newSize
        if (state.hasRecordedContent && !state.isRecording) {
            if (sizeChanged) {
                state.sourceDrawVersion++
                state.notifySourceDrawn()
            } else if (posChanged) {
                state.notifySourceMoved()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val active = enabled && (enabledProvider?.invoke() ?: true)
        // Fast path: when disabled or no active glass consumer is sampling this
        // backdrop, skip offscreen GraphicsLayer capture completely.
        if (!active || !state.hasConsumers || size.width < 1f || size.height < 1f || state.isRecording) {
            if (!active && state.hasRecordedContent && !state.isRecording) {
                state.hasRecordedContent = false
                state.notifySourceDrawn()
            }
            drawContent()
            return
        }
        state.isRecording = true
        val fullW = kotlin.math.ceil(size.width).toInt().coerceAtLeast(1)
        val fullH = kotlin.math.ceil(size.height).toInt().coerceAtLeast(1)
        val captureH = if (maxCaptureHeight != Dp.Unspecified) {
            kotlin.math.ceil(maxCaptureHeight.toPx()).toInt().coerceIn(1, fullH)
        } else {
            fullH
        }
        val cropped = captureH < fullH
        var recordedFullLayer: GraphicsLayer? = null
        try {
            val bg = backgroundColor
            if (cropped) {
                val contentLayer = ensureFullLayer()
                recordContentSafely(contentLayer, IntSize(fullW, fullH)) {
                    if (bg != Color.Unspecified && bg.alpha > 0f) {
                        drawRect(color = bg)
                    }
                    drawContent()
                }
                state.graphicsLayer.clip = true
                recordLayerSafely(state.graphicsLayer, IntSize(fullW, captureH)) {
                    drawLayer(contentLayer)
                }
                recordedFullLayer = contentLayer
            } else {
                recordContentSafely(state.graphicsLayer, IntSize(fullW, fullH)) {
                    if (bg != Color.Unspecified && bg.alpha > 0f) {
                        drawRect(color = bg)
                    }
                    drawContent()
                }
            }
            state.hasRecordedContent = true
            state.sourceDrawVersion++
        } finally {
            state.isRecording = false
        }
        drawLayer(state.graphicsLayer)
        if (recordedFullLayer != null) {
            clipRect(left = 0f, top = captureH.toFloat(), right = size.width, bottom = size.height) {
                drawLayer(recordedFullLayer)
            }
        }
        state.notifySourceDrawn()
    }
}
