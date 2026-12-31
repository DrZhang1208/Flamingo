package yos.music.liquidglass

import android.graphics.BlurMaskFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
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
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Renders an iOS 26/27-style Liquid Glass pane behind this composable's content.
 *
 * - Android 13+ (API 33+): Full AGSL RuntimeShader refraction, chromatic dispersion,
 *   dual-layer haze, adaptive contrast, directional rim highlight, dark outer hairline,
 *   and interactive touch glow.
 * - Android 12 (API 31–32): Hardware RenderEffect blur + saturation/brightness optics +
 *   2D rim highlight & hairline fallback.
 * - Android 6–11 (API 23–30) or when [backdrop] is null: Thickened translucent tint +
 *   2D rim highlight & hairline fallback (matching prism_ui _drawFrost).
 */
fun Modifier.liquidGlass(
    backdrop: LiquidGlassBackdropState?,
    style: LiquidGlassStyle,
    shape: Shape = SmoothPillShape,
    rim: LiquidGlassRim? = null,
    glow: LiquidGlassGlow = LiquidGlassGlow.None,
    shadows: List<LiquidGlassShadow> = emptyList(),
    qualityOverride: LiquidGlassQuality? = null,
    enabledOverride: Boolean? = null,
    repositionKey: Any? = null,
    freezeTransformCapture: Boolean = false,
    fixedCaptureBoundsInRoot: Rect? = null,
    holdBoundsInRoot: Rect? = null,
    liveBoundsInRootProvider: (() -> Rect)? = null,
    fastTransition: Boolean = false
): Modifier = this then LiquidGlassElement(
    backdrop = backdrop,
    style = style,
    shape = shape,
    rim = rim,
    glow = glow,
    shadows = shadows,
    qualityOverride = qualityOverride,
    enabledOverride = enabledOverride,
    repositionKey = repositionKey,
    freezeTransformCapture = freezeTransformCapture,
    fixedCaptureBoundsInRoot = fixedCaptureBoundsInRoot,
    holdBoundsInRoot = holdBoundsInRoot,
    liveBoundsInRootProvider = liveBoundsInRootProvider,
    fastTransition = fastTransition
)

