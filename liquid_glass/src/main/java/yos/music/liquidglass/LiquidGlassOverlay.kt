package yos.music.liquidglass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * In-window overlay entry rendered at the root of [LiquidGlassOverlayHost].
 * Rendering floating menus and dialogs in the Activity's root overlay lets
 * [Modifier.liquidGlass] sample the active [LiquidGlassBackdropState] in the
 * exact same coordinate space and HWUI GraphicsContext (matching Flutter's
 * Overlay in FlClash / prism_ui).
 */
internal class LiquidGlassOverlayEntry(
    val id: Any,
    content: @Composable BoxScope.() -> Unit
) {
    var content by mutableStateOf(content)
}

@Stable
class LiquidGlassOverlayHostState {
    internal val entries = mutableStateListOf<LiquidGlassOverlayEntry>()

    internal fun upsert(id: Any, content: @Composable BoxScope.() -> Unit) {
        val existing = entries.firstOrNull { it.id == id }
        if (existing != null) {
            if (existing.content !== content) {
                existing.content = content
            }
        } else {
            entries.add(LiquidGlassOverlayEntry(id, content))
        }
    }

    internal fun remove(id: Any) {
        entries.removeAll { it.id == id }
    }
}

@Composable
fun rememberLiquidGlassOverlayHostState(): LiquidGlassOverlayHostState =
    remember { LiquidGlassOverlayHostState() }

val LocalLiquidGlassOverlayHost = compositionLocalOf<LiquidGlassOverlayHostState?> { null }

/**
 * Mounts all active [LiquidGlassOverlayPortal] entries above the app content.
 */
@Composable
fun LiquidGlassOverlayHost(
    state: LiquidGlassOverlayHostState,
    modifier: Modifier = Modifier
) {
    if (state.entries.isEmpty()) return
    Box(modifier = modifier.fillMaxSize()) {
        for (entry in state.entries) {
            androidx.compose.runtime.key(entry.id) {
                entry.content(this)
            }
        }
    }
}

/**
 * Declaratively hoists [content] into the nearest [LiquidGlassOverlayHost].
 * Returns `true` if hoisted into the host, or `false` if no host is present.
 */
@Composable
fun LiquidGlassOverlayPortal(
    key: Any = remember { Any() },
    content: @Composable BoxScope.() -> Unit
): Boolean {
    val host = LocalLiquidGlassOverlayHost.current ?: return false
    SideEffect {
        host.upsert(key, content)
    }
    DisposableEffect(host, key) {
        onDispose {
            host.remove(key)
        }
    }
    return true
}

/**
 * Result of positioning a floating popup menu near an anchor rect inside a
 * viewport with safe-area insets.
 */
@Immutable
data class FloatingMenuPlacement(
    val offset: IntOffset,
    val transformOrigin: TransformOrigin,
    val opensBelow: Boolean,
    val alignsEnd: Boolean
)

/**
 * Ported from FlClash `prism_ui/lib/popup.dart` (`_PopupPositionDelegate`):
 * - Aligns horizontally to the anchor's end edge when the anchor sits on the
 *   right half of the viewport (typical trailing `...` or top-bar action icons),
 *   or start edge on the left half.
 * - Opens below the anchor when vertical room allows, otherwise flips above.
 * - Clamps strictly within [viewport] inset by [safeInsets] + [marginPx].
 * - Computes a [TransformOrigin] pointing at the anchor center relative to the
 *   placed menu card so the open/dismiss spring blooms directly out of the
 *   trigger button.
 */
