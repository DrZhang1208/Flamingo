package yos.music.player.ui.widgets

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import yos.music.player.ui.theme.YosRoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import kotlin.math.abs
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Bounds are in the moving sheet's own coordinates, so dragging/reversing never
 * starts a second animation or interpolates against a moving screen origin. */
internal class PlayerElementAnchors {
    private var owner: LayoutCoordinates? = null
    private val coordinates = mutableMapOf<String, LayoutCoordinates>()
    internal val bounds = mutableStateMapOf<String, Rect>()
    internal fun owner(coordinates: LayoutCoordinates) {
        owner = coordinates
        this.coordinates.forEach { (key, child) -> update(key, child) }
    }
    internal fun record(key: String, coordinates: LayoutCoordinates) {
        this.coordinates[key] = coordinates
        update(key, coordinates)
    }
    private fun update(key: String, child: LayoutCoordinates) {
        val parent = owner ?: return
        if (!parent.isAttached || !child.isAttached) return
        val rect = parent.localBoundingBoxOf(child, clipBounds = false)
        if (rect.width > 0f && rect.height > 0f) {
            val prev = bounds[key]
            if (prev == null ||
                abs(prev.left - rect.left) > 0.25f ||
                abs(prev.top - rect.top) > 0.25f ||
                abs(prev.right - rect.right) > 0.25f ||
                abs(prev.bottom - rect.bottom) > 0.25f
            ) {
                bounds[key] = rect
            }
        }
    }
}

class PlayerArtworkBridge(internal val progress: () -> Float) {
    internal var expandedEndpoint by mutableStateOf(ALBUM_ARTWORK_ENDPOINT)
    internal var pauseProgress: () -> Float = { 0f }
    private val anchors = PlayerElementAnchors()
    internal val bounds get() = anchors.bounds
    internal fun owner(coordinates: LayoutCoordinates) = anchors.owner(coordinates)
    internal fun record(key: String, coordinates: LayoutCoordinates) = anchors.record(key, coordinates)
}

internal const val MINI_ARTWORK_ENDPOINT = "mini"
internal const val ALBUM_ARTWORK_ENDPOINT = "album"
internal const val COMPACT_ARTWORK_ENDPOINT = "compact"
internal const val LANDSCAPE_ARTWORK_ENDPOINT = "landscape"

internal fun playerArtworkBounds(mini: Rect, expanded: Rect, progress: Float): Rect =
    lerp(mini, expanded, progress.coerceIn(0f, 1f))

