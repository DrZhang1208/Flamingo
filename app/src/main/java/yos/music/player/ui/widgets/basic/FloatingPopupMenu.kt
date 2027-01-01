package yos.music.player.ui.widgets.basic

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cormor.overscroll.core.overScrollVertical
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import yos.music.liquidglass.ElasticPressReleaseSpring
import yos.music.liquidglass.ElasticPressTrackSpring
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassFloatingCard
import yos.music.liquidglass.LiquidGlassOverlayPortal
import yos.music.liquidglass.LiquidGlassRim
import yos.music.liquidglass.LiquidGlassShadow
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.liquidglass.LocalLiquidGlassBackdrop
import yos.music.liquidglass.RetargetableSpring
import yos.music.liquidglass.computeElasticEdgePull
import yos.music.liquidglass.computeElasticHoldBoundsInRoot
import yos.music.liquidglass.computeElasticPressTransform
import yos.music.liquidglass.computeFloatingMenuPlacement
import yos.music.liquidglass.computeTransformedCardBoundsInRoot
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.ui.TrackTransition
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import kotlin.math.abs

/**
 * Single row item inside a FlClash-style floating Liquid Glass popup menu.
 */
@Immutable
data class FloatingMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val trailingIcon: ImageVector? = null,
    val isDestructive: Boolean = false,
    val isSelected: Boolean = false,
    val dividerBefore: Boolean = false,
    val enabled: Boolean = true,
    val subItems: List<FloatingMenuItem> = emptyList(),
    val onClick: () -> Unit = {}
)

/**
 * Tracks a trigger element's root-space bounds so [FloatingPopupMenu] can bloom
 * directly out of the tapped icon or button.
 */
fun Modifier.captureAnchorBounds(onBoundsChanged: (Rect) -> Unit): Modifier =
    onGloballyPositioned { coords: LayoutCoordinates ->
        if (!coords.isAttached) return@onGloballyPositioned
        val pos = coords.positionInRoot()
        val size = coords.size
        onBoundsChanged(
            Rect(
                left = pos.x,
                top = pos.y,
                right = pos.x + size.width.toFloat(),
                bottom = pos.y + size.height.toFloat()
            )
        )
    }

/** FlClash `popup.dart`: dwell duration on a submenu row or back header before auto-toggling. */
internal const val PopupSubmenuDwellMs = 400L

/** FlClash `popup.dart` (`kPressTimeout`): hold delay inside scrollable/draggable parents so scrolling wins. */
internal const val PopupTriggerScrollDelayMs = 120L

internal const val MenuNoHitIndex = -1
internal const val MenuBackHeaderIndex = -2

private enum class TriggerWaitOutcome { QUICK_TAP, MOVED, CANCELLED }

private fun LayoutCoordinates.fromRoot(rootPos: Offset): Offset =
    localPositionOf(findRootCoordinates(), rootPos)

private fun LayoutCoordinates.boundsRectInRoot(): Rect {
    val pos = positionInRoot()
    return Rect(
        left = pos.x,
        top = pos.y,
        right = pos.x + size.width.toFloat(),
        bottom = pos.y + size.height.toFloat()
    )
}

/**
 * Bridges a single continuous pointer gesture from a trigger button into its
 * [FloatingPopupMenu] overlay (ported from FlClash `_CarriedPress` in
 * `prism_ui/lib/popup.dart`), because Compose keeps delivering Move/Up/Cancel
 * events to the trigger that received the initial Down even after the overlay mounts.
 */
@Stable
class FloatingPopupMenuController internal constructor() {
    private var onCarriedMove: ((Offset) -> Unit)? = null
    private var onCarriedRelease: ((Offset) -> Unit)? = null
    private var onCarriedCancel: (() -> Unit)? = null
    private var pendingMove: Offset? = null

    internal var isCarrying: Boolean = false
        private set

    internal fun startCarry() {
        isCarrying = true
        pendingMove = null
    }

    internal fun moveCarry(rootPosition: Offset) {
        if (!isCarrying) return
        val handler = onCarriedMove
        if (handler != null) {
            pendingMove = null
            handler(rootPosition)
        } else {
            pendingMove = rootPosition
        }
    }

    internal fun releaseCarry(rootPosition: Offset, moved: Boolean) {
        if (!isCarrying) return
        isCarrying = false
        pendingMove = null
        if (moved) {
            onCarriedRelease?.invoke(rootPosition)
        } else {
            onCarriedCancel?.invoke()
        }
    }

    internal fun cancelCarry() {
        if (!isCarrying) return
        isCarrying = false
        pendingMove = null
        onCarriedCancel?.invoke()
    }

    internal fun attach(
        onMove: (Offset) -> Unit,
        onRelease: (Offset) -> Unit,
        onCancel: () -> Unit
    ) {
        onCarriedMove = onMove
        onCarriedRelease = onRelease
        onCarriedCancel = onCancel
        val buffered = pendingMove
        if (isCarrying && buffered != null) {
            pendingMove = null
            onMove(buffered)
        }
    }

    internal fun detach() {
        onCarriedMove = null
        onCarriedRelease = null
        onCarriedCancel = null
        pendingMove = null
    }
}

@Composable
fun rememberFloatingPopupMenuController(): FloatingPopupMenuController =
    remember { FloatingPopupMenuController() }