private data class LiquidGlassElement(
    val backdrop: LiquidGlassBackdropState?,
    val style: LiquidGlassStyle,
    val shape: Shape,
    val rim: LiquidGlassRim?,
    val glow: LiquidGlassGlow,
    val shadows: List<LiquidGlassShadow>,
    val qualityOverride: LiquidGlassQuality?,
    val enabledOverride: Boolean?,
    val repositionKey: Any?,
    val freezeTransformCapture: Boolean,
    val fixedCaptureBoundsInRoot: Rect?,
    val holdBoundsInRoot: Rect?,
    val liveBoundsInRootProvider: (() -> Rect)?,
    val fastTransition: Boolean
) : ModifierNodeElement<LiquidGlassNode>() {

    override fun create(): LiquidGlassNode = LiquidGlassNode(
        backdrop = backdrop,
        style = style,
        shape = shape,
        rim = rim,
        glow = glow,
        shadows = shadows,
        qualityOverride = qualityOverride,
        enabledOverride = enabledOverride,
        repositionKey = repositionKey,
        freezeTransformCapture = freezeTransformCapture,
        fixedCaptureBoundsInRoot = fixedCaptureBoundsInRoot,
        holdBoundsInRoot = holdBoundsInRoot,
        liveBoundsInRootProvider = liveBoundsInRootProvider,
        fastTransition = fastTransition
    )

    override fun update(node: LiquidGlassNode) {
        node.updateParams(
            backdrop = backdrop,
            style = style,
            shape = shape,
            rim = rim,
            glow = glow,
            shadows = shadows,
            qualityOverride = qualityOverride,
            enabledOverride = enabledOverride,
            repositionKey = repositionKey,
            freezeTransformCapture = freezeTransformCapture,
            fixedCaptureBoundsInRoot = fixedCaptureBoundsInRoot,
            holdBoundsInRoot = holdBoundsInRoot,
            liveBoundsInRootProvider = liveBoundsInRootProvider,
            fastTransition = fastTransition
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlass"
        properties["style"] = style
        properties["shape"] = shape
        properties["rim"] = rim
        properties["glow"] = glow
    }
}

private class LiquidGlassNode(
    backdrop: LiquidGlassBackdropState?,
    private var style: LiquidGlassStyle,
    private var shape: Shape,
    private var rim: LiquidGlassRim?,
    private var glow: LiquidGlassGlow,
    private var shadows: List<LiquidGlassShadow>,
    private var qualityOverride: LiquidGlassQuality?,
    private var enabledOverride: Boolean?,
    private var repositionKey: Any?,
    private var freezeTransformCapture: Boolean,
    private var fixedCaptureBoundsInRoot: Rect?,
    private var holdBoundsInRoot: Rect?,
    private var liveBoundsInRootProvider: (() -> Rect)?,
    private var fastTransition: Boolean
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode,
    CompositionLocalConsumerModifierNode {

    private var backdrop: LiquidGlassBackdropState? = backdrop
    private var latestCoordinates: LayoutCoordinates? = null
    private var panePositionInRoot: Offset = Offset.Zero
    private var paneBoundsInRoot: Rect = Rect.Zero
    private var paneLayer: GraphicsLayer? = null
    private val baseBlurSlot = DownscaledBlurSlot()
    private val hazeBlurSlot = DownscaledBlurSlot()
    private val shadowCache = OutsideShadowCache()

    private var shaderRing: Any? = null // RuntimeShaderRing on API 33+
    private var cachedEffectKey: Any? = null
    private var cachedRenderEffect: ComposeRenderEffect? = null

    private var cachedCurvesKey: Any? = null
    private var cachedCurves: FloatArray? = null

    private var cachedRimKey: Any? = null
    private var cachedRimUniforms: RimUniforms? = null

    private var cachedShapeKey: Any? = null
    private var cachedShapePath: Path? = null
    private var cachedHairlineKey: Any? = null
    private var cachedHairlineBrush: Brush? = null
    private var cachedHairlineStroke: Stroke? = null
    private var cachedFrozenSliceKey: FrozenSliceKey? = null
    private var cachedHeldBaseKey: HeldBlurSlotKey? = null
    private var cachedPaneSliceKey: RecordedBackdropSliceKey? = null
    private var attachedGraphicsContext: GraphicsContext? = null
    private var lastSliceTransform: BackdropSliceTransform? = null
    private var lastBleedPx: Float = 0f

    private val onSourceDrawn: () -> Unit = {
        val skipWhileFrozen = freezeTransformCapture && paneLayer != null && paneBoundsInRoot.width > 0.5f
        if (!skipWhileFrozen) {
            cachedFrozenSliceKey = null
            cachedPaneSliceKey = null
        }
        if (isAttached && !skipWhileFrozen) {
            invalidateDraw()
        }
    }

    private val onSourceMoved: () -> Unit = {
        invalidateIfRelativeTransformChanged()
    }

    override fun onAttach() {
        backdrop?.addListener(onSourceDrawn, onSourceMoved)
    }

    override fun onDetach() {
        backdrop?.removeListener(onSourceDrawn)
        latestCoordinates = null
        lastSliceTransform = null
        releasePaneLayer()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (shaderRing as? RuntimeShaderRing)?.clear()
        }
        shaderRing = null
        cachedEffectKey = null
        cachedRenderEffect = null
    }

    override fun onReset() {
        releasePaneLayer()
    }

    fun updateParams(
        backdrop: LiquidGlassBackdropState?,
        style: LiquidGlassStyle,
        shape: Shape,
        rim: LiquidGlassRim?,
        glow: LiquidGlassGlow,
        shadows: List<LiquidGlassShadow>,
        qualityOverride: LiquidGlassQuality?,
        enabledOverride: Boolean?,
        repositionKey: Any?,
        freezeTransformCapture: Boolean,
        fixedCaptureBoundsInRoot: Rect?,
        holdBoundsInRoot: Rect?,
        liveBoundsInRootProvider: (() -> Rect)?,
        fastTransition: Boolean
    ) {
        if (this.backdrop !== backdrop) {
            this.backdrop?.removeListener(onSourceDrawn)
            this.backdrop = backdrop
            cachedFrozenSliceKey = null
            cachedHeldBaseKey = null
            cachedPaneSliceKey = null
            lastSliceTransform = null
            if (isAttached) {
                backdrop?.addListener(onSourceDrawn, onSourceMoved)
            }
        }
        val unfreezing = this.freezeTransformCapture && !freezeTransformCapture
        if (unfreezing || this.fixedCaptureBoundsInRoot != fixedCaptureBoundsInRoot) {
            cachedFrozenSliceKey = null
        }
        if (holdBoundsInRoot == null && this.holdBoundsInRoot != null) {
            cachedHeldBaseKey = null
        }
        val changed = this.style != style ||
            this.shape != shape ||
            this.rim != rim ||
            this.glow != glow ||
            this.shadows != shadows ||
            this.qualityOverride != qualityOverride ||
            this.enabledOverride != enabledOverride ||
            this.repositionKey != repositionKey ||
            this.fixedCaptureBoundsInRoot != fixedCaptureBoundsInRoot ||
            this.holdBoundsInRoot != holdBoundsInRoot ||
            this.liveBoundsInRootProvider !== liveBoundsInRootProvider ||
            this.fastTransition != fastTransition ||
            unfreezing
        this.style = style
        this.shape = shape
        this.rim = rim
        this.glow = glow
        this.shadows = shadows
        this.qualityOverride = qualityOverride
        this.enabledOverride = enabledOverride
        this.repositionKey = repositionKey
        this.freezeTransformCapture = freezeTransformCapture
        this.fixedCaptureBoundsInRoot = fixedCaptureBoundsInRoot
        this.holdBoundsInRoot = holdBoundsInRoot
        this.liveBoundsInRootProvider = liveBoundsInRootProvider
        this.fastTransition = fastTransition
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    private fun invalidateIfRelativeTransformChanged() {
        if (!isAttached) return
        val source = backdrop ?: return
        val fixed = fixedCaptureBoundsInRoot
        if ((freezeTransformCapture || (fixed != null && fixed.width > 0.5f)) &&
            paneLayer != null && paneBoundsInRoot.width > 0.5f
        ) {
            return
        }
        val prev = lastSliceTransform
        if (paneLayer == null || prev == null) {
            if (source.hasRecordedContent) invalidateDraw()
            return
        }
        val coords = latestCoordinates?.takeIf { it.isAttached } ?: return
        val paneSize = Size(coords.size.width.toFloat(), coords.size.height.toFloat())
        if (paneSize.width < 0.5f || paneSize.height < 0.5f) return
        val next = computeBackdropSliceTransform(paneSize, source, lastBleedPx)
        if (!prev.approximatelyEquals(next)) {
            invalidateDraw()
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        latestCoordinates = coordinates
        val fixed = fixedCaptureBoundsInRoot
        if ((freezeTransformCapture || (fixed != null && fixed.width > 0.5f)) &&
            paneLayer != null && paneBoundsInRoot.width > 0.5f
        ) {
            return
        }
        if (lastSliceTransform != null && backdrop != null) {
            invalidateIfRelativeTransformChanged()
            return
        }
        val newPos = coordinates.positionInRoot()
        val newBounds = coordinates.unclippedBoundsInRoot(newPos)
        if (newPos != panePositionInRoot || newBounds != paneBoundsInRoot) {
            panePositionInRoot = newPos
            paneBoundsInRoot = newBounds
            invalidateDraw()
        }
    }

    private fun DrawScope.recordBackdropSlice(
        layer: GraphicsLayer,
        source: LiquidGlassBackdropState,
        layerWidth: Int,
        layerHeight: Int,
        bleedPx: Float,
        captureScaleX: Float = 1f,
        captureScaleY: Float = 1f,
        transform: BackdropSliceTransform = computeBackdropSliceTransform(size, source, bleedPx)
    ) {
        recordLayerSafely(layer, IntSize(layerWidth, layerHeight)) {
            drawIntoCanvas { canvas ->
                canvas.save()
                if (captureScaleX != 1f || captureScaleY != 1f) {
                    canvas.scale(captureScaleX, captureScaleY)
                }
                canvas.translate(transform.offsetX, transform.offsetY)
                if (kotlin.math.abs(transform.invScaleX - 1f) > 1e-5f || kotlin.math.abs(transform.invScaleY - 1f) > 1e-5f) {
                    canvas.scale(transform.invScaleX, transform.invScaleY)
                }
                drawLayer(source.graphicsLayer)
                canvas.restore()
            }
        }
    }

    private fun DrawScope.drawBackdropSliceDirect(
        source: LiquidGlassBackdropState,
        transform: BackdropSliceTransform
    ) {
        drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(transform.offsetX, transform.offsetY)
            if (kotlin.math.abs(transform.invScaleX - 1f) > 1e-5f || kotlin.math.abs(transform.invScaleY - 1f) > 1e-5f) {
                canvas.scale(transform.invScaleX, transform.invScaleY)
            }
            drawLayer(source.graphicsLayer)
            canvas.restore()
        }
    }

    private data class ResolvedPanePlacement(
        val slice: BackdropSliceTransform,
        val paneRootLeft: Float,
        val paneRootTop: Float,
        val paneScaleX: Float,
        val paneScaleY: Float,
        val srcRootLeft: Float,
        val srcRootTop: Float,
        val srcScaleX: Float,
        val srcScaleY: Float
    )

    private fun resolvePanePlacement(
        paneSize: Size,
        source: LiquidGlassBackdropState,
        bleedPx: Float
    ): ResolvedPanePlacement {
        // Priority order:
        // 1. [liveBoundsInRootProvider]: exact draw-phase world bounds (FlClash ElasticPress /
        //    popup bloom) — tracked by Compose Snapshot observer for 0-recomposition 120Hz lock.
        // 2. [fixedCaptureBoundsInRoot]: static override when explicitly requested.
        // 3. Live LayoutCoordinates (or frozen bounds when [freezeTransformCapture] is set).
        val liveProvided = liveBoundsInRootProvider?.invoke()?.takeIf { it.width > 0.5f && it.height > 0.5f }
        val fixed = fixedCaptureBoundsInRoot
        val currentPos: Offset
        val currentBounds: Rect
        if (liveProvided != null) {
            currentPos = liveProvided.topLeft
            currentBounds = liveProvided
            panePositionInRoot = currentPos
            paneBoundsInRoot = currentBounds
        } else if (fixed != null && fixed.width > 0.5f && fixed.height > 0.5f) {
            currentPos = fixed.topLeft
            currentBounds = fixed
            panePositionInRoot = currentPos
            paneBoundsInRoot = currentBounds
        } else {
            val freezeNow = freezeTransformCapture && paneBoundsInRoot.width > 0.5f && paneBoundsInRoot.height > 0.5f
            val liveCoords = if (freezeNow) null else latestCoordinates?.takeIf { it.isAttached }
            currentPos = liveCoords?.positionInRoot() ?: panePositionInRoot
            currentBounds = liveCoords?.unclippedBoundsInRoot(currentPos) ?: paneBoundsInRoot
            if (!freezeNow) {
                panePositionInRoot = currentPos
                paneBoundsInRoot = currentBounds
            }
        }

        val paneScaleX = if (paneSize.width > 0.5f && currentBounds.width > 0.5f) {
            currentBounds.width / paneSize.width
        } else {
            1f
        }
        val paneScaleY = if (paneSize.height > 0.5f && currentBounds.height > 0.5f) {
            currentBounds.height / paneSize.height
        } else {
            1f
        }
        val liveSrc = source.sourceCoordinates?.takeIf { it.isAttached }
        val curSrcPos = liveSrc?.positionInRoot() ?: source.sourcePositionInRoot
        val curSrcBounds = liveSrc?.unclippedBoundsInRoot(curSrcPos) ?: source.sourceBoundsInRoot
        val srcScaleX = if (source.sourceSize.width > 0 && curSrcBounds.width > 0.5f) {
            source.sourceSize.width.toFloat() / curSrcBounds.width
        } else {
            1f
        }
        val srcScaleY = if (source.sourceSize.height > 0 && curSrcBounds.height > 0.5f) {
            source.sourceSize.height.toFloat() / curSrcBounds.height
        } else {
            1f
        }

        val paneRootLeft = if (currentBounds.width > 0.5f) currentBounds.left else currentPos.x
        val paneRootTop = if (currentBounds.height > 0.5f) currentBounds.top else currentPos.y
        val srcRootLeft = if (curSrcBounds.width > 0.5f) curSrcBounds.left else curSrcPos.x
        val srcRootTop = if (curSrcBounds.height > 0.5f) curSrcBounds.top else curSrcPos.y

        val invScaleX = 1f / (paneScaleX * srcScaleX).coerceAtLeast(0.01f)
        val invScaleY = 1f / (paneScaleY * srcScaleY).coerceAtLeast(0.01f)
        val offsetX = bleedPx - (paneRootLeft - srcRootLeft) / paneScaleX.coerceAtLeast(0.01f)
        val offsetY = bleedPx - (paneRootTop - srcRootTop) / paneScaleY.coerceAtLeast(0.01f)
        return ResolvedPanePlacement(
            slice = BackdropSliceTransform(offsetX, offsetY, invScaleX, invScaleY),
            paneRootLeft = paneRootLeft,
            paneRootTop = paneRootTop,
            paneScaleX = paneScaleX,
            paneScaleY = paneScaleY,
            srcRootLeft = srcRootLeft,
            srcRootTop = srcRootTop,
            srcScaleX = srcScaleX,
            srcScaleY = srcScaleY
        )
    }

    private fun computeBackdropSliceTransform(
        paneSize: Size,
        source: LiquidGlassBackdropState,
        bleedPx: Float
    ): BackdropSliceTransform = resolvePanePlacement(paneSize, source, bleedPx).slice

    /**
     * Port of FlClash `prism_ui/lib/liquid_glass_capture.dart` (`_place` + `hold`):
     * Pre-blurs a world-space-locked backdrop slot covering [holdBoundsInRoot] +
     * bleed ONCE in unscaled root coordinates, and reuses it across every 120Hz
     * ElasticPress drag or bloom frame while `neededInRoot` remains enclosed and
     * `source.sourceDrawVersion` is unchanged.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun DrawScope.ensureHeldBlurredBase(
        graphicsContext: GraphicsContext,
        source: LiquidGlassBackdropState,
        placement: ResolvedPanePlacement,
        paneSize: Size,
        bleedPx: Float,
        blurPx: Float,
        blurDiv: Int
    ): Rect? {
        val hold = holdBoundsInRoot?.takeIf { it.width > 0.5f && it.height > 0.5f } ?: return null
        val srcWRoot = source.sourceSize.width / placement.srcScaleX.coerceAtLeast(0.01f)
        val srcHRoot = source.sourceSize.height / placement.srcScaleY.coerceAtLeast(0.01f)
        if (srcWRoot < 1f || srcHRoot < 1f) return null
        val srcRect = Rect(
            left = placement.srcRootLeft,
            top = placement.srcRootTop,
            right = placement.srcRootLeft + srcWRoot,
            bottom = placement.srcRootTop + srcHRoot
        )
        val neededRaw = Rect(
            left = placement.paneRootLeft - bleedPx * placement.paneScaleX,
            top = placement.paneRootTop - bleedPx * placement.paneScaleY,
            right = placement.paneRootLeft + (paneSize.width + bleedPx) * placement.paneScaleX,
            bottom = placement.paneRootTop + (paneSize.height + bleedPx) * placement.paneScaleY
        )
        val neededClamped = intersectRect(neededRaw, srcRect)
        val blurPxKey = (blurPx * 16f).toInt()
        val cached = cachedHeldBaseKey
        if (cached != null &&
            baseBlurSlot.layer != null &&
            cached.source === source &&
            cached.sourceDrawVersion == source.sourceDrawVersion &&
            cached.divisor == blurDiv &&
            cached.blurPxKey == blurPxKey &&
            kotlin.math.abs(cached.srcRootLeft - placement.srcRootLeft) <= 0.25f &&
            kotlin.math.abs(cached.srcRootTop - placement.srcRootTop) <= 0.25f &&
            kotlin.math.abs(cached.srcScaleX - placement.srcScaleX) <= 1e-4f &&
            kotlin.math.abs(cached.srcScaleY - placement.srcScaleY) <= 1e-4f &&
            rectEncloses(cached.slotInRoot, neededClamped)
        ) {
            return cached.slotInRoot
        }
        val union = Rect(
            left = min(hold.left, neededRaw.left) - bleedPx,
            top = min(hold.top, neededRaw.top) - bleedPx,
            right = max(hold.right, neededRaw.right) + bleedPx,
            bottom = max(hold.bottom, neededRaw.bottom) + bleedPx
        )
        val clamped = intersectRect(union, srcRect)
        val snappedSlot = Rect(
            left = kotlin.math.floor(clamped.left).coerceAtLeast(srcRect.left),
            top = kotlin.math.floor(clamped.top).coerceAtLeast(srcRect.top),
            right = ceil(clamped.right).coerceAtMost(srcRect.right),
            bottom = ceil(clamped.bottom).coerceAtMost(srcRect.bottom)
        )
        val slotW = ceil(snappedSlot.width).toInt()
        val slotH = ceil(snappedSlot.height).toInt()
        if (slotW < 1 || slotH < 1) return null
        val heldTransform = BackdropSliceTransform(
            offsetX = -(snappedSlot.left - placement.srcRootLeft),
            offsetY = -(snappedSlot.top - placement.srcRootTop),
            invScaleX = 1f / placement.srcScaleX.coerceAtLeast(0.01f),
            invScaleY = 1f / placement.srcScaleY.coerceAtLeast(0.01f)
        )
        val bLayer = baseBlurSlot.recordPyramid(
            scope = this,
            ctx = graphicsContext,
            source = source,
            layerWidth = slotW,
            layerHeight = slotH,
            divisor = blurDiv,
            transform = heldTransform
        )
        val sigma = blurPx / baseBlurSlot.lastDivisor.toFloat()
        baseBlurSlot.applyBlur(bLayer, sigma, sigma)
        cachedHeldBaseKey = HeldBlurSlotKey(
            source = source,
            sourceDrawVersion = source.sourceDrawVersion,
            slotInRoot = snappedSlot,
            divisor = blurDiv,
            blurPxKey = blurPxKey,
            srcRootLeft = placement.srcRootLeft,
            srcRootTop = placement.srcRootTop,
            srcScaleX = placement.srcScaleX,
            srcScaleY = placement.srcScaleY
        )
        return snappedSlot
    }

    private fun ensureGraphicsContext(): GraphicsContext =
        currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }

    private fun ensurePaneLayer(): GraphicsLayer {
        paneLayer?.let { return it }
        val layer = ensureGraphicsContext().createGraphicsLayer()
        paneLayer = layer
        return layer
    }

    private fun releasePaneLayer() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        cachedFrozenSliceKey = null
        cachedHeldBaseKey = null
        cachedPaneSliceKey = null
        lastSliceTransform = null
        paneLayer?.let { layer ->
            paneLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        baseBlurSlot.release(ctx)
        hazeBlurSlot.release(ctx)
        shadowCache.release(ctx)
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    private fun getOrBuildShapePath(size: Size, layoutDirection: LayoutDirection, density: Density): Path {
        val key = Triple(shape, size, layoutDirection)
        if (key == cachedShapeKey && cachedShapePath != null) {
            return cachedShapePath!!
        }
        val outline = shape.createOutline(size, layoutDirection, density)
        val path = Path().apply { addOutline(outline) }
        cachedShapeKey = key
        cachedShapePath = path
        return path
    }

    override fun ContentDrawScope.draw() {
        if (size.width < 1f || size.height < 1f) {
            drawContent()
            return
        }

        val config = currentValueOf(LocalLiquidGlassConfig)
        val enabled = enabledOverride ?: config.enabled
        val quality = qualityOverride ?: config.quality
        val effectiveStyle = style.forDraw(backdrop, quality)

        val shapePath = getOrBuildShapePath(size, layoutDirection, this)
        if (shadows.isNotEmpty()) {
            with(shadowCache) { draw(ensureGraphicsContext(), shapePath, shadows, allowScaleReuse = true) }
        }

        val source = backdrop
        val canSampleBackdrop = enabled &&
            source != null &&
            source.hasRecordedContent &&
            !source.isRecording &&
            source.sourceSize.width > 0 &&
            source.sourceSize.height > 0

        if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val shared = if (fastTransition) {
                val sliceTransform = resolvePanePlacement(size, source, bleedPx = 0f).slice
                val prepared = source.sharedFrost?.prepare(this, source, effectiveStyle, sliceTransform)
                if (prepared != null) {
                    clipPath(shapePath) {
                        prepared.draw(this, sliceTransform)
                    }
                    drawFrostFallback(shapePath, effectiveStyle, overCapture = true)
                }
                prepared
            } else {
                null
            }
            if (shared == null) {
                drawApi33LiquidGlass(source, shapePath, effectiveStyle, quality)
            }
        } else if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            drawApi31BlurFallback(source, shapePath, effectiveStyle)
        } else {
            drawFrostFallback(shapePath, effectiveStyle, overCapture = false)
        }

        if (rim != null) {
            drawRimOuterHairline(shapePath, rim!!)
        }

        drawContent()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ContentDrawScope.drawApi33LiquidGlass(
        source: LiquidGlassBackdropState,
        shapePath: Path,
        effectiveStyle: LiquidGlassStyle,
        quality: LiquidGlassQuality
    ) {
        val bleedDp = computeBackdropBleedDp(effectiveStyle, quality)
        val bleedPx = ceil(bleedDp * density).coerceAtLeast(0f)
        val rawLayerW = ceil(size.width + bleedPx * 2f).toInt().coerceAtLeast(1)
        val rawLayerH = ceil(size.height + bleedPx * 2f).toInt().coerceAtLeast(1)
        val layerWidth = quantizeLayerExtent(rawLayerW, 64)
        val layerHeight = quantizeLayerExtent(rawLayerH, 64)

        val layer = ensurePaneLayer()
        layer.clip = true
        layer.compositingStrategy = if (freezeTransformCapture) {
            CompositingStrategy.Offscreen
        } else {
            CompositingStrategy.Auto
        }
        val placement = resolvePanePlacement(size, source, bleedPx)
        val sliceTransform = placement.slice
        lastBleedPx = bleedPx
        lastSliceTransform = sliceTransform
        val cornersDp = resolveCornerRadiiDp(shape, size, this)
        val blurPx = effectiveStyle.blur * density
        val hazePx = effectiveStyle.hazeBlur * density
        val useDualHaze = quality == LiquidGlassQuality.ULTRA && effectiveStyle.haze > 0f && hazePx > 0.5f
        val blurDiv = if (holdBoundsInRoot != null) frostDivisor(blurPx) else computeBlurDownscaleDivisor(blurPx)
        val hazeDiv = if (useDualHaze) computeBlurDownscaleDivisor(hazePx) else 1
        val useDownscaledBase = blurPx > 0.5f && blurDiv > 1
        val backdropAlreadyBlurred = useDualHaze || useDownscaledBase
        val crop = if (holdBoundsInRoot == null) {
            postBlurCropPx(effectiveStyle, bleedPx, density, backdropAlreadyBlurred)
        } else 0
        val paneSize = IntSize(
            (layerWidth - 2 * crop).coerceAtLeast(1),
            (layerHeight - 2 * crop).coerceAtLeast(1)
        )
        val paneBleedPx = bleedPx - crop

        val effectKey = EffectCacheKey(
            layerWidth = paneSize.width,
            layerHeight = paneSize.height,
            bleedPx = paneBleedPx,
            paneWidth = size.width,
            paneHeight = size.height,
            density = density,
            corners = cornersDp,
            style = effectiveStyle,
            rim = rim,
            glow = glow,
            quality = quality
        )

        val renderEffect = if (effectKey == cachedEffectKey && cachedRenderEffect != null) {
            cachedRenderEffect!!
        } else {
            buildApi33RenderEffect(
                layerWidth = paneSize.width,
                layerHeight = paneSize.height,
                bleedPx = paneBleedPx,
                paneSize = size,
                density = density,
                corners = cornersDp,
                style = effectiveStyle,
                rim = rim,
                glow = glow,
                quality = quality,
                backdropAlreadyBlurred = backdropAlreadyBlurred
            ).asComposeRenderEffect().also {
                cachedEffectKey = effectKey
                cachedRenderEffect = it
            }
        }

        val frozenKey = if (freezeTransformCapture) {
            FrozenSliceKey(
                source = source,
                layerWidth = paneSize.width,
                layerHeight = paneSize.height,
                bleedPx = paneBleedPx,
                transform = sliceTransform,
                style = effectiveStyle,
                quality = quality,
                renderEffect = renderEffect
            )
        } else {
            null
        }
        val canReuseFrozen = frozenKey != null && frozenKey == cachedFrozenSliceKey && layer.renderEffect === renderEffect
        val liveSliceKey = if (!freezeTransformCapture) {
            RecordedBackdropSliceKey(
                sourceIdentity = System.identityHashCode(source),
                sourceDrawVersion = source.sourceDrawVersion,
                layerWidth = layerWidth,
                layerHeight = layerHeight,
                bleedPx = bleedPx,
                blurPxKey = (blurPx * 16f).toInt(),
                hazePxKey = if (useDualHaze) (hazePx * 16f).toInt() else 0,
                hazeAlphaKey = if (useDualHaze) (effectiveStyle.haze.coerceIn(0f, 1f) * 255f).toInt() else 0,
                blurDiv = blurDiv,
                hazeDiv = if (useDualHaze) hazeDiv else 1,
                quality = quality,
                fillColorArgb = 0L,
                transform = sliceTransform
            )
        } else {
            null
        }
        val canReuseRecordedPane = liveSliceKey != null &&
            liveSliceKey.matches(cachedPaneSliceKey) &&
            layer.size == paneSize

        if (!canReuseFrozen) {
            if (!canReuseRecordedPane) {
                val graphicsContext = ensureGraphicsContext()
                if (backdropAlreadyBlurred) {
                    val shared = if (holdBoundsInRoot == null) {
                        source.sharedFrost?.prepare(this, source, effectiveStyle, sliceTransform)
                    } else null
                    var heldBaseSlot: Rect? = null
                    if (useDownscaledBase && shared == null) {
                        heldBaseSlot = ensureHeldBlurredBase(
                            graphicsContext = graphicsContext,
                            source = source,
                            placement = placement,
                            paneSize = size,
                            bleedPx = bleedPx,
                            blurPx = blurPx,
                            blurDiv = blurDiv
                        )
                        if (heldBaseSlot == null) {
                            cachedHeldBaseKey = null
                            val bLayer = baseBlurSlot.recordPyramid(
                                scope = this,
                                ctx = graphicsContext,
                                source = source,
                                layerWidth = layerWidth,
                                layerHeight = layerHeight,
                                divisor = blurDiv,
                                transform = sliceTransform
                            )
                            val s = blurPx / baseBlurSlot.lastDivisor.toFloat()
                            baseBlurSlot.applyBlur(bLayer, s, s)
                        }
                    }
                    if (useDualHaze && shared == null) {
                        val hLayer = hazeBlurSlot.recordPyramid(
                            scope = this,
                            ctx = graphicsContext,
                            source = source,
                            layerWidth = layerWidth,
                            layerHeight = layerHeight,
                            divisor = hazeDiv,
                            transform = sliceTransform,
                            targetAlpha = effectiveStyle.haze.coerceIn(0f, 1f)
                        )
                        val s = hazePx / hazeBlurSlot.lastDivisor.toFloat()
                        hazeBlurSlot.applyBlur(hLayer, s, s)
                    }
                    recordLayerSafely(layer, paneSize) {
                        translate(left = -crop.toFloat(), top = -crop.toFloat()) {
                            if (useDownscaledBase) {
                                if (shared != null) {
                                    shared.draw(this, sliceTransform)
                                } else {
                                    val activeHeld = heldBaseSlot
                                    if (activeHeld != null) {
                                        baseBlurSlot.drawHeldSlotToPane(
                                            scope = this,
                                            slotLeftInRoot = activeHeld.left,
                                            slotTopInRoot = activeHeld.top,
                                            paneLeftInRoot = placement.paneRootLeft,
                                            paneTopInRoot = placement.paneRootTop,
                                            paneScaleX = placement.paneScaleX,
                                            paneScaleY = placement.paneScaleY,
                                            bleedPx = bleedPx
                                        )
                                    } else {
                                        baseBlurSlot.drawUpscaledTo(this)
                                    }
                                }
                            } else {
                                drawBackdropSliceDirect(source, sliceTransform)
                            }
                            if (useDualHaze) {
                                if (shared != null) {
                                    shared.draw(this, sliceTransform)
                                } else {
                                    hazeBlurSlot.drawUpscaledTo(this)
                                }
                            }
                        }
                    }
                } else {
                    recordBackdropSlice(layer, source, layerWidth, layerHeight, bleedPx, transform = sliceTransform)
                }
                cachedPaneSliceKey = liveSliceKey
            }
            if (layer.renderEffect !== renderEffect) {
                layer.renderEffect = renderEffect
            }
            cachedFrozenSliceKey = frozenKey
        }

        clipPath(shapePath) {
            translate(left = -paneBleedPx, top = -paneBleedPx) {
                drawLayer(layer)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildApi33RenderEffect(
        layerWidth: Int,
        layerHeight: Int,
        bleedPx: Float,
        paneSize: Size,
        density: Float,
        corners: CornerRadiiDp,
        style: LiquidGlassStyle,
        rim: LiquidGlassRim?,
        glow: LiquidGlassGlow,
        quality: LiquidGlassQuality,
        backdropAlreadyBlurred: Boolean
    ): RenderEffect {
        val ring = (shaderRing as? RuntimeShaderRing)
            ?: RuntimeShaderRing(LIQUID_GLASS_CORE_SHADER).also { shaderRing = it }

        val widthDp = paneSize.width / density
        val heightDp = paneSize.height / density

        val curvesKey = Triple(widthDp, heightDp, corners)
        val curves = if (curvesKey == cachedCurvesKey && cachedCurves != null) {
            cachedCurves!!
        } else {
            liquidGlassCornerCurves(widthDp, heightDp, corners).also {
                cachedCurvesKey = curvesKey
                cachedCurves = it
            }
        }

        val rimKey = QuadKey(rim, widthDp, heightDp, corners.topLeft)
        val rimUniforms = if (rimKey == cachedRimKey && cachedRimUniforms != null) {
            cachedRimUniforms!!
        } else {
            computeRimUniforms(rim, widthDp, heightDp, corners.topLeft).also {
                cachedRimKey = rimKey
                cachedRimUniforms = it
            }
        }

        return buildLiquidGlassCoreRenderEffect(
            shaderRing = ring,
            backdropWidthPx = layerWidth.toFloat(),
            backdropHeightPx = layerHeight.toFloat(),
            bleedPx = bleedPx,
            widthDp = widthDp,
            heightDp = heightDp,
            density = density,
            corners = corners,
            curves = curves,
            rimUniforms = rimUniforms,
            style = style,
            rim = rim,
            glow = glow,
            quality = quality,
            backdropAlreadyBlurred = backdropAlreadyBlurred
        )
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun ContentDrawScope.drawApi31BlurFallback(
        source: LiquidGlassBackdropState,
        shapePath: Path,
        effectiveStyle: LiquidGlassStyle
    ) {
        val blurDp = if (effectiveStyle.haze > 0f) effectiveStyle.hazeBlur else effectiveStyle.blur
        val blurPx = blurDp * density
        val bleedPx = ceil(min(blurPx * 1.5f, 36f)).coerceAtLeast(0f)
        val layerWidth = ceil(size.width + bleedPx * 2f).toInt().coerceAtLeast(1)
        val layerHeight = ceil(size.height + bleedPx * 2f).toInt().coerceAtLeast(1)

        val layer = ensurePaneLayer()
        layer.clip = true
        val placement = resolvePanePlacement(size, source, bleedPx)
        val sliceTransform = placement.slice
        val blurDiv = if (holdBoundsInRoot != null) frostDivisor(blurPx) else computeBlurDownscaleDivisor(blurPx)
        val useDownscaledBase = blurPx > 0.5f && blurDiv > 1
        if (useDownscaledBase) {
            val graphicsContext = currentValueOf(LocalGraphicsContext)
            val heldBaseSlot = ensureHeldBlurredBase(
                graphicsContext = graphicsContext,
                source = source,
                placement = placement,
                paneSize = size,
                bleedPx = bleedPx,
                blurPx = blurPx,
                blurDiv = blurDiv
            )
            if (heldBaseSlot == null) {
                cachedHeldBaseKey = null
                val bLayer = baseBlurSlot.recordPyramid(
                    scope = this,
                    ctx = graphicsContext,
                    source = source,
                    layerWidth = layerWidth,
                    layerHeight = layerHeight,
                    divisor = blurDiv,
                    transform = sliceTransform
                )
                val s = blurPx / baseBlurSlot.lastDivisor.toFloat()
                baseBlurSlot.applyBlur(bLayer, s, s)
            }
            recordLayerSafely(layer, IntSize(layerWidth, layerHeight)) {
                if (heldBaseSlot != null) {
                    baseBlurSlot.drawHeldSlotToPane(
                        scope = this,
                        slotLeftInRoot = heldBaseSlot.left,
                        slotTopInRoot = heldBaseSlot.top,
                        paneLeftInRoot = placement.paneRootLeft,
                        paneTopInRoot = placement.paneRootTop,
                        paneScaleX = placement.paneScaleX,
                        paneScaleY = placement.paneScaleY,
                        bleedPx = bleedPx
                    )
                } else {
                    baseBlurSlot.drawUpscaledTo(this)
                }
            }
        } else {
            recordBackdropSlice(layer, source, layerWidth, layerHeight, bleedPx, transform = sliceTransform)
        }

        val opticsMatrix = android.graphics.ColorMatrix(opticsColorMatrix(effectiveStyle.saturation, effectiveStyle.brightness).values)
        val colorEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(opticsMatrix))
        val effect = if (blurPx > 0.5f && !useDownscaledBase) {
            RenderEffect.createChainEffect(
                colorEffect,
                RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            )
        } else {
            colorEffect
        }
        layer.renderEffect = effect.asComposeRenderEffect()

        clipPath(shapePath) {
            translate(left = -bleedPx, top = -bleedPx) {
                drawLayer(layer)
            }
        }
        drawFrostFallback(shapePath, effectiveStyle, overCapture = true)
    }

    private fun DrawScope.drawFrostFallback(
        shapePath: Path,
        effectiveStyle: LiquidGlassStyle,
        overCapture: Boolean
    ) {
        val fillColor = if (overCapture) {
            effectiveStyle.tint
        } else {
            effectiveStyle.tint.copy(alpha = min(1f, effectiveStyle.tint.alpha + 0.2f))
        }
        clipPath(shapePath) {
            drawPath(path = shapePath, color = fillColor)
            if (effectiveStyle.rim > 0f) {
                val rimAlpha = effectiveStyle.rim.coerceIn(0f, 1f)
                drawPath(
                    path = shapePath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = rimAlpha),
                            Color.White.copy(alpha = rimAlpha * 0.15f),
                            Color.White.copy(alpha = rimAlpha * 0.5f)
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    ),
                    style = Stroke(width = (effectiveStyle.rimWidth * 2f) * density)
                )
            }
            val hairlineStrength = (effectiveStyle.hairline + effectiveStyle.effectiveHairlineSide) * 0.5f * 0.3f
            if (hairlineStrength > 0f) {
                drawPath(
                    path = shapePath,
                    color = Color.Black.copy(alpha = hairlineStrength.coerceIn(0f, 1f)),
                    style = Stroke(width = (HAIRLINE_WIDTH_DP * 2f) * density)
                )
            }
            if (glow.strength > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (glow.strength * 0.85f).coerceIn(0f, 1f)),
                            Color.Transparent
                        ),
                        center = glow.center,
                        radius = max(glow.reach, 1f)
                    ),
                    radius = max(glow.reach, 1f),
                    center = glow.center,
                    blendMode = BlendMode.Plus
                )
            }
        }
    }

    private fun DrawScope.drawRimOuterHairline(shapePath: Path, rim: LiquidGlassRim) {
        val key = Triple(size, density, Triple(rim.side, rim.corner, rim.flat))
        val brush: Brush
        val stroke: Stroke
        if (key == cachedHairlineKey && cachedHairlineBrush != null && cachedHairlineStroke != null) {
            brush = cachedHairlineBrush!!
            stroke = cachedHairlineStroke!!
        } else {
            val strokePx = HAIRLINE_WIDTH_DP * density
            val radius = min(size.width, size.height) * 0.5f
            val across = min(radius / max(size.width, 1f), 0.4f)
            brush = Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = rim.side),
                (across * 0.25f) to Color.Black.copy(alpha = rim.corner),
                across to Color.Black.copy(alpha = rim.flat),
                (1f - across) to Color.Black.copy(alpha = rim.flat),
                (1f - across * 0.25f) to Color.Black.copy(alpha = rim.corner),
                1f to Color.Black.copy(alpha = rim.side)
            )
            stroke = Stroke(width = strokePx)
            cachedHairlineKey = key
            cachedHairlineBrush = brush
            cachedHairlineStroke = stroke
        }
        drawPath(
            path = shapePath,
            brush = brush,
            style = stroke
        )
    }
}

private data class FrozenSliceKey(
    val source: LiquidGlassBackdropState,
    val layerWidth: Int,
    val layerHeight: Int,
    val bleedPx: Float,
    val transform: BackdropSliceTransform,
    val style: LiquidGlassStyle,
    val quality: LiquidGlassQuality,
    val renderEffect: ComposeRenderEffect
)

private data class HeldBlurSlotKey(
    val source: LiquidGlassBackdropState,
    val sourceDrawVersion: Long,
    val slotInRoot: Rect,
    val divisor: Int,
    val blurPxKey: Int,
    val srcRootLeft: Float,
    val srcRootTop: Float,
    val srcScaleX: Float,
    val srcScaleY: Float
)

/**
 * Cache key for reusing a pane or dock layer's already-recorded backdrop blur
 * pyramid across frames where the source backdrop, geometry, and blur parameters
 * have not changed (e.g. touch glow, press swell, or dock lens drag over a static page).
 */
internal data class RecordedBackdropSliceKey(
    val sourceIdentity: Int,
    val sourceDrawVersion: Long,
    val layerWidth: Int,
    val layerHeight: Int,
    val bleedPx: Float,
    val blurPxKey: Int,
    val hazePxKey: Int,
    val hazeAlphaKey: Int,
    val blurDiv: Int,
    val hazeDiv: Int,
    val quality: LiquidGlassQuality,
    val fillColorArgb: Long,
    val transform: BackdropSliceTransform
) {
    fun matches(other: RecordedBackdropSliceKey?): Boolean =
        other != null &&
            sourceIdentity == other.sourceIdentity &&
            sourceDrawVersion == other.sourceDrawVersion &&
            layerWidth == other.layerWidth &&
            layerHeight == other.layerHeight &&
            bleedPx == other.bleedPx &&
            blurPxKey == other.blurPxKey &&
            hazePxKey == other.hazePxKey &&
            hazeAlphaKey == other.hazeAlphaKey &&
            blurDiv == other.blurDiv &&
            hazeDiv == other.hazeDiv &&
            quality == other.quality &&
            fillColorArgb == other.fillColorArgb &&
            transform.approximatelyEquals(other.transform)
}

internal fun rectEncloses(outer: Rect, inner: Rect, eps: Float = 0.5f): Boolean =
    outer.left <= inner.left + eps &&
        outer.top <= inner.top + eps &&
        outer.right >= inner.right - eps &&
        outer.bottom >= inner.bottom - eps

private fun intersectRect(a: Rect, b: Rect): Rect {
    val l = max(a.left, b.left)
    val t = max(a.top, b.top)
    val r = max(l, min(a.right, b.right))
    val bt = max(t, min(a.bottom, b.bottom))
    return Rect(l, t, r, bt)
}

internal data class BackdropSliceTransform(
    val offsetX: Float,
    val offsetY: Float,
    val invScaleX: Float,
    val invScaleY: Float
) {
    fun approximatelyEquals(other: BackdropSliceTransform): Boolean =
        kotlin.math.abs(offsetX - other.offsetX) <= 0.25f &&
            kotlin.math.abs(offsetY - other.offsetY) <= 0.25f &&
            kotlin.math.abs(invScaleX - other.invScaleX) <= 1e-4f &&
            kotlin.math.abs(invScaleY - other.invScaleY) <= 1e-4f
}

/**
 * Reusable anti-aliased multi-stage 2x box-filter mip pyramid with a cached
 * Gaussian blur [ComposeRenderEffect].
 *
 * Every downscale stage scales strictly by `0.5f` with integer-snapped source
 * coordinates (`ceil(offset)`), turning each GPU bilinear tap into an exact
 * 2x2 box average (4x4 at div=4, 8x8 at div=8) so ZERO source pixels are
 * skipped and scrolling thin strokes/icons behind glass never strobe or flicker.
 */
internal class DownscaledBlurSlot {
    var layer: GraphicsLayer? = null
        private set
    private var mip0: GraphicsLayer? = null
    private var mip1: GraphicsLayer? = null
    private var cachedSigmaXKey: Int = -1
    private var cachedSigmaYKey: Int = -1
    private var cachedEffect: ComposeRenderEffect? = null
    internal var lastDivisor: Int = 1
        private set
    internal var lastRemX: Float = 0f
        private set
    internal var lastRemY: Float = 0f
        private set

    fun ensureLayer(ctx: GraphicsContext): GraphicsLayer =
        layer ?: ctx.createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also { layer = it }

    private fun ensureMip0(ctx: GraphicsContext): GraphicsLayer =
        mip0 ?: ctx.createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also { mip0 = it }

    private fun ensureMip1(ctx: GraphicsContext): GraphicsLayer =
        mip1 ?: ctx.createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also { mip1 = it }

    /**
     * Records [source] down through 1, 2, or 3 exact `0.5x` offscreen box-filter
     * stages (`divisor` = 2, 4, or 8) into [layer], returning [layer].
     */
    fun recordPyramid(
        scope: DrawScope,
        ctx: GraphicsContext,
        source: LiquidGlassBackdropState,
        layerWidth: Int,
        layerHeight: Int,
        divisor: Int,
        transform: BackdropSliceTransform,
        fillColor: Color = Color.Unspecified,
        targetAlpha: Float = 1f
    ): GraphicsLayer {
        val stages = when {
            divisor >= 8 -> 3
            divisor >= 4 -> 2
            else -> 1
        }
        val effectiveDiv = 1 shl stages
        val snappedX = ceil(transform.offsetX)
        val snappedY = ceil(transform.offsetY)
        lastDivisor = effectiveDiv
        lastRemX = transform.offsetX - snappedX
        lastRemY = transform.offsetY - snappedY

        val w1 = ((layerWidth + 2) / 2).coerceAtLeast(1)
        val h1 = ((layerHeight + 2) / 2).coerceAtLeast(1)

        val stage1Target = if (stages == 1) ensureLayer(ctx) else ensureMip0(ctx)
        stage1Target.clip = true
        if (stages > 1) {
            stage1Target.renderEffect = null
            stage1Target.alpha = 1f
        } else {
            stage1Target.alpha = targetAlpha
        }
        scope.recordLayerSafely(stage1Target, IntSize(w1, h1)) {
            if (fillColor != Color.Unspecified && fillColor.alpha > 0f) {
                drawRect(color = fillColor)
            }
            drawIntoCanvas { canvas ->
                canvas.save()
                canvas.scale(0.5f, 0.5f)
                canvas.translate(snappedX, snappedY)
                if (kotlin.math.abs(transform.invScaleX - 1f) > 1e-5f || kotlin.math.abs(transform.invScaleY - 1f) > 1e-5f) {
                    canvas.scale(transform.invScaleX, transform.invScaleY)
                }
                drawLayer(source.graphicsLayer)
                canvas.restore()
            }
        }
        if (stages == 1) return stage1Target

        val w2 = ((w1 + 1) / 2).coerceAtLeast(1)
        val h2 = ((h1 + 1) / 2).coerceAtLeast(1)
        val stage2Target = if (stages == 2) ensureLayer(ctx) else ensureMip1(ctx)
        stage2Target.clip = true
        if (stages > 2) {
            stage2Target.renderEffect = null
            stage2Target.alpha = 1f
        } else {
            stage2Target.alpha = targetAlpha
        }
        scope.recordLayerSafely(stage2Target, IntSize(w2, h2)) {
            drawIntoCanvas { canvas ->
                canvas.save()
                canvas.scale(0.5f, 0.5f)
                drawLayer(stage1Target)
                canvas.restore()
            }
        }
        if (stages == 2) return stage2Target

        val w3 = ((w2 + 1) / 2).coerceAtLeast(1)
        val h3 = ((h2 + 1) / 2).coerceAtLeast(1)
        val stage3Target = ensureLayer(ctx)
        stage3Target.clip = true
        stage3Target.alpha = targetAlpha
        scope.recordLayerSafely(stage3Target, IntSize(w3, h3)) {
            drawIntoCanvas { canvas ->
                canvas.save()
                canvas.scale(0.5f, 0.5f)
                drawLayer(stage2Target)
                canvas.restore()
            }
        }
        return stage3Target
    }

    /**
     * Composites the blurred pyramid [layer] back onto a full-res target with
     * exact power-of-two upscale and exact sub-pixel offset restoration.
     */
    fun drawUpscaledTo(scope: DrawScope) {
        val target = layer ?: return
        if (target.size.width <= 0 || target.size.height <= 0) return
        val scale = lastDivisor.toFloat()
        scope.drawIntoCanvas { canvas ->
            canvas.save()
            if (lastRemX != 0f || lastRemY != 0f) {
                canvas.translate(lastRemX, lastRemY)
            }
            canvas.scale(scale, scale)
            with(scope) { drawLayer(target) }
            canvas.restore()
        }
    }

    /**
     * Slices a world-space pre-blurred held [layer] into a pane layer whose
     * visual screen bounds are scaled by ([paneScaleX], [paneScaleY]) and offset
     * to ([paneLeftInRoot], [paneTopInRoot]), canceling the ancestor transform
     * identically so the blurred backdrop stays 1:1 locked to real screen pixels
     * with zero stretching or sliding during ElasticPress drag and bloom.
     */
    fun drawHeldSlotToPane(
        scope: DrawScope,
        slotLeftInRoot: Float,
        slotTopInRoot: Float,
        paneLeftInRoot: Float,
        paneTopInRoot: Float,
        paneScaleX: Float,
        paneScaleY: Float,
        bleedPx: Float
    ) {
        val target = layer ?: return
        if (target.size.width <= 0 || target.size.height <= 0) return
        val safeScaleX = paneScaleX.coerceAtLeast(0.01f)
        val safeScaleY = paneScaleY.coerceAtLeast(0.01f)
        val tx = bleedPx + (slotLeftInRoot - paneLeftInRoot + lastRemX) / safeScaleX
        val ty = bleedPx + (slotTopInRoot - paneTopInRoot + lastRemY) / safeScaleY
        val sx = lastDivisor.toFloat() / safeScaleX
        val sy = lastDivisor.toFloat() / safeScaleY
        scope.drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(tx, ty)
            canvas.scale(sx, sy)
            with(scope) { drawLayer(target) }
            canvas.restore()
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    fun applyBlur(target: GraphicsLayer, sigmaX: Float, sigmaY: Float) {
        val sx = sigmaX.coerceAtLeast(0.5f)
        val sy = sigmaY.coerceAtLeast(0.5f)
        val kx = (sx * 16f).toInt()
        val ky = (sy * 16f).toInt()
        val effect = if (kx == cachedSigmaXKey && ky == cachedSigmaYKey && cachedEffect != null) {
            cachedEffect!!
        } else {
            RenderEffect.createBlurEffect(sx, sy, Shader.TileMode.CLAMP)
                .asComposeRenderEffect()
                .also {
                    cachedSigmaXKey = kx
                    cachedSigmaYKey = ky
                    cachedEffect = it
                }
        }
        target.renderEffect = effect
    }

    fun release(ctx: GraphicsContext?) {
        val l = layer
        val m0 = mip0
        val m1 = mip1
        layer = null
        mip0 = null
        mip1 = null
        cachedEffect = null
        cachedSigmaXKey = -1
        cachedSigmaYKey = -1
        lastDivisor = 1
        lastRemX = 0f
        lastRemY = 0f
        if (ctx != null) {
            if (l != null) ctx.releaseGraphicsLayer(l)
            if (m0 != null) ctx.releaseGraphicsLayer(m0)
            if (m1 != null) ctx.releaseGraphicsLayer(m1)
        }
    }
}

internal data class MipPyramidSpec(
    val stages: Int,
    val divisor: Int,
    val widths: IntArray,
    val heights: IntArray
) {
    val finalWidth: Int get() = widths[stages - 1]
    val finalHeight: Int get() = heights[stages - 1]
}

internal fun computeMipPyramidSpec(
    width: Int,
    height: Int,
    divisor: Int
): MipPyramidSpec {
    val stages = when {
        divisor >= 8 -> 3
        divisor >= 4 -> 2
        else -> 1
    }
    val widths = IntArray(stages)
    val heights = IntArray(stages)
    var cw = width + 1
    var ch = height + 1
    for (i in 0 until stages) {
        cw = ((cw + 1) / 2).coerceAtLeast(1)
        ch = ((ch + 1) / 2).coerceAtLeast(1)
        widths[i] = cw
        heights[i] = ch
    }
    return MipPyramidSpec(
        stages = stages,
        divisor = 1 shl stages,
        widths = widths,
        heights = heights
    )
}

/** Each active shadow owns its layer and blur, even while its outline changes every frame. */
private class ShadowBlurSlot(val layer: GraphicsLayer) {
    var sigma = -1f
    var divisor = 1
}

@RequiresApi(Build.VERSION_CODES.S)
private fun DrawScope.recordOutsideShadows(
    ctx: GraphicsContext,
    target: GraphicsLayer,
    slots: MutableList<ShadowBlurSlot>,
    shadows: List<LiquidGlassShadow>,
    shapePath: Path,
    extent: IntSize,
    shiftX: Float,
    shiftY: Float,
    clipSingleShadow: Boolean = false
) {
    // Record all children before their parent. Keep the immutable native effect attached
    // when only position, size, colour or the superellipse path changed.
    var nextSlot = 0
    for (shadow in shadows) {
        if (shadow.color.alpha <= 0.001f) continue
        val blurPx = shadow.blurRadius.toPx()
        if (blurPx <= 0.5f) continue
        val slot = slots.getOrNull(nextSlot++) ?: ShadowBlurSlot(ctx.createGraphicsLayer()).also {
            it.layer.clip = false
            slots.add(it)
        }
        val div = computeBlurDownscaleDivisor(blurPx)
        slot.divisor = div
        val invDiv = 1f / div
        val w = ((extent.width + div - 1) / div).coerceAtLeast(1)
        val h = ((extent.height + div - 1) / div).coerceAtLeast(1)
        val x = shiftX + shadow.offset.x.toPx()
        val y = shiftY + shadow.offset.y.toPx()
        recordLayerSafely(slot.layer, IntSize(w, h)) {
            drawIntoCanvas { canvas ->
                canvas.save()
                canvas.scale(invDiv, invDiv)
                canvas.translate(x, y)
                drawPath(path = shapePath, color = shadow.color)
                canvas.restore()
            }
        }
        val sigma = (blurPx * invDiv).coerceAtLeast(0.5f)
        if (slot.sigma != sigma) {
            slot.layer.renderEffect = RenderEffect.createBlurEffect(
                sigma, sigma, Shader.TileMode.DECAL
            ).asComposeRenderEffect()
            slot.sigma = sigma
        }
    }
    // A single moving shadow can clip the blurred child directly. DstOut would require
    // another full-resolution offscreen buffer, resized throughout the sheet animation.
    val directClip = clipSingleShadow && shadows.size == 1 && nextSlot == 1
    target.compositingStrategy = if (directClip) CompositingStrategy.ModulateAlpha else CompositingStrategy.Offscreen
    recordLayerSafely(target, extent) {
        var index = 0
        for (shadow in shadows) {
            if (shadow.color.alpha <= 0.001f) continue
            if (shadow.blurRadius.toPx() > 0.5f) {
                val slot = slots[index++]
                val scale = slot.divisor.toFloat()
                drawIntoCanvas { canvas ->
                    canvas.save()
                    if (directClip) {
                        canvas.translate(shiftX, shiftY)
                        canvas.clipPath(shapePath, ClipOp.Difference)
                        canvas.translate(-shiftX, -shiftY)
                    }
                    canvas.scale(scale, scale)
                    drawLayer(slot.layer)
                    canvas.restore()
                }
            } else {
                translate(left = shiftX + shadow.offset.x.toPx(), top = shiftY + shadow.offset.y.toPx()) {
                    drawPath(path = shapePath, color = shadow.color)
                }
            }
        }
        if (!directClip) {
            translate(left = shiftX, top = shiftY) {
                drawPath(path = shapePath, color = Color.Black, blendMode = BlendMode.DstOut)
            }
        }
    }
}

/**
 * GPU-cached offscreen outside shadow layer: renders the blurred drop shadow ONCE
 * into a [GraphicsLayer] keyed by shape, size, shadow spec, and density (invariant
 * to `scaleX`/`scaleY`/`translationX`/`translationY` during 120Hz bloom and elastic
 * press animations). Eliminates per-frame CPU [BlurMaskFilter] bitmap uploads and
 * concave EvenOdd clip masks.
 */
internal class OutsideShadowCache {
    private var cachedKey: Any? = null
    private var shadowLayer: GraphicsLayer? = null
    private val blurLayers = ArrayList<ShadowBlurSlot>(2)
    private var cachedReach: Float = 0f
    private var cachedSize: Size = Size.Zero
    private var cachedShadows: List<LiquidGlassShadow>? = null
    private var cachedDensity: Float = -1f

    fun DrawScope.draw(
        ctx: GraphicsContext,
        shapePath: Path,
        shadows: List<LiquidGlassShadow>,
        allowScaleReuse: Boolean = false
    ) {
        if (shadows.isEmpty()) return
        val key = QuadKey(shapePath, size, shadows, density)
        val existing = shadowLayer
        if (key == cachedKey && existing != null && existing.size.width > 0 && existing.size.height > 0) {
            translate(left = -cachedReach, top = -cachedReach) {
                drawLayer(existing)
            }
            return
        }
        if (allowScaleReuse &&
            existing != null &&
            cachedShadows == shadows &&
            cachedDensity == density &&
            cachedSize.width > 1f &&
            cachedSize.height > 1f &&
            existing.size.width > 0 &&
            existing.size.height > 0
        ) {
            val sx = size.width / cachedSize.width
            val sy = size.height / cachedSize.height
            // Only scale-reuse under near-uniform scale changes. Non-uniform scaling
            // crushes pill end-caps into square corners around collapsed circles.
            if (kotlin.math.abs(sx - sy) <= 0.04f && sx in 0.85f..1.15f && sy in 0.85f..1.15f) {
                drawIntoCanvas { canvas ->
                    canvas.save()
                    canvas.translate(-cachedReach * sx, -cachedReach * sy)
                    canvas.scale(sx, sy)
                    drawLayer(existing)
                    canvas.restore()
                }
                return
            }
        }

        var reach = 0f
        for (shadow in shadows) {
            if (shadow.color.alpha <= 0.001f) continue
            val ox = shadow.offset.x.toPx()
            val oy = shadow.offset.y.toPx()
            val dist = kotlin.math.sqrt(ox * ox + oy * oy)
            val blurPx = shadow.blurRadius.toPx()
            reach = max(reach, dist + shadow.spread.toPx() + blurPx * 2.5f)
        }
        if (reach < 1f) return

        val reachInt = ceil(reach).toInt()
        val totalW = quantizeLayerExtent((ceil(size.width).toInt() + reachInt * 2).coerceAtLeast(1), 32)
        val totalH = quantizeLayerExtent((ceil(size.height).toInt() + reachInt * 2).coerceAtLeast(1), 32)
        val target = existing ?: ctx.createGraphicsLayer().also { shadowLayer = it }
        target.clip = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            recordOutsideShadows(ctx, target, blurLayers, shadows, shapePath,
                IntSize(totalW, totalH), reachInt.toFloat(), reachInt.toFloat(), clipSingleShadow = true)
        } else {
            target.compositingStrategy = CompositingStrategy.Offscreen
            val androidPath = shapePath.asAndroidPath()
            recordLayerSafely(target, IntSize(totalW, totalH)) {
                drawIntoCanvas { canvas ->
                    val nativeCanvas = canvas.nativeCanvas
                    for (shadow in shadows) {
                        if (shadow.color.alpha <= 0.001f) continue
                        val blurPx = shadow.blurRadius.toPx()
                        val paint = Paint().asFrameworkPaint().apply {
                            isAntiAlias = true
                            color = shadow.color.toArgb()
                            style = android.graphics.Paint.Style.FILL
                            if (blurPx > 0.5f) {
                                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                            }
                        }
                        nativeCanvas.save()
                        nativeCanvas.translate(reachInt + shadow.offset.x.toPx(), reachInt + shadow.offset.y.toPx())
                        nativeCanvas.drawPath(androidPath, paint)
                        nativeCanvas.restore()
                    }
                }
                translate(left = reachInt.toFloat(), top = reachInt.toFloat()) {
                    drawPath(path = shapePath, color = Color.Black, blendMode = BlendMode.DstOut)
                }
            }
        }

        cachedKey = key
        cachedReach = reachInt.toFloat()
        cachedSize = size
        cachedShadows = shadows
        cachedDensity = density
        translate(left = -cachedReach, top = -cachedReach) {
            drawLayer(target)
        }
    }

    fun release(ctx: GraphicsContext?) {
        val target = shadowLayer
        shadowLayer = null
        cachedKey = null
        cachedReach = 0f
        cachedSize = Size.Zero
        cachedShadows = null
        cachedDensity = -1f
        if (ctx != null) {
            if (target != null) ctx.releaseGraphicsLayer(target)
            for (slot in blurLayers) {
                ctx.releaseGraphicsLayer(slot.layer)
            }
        }
        blurLayers.clear()
    }
}

internal fun DrawScope.drawLiquidGlassOutsideShadows(
    shapePath: Path,
    shadows: List<LiquidGlassShadow>
) {
    var reach = 0f
    for (shadow in shadows) {
        val ox = shadow.offset.x.toPx()
        val oy = shadow.offset.y.toPx()
        val dist = kotlin.math.sqrt(ox * ox + oy * oy)
        reach = max(reach, dist + shadow.spread.toPx() + shadow.blurRadius.toPx() * 2.5f)
    }
    val shapeBounds = shapePath.getBounds()
    val maskLeft = min(0f, shapeBounds.left) - reach
    val maskTop = min(0f, shapeBounds.top) - reach
    val maskRight = max(size.width, shapeBounds.right) + reach
    val maskBottom = max(size.height, shapeBounds.bottom) + reach
    val outsideMask = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(maskLeft, maskTop, maskRight, maskBottom))
        addPath(shapePath)
    }
    clipPath(outsideMask) {
        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas
            val androidPath = shapePath.asAndroidPath()
            for (shadow in shadows) {
                if (shadow.color.alpha <= 0.001f) continue
                val blurPx = shadow.blurRadius.toPx()
                val paint = Paint().asFrameworkPaint().apply {
                    isAntiAlias = true
                    color = shadow.color.toArgb()
                    style = android.graphics.Paint.Style.FILL
                    if (blurPx > 0.5f) {
                        maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                }
                nativeCanvas.save()
                nativeCanvas.translate(shadow.offset.x.toPx(), shadow.offset.y.toPx())
                nativeCanvas.drawPath(androidPath, paint)
                nativeCanvas.restore()
            }
        }
    }
}

private fun resolveCornerRadiiDp(shape: Shape, size: Size, density: Density): CornerRadiiDp {
    val widthDp = size.width / density.density
    val heightDp = size.height / density.density
    if (shape is CornerBasedShape) {
        val inv = 1f / density.density
        return CornerRadiiDp(
            topLeft = shape.topStart.toPx(size, density) * inv,
            topRight = shape.topEnd.toPx(size, density) * inv,
            bottomRight = shape.bottomEnd.toPx(size, density) * inv,
            bottomLeft = shape.bottomStart.toPx(size, density) * inv
        ).clampedTo(widthDp, heightDp)
    }
    return when (val outline = shape.createOutline(size, LayoutDirection.Ltr, density)) {
        is Outline.Rounded -> {
            val rr = outline.roundRect
            val inv = 1f / density.density
            CornerRadiiDp(
                topLeft = rr.topLeftCornerRadius.x * inv,
                topRight = rr.topRightCornerRadius.x * inv,
                bottomRight = rr.bottomRightCornerRadius.x * inv,
                bottomLeft = rr.bottomLeftCornerRadius.x * inv
            ).clampedTo(widthDp, heightDp)
        }
        is Outline.Rectangle -> CornerRadiiDp(0f, 0f, 0f, 0f)
        is Outline.Generic -> {
            val pill = min(widthDp, heightDp) * 0.5f
            CornerRadiiDp(pill, pill, pill, pill)
        }
    }
}

private data class EffectCacheKey(
    val layerWidth: Int,
    val layerHeight: Int,
    val bleedPx: Float,
    val paneWidth: Float,
    val paneHeight: Float,
    val density: Float,
    val corners: CornerRadiiDp,
    val style: LiquidGlassStyle,
    val rim: LiquidGlassRim?,
    val glow: LiquidGlassGlow,
    val quality: LiquidGlassQuality
)

private data class QuadKey<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

enum class LiquidGlassBlurDirection {
    /** Max blur at top edge (y = 0), progressively easing to 0 at bottom edge. */
    TOP_TO_BOTTOM,
    /** 0 blur at top edge, progressively increasing to max blur at bottom edge. */
    BOTTOM_TO_TOP
}

/**
 * Progressive optical content blur for floating top bars / headers (inspired by
 * iOS 26 / prism_ui FloatingHeader, replacing solid rectangular bar masks).
 *
 * - Android 13+ (API 33+): True 2-pass separable variable-radius 1D Gaussian blur
 *   via chained AGSL RuntimeShaders (`sigma(y)` smoothly decaying from [maxBlurDp]
 *   to `0dp` with zero double-vision ghosting and zero hard edge).
 * - Android 12 (API 31–32): Hardware RenderEffect blur feathered via BlendMode.DstIn
 *   ease-in-out vertical alpha mask.
 * - Android <12 or when disabled: Multi-stop ease-in-out atmospheric veil gradient.
 */
fun Modifier.liquidGlassProgressiveBlur(
    backdrop: LiquidGlassBackdropState?,
    veilColor: Color = Color.Unspecified,
    maxBlurDp: Float = 20f,
    veilMaxAlpha: Float = 0.45f,
    progress: Float = 1f,
    curveExponent: Float = 1.35f,
    direction: LiquidGlassBlurDirection = LiquidGlassBlurDirection.TOP_TO_BOTTOM,
    enabledOverride: Boolean? = null,
    progressProvider: (() -> Float)? = null
): Modifier = this
    // Isolate progressive blur into its own lightweight RenderNode (Auto compositing,
    // zero extra offscreen FBO) so onSourceDrawn -> invalidateDraw() terminates at this
    // consumer's OwnedLayer and NEVER bubbles up into an enclosing LiquidGlassSourceNode
    // (preventing a perpetual 120Hz full-screen re-record feedback loop).
    .graphicsLayer()
    .then(
        LiquidGlassProgressiveBlurElement(
            backdrop = backdrop,
            veilColor = veilColor,
            maxBlurDp = maxBlurDp,
            veilMaxAlpha = veilMaxAlpha,
            progress = progress,
            curveExponent = curveExponent,
            direction = direction,
            enabledOverride = enabledOverride,
            progressProvider = progressProvider
        )
    )

private data class LiquidGlassProgressiveBlurElement(
    val backdrop: LiquidGlassBackdropState?,
    val veilColor: Color,
    val maxBlurDp: Float,
    val veilMaxAlpha: Float,
    val progress: Float,
    val curveExponent: Float,
    val direction: LiquidGlassBlurDirection,
    val enabledOverride: Boolean?,
    val progressProvider: (() -> Float)?
) : ModifierNodeElement<LiquidGlassProgressiveBlurNode>() {

    override fun create(): LiquidGlassProgressiveBlurNode = LiquidGlassProgressiveBlurNode(
        backdrop = backdrop,
        veilColor = veilColor,
        maxBlurDp = maxBlurDp,
        veilMaxAlpha = veilMaxAlpha,
        progress = progress,
        curveExponent = curveExponent,
        direction = direction,
        enabledOverride = enabledOverride,
        progressProvider = progressProvider
    )

    override fun update(node: LiquidGlassProgressiveBlurNode) {
        node.updateParams(
            backdrop = backdrop,
            veilColor = veilColor,
            maxBlurDp = maxBlurDp,
            veilMaxAlpha = veilMaxAlpha,
            progress = progress,
            curveExponent = curveExponent,
            direction = direction,
            enabledOverride = enabledOverride,
            progressProvider = progressProvider
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassProgressiveBlur"
        properties["maxBlurDp"] = maxBlurDp
        properties["veilMaxAlpha"] = veilMaxAlpha
        properties["progress"] = progress
        properties["direction"] = direction
    }
}

private class LiquidGlassProgressiveBlurNode(
    backdrop: LiquidGlassBackdropState?,
    private var veilColor: Color,
    private var maxBlurDp: Float,
    private var veilMaxAlpha: Float,
    private var progress: Float,
    private var curveExponent: Float,
    private var direction: LiquidGlassBlurDirection,
    private var enabledOverride: Boolean?,
    private var progressProvider: (() -> Float)?
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode,
    CompositionLocalConsumerModifierNode {

    private var backdrop: LiquidGlassBackdropState? = backdrop
    private var latestCoordinates: LayoutCoordinates? = null
    private var panePositionInRoot: Offset = Offset.Zero
    private var paneBoundsInRoot: Rect = Rect.Zero
    private var stripLayer: GraphicsLayer? = null
    private var mipLayer: GraphicsLayer? = null
    private var maskLayer: GraphicsLayer? = null
    private var attachedGraphicsContext: GraphicsContext? = null

    private var ringVeil: Any? = null
    private var ringPreH: Any? = null
    private var ringPreV: Any? = null
    private var ringH: Any? = null
    private var ringV: Any? = null
    private var cachedEffectKey: Any? = null
    private var cachedRenderEffect: ComposeRenderEffect? = null
    private var lastSourceDrawVersion: Long = -1L
    private var lastRecordedKey: Any? = null
    private var lastStripTransform: BackdropSliceTransform? = null
    private var lastStripSnappedOffset: Offset = Offset.Zero

    private val onSourceDrawn: () -> Unit = {
        lastRecordedKey = null
        if (isAttached) {
            invalidateDraw()
        }
    }

    private val onSourceMoved: () -> Unit = {
        invalidateIfRelativeTransformChanged()
    }

    override fun onAttach() {
        backdrop?.addListener(onSourceDrawn, onSourceMoved)
    }

    override fun onDetach() {
        backdrop?.removeListener(onSourceDrawn)
        latestCoordinates = null
        lastSourceDrawVersion = -1L
        lastRecordedKey = null
        lastStripTransform = null
        releaseLayers()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (ringVeil as? RuntimeShaderRing)?.clear()
            (ringPreH as? RuntimeShaderRing)?.clear()
            (ringPreV as? RuntimeShaderRing)?.clear()
            (ringH as? RuntimeShaderRing)?.clear()
            (ringV as? RuntimeShaderRing)?.clear()
        }
        ringVeil = null
        ringPreH = null
        ringPreV = null
        ringH = null
        ringV = null
        cachedEffectKey = null
        cachedRenderEffect = null
    }

    override fun onReset() {
        releaseLayers()
    }

    fun updateParams(
        backdrop: LiquidGlassBackdropState?,
        veilColor: Color,
        maxBlurDp: Float,
        veilMaxAlpha: Float,
        progress: Float,
        curveExponent: Float,
        direction: LiquidGlassBlurDirection,
        enabledOverride: Boolean?,
        progressProvider: (() -> Float)?
    ) {
        if (this.backdrop !== backdrop) {
            this.backdrop?.removeListener(onSourceDrawn)
            this.backdrop = backdrop
            lastSourceDrawVersion = -1L
            lastRecordedKey = null
            lastStripTransform = null
            if (isAttached) {
                backdrop?.addListener(onSourceDrawn, onSourceMoved)
            }
        }
        val changed = this.veilColor != veilColor ||
            this.maxBlurDp != maxBlurDp ||
            this.veilMaxAlpha != veilMaxAlpha ||
            this.progress != progress ||
            this.curveExponent != curveExponent ||
            this.direction != direction ||
            this.enabledOverride != enabledOverride ||
            (this.progressProvider == null) != (progressProvider == null)
        this.veilColor = veilColor
        this.maxBlurDp = maxBlurDp
        this.veilMaxAlpha = veilMaxAlpha
        this.progress = progress
        this.curveExponent = curveExponent
        this.direction = direction
        this.enabledOverride = enabledOverride
        this.progressProvider = progressProvider
        if (changed) {
            lastRecordedKey = null
            if (isAttached) {
                invalidateDraw()
            }
        }
    }

    private fun computeStripTransform(paneSize: Size, source: LiquidGlassBackdropState): BackdropSliceTransform {
        val livePane = latestCoordinates?.takeIf { it.isAttached }
        val curPanePos = livePane?.positionInRoot() ?: panePositionInRoot
        val curPaneBounds = livePane?.unclippedBoundsInRoot(curPanePos) ?: paneBoundsInRoot
        panePositionInRoot = curPanePos
        paneBoundsInRoot = curPaneBounds

        val liveSrc = source.sourceCoordinates?.takeIf { it.isAttached }
        val curSrcPos = liveSrc?.positionInRoot() ?: source.sourcePositionInRoot
        val curSrcBounds = liveSrc?.unclippedBoundsInRoot(curSrcPos) ?: source.sourceBoundsInRoot

        val paneScaleX = if (paneSize.width > 0.5f && curPaneBounds.width > 0.5f) curPaneBounds.width / paneSize.width else 1f
        val paneScaleY = if (paneSize.height > 0.5f && curPaneBounds.height > 0.5f) curPaneBounds.height / paneSize.height else 1f
        val srcScaleX = if (source.sourceSize.width > 0 && curSrcBounds.width > 0.5f) {
            source.sourceSize.width.toFloat() / curSrcBounds.width
        } else 1f
        val srcScaleY = if (source.sourceSize.height > 0 && curSrcBounds.height > 0.5f) {
            source.sourceSize.height.toFloat() / curSrcBounds.height
        } else 1f

        val paneRootLeft = if (curPaneBounds.width > 0.5f) curPaneBounds.left else curPanePos.x
        val paneRootTop = if (curPaneBounds.height > 0.5f) curPaneBounds.top else curPanePos.y
        val srcRootLeft = if (curSrcBounds.width > 0.5f) curSrcBounds.left else curSrcPos.x
        val srcRootTop = if (curSrcBounds.height > 0.5f) curSrcBounds.top else curSrcPos.y

        return BackdropSliceTransform(
            offsetX = -(paneRootLeft - srcRootLeft) / paneScaleX.coerceAtLeast(0.01f),
            offsetY = -(paneRootTop - srcRootTop) / paneScaleY.coerceAtLeast(0.01f),
            invScaleX = 1f / (paneScaleX * srcScaleX).coerceAtLeast(0.01f),
            invScaleY = 1f / (paneScaleY * srcScaleY).coerceAtLeast(0.01f)
        )
    }

    private fun invalidateIfRelativeTransformChanged() {
        if (!isAttached) return
        val source = backdrop ?: return
        val prev = lastStripTransform
        if (stripLayer == null || prev == null) {
            if (source.hasRecordedContent) invalidateDraw()
            return
        }
        val coords = latestCoordinates?.takeIf { it.isAttached } ?: return
        val paneSize = Size(coords.size.width.toFloat(), coords.size.height.toFloat())
        if (paneSize.width < 0.5f || paneSize.height < 0.5f) return
        val next = computeStripTransform(paneSize, source)
        if (!prev.approximatelyEquals(next)) {
            lastRecordedKey = null
            invalidateDraw()
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        latestCoordinates = coordinates
        if (lastStripTransform != null && backdrop != null) {
            invalidateIfRelativeTransformChanged()
            return
        }
        val newPos = coordinates.positionInRoot()
        val newBounds = coordinates.unclippedBoundsInRoot(newPos)
        if (newPos != panePositionInRoot || newBounds != paneBoundsInRoot) {
            panePositionInRoot = newPos
            paneBoundsInRoot = newBounds
            invalidateDraw()
        }
    }

    private fun ensureGraphicsContext(): GraphicsContext =
        currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }

    private fun ensureStripLayer(): GraphicsLayer {
        stripLayer?.let { return it }
        // Bake stripLayer + its RenderEffect into a single flat offscreen texture so
        // downstream top-bar glass buttons sampling a parent liquidGlassSource reuse
        // the already-blurred strip once without re-evaluating the shader per button
        // or shifting fragCoord inside clipped button slices.
        return ensureGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also { stripLayer = it }
    }

    private fun ensureMaskLayer(): GraphicsLayer {
        maskLayer?.let { return it }
        return ensureGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also { maskLayer = it }
    }

    private fun ensureMipLayer(): GraphicsLayer {
        mipLayer?.let { return it }
        return ensureGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also { mipLayer = it }
    }

    private fun releaseLayers() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        lastSourceDrawVersion = -1L
        lastRecordedKey = null
        lastStripTransform = null
        stripLayer?.let { layer ->
            stripLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        mipLayer?.let { layer ->
            mipLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        maskLayer?.let { layer ->
            maskLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    // Match the guard pixel and rounding of recordStripPyramid at each level.
    private fun stripExtent(px: Int, divisor: Int): Int = when (divisor) {
        4 -> ((px + 2) / 2 + 1) / 2
        2 -> (px + 2) / 2
        else -> px
    }

    private fun DrawScope.recordStripPyramid(
        target: GraphicsLayer,
        source: LiquidGlassBackdropState,
        fullW: Int,
        fullH: Int,
        divisor: Int,
        transform: BackdropSliceTransform
    ): Offset {
        if (divisor <= 1) {
            recordStrip(target, source, fullW, fullH, transform = transform)
            return Offset.Zero
        }
        val snappedX = ceil(transform.offsetX)
        val snappedY = ceil(transform.offsetY)
        val snappedTransform = BackdropSliceTransform(
            offsetX = snappedX,
            offsetY = snappedY,
            invScaleX = transform.invScaleX,
            invScaleY = transform.invScaleY
        )
        val w1 = ((fullW + 2) / 2).coerceAtLeast(1)
        val h1 = ((fullH + 2) / 2).coerceAtLeast(1)
        if (divisor <= 2) {
            recordStrip(target, source, w1, h1, captureScaleX = 0.5f, captureScaleY = 0.5f, transform = snappedTransform)
            return Offset(transform.offsetX - snappedX, transform.offsetY - snappedY)
        }
        val mid = ensureMipLayer()
        mid.clip = true
        mid.renderEffect = null
        mid.alpha = 1f
        recordStrip(mid, source, w1, h1, captureScaleX = 0.5f, captureScaleY = 0.5f, transform = snappedTransform)
        val w2 = ((w1 + 1) / 2).coerceAtLeast(1)
        val h2 = ((h1 + 1) / 2).coerceAtLeast(1)
        recordLayerSafely(target, IntSize(w2, h2)) {
            drawIntoCanvas { canvas ->
                canvas.save()
                canvas.scale(0.5f, 0.5f)
                drawLayer(mid)
                canvas.restore()
            }
        }
        return Offset(transform.offsetX - snappedX, transform.offsetY - snappedY)
    }

    private fun DrawScope.recordStrip(
        layer: GraphicsLayer,
        source: LiquidGlassBackdropState,
        targetW: Int,
        targetH: Int,
        captureScaleX: Float = 1f,
        captureScaleY: Float = 1f,
        transform: BackdropSliceTransform = computeStripTransform(size, source)
    ) {
        recordLayerSafely(layer, IntSize(targetW, targetH)) {
            if (veilColor != Color.Unspecified && veilColor.alpha > 0f) {
                drawRect(color = veilColor)
            }
            drawIntoCanvas { canvas ->
                canvas.save()
                if (captureScaleX != 1f || captureScaleY != 1f) {
                    canvas.scale(captureScaleX, captureScaleY)
                }
                canvas.translate(transform.offsetX, transform.offsetY)
                if (kotlin.math.abs(transform.invScaleX - 1f) > 1e-5f || kotlin.math.abs(transform.invScaleY - 1f) > 1e-5f) {
                    canvas.scale(transform.invScaleX, transform.invScaleY)
                }
                drawLayer(source.graphicsLayer)
                canvas.restore()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val p = (progressProvider?.invoke() ?: progress).coerceIn(0f, 1f)
        if (size.width < 1f || size.height < 1f || p <= 0.004f) {
            drawContent()
            return
        }

        val config = currentValueOf(LocalLiquidGlassConfig)
        val enabled = enabledOverride ?: config.enabled
        val source = backdrop
        val canSampleBackdrop = enabled &&
            source != null &&
            source.hasRecordedContent &&
            !source.isRecording &&
            source.sourceSize.width > 0 &&
            source.sourceSize.height > 0

        if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (config.quality == LiquidGlassQuality.ULTRA) {
                drawApi33ProgressiveContentBlur(source, p)
            } else {
                drawApi33ProgressiveVeilBlur(source, p)
            }
        } else if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            drawApi31ProgressiveBlurFallback(source, p)
        } else {
            drawVeilOnlyFallback(p)
        }

        drawContent()
    }

    /**
     * [LiquidGlassQuality.ULTRA]: True variable-radius progressive content blur
     * (`sigma(y)` smoothly decaying to 0 along Y) running at 1/2 or 1/4 scale
     * with exact 2x box-filter stages covering all source pixels
     * with compact Nyquist prefilter + separable Gaussian passes.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ContentDrawScope.drawApi33ProgressiveContentBlur(
        source: LiquidGlassBackdropState,
        effectiveProgress: Float
    ) {
        val w = ceil(size.width).toInt().coerceAtLeast(1)
        val h = ceil(size.height).toInt().coerceAtLeast(1)
        // Match the mip threshold used by the other glass filters. Use the
        // maximum sigma so the strip does not resize during a scroll.
        val divisor = computeBlurDownscaleDivisor(maxBlurDp * density, maxDivisor = 4)
            .coerceAtLeast(2)
        val sw = stripExtent(w, divisor)
        val sh = stripExtent(h, divisor)

        val layer = ensureStripLayer()
        layer.clip = true
        val stripTransform = computeStripTransform(size, source)
        val snappedX = ceil(stripTransform.offsetX)
        val snappedY = ceil(stripTransform.offsetY)
        val remX = stripTransform.offsetX - snappedX
        val remY = stripTransform.offsetY - snappedY

        val quantizedProgress = kotlin.math.round(effectiveProgress * 24f).toInt().coerceIn(0, 24)
        val key = ProgressiveBlurCacheKey(
            w = sw,
            h = sh,
            maxBlurDp = maxBlurDp,
            density = density,
            quantizedProgress = quantizedProgress,
            veilColor = veilColor,
            veilMaxAlpha = veilMaxAlpha,
            curveExponent = curveExponent,
            direction = direction,
            quality = LiquidGlassQuality.ULTRA
        )

        val effect = if (key == cachedEffectKey && cachedRenderEffect != null) {
            cachedRenderEffect!!
        } else {
            val qp = quantizedProgress / 24f
            val maxSigmaPx = (maxBlurDp * density * qp / divisor).coerceAtLeast(0f)
            val effectiveVeilAlpha = if (veilColor != Color.Unspecified) {
                (veilMaxAlpha * qp).coerceIn(0f, 1f)
            } else {
                0f
            }
            val dirFlag = if (direction == LiquidGlassBlurDirection.TOP_TO_BOTTOM) 0f else 1f
            val vc = if (veilColor != Color.Unspecified) veilColor else Color.Transparent

            val shH = ((ringH as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_PROGRESSIVE_BLUR_H_SHADER).also { ringH = it }).next()
            val shV = ((ringV as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_PROGRESSIVE_BLUR_V_SHADER).also { ringV = it }).next()

            shH.setFloatUniform("uSizePx", sw.toFloat(), sh.toFloat())
            shH.setFloatUniform("uParams", maxSigmaPx, dirFlag, curveExponent)

            shV.setFloatUniform("uSizePx", sw.toFloat(), sh.toFloat())
            shV.setFloatUniform("uParams", maxSigmaPx, dirFlag, curveExponent)
            shV.setFloatUniform("uVeil", vc.red, vc.green, vc.blue, effectiveVeilAlpha)

            val effectH = RenderEffect.createRuntimeShaderEffect(shH, "uContent")
            // Skip prefilter when 4x4 box mipmap already band-limits text or sigma is small.
            val passH = if (divisor >= 4 || maxSigmaPx <= 12f || maxSigmaPx * 2.20f / 8f * 0.90f <= 0.48f) {
                effectH
            } else {
                val shPreH = ((ringPreH as? RuntimeShaderRing)
                    ?: RuntimeShaderRing(LIQUID_GLASS_PROGRESSIVE_PREFILTER_H_SHADER).also { ringPreH = it }).next()
                val shPreV = ((ringPreV as? RuntimeShaderRing)
                    ?: RuntimeShaderRing(LIQUID_GLASS_PROGRESSIVE_PREFILTER_V_SHADER).also { ringPreV = it }).next()
                shPreH.setFloatUniform("uSizePx", sw.toFloat(), sh.toFloat())
                shPreH.setFloatUniform("uParams", maxSigmaPx, dirFlag, curveExponent)
                shPreV.setFloatUniform("uSizePx", sw.toFloat(), sh.toFloat())
                shPreV.setFloatUniform("uParams", maxSigmaPx, dirFlag, curveExponent)
                val prefiltered = RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(shPreV, "uPreH"),
                    RenderEffect.createRuntimeShaderEffect(shPreH, "uContent")
                )
                RenderEffect.createChainEffect(effectH, prefiltered)
            }
            val effectV = RenderEffect.createRuntimeShaderEffect(shV, "uPassH")
            RenderEffect.createChainEffect(effectV, passH).asComposeRenderEffect().also {
                cachedEffectKey = key
                cachedRenderEffect = it
            }
        }

        val canReuseStrip = lastRecordedKey == key &&
            lastSourceDrawVersion == source.sourceDrawVersion &&
            layer.renderEffect === effect &&
            layer.size.width == sw &&
            layer.size.height == sh &&
            lastStripSnappedOffset.x == snappedX &&
            lastStripSnappedOffset.y == snappedY &&
            lastStripTransform?.approximatelyEquals(stripTransform) == true
        if (!canReuseStrip) {
            recordStripPyramid(layer, source, w, h, divisor, stripTransform)
            layer.renderEffect = effect
            lastRecordedKey = key
            lastSourceDrawVersion = source.sourceDrawVersion
            lastStripTransform = stripTransform
            lastStripSnappedOffset = Offset(snappedX, snappedY)
        }
        clipRect(0f, 0f, size.width, size.height) {
            drawIntoCanvas { canvas ->
                canvas.save()
                if (remX != 0f || remY != 0f) {
                    canvas.translate(remX, remY)
                }
                canvas.scale(divisor.toFloat(), divisor.toFloat())
                drawLayer(layer)
                canvas.restore()
            }
        }
    }

    /**
     * [LiquidGlassQuality.STANDARD]: Anti-aliased 2x/4x pyramid hardware blur
     * feathered by a 1-tap vertical veil mask shader for maximum efficiency.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ContentDrawScope.drawApi33ProgressiveVeilBlur(
        source: LiquidGlassBackdropState,
        effectiveProgress: Float
    ) {
        val w = ceil(size.width).toInt().coerceAtLeast(1)
        val h = ceil(size.height).toInt().coerceAtLeast(1)
        val divisor = computeBlurDownscaleDivisor(maxBlurDp * density, maxDivisor = 4)
        val sw = stripExtent(w, divisor)
        val sh = stripExtent(h, divisor)

        val layer = ensureStripLayer()
        layer.clip = true
        val stripTransform = computeStripTransform(size, source)
        val snappedX = if (divisor > 1) ceil(stripTransform.offsetX) else 0f
        val snappedY = if (divisor > 1) ceil(stripTransform.offsetY) else 0f
        val remX = if (divisor > 1) stripTransform.offsetX - snappedX else 0f
        val remY = if (divisor > 1) stripTransform.offsetY - snappedY else 0f

        val quantizedProgress = kotlin.math.round(effectiveProgress * 24f).toInt().coerceIn(0, 24)
        val key = ProgressiveBlurCacheKey(
            w = sw,
            h = sh,
            maxBlurDp = maxBlurDp,
            density = density,
            quantizedProgress = quantizedProgress,
            veilColor = veilColor,
            veilMaxAlpha = veilMaxAlpha,
            curveExponent = curveExponent,
            direction = direction,
            quality = LiquidGlassQuality.STANDARD
        )

        val effect = if (key == cachedEffectKey && cachedRenderEffect != null) {
            cachedRenderEffect!!
        } else {
            val qp = quantizedProgress / 24f
            val dirFlag = if (direction == LiquidGlassBlurDirection.TOP_TO_BOTTOM) 0f else 1f
            val effectiveVeilAlpha = if (veilColor != Color.Unspecified) {
                veilMaxAlpha.coerceIn(0f, 1f)
            } else {
                0f
            }
            val blurSigma = (maxBlurDp * density * (0.3f + 0.7f * qp) / divisor.toFloat()).coerceAtLeast(0.5f)
            val blurEffect = RenderEffect.createBlurEffect(blurSigma, blurSigma, Shader.TileMode.CLAMP)

            val shVeil = ((ringVeil as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_PROGRESSIVE_VEIL_SHADER).also { ringVeil = it }).next()
            val vc = if (veilColor != Color.Unspecified) veilColor else Color.Transparent
            shVeil.setFloatUniform("uSizePx", sw.toFloat(), sh.toFloat())
            shVeil.setFloatUniform("uParams", qp, dirFlag, curveExponent)
            shVeil.setFloatUniform("uVeil", vc.red, vc.green, vc.blue, effectiveVeilAlpha)

            val veilEffect = RenderEffect.createRuntimeShaderEffect(shVeil, "uBlurred")
            RenderEffect.createChainEffect(veilEffect, blurEffect).asComposeRenderEffect().also {
                cachedEffectKey = key
                cachedRenderEffect = it
            }
        }

        val canReuseStrip = lastRecordedKey == key &&
            lastSourceDrawVersion == source.sourceDrawVersion &&
            layer.renderEffect === effect &&
            layer.size.width == sw &&
            layer.size.height == sh &&
            lastStripSnappedOffset.x == snappedX &&
            lastStripSnappedOffset.y == snappedY &&
            lastStripTransform?.approximatelyEquals(stripTransform) == true
        if (!canReuseStrip) {
            recordStripPyramid(layer, source, w, h, divisor = divisor, transform = stripTransform)
            layer.renderEffect = effect
            lastRecordedKey = key
            lastSourceDrawVersion = source.sourceDrawVersion
            lastStripTransform = stripTransform
            lastStripSnappedOffset = Offset(snappedX, snappedY)
        }
        clipRect(0f, 0f, size.width, size.height) {
            drawIntoCanvas { canvas ->
                canvas.save()
                if (remX != 0f || remY != 0f) {
                    canvas.translate(remX, remY)
                }
                if (divisor > 1) {
                    val scale = divisor.toFloat()
                    canvas.scale(scale, scale)
                }
                drawLayer(layer)
                canvas.restore()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun ContentDrawScope.drawApi31ProgressiveBlurFallback(
        source: LiquidGlassBackdropState,
        effectiveProgress: Float
    ) {
        val w = ceil(size.width).toInt().coerceAtLeast(1)
        val h = ceil(size.height).toInt().coerceAtLeast(1)
        val divisor = computeBlurDownscaleDivisor(maxBlurDp * density, maxDivisor = 4)
        val sw = when {
            divisor >= 4 -> ((((w + 2) / 2).coerceAtLeast(1) + 1) / 2).coerceAtLeast(1)
            divisor >= 2 -> ((w + 2) / 2).coerceAtLeast(1)
            else -> w
        }
        val sh = when {
            divisor >= 4 -> ((((h + 2) / 2).coerceAtLeast(1) + 1) / 2).coerceAtLeast(1)
            divisor >= 2 -> ((h + 2) / 2).coerceAtLeast(1)
            else -> h
        }
        val blurPx = (maxBlurDp * density * effectiveProgress / divisor.toFloat()).coerceAtLeast(0.5f)
        val stripTransform = computeStripTransform(size, source)

        val blurred = ensureStripLayer()
        blurred.clip = true
        val rem = recordStripPyramid(blurred, source, w, h, divisor = divisor, transform = stripTransform)
        blurred.renderEffect = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()

        val composite = ensureMaskLayer()
        composite.clip = true
        val topDown = direction == LiquidGlassBlurDirection.TOP_TO_BOTTOM
        val maskBrush = Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = if (topDown) 1f else 0f),
            0.45f to Color.White.copy(alpha = if (topDown) 0.78f else 0.22f),
            0.78f to Color.White.copy(alpha = if (topDown) 0.25f else 0.75f),
            1.0f to Color.White.copy(alpha = if (topDown) 0f else 1f)
        )
        recordLayerSafely(composite, IntSize(sw, sh)) {
            drawLayer(blurred)
            drawRect(brush = maskBrush, blendMode = BlendMode.DstIn)
        }
        clipRect(0f, 0f, size.width, size.height) {
            drawIntoCanvas { canvas ->
                canvas.save()
                if (rem.x != 0f || rem.y != 0f) {
                    canvas.translate(rem.x, rem.y)
                }
                if (divisor > 1) {
                    val scale = divisor.toFloat()
                    canvas.scale(scale, scale)
                }
                drawLayer(composite)
                canvas.restore()
            }
        }
        drawVeilOnlyFallback(effectiveProgress, maxScale = 0.55f)
    }

    private fun DrawScope.drawVeilOnlyFallback(effectiveProgress: Float, maxScale: Float = 0.9f) {
        if (veilColor == Color.Unspecified) return
        val peak = (maxScale * effectiveProgress).coerceIn(0f, 1f)
        if (peak <= 0.004f) return
        val topDown = direction == LiquidGlassBlurDirection.TOP_TO_BOTTOM
        val stops = if (topDown) {
            arrayOf(
                0.0f to veilColor.copy(alpha = peak),
                0.38f to veilColor.copy(alpha = peak * 0.86f),
                0.68f to veilColor.copy(alpha = peak * 0.42f),
                0.88f to veilColor.copy(alpha = peak * 0.12f),
                1.0f to Color.Transparent
            )
        } else {
            arrayOf(
                0.0f to Color.Transparent,
                0.12f to veilColor.copy(alpha = peak * 0.12f),
                0.32f to veilColor.copy(alpha = peak * 0.42f),
                0.62f to veilColor.copy(alpha = peak * 0.86f),
                1.0f to veilColor.copy(alpha = peak)
            )
        }
        drawRect(brush = Brush.verticalGradient(*stops))
    }
}

private data class ProgressiveBlurCacheKey(
    val w: Int,
    val h: Int,
    val maxBlurDp: Float,
    val density: Float,
    val quantizedProgress: Int,
    val veilColor: Color,
    val veilMaxAlpha: Float,
    val curveExponent: Float,
    val direction: LiquidGlassBlurDirection,
    val quality: LiquidGlassQuality
)

/**
 * Draws [shadows] strictly outside [shape] so translucent glass panes are never darkened internally.
 */
fun Modifier.liquidGlassOutsideShadows(
    shape: Shape,
    shadows: List<LiquidGlassShadow>,
    allowScaleReuse: Boolean = false
): Modifier = this then LiquidGlassOutsideShadowsElement(shape, shadows, allowScaleReuse)

private data class LiquidGlassOutsideShadowsElement(
    val shape: Shape,
    val shadows: List<LiquidGlassShadow>,
    val allowScaleReuse: Boolean
) : ModifierNodeElement<LiquidGlassOutsideShadowsNode>() {
    override fun create(): LiquidGlassOutsideShadowsNode =
        LiquidGlassOutsideShadowsNode(shape, shadows, allowScaleReuse)
    override fun update(node: LiquidGlassOutsideShadowsNode) {
        val changed = node.shape != shape || node.shadows != shadows || node.allowScaleReuse != allowScaleReuse
        node.shape = shape
        node.shadows = shadows
        node.allowScaleReuse = allowScaleReuse
        if (changed && node.isAttached) {
            node.invalidateDraw()
        }
    }
}

private class LiquidGlassOutsideShadowsNode(
    var shape: Shape,
    var shadows: List<LiquidGlassShadow>,
    var allowScaleReuse: Boolean
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var cachedKey: Any? = null
    private var cachedPath: Path? = null
    private val shadowCache = OutsideShadowCache()
    private var attachedGraphicsContext: GraphicsContext? = null

    override fun onDetach() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        shadowCache.release(ctx)
        attachedGraphicsContext = null
    }

    override fun onReset() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        shadowCache.release(ctx)
    }

    override fun ContentDrawScope.draw() {
        if (shadows.isNotEmpty() && size.width >= 1f && size.height >= 1f) {
            val ctx = currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }
            val key = Triple(shape, size, layoutDirection)
            val path = if (key == cachedKey && cachedPath != null) {
                cachedPath!!
            } else {
                Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@draw)) }.also {
                    cachedKey = key
                    cachedPath = it
                }
            }
            with(shadowCache) { draw(ctx, path, shadows, allowScaleReuse = allowScaleReuse) }
        }
        drawContent()
    }
}