fun computeFloatingMenuPlacement(
    anchor: Rect,
    menuSize: IntSize,
    viewportSize: IntSize,
    marginPx: Int,
    anchorGapPx: Int = 0,
    safeLeftPx: Int = 0,
    safeTopPx: Int = 0,
    safeRightPx: Int = 0,
    safeBottomPx: Int = 0
): FloatingMenuPlacement {
    val minX = (safeLeftPx + marginPx).coerceAtLeast(0)
    val maxX = (viewportSize.width - safeRightPx - marginPx - menuSize.width).coerceAtLeast(minX)
    val minY = (safeTopPx + marginPx).coerceAtLeast(0)
    val maxY = (viewportSize.height - safeBottomPx - marginPx - menuSize.height).coerceAtLeast(minY)

    val usableWidth = (viewportSize.width - safeLeftPx - safeRightPx).coerceAtLeast(1)
    val anchorCenterX = (anchor.left + anchor.right) * 0.5f
    val alignsEnd = anchorCenterX >= safeLeftPx + usableWidth * 0.5f

    val rawX = if (alignsEnd) {
        anchor.right.roundToInt() - menuSize.width
    } else {
        anchor.left.roundToInt()
    }
    val x = rawX.coerceIn(minX, maxX)

    val spaceBelow = (viewportSize.height - safeBottomPx - marginPx) - (anchor.bottom + anchorGapPx)
    val spaceAbove = (anchor.top - anchorGapPx) - (safeTopPx + marginPx)
    val opensBelow = when {
        spaceBelow >= menuSize.height -> true
        spaceAbove >= menuSize.height -> false
        else -> spaceBelow >= spaceAbove
    }

    val rawY = if (opensBelow) {
        (anchor.bottom + anchorGapPx).roundToInt()
    } else {
        (anchor.top - anchorGapPx).roundToInt() - menuSize.height
    }
    val y = rawY.coerceIn(minY, maxY)

    val pivotX = if (menuSize.width > 0) {
        ((anchorCenterX - x) / menuSize.width.toFloat()).coerceIn(0.08f, 0.92f)
    } else {
        if (alignsEnd) 0.9f else 0.1f
    }
    val anchorPivotY = if (opensBelow) anchor.top else anchor.bottom
    val pivotY = if (menuSize.height > 0) {
        ((anchorPivotY - y) / menuSize.height.toFloat()).coerceIn(0f, 1f)
    } else {
        if (opensBelow) 0f else 1f
    }

    return FloatingMenuPlacement(
        offset = IntOffset(x, y),
        transformOrigin = TransformOrigin(pivotX, pivotY),
        opensBelow = opensBelow,
        alignsEnd = alignsEnd
    )
}

/**
 * Exact FlClash `prism_ui` motion constants for floating popup menus and alerts.
 */
object FlClashMotionSpecs {
    /** FlClash `popup.dart`: `_openSpring` (mass = 1, stiffness = 400, ratio = 0.754). */
    val PopupOpenSpring = spring<Float>(
        dampingRatio = 0.754f,
        stiffness = 400f,
        visibilityThreshold = 0.001f
    )

    /** FlClash `popup.dart`: dismiss shrink scale (`_dismissScale = 0.8`). */
    const val PopupDismissScale = 0.80f
    const val PopupDismissDurationMs = 190
    val PopupDismissEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** FlClash `dialog.dart`: iOS 27 `UIAlertController` entry scale (`1.2 -> 1.0`, tuned gently for larger cards). */
    const val AlertEntryScale = 1.12f

    /** FlClash `dialog.dart`: critically damped presentation spring (~275–400ms settle). */
    val AlertEnterSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 380f,
        visibilityThreshold = 0.0005f
    )

    const val AlertDismissDurationMs = 195
    const val AlertDismissScale = 0.94f
    val AlertDismissEasing = CubicBezierEasing(0.32f, 0f, 0.67f, 0f)

    /** FlClash `popup.dart` / `button.dart`: `ElasticPress` swell spring. */
    val ElasticPressSpring = spring<Float>(
        dampingRatio = 0.60f,
        stiffness = 380f
    )

    const val SheetStiffness = 1000f / 3f

    /** FlClash `snap_sheet.dart`: UIKit critically damped sheet presentation spring (mass 3, stiffness 1000). */
    val SheetPresentationSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = SheetStiffness,
        visibilityThreshold = 0.0005f
    )

    const val SheetDismissDurationMs = 230
    val SheetDismissEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
}

/** FlClash `sheet.dart`: resting horizontal & bottom floating inset around a bottom sheet. */
const val SheetFloatInsetDp = 8f