/** Fixed center, floating-point inset: the pause clock never changes layout. */
internal fun pausedArtworkBounds(bounds: Rect, progress: Float, maxInset: Float): Rect {
    val inset = minOf(maxInset, bounds.width * 0.125f) * progress.coerceIn(-0.08f, 1f)
    return Rect(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
}

private fun resolveFullArtworkRect(
    bridge: PlayerArtworkBridge,
    endpoint: String,
    previousEndpoint: String?,
    initialized: Boolean,
    source: Rect,
    transitionProgress: Float,
    lastFull: Rect,
    maxPauseInsetPx: Float
): Rect {
    val mini = bridge.bounds[MINI_ARTWORK_ENDPOINT]
    val liveTarget = bridge.bounds[endpoint]?.let {
        if (endpoint == ALBUM_ARTWORK_ENDPOINT || endpoint == LANDSCAPE_ARTWORK_ENDPOINT)
            pausedArtworkBounds(it, bridge.pauseProgress(), maxPauseInsetPx) else it
    }
    val isWindowModeSwitch =
        previousEndpoint == LANDSCAPE_ARTWORK_ENDPOINT || endpoint == LANDSCAPE_ARTWORK_ENDPOINT
    return when {
        initialized && endpoint != previousEndpoint && !isWindowModeSwitch -> lastFull
        initialized && liveTarget != null ->
            playerArtworkBounds(source, liveTarget, if (isWindowModeSwitch) 1f else transitionProgress)
        initialized && lastFull.width > 0f -> lastFull
        else -> mini ?: Rect.Zero
    }
}

@Composable
internal fun PlayerArtworkBridgeOverlay(
    bridge: PlayerArtworkBridge, artwork: Painter, destination: () -> String,
    modifier: Modifier = Modifier
) {
    var shadowBitmap by remember { mutableStateOf(ArtworkShadowMask.bitmap) }
    val shadowOpacity = remember { Animatable(if (shadowBitmap != null) 1f else 0f) }
    LaunchedEffect(Unit) {
        shadowBitmap = ArtworkShadowMask.prepare()
        if (bridge.progress() <= 0f) shadowOpacity.snapTo(1f)
        else shadowOpacity.animateTo(1f, tween(120))
    }
    // Page changes animate once; playback already supplies animated bounds.
    // Applying another spring to every measured playback frame causes visible lag.
    val transition = remember { Animatable(1f, visibilityThreshold = 0.00001f) }
    var source by remember { mutableStateOf(Rect.Zero) }
    var initialized by remember { mutableStateOf(false) }
    val endpoint = destination()
    val target = bridge.bounds[endpoint]
    var previousEndpoint by remember { mutableStateOf<String?>(null) }
    val lastFull = remember { arrayOf(Rect.Zero) }
    val outlineCache = remember { ArtworkClipOutlineCache() }
    LaunchedEffect(endpoint, target != null) {
        if (target != null) {
            if (!initialized) {
                source = target
                initialized = true
            } else if (previousEndpoint != endpoint) {
                if (previousEndpoint == LANDSCAPE_ARTWORK_ENDPOINT || endpoint == LANDSCAPE_ARTWORK_ENDPOINT) {
                    // Window resize between split/landscape and portrait/compact changes layout geometry directly;
                    // snap instead of springing from stale bounds in the old coordinate geometry.
                    source = target
                    transition.snapTo(1f)
                } else {
                    source = lastFull[0]
                    transition.snapTo(0f)
                    previousEndpoint = endpoint
                    transition.animateTo(1f, spring(dampingRatio = 1f, stiffness = 420f, visibilityThreshold = 0.00001f))
                }
            }
            previousEndpoint = endpoint
        }
    }
    Box(modifier.onGloballyPositioned { bridge.owner(it) }) {
        Canvas(Modifier.fillMaxSize()
            .layout { measurable, constraints ->
                // One stable drawing surface. Motion lives in the graphics layer,
                // preserving subpixel movement instead of rounding each frame's size.
                val side = constraints.maxWidth.coerceAtLeast(1)
                val child = measurable.measure(Constraints.fixed(side, side))
                layout(constraints.maxWidth, constraints.maxHeight) { child.place(0, 0) }
            }
            .graphicsLayer {
                val progress = bridge.progress().coerceIn(0f, 1f)
                val mini = bridge.bounds[MINI_ARTWORK_ENDPOINT]
                val destinationRect = resolveFullArtworkRect(
                    bridge = bridge,
                    endpoint = destination(),
                    previousEndpoint = previousEndpoint,
                    initialized = initialized,
                    source = source,
                    transitionProgress = transition.value,
                    lastFull = lastFull[0],
                    maxPauseInsetPx = 37.dp.toPx()
                )
                lastFull[0] = destinationRect
                val rect = if (mini != null) playerArtworkBounds(mini, destinationRect, progress) else destinationRect
                val scale = (rect.width / size.width).coerceAtLeast(0.00001f)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
                translationX = rect.left
                translationY = rect.top
                alpha = if (rect.width > 0f) 1f else 0f
                // The artwork alone is clipped in the draw pass. Keeping this
                // shared layer unclipped allows its own shadow to extend outside.
                clip = false
            }
        ) {
            if (initialized || bridge.bounds[MINI_ARTWORK_ENDPOINT] != null) {
                val progress = bridge.progress().coerceIn(0f, 1f)
                // Use the exact rectangle from the visible artwork transform.
                // Shadow and cover now share one node, origin and animation clock.
                val mini = bridge.bounds[MINI_ARTWORK_ENDPOINT]
                val fullRect = resolveFullArtworkRect(
                    bridge = bridge,
                    endpoint = destination(),
                    previousEndpoint = previousEndpoint,
                    initialized = initialized,
                    source = source,
                    transitionProgress = transition.value,
                    lastFull = lastFull[0],
                    maxPauseInsetPx = 37.dp.toPx()
                )
                val visible = if (mini != null) playerArtworkBounds(mini, fullRect, progress) else fullRect
                val scale = (visible.width / size.width).coerceAtLeast(0.00001f)
                val radius = 7.dp.toPx() / scale * (1f - progress) + size.minDimension * 0.04f * progress
                shadowBitmap?.let { mask ->
                    drawPlayerArtworkShadow(mask, size, progress * 0.5f * shadowOpacity.value)
                }
                val clampedRadius = radius.coerceAtMost(size.minDimension / 2f)
                val isMorphing = progress > 0.001f && progress < 0.999f
                if (isMorphing) {
                    clipPath(outlineCache.fastRoundedPath(size, clampedRadius)) {
                        with(artwork) { draw(size) }
                    }
                } else {
                    val outline = outlineCache.getOrBuild(
                        size = size,
                        radiusPx = clampedRadius,
                        layoutDirection = layoutDirection,
                        density = this
                    )
                    when (outline) {
                        is Outline.Generic -> clipPath(outline.path) { with(artwork) { draw(size) } }
                        is Outline.Rounded -> clipPath(outlineCache.roundedPathFor(outline)) {
                            with(artwork) { draw(size) }
                        }
                        // 矩形分支免 Path 分配，直接 clipRect
                        is Outline.Rectangle -> clipRect(
                            outline.rect.left, outline.rect.top, outline.rect.right, outline.rect.bottom
                        ) { with(artwork) { draw(size) } }
                    }
                }
            }
        }
    }
}

private class ArtworkClipOutlineCache {
    private var cachedSize: Size = Size.Unspecified
    private var cachedRadiusKey: Int = Int.MIN_VALUE
    private var cachedDir: LayoutDirection? = null
    private var cachedOutline: Outline? = null
    private var cachedRoundedOutline: Outline.Rounded? = null
    private val reusableRoundedPath = Path()
    private val reusableFastPath = Path()
    private var fastPathSize: Size = Size.Unspecified
    private var fastPathRadiusKey: Int = Int.MIN_VALUE

    fun fastRoundedPath(size: Size, radiusPx: Float): Path {
        val radiusKey = (radiusPx * 4f).toInt()
        if (fastPathSize != size || fastPathRadiusKey != radiusKey) {
            reusableFastPath.reset()
            reusableFastPath.addRoundRect(
                RoundRect(0f, 0f, size.width, size.height, CornerRadius(radiusPx, radiusPx))
            )
            fastPathSize = size
            fastPathRadiusKey = radiusKey
        }
        return reusableFastPath
    }

    fun getOrBuild(
        size: Size,
        radiusPx: Float,
        layoutDirection: LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): Outline {
        val radiusKey = (radiusPx * 16f).toInt()
        val existing = cachedOutline
        if (existing != null &&
            cachedSize == size &&
            cachedRadiusKey == radiusKey &&
            cachedDir == layoutDirection
        ) {
            return existing
        }
        val built = with(density) {
            YosRoundedCornerShape(
                roundSize = radiusPx.toDp()
            ).createOutline(size, layoutDirection, this)
        }
        cachedSize = size
        cachedRadiusKey = radiusKey
        cachedDir = layoutDirection
        cachedOutline = built
        return built
    }

    fun roundedPathFor(outline: Outline.Rounded): Path {
        if (cachedRoundedOutline !== outline) {
            reusableRoundedPath.reset()
            reusableRoundedPath.addRoundRect(outline.roundRect)
            cachedRoundedOutline = outline
        }
        return reusableRoundedPath
    }
}

/** Draw in the cover's local surface before its clipped image, never in a sibling
 * whose coordinate invalidation can differ from the animated graphics layer. */
private object ArtworkShadowMask {
    const val SIDE = 256f
    const val PAD = 80f
    @Volatile var bitmap: android.graphics.Bitmap? = null
        private set
    private val mutex = Mutex()

    suspend fun prepare(): android.graphics.Bitmap = withContext(Dispatchers.Default) {
        mutex.withLock {
            bitmap ?: createBitmap().also { bitmap = it }
        }
    }

    private fun createBitmap(): android.graphics.Bitmap =
        android.graphics.Bitmap.createBitmap(416, 416, android.graphics.Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = android.graphics.Canvas(bitmap)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            fun lobe(blur: Float, offset: Float, alpha: Int) {
                paint.color = android.graphics.Color.argb(alpha, 0, 0, 0)
                paint.maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
                canvas.drawRoundRect(android.graphics.RectF(PAD, PAD + offset,
                    PAD + SIDE, PAD + SIDE + offset), 10f, 10f, paint)
            }
            lobe(18f, 14f, 50)
            lobe(7f, 8f, 24)
        }
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
}

private fun DrawScope.drawPlayerArtworkShadow(mask: android.graphics.Bitmap, coverSize: Size, opacity: Float) {
    if (opacity <= 0f) return
    val padX = coverSize.width * ArtworkShadowMask.PAD / ArtworkShadowMask.SIDE
    val padY = coverSize.height * ArtworkShadowMask.PAD / ArtworkShadowMask.SIDE
    ArtworkShadowMask.paint.alpha = (255f * opacity.coerceIn(0f, 1f)).toInt()
    drawIntoCanvas {
        it.nativeCanvas.drawBitmap(mask, null,
            android.graphics.RectF(-padX, -padY, coverSize.width + padX, coverSize.height + padY),
            ArtworkShadowMask.paint)
    }
}