/**
 * Small ring buffer of compiled [RuntimeShader] instances so 120Hz animated
 * panes never mutate an in-flight shader object that HWUI RenderThread may
 * still be rasterizing on a previous triple-buffered frame, while avoiding
 * SkSL recompilation after warm-up.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object RuntimeShaderPool {
    private const val MAX_PER_SOURCE = 12
    private val lock = Any()
    private val pools = HashMap<String, ArrayDeque<RuntimeShader>>(4)

    fun acquire(source: String): RuntimeShader {
        synchronized(lock) {
            pools[source]?.removeLastOrNull()?.let { return it }
        }
        return RuntimeShader(source)
    }

    fun release(source: String, shader: RuntimeShader) {
        synchronized(lock) {
            val deque = pools.getOrPut(source) { ArrayDeque(MAX_PER_SOURCE) }
            if (deque.size < MAX_PER_SOURCE) {
                deque.addLast(shader)
            }
        }
    }

    fun prewarm(source: String, targetCount: Int = 1) {
        val missing = synchronized(lock) {
            (targetCount - (pools[source]?.size ?: 0)).coerceAtLeast(0)
        }
        repeat(missing) {
            release(source, RuntimeShader(source))
        }
    }
}

/**
 * Compiles high-frequency AGSL glass and progressive-blur shaders ahead of the
 * user's first navigation or scroll so opening a list or swiping does not stall
 * on cold SkSL compilation.
 */