/** FlClash `snap_sheet.dart`: IME height (dp) over which a floating sheet smoothly unfloats. */
const val SheetKeyboardUnfloatDp = 120f

/** FlClash `navigation_dock.dart` `ElasticPress` geometry constants. */
private const val ElasticPressGrowth = 0.25f
private const val ElasticPullLimitRatio = 7f / 32f
private const val ElasticPullStretch = 0.5f

/**
 * Pure FlClash `ElasticPress` transform values (scale + translation) matching
 * `prism_ui/lib/navigation_dock.dart` (`_RenderPressTransform._transform`).
 */
data class ElasticPressTransform(
    val scaleX: Float,
    val scaleY: Float,
    val translationX: Float,
    val translationY: Float
)

/**
 * Computes how far a pointer has pulled past a card's edges (`pullPastEdges = true`
 * in FlClash `popup.dart:2761`), mapped through UIKit's bounded [rubberBand] curve.
 * Stays strictly [Offset.Zero] while the pointer moves inside the card so row
 * selection remains calm, then stretches elastically when pulled past any edge.
 */
fun computeElasticEdgePull(
    pointerX: Float,
    pointerY: Float,
    widthPx: Float,
    heightPx: Float
): Offset {
    if (widthPx <= 0f || heightPx <= 0f) return Offset.Zero
    val overshootX = pointerX - pointerX.coerceIn(0f, widthPx)
    val overshootY = pointerY - pointerY.coerceIn(0f, heightPx)
    if (overshootX == 0f && overshootY == 0f) return Offset.Zero
    val limit = min(widthPx, heightPx) * ElasticPullLimitRatio
    val pullX = if (overshootX >= 0f) rubberBand(overshootX, limit) else -rubberBand(-overshootX, limit)
    val pullY = if (overshootY >= 0f) rubberBand(overshootY, limit) else -rubberBand(-overshootY, limit)
    return Offset(pullX, pullY)
}

/**
 * Converts FlClash `ElasticPress` `(lift, pullX, pullY)` spring states into
 * scale and translation around the card center.
 */
fun computeElasticPressTransform(
    widthPx: Float,
    heightPx: Float,
    lift: Float,
    pullX: Float,
    pullY: Float,
    maxGrowthPx: Float
): ElasticPressTransform {
    val safeW = max(widthPx, 1f)
    val safeH = max(heightPx, 1f)
    val longest = max(safeW, safeH)
    val growth = min(ElasticPressGrowth, maxGrowthPx / longest)
    val swell = 1f + lift * growth
    val scaleX = swell * (1f + abs(pullX) / safeW * ElasticPullStretch)
    val scaleY = swell * (1f + abs(pullY) / safeH * ElasticPullStretch)
    return ElasticPressTransform(
        scaleX = scaleX,
        scaleY = scaleY,
        translationX = pullX,
        translationY = pullY
    )
}

/**
 * Computes the worst-case root-space rect swept by a floating card under full
 * FlClash `ElasticPress(pullPastEdges = true)` swell + pull, plus [extraMarginPx].
 * Used as FlClash's `hold` rect (`liquid_glass_capture.dart`) so the blurred
 * backdrop slot is pre-blurred once and reused across every 120Hz drag frame.
 */
fun computeElasticHoldBoundsInRoot(
    restBoundsInRoot: Rect,
    maxGrowthPx: Float,
    extraMarginPx: Float = 0f
): Rect {
    if (restBoundsInRoot.width <= 0f || restBoundsInRoot.height <= 0f) return restBoundsInRoot
    val limit = min(restBoundsInRoot.width, restBoundsInRoot.height) * ElasticPullLimitRatio
    val pad = limit * (1f + ElasticPullStretch * 0.5f) + maxGrowthPx * 0.6f + extraMarginPx
    return restBoundsInRoot.inflate(pad)
}

/**
 * Computes the exact live root-space [Rect] of a floating card transformed by
 * an inner centered [ElasticPressTransform] and an outer [bloomScale] anchored
 * at [bloomOrigin]. Keeps [Modifier.liquidGlass] 1:1 world-locked to the real
 * backdrop pixels underneath with zero blur stretching or sliding during drag.
 */
