package yos.music.liquidglass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Convenience container that pairs [Modifier.liquidGlass] with prism_ui's
 * interactive touch-following press glow (120ms glow-in, 360ms radial fade-out).
 */
@Composable
fun LiquidGlassBox(
    backdrop: LiquidGlassBackdropState?,
    style: LiquidGlassStyle,
    modifier: Modifier = Modifier,
    shape: Shape = SmoothPillShape,
    rim: LiquidGlassRim? = null,
    shadows: List<LiquidGlassShadow> = emptyList(),
    pressGlow: Boolean = true,
    fastTransition: Boolean = false,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    var touchPosition by remember { mutableStateOf<Offset?>(null) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val pressFraction by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(durationMillis = if (pressed) 120 else 360),
        label = "LiquidGlassPressGlow"
    )

    // Changes in pill size only matter when the touch glow is visible.
    val glow = if (!pressGlow || pressFraction <= 0.001f || boxSize.height <= 0) {
        LiquidGlassGlow.None
    } else {
        remember(pressFraction, pressed, touchPosition, boxSize) {
            val center = touchPosition ?: Offset(boxSize.width * 0.5f, boxSize.height * 0.5f)
            val baseReach = boxSize.height / sqrt(2f)
            val fadingExpansion = if (!pressed) 1f + 3f * (1f - pressFraction) else 1f
            LiquidGlassGlow(
                center = center,
                reach = baseReach * fadingExpansion,
                strength = pressFraction * 0.16f
            )
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged { boxSize = it }
            .graphicsLayer()
            .then(
                if (pressGlow) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            touchPosition = down.position
                            pressed = true
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val active = event.changes.firstOrNull { it.pressed }
                                if (active != null) {
                                    touchPosition = active.position
                                } else {
                                    break
                                }
                            }
                            pressed = false
                        }
                    }
                } else {
                    Modifier
                }
            )
            .liquidGlass(
                backdrop = backdrop,
                style = style,
                shape = shape,
                rim = rim,
                glow = glow,
                shadows = shadows,
                fastTransition = fastTransition
            ),
        contentAlignment = contentAlignment,
        content = content
    )
}

/**
 * Circular floating Liquid Glass toolbar / action button ported from
 * prism_ui `TonalButtonTheme(glass: true)` + `ElasticPress`:
 * - Refracts live backdrop content via [LiquidGlassStyle.regular] (or [LiquidGlassStyle.tinted])
 * - Answers presses with an iOS 26 elastic spring swell + luminous touch glow (no grey ink ripple)
 */