fun prewarmLiquidGlassShaders() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    runCatching {
        RuntimeShaderPool.prewarm(LIQUID_GLASS_CORE_SHADER, targetCount = 4)
        RuntimeShaderPool.prewarm(LIQUID_GLASS_PROGRESSIVE_BLUR_H_SHADER, targetCount = 2)
        RuntimeShaderPool.prewarm(LIQUID_GLASS_PROGRESSIVE_BLUR_V_SHADER, targetCount = 2)
        RuntimeShaderPool.prewarm(LIQUID_GLASS_PROGRESSIVE_VEIL_SHADER, targetCount = 1)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class RuntimeShaderRing(
    private val source: String,
    capacity: Int = 4
) {
    private val slots = arrayOfNulls<RuntimeShader>(capacity)
    private var cursor = 0

    fun next(): RuntimeShader {
        val idx = cursor
        cursor = (cursor + 1) % slots.size
        return slots[idx] ?: RuntimeShaderPool.acquire(source).also { slots[idx] = it }
    }

    fun clear() {
        for (i in slots.indices) {
            val shader = slots[i]
            if (shader != null) {
                RuntimeShaderPool.release(source, shader)
                slots[i] = null
            }
        }
        cursor = 0
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun buildLiquidGlassCoreRenderEffect(
    shaderRing: RuntimeShaderRing,
    backdropWidthPx: Float,
    backdropHeightPx: Float,
    bleedPx: Float,
    widthDp: Float,
    heightDp: Float,
    density: Float,
    corners: CornerRadiiDp,
    curves: FloatArray,
    rimUniforms: RimUniforms,
    style: LiquidGlassStyle,
    rim: LiquidGlassRim?,
    glow: LiquidGlassGlow,
    quality: LiquidGlassQuality,
    backdropAlreadyBlurred: Boolean = false
): RenderEffect {
    val shader = shaderRing.next()

    val inner = liquidGlassInner(
        widthDp = widthDp,
        heightDp = heightDp,
        maxCornerRadiusDp = corners.maxRadius,
        style = style,
        hasRimShine = rim != null && rim.shine > 0f
    )

    val blurPx = style.blur * density
    val hazePx = style.hazeBlur * density
    val useDualHaze = quality == LiquidGlassQuality.ULTRA && style.haze > 0f && hazePx > 0.5f

    val preBlurPx = when {
        useDualHaze -> blurPx
        blurPx > 0.5f -> blurPx
        else -> 0f
    }
    val shaderFrostDp = style.blur

    shader.setFloatUniform("uBackdropSizePx", backdropWidthPx, backdropHeightPx)
    shader.setFloatUniform("uBleedPx", bleedPx)
    shader.setFloatUniform("uDensity", density)
    shader.setFloatUniform("uPreBlurPx", preBlurPx)
    shader.setFloatUniform("uShape", widthDp, heightDp, style.bevel, shaderFrostDp)
    shader.setFloatUniform("uCorners", corners.topLeft, corners.topRight, corners.bottomRight, corners.bottomLeft)
    shader.setFloatUniform("uCurves", curves)
    shader.setFloatUniform("uOptics", style.refraction, style.saturation, style.brightness)
    shader.setFloatUniform("uTint", style.tint.red, style.tint.green, style.tint.blue, style.tint.alpha)
    shader.setFloatUniform("uLight", style.rim, style.rimWidth, style.endShade)
    shader.setFloatUniform(
        "uGlow",
        glow.center.x / density,
        glow.center.y / density,
        glow.strength,
        style.contrast
    )
    shader.setFloatUniform("uGlowSpread", max(glow.reach / density, 1f), glow.wash)
    shader.setFloatUniform("uEdge", style.hairline, style.dispersion, style.rimBlur)
    shader.setFloatUniform("uGround", style.ground.red, style.ground.green, style.ground.blue)
    shader.setFloatUniform("uRim", style.rimTail, style.rimFocus, style.rimAdded, style.effectiveHairlineSide)
    shader.setFloatUniform("uInner", inner.left, inner.top, inner.right, inner.bottom)
    shader.setFloatUniform("uShineTurns", rimUniforms.turns)
    shader.setFloatUniform("uShineLit", rimUniforms.lit)
    shader.setFloatUniform("uShineEnds", rimUniforms.ends)
    shader.setFloatUniform("uShineShares", rimUniforms.shares)

    val shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "uBackdrop")
    if (backdropAlreadyBlurred) {
        return shaderEffect
    }

    val backdropEffect: RenderEffect? = when {
        useDualHaze -> {
            val base = if (blurPx > 0.5f) {
                RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            } else {
                RenderEffect.createOffsetEffect(0f, 0f)
            }
            val hazed = RenderEffect.createBlurEffect(hazePx, hazePx, Shader.TileMode.CLAMP)
            val alphaMatrix = android.graphics.ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, style.haze.coerceIn(0f, 1f), 0f
                )
            )
            val weightedHaze = RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(alphaMatrix),
                hazed
            )
            RenderEffect.createBlendModeEffect(base, weightedHaze, android.graphics.BlendMode.SRC_OVER)
        }
        blurPx > 0.5f -> RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
        else -> null
    }

    return if (backdropEffect != null) {
        RenderEffect.createChainEffect(shaderEffect, backdropEffect)
    } else {
        shaderEffect
    }
}