/**
 * Opens a [FloatingPopupMenu] on press/hold and carries the active finger
 * seamlessly into the menu so the user can slide onto an option (or dwell
 * [PopupSubmenuDwellMs] on a submenu row / back header to auto-toggle it)
 * and lift to select without releasing twice (ported from FlClash
 * `_PopupPressRecognizer` in `prism_ui/lib/popup.dart`).
 *
 * - Outside a scrollable/draggable parent (`holdDelayMs = 0L`): opens immediately
 *   on pointer down.
 * - Inside a scrollable/draggable parent (`holdDelayMs = PopupTriggerScrollDelayMs`):
 *   waits briefly before claiming the pointer so dragging past `touchSlop` scrolls
 *   normally; a quick tap before the delay opens the menu on up and leaves it open.
 * - Releasing without moving past `touchSlop` always leaves the menu open rather
 *   than accidentally picking whatever appeared beneath the trigger.
 */
@Composable
fun Modifier.floatingPopupMenuTrigger(
    controller: FloatingPopupMenuController,
    isOpen: () -> Boolean,
    onAnchorBounds: (Rect) -> Unit,
    onOpen: () -> Unit,
    enabled: Boolean = true,
    holdDelayMs: Long = 0L,
    useInitialPass: Boolean = false
): Modifier {
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentIsOpen by rememberUpdatedState(isOpen)
    val currentOnAnchor by rememberUpdatedState(onAnchorBounds)
    val currentOnOpen by rememberUpdatedState(onOpen)

    fun emitAnchor() {
        val coords = coordsRef[0]
        if (coords != null && coords.isAttached) {
            currentOnAnchor(coords.boundsRectInRoot())
        }
    }

    fun toRoot(local: Offset): Offset? {
        val coords = coordsRef[0] ?: return null
        if (!coords.isAttached) return null
        return coords.localToRoot(local)
    }

    val pass = if (useInitialPass) PointerEventPass.Initial else PointerEventPass.Main
    return this
        // Ancestor scrolling changes the root transform, not the trigger's
        // coordinates object. Resolve that transform only during a gesture.
        .onPlaced { coordsRef[0] = it }
        .semantics {
            role = Role.Button
            if (enabled) {
                onClick {
                    if (!currentIsOpen()) {
                        emitAnchor()
                        currentOnOpen()
                        true
                    } else {
                        false
                    }
                }
            }
        }
        .pointerInput(controller, enabled, holdDelayMs, useInitialPass) {
            if (!enabled) return@pointerInput
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true, pass = pass)
                if (currentIsOpen()) return@awaitEachGesture
                val downRoot = toRoot(down.position) ?: return@awaitEachGesture

                if (holdDelayMs > 0L) {
                    val outcome = withTimeoutOrNull(holdDelayMs) {
                        while (true) {
                            val event = awaitPointerEvent(pass)
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: return@withTimeoutOrNull TriggerWaitOutcome.CANCELLED
                            if (change.isConsumed) {
                                return@withTimeoutOrNull TriggerWaitOutcome.CANCELLED
                            }
                            val posRoot = toRoot(change.position)
                                ?: return@withTimeoutOrNull TriggerWaitOutcome.CANCELLED
                            val withinSlop = (posRoot - downRoot).getDistance() <= slop
                            if (!change.pressed) {
                                if (withinSlop) {
                                    change.consume()
                                    return@withTimeoutOrNull TriggerWaitOutcome.QUICK_TAP
                                }
                                return@withTimeoutOrNull TriggerWaitOutcome.CANCELLED
                            }
                            if (!withinSlop) {
                                return@withTimeoutOrNull TriggerWaitOutcome.MOVED
                            }
                        }
                        @Suppress("UNREACHABLE_CODE")
                        TriggerWaitOutcome.CANCELLED
                    }
                    when (outcome) {
                        TriggerWaitOutcome.QUICK_TAP -> {
                            emitAnchor()
                            currentOnOpen()
                            return@awaitEachGesture
                        }
                        TriggerWaitOutcome.MOVED, TriggerWaitOutcome.CANCELLED -> return@awaitEachGesture
                        null -> Unit // Hold elapsed inside slop: open and carry.
                    }
                } else {
                    down.consume()
                }

                emitAnchor()
                controller.startCarry()
                currentOnOpen()

                var moved = false
                var finished = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(pass)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        change.consume()
                        val posRoot = toRoot(change.position) ?: break
                        if (!change.pressed) {
                            controller.releaseCarry(posRoot, moved = moved)
                            finished = true
                            break
                        }
                        if (!moved && (posRoot - downRoot).getDistance() > slop) {
                            moved = true
                        }
                        if (moved) {
                            controller.moveCarry(posRoot)
                        }
                    }
                } finally {
                    if (!finished) {
                        controller.cancelCarry()
                    }
                }
            }
        }
}

private data class MenuLevel(
    val title: String?,
    val items: List<FloatingMenuItem>
)

private class MenuLevelHitTarget {
    var listCoords: LayoutCoordinates? = null
    var backHeaderCoords: LayoutCoordinates? = null
    var scrollState: ScrollState? = null
    val itemVerticalBounds = mutableMapOf<Int, Pair<Float, Float>>()
}

/**
 * Shared row-highlight & [PopupSubmenuDwellMs] submenu dwell tracker across all
 * nested menu levels (ported from FlClash `popup.dart` `_hold`/`_slidePress`/`_endPress`).
 * Lives above `AnimatedContent` so auto-opening a submenu never interrupts an active drag.
 */