fun computeTransformedCardBoundsInRoot(
    restBoundsInRoot: Rect,
    bloomScale: Float,
    bloomOrigin: TransformOrigin,
    elastic: ElasticPressTransform
): Rect {
    val w = restBoundsInRoot.width
    val h = restBoundsInRoot.height
    if (w <= 0f || h <= 0f) return restBoundsInRoot
    val halfW = w * 0.5f
    val halfH = h * 0.5f
    val left1 = halfW * (1f - elastic.scaleX) + elastic.translationX
    val right1 = halfW * (1f + elastic.scaleX) + elastic.translationX
    val top1 = halfH * (1f - elastic.scaleY) + elastic.translationY
    val bottom1 = halfH * (1f + elastic.scaleY) + elastic.translationY
    val pivotX = bloomOrigin.pivotFractionX * w
    val pivotY = bloomOrigin.pivotFractionY * h
    val left2 = pivotX + (left1 - pivotX) * bloomScale
    val right2 = pivotX + (right1 - pivotX) * bloomScale
    val top2 = pivotY + (top1 - pivotY) * bloomScale
    val bottom2 = pivotY + (bottom1 - pivotY) * bloomScale
    return Rect(
        left = restBoundsInRoot.left + left2,
        top = restBoundsInRoot.top + top2,
        right = restBoundsInRoot.left + right2,
        bottom = restBoundsInRoot.top + bottom2
    )
}

/**
 * Pure FlClash `snap_sheet.dart` float factor (`1f` = floating card with 4 rounded corners
 * and `8dp` inset, `0f` = full-bleed edge-to-edge sheet with zero side/bottom margin and
 * flat bottom corners). Smoothly driven by both upward expansion (`expandProgress`) and
 * soft-keyboard rise (`imeBottomPx / keyboardUnfloatPx`).
 */
fun computeSheetFloatFactor(
    expandProgress: Float,
    imeBottomPx: Float,
    keyboardUnfloatPx: Float
): Float {
    val reach = expandProgress.coerceIn(0f, 1f)
    val keyboardFactor = if (keyboardUnfloatPx > 0f) {
        (imeBottomPx / keyboardUnfloatPx).coerceIn(0f, 1f)
    } else {
        0f
    }
    return (1f - reach) * (1f - keyboardFactor)
}

/**
 * Pure FlClash `snap_sheet.dart` `scaleAt(float)` helper: creates symmetrical left/right
 * `floatInsetPx` floating margins via pure GPU scale without triggering content re-layout
 * or text re-wrapping during transitions.
 */
fun computeSheetFloatScale(
    sheetWidthPx: Float,
    floatInsetPx: Float,
    floatFactor: Float
): Float {
    if (sheetWidthPx <= 0f) return 1f
    val f = floatFactor.coerceIn(0f, 1f)
    return (1f - 2f * floatInsetPx * f / sheetWidthPx).coerceIn(0.88f, 1f)
}

/**
 * Pure FlClash `floatingSheetRadius` (`prism_ui/lib/sheet.dart`) corner helper:
 * - Top corners stay rounded at [baseCornerDp].
 * - Without the soft keyboard (`imeFactor = 0f`), unfloating expands/morphs the
 *   bottom corners from [baseCornerDp] toward [expandedBottomCornerDp] (matching
 *   the device's rounded display corners rather than flattening to square).
 * - Only as the IME rises (`imeFactor: 0f -> 1f`) does the visible bottom edge
 *   resting flush atop the keyboard flatten smoothly to `0dp` (in FlClash the
 *   rounded foot stays hidden behind the keyboard).
 */