internal fun quantizeLayerExtent(px: Int, step: Int = 32): Int {
    if (px <= step) return step
    return ((px + step - 1) / step) * step
}

/**
 * Snapshot state produced in the Draw phase of [LiquidGlassDock] so Layer 0
 * (frosted dock pill), Layer 1 (`_Lens` resting platter), and Layer 2
 * (`_GlassLens` raised convex lens) render synchronously in one deterministic
 * pass with zero 120Hz recomposition, zero `onGloballyPositioned` lag, and
 * zero nested `RenderEffect` sub-rect clip corruption.
 */
internal data class DockGlassFrame(
    val barSwellX: Float,
    val barSwellY: Float,
    val barTranslateX: Float,
    val lensRectInDock: Rect,
    val liftClamped: Float,
    val liftSeen: Float,
    val glow: LiquidGlassGlow
)

/**
 * Unified zero-flicker dock glass renderer replicating FlClash's two-level
 * capture pipeline (`_DockSurface` -> `_Lens` -> Level-1 flat GPU texture ->
 * `_GlassLens`) inside a single draw-phase [Modifier.Node]:
 *
 * - Layer 0 (`dockGlassLayer`) evaluates the pill's Dual-Haze Blur + Core AGSL
 *   `RenderEffect` once at full unclipped bar size.
 * - When lifted (`liftSeen > 0`), `bakedDockLayer` (`CompositingStrategy.Offscreen`,
 *   `renderEffect = null`) bakes Layer 0 + `_Lens` into a flat hardware texture
 *   so `_GlassLens` samples a pre-rasterized GPU surface (never re-executing
 *   Layer 0's `RenderEffect` inside a moving clipped FBO!).
 * - `_GlassLens` uses exact sub-pixel dock-local `lensRectInDock` and a
 *   32px-quantized FBO (`lensSliceLayer`) so HWUI never reallocates textures
 *   during jelly stretch/squash or dragging.
 */
internal fun Modifier.dockGlassRenderer(
    appBackdrop: LiquidGlassBackdropState?,
    restBoundsProvider: () -> Rect,
    frameProvider: Density.(Size) -> DockGlassFrame,
    dockStyle: LiquidGlassStyle,
    baseLensStyle: LiquidGlassStyle,
    restingPlatter: Color,
    fallbackColor: Color,
    isDark: Boolean,
    dockCornerRadius: Dp = Dp.Unspecified,
    lensCornerRadius: Dp = Dp.Unspecified,
    baseInnerHeight: Dp,
    fastCollapse: Boolean = false
): Modifier = this then DockGlassRendererElement(
    appBackdrop = appBackdrop,
    restBoundsProvider = restBoundsProvider,
    frameProvider = frameProvider,
    dockStyle = dockStyle,
    baseLensStyle = baseLensStyle,
    restingPlatter = restingPlatter,
    fallbackColor = fallbackColor,
    isDark = isDark,
    dockCornerRadius = dockCornerRadius,
    lensCornerRadius = lensCornerRadius,
    baseInnerHeight = baseInnerHeight,
    fastCollapse = fastCollapse
)

private data class DockGlassRendererElement(
    val appBackdrop: LiquidGlassBackdropState?,
    val restBoundsProvider: () -> Rect,
    val frameProvider: Density.(Size) -> DockGlassFrame,
    val dockStyle: LiquidGlassStyle,
    val baseLensStyle: LiquidGlassStyle,
    val restingPlatter: Color,
    val fallbackColor: Color,
    val isDark: Boolean,
    val dockCornerRadius: Dp,
    val lensCornerRadius: Dp,
    val baseInnerHeight: Dp,
    val fastCollapse: Boolean
) : ModifierNodeElement<DockGlassRendererNode>() {
    override fun create(): DockGlassRendererNode = DockGlassRendererNode(
        appBackdrop = appBackdrop,
        restBoundsProvider = restBoundsProvider,
        frameProvider = frameProvider,
        dockStyle = dockStyle,
        baseLensStyle = baseLensStyle,
        restingPlatter = restingPlatter,
        fallbackColor = fallbackColor,
        isDark = isDark,
        dockCornerRadius = dockCornerRadius,
        lensCornerRadius = lensCornerRadius,
        baseInnerHeight = baseInnerHeight,
        fastCollapse = fastCollapse
    )

    override fun update(node: DockGlassRendererNode) {
        node.updateParams(
            appBackdrop = appBackdrop,
            restBoundsProvider = restBoundsProvider,
            frameProvider = frameProvider,
            dockStyle = dockStyle,
            baseLensStyle = baseLensStyle,
            restingPlatter = restingPlatter,
            fallbackColor = fallbackColor,
            isDark = isDark,
            dockCornerRadius = dockCornerRadius,
            lensCornerRadius = lensCornerRadius,
            baseInnerHeight = baseInnerHeight,
            fastCollapse = fastCollapse
        )
    }
}