@Stable
internal class MenuSelectionState(
    private val scope: CoroutineScope,
    private val onHapticTick: () -> Unit,
    private val hitTest: (Offset) -> Int,
    private val isDwellToggleable: (Int) -> Boolean,
    private val onToggleOrActivate: (index: Int) -> Unit,
    private val dwellDelayMs: Long = PopupSubmenuDwellMs
) {
    var highlightedIndex by mutableIntStateOf(MenuNoHitIndex)
        private set
    var didDwellInGesture: Boolean = false
        private set

    private var landed: Boolean = false
    private var landedRootPos: Offset = Offset.Zero
    private var lastRootPos: Offset = Offset.Zero
    private var dwellJob: Job? = null

    fun onStart(rootPos: Offset) {
        cancelDwell()
        landed = false
        didDwellInGesture = false
        lastRootPos = rootPos
        val idx = hitTest(rootPos)
        highlightedIndex = idx
        scheduleDwellIfNeeded(idx)
    }

    fun onMove(rootPos: Offset, unlandSlopPx: Float) {
        lastRootPos = rootPos
        if (landed) {
            if ((rootPos - landedRootPos).getDistance() <= unlandSlopPx) return
            landed = false
        }
        val nextIdx = hitTest(rootPos)
        if (nextIdx == highlightedIndex) return
        cancelDwell()
        highlightedIndex = nextIdx
        if (nextIdx != MenuNoHitIndex) {
            onHapticTick()
        }
        scheduleDwellIfNeeded(nextIdx)
    }

    fun onRelease(rootPos: Offset) {
        val targetIdx = if (landed) MenuNoHitIndex else hitTest(rootPos)
        reset()
        if (targetIdx != MenuNoHitIndex) {
            onToggleOrActivate(targetIdx)
        }
    }

    fun onCancel() = reset()

    fun reset() {
        cancelDwell()
        landed = false
        didDwellInGesture = false
        if (highlightedIndex != MenuNoHitIndex) {
            highlightedIndex = MenuNoHitIndex
        }
    }

    private fun scheduleDwellIfNeeded(index: Int) {
        if (index == MenuNoHitIndex || !isDwellToggleable(index)) return
        dwellJob = scope.launch {
            delay(dwellDelayMs)
            if (highlightedIndex != index) return@launch
            didDwellInGesture = true
            landed = true
            landedRootPos = lastRootPos
            highlightedIndex = MenuNoHitIndex
            onToggleOrActivate(index)
        }
    }

    private fun cancelDwell() {
        dwellJob?.cancel()
        dwellJob = null
    }
}

/**
 * FlClash `ElasticPress(pullPastEdges = true)` controller (`prism_ui/lib/navigation_dock.dart`)
 * backed by three continuous [RetargetableSpring]s and a single conflated VSYNC wake channel.
 *
 * Unlike cancelling/relaunching `Animatable.animateTo` on every pointer move (which restarts
 * the frame clock at `elapsed = 0` and holds the menu stalled behind the finger), retargeting
 * in place preserves exact continuous position & velocity with zero 120Hz recomposition.
 */
@Stable
private class PopupElasticController {
    val lift = RetargetableSpring(0f, restThreshold = 1e-3f)
    val pullX = RetargetableSpring(0f, restThreshold = 0.1f)
    val pullY = RetargetableSpring(0f, restThreshold = 0.1f)

    private var pointerDown = false
    private var releasingLift = false
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    val hasRunningSprings: Boolean
        get() = releasingLift || lift.isActive || pullX.isActive || pullY.isActive

    suspend fun awaitWake() {
        wakeChannel.receive()
    }

    fun wake() {
        wakeChannel.trySend(Unit)
    }

    fun onPress() {
        pointerDown = true
        releasingLift = false
        lift.springTo(1f, ElasticPressReleaseSpring)
        wake()
    }

    fun onPull(targetX: Float, targetY: Float) {
        if (!pointerDown) return
        val changedX = pullX.springTo(targetX, ElasticPressTrackSpring)
        val changedY = pullY.springTo(targetY, ElasticPressTrackSpring)
        if (changedX || changedY) {
            wake()
        }
    }

    fun onRelease(immediate: Boolean = false) {
        if (!pointerDown && !hasRunningSprings) return
        pointerDown = false
        pullX.springTo(0f, ElasticPressReleaseSpring)
        pullY.springTo(0f, ElasticPressReleaseSpring)
        if (immediate || lift.value >= 0.975f) {
            releasingLift = false
            lift.springTo(0f, ElasticPressReleaseSpring)
        } else {
            // Match FlClash ElasticPress._settle(): let a quick tap reach full swell first.
            releasingLift = true
            lift.springTo(1f, ElasticPressReleaseSpring)
        }
        wake()
    }

    fun stepFrame(dtSec: Float) {
        lift.step(dtSec)
        pullX.step(dtSec)
        pullY.step(dtSec)
        if (releasingLift && (!lift.isActive || lift.value >= 0.975f)) {
            releasingLift = false
            lift.springTo(0f, ElasticPressReleaseSpring)
        }
    }
}

/**
 * Floating Liquid Glass popup menu migrated from FlClash (`prism_ui/lib/popup.dart`):
 * - Anchored directly to [anchorBounds] (clamped to `16dp` safe viewport margins)
 * - Blooms out of the trigger button with FlClash's iOS 27 spring (`stiffness = 400`,
 *   `dampingRatio = 0.754`) and shrinks cleanly back on dismiss (`scale -> 0.80`)
 * - True GPU AGSL Liquid Glass (`LiquidGlassStyle.menu` + `LiquidGlassRim.menu` +
 *   `LiquidGlassShadow.menuShadows`) sampling the live backdrop in-window
 * - Supports press-and-drag selection across items with haptic ticks, optional
 *   compact header, destructive red items, and nested inline submenus.
 */