fun computeSheetCornerRadii(
    baseCornerDp: Float,
    floatFactor: Float,
    imeFactor: Float = 0f,
    expandedBottomCornerDp: Float = baseCornerDp
): Pair<Float, Float> {
    val top = baseCornerDp.coerceAtLeast(0f)
    val f = floatFactor.coerceIn(0f, 1f)
    val ime = imeFactor.coerceIn(0f, 1f)
    val expandedFoot = expandedBottomCornerDp.coerceAtLeast(0f)
    val unmaskedBottom = expandedFoot + (top - expandedFoot) * f
    val rawBottom = unmaskedBottom * (1f - ime)
    val bottom = if (rawBottom < 0.5f) 0f else rawBottom
    return top to bottom
}

private const val SheetProjectionSeconds = 0.099f

/** Discard throws away from the chosen stop and prevent the spring from crossing it. */
fun sheetSettleVelocity(distance: Float, velocity: Float): Float {
    if (distance * velocity <= 0f) return 0f
    val limit = sqrt(FlClashMotionSpecs.SheetStiffness) * abs(distance)
    return velocity.coerceIn(-limit, limit)
}

/**
 * Pure release decision for upward sheet expansion (snaps to expanded `1f` vs floating `0f`)
 * matching FlClash `snap_sheet.dart` (`_dragEnd`): projects the release position along
 * UIKit's fast deceleration horizon (`0.099s`) and picks whichever detent is closer, so a
 * small, gentle swipe up never rockets a sheet to full height across high-DPI displays.
 */
fun shouldExpandSheetDrag(
    expandProgress: Float,
    velocityY: Float,
    expandTravelPx: Float
): Boolean {
    val clamped = expandProgress.coerceIn(0f, 1f)
    val travel = expandTravelPx.coerceAtLeast(1f)
    val projected = clamped - velocityY * SheetProjectionSeconds / travel
    return projected >= 0.5f
}

/**
 * As in FlClash's snap_sheet.dart, the midpoint between floating and hidden
 * decides dismissal. Only travel below the floating stop counts here.
 * When coming from full width, limit momentum to the distance already pulled
 * below that stop so a short flick cannot skip straight through it.
 */
fun shouldDismissSheetDrag(
    dragOffsetPx: Float,
    velocityY: Float,
    dismissExtentPx: Float,
    startedExpanded: Boolean
): Boolean {
    if (dragOffsetPx <= 0f || dismissExtentPx <= 0f) return false
    val projection = velocityY * SheetProjectionSeconds
    val throwPx = if (startedExpanded) min(projection, dragOffsetPx) else projection
    return dragOffsetPx + throwPx >= dismissExtentPx * 0.5f
}

/** Map a single open/close progress value to the two independent visual factors. */
fun computePopupMotionFrame(
    progress: Float,
    dismissing: Boolean,
    dismissStartProgress: Float = 1f
): Pair<Float, Float> {
    val opened = if (dismissing) dismissStartProgress else progress
    val visibility = if (dismissing && opened > 0f) progress / opened else 1f
    return computePopupMotionFrame(opened, visibility)
}

/** Keep the entrance overshoot independent of the reversible shrink and fade. */
fun computePopupMotionFrame(opened: Float, visibility: Float): Pair<Float, Float> {
    val scale = 0.24f + 0.76f * opened
    val alpha = (opened * 2.2f).coerceIn(0f, 1f)
    val remaining = visibility.coerceIn(0f, 1f)
    val shrink = FlClashMotionSpecs.PopupDismissScale +
        (1f - FlClashMotionSpecs.PopupDismissScale) * remaining
    return scale * shrink to alpha * remaining
}

/**
 * Pure interpolation helper for FlClash's iOS 27 alert/dialog entry & exit.
 * - Opening (`dismissing == false`): scales from `AlertEntryScale -> 1.0f`
 *   while fading `0 -> 1`.
 * - Dismissing (`dismissing == true`): eases gently to `AlertDismissScale`
 *   while fading `1 -> 0`.
 */
fun computeDialogMotionFrame(progress: Float, dismissing: Boolean): Pair<Float, Float> {
    val t = progress.coerceIn(0f, 1f)
    if (dismissing) {
        val scale = FlClashMotionSpecs.AlertDismissScale +
            (1f - FlClashMotionSpecs.AlertDismissScale) * t
        return scale to t
    }
    val scale = FlClashMotionSpecs.AlertEntryScale +
        (1f - FlClashMotionSpecs.AlertEntryScale) * t
    return scale to t
}