private class DockGlassRendererNode(
    appBackdrop: LiquidGlassBackdropState?,
    private var restBoundsProvider: () -> Rect,
    private var frameProvider: Density.(Size) -> DockGlassFrame,
    private var dockStyle: LiquidGlassStyle,
    private var baseLensStyle: LiquidGlassStyle,
    private var restingPlatter: Color,
    private var fallbackColor: Color,
    private var isDark: Boolean,
    private var dockCornerRadius: Dp,
    private var lensCornerRadius: Dp,
    private var baseInnerHeight: Dp,
    private var fastCollapse: Boolean
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var appBackdrop: LiquidGlassBackdropState? = appBackdrop
    private var dockGlassLayer: GraphicsLayer? = null
    private val dockBaseBlurSlot = DownscaledBlurSlot()
    private val dockHazeBlurSlot = DownscaledBlurSlot()
    private var bakedDockLayer: GraphicsLayer? = null
    private var lensSliceLayer: GraphicsLayer? = null

    private var dockShaderRing: Any? = null
    private var lensShaderRing: Any? = null

    private var cachedDockEffectKey: Any? = null
    private var cachedDockRenderEffect: ComposeRenderEffect? = null
    private var cachedDockCurvesKey: Any? = null
    private var cachedDockCurves: FloatArray? = null

    private var cachedLensCurvesKey: Any? = null
    private var cachedLensCurves: FloatArray? = null
    private var cachedLensEffectKey: Any? = null
    private var cachedLensRenderEffect: ComposeRenderEffect? = null

    private var cachedPillSize: Size = Size.Unspecified
    private var cachedPillCornerPx: Float = -1f
    private var cachedPillPath: Path? = null
    private var cachedDockSliceKey: RecordedBackdropSliceKey? = null
    private var attachedGraphicsContext: GraphicsContext? = null

    private val reusablePlatterPath = Path()
    private val reusableLensPath = Path()
    private val reusableLensOutsideMask = Path().apply { fillType = PathFillType.EvenOdd }
    private var cachedLensShadowBlurPx: Float = -1f
    private var cachedLensShadowPaint: android.graphics.Paint? = null

    private val onAppSourceDrawn: () -> Unit = {
        cachedDockSliceKey = null
        if (isAttached) {
            invalidateDraw()
        }
    }

    override fun onAttach() {
        appBackdrop?.addListener(onAppSourceDrawn)
    }

    override fun onDetach() {
        appBackdrop?.removeListener(onAppSourceDrawn)
        releaseLayers()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (dockShaderRing as? RuntimeShaderRing)?.clear()
            (lensShaderRing as? RuntimeShaderRing)?.clear()
        }
        dockShaderRing = null
        lensShaderRing = null
        cachedDockEffectKey = null
        cachedDockRenderEffect = null
        cachedLensEffectKey = null
        cachedLensRenderEffect = null
    }

    override fun onReset() {
        releaseLayers()
    }

    private fun ensureGraphicsContext(): GraphicsContext =
        currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }

    private fun releaseLayers() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        cachedDockSliceKey = null
        dockGlassLayer?.let { layer ->
            dockGlassLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        dockBaseBlurSlot.release(ctx)
        dockHazeBlurSlot.release(ctx)
        bakedDockLayer?.let { layer ->
            bakedDockLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        lensSliceLayer?.let { layer ->
            lensSliceLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    fun updateParams(
        appBackdrop: LiquidGlassBackdropState?,
        restBoundsProvider: () -> Rect,
        frameProvider: Density.(Size) -> DockGlassFrame,
        dockStyle: LiquidGlassStyle,
        baseLensStyle: LiquidGlassStyle,
        restingPlatter: Color,
        fallbackColor: Color,
        isDark: Boolean,
        dockCornerRadius: Dp,
        lensCornerRadius: Dp,
        baseInnerHeight: Dp,
        fastCollapse: Boolean
    ) {
        if (this.appBackdrop !== appBackdrop) {
            this.appBackdrop?.removeListener(onAppSourceDrawn)
            this.appBackdrop = appBackdrop
            cachedDockSliceKey = null
            if (isAttached) {
                appBackdrop?.addListener(onAppSourceDrawn)
            }
        }
        val changed = this.dockStyle != dockStyle ||
            this.baseLensStyle != baseLensStyle ||
            this.restingPlatter != restingPlatter ||
            this.fallbackColor != fallbackColor ||
            this.isDark != isDark ||
            this.dockCornerRadius != dockCornerRadius ||
            this.lensCornerRadius != lensCornerRadius ||
            this.baseInnerHeight != baseInnerHeight ||
            this.fastCollapse != fastCollapse
        this.restBoundsProvider = restBoundsProvider
        this.frameProvider = frameProvider
        this.dockStyle = dockStyle
        this.baseLensStyle = baseLensStyle
        this.restingPlatter = restingPlatter
        this.fallbackColor = fallbackColor
        this.isDark = isDark
        this.dockCornerRadius = dockCornerRadius
        this.lensCornerRadius = lensCornerRadius
        this.baseInnerHeight = baseInnerHeight
        this.fastCollapse = fastCollapse
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    private fun ensureDockGlassLayer(): GraphicsLayer =
        dockGlassLayer ?: ensureGraphicsContext().createGraphicsLayer().also {
            dockGlassLayer = it
        }

    private fun ensureBakedDockLayer(): GraphicsLayer =
        bakedDockLayer ?: ensureGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }.also {
            bakedDockLayer = it
        }

    private fun ensureLensSliceLayer(): GraphicsLayer =
        lensSliceLayer ?: ensureGraphicsContext().createGraphicsLayer().also {
            lensSliceLayer = it
        }

    private fun getOrBuildPillPath(size: Size, cornerPx: Float): Path {
        if (cachedPillSize == size &&
            cachedPillCornerPx == cornerPx &&
            cachedPillPath != null
        ) {
            return cachedPillPath!!
        }
        val path = Path().apply {
            addSuperellipseRoundRect(
                rect = Rect(0f, 0f, size.width, size.height),
                radiusPx = cornerPx
            )
        }
        cachedPillSize = size
        cachedPillCornerPx = cornerPx
        cachedPillPath = path
        return path
    }

    private fun computeAlignedAppBackdropTransform(
        dockSize: Size,
        source: LiquidGlassBackdropState,
        restBounds: Rect,
        sx: Float,
        sy: Float,
        tx: Float,
        canvasOriginX: Float,
        canvasOriginY: Float
    ): BackdropSliceTransform {
        val restScaleX = if (dockSize.width > 0.5f && restBounds.width > 0.5f) {
            restBounds.width / dockSize.width
        } else 1f
        val restScaleY = if (dockSize.height > 0.5f && restBounds.height > 0.5f) {
            restBounds.height / dockSize.height
        } else 1f
        val totalScaleX = (restScaleX * sx).coerceAtLeast(0.01f)
        val totalScaleY = (restScaleY * sy).coerceAtLeast(0.01f)
        val cx = dockSize.width * 0.5f * restScaleX
        val cy = dockSize.height * 0.5f * restScaleY
        val dockRootLeft = restBounds.left + cx * (1f - sx) + tx * restScaleX
        val dockRootTop = restBounds.top + cy * (1f - sy)

        val srcScaleX = if (source.sourceSize.width > 0 && source.sourceBoundsInRoot.width > 0.5f) {
            source.sourceSize.width.toFloat() / source.sourceBoundsInRoot.width
        } else 1f
        val srcScaleY = if (source.sourceSize.height > 0 && source.sourceBoundsInRoot.height > 0.5f) {
            source.sourceSize.height.toFloat() / source.sourceBoundsInRoot.height
        } else 1f
        val srcRootLeft = if (source.sourceBoundsInRoot.width > 0.5f) {
            source.sourceBoundsInRoot.left
        } else {
            source.sourcePositionInRoot.x
        }
        val srcRootTop = if (source.sourceBoundsInRoot.height > 0.5f) {
            source.sourceBoundsInRoot.top
        } else {
            source.sourcePositionInRoot.y
        }

        val invScaleX = 1f / (totalScaleX * srcScaleX).coerceAtLeast(0.01f)
        val invScaleY = 1f / (totalScaleY * srcScaleY).coerceAtLeast(0.01f)
        val offsetX = canvasOriginX - (dockRootLeft - srcRootLeft) / totalScaleX
        val offsetY = canvasOriginY - (dockRootTop - srcRootTop) / totalScaleY
        return BackdropSliceTransform(offsetX, offsetY, invScaleX, invScaleY)
    }

    private fun DrawScope.drawAlignedAppBackdrop(
        dockSize: Size,
        source: LiquidGlassBackdropState,
        restBounds: Rect,
        sx: Float,
        sy: Float,
        tx: Float,
        canvasOriginX: Float,
        canvasOriginY: Float
    ) {
        val t = computeAlignedAppBackdropTransform(
            dockSize, source, restBounds, sx, sy, tx, canvasOriginX, canvasOriginY
        )
        drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(t.offsetX, t.offsetY)
            if (kotlin.math.abs(t.invScaleX - 1f) > 1e-5f || kotlin.math.abs(t.invScaleY - 1f) > 1e-5f) {
                canvas.scale(t.invScaleX, t.invScaleY)
            }
            drawLayer(source.graphicsLayer)
            canvas.restore()
        }
    }

    private fun DrawScope.drawRestingPlatter(
        lensRect: Rect,
        liftClamped: Float,
        baseInnerHeightPx: Float,
        baseLensCornerPx: Float
    ) {
        val restFactor = 1f - liftClamped
        val platterAlpha = restingPlatter.alpha * restFactor
        if (platterAlpha <= 0.002f || lensRect.width <= 1f || lensRect.height <= 1f) return
        val r = computeDynamicLensCornerRadiusPx(
            lensWidthPx = lensRect.width,
            lensHeightPx = lensRect.height,
            baseInnerHeightPx = baseInnerHeightPx,
            baseInnerRadiusPx = baseLensCornerPx
        )
        reusablePlatterPath.reset()
        reusablePlatterPath.addSuperellipseRoundRect(lensRect, r)
        drawPath(
            path = reusablePlatterPath,
            color = restingPlatter.copy(alpha = platterAlpha)
        )
    }

    private fun DrawScope.drawSimpleFrost(
        shapePath: Path,
        style: LiquidGlassStyle,
        glow: LiquidGlassGlow,
        overCapture: Boolean
    ) {
        val fillColor = if (overCapture) {
            style.tint
        } else {
            style.tint.copy(alpha = min(1f, style.tint.alpha + 0.2f))
        }
        clipPath(shapePath) {
            drawPath(path = shapePath, color = fillColor)
            if (style.rim > 0f) {
                val rimAlpha = style.rim.coerceIn(0f, 1f)
                drawPath(
                    path = shapePath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = rimAlpha),
                            Color.White.copy(alpha = rimAlpha * 0.15f),
                            Color.White.copy(alpha = rimAlpha * 0.5f)
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    ),
                    style = Stroke(width = (style.rimWidth * 2f) * density)
                )
            }
            val hairlineStrength = (style.hairline + style.effectiveHairlineSide) * 0.5f * 0.3f
            if (hairlineStrength > 0f) {
                drawPath(
                    path = shapePath,
                    color = Color.Black.copy(alpha = hairlineStrength.coerceIn(0f, 1f)),
                    style = Stroke(width = (HAIRLINE_WIDTH_DP * 2f) * density)
                )
            }
            if (glow.strength > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = (glow.strength * 0.85f).coerceIn(0f, 1f)),
                            Color.Transparent
                        ),
                        center = glow.center,
                        radius = max(glow.reach, 1f)
                    ),
                    radius = max(glow.reach, 1f),
                    center = glow.center,
                    blendMode = BlendMode.Plus
                )
            }
        }
    }

    override fun ContentDrawScope.draw() {
        if (size.width < 1f || size.height < 1f) {
            drawContent()
            return
        }

        val config = currentValueOf(LocalLiquidGlassConfig)
        val enabled = config.enabled
        val quality = config.quality
        val effectiveDockStyle = dockStyle.forDraw(appBackdrop, quality)

        val frame = frameProvider(this, size)
        val restBounds = restBoundsProvider()
        val halfMinPx = min(size.width, size.height) * 0.5f
        val dockCornerPx = if (dockCornerRadius == Dp.Unspecified) {
            halfMinPx
        } else {
            min(dockCornerRadius.toPx(), halfMinPx)
        }
        val baseInnerHeightPx = baseInnerHeight.toPx()
        val baseLensCornerPx = if (lensCornerRadius == Dp.Unspecified) {
            -1f
        } else {
            lensCornerRadius.toPx()
        }
        val pillPath = getOrBuildPillPath(size, dockCornerPx)

        val source = appBackdrop
        val canSampleBackdrop = enabled &&
            source != null &&
            source.hasRecordedContent &&
            !source.isRecording &&
            source.sourceSize.width > 0 &&
            source.sourceSize.height > 0

        if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (fastCollapse && frame.liftSeen <= 0f) {
                val dockTransform = computeAlignedAppBackdropTransform(
                    size, source, restBounds, frame.barSwellX, frame.barSwellY, frame.barTranslateX, 0f, 0f
                )
                val shared = source.sharedFrost?.prepare(this, source, effectiveDockStyle, dockTransform)
                if (shared != null) {
                    clipPath(pillPath) {
                        shared.draw(this, dockTransform)
                    }
                    drawSimpleFrost(pillPath, effectiveDockStyle, frame.glow, overCapture = true)
                    drawRestingPlatter(
                        lensRect = frame.lensRectInDock,
                        liftClamped = frame.liftClamped,
                        baseInnerHeightPx = baseInnerHeightPx,
                        baseLensCornerPx = baseLensCornerPx
                    )
                    drawContent()
                    return
                }
            }
            drawApi33DockAndLens(
                source = source,
                restBounds = restBounds,
                pillPath = pillPath,
                effectiveDockStyle = effectiveDockStyle,
                quality = quality,
                frame = frame,
                baseInnerHeightPx = baseInnerHeightPx,
                baseLensCornerPx = baseLensCornerPx
            )
        } else if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            drawApi31DockAndLens(
                source = source,
                restBounds = restBounds,
                pillPath = pillPath,
                effectiveDockStyle = effectiveDockStyle,
                frame = frame,
                baseInnerHeightPx = baseInnerHeightPx,
                baseLensCornerPx = baseLensCornerPx
            )
        } else {
            drawSimpleFrost(pillPath, effectiveDockStyle, frame.glow, overCapture = false)
            drawRestingPlatter(
                lensRect = frame.lensRectInDock,
                liftClamped = frame.liftClamped,
                baseInnerHeightPx = baseInnerHeightPx,
                baseLensCornerPx = baseLensCornerPx
            )
        }

        drawContent()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ContentDrawScope.drawApi33DockAndLens(
        source: LiquidGlassBackdropState,
        restBounds: Rect,
        pillPath: Path,
        effectiveDockStyle: LiquidGlassStyle,
        quality: LiquidGlassQuality,
        frame: DockGlassFrame,
        baseInnerHeightPx: Float,
        baseLensCornerPx: Float
    ) {
        // --- Layer 0: Frosted dock pill (evaluated ONCE at full unclipped bar size) ---
        val barBleedDp = computeBackdropBleedDp(effectiveDockStyle, quality)
        val barBleedPx = ceil(barBleedDp * density).coerceAtLeast(0f)
        val rawBarLayerW = ceil(size.width + barBleedPx * 2f).toInt().coerceAtLeast(1)
        val rawBarLayerH = ceil(size.height + barBleedPx * 2f).toInt().coerceAtLeast(1)
        val barLayerW = quantizeLayerExtent(rawBarLayerW, 128)
        val barLayerH = quantizeLayerExtent(rawBarLayerH, 128)

        val dockSize = size
        val dLayer = ensureDockGlassLayer()
        dLayer.clip = true
        val graphicsContext = ensureGraphicsContext()
        val blurPx = effectiveDockStyle.blur * density
        val hazePx = effectiveDockStyle.hazeBlur * density
        val useDualHaze = quality == LiquidGlassQuality.ULTRA && effectiveDockStyle.haze > 0f && hazePx > 0.5f
        val blurDiv = if (blurPx > 0.5f) computeBlurDownscaleDivisor(blurPx) else 1
        val hazeDiv = if (useDualHaze) computeBlurDownscaleDivisor(hazePx) else 1
        val useDownscaledBase = blurPx > 0.5f && blurDiv > 1
        val backdropAlreadyBlurred = useDualHaze || useDownscaledBase
        val crop = postBlurCropPx(effectiveDockStyle, barBleedPx, density, backdropAlreadyBlurred)
        val paneSize = IntSize(
            (barLayerW - 2 * crop).coerceAtLeast(1),
            (barLayerH - 2 * crop).coerceAtLeast(1)
        )
        val paneBleedPx = barBleedPx - crop
        val dockTransform = computeAlignedAppBackdropTransform(
            dockSize, source, restBounds, frame.barSwellX, frame.barSwellY, frame.barTranslateX, barBleedPx, barBleedPx
        )
        val dockSliceKey = RecordedBackdropSliceKey(
            sourceIdentity = System.identityHashCode(source),
            sourceDrawVersion = source.sourceDrawVersion,
            layerWidth = barLayerW,
            layerHeight = barLayerH,
            bleedPx = barBleedPx,
            blurPxKey = (blurPx * 16f).toInt(),
            hazePxKey = if (useDualHaze) (hazePx * 16f).toInt() else 0,
            hazeAlphaKey = if (useDualHaze) (effectiveDockStyle.haze.coerceIn(0f, 1f) * 255f).toInt() else 0,
            blurDiv = blurDiv,
            hazeDiv = if (useDualHaze) hazeDiv else 1,
            quality = quality,
            fillColorArgb = fallbackColor.value.toLong(),
            transform = dockTransform
        )
        val canReuseDockBackdrop = dockSliceKey.matches(cachedDockSliceKey) &&
            dLayer.size == paneSize

        if (!canReuseDockBackdrop) {
            if (backdropAlreadyBlurred) {
                val shared = source.sharedFrost?.prepare(this, source, effectiveDockStyle, dockTransform)
                if (useDownscaledBase && shared == null) {
                    val bLayer = dockBaseBlurSlot.recordPyramid(
                        scope = this,
                        ctx = graphicsContext,
                        source = source,
                        layerWidth = barLayerW,
                        layerHeight = barLayerH,
                        divisor = blurDiv,
                        transform = dockTransform,
                        fillColor = fallbackColor
                    )
                    val s = blurPx / dockBaseBlurSlot.lastDivisor.toFloat()
                    dockBaseBlurSlot.applyBlur(bLayer, s, s)
                }
                if (useDualHaze && shared == null) {
                    val hLayer = dockHazeBlurSlot.recordPyramid(
                        scope = this,
                        ctx = graphicsContext,
                        source = source,
                        layerWidth = barLayerW,
                        layerHeight = barLayerH,
                        divisor = hazeDiv,
                        transform = dockTransform,
                        fillColor = fallbackColor,
                        targetAlpha = effectiveDockStyle.haze.coerceIn(0f, 1f)
                    )
                    val s = hazePx / dockHazeBlurSlot.lastDivisor.toFloat()
                    dockHazeBlurSlot.applyBlur(hLayer, s, s)
                }
                recordLayerSafely(dLayer, paneSize) {
                    if (fallbackColor.alpha > 0f) drawRect(color = fallbackColor)
                    translate(left = -crop.toFloat(), top = -crop.toFloat()) {
                        if (useDownscaledBase) {
                            if (shared != null) shared.draw(this, dockTransform)
                            else dockBaseBlurSlot.drawUpscaledTo(this)
                        } else {
                            drawAlignedAppBackdrop(dockSize, source, restBounds, frame.barSwellX, frame.barSwellY, frame.barTranslateX, barBleedPx, barBleedPx)
                        }
                        if (useDualHaze) {
                            if (shared != null) shared.draw(this, dockTransform)
                            else dockHazeBlurSlot.drawUpscaledTo(this)
                        }
                    }
                }
            } else {
                recordLayerSafely(dLayer, IntSize(barLayerW, barLayerH)) {
                    if (fallbackColor.alpha > 0f) {
                        drawRect(color = fallbackColor)
                    }
                    drawAlignedAppBackdrop(
                        dockSize = dockSize,
                        source = source,
                        restBounds = restBounds,
                        sx = frame.barSwellX,
                        sy = frame.barSwellY,
                        tx = frame.barTranslateX,
                        canvasOriginX = barBleedPx,
                        canvasOriginY = barBleedPx
                    )
                }
            }
            cachedDockSliceKey = dockSliceKey
        }

        val widthDp = size.width / density
        val heightDp = size.height / density
        val halfMinDp = min(widthDp, heightDp) * 0.5f
        val dockRadiusDp = if (dockCornerRadius == Dp.Unspecified) {
            halfMinDp
        } else {
            min(dockCornerRadius.value, halfMinDp)
        }
        val barCorners = CornerRadiiDp(dockRadiusDp, dockRadiusDp, dockRadiusDp, dockRadiusDp)

        val dockEffectKey = EffectCacheKey(
            layerWidth = paneSize.width,
            layerHeight = paneSize.height,
            bleedPx = paneBleedPx,
            paneWidth = size.width,
            paneHeight = size.height,
            density = density,
            corners = barCorners,
            style = effectiveDockStyle,
            rim = null,
            glow = frame.glow,
            quality = quality
        )
        val dockRenderEffect = if (dockEffectKey == cachedDockEffectKey && cachedDockRenderEffect != null) {
            cachedDockRenderEffect!!
        } else {
            val curvesKey = Triple(widthDp, heightDp, barCorners)
            val curves = if (curvesKey == cachedDockCurvesKey && cachedDockCurves != null) {
                cachedDockCurves!!
            } else {
                liquidGlassCornerCurves(widthDp, heightDp, barCorners).also {
                    cachedDockCurvesKey = curvesKey
                    cachedDockCurves = it
                }
            }
            val ring = (dockShaderRing as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_CORE_SHADER).also { dockShaderRing = it }
            buildLiquidGlassCoreRenderEffect(
                shaderRing = ring,
                backdropWidthPx = paneSize.width.toFloat(),
                backdropHeightPx = paneSize.height.toFloat(),
                bleedPx = paneBleedPx,
                widthDp = widthDp,
                heightDp = heightDp,
                density = density,
                corners = barCorners,
                curves = curves,
                rimUniforms = RimUniforms.Empty,
                style = effectiveDockStyle,
                rim = null,
                glow = frame.glow,
                quality = quality,
                backdropAlreadyBlurred = backdropAlreadyBlurred
            ).asComposeRenderEffect().also {
                cachedDockEffectKey = dockEffectKey
                cachedDockRenderEffect = it
            }
        }
        dLayer.renderEffect = dockRenderEffect

        val lensRect = frame.lensRectInDock
        val isLifted = frame.liftSeen > 0f && lensRect.width > 1f && lensRect.height > 1f

        if (!isLifted) {
            // Fast resting path: draw Layer 0 + resting platter directly to screen.
            clipPath(pillPath) {
                translate(left = -paneBleedPx, top = -paneBleedPx) {
                    drawLayer(dLayer)
                }
            }
            drawRestingPlatter(
                lensRect = lensRect,
                liftClamped = frame.liftClamped,
                baseInnerHeightPx = baseInnerHeightPx,
                baseLensCornerPx = baseLensCornerPx
            )
            return
        }

        // --- Level-1 Flat Offscreen Bake (CompositingStrategy.Offscreen, renderEffect = null) ---
        // Rasterizes Layer 0 + resting platter into ONE flat GPU hardware texture at constant
        // full bar size so _GlassLens NEVER re-executes Layer 0's RenderEffect inside a moving
        // clipped sub-rect (completely eliminating HWUI drag flicker & color jumping).
        val barWInt = ceil(size.width).toInt().coerceAtLeast(1)
        val barHInt = ceil(size.height).toInt().coerceAtLeast(1)
        val baked = ensureBakedDockLayer()
        baked.compositingStrategy = CompositingStrategy.Offscreen
        baked.renderEffect = null
        recordLayerSafely(baked, IntSize(barWInt, barHInt)) {
            clipPath(pillPath) {
                translate(left = -paneBleedPx, top = -paneBleedPx) {
                    drawLayer(dLayer)
                }
                drawRestingPlatter(
                    lensRect = lensRect,
                    liftClamped = frame.liftClamped,
                    baseInnerHeightPx = baseInnerHeightPx,
                    baseLensCornerPx = baseLensCornerPx
                )
            }
        }
        drawLayer(baked)

        // --- Layer 2: _GlassLens (exact sub-pixel dock-local rect + 32px-quantized FBO) ---
        val scaledLensStyle = (if (quality == LiquidGlassQuality.STANDARD) {
            baseLensStyle.standardTier()
        } else {
            baseLensStyle
        }).scale(frame.liftSeen)

        val lensRadiusPx = computeDynamicLensCornerRadiusPx(
            lensWidthPx = lensRect.width,
            lensHeightPx = lensRect.height,
            baseInnerHeightPx = baseInnerHeightPx,
            baseInnerRadiusPx = baseLensCornerPx
        )
        reusableLensPath.reset()
        reusableLensPath.addSuperellipseRoundRect(lensRect, lensRadiusPx)
        val lensPath = reusableLensPath
        val lensShadow = LiquidGlassShadow.lensShadow(isDark = isDark, liftAmount = frame.liftSeen)
        if (lensShadow.color.alpha > 0.001f) {
            val shadowBlurPx = lensShadow.blurRadius.toPx()
            val shadowOffsetX = lensShadow.offset.x.toPx()
            val shadowOffsetY = lensShadow.offset.y.toPx()
            val reach = kotlin.math.sqrt(shadowOffsetX * shadowOffsetX + shadowOffsetY * shadowOffsetY) +
                lensShadow.spread.toPx() + shadowBlurPx * 2.5f
            val paint = if (cachedLensShadowPaint != null && cachedLensShadowBlurPx == shadowBlurPx) {
                cachedLensShadowPaint!!
            } else {
                Paint().asFrameworkPaint().apply {
                    isAntiAlias = true
                    style = android.graphics.Paint.Style.FILL
                    if (shadowBlurPx > 0.5f) {
                        maskFilter = BlurMaskFilter(shadowBlurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                }.also {
                    cachedLensShadowBlurPx = shadowBlurPx
                    cachedLensShadowPaint = it
                }
            }
            paint.color = lensShadow.color.toArgb()
            reusableLensOutsideMask.reset()
            reusableLensOutsideMask.fillType = PathFillType.EvenOdd
            reusableLensOutsideMask.addRect(
                Rect(
                    min(0f, lensRect.left) - reach,
                    min(0f, lensRect.top) - reach,
                    max(size.width, lensRect.right) + reach,
                    max(size.height, lensRect.bottom) + reach
                )
            )
            reusableLensOutsideMask.addPath(lensPath)
            clipPath(reusableLensOutsideMask) {
                drawIntoCanvas { canvas ->
                    val nativeCanvas = canvas.nativeCanvas
                    nativeCanvas.save()
                    nativeCanvas.translate(shadowOffsetX, shadowOffsetY)
                    nativeCanvas.drawPath(lensPath.asAndroidPath(), paint)
                    nativeCanvas.restore()
                }
            }
        }

        val lensBleedDp = computeBackdropBleedDp(scaledLensStyle, quality)
        val lensBleedPx = ceil(lensBleedDp * density).coerceAtLeast(0f)
        val rawLensLayerW = ceil(lensRect.width + lensBleedPx * 2f).toInt().coerceAtLeast(1)
        val rawLensLayerH = ceil(lensRect.height + lensBleedPx * 2f).toInt().coerceAtLeast(1)
        val quantLensW = quantizeLayerExtent(rawLensLayerW)
        val quantLensH = quantizeLayerExtent(rawLensLayerH)

        val originX = lensBleedPx - lensRect.left
        val originY = lensBleedPx - lensRect.top

        val lLayer = ensureLensSliceLayer()
        recordLayerSafely(lLayer, IntSize(quantLensW, quantLensH)) {
            if (fallbackColor.alpha > 0f) {
                drawRect(color = fallbackColor)
            }
            // Live app backdrop covers any vertical overhang (4dp) or horizontal overdrag past the pill.
            drawAlignedAppBackdrop(
                dockSize = dockSize,
                source = source,
                restBounds = restBounds,
                sx = frame.barSwellX,
                sy = frame.barSwellY,
                tx = frame.barTranslateX,
                canvasOriginX = originX,
                canvasOriginY = originY
            )
            // Flat pre-baked dock pill texture composites seamlessly over appBackdrop with zero nested RenderEffects.
            translate(left = originX, top = originY) {
                drawLayer(baked)
            }
        }

        val lensWidthDp = lensRect.width / density
        val lensHeightDp = lensRect.height / density
        val lensRadiusDp = (lensRadiusPx / density).coerceAtMost(min(lensWidthDp, lensHeightDp) * 0.5f)
        val lensCorners = CornerRadiiDp(lensRadiusDp, lensRadiusDp, lensRadiusDp, lensRadiusDp)

        val lensEffectKey = EffectCacheKey(
            layerWidth = quantLensW,
            layerHeight = quantLensH,
            bleedPx = lensBleedPx,
            paneWidth = lensRect.width,
            paneHeight = lensRect.height,
            density = density,
            corners = lensCorners,
            style = scaledLensStyle,
            rim = null,
            glow = LiquidGlassGlow.None,
            quality = quality
        )
        val lensRenderEffect = if (lensEffectKey == cachedLensEffectKey && cachedLensRenderEffect != null) {
            cachedLensRenderEffect!!
        } else {
            val curvesKey = Triple(lensWidthDp, lensHeightDp, lensCorners)
            val curves = if (curvesKey == cachedLensCurvesKey && cachedLensCurves != null) {
                cachedLensCurves!!
            } else {
                liquidGlassCornerCurves(lensWidthDp, lensHeightDp, lensCorners).also {
                    cachedLensCurvesKey = curvesKey
                    cachedLensCurves = it
                }
            }
            val ring = (lensShaderRing as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_CORE_SHADER).also { lensShaderRing = it }
            buildLiquidGlassCoreRenderEffect(
                shaderRing = ring,
                backdropWidthPx = quantLensW.toFloat(),
                backdropHeightPx = quantLensH.toFloat(),
                bleedPx = lensBleedPx,
                widthDp = lensWidthDp,
                heightDp = lensHeightDp,
                density = density,
                corners = lensCorners,
                curves = curves,
                rimUniforms = RimUniforms.Empty,
                style = scaledLensStyle,
                rim = null,
                glow = LiquidGlassGlow.None,
                quality = quality
            ).asComposeRenderEffect().also {
                cachedLensEffectKey = lensEffectKey
                cachedLensRenderEffect = it
            }
        }
        lLayer.renderEffect = lensRenderEffect

        clipPath(lensPath) {
            translate(left = lensRect.left - lensBleedPx, top = lensRect.top - lensBleedPx) {
                drawLayer(lLayer)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun ContentDrawScope.drawApi31DockAndLens(
        source: LiquidGlassBackdropState,
        restBounds: Rect,
        pillPath: Path,
        effectiveDockStyle: LiquidGlassStyle,
        frame: DockGlassFrame,
        baseInnerHeightPx: Float,
        baseLensCornerPx: Float
    ) {
        val blurDp = if (effectiveDockStyle.haze > 0f) effectiveDockStyle.hazeBlur else effectiveDockStyle.blur
        val blurPx = blurDp * density
        val bleedPx = ceil(min(blurPx * 1.5f, 36f)).coerceAtLeast(0f)
        val layerW = ceil(size.width + bleedPx * 2f).toInt().coerceAtLeast(1)
        val layerH = ceil(size.height + bleedPx * 2f).toInt().coerceAtLeast(1)

        val dockSize = size
        val dLayer = ensureDockGlassLayer()
        recordLayerSafely(dLayer, IntSize(layerW, layerH)) {
            if (fallbackColor.alpha > 0f) {
                drawRect(color = fallbackColor)
            }
            drawAlignedAppBackdrop(
                dockSize = dockSize,
                source = source,
                restBounds = restBounds,
                sx = frame.barSwellX,
                sy = frame.barSwellY,
                tx = frame.barTranslateX,
                canvasOriginX = bleedPx,
                canvasOriginY = bleedPx
            )
        }
        val opticsMatrix = android.graphics.ColorMatrix(
            opticsColorMatrix(effectiveDockStyle.saturation, effectiveDockStyle.brightness).values
        )
        val colorEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(opticsMatrix))
        val effect = if (blurPx > 0.5f) {
            RenderEffect.createChainEffect(
                colorEffect,
                RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            )
        } else {
            colorEffect
        }
        dLayer.renderEffect = effect.asComposeRenderEffect()

        clipPath(pillPath) {
            translate(left = -bleedPx, top = -bleedPx) {
                drawLayer(dLayer)
            }
        }
        drawSimpleFrost(pillPath, effectiveDockStyle, frame.glow, overCapture = true)
        drawRestingPlatter(
            lensRect = frame.lensRectInDock,
            liftClamped = frame.liftClamped,
            baseInnerHeightPx = baseInnerHeightPx,
            baseLensCornerPx = baseLensCornerPx
        )
    }
}

/**
 * Port of FlClash `LensContent` (`lens_content.dart`):
 * Captures the magnified active-tinted tab content lying inside the live lens
 * capsule onto an isolated transparent offscreen layer (aligned directly to
 * dock-local `lensRectInInner` with zero `onGloballyPositioned` lag), refracts
 * it in place via [LiquidGlassStyle.lensContent] (`refraction = 14dp`,
 * `bevel = 11.2dp`, `dispersion = 3.6dp`, `rimBlur = 2.5dp`), and draws ONLY
 * the refracted result inside the lens clip (never double-drawing the raw
 * content underneath!).
 */
internal fun Modifier.dockLensContentPass(
    lensRectProvider: Density.(Size) -> Rect,
    liftSeenProvider: () -> Float,
    baseContentStyle: LiquidGlassStyle,
    groundColor: Color,
    baseInnerHeight: Dp,
    baseLensCornerRadius: Dp = Dp.Unspecified
): Modifier = this then DockLensContentElement(
    lensRectProvider = lensRectProvider,
    liftSeenProvider = liftSeenProvider,
    baseContentStyle = baseContentStyle,
    groundColor = groundColor,
    baseInnerHeight = baseInnerHeight,
    baseLensCornerRadius = baseLensCornerRadius
)

private data class DockLensContentElement(
    val lensRectProvider: Density.(Size) -> Rect,
    val liftSeenProvider: () -> Float,
    val baseContentStyle: LiquidGlassStyle,
    val groundColor: Color,
    val baseInnerHeight: Dp,
    val baseLensCornerRadius: Dp
) : ModifierNodeElement<DockLensContentNode>() {
    override fun create(): DockLensContentNode = DockLensContentNode(
        lensRectProvider = lensRectProvider,
        liftSeenProvider = liftSeenProvider,
        baseContentStyle = baseContentStyle,
        groundColor = groundColor,
        baseInnerHeight = baseInnerHeight,
        baseLensCornerRadius = baseLensCornerRadius
    )

    override fun update(node: DockLensContentNode) {
        node.updateParams(
            lensRectProvider = lensRectProvider,
            liftSeenProvider = liftSeenProvider,
            baseContentStyle = baseContentStyle,
            groundColor = groundColor,
            baseInnerHeight = baseInnerHeight,
            baseLensCornerRadius = baseLensCornerRadius
        )
    }
}

private class DockLensContentNode(
    private var lensRectProvider: Density.(Size) -> Rect,
    private var liftSeenProvider: () -> Float,
    private var baseContentStyle: LiquidGlassStyle,
    private var groundColor: Color,
    private var baseInnerHeight: Dp,
    private var baseLensCornerRadius: Dp
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var contentSliceLayer: GraphicsLayer? = null
    private var attachedGraphicsContext: GraphicsContext? = null
    private var shaderRing: Any? = null
    private var cachedCurvesKey: Any? = null
    private var cachedCurves: FloatArray? = null
    private var cachedEffectKey: Any? = null
    private var cachedRenderEffect: ComposeRenderEffect? = null
    private var cachedLensPathRect: Rect = Rect.Zero
    private var cachedLensPathCornerPx: Float = -1f
    private val reusableLensPath = Path()

    private fun releaseContentLayer() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        contentSliceLayer?.let { layer ->
            contentSliceLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    override fun onDetach() {
        releaseContentLayer()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (shaderRing as? RuntimeShaderRing)?.clear()
        }
        shaderRing = null
        cachedEffectKey = null
        cachedRenderEffect = null
    }

    override fun onReset() {
        releaseContentLayer()
    }

    fun updateParams(
        lensRectProvider: Density.(Size) -> Rect,
        liftSeenProvider: () -> Float,
        baseContentStyle: LiquidGlassStyle,
        groundColor: Color,
        baseInnerHeight: Dp,
        baseLensCornerRadius: Dp
    ) {
        val changed = this.baseContentStyle != baseContentStyle ||
            this.groundColor != groundColor ||
            this.baseInnerHeight != baseInnerHeight ||
            this.baseLensCornerRadius != baseLensCornerRadius
        this.lensRectProvider = lensRectProvider
        this.liftSeenProvider = liftSeenProvider
        this.baseContentStyle = baseContentStyle
        this.groundColor = groundColor
        this.baseInnerHeight = baseInnerHeight
        this.baseLensCornerRadius = baseLensCornerRadius
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    private fun ensureContentSliceLayer(): GraphicsLayer =
        contentSliceLayer ?: currentValueOf(LocalGraphicsContext).also {
            attachedGraphicsContext = it
        }.createGraphicsLayer().also {
            contentSliceLayer = it
        }

    override fun ContentDrawScope.draw() {
        val liftSeen = liftSeenProvider()
        val lensRect = lensRectProvider(this, size)
        if (lensRect.width <= 1f || lensRect.height <= 1f) {
            return
        }

        val config = currentValueOf(LocalLiquidGlassConfig)
        val bends = config.enabled &&
            config.quality == LiquidGlassQuality.ULTRA &&
            liftSeen > 0f &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        val lensRadiusPx = computeDynamicLensCornerRadiusPx(
            lensWidthPx = lensRect.width,
            lensHeightPx = lensRect.height,
            baseInnerHeightPx = baseInnerHeight.toPx(),
            baseInnerRadiusPx = if (baseLensCornerRadius == Dp.Unspecified) -1f else baseLensCornerRadius.toPx()
        )
        if (cachedLensPathRect != lensRect || cachedLensPathCornerPx != lensRadiusPx) {
            reusableLensPath.reset()
            reusableLensPath.addSuperellipseRoundRect(lensRect, lensRadiusPx)
            cachedLensPathRect = lensRect
            cachedLensPathCornerPx = lensRadiusPx
        }
        val lensPath = reusableLensPath

        if (!bends) {
            clipPath(lensPath) {
                this@draw.drawContent()
            }
            return
        }

        drawApi33LensContent(lensRect, lensPath, lensRadiusPx, liftSeen)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ContentDrawScope.drawApi33LensContent(
        lensRect: Rect,
        lensPath: Path,
        lensRadiusPx: Float,
        liftSeen: Float
    ) {
        val scaledStyle = baseContentStyle.copy(ground = groundColor).scale(liftSeen)
        val bleedDp = computeBackdropBleedDp(scaledStyle, LiquidGlassQuality.ULTRA)
        val bleedPx = ceil(bleedDp * density).coerceAtLeast(0f)
        val rawW = ceil(lensRect.width + bleedPx * 2f).toInt().coerceAtLeast(1)
        val rawH = ceil(lensRect.height + bleedPx * 2f).toInt().coerceAtLeast(1)
        val quantW = quantizeLayerExtent(rawW)
        val quantH = quantizeLayerExtent(rawH)

        val originX = bleedPx - lensRect.left
        val originY = bleedPx - lensRect.top

        val layer = ensureContentSliceLayer()
        recordContentSafely(layer, IntSize(quantW, quantH)) {
            translate(left = originX, top = originY) {
                clipPath(lensPath) {
                    this@recordContentSafely.drawContent()
                }
            }
        }

        val widthDp = lensRect.width / density
        val heightDp = lensRect.height / density
        val radiusDp = (lensRadiusPx / density).coerceAtMost(min(widthDp, heightDp) * 0.5f)
        val corners = CornerRadiiDp(radiusDp, radiusDp, radiusDp, radiusDp)

        val effectKey = EffectCacheKey(
            layerWidth = quantW,
            layerHeight = quantH,
            bleedPx = bleedPx,
            paneWidth = lensRect.width,
            paneHeight = lensRect.height,
            density = density,
            corners = corners,
            style = scaledStyle,
            rim = null,
            glow = LiquidGlassGlow.None,
            quality = LiquidGlassQuality.ULTRA
        )
        val renderEffect = if (effectKey == cachedEffectKey && cachedRenderEffect != null) {
            cachedRenderEffect!!
        } else {
            val curvesKey = Triple(widthDp, heightDp, corners)
            val curves = if (curvesKey == cachedCurvesKey && cachedCurves != null) {
                cachedCurves!!
            } else {
                liquidGlassCornerCurves(widthDp, heightDp, corners).also {
                    cachedCurvesKey = curvesKey
                    cachedCurves = it
                }
            }
            val ring = (shaderRing as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_CORE_SHADER).also { shaderRing = it }
            buildLiquidGlassCoreRenderEffect(
                shaderRing = ring,
                backdropWidthPx = quantW.toFloat(),
                backdropHeightPx = quantH.toFloat(),
                bleedPx = bleedPx,
                widthDp = widthDp,
                heightDp = heightDp,
                density = density,
                corners = corners,
                curves = curves,
                rimUniforms = RimUniforms.Empty,
                style = scaledStyle,
                rim = null,
                glow = LiquidGlassGlow.None,
                quality = LiquidGlassQuality.ULTRA
            ).asComposeRenderEffect().also {
                cachedEffectKey = effectKey
                cachedRenderEffect = it
            }
        }
        layer.renderEffect = renderEffect

        clipPath(lensPath) {
            translate(left = lensRect.left - bleedPx, top = lensRect.top - bleedPx) {
                drawLayer(layer)
            }
        }
    }
}

/**
 * World-space placement of a morphing glass pane relative to root coordinates,
 * allowing [Modifier.morphingLiquidGlass] to cancel ancestor `graphicsLayer`
 * scale/translation identically so backdrop refraction never stretches or slides.
 */
data class MorphGlassPlacement(
    val rootLeft: Float,
    val rootTop: Float,
    val scaleX: Float,
    val scaleY: Float
)

/**
 * Draw-phase morphing Liquid Glass container with unified GPU [clipPath] clipping
 * for both glass refraction and overlaid content.
 *
 * Uses 64px-quantized offscreen FBOs so growing height during drag/expand never
 * stretches a frozen resting texture and never reallocates textures every frame.
 * Clipping glass and content to the exact same `addSuperellipseRoundRect` path
 * prevents HWUI `Outline.Generic` corner leaks under `CompositingStrategy.Auto`.
 */
fun Modifier.morphingLiquidGlass(
    backdrop: LiquidGlassBackdropState?,
    style: LiquidGlassStyle,
    fallbackColor: Color,
    rectProvider: Density.(Size) -> Rect,
    cornerRadiusPxProvider: Density.(Size) -> Float,
    placementProvider: Density.(Size) -> MorphGlassPlacement,
    glassAlphaProvider: () -> Float,
    clipContentProvider: () -> Boolean = { true },
    fastTransitionProvider: (() -> Boolean)? = null
): Modifier = this then MorphingLiquidGlassElement(
    backdrop = backdrop,
    style = style,
    fallbackColor = fallbackColor,
    rectProvider = rectProvider,
    cornerRadiusPxProvider = cornerRadiusPxProvider,
    placementProvider = placementProvider,
    glassAlphaProvider = glassAlphaProvider,
    clipContentProvider = clipContentProvider,
    fastTransitionProvider = fastTransitionProvider
)

private data class MorphingLiquidGlassElement(
    val backdrop: LiquidGlassBackdropState?,
    val style: LiquidGlassStyle,
    val fallbackColor: Color,
    val rectProvider: Density.(Size) -> Rect,
    val cornerRadiusPxProvider: Density.(Size) -> Float,
    val placementProvider: Density.(Size) -> MorphGlassPlacement,
    val glassAlphaProvider: () -> Float,
    val clipContentProvider: () -> Boolean,
    val fastTransitionProvider: (() -> Boolean)?
) : ModifierNodeElement<MorphingLiquidGlassNode>() {
    override fun create(): MorphingLiquidGlassNode = MorphingLiquidGlassNode(
        backdrop = backdrop,
        style = style,
        fallbackColor = fallbackColor,
        rectProvider = rectProvider,
        cornerRadiusPxProvider = cornerRadiusPxProvider,
        placementProvider = placementProvider,
        glassAlphaProvider = glassAlphaProvider,
        clipContentProvider = clipContentProvider,
        fastTransitionProvider = fastTransitionProvider
    )

    override fun update(node: MorphingLiquidGlassNode) {
        node.updateParams(
            backdrop = backdrop,
            style = style,
            fallbackColor = fallbackColor,
            rectProvider = rectProvider,
            cornerRadiusPxProvider = cornerRadiusPxProvider,
            placementProvider = placementProvider,
            glassAlphaProvider = glassAlphaProvider,
            clipContentProvider = clipContentProvider,
            fastTransitionProvider = fastTransitionProvider
        )
    }
}

private class MorphingLiquidGlassNode(
    backdrop: LiquidGlassBackdropState?,
    private var style: LiquidGlassStyle,
    private var fallbackColor: Color,
    private var rectProvider: Density.(Size) -> Rect,
    private var cornerRadiusPxProvider: Density.(Size) -> Float,
    private var placementProvider: Density.(Size) -> MorphGlassPlacement,
    private var glassAlphaProvider: () -> Float,
    private var clipContentProvider: () -> Boolean,
    private var fastTransitionProvider: (() -> Boolean)?
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var backdrop: LiquidGlassBackdropState? = backdrop
    private var glassLayer: GraphicsLayer? = null
    private val baseBlurSlot = DownscaledBlurSlot()
    private val hazeBlurSlot = DownscaledBlurSlot()
    private var shaderRing: Any? = null
    private var cachedEffectKey: Any? = null
    private var cachedRenderEffect: ComposeRenderEffect? = null
    private var cachedCurvesKey: Any? = null
    private var cachedCurves: FloatArray? = null
    private var cachedSliceKey: RecordedBackdropSliceKey? = null
    private var attachedGraphicsContext: GraphicsContext? = null

    private var cachedPathRect: Rect = Rect.Zero
    private var cachedPathRadiusPx: Float = -1f
    private var cachedPathWasSuperellipse: Boolean = false
    private val reusablePath = Path()

    private val onSourceDrawn: () -> Unit = {
        cachedSliceKey = null
        if (isAttached) {
            invalidateDraw()
        }
    }

    override fun onAttach() {
        backdrop?.addListener(onSourceDrawn)
    }

    override fun onDetach() {
        backdrop?.removeListener(onSourceDrawn)
        releaseLayers()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (shaderRing as? RuntimeShaderRing)?.clear()
        }
        shaderRing = null
        cachedEffectKey = null
        cachedRenderEffect = null
    }

    override fun onReset() {
        releaseLayers()
    }

    private fun ensureGraphicsContext(): GraphicsContext =
        currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }

    private fun releaseLayers() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        cachedSliceKey = null
        glassLayer?.let { layer ->
            glassLayer = null
            ctx?.releaseGraphicsLayer(layer)
        }
        baseBlurSlot.release(ctx)
        hazeBlurSlot.release(ctx)
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    fun updateParams(
        backdrop: LiquidGlassBackdropState?,
        style: LiquidGlassStyle,
        fallbackColor: Color,
        rectProvider: Density.(Size) -> Rect,
        cornerRadiusPxProvider: Density.(Size) -> Float,
        placementProvider: Density.(Size) -> MorphGlassPlacement,
        glassAlphaProvider: () -> Float,
        clipContentProvider: () -> Boolean,
        fastTransitionProvider: (() -> Boolean)?
    ) {
        if (this.backdrop !== backdrop) {
            this.backdrop?.removeListener(onSourceDrawn)
            this.backdrop = backdrop
            cachedSliceKey = null
            if (isAttached) {
                backdrop?.addListener(onSourceDrawn)
            }
        }
        val changed = this.style != style || this.fallbackColor != fallbackColor
        this.style = style
        this.fallbackColor = fallbackColor
        this.rectProvider = rectProvider
        this.cornerRadiusPxProvider = cornerRadiusPxProvider
        this.placementProvider = placementProvider
        this.glassAlphaProvider = glassAlphaProvider
        this.clipContentProvider = clipContentProvider
        this.fastTransitionProvider = fastTransitionProvider
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    private fun ensureGlassLayer(): GraphicsLayer =
        glassLayer ?: ensureGraphicsContext().createGraphicsLayer().also { glassLayer = it }

    private fun computeTransform(
        source: LiquidGlassBackdropState,
        placement: MorphGlassPlacement,
        bleedPx: Float
    ): BackdropSliceTransform {
        val curSrcBounds = source.sourceCoordinates?.takeIf { it.isAttached }?.unclippedBoundsInRoot()
            ?: source.sourceBoundsInRoot
        val srcScaleX = if (source.sourceSize.width > 0 && curSrcBounds.width > 0.5f) {
            source.sourceSize.width.toFloat() / curSrcBounds.width
        } else 1f
        val srcScaleY = if (source.sourceSize.height > 0 && curSrcBounds.height > 0.5f) {
            source.sourceSize.height.toFloat() / curSrcBounds.height
        } else 1f
        val srcRootLeft = if (curSrcBounds.width > 0.5f) curSrcBounds.left else source.sourcePositionInRoot.x
        val srcRootTop = if (curSrcBounds.height > 0.5f) curSrcBounds.top else source.sourcePositionInRoot.y
        val pScaleX = placement.scaleX.coerceAtLeast(0.01f)
        val pScaleY = placement.scaleY.coerceAtLeast(0.01f)
        val invScaleX = 1f / (pScaleX * srcScaleX).coerceAtLeast(0.01f)
        val invScaleY = 1f / (pScaleY * srcScaleY).coerceAtLeast(0.01f)
        val offsetX = bleedPx - (placement.rootLeft - srcRootLeft) / pScaleX
        val offsetY = bleedPx - (placement.rootTop - srcRootTop) / pScaleY
        return BackdropSliceTransform(offsetX, offsetY, invScaleX, invScaleY)
    }

    private fun DrawScope.drawAlignedSource(
        source: LiquidGlassBackdropState,
        t: BackdropSliceTransform
    ) {
        drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(t.offsetX, t.offsetY)
            if (kotlin.math.abs(t.invScaleX - 1f) > 1e-5f || kotlin.math.abs(t.invScaleY - 1f) > 1e-5f) {
                canvas.scale(t.invScaleX, t.invScaleY)
            }
            drawLayer(source.graphicsLayer)
            canvas.restore()
        }
    }

    private fun DrawScope.drawSimpleFrost(
        shapePath: Path,
        effectiveStyle: LiquidGlassStyle,
        alphaScale: Float,
        overCapture: Boolean
    ) {
        val baseAlpha = if (overCapture) effectiveStyle.tint.alpha else min(1f, effectiveStyle.tint.alpha + 0.2f)
        drawPath(
            path = shapePath,
            color = effectiveStyle.tint.copy(alpha = (baseAlpha * alphaScale).coerceIn(0f, 1f))
        )
        if (effectiveStyle.rim > 0f) {
            val rimAlpha = (effectiveStyle.rim * alphaScale).coerceIn(0f, 1f)
            drawPath(
                path = shapePath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = rimAlpha),
                        Color.White.copy(alpha = rimAlpha * 0.15f),
                        Color.White.copy(alpha = rimAlpha * 0.5f)
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                ),
                style = Stroke(width = (effectiveStyle.rimWidth * 2f) * density)
            )
        }
    }

    override fun ContentDrawScope.draw() {
        val clipContent = clipContentProvider()
        val rect = rectProvider(this, size)
        val radiusPx = cornerRadiusPxProvider(this, size)
        val glassAlpha = glassAlphaProvider().coerceIn(0f, 1f)

        if (!clipContent || rect.width <= 1f || rect.height <= 1f) {
            drawContent()
            return
        }

        val needSuperellipse = glassAlpha > 0.002f
        if (cachedPathRect != rect || cachedPathRadiusPx != radiusPx || cachedPathWasSuperellipse != needSuperellipse) {
            reusablePath.reset()
            if (needSuperellipse) {
                reusablePath.addSuperellipseRoundRect(rect, radiusPx)
            } else {
                reusablePath.addRoundRect(RoundRect(rect, CornerRadius(radiusPx, radiusPx)))
            }
            cachedPathRect = rect
            cachedPathRadiusPx = radiusPx
            cachedPathWasSuperellipse = needSuperellipse
        }
        val shapePath = reusablePath

        val config = currentValueOf(LocalLiquidGlassConfig)
        val effectiveStyle = style.forDraw(backdrop, config.quality)
        val source = backdrop
        val canSampleBackdrop = config.enabled &&
            source != null &&
            source.hasRecordedContent &&
            !source.isRecording &&
            source.sourceSize.width > 0 &&
            source.sourceSize.height > 0

        clipPath(shapePath) {
            if (glassAlpha > 0.002f) {
                if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (fastTransitionProvider?.invoke() == true) {
                        val placement = placementProvider(this@draw, size)
                        val transform = computeTransform(source, placement, bleedPx = 0f)
                        val shared = source.sharedFrost?.prepare(this@draw, source, effectiveStyle, transform)
                        if (shared != null) {
                            translate(left = rect.left, top = rect.top) {
                                shared.draw(this, transform)
                            }
                            drawSimpleFrost(shapePath, effectiveStyle, glassAlpha, overCapture = true)
                        } else {
                            this@draw.drawApi33MorphGlass(
                                source = source,
                                rect = rect,
                                radiusPx = radiusPx,
                                effectiveStyle = effectiveStyle,
                                quality = config.quality,
                                glassAlpha = glassAlpha
                            )
                        }
                    } else {
                        this@draw.drawApi33MorphGlass(
                            source = source,
                            rect = rect,
                            radiusPx = radiusPx,
                            effectiveStyle = effectiveStyle,
                            quality = config.quality,
                            glassAlpha = glassAlpha
                        )
                    }
                } else if (canSampleBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    this@draw.drawApi31MorphGlass(
                        source = source,
                        rect = rect,
                        shapePath = shapePath,
                        effectiveStyle = effectiveStyle,
                        glassAlpha = glassAlpha
                    )
                } else {
                    drawSimpleFrost(shapePath, effectiveStyle, glassAlpha, overCapture = false)
                }
            }
            this@draw.drawContent()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun ContentDrawScope.drawApi33MorphGlass(
        source: LiquidGlassBackdropState,
        rect: Rect,
        radiusPx: Float,
        effectiveStyle: LiquidGlassStyle,
        quality: LiquidGlassQuality,
        glassAlpha: Float
    ) {
        val bleedDp = computeBackdropBleedDp(effectiveStyle, quality)
        val bleedPx = ceil(bleedDp * density).coerceAtLeast(0f)
        val rawW = ceil(rect.width + bleedPx * 2f).toInt().coerceAtLeast(1)
        val rawH = ceil(rect.height + bleedPx * 2f).toInt().coerceAtLeast(1)
        val quantW = quantizeLayerExtent(rawW, 128)
        val quantH = quantizeLayerExtent(rawH, 128)

        val gLayer = ensureGlassLayer()
        gLayer.clip = true
        val graphicsContext = ensureGraphicsContext()
        val blurPx = effectiveStyle.blur * density
        val hazePx = effectiveStyle.hazeBlur * density
        val useDualHaze = quality == LiquidGlassQuality.ULTRA && effectiveStyle.haze > 0f && hazePx > 0.5f
        val blurDiv = if (blurPx > 0.5f) computeBlurDownscaleDivisor(blurPx) else 1
        val hazeDiv = if (useDualHaze) computeBlurDownscaleDivisor(hazePx) else 1
        val useDownscaledBase = blurPx > 0.5f && blurDiv > 1
        val backdropAlreadyBlurred = useDualHaze || useDownscaledBase
        val crop = postBlurCropPx(effectiveStyle, bleedPx, density, backdropAlreadyBlurred)
        val paneSize = IntSize(quantW - 2 * crop, quantH - 2 * crop)
        val paneBleedPx = bleedPx - crop
        val placement = placementProvider(this, size)
        val transform = computeTransform(source, placement, bleedPx)

        val sliceKey = RecordedBackdropSliceKey(
            sourceIdentity = System.identityHashCode(source),
            sourceDrawVersion = source.sourceDrawVersion,
            layerWidth = quantW,
            layerHeight = quantH,
            bleedPx = bleedPx,
            blurPxKey = (blurPx * 16f).toInt(),
            hazePxKey = if (useDualHaze) (hazePx * 16f).toInt() else 0,
            hazeAlphaKey = if (useDualHaze) (effectiveStyle.haze.coerceIn(0f, 1f) * 255f).toInt() else 0,
            blurDiv = blurDiv,
            hazeDiv = if (useDualHaze) hazeDiv else 1,
            quality = quality,
            fillColorArgb = fallbackColor.value.toLong(),
            transform = transform
        )
        val canReuseBackdrop = sliceKey.matches(cachedSliceKey) &&
            gLayer.size == paneSize

        if (!canReuseBackdrop) {
            if (backdropAlreadyBlurred) {
                val shared = source.sharedFrost?.prepare(this, source, effectiveStyle, transform)
                if (useDownscaledBase && shared == null) {
                    val bLayer = baseBlurSlot.recordPyramid(
                        scope = this,
                        ctx = graphicsContext,
                        source = source,
                        layerWidth = quantW,
                        layerHeight = quantH,
                        divisor = blurDiv,
                        transform = transform,
                        fillColor = fallbackColor
                    )
                    val s = blurPx / baseBlurSlot.lastDivisor.toFloat()
                    baseBlurSlot.applyBlur(bLayer, s, s)
                }
                if (useDualHaze && shared == null) {
                    val hLayer = hazeBlurSlot.recordPyramid(
                        scope = this,
                        ctx = graphicsContext,
                        source = source,
                        layerWidth = quantW,
                        layerHeight = quantH,
                        divisor = hazeDiv,
                        transform = transform,
                        fillColor = fallbackColor,
                        targetAlpha = effectiveStyle.haze.coerceIn(0f, 1f)
                    )
                    val s = hazePx / hazeBlurSlot.lastDivisor.toFloat()
                    hazeBlurSlot.applyBlur(hLayer, s, s)
                }
                recordLayerSafely(gLayer, paneSize) {
                    if (fallbackColor.alpha > 0f) drawRect(color = fallbackColor)
                    translate(left = -crop.toFloat(), top = -crop.toFloat()) {
                        if (useDownscaledBase) {
                            if (shared != null) shared.draw(this, transform)
                            else baseBlurSlot.drawUpscaledTo(this)
                        } else {
                            drawAlignedSource(source, transform)
                        }
                        if (useDualHaze) {
                            if (shared != null) shared.draw(this, transform)
                            else hazeBlurSlot.drawUpscaledTo(this)
                        }
                    }
                }
            } else {
                recordLayerSafely(gLayer, IntSize(quantW, quantH)) {
                    if (fallbackColor.alpha > 0f) drawRect(color = fallbackColor)
                    drawAlignedSource(source, transform)
                }
            }
            cachedSliceKey = sliceKey
        }

        val widthDp = rect.width / density
        val heightDp = rect.height / density
        val radiusDp = (radiusPx / density).coerceAtMost(min(widthDp, heightDp) * 0.5f)
        val corners = CornerRadiiDp(radiusDp, radiusDp, radiusDp, radiusDp)

        val effectKey = EffectCacheKey(
            layerWidth = paneSize.width,
            layerHeight = paneSize.height,
            bleedPx = paneBleedPx,
            paneWidth = rect.width,
            paneHeight = rect.height,
            density = density,
            corners = corners,
            style = effectiveStyle,
            rim = null,
            glow = LiquidGlassGlow.None,
            quality = quality
        )
        val renderEffect = if (effectKey == cachedEffectKey && cachedRenderEffect != null) {
            cachedRenderEffect!!
        } else {
            val curvesKey = Triple(widthDp, heightDp, corners)
            val curves = if (curvesKey == cachedCurvesKey && cachedCurves != null) {
                cachedCurves!!
            } else {
                liquidGlassCornerCurves(widthDp, heightDp, corners).also {
                    cachedCurvesKey = curvesKey
                    cachedCurves = it
                }
            }
            val ring = (shaderRing as? RuntimeShaderRing)
                ?: RuntimeShaderRing(LIQUID_GLASS_CORE_SHADER).also { shaderRing = it }
            buildLiquidGlassCoreRenderEffect(
                shaderRing = ring,
                backdropWidthPx = paneSize.width.toFloat(),
                backdropHeightPx = paneSize.height.toFloat(),
                bleedPx = paneBleedPx,
                widthDp = widthDp,
                heightDp = heightDp,
                density = density,
                corners = corners,
                curves = curves,
                rimUniforms = RimUniforms.Empty,
                style = effectiveStyle,
                rim = null,
                glow = LiquidGlassGlow.None,
                quality = quality,
                backdropAlreadyBlurred = backdropAlreadyBlurred
            ).asComposeRenderEffect().also {
                cachedEffectKey = effectKey
                cachedRenderEffect = it
            }
        }
        gLayer.renderEffect = renderEffect
        gLayer.alpha = glassAlpha

        translate(left = rect.left - paneBleedPx, top = rect.top - paneBleedPx) {
            drawLayer(gLayer)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun ContentDrawScope.drawApi31MorphGlass(
        source: LiquidGlassBackdropState,
        rect: Rect,
        shapePath: Path,
        effectiveStyle: LiquidGlassStyle,
        glassAlpha: Float
    ) {
        val blurDp = if (effectiveStyle.haze > 0f) effectiveStyle.hazeBlur else effectiveStyle.blur
        val blurPx = blurDp * density
        val bleedPx = ceil(min(blurPx * 1.5f, 36f)).coerceAtLeast(0f)
        val quantW = quantizeLayerExtent(ceil(rect.width + bleedPx * 2f).toInt().coerceAtLeast(1), 128)
        val quantH = quantizeLayerExtent(ceil(rect.height + bleedPx * 2f).toInt().coerceAtLeast(1), 128)

        val gLayer = ensureGlassLayer()
        val placement = placementProvider(this, size)
        val transform = computeTransform(source, placement, bleedPx)
        recordLayerSafely(gLayer, IntSize(quantW, quantH)) {
            if (fallbackColor.alpha > 0f) drawRect(color = fallbackColor)
            drawAlignedSource(source, transform)
        }
        val opticsMatrix = android.graphics.ColorMatrix(
            opticsColorMatrix(effectiveStyle.saturation, effectiveStyle.brightness).values
        )
        val colorEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(opticsMatrix))
        val effect = if (blurPx > 0.5f) {
            RenderEffect.createChainEffect(
                colorEffect,
                RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            )
        } else {
            colorEffect
        }
        gLayer.renderEffect = effect.asComposeRenderEffect()
        gLayer.alpha = glassAlpha
        translate(left = rect.left - bleedPx, top = rect.top - bleedPx) {
            drawLayer(gLayer)
        }
        drawSimpleFrost(shapePath, effectiveStyle, glassAlpha, overCapture = true)
    }
}

/**
 * Draw-phase GPU-blurred outside shadow tracker for morphing `RSuperellipse` sheets.
 * Clip the downscaled blur to the outside of the moving path for a single shadow.
 * Multiple shadows use a shared offscreen buffer with an interior DstOut cutout.
 */
fun Modifier.morphingOutsideShadows(
    shadows: List<LiquidGlassShadow>,
    rectProvider: Density.(Size) -> Rect,
    cornerRadiusPxProvider: Density.(Size) -> Float,
    alphaProvider: () -> Float,
    fastTransitionProvider: (() -> Boolean)? = null
): Modifier = this then MorphingOutsideShadowsElement(
    shadows = shadows,
    rectProvider = rectProvider,
    cornerRadiusPxProvider = cornerRadiusPxProvider,
    alphaProvider = alphaProvider,
    fastTransitionProvider = fastTransitionProvider
)

private data class MorphingOutsideShadowsElement(
    val shadows: List<LiquidGlassShadow>,
    val rectProvider: Density.(Size) -> Rect,
    val cornerRadiusPxProvider: Density.(Size) -> Float,
    val alphaProvider: () -> Float,
    val fastTransitionProvider: (() -> Boolean)?
) : ModifierNodeElement<MorphingOutsideShadowsNode>() {
    override fun create(): MorphingOutsideShadowsNode = MorphingOutsideShadowsNode(
        shadows = shadows,
        rectProvider = rectProvider,
        cornerRadiusPxProvider = cornerRadiusPxProvider,
        alphaProvider = alphaProvider,
        fastTransitionProvider = fastTransitionProvider
    )

    override fun update(node: MorphingOutsideShadowsNode) {
        node.updateParams(shadows, rectProvider, cornerRadiusPxProvider, alphaProvider, fastTransitionProvider)
    }
}

private class MorphingOutsideShadowsNode(
    private var shadows: List<LiquidGlassShadow>,
    private var rectProvider: Density.(Size) -> Rect,
    private var cornerRadiusPxProvider: Density.(Size) -> Float,
    private var alphaProvider: () -> Float,
    private var fastTransitionProvider: (() -> Boolean)?
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var shadowLayer: GraphicsLayer? = null
    private val blurLayers = ArrayList<ShadowBlurSlot>(2)
    private var attachedGraphicsContext: GraphicsContext? = null

    private var cachedPathRect: Rect = Rect.Zero
    private var cachedPathRadiusPx: Float = -1f
    private val reusablePath = Path()

    private var cachedRect: Rect = Rect.Zero
    private var cachedRadiusPx: Float = -1f
    private var cachedShadows: List<LiquidGlassShadow>? = null
    private var cachedDensity: Float = -1f
    private var cachedReach: Float = 0f

    override fun onDetach() {
        releaseLayers()
    }

    override fun onReset() {
        releaseLayers()
    }

    private fun ensureGraphicsContext(): GraphicsContext =
        currentValueOf(LocalGraphicsContext).also { attachedGraphicsContext = it }

    private fun releaseLayers() {
        val ctx = (if (isAttached) currentValueOf(LocalGraphicsContext) else null) ?: attachedGraphicsContext
        val target = shadowLayer
        shadowLayer = null
        cachedShadows = null
        if (ctx != null) {
            if (target != null) ctx.releaseGraphicsLayer(target)
            for (slot in blurLayers) {
                ctx.releaseGraphicsLayer(slot.layer)
            }
        }
        blurLayers.clear()
        if (!isAttached) {
            attachedGraphicsContext = null
        }
    }

    fun updateParams(
        shadows: List<LiquidGlassShadow>,
        rectProvider: Density.(Size) -> Rect,
        cornerRadiusPxProvider: Density.(Size) -> Float,
        alphaProvider: () -> Float,
        fastTransitionProvider: (() -> Boolean)?
    ) {
        val changed = this.shadows != shadows
        this.shadows = shadows
        this.rectProvider = rectProvider
        this.cornerRadiusPxProvider = cornerRadiusPxProvider
        this.alphaProvider = alphaProvider
        this.fastTransitionProvider = fastTransitionProvider
        if (changed && isAttached) {
            cachedShadows = null
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val alpha = alphaProvider().coerceIn(0f, 1f)
        val rect = rectProvider(this, size)
        val radiusPx = cornerRadiusPxProvider(this, size)
        if (shadows.isEmpty() || alpha <= 0.002f || rect.width <= 1f || rect.height <= 1f) {
            drawContent()
            return
        }

        val existing = shadowLayer
        if (fastTransitionProvider?.invoke() == true &&
            existing != null &&
            cachedShadows == shadows &&
            cachedDensity == density &&
            cachedRect.width > 1f &&
            cachedRect.height > 1f &&
            existing.size.width > 0 &&
            existing.size.height > 0
        ) {
            val sx = rect.width / cachedRect.width
            val sy = rect.height / cachedRect.height
            if (kotlin.math.abs(sx - sy) <= 0.04f && sx in 0.85f..1.15f && sy in 0.85f..1.15f) {
                existing.alpha = alpha
                drawIntoCanvas { canvas ->
                    canvas.save()
                    canvas.translate(rect.left - cachedReach * sx, rect.top - cachedReach * sy)
                    canvas.scale(sx, sy)
                    drawLayer(existing)
                    canvas.restore()
                }
                drawContent()
                return
            }
        }

        if (cachedPathRect != rect || cachedPathRadiusPx != radiusPx) {
            reusablePath.reset()
            reusablePath.addSuperellipseRoundRect(rect, radiusPx)
            cachedPathRect = rect
            cachedPathRadiusPx = radiusPx
        }
        val shapePath = reusablePath

        if (existing != null &&
            cachedRect == rect &&
            cachedRadiusPx == radiusPx &&
            cachedShadows == shadows &&
            cachedDensity == density &&
            existing.size.width > 0 &&
            existing.size.height > 0
        ) {
            existing.alpha = alpha
            translate(left = rect.left - cachedReach, top = rect.top - cachedReach) {
                drawLayer(existing)
            }
            drawContent()
            return
        }

        var reach = 0f
        for (shadow in shadows) {
            if (shadow.color.alpha <= 0.001f) continue
            val ox = shadow.offset.x.toPx()
            val oy = shadow.offset.y.toPx()
            val dist = kotlin.math.sqrt(ox * ox + oy * oy)
            val blurPx = shadow.blurRadius.toPx()
            reach = max(reach, dist + shadow.spread.toPx() + blurPx * 2.5f)
        }
        if (reach < 1f) {
            drawContent()
            return
        }

        val ctx = ensureGraphicsContext()
        val reachInt = ceil(reach).toInt()
        val quantW = quantizeLayerExtent(ceil(rect.width).toInt() + reachInt * 2, 128)
        val quantH = quantizeLayerExtent(ceil(rect.height).toInt() + reachInt * 2, 128)
        val target = existing ?: ctx.createGraphicsLayer().also { shadowLayer = it }
        target.clip = false
        val shiftX = reachInt - rect.left
        val shiftY = reachInt - rect.top

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            recordOutsideShadows(ctx, target, blurLayers, shadows, shapePath,
                IntSize(quantW, quantH), shiftX, shiftY, clipSingleShadow = true)
        } else {
            target.compositingStrategy = CompositingStrategy.Offscreen
            val androidPath = shapePath.asAndroidPath()
            recordLayerSafely(target, IntSize(quantW, quantH)) {
                drawIntoCanvas { canvas ->
                    val nativeCanvas = canvas.nativeCanvas
                    for (shadow in shadows) {
                        if (shadow.color.alpha <= 0.001f) continue
                        val blurPx = shadow.blurRadius.toPx()
                        val paint = Paint().asFrameworkPaint().apply {
                            isAntiAlias = true
                            color = shadow.color.toArgb()
                            style = android.graphics.Paint.Style.FILL
                            if (blurPx > 0.5f) {
                                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                            }
                        }
                        nativeCanvas.save()
                        nativeCanvas.translate(shiftX + shadow.offset.x.toPx(), shiftY + shadow.offset.y.toPx())
                        nativeCanvas.drawPath(androidPath, paint)
                        nativeCanvas.restore()
                    }
                }
                translate(left = shiftX, top = shiftY) {
                    drawPath(path = shapePath, color = Color.Black, blendMode = BlendMode.DstOut)
                }
            }
        }

        cachedRect = rect
        cachedRadiusPx = radiusPx
        cachedShadows = shadows
        cachedDensity = density
        cachedReach = reachInt.toFloat()
        target.alpha = alpha
        translate(left = rect.left - cachedReach, top = rect.top - cachedReach) {
            drawLayer(target)
        }
        drawContent()
    }
}