@Composable
fun LiquidGlassIconButton(
    onClick: () -> Unit,
    backdrop: LiquidGlassBackdropState?,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 40.dp,
    surfaceContainer: Color = Color(0xFF18181A),
    accentColor: Color? = null,
    styleOverride: LiquidGlassStyle? = null,
    shadowsOverride: List<LiquidGlassShadow>? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val motionPaused = LocalLiquidGlassMotionPaused.current
    val scaleAnim = remember { Animatable(1f) }
    val glowAnim = remember { Animatable(0f) }
    var isPressed by remember { mutableStateOf(false) }
    var touchOffset by remember { mutableStateOf<Offset?>(null) }
    var btnSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(interactionSource, enabled) {
        if (!enabled) {
            isPressed = false
            scaleAnim.snapTo(1f)
            glowAnim.snapTo(0f)
            return@LaunchedEffect
        }
        val pressSpring = spring<Float>(dampingRatio = 0.56f, stiffness = 380f)
        interactionSource.interactions.filterIsInstance<PressInteraction>().collectLatest { press ->
            if (press is PressInteraction.Press) {
                isPressed = true
                coroutineScope {
                    launch { scaleAnim.animateTo(1.09f, pressSpring) }
                    launch { glowAnim.animateTo(1f, tween(durationMillis = 100)) }
                }
            } else {
                isPressed = false
                if (motionPaused.value) {
                    scaleAnim.snapTo(1f)
                    glowAnim.snapTo(0f)
                } else {
                    coroutineScope {
                        val scaleJob = launch { scaleAnim.animateTo(1f, pressSpring) }
                        val glowJob = launch { glowAnim.animateTo(0f, tween(durationMillis = 340)) }
                        val watchJob = launch {
                            snapshotFlow { motionPaused.value }.first { it }
                            scaleJob.cancel()
                            glowJob.cancel()
                        }
                        scaleJob.join()
                        glowJob.join()
                        watchJob.cancel()
                    }
                    if (scaleAnim.value != 1f) scaleAnim.snapTo(1f)
                    if (glowAnim.value != 0f) glowAnim.snapTo(0f)
                }
            }
        }
    }

    val resolvedStyle = styleOverride ?: remember(isDark, surfaceContainer, accentColor) {
        if (accentColor != null) {
            LiquidGlassStyle.tinted(isDark, accentColor)
        } else {
            LiquidGlassStyle.regular(isDark, surfaceContainer)
        }
    }
    val resolvedShadows = shadowsOverride ?: remember(isDark) {
        LiquidGlassShadow.barButtonShadows(isDark)
    }

    val glowFraction = glowAnim.value
    val glow = remember(glowFraction, isPressed, touchOffset, btnSize) {
        if (glowFraction <= 0.001f || btnSize.height <= 0) {
            LiquidGlassGlow.None
        } else {
            val center = touchOffset ?: Offset(btnSize.width * 0.5f, btnSize.height * 0.5f)
            val baseReach = btnSize.height / sqrt(2f)
            val expansion = if (!isPressed) 1f + 2.5f * (1f - glowFraction) else 1f
            LiquidGlassGlow(
                center = center,
                reach = baseReach * expansion,
                strength = glowFraction * 0.22f
            )
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .onSizeChanged { btnSize = it }
            .graphicsLayer {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    touchOffset = down.position
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val active = event.changes.firstOrNull { it.pressed }
                        if (active != null) {
                            touchOffset = active.position
                        } else {
                            break
                        }
                    }
                }
            }
            .liquidGlass(
                backdrop = backdrop,
                style = resolvedStyle,
                shape = CircleShape,
                glow = glow,
                shadows = resolvedShadows
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * Capsule-shaped Liquid Glass action button (regular or primary-tinted, matching
 * prism_ui `FilledButton` under `TonalButtonTheme(glass: true)` + `ElasticPress`).
 */
@Composable
fun LiquidGlassPillButton(
    onClick: () -> Unit,
    backdrop: LiquidGlassBackdropState?,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 38.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    surfaceContainer: Color = Color(0xFF18181A),
    tintColor: Color? = null,
    styleOverride: LiquidGlassStyle? = null,
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val motionPaused = LocalLiquidGlassMotionPaused.current
    val scaleAnim = remember { Animatable(1f) }
    val glowAnim = remember { Animatable(0f) }
    var isPressed by remember { mutableStateOf(false) }
    var touchOffset by remember { mutableStateOf<Offset?>(null) }
    var btnSize by remember { mutableStateOf(IntSize.Zero) }
    val pillShape = SmoothPillShape

    LaunchedEffect(interactionSource, enabled) {
        if (!enabled) {
            isPressed = false
            scaleAnim.snapTo(1f)
            glowAnim.snapTo(0f)
            return@LaunchedEffect
        }
        val pressSpring = spring<Float>(dampingRatio = 0.58f, stiffness = 380f)
        interactionSource.interactions.filterIsInstance<PressInteraction>().collectLatest { press ->
            if (press is PressInteraction.Press) {
                isPressed = true
                coroutineScope {
                    launch { scaleAnim.animateTo(1.06f, pressSpring) }
                    launch { glowAnim.animateTo(1f, tween(durationMillis = 100)) }
                }
            } else {
                isPressed = false
                if (motionPaused.value) {
                    scaleAnim.snapTo(1f)
                    glowAnim.snapTo(0f)
                } else {
                    coroutineScope {
                        val scaleJob = launch { scaleAnim.animateTo(1f, pressSpring) }
                        val glowJob = launch { glowAnim.animateTo(0f, tween(durationMillis = 340)) }
                        val watchJob = launch {
                            snapshotFlow { motionPaused.value }.first { it }
                            scaleJob.cancel()
                            glowJob.cancel()
                        }
                        scaleJob.join()
                        glowJob.join()
                        watchJob.cancel()
                    }
                    if (scaleAnim.value != 1f) scaleAnim.snapTo(1f)
                    if (glowAnim.value != 0f) glowAnim.snapTo(0f)
                }
            }
        }
    }

    val resolvedStyle = styleOverride ?: remember(isDark, surfaceContainer, tintColor) {
        if (tintColor != null) {
            LiquidGlassStyle.tinted(isDark, tintColor)
        } else {
            LiquidGlassStyle.regular(isDark, surfaceContainer)
        }
    }
    val shadows = remember(isDark) { LiquidGlassShadow.barButtonShadows(isDark) }

    val glowFraction = glowAnim.value
    val glow = remember(glowFraction, isPressed, touchOffset, btnSize) {
        if (glowFraction <= 0.001f || btnSize.height <= 0) {
            LiquidGlassGlow.None
        } else {
            val center = touchOffset ?: Offset(btnSize.width * 0.5f, btnSize.height * 0.5f)
            val baseReach = btnSize.height / sqrt(2f)
            val expansion = if (!isPressed) 1f + 2.5f * (1f - glowFraction) else 1f
            LiquidGlassGlow(
                center = center,
                reach = baseReach * expansion,
                strength = glowFraction * 0.20f
            )
        }
    }

    Row(
        modifier = modifier
            .defaultMinSize(minWidth = height)
            .height(height)
            .onSizeChanged { btnSize = it }
            .graphicsLayer {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    touchOffset = down.position
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val active = event.changes.firstOrNull { it.pressed }
                        if (active != null) {
                            touchOffset = active.position
                        } else {
                            break
                        }
                    }
                }
            }
            .liquidGlass(
                backdrop = backdrop,
                style = resolvedStyle,
                shape = pillShape,
                glow = glow,
                shadows = shadows
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .alpha(if (enabled) 1f else 0.45f)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Floating iOS 26/27-style Liquid Glass Navigation Dock ported 1:1 from
 * FlClash / prism_ui `FloatingNavigationBar` (`navigation_dock.dart` + `lens_content.dart`):
 *
 * - **Resting Active State (`_Lens`)**: Clean borderless sunk selection platter
 *   (`dockRestingPlatterColor(isDark)`) inset by [barPadding], overlapping center by [barPadding],
 *   with active tab icon & label geometrically tinted in [activeColor].
 * - **Lifted & Animated State (`_GlassLens` + `LensContent`)**:
 *   - Pressing immediately swells the whole dock bar (`_PressTransform`), lights a radial touch
 *     glow (`wash = 0.7`), lifts the selection platter into a raised convex liquid glass lens
 *     ([LiquidGlassStyle.lens] refracting the Level-1 frosted dock surface — never punching a
 *     raw clear hole into page scroll content!), and begins traveling toward the pressed tab.
 *   - Quick taps keep rising all the way to full lift (`>= 0.975`) and hold lift until the lens
 *     arrives within `0.04` of its target destination before gently settling back into the platter.
 *   - Dragging follows the finger via a retargetable continuous spring (`stiffness = 1024, ratio = 0.9`)
 *     with rubber-band overdrag (`0.35`), bar pull-stretch, flick projection (`100ms`), and
 *     velocity/braking-driven jelly elongation & arrival squash.
 *   - Tab items split geometrically across the live lens capsule (`PathFillType.EvenOdd` outside
 *     at `1.0x` inactive color vs inside at `1 + 0.16 * lift` magnified [activeColor] bent through
 *     [LiquidGlassStyle.lensContent] in Ultra mode).
 */
@Composable
fun LiquidGlassDock(
    itemCount: Int,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: LiquidGlassBackdropState?,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    dockHeight: Dp = 62.dp,
    collapse: Float = 0f,
    barPadding: Dp = 4.dp,
    cornerRadius: Dp = Dp.Unspecified,
    surfaceContainer: Color = Color(0xFF18181A),
    activeColor: Color = if (isDark) Color(0xFFE64366) else Color(0xFFF54047),
    fastTransition: Boolean = false,
    itemContent: @Composable BoxScope.(index: Int, selected: Boolean) -> Unit
) {
    if (itemCount <= 0) return

    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val glassConfig = LocalLiquidGlassConfig.current
    val safeSelected = selectedIndex.coerceIn(0, itemCount - 1)
    val lastIndex = itemCount - 1
    val currentSelected by rememberUpdatedState(safeSelected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val isPill = cornerRadius == Dp.Unspecified
    val outerCornerDp = if (isPill) Dp.Unspecified else cornerRadius.coerceAtMost(dockHeight * 0.5f)
    val innerCornerDp = if (isPill) Dp.Unspecified else (outerCornerDp - barPadding).coerceAtLeast(0.dp)
    val baseInnerHeightDp = (dockHeight - barPadding * 2f).coerceAtLeast(0.dp)
    val dockShape = remember(outerCornerDp) {
        if (outerCornerDp == Dp.Unspecified) {
            SmoothPillShape
        } else {
            SmoothRoundedCornerShape(cornerRadius = outerCornerDp)
        }
    }
    val dockStyle = remember(isDark, surfaceContainer) {
        LiquidGlassStyle.pill(isDark, surfaceContainer)
    }
    val dockShadows = remember(isDark) { LiquidGlassShadow.dockShadows(isDark) }
    val baseLensStyle = remember(isDark) { LiquidGlassStyle.lens(isDark) }
    val baseLensContentStyle = remember(isDark) { LiquidGlassStyle.lensContent(isDark) }
    val platter = remember(isDark, activeColor) { dockRestingPlatterColor(isDark, activeColor) }
    val restingPlatter = platter.copy(alpha = platter.alpha * (1f - collapse))
    val compact = collapse > 0.01f
    val fallbackColor = if (isDark) surfaceContainer else Color.White
    val contentGroundColor = if (isDark) surfaceContainer else Color.White
    val restBoundsHolder = remember { DockBoundsHolder() }

    val controller = remember { DockMotionController(safeSelected.toFloat()) }

    // External programmatic tab switch (when user is not actively pressing the dock)
    val collapsed = collapse >= 1f
    LaunchedEffect(safeSelected, collapsed) {
        controller.onExternalSelectedChanged(safeSelected, collapsed)
    }

    // Single VSYNC frame ticker driving all active analytical springs synchronously.
    // Using a conflated wake channel prevents 120Hz pointer moves from recomposing
    // LiquidGlassDock or restarting LaunchedEffect (which would reset lastNanos).
    LaunchedEffect(controller) {
        while (true) {
            if (!controller.hasActiveSprings) {
                controller.awaitWake()
            }
            var lastNanos = 0L
            while (controller.hasActiveSprings) {
                withFrameNanos { frameNanos ->
                    val dt = if (lastNanos == 0L) {
                        1f / 120f
                    } else {
                        ((frameNanos - lastNanos) * 1e-9f).coerceIn(1e-4f, 0.05f)
                    }
                    lastNanos = frameNanos
                    controller.stepFrame(dt)
                }
            }
        }
    }

    // Only flips twice per gesture (false -> true on lift, true -> false on settle),
    // matching FlClash `_noteLift` so dragging at 120Hz causes ZERO recompositions!
    val lensed = glassConfig.enabled && controller.isLifted
    val ultraLensContent = glassConfig.enabled && glassConfig.quality == LiquidGlassQuality.ULTRA

    // Untransformed pointer hit-testing + resting bounds capture sit OUTSIDE `.graphicsLayer`
    // (matching FlClash `_RenderPressTransform`, which never feeds stretch/swell back into localPosition).
    Box(
        modifier = modifier
            .height(dockHeight)
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    val newBounds = coords.unclippedBoundsInRoot()
                    if (newBounds != restBoundsHolder.boundsInRoot) {
                        restBoundsHolder.boundsInRoot = newBounds
                    }
                }
            }
            .pointerInput(itemCount, barPadding, compact) {
                if (compact) return@pointerInput
                val padPx = barPadding.toPx()
                awaitEachGesture {
                    val innerSpanPx = (size.width - padPx * 2f).coerceAtLeast(1f)
                    val layout = DockEvenLayout(innerSpanPx, itemCount, padPx)

                    val down = awaitFirstDown(requireUnconsumed = false)
                    val tracker = VelocityTracker().apply {
                        addPosition(down.uptimeMillis, down.position)
                    }
                    controller.onPointerDown(
                        localPos = down.position,
                        padPx = padPx,
                        layout = layout
                    )

                    var pointerUp = false
                    var cancelled = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                            ?: break
                        if (!change.pressed) {
                            tracker.addPosition(change.uptimeMillis, change.position)
                            pointerUp = !change.isConsumed || controller.dragging
                            break
                        }
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!controller.dragging &&
                            (change.position.y < -size.height * 1.2f || change.position.y > size.height * 2.2f)
                        ) {
                            cancelled = true
                        }
                        val indexCrossed = controller.onPointerMove(
                            localPos = change.position,
                            barWidthPx = size.width.toFloat(),
                            barHeightPx = size.height.toFloat(),
                            padPx = padPx,
                            touchSlopPx = viewConfiguration.touchSlop,
                            layout = layout
                        )
                        if (controller.dragging) {
                            change.consume()
                        }
                        if (indexCrossed) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }

                    val commit = pointerUp && !cancelled
                    val velocityX = if (commit && controller.dragging) {
                        tracker.calculateVelocity().x
                    } else {
                        0f
                    }
                    val (committedIndex, flungNewTab) = controller.onPointerEnd(
                        commit = commit,
                        velocityX = velocityX,
                        selectedIndex = currentSelected,
                        lastIndex = lastIndex,
                        layout = layout
                    )
                    if (flungNewTab) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    if (commit && committedIndex != null) {
                        currentOnSelect(committedIndex)
                    }
                }
            }
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val swellValue = controller.swell.value
                    val stretchPx = controller.stretch.value
                    val longest = max(size.width, size.height).coerceAtLeast(1f)
                    val maxGrowth = min(DOCK_PRESS_GROWTH, DOCK_MAX_PRESS_GROWTH_DP.toPx() / longest)
                    val barSwell = 1f + swellValue * maxGrowth
                    val sx = barSwell * (1f + abs(stretchPx) / max(size.width, 1f) * DOCK_PULL_STRETCH)
                    val sy = barSwell
                    scaleX = sx
                    scaleY = sy
                    translationX = stretchPx
                    transformOrigin = TransformOrigin.Center
                }
                .liquidGlassOutsideShadows(
                    shape = dockShape,
                    shadows = dockShadows,
                    allowScaleReuse = fastTransition
                )
        ) {
            val barWidthPx = with(density) { maxWidth.toPx() }
            val barHeightPx = with(density) { maxHeight.toPx() }
            val padPx = with(density) { barPadding.toPx() }
            val lensGrowthPx = with(density) { DOCK_LENS_GROWTH_DP.toPx() }
            val innerSpanPx = (barWidthPx - padPx * 2f).coerceAtLeast(1f)
            val innerHeightPx = (barHeightPx - padPx * 2f).coerceAtLeast(1f)
            val baseInnerRadiusPx = if (innerCornerDp == Dp.Unspecified) -1f else with(density) { innerCornerDp.toPx() }
            val layout = remember(innerSpanPx, itemCount, padPx, safeSelected, collapse) {
                DockEvenLayout(innerSpanPx, itemCount, padPx, safeSelected, collapse)
            }
            val insetDp = with(density) { layout.insetPx.toDp() }

            // Layers 0 + 1 + 2: Unified zero-flicker draw-phase renderer for frosted dock pill,
            // resting platter (`_Lens`), flat offscreen Level-1 GPU bake, and raised convex `_GlassLens`.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .dockGlassRenderer(
                        appBackdrop = backdrop,
                        restBoundsProvider = { restBoundsHolder.boundsInRoot },
                        frameProvider = { barSize ->
                            val swellValue = controller.swell.value
                            val stretchPx = controller.stretch.value
                            val longest = max(barSize.width, barSize.height).coerceAtLeast(1f)
                            val maxGrowth = min(DOCK_PRESS_GROWTH, DOCK_MAX_PRESS_GROWTH_DP.toPx() / longest)
                            val barSwell = 1f + swellValue * maxGrowth
                            val sx = barSwell * (1f + abs(stretchPx) / max(barSize.width, 1f) * DOCK_PULL_STRETCH)
                            val sy = barSwell

                            val lensPos = controller.lens.value
                            val liftRaw = controller.lift.value
                            val liftClamped = liftRaw.coerceIn(0f, 1f)
                            val liftSeen = if (liftRaw > DOCK_UNSEEN_LIFT) min(liftRaw, 1f) else 0f
                            val jellyValue = controller.jelly.value

                            val lensRectInInner = layout.lensRect(
                                position = lensPos,
                                stretch = jellyValue,
                                innerHeightPx = innerHeightPx,
                                lift = liftRaw.coerceAtLeast(0f),
                                lensGrowthPx = lensGrowthPx
                            )
                            val lensRectInDock = lensRectInInner.translate(translateX = padPx, translateY = padPx)

                            val glowValue = controller.glow.value
                            val glowSpreadValue = controller.glowSpread.value
                            val dockGlow = if (glowValue > 0.002f) {
                                val baseReachPx = DOCK_GLOW_REACH_DP.toPx()
                                LiquidGlassGlow(
                                    center = controller.glowAt,
                                    reach = baseReachPx * (1f + DOCK_GLOW_GROWTH * glowSpreadValue),
                                    strength = DOCK_GLOW_PEAK * glowValue * glowValue,
                                    wash = DOCK_GLOW_WASH
                                )
                            } else {
                                LiquidGlassGlow.None
                            }

                            DockGlassFrame(
                                barSwellX = sx,
                                barSwellY = sy,
                                barTranslateX = stretchPx,
                                lensRectInDock = lensRectInDock,
                                liftClamped = liftClamped,
                                liftSeen = liftSeen,
                                glow = dockGlow
                            )
                        },
                        dockStyle = dockStyle,
                        baseLensStyle = baseLensStyle,
                        restingPlatter = restingPlatter,
                        fallbackColor = fallbackColor,
                        isDark = isDark,
                        dockCornerRadius = outerCornerDp,
                        lensCornerRadius = innerCornerDp,
                        baseInnerHeight = baseInnerHeightDp,
                        fastCollapse = fastTransition
                    )
            )

            // Layer 3: Tab destinations — matches FlClash `items(lensed ? outside : both)` +
            // `LensContent(items(inside))` with zero double-tab ghosting and draw-phase spring reads.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(barPadding)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = insetDp)
                ) {
                    for (index in 0 until itemCount) {
                        val cellStartPx = layout.cellStart(index)
                        val isTabSelected = index == safeSelected
                        Box(
                            modifier = Modifier
                                .width(with(density) { layout.cellWidth(index).toDp() })
                                .fillMaxHeight()
                                .semantics(mergeDescendants = true) {
                                    role = Role.Tab
                                    selected = isTabSelected
                                }
                                .dockItemLensTint(
                                    part = if (lensed) DockLensPart.OUTSIDE else DockLensPart.BOTH,
                                    cellStartPx = cellStartPx,
                                    barPaddingPx = padPx,
                                    baseInnerHeightPx = innerHeightPx,
                                    baseInnerRadiusPx = baseInnerRadiusPx,
                                    lensRectProvider = {
                                        layout.lensRect(
                                            position = controller.lens.value,
                                            stretch = controller.jelly.value,
                                            innerHeightPx = innerHeightPx,
                                            lift = controller.lift.value.coerceAtLeast(0f),
                                            lensGrowthPx = lensGrowthPx
                                        )
                                    },
                                    magnifyScaleProvider = {
                                        1f + DOCK_LENS_MAGNIFY * controller.lift.value.coerceIn(0f, 1f)
                                    },
                                    activeTintColorProvider = {
                                        resolveLitActiveColor(
                                            activeColor = activeColor,
                                            brightness = baseLensContentStyle.brightness,
                                            liftSeen = if (ultraLensContent) 0f else controller.liftSeenValue()
                                        )
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            itemContent(index, isTabSelected)
                        }
                    }
                }

                if (lensed) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .dockLensContentPass(
                                lensRectProvider = {
                                    layout.lensRect(
                                        position = controller.lens.value,
                                        stretch = controller.jelly.value,
                                        innerHeightPx = innerHeightPx,
                                        lift = controller.lift.value.coerceAtLeast(0f),
                                        lensGrowthPx = lensGrowthPx
                                    )
                                },
                                liftSeenProvider = { controller.liftSeenValue() },
                                baseContentStyle = baseLensContentStyle,
                                groundColor = contentGroundColor,
                                baseInnerHeight = baseInnerHeightDp,
                                baseLensCornerRadius = innerCornerDp
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = insetDp)
                        ) {
                            for (index in 0 until itemCount) {
                                val cellStartPx = layout.cellStart(index)
                                val isTabSelected = index == safeSelected
                                Box(
                                    modifier = Modifier
                                        .width(with(density) { layout.cellWidth(index).toDp() })
                                        .fillMaxHeight()
                                        .dockItemLensTint(
                                            part = DockLensPart.INSIDE,
                                            cellStartPx = cellStartPx,
                                            barPaddingPx = padPx,
                                            baseInnerHeightPx = innerHeightPx,
                                            baseInnerRadiusPx = baseInnerRadiusPx,
                                            lensRectProvider = {
                                                layout.lensRect(
                                                    position = controller.lens.value,
                                                    stretch = controller.jelly.value,
                                                    innerHeightPx = innerHeightPx,
                                                    lift = controller.lift.value.coerceAtLeast(0f),
                                                    lensGrowthPx = lensGrowthPx
                                                )
                                            },
                                            magnifyScaleProvider = {
                                                1f + DOCK_LENS_MAGNIFY * controller.lift.value.coerceIn(0f, 1f)
                                            },
                                            activeTintColorProvider = {
                                                resolveLitActiveColor(
                                                    activeColor = activeColor,
                                                    brightness = baseLensContentStyle.brightness,
                                                    liftSeen = if (ultraLensContent) 0f else controller.liftSeenValue()
                                                )
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    itemContent(index, isTabSelected)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveLitActiveColor(
    activeColor: Color,
    brightness: Float,
    liftSeen: Float
): Color {
    val preLight = 1f + (brightness - 1f) * liftSeen
    if (abs(preLight - 1f) < 0.001f) {
        return activeColor
    }
    return Color(
        red = min(activeColor.red * preLight, 1f),
        green = min(activeColor.green * preLight, 1f),
        blue = min(activeColor.blue * preLight, 1f),
        alpha = activeColor.alpha
    )
}

@Stable
private class DockBoundsHolder {
    var boundsInRoot by mutableStateOf(Rect.Zero)
}

// ============================================================================
// FlClash / prism_ui NavigationDock Physics, Layout & Dual-Clip Lens Helpers
// ============================================================================

private const val DOCK_UNSEEN_LIFT = 1f / 255f
private const val DOCK_PRESS_GROWTH = 1f / 8f
private val DOCK_MAX_PRESS_GROWTH_DP = 16.dp
private val DOCK_LENS_GROWTH_DP = 8.dp
private const val DOCK_LENS_MAGNIFY = 0.16f
private const val DOCK_LIFT_SNAP = 0.85f
private const val DOCK_LIFT_RELEASE = 0.12f
private const val DOCK_JELLY_SPEED = 3f
private const val DOCK_JELLY_STRETCH = 0.20f
private const val DOCK_JELLY_BRAKE = 25f
private const val DOCK_JELLY_SQUASH = 0.15f
private const val DOCK_JELLY_ASPECT = 1.4f
private const val DOCK_JELLY_REST = 3e-3f
private val DOCK_GLOW_REACH_DP = 28.dp
private const val DOCK_GLOW_GROWTH = 3f
private const val DOCK_GLOW_PEAK = 0.06f
private const val DOCK_GLOW_WASH = 0.7f
private const val DOCK_OVERDRAG = 0.35f
private const val DOCK_PULL_LIMIT = 7f / 32f
private const val DOCK_PULL_STRETCH = 0.5f
private const val DOCK_FLING_PROJECTION_SEC = 0.10f

/** Spring parameters for [RetargetableSpring] (mass = 1). */
data class RetargetableSpringSpec(
    val stiffness: Float,
    val dampingRatio: Float
) {
    companion object {
        fun withDurationAndBounce(durationMillis: Int, bounce: Float = 0f): RetargetableSpringSpec {
            val sec = durationMillis / 1000.0
            val omega = (2.0 * PI / sec)
            return RetargetableSpringSpec(
                stiffness = (omega * omega).toFloat(),
                dampingRatio = (1f - bounce).coerceAtLeast(0.05f)
            )
        }
    }
}

/** FlClash `navigation_dock.dart` `_trackSpring`: 120ms critically damped tracking spring. */
val ElasticPressTrackSpring = RetargetableSpringSpec.withDurationAndBounce(durationMillis = 120)

/** FlClash `navigation_dock.dart` `_pressSpring`: responsive swell & release bounce. */
val ElasticPressReleaseSpring = RetargetableSpringSpec(stiffness = 311f, dampingRatio = 0.593f)

private val DOCK_TRACK_SPRING = ElasticPressTrackSpring
private val DOCK_PRESS_SPRING = ElasticPressReleaseSpring
private val DOCK_FOLLOW_SPRING = RetargetableSpringSpec(stiffness = 1024f, dampingRatio = 0.9f)
private val DOCK_LIFT_SPRING = RetargetableSpringSpec.withDurationAndBounce(durationMillis = 230)
private val DOCK_DROP_SPRING = RetargetableSpringSpec.withDurationAndBounce(durationMillis = 165)
private val DOCK_TRAVEL_SPRING = RetargetableSpringSpec.withDurationAndBounce(durationMillis = 380, bounce = 0.14f)
private val DOCK_JELLY_SPRING = RetargetableSpringSpec(stiffness = 100f, dampingRatio = 0.4f)
private val DOCK_GLOW_IN_SPRING = RetargetableSpringSpec.withDurationAndBounce(durationMillis = 100)
private val DOCK_GLOW_OUT_SPRING = RetargetableSpringSpec.withDurationAndBounce(durationMillis = 500)

private fun dockRubberBand(overshoot: Float, limit: Float): Float {
    if (limit <= 1e-4f || overshoot == 0f) return 0f
    val pull = 1f - 1f / (abs(overshoot) * 0.55f / limit + 1f)
    return limit * pull * sign(overshoot)
}

private fun dockSaturate(v: Float): Float {
    val clamped = v.coerceIn(-20f, 20f)
    return 1f - 2f / (exp(2f * clamped) + 1f)
}

/**
 * Analytical closed-form retargetable second-order spring (`_Spring` in `navigation_dock.dart`).
 * Preserves instantaneous position & velocity across every 120Hz pointer move without restarting
 * or stalling on frame-0 delta.
 */
@Stable
class RetargetableSpring(
    initialValue: Float,
    private val restThreshold: Float = 1e-3f
) {
    var value by mutableFloatStateOf(initialValue)
        private set

    var velocity: Float = 0f
        private set

    var target: Float = initialValue
        private set

    var isActive: Boolean = false
        private set

    private var x0: Float = initialValue
    private var v0: Float = 0f
    private var spec: RetargetableSpringSpec = DOCK_TRAVEL_SPRING
    private var elapsedSec: Double = 0.0

    val acceleration: Float
        get() {
            if (!isActive) return 0f
            val k = spec.stiffness
            val c = 2f * spec.dampingRatio * sqrt(k)
            return k * (target - value) - c * velocity
        }

    fun springTo(newTarget: Float, newSpec: RetargetableSpringSpec): Boolean {
        val omega0 = sqrt(newSpec.stiffness.coerceAtLeast(1e-3f))
        if (!isActive &&
            abs(value - newTarget) <= restThreshold &&
            abs(velocity) <= restThreshold * omega0
        ) {
            value = newTarget
            target = newTarget
            velocity = 0f
            return false
        }
        x0 = value
        v0 = velocity
        target = newTarget
        spec = newSpec
        elapsedSec = 0.0
        isActive = true
        return true
    }

    fun jumpTo(newValue: Float) {
        isActive = false
        x0 = newValue
        v0 = 0f
        target = newValue
        velocity = 0f
        value = newValue
        elapsedSec = 0.0
    }

    fun step(dtSec: Float) {
        if (!isActive) return
        elapsedSec += dtSec.toDouble()
        val t = elapsedSec
        val k = spec.stiffness.toDouble().coerceAtLeast(1e-3)
        val omega0 = sqrt(k)
        val zeta = spec.dampingRatio.toDouble().coerceAtLeast(1e-4)
        val d0 = (x0 - target).toDouble()
        val vel0 = v0.toDouble()

        val pos: Double
        val vel: Double
        when {
            zeta < 1.0 - 1e-4 -> {
                val alpha = zeta * omega0
                val omegaD = omega0 * sqrt(1.0 - zeta * zeta)
                val c1 = d0
                val c2 = (vel0 + alpha * d0) / omegaD
                val decay = exp(-alpha * t)
                val cosWt = cos(omegaD * t)
                val sinWt = sin(omegaD * t)
                pos = target + decay * (c1 * cosWt + c2 * sinWt)
                vel = decay * ((c2 * omegaD - c1 * alpha) * cosWt - (c1 * omegaD + c2 * alpha) * sinWt)
            }
            zeta <= 1.0 + 1e-4 -> {
                val c1 = d0
                val c2 = vel0 + omega0 * d0
                val decay = exp(-omega0 * t)
                pos = target + decay * (c1 + c2 * t)
                vel = decay * (c2 - omega0 * (c1 + c2 * t))
            }
            else -> {
                val s = omega0 * sqrt(zeta * zeta - 1.0)
                val r1 = -zeta * omega0 + s
                val r2 = -zeta * omega0 - s
                val c2 = (vel0 - r1 * d0) / (r2 - r1)
                val c1 = d0 - c2
                val e1 = exp(r1 * t)
                val e2 = exp(r2 * t)
                pos = target + c1 * e1 + c2 * e2
                vel = c1 * r1 * e1 + c2 * r2 * e2
            }
        }

        val velTol = restThreshold * omega0.toFloat()
        if (t >= 2.5 || (abs(pos.toFloat() - target) <= restThreshold && abs(vel.toFloat()) <= velTol)) {
            value = target
            velocity = 0f
            isActive = false
        } else {
            value = pos.toFloat()
            velocity = vel.toFloat()
        }
    }
}

@Stable
private class DockMotionController(initialIndex: Float) {
    val lens = RetargetableSpring(initialIndex)
    val lift = RetargetableSpring(0f)
    val swell = RetargetableSpring(0f)
    val stretch = RetargetableSpring(0f, restThreshold = 0.05f)
    val jelly = RetargetableSpring(0f, restThreshold = DOCK_JELLY_REST)
    val glow = RetargetableSpring(0f)
    val glowSpread = RetargetableSpring(0f)

    private val allSprings = arrayOf(lens, lift, swell, stretch, jelly, glow, glowSpread)
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    var glowAt by mutableStateOf(Offset.Zero)
        private set

    var isLifted by mutableStateOf(false)
        private set

    var dragging: Boolean = false
        private set

    fun liftSeenValue(): Float {
        val raw = lift.value
        return if (raw > DOCK_UNSEEN_LIFT) min(raw, 1f) else 0f
    }

    private fun syncLiftedFlag() {
        val now = lift.value > DOCK_UNSEEN_LIFT
        if (now != isLifted) {
            isLifted = now
        }
    }

    private var pointerActive: Boolean = false
    private var pressedIndex: Int? = null
    private var pressX: Float = 0f
    private var dropping: Boolean = false

    val hasActiveSprings: Boolean
        get() = dropping || allSprings.any { it.isActive }

    suspend fun awaitWake() {
        wakeChannel.receive()
    }

    private fun wakeTicker() {
        wakeChannel.trySend(Unit)
    }

    fun onExternalSelectedChanged(newSelected: Int, collapsed: Boolean) {
        val rest = newSelected.toFloat()
        if (pressedIndex != null || pointerActive) return
        if (collapsed) {
            // The single slot is already centered. No hidden lateral spring to settle.
            lens.jumpTo(rest)
            jelly.jumpTo(0f)
        } else if (abs(lens.target - rest) > 1e-3f && lens.springTo(rest, DOCK_TRAVEL_SPRING)) {
            wakeTicker()
        }
    }

    fun onPointerDown(localPos: Offset, padPx: Float, layout: DockEvenLayout) {
        pointerActive = true
        val pos = layout.clampedPositionAt(localPos.x - padPx)
        val idx = layout.indexAt(layout.centerAt(pos))
        pressedIndex = idx
        pressX = localPos.x
        dragging = false
        dropping = false
        glowAt = localPos

        glowSpread.jumpTo(0f)
        glow.springTo(1f, DOCK_GLOW_IN_SPRING)
        swell.springTo(1f, DOCK_PRESS_SPRING)
        lift.springTo(1f, DOCK_LIFT_SPRING)
        lens.springTo(idx.toFloat(), DOCK_TRAVEL_SPRING)
        wakeTicker()
    }

    /** Returns true when finger crosses into a different tab destination during drag. */
    fun onPointerMove(
        localPos: Offset,
        barWidthPx: Float,
        barHeightPx: Float,
        padPx: Float,
        touchSlopPx: Float,
        layout: DockEvenLayout
    ): Boolean {
        if (!pointerActive || pressedIndex == null) return false
        glowAt = localPos
        if (!dragging) {
            if (abs(localPos.x - pressX) < touchSlopPx) {
                return false
            }
            dragging = true
        }
        val overshoot = localPos.x - localPos.x.coerceIn(0f, barWidthPx)
        val pullLimit = min(barWidthPx, barHeightPx) * DOCK_PULL_LIMIT
        stretch.springTo(dockRubberBand(overshoot, pullLimit), DOCK_TRACK_SPRING)

        val pos = layout.clampedPositionAt(localPos.x - padPx)
        lens.springTo(pos, DOCK_FOLLOW_SPRING)
        wakeTicker()

        val idx = layout.indexAt(layout.centerAt(pos))
        if (idx != pressedIndex) {
            pressedIndex = idx
            return true
        }
        return false
    }

    /** Returns `(committedIndexOrNull, didFlingToDifferentTab)`. */
    fun onPointerEnd(
        commit: Boolean,
        velocityX: Float,
        selectedIndex: Int,
        lastIndex: Int,
        layout: DockEvenLayout
    ): Pair<Int?, Boolean> {
        pointerActive = false
        var idx = pressedIndex
        var flungNew = false
        if (commit && dragging && idx != null && lastIndex >= 1) {
            val pitch = layout.pitchPx.coerceAtLeast(1f)
            val lead = (velocityX / pitch) * DOCK_FLING_PROJECTION_SEC
            val projected = (lens.target + lead)
                .roundToInt()
                .coerceIn(idx - 1, idx + 1)
                .coerceIn(0, lastIndex)
            if (projected != idx) {
                idx = projected
                flungNew = true
            }
        }

        pressedIndex = null
        dragging = false
        val targetIndex = if (commit && idx != null) idx else selectedIndex
        dropping = true
        lens.springTo(targetIndex.toFloat(), DOCK_TRAVEL_SPRING)
        checkDropLift()

        glow.springTo(0f, DOCK_GLOW_OUT_SPRING)
        glowSpread.springTo(1f, DOCK_GLOW_OUT_SPRING)
        stretch.springTo(0f, DOCK_PRESS_SPRING)
        swell.springTo(0f, DOCK_PRESS_SPRING)
        wakeTicker()

        val notified = if (commit && targetIndex != selectedIndex) targetIndex else null
        return notified to flungNew
    }

    fun stepFrame(dtSec: Float) {
        for (spring in allSprings) {
            spring.step(dtSec)
        }
        updateJellyWobble()
        checkDropLift()
        syncLiftedFlag()
    }

    private fun updateJellyWobble() {
        val v = lens.velocity
        val braking = max(0f, -lens.acceleration * sign(v))
        val target = if (!lens.isActive) {
            0f
        } else {
            DOCK_JELLY_STRETCH * dockSaturate(abs(v) / DOCK_JELLY_SPEED) -
                DOCK_JELLY_SQUASH * dockSaturate(braking / DOCK_JELLY_BRAKE)
        }
        if (abs(target - jelly.target) > 5e-4f) {
            jelly.springTo(target, DOCK_JELLY_SPRING)
        }
    }

    /**
     * Settles the lifted glass lens back into the non-glass resting platter promptly once
     * the tap lift has peaked (`>= 0.85`) and the lens enters the target tab's landing zone (`<= 0.12`).
     */
    private fun checkDropLift() {
        if (!dropping || pointerActive) return
        val risenEnough = lift.value >= DOCK_LIFT_SNAP || !lift.isActive
        val arrivedEnough = abs(lens.target - lens.value) <= DOCK_LIFT_RELEASE || !lens.isActive
        if (risenEnough && arrivedEnough) {
            dropping = false
            lift.springTo(0f, DOCK_DROP_SPRING)
        }
    }
}

private class DockEvenLayout(
    val innerSpanPx: Float,
    val count: Int,
    barPaddingPx: Float,
    private val selected: Int = 0,
    private val collapse: Float = 0f
) {
    val lastIndex: Int = max(0, count - 1)
    val lensWidthPx: Float
    val insetPx: Float
    val cellWidthPx: Float
    val pitchPx: Float

    init {
        if (count <= 1) {
            insetPx = barPaddingPx
            cellWidthPx = max(innerSpanPx - barPaddingPx * 2f, 1f)
            lensWidthPx = innerSpanPx
            pitchPx = cellWidthPx
        } else {
            val overlap = min(barPaddingPx * 2f, innerSpanPx * 0.2f)
            lensWidthPx = (innerSpanPx + overlap * (count - 1)) / count.toFloat()
            insetPx = overlap * 0.5f
            cellWidthPx = max(lensWidthPx - overlap, 1f)
            pitchPx = cellWidthPx
        }
    }

    // Transfer the other cells' space to the active one. The renderer and
    // the two lens passes must agree on the same continuous set of bounds.
    fun cellWidth(index: Int): Float =
        cellWidthPx * (1f - collapse + if (index == selected) count * collapse else 0f)

    fun cellStart(index: Int): Float = insetPx + cellWidthPx *
        (index * (1f - collapse) + if (index > selected) count * collapse else 0f)

    fun centerAt(position: Float): Float = insetPx + cellWidthPx * 0.5f + position * pitchPx

    fun indexAt(dxInInner: Float): Int {
        if (count <= 1) return 0
        var end = insetPx
        for (i in 0 until lastIndex) {
            end += cellWidthPx
            if (dxInInner < end) return i
        }
        return lastIndex
    }

    fun positionOf(dxInInner: Float): Float {
        if (count <= 1) return 0f
        val center0 = insetPx + cellWidthPx * 0.5f
        return (dxInInner - center0) / pitchPx.coerceAtLeast(1f)
    }

    fun clampedPositionAt(dxInInner: Float): Float {
        val raw = positionOf(dxInInner)
        return when {
            raw < 0f -> dockRubberBand(raw, DOCK_OVERDRAG)
            raw > lastIndex -> lastIndex + dockRubberBand(raw - lastIndex, DOCK_OVERDRAG)
            else -> raw
        }
    }

    fun lensRect(
        position: Float,
        stretch: Float,
        innerHeightPx: Float,
        lift: Float,
        lensGrowthPx: Float
    ): Rect {
        val growth = lensGrowthPx * 2f * lift
        val width = lensWidthPx + (innerSpanPx - lensWidthPx) * collapse
        val w = max((width + growth) * (1f + stretch), 2f)
        val h = max((innerHeightPx + growth) * (1f - stretch * DOCK_JELLY_ASPECT), 2f)
        val cx = centerAt(position) * (1f - collapse) + innerSpanPx * 0.5f * collapse
        return Rect(
            left = cx - w * 0.5f,
            top = (innerHeightPx - h) * 0.5f,
            right = cx + w * 0.5f,
            bottom = (innerHeightPx + h) * 0.5f
        )
    }
}

private enum class DockLensPart {
    BOTH,
    OUTSIDE,
    INSIDE
}

/**
 * Port of FlClash `_RenderLensTint`: cuts each tab destination cleanly along the live
 * capsule [lensRectProvider] so an item turns active coral-red and magnifies
 * (`1 + 0.16 * lift`) pixel-by-pixel as the liquid lens sweeps across it.
 */
private fun Modifier.dockItemLensTint(
    part: DockLensPart,
    cellStartPx: Float,
    barPaddingPx: Float,
    baseInnerHeightPx: Float,
    baseInnerRadiusPx: Float,
    lensRectProvider: () -> Rect,
    magnifyScaleProvider: () -> Float,
    activeTintColorProvider: () -> Color
): Modifier = this.drawWithContent {
    val lensRectInBar = lensRectProvider()
    val magnifyScale = magnifyScaleProvider()
    val lensBounds = lensRectInBar.translate(translateX = -cellStartPx, translateY = 0f)
    val reached = Rect(
        left = lensBounds.left + barPaddingPx,
        top = lensBounds.top,
        right = lensBounds.right - barPaddingPx,
        bottom = lensBounds.bottom
    )
    val cellBounds = Rect(0f, 0f, size.width, size.height)
    val halfW = size.width * 0.5f * magnifyScale
    val halfH = size.height * 0.5f * magnifyScale
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val magnifiedBounds = Rect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)

    val drawOutside = part != DockLensPart.INSIDE
    val drawInside = part != DockLensPart.OUTSIDE

    if (reached.width <= 0f || (!reached.overlaps(cellBounds) && !reached.overlaps(magnifiedBounds))) {
        if (drawOutside) {
            drawContent()
        }
        return@drawWithContent
    }

    val radius = computeDynamicLensCornerRadiusPx(
        lensWidthPx = lensBounds.width,
        lensHeightPx = lensBounds.height,
        baseInnerHeightPx = baseInnerHeightPx,
        baseInnerRadiusPx = baseInnerRadiusPx
    )
    val lensPath = Path().apply {
        addSuperellipseRoundRect(lensBounds, radius)
    }

    if (drawOutside) {
        val reachRect = cellBounds.inflate(8f)
        val outsidePath = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(reachRect)
            addPath(lensPath)
        }
        clipPath(outsidePath) {
            this@drawWithContent.drawContent()
        }
    }

    if (drawInside) {
        val activeTintColor = activeTintColorProvider()
        clipPath(lensPath) {
            drawIntoCanvas { canvas ->
                val tintPaint = Paint().apply {
                    colorFilter = ColorFilter.tint(activeTintColor, BlendMode.SrcIn)
                }
                canvas.saveLayer(lensBounds.inflate(4f), tintPaint)
                if (abs(magnifyScale - 1f) > 0.001f) {
                    canvas.translate(cx * (1f - magnifyScale), cy * (1f - magnifyScale))
                    canvas.scale(magnifyScale, magnifyScale)
                }
                this@drawWithContent.drawContent()
                canvas.restore()
            }
        }
    }
}