/**
 * Floating Liquid Glass card surface used by both FlClash-style popup menus
 * and floating dialogs, with graceful non-glass fallback and crisp specular rim.
 */
@Composable
fun LiquidGlassFloatingCard(
    backdrop: LiquidGlassBackdropState?,
    style: LiquidGlassStyle,
    rim: LiquidGlassRim,
    shadows: List<LiquidGlassShadow>,
    shape: Shape,
    isDark: Boolean,
    fallbackColor: Color,
    glassOverlayTint: Color = Color.Transparent,
    elasticPressScale: Float = 1.015f,
    repositionKey: Any? = null,
    freezeTransformCapture: Boolean = false,
    fixedCaptureBoundsInRoot: Rect? = null,
    holdBoundsInRoot: Rect? = null,
    liveBoundsInRootProvider: (() -> Rect)? = null,
    glassCaptureActive: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val glassEnabled = LocalLiquidGlassConfig.current.enabled && backdrop != null
    val internalElasticEnabled = elasticPressScale > 1.0001f
    var pressed by remember { mutableStateOf(false) }
    val pressScale = if (internalElasticEnabled) {
        animateFloatAsState(
            targetValue = if (pressed) elasticPressScale else 1f,
            animationSpec = FlClashMotionSpecs.ElasticPressSpring,
            label = "FloatingCardElasticPress"
        ).value
    } else {
        1f
    }

    val borderColor = if (isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }

    Box(
        modifier = modifier
            .then(
                if (internalElasticEnabled) {
                    Modifier
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale
                        }
                        .pointerInput(elasticPressScale) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                pressed = true
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.none { it.pressed }) break
                                }
                                pressed = false
                            }
                        }
                } else {
                    Modifier
                }
            )
            .then(
                if (glassEnabled) {
                    Modifier
                        .liquidGlass(
                            backdrop = backdrop,
                            style = style,
                            shape = shape,
                            rim = rim,
                            shadows = shadows,
                            enabledOverride = if (glassCaptureActive) null else false,
                            repositionKey = when {
                                internalElasticEnabled -> Pair(repositionKey, pressScale)
                                else -> repositionKey
                            },
                            freezeTransformCapture = freezeTransformCapture,
                            fixedCaptureBoundsInRoot = fixedCaptureBoundsInRoot,
                            holdBoundsInRoot = holdBoundsInRoot,
                            liveBoundsInRootProvider = liveBoundsInRootProvider
                        )
                        .drawWithCache {
                            val outline = shape.createOutline(size, layoutDirection, this)
                            val path = Path().apply { addOutline(outline) }
                            val shine = rim.shine
                            val shineBrush = Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = shine),
                                    Color.White.copy(alpha = shine * 0.22f),
                                    Color.White.copy(alpha = shine * 0.42f)
                                ),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height)
                            )
                            val shineStroke = Stroke(width = 1.25.dp.toPx())
                            val sideColor = Color.Black.copy(alpha = rim.side * 0.18f)
                            val sideStroke = Stroke(width = 0.6.dp.toPx())
                            onDrawWithContent {
                                drawContent()
                                drawPath(path = path, brush = shineBrush, style = shineStroke)
                                drawPath(path = path, color = sideColor, style = sideStroke)
                            }
                        }
                        .clip(shape)
                        .then(
                            if (glassOverlayTint.alpha > 0f) {
                                Modifier.background(glassOverlayTint)
                            } else {
                                Modifier
                            }
                        )
                } else {
                    Modifier
                        .graphicsLayer {
                            this.shape = shape
                            shadowElevation = (if (isDark) 24.dp else 18.dp).toPx()
                            ambientShadowColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.18f)
                            spotShadowColor = Color.Black.copy(alpha = if (isDark) 0.50f else 0.20f)
                            clip = true
                        }
                        .background(fallbackColor, shape)
                        .border(width = 0.67.dp, color = borderColor, shape = shape)
                }
            ),
        content = content
    )
}