@Composable
fun FloatingPopupMenu(
    anchorBounds: Rect,
    items: List<FloatingMenuItem>,
    onDismissRequest: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    backdrop: LiquidGlassBackdropState? = LocalLiquidGlassBackdrop.current,
    forceDark: Boolean? = null,
    controller: FloatingPopupMenuController? = null
) {
    val isDark = forceDark ?: isFlamingoInDarkMode()
    val primaryColor = MaterialTheme.colorScheme.primary
    val portalKey = remember { Any() }

    val hosted = LiquidGlassOverlayPortal(key = portalKey) {
        FloatingPopupMenuOverlayContent(
            anchorBounds = anchorBounds,
            rootItems = items,
            header = header,
            backdrop = backdrop,
            isDark = isDark,
            primaryColor = primaryColor,
            controller = controller,
            onDismissRequest = onDismissRequest
        )
    }

    // Fallback for previews/tests outside MainActivity's overlay host.
    if (!hosted) {
        FloatingPopupMenuOverlayContent(
            anchorBounds = anchorBounds,
            rootItems = items,
            header = header,
            backdrop = backdrop,
            isDark = isDark,
            primaryColor = primaryColor,
            controller = controller,
            onDismissRequest = onDismissRequest
        )
    }
}

@Composable
private fun FloatingPopupMenuOverlayContent(
    anchorBounds: Rect,
    rootItems: List<FloatingMenuItem>,
    header: (@Composable () -> Unit)?,
    backdrop: LiquidGlassBackdropState?,
    isDark: Boolean,
    primaryColor: Color,
    controller: FloatingPopupMenuController?,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentRootItems by rememberUpdatedState(rootItems)

    val motion = remember { PopupMenuMotion { currentOnDismiss() } }
    val currentAnchor by rememberUpdatedState(anchorBounds)
    TrackTransition { motion.dismissing || motion.progress != 1f }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    var hasMeasured by remember { mutableStateOf(false) }
    var containerOrigin by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember {
        val dm = context.resources.displayMetrics
        mutableStateOf(IntSize(dm.widthPixels, dm.heightPixels))
    }
    val preElasticCardCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val levelTargets = remember { mutableMapOf<Int, MenuLevelHitTarget>() }
    val edgeGracePx = with(density) { 28.dp.toPx() }
    val unlandSlopPx = with(density) { 10.dp.toPx() }

    // FlClash ElasticPress(pullPastEdges = true) controller (zero-recomposition VSYNC springs).
    val elastic = remember { PopupElasticController() }
    // Exact FlClash navigation_dock.dart _maxPressGrowth = 16dp.
    val elasticMaxGrowthPx = with(density) { 16.dp.toPx() }
    val scrimBaseAlpha = if (isDark) 0.16f else 0.06f

    // Drive the card, scrim, glass sampling and press feedback from one frame clock.
    LaunchedEffect(elastic, motion) {
        val durationScale = coroutineContext[MotionDurationScale]
        while (true) {
            if (!elastic.hasRunningSprings && !motion.running) elastic.awaitWake()
            var lastNanos = 0L
            while (elastic.hasRunningSprings || motion.running) {
                withFrameNanos { frameNanos ->
                    val dt = if (lastNanos == 0L) {
                        1f / 120f
                    } else {
                        ((frameNanos - lastNanos) * 1e-9f).coerceIn(1e-4f, 0.05f)
                    }
                    lastNanos = frameNanos
                    val scale = durationScale?.scaleFactor ?: 1f
                    val elapsed = if (scale > 0f) dt / scale else 2.5f
                    elastic.stepFrame(elapsed)
                    motion.step(elapsed)
                }
            }
        }
    }

    // Nested submenu stack (depth 0 always renders rootItems directly so parent recompositions
    // like a sleep-timer tick never mutate snapshot state during composition or reset drag input).
    val submenuStack = remember { mutableStateListOf<MenuLevel>() }

    fun activeItems(): List<FloatingMenuItem> =
        submenuStack.lastOrNull()?.items ?: currentRootItems

    fun navigateBack() {
        if (submenuStack.isNotEmpty() && !motion.dismissing) {
            Vibrator.click(context)
            submenuStack.removeAt(submenuStack.lastIndex)
        }
    }

    fun openSubmenu(title: String, subItems: List<FloatingMenuItem>) {
        if (!motion.dismissing) {
            Vibrator.click(context)
            submenuStack.add(MenuLevel(title = title, items = subItems))
        }
    }

    val requestDismissRef = remember { arrayOfNulls<(((() -> Unit)?) -> Unit)>(1) }

    val selection = remember(scope) {
        MenuSelectionState(
            scope = scope,
            onHapticTick = { Vibrator.click(context) },
            hitTest = { rootPos ->
                if (motion.dismissing) return@MenuSelectionState MenuNoHitIndex
                val depth = submenuStack.size
                val target = levelTargets[depth] ?: return@MenuSelectionState MenuNoHitIndex
                if (depth > 0) {
                    val headerCoords = target.backHeaderCoords
                    if (headerCoords != null && headerCoords.isAttached) {
                        val local = headerCoords.fromRoot(rootPos)
                        if (local.x in -edgeGracePx..(headerCoords.size.width + edgeGracePx) &&
                            local.y in 0f..headerCoords.size.height.toFloat()
                        ) {
                            return@MenuSelectionState MenuBackHeaderIndex
                        }
                    }
                }
                val listCoords = target.listCoords
                if (listCoords == null || !listCoords.isAttached) return@MenuSelectionState MenuNoHitIndex
                val local = listCoords.fromRoot(rootPos)
                if (local.x !in -edgeGracePx..(listCoords.size.width + edgeGracePx)) {
                    return@MenuSelectionState MenuNoHitIndex
                }
                val items = activeItems()
                for (idx in items.indices) {
                    val range = target.itemVerticalBounds[idx] ?: continue
                    if (local.y in range.first..range.second) {
                        return@MenuSelectionState if (items[idx].enabled) idx else MenuNoHitIndex
                    }
                }
                MenuNoHitIndex
            },
            isDwellToggleable = { index ->
                index == MenuBackHeaderIndex ||
                    (activeItems().getOrNull(index)?.let { it.enabled && it.subItems.isNotEmpty() } == true)
            },
            onToggleOrActivate = { index ->
                if (motion.dismissing) return@MenuSelectionState
                if (index == MenuBackHeaderIndex) {
                    navigateBack()
                    return@MenuSelectionState
                }
                val chosen = activeItems().getOrNull(index) ?: return@MenuSelectionState
                if (!chosen.enabled) return@MenuSelectionState
                if (chosen.subItems.isNotEmpty()) {
                    openSubmenu(chosen.label, chosen.subItems)
                } else {
                    Vibrator.click(context)
                    requestDismissRef[0]?.invoke(chosen.onClick)
                }
            }
        )
    }

    LaunchedEffect(hasMeasured) {
        if (hasMeasured && motion.show()) {
            Vibrator.click(context)
            elastic.wake()
        }
    }

    fun requestDismiss(after: (() -> Unit)? = null) {
        if (!motion.dismiss(after)) return
        selection.reset()
        controller?.cancelCarry()
        elastic.onRelease(immediate = true)
        elastic.wake()
    }
    requestDismissRef[0] = ::requestDismiss

    DisposableEffect(controller, selection, elastic) {
        var carryingElastic = false
        controller?.attach(
            onMove = { rootPos ->
                if (motion.dismissing) return@attach
                if (!carryingElastic && motion.progress >= 0.85f) {
                    carryingElastic = true
                    elastic.onPress()
                }
                val cardCoords = preElasticCardCoordsRef[0]
                if (carryingElastic && cardCoords != null && cardCoords.isAttached) {
                    val local = cardCoords.fromRoot(rootPos)
                    val pull = computeElasticEdgePull(
                        pointerX = local.x,
                        pointerY = local.y,
                        widthPx = cardCoords.size.width.toFloat(),
                        heightPx = cardCoords.size.height.toFloat()
                    )
                    elastic.onPull(pull.x, pull.y)
                }
                selection.onMove(rootPos, unlandSlopPx)
            },
            onRelease = { rootPos ->
                carryingElastic = false
                elastic.onRelease(immediate = motion.dismissing)
                selection.onRelease(rootPos)
            },
            onCancel = {
                carryingElastic = false
                elastic.onRelease(immediate = motion.dismissing)
                selection.onCancel()
            }
        )
        onDispose {
            controller?.detach()
            selection.reset()
        }
    }

    BackHandler {
        if (motion.dismissing) return@BackHandler
        if (submenuStack.isNotEmpty()) {
            submenuStack.removeAt(submenuStack.lastIndex)
        } else {
            requestDismiss()
        }
    }

    val safeLeftPx = WindowInsets.displayCutout.getLeft(density, layoutDirection)
    val safeRightPx = WindowInsets.displayCutout.getRight(density, layoutDirection)
    val safeTopPx = maxOf(
        WindowInsets.statusBars.getTop(density),
        WindowInsets.displayCutout.getTop(density)
    )
    val safeBottomPx = maxOf(
        WindowInsets.navigationBars.getBottom(density),
        WindowInsets.displayCutout.getBottom(density)
    )

    val marginPx = with(density) { 16.dp.roundToPx() }
    val anchorGapPx = with(density) { 6.dp.roundToPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPlaced { coords ->
                val pos = coords.positionInRoot()
                if (containerOrigin != pos) containerOrigin = pos
                if (viewportSize != coords.size && coords.size.width > 0 && coords.size.height > 0) {
                    viewportSize = coords.size
                }
            }
            .drawBehind {
                val scrimAlpha = motion.progress.coerceIn(0f, 1f) * scrimBaseAlpha
                if (scrimAlpha > 0.001f) {
                    drawRect(Color.Black.copy(alpha = scrimAlpha))
                }
            }
            // The modal scrim covers the trigger until the last exit frame. Handle
            // a repeat press here, before the fading menu can disappear on finger-up.
            .pointerInput(motion) {
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    val root = down.position + containerOrigin
                    if (root !in currentAnchor) return@awaitEachGesture
                    // On short screens the menu may cover its own trigger. Visible rows win.
                    val card = preElasticCardCoordsRef[0]
                    if (!motion.dismissing && card != null && card.isAttached) {
                        val local = card.fromRoot(root)
                        if (local.x in 0f..card.size.width.toFloat() &&
                            local.y in 0f..card.size.height.toFloat()
                        ) return@awaitEachGesture
                    }
                    down.consume()
                    if (!motion.dismissing) {
                        requestDismiss()
                    } else if (motion.reopen()) {
                        Vibrator.click(context)
                        elastic.wake()
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { requestDismiss() }
            )
    ) {
        val placement = remember(
            anchorBounds,
            menuSize,
            viewportSize,
            marginPx,
            anchorGapPx,
            safeLeftPx,
            safeTopPx,
            safeRightPx,
            safeBottomPx
        ) {
            computeFloatingMenuPlacement(
                anchor = anchorBounds,
                menuSize = menuSize,
                viewportSize = viewportSize,
                marginPx = marginPx,
                anchorGapPx = anchorGapPx,
                safeLeftPx = safeLeftPx,
                safeTopPx = safeTopPx,
                safeRightPx = safeRightPx,
                safeBottomPx = safeBottomPx
            )
        }

        val targetMaxWidth = if (header != null) 216.dp else 196.dp
        val maxCardWidth = with(density) {
            ((viewportSize.width - safeLeftPx - safeRightPx - marginPx * 2)
                .coerceAtLeast(152))
                .toDp()
                .coerceAtMost(targetMaxWidth)
        }
        val minCardWidth = 148.dp.coerceAtMost(maxCardWidth)
        val maxCardHeight = with(density) {
            ((viewportSize.height - safeTopPx - safeBottomPx - marginPx * 2)
                .coerceAtLeast(160))
                .toDp()
                .coerceAtMost(460.dp)
        }

        // Exact FlClash popup.dart corner geometry: itemRadius (14dp) + cardInset (6dp) = 20dp.
        val cardShape = remember { YosRoundedCornerShape(20.dp) }
        val glassStyle = remember(isDark) { LiquidGlassStyle.menu(isDark) }
        val glassRim = remember(isDark) { LiquidGlassRim.menu(isDark) }
        val glassShadows = remember(isDark) { LiquidGlassShadow.menuShadows(isDark) }
        val fallbackSurface = if (isDark) Color(0xF2242428) else Color(0xF5FFFFFF)
        val glassLegibilityTint = if (isDark) Color(0x4218181C) else Color(0x52FFFFFF)
        val foregroundColor = if (isDark) Color.White else Color(0xFF141416)

        val restBounds = remember(hasMeasured, containerOrigin, placement.offset, menuSize) {
            if (!hasMeasured || menuSize.width <= 0 || menuSize.height <= 0) {
                null
            } else {
                val left = containerOrigin.x + placement.offset.x
                val top = containerOrigin.y + placement.offset.y
                Rect(left, top, left + menuSize.width, top + menuSize.height)
            }
        }
        val bloomOvershootMarginPx = with(density) { 16.dp.toPx() }
        // Cache the blur in screen space. Only sample the part under this frame's transformed card.
        val holdCaptureBounds = remember(restBounds, elasticMaxGrowthPx, bloomOvershootMarginPx) {
            restBounds?.let { computeElasticHoldBoundsInRoot(it, elasticMaxGrowthPx, bloomOvershootMarginPx) }
        }
        val liveCardBoundsProvider = remember(restBounds, placement.transformOrigin, elasticMaxGrowthPx) {
            val rest = restBounds ?: return@remember null
            val bloomOrigin = placement.transformOrigin
            {
                val (bloomScale, _) = motion.frame
                val elasticTransform = computeElasticPressTransform(
                    widthPx = rest.width,
                    heightPx = rest.height,
                    lift = elastic.lift.value,
                    pullX = elastic.pullX.value,
                    pullY = elastic.pullY.value,
                    maxGrowthPx = elasticMaxGrowthPx
                )
                computeTransformedCardBoundsInRoot(
                    restBoundsInRoot = rest,
                    bloomScale = bloomScale,
                    bloomOrigin = bloomOrigin,
                    elastic = elasticTransform
                )
            }
        }

        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset {
                    if (hasMeasured) placement.offset else IntOffset(-10000, -10000)
                }
                .onSizeChanged {
                    menuSize = it
                    if (it.width > 0 && it.height > 0) hasMeasured = true
                }
                .graphicsLayer {
                    val (scale, contentAlpha) = motion.frame
                    scaleX = scale
                    scaleY = scale
                    alpha = if (hasMeasured) contentAlpha else 0f
                    transformOrigin = placement.transformOrigin
                }
                .onPlaced { preElasticCardCoordsRef[0] = it }
                // Track inside-menu pointer above AnimatedContent and before ElasticPress transform so
                // stretching never feeds back into coordinates and submenu dwell survives level swaps.
                .pointerInput(elastic, selection, controller) {
                    val dragSlop = (viewConfiguration.touchSlop * 0.5f).coerceAtLeast(8f)
                    try {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (down.isConsumed || motion.dismissing || controller?.isCarrying == true) return@awaitEachGesture
                            val cardCoords = preElasticCardCoordsRef[0]
                            val startRoot = if (cardCoords != null && cardCoords.isAttached) {
                                cardCoords.localToRoot(down.position)
                            } else {
                                return@awaitEachGesture
                            }
                            val pressElastic = motion.progress >= 0.85f
                            if (pressElastic) {
                                elastic.onPress()
                            }
                            selection.onStart(startRoot)
                            var trackedDepth = submenuStack.size
                            var startScrollY = levelTargets[trackedDepth]?.scrollState?.value ?: 0
                            var movedSignificantly = false
                            var didScroll = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (motion.dismissing || (!change.pressed && change.isConsumed)) {
                                        selection.onCancel()
                                        break
                                    }
                                    val liveDepth = submenuStack.size
                                    if (liveDepth != trackedDepth) {
                                        trackedDepth = liveDepth
                                        startScrollY = levelTargets[trackedDepth]?.scrollState?.value ?: 0
                                    }
                                    val activeScroll = levelTargets[trackedDepth]?.scrollState
                                    val isScrollable = (activeScroll?.maxValue ?: 0) > 0
                                    if (isScrollable && activeScroll != null &&
                                        (activeScroll.isScrollInProgress || abs(activeScroll.value - startScrollY) > dragSlop)
                                    ) {
                                        didScroll = true
                                        selection.onCancel()
                                    }
                                    val liveCoords = preElasticCardCoordsRef[0]
                                    val rootPos = if (liveCoords != null && liveCoords.isAttached) {
                                        liveCoords.localToRoot(change.position)
                                    } else {
                                        startRoot
                                    }
                                    if (!change.pressed) {
                                        val handleRelease = !didScroll &&
                                            (movedSignificantly || selection.didDwellInGesture)
                                        if (handleRelease) {
                                            change.consume()
                                            selection.onRelease(rootPos)
                                        } else {
                                            selection.onCancel()
                                        }
                                        break
                                    }
                                    if (pressElastic && !didScroll) {
                                        val pull = computeElasticEdgePull(
                                            pointerX = change.position.x,
                                            pointerY = change.position.y,
                                            widthPx = size.width.toFloat(),
                                            heightPx = size.height.toFloat()
                                        )
                                        elastic.onPull(pull.x, pull.y)
                                    }
                                    if (didScroll) continue
                                    if (!movedSignificantly && (rootPos - startRoot).getDistance() > dragSlop) {
                                        movedSignificantly = true
                                    }
                                    if (movedSignificantly && !isScrollable) {
                                        change.consume()
                                    }
                                    selection.onMove(rootPos, unlandSlopPx)
                                }
                            } finally {
                                selection.onCancel()
                                if (pressElastic) {
                                    elastic.onRelease(immediate = motion.dismissing)
                                }
                            }
                        }
                    } finally {
                        selection.reset()
                        elastic.onRelease(immediate = true)
                    }
                }
                .graphicsLayer {
                    val transform = computeElasticPressTransform(
                        widthPx = size.width,
                        heightPx = size.height,
                        lift = elastic.lift.value,
                        pullX = elastic.pullX.value,
                        pullY = elastic.pullY.value,
                        maxGrowthPx = elasticMaxGrowthPx
                    )
                    scaleX = transform.scaleX
                    scaleY = transform.scaleY
                    translationX = transform.translationX
                    translationY = transform.translationY
                    transformOrigin = TransformOrigin.Center
                }
                // Swallow taps on the card itself so they don't hit the dismiss scrim.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            LiquidGlassFloatingCard(
                backdrop = backdrop,
                glassCaptureActive = hasMeasured,
                style = glassStyle,
                rim = glassRim,
                shadows = glassShadows,
                shape = cardShape,
                isDark = isDark,
                fallbackColor = fallbackSurface,
                glassOverlayTint = glassLegibilityTint,
                elasticPressScale = 1f,
                repositionKey = restBounds,
                holdBoundsInRoot = holdCaptureBounds,
                liveBoundsInRootProvider = liveCardBoundsProvider,
                modifier = Modifier
                    .widthIn(min = minCardWidth, max = maxCardWidth)
                    .heightIn(max = maxCardHeight)
            ) {
                CompositionLocalProvider(LocalContentColor provides foregroundColor) {
                    val hasSubmenus = remember(rootItems) { rootItems.any { it.subItems.isNotEmpty() } }
                    if (!hasSubmenus) {
                        val hitTarget = remember {
                            levelTargets.getOrPut(0) { MenuLevelHitTarget() }
                        }
                        DisposableEffect(hitTarget) {
                            onDispose {
                                if (levelTargets[0] === hitTarget) {
                                    levelTargets.remove(0)
                                }
                            }
                        }
                        FloatingMenuLevelBody(
                            level = remember(rootItems) { MenuLevel(title = null, items = rootItems) },
                            isRoot = true,
                            highlightedIndex = selection.highlightedIndex,
                            hitTarget = hitTarget,
                            header = header,
                            minWidth = minCardWidth,
                            maxWidth = maxCardWidth,
                            isDark = isDark,
                            primaryColor = primaryColor,
                            foregroundColor = foregroundColor,
                            onNavigateBack = ::navigateBack,
                            onOpenSubmenu = ::openSubmenu,
                            onActivateItem = { item ->
                                Vibrator.click(context)
                                requestDismiss(after = item.onClick)
                            }
                        )
                    } else {
                        val currentDepth = submenuStack.size

                        AnimatedContent(
                            targetState = currentDepth,
                            transitionSpec = {
                                val forward = targetState > initialState
                                val slideSpec = spring<IntOffset>(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = 420f
                                )
                                val fadeSpec = tween<Float>(durationMillis = 180)
                                val enter = slideInHorizontally(slideSpec) { if (forward) it / 3 else -it / 3 } + fadeIn(fadeSpec)
                                val exit = slideOutHorizontally(slideSpec) { if (forward) -it / 3 else it / 3 } + fadeOut(fadeSpec)
                                (enter togetherWith exit).using(SizeTransform(clip = false))
                            },
                            label = "FloatingPopupMenuLevel"
                        ) { depth ->
                            val level = if (depth == 0) {
                                MenuLevel(title = null, items = rootItems)
                            } else {
                                val cached = remember(depth) { arrayOfNulls<MenuLevel>(1) }
                                val live = submenuStack.getOrNull(depth - 1)
                                if (live != null) cached[0] = live
                                cached[0] ?: MenuLevel(title = null, items = rootItems)
                            }
                            val hitTarget = remember(depth) {
                                levelTargets.getOrPut(depth) { MenuLevelHitTarget() }
                            }
                            DisposableEffect(depth, hitTarget) {
                                onDispose {
                                    if (levelTargets[depth] === hitTarget) {
                                        levelTargets.remove(depth)
                                    }
                                }
                            }
                            FloatingMenuLevelBody(
                                level = level,
                                isRoot = depth == 0,
                                highlightedIndex = if (depth == submenuStack.size) selection.highlightedIndex else MenuNoHitIndex,
                                hitTarget = hitTarget,
                                header = if (depth == 0) header else null,
                                minWidth = minCardWidth,
                                maxWidth = maxCardWidth,
                                isDark = isDark,
                                primaryColor = primaryColor,
                                foregroundColor = foregroundColor,
                                onNavigateBack = ::navigateBack,
                                onOpenSubmenu = ::openSubmenu,
                                onActivateItem = { item ->
                                    Vibrator.click(context)
                                    requestDismiss(after = item.onClick)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingMenuLevelBody(
    level: MenuLevel,
    isRoot: Boolean,
    highlightedIndex: Int,
    hitTarget: MenuLevelHitTarget,
    header: (@Composable () -> Unit)?,
    minWidth: Dp,
    maxWidth: Dp,
    isDark: Boolean,
    primaryColor: Color,
    foregroundColor: Color,
    onNavigateBack: () -> Unit,
    onOpenSubmenu: (String, List<FloatingMenuItem>) -> Unit,
    onActivateItem: (FloatingMenuItem) -> Unit
) {
    val scrollState = rememberScrollState()
    hitTarget.scrollState = scrollState
    val itemShape = remember { YosRoundedCornerShape(14.dp) }
    val pressedFill = if (isDark) Color(0x40CCCCCC) else Color(0x66BCBCBC)
    val dividerColor = foregroundColor.copy(alpha = if (isDark) 0.12f else 0.08f)
    val destructiveColor = if (isDark) Color(0xFFFF5C5C) else Color(0xFFE53935)

    val itemVerticalBounds = hitTarget.itemVerticalBounds
    if (itemVerticalBounds.size > level.items.size) {
        itemVerticalBounds.keys.retainAll(0 until level.items.size)
    }

    Column(
        modifier = Modifier
            .then(if (scrollState.maxValue > 0) Modifier.overScrollVertical() else Modifier)
            .verticalScroll(scrollState)
            .then(
                if (header != null) {
                    Modifier.width(maxWidth)
                } else {
                    Modifier
                        .widthIn(min = minWidth, max = maxWidth)
                        .width(IntrinsicSize.Max)
                }
            )
            .padding(6.dp)
    ) {
        if (!isRoot) {
            val isBackHighlighted = highlightedIndex == MenuBackHeaderIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { hitTarget.backHeaderCoords = it }
                    .clip(itemShape)
                    .background(if (isBackHighlighted) pressedFill else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onNavigateBack
                    )
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "返回",
                    modifier = Modifier.size(20.dp),
                    tint = foregroundColor.copy(alpha = 0.72f)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = level.title ?: "返回",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = foregroundColor.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .height(0.6.dp)
                    .background(dividerColor)
            )
        } else if (header != null) {
            hitTarget.backHeaderCoords = null
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                header()
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .height(0.6.dp)
                    .background(dividerColor)
            )
        } else {
            hitTarget.backHeaderCoords = null
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onPlaced { hitTarget.listCoords = it }
        ) {
            level.items.forEachIndexed { index, item ->
                if (item.dividerBefore && index > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .height(0.6.dp)
                            .background(dividerColor)
                    )
                }

                val isHighlighted = highlightedIndex == index
                val itemColor = when {
                    !item.enabled -> foregroundColor.copy(alpha = 0.36f)
                    item.isDestructive -> destructiveColor
                    item.isSelected -> primaryColor
                    else -> foregroundColor
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPlaced { coords ->
                            val top = coords.positionInParent().y
                            itemVerticalBounds[index] = top to (top + coords.size.height.toFloat())
                        }
                        .clip(itemShape)
                        .background(if (isHighlighted) pressedFill else Color.Transparent)
                        .clickable(
                            enabled = item.enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (item.subItems.isNotEmpty()) {
                                onOpenSubmenu(item.label, item.subItems)
                            } else {
                                onActivateItem(item)
                            }
                        }
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.label,
                        fontSize = 14.5.sp,
                        lineHeight = 19.sp,
                        fontWeight = if (item.isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = itemColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val endIcon = item.trailingIcon
                        ?: if (item.subItems.isNotEmpty()) Icons.AutoMirrored.Rounded.KeyboardArrowRight else item.icon
                    if (endIcon != null) {
                        Spacer(Modifier.width(10.dp))
                        Icon(
                            imageVector = endIcon,
                            contentDescription = null,
                            modifier = Modifier
                                .size(19.dp)
                                .alpha(if (item.subItems.isNotEmpty()) 0.65f else 0.9f),
                            tint = itemColor
                        )
                    }
                }
            }
        }
    }
}
