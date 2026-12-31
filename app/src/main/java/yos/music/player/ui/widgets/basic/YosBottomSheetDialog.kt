package yos.music.player.ui.widgets.basic

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cormor.overscroll.core.overScrollVertical
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import yos.music.liquidglass.FlClashMotionSpecs
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassOverlayPortal
import yos.music.liquidglass.LocalLiquidGlassBackdrop
import yos.music.liquidglass.SmoothPillShape
import yos.music.liquidglass.SheetFloatInsetDp
import yos.music.liquidglass.SheetKeyboardUnfloatDp
import yos.music.liquidglass.computeSheetCornerRadii
import yos.music.liquidglass.computeSheetFloatFactor
import yos.music.liquidglass.computeSheetFloatScale
import yos.music.liquidglass.sheetSettleVelocity
import yos.music.liquidglass.shouldDismissSheetDrag
import yos.music.liquidglass.shouldExpandSheetDrag
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.dialogBack
import yos.music.player.ui.theme.dialogBackDark
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight

/** Exact card paint used by list-edge fades, independent of inherited surface elevation. */
internal val LocalDialogContainerColor = staticCompositionLocalOf { Color.Unspecified }

private val DefaultFlClashDialogCornerRadius = 34.dp

/**
 * Mutable drag/detent state held outside Compose pointerInput/remember keys so
 * animated sheet height changes never cancel an active drag or replace nested scroll.
 */
private const val DefaultFlClashDialogRestingFraction = 0.68f
private const val DefaultFlClashDialogExpandedFraction = 0.90f
private val DefaultFlClashShortExpandTravel = 100.dp

private class SheetDragState {
    var dismissible: Boolean = true
    var dismissing: Boolean = false
    var canLatchExpanded: Boolean = false
    var dismissExtentPx: Float = 0f
    var startedExpanded: Boolean = false
    var scrolledContentDown = false
    var travelPx: Float = 0f
    var expandTravelPx: Float = 1f
    var scale: Float = 1f
    var onRequestDismiss: () -> Unit = {}
    var rawDrag: Float = 0f
    var rawExpand: Float = 0f
    var overshootUpPx: Float = 0f
    var overshootDownPx: Float = 0f
    var isDirectDragging: Boolean = false
    var isNestedDragging: Boolean = false
    var settledInPreFling: Boolean = false
    var activeSettleJob: Job? = null
}

/** The backdrop is a sibling so a tap inside the sheet never reaches it. The sheet
 * observes pointer input itself and does not need an empty, semantics-merging click. */
@Composable
private fun SheetViewport(
    bottom: Dp,
    dismissible: Boolean,
    onRequestDismiss: () -> Unit,
    scrimAlpha: () -> Float,
    content: @Composable BoxWithConstraintsScope.() -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        Spacer(
            Modifier.matchParentSize()
                .drawBehind { drawRect(Color.Black, alpha = scrimAlpha()) }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = dismissible,
                    onClick = onRequestDismiss
                )
        )
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(top = 12.dp, bottom = bottom),
            contentAlignment = Alignment.BottomCenter,
            content = content
        )
    }
}

/**
 * Pure FlClash `AlertActions` layout rule: place two buttons side by side when
 * both labels are concise; otherwise stack them vertically with primary on top.
 */
internal fun shouldPlaceDialogActionsSideBySide(
    positiveLabel: String?,
    negativeLabel: String?
): Boolean {
    if (positiveLabel.isNullOrBlank() || negativeLabel.isNullOrBlank()) return false
    return positiveLabel.length <= 6 && negativeLabel.length <= 6
}

/**
 * FlClash-style bottom-rising floating sheet host (ported from `prism_ui/lib/sheet.dart`
 * + `snap_sheet.dart` + `sheet_header.dart`):
 * - Rises from the bottom with `8dp` floating inset (`sheetFloatInset`) and smooth
 *   rounded corners (`34dp` default), keyboard avoidance (`imePadding`), and zero
 *   window background blur (`FLAG_BLUR_BEHIND` never used).
 * - UIKit / FlClash iOS 27 critically damped presentation spring (`stiffness = 1000/3`,
 *   `dampingRatio = 1.0`) for buttery upward rise and downward dismiss.
 * - Full swipe-down-to-dismiss via both direct vertical drag AND nested scroll when
 *   scrollable body reaches the top, with UIKit rubber-band upward stretch and
 *   velocity projection.
 */
@Composable
private fun FlClashFloatingDialogHost(
    progress: Animatable<Float, *>,
    dismissing: Boolean,
    dismissible: Boolean,
    cornerRadius: () -> Dp,
    bottomContentPadding: Dp,
    scrollContent: Boolean,
    restingHeightFraction: Float,
    canExpandOverride: Boolean?,
    backdrop: LiquidGlassBackdropState?,
    onRequestDismiss: () -> Unit,
    content: @Composable ColumnScope.(dragModifier: Modifier, activeScrollState: MutableState<ScrollState?>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val isDark = isFlamingoInDarkMode()
    val containerColor = dialogBack withNight dialogBackDark
    val contentColor = Color.Black withNight Color.White

    LaunchedEffect(Unit) {
        Vibrator.click(context)
        progress.animateTo(1f, animationSpec = FlClashMotionSpecs.SheetPresentationSpring)
    }

    val portalKey = remember { Any() }

    val dialogBody: @Composable () -> Unit = {
        BackHandler(enabled = !dismissing) {
            if (dismissible) onRequestDismiss()
        }

        val baseRadiusDp = cornerRadius().value
        val elasticLimit = with(density) { 36.dp.toPx() }
        val floatInsetPx = with(density) { SheetFloatInsetDp.dp.toPx() }
        val keyboardUnfloatPx = with(density) { SheetKeyboardUnfloatDp.dp.toPx() }
        val minExpandableThresholdPx = with(density) { 12.dp.toPx() }
        val shortExpandTravelPx = with(density) { DefaultFlClashShortExpandTravel.toPx() }
        val fallbackTravelPx = with(density) { 420.dp.toPx() }
        val extraTravelPx = with(density) { 36.dp.toPx() }
        val minRestingPx = with(density) { 240.dp.toPx() }
        var naturalSheetHeightPx by remember { mutableIntStateOf(0) }
        var sheetHeightPx by remember { mutableIntStateOf(0) }
        val activeScrollState = remember { mutableStateOf<ScrollState?>(null) }
        val travelPx = if (sheetHeightPx > 0) sheetHeightPx.toFloat() + extraTravelPx else fallbackTravelPx
        val sheetDragSpring = remember {
            spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = FlClashMotionSpecs.SheetStiffness,
                visibilityThreshold = 0.5f
            )
        }

        // Interactive vertical states:
        // - expandProgress: 0f = floating resting detent (4 rounded corners + 8dp inset),
        //   1f = expanded full-bleed detent (0dp inset, expanded rounded bottom corners;
        //   bottom flattens to 0dp only when the soft keyboard is visible).
        // - dragOffset: >0f = dragged downward toward dismiss, <0f = UIKit rubber-band stretch upward.
        val expandProgress = remember { Animatable(0f) }
        val dragOffset = remember { Animatable(0f) }
        val dragState = remember { SheetDragState() }
        dragState.dismissible = dismissible
        dragState.dismissing = dismissing
        dragState.travelPx = travelPx
        dragState.onRequestDismiss = onRequestDismiss
        var isPointerDown by remember { mutableStateOf(false) }

        fun syncFromAnimatables() {
            dragState.rawDrag = dragOffset.value
            dragState.rawExpand = expandProgress.value
            dragState.overshootUpPx = if (dragState.rawDrag < 0f) {
                val mag = -dragState.rawDrag
                mag * (elasticLimit / 0.5f) / (elasticLimit - mag).coerceAtLeast(1f)
            } else {
                0f
            }
            dragState.overshootDownPx = if (!dragState.dismissible && dragState.rawDrag > 0f) {
                val mag = dragState.rawDrag
                mag * (elasticLimit / 0.5f) / (elasticLimit - mag).coerceAtLeast(1f)
            } else {
                0f
            }
        }

        fun cancelSettleIfNeeded() {
            if (dragState.activeSettleJob?.isActive == true || dragOffset.isRunning || expandProgress.isRunning) {
                dragState.activeSettleJob?.cancel()
                dragState.activeSettleJob = null
                syncFromAnimatables()
            }
        }

        fun isSheetOffDetent(): Boolean {
            val curExpand = expandProgress.value
            val expandOffDetent = if (dragState.canLatchExpanded) {
                curExpand > 0.001f && curExpand < 0.999f
            } else {
                curExpand > 0.001f
            }
            return abs(dragOffset.value) > 0.5f || expandOffDetent
        }

        fun finishDrag(localVelocityY: Float) {
            val velocityY = localVelocityY * dragState.scale
            dragState.isDirectDragging = false
            dragState.isNestedDragging = false
            if (dragState.dismissing) return
            dragState.activeSettleJob?.cancel()
            dragState.activeSettleJob = null
            val curDrag = dragOffset.value
            val curExpand = expandProgress.value
            val returnVelocity = sheetSettleVelocity(-curDrag, velocityY)
            dragState.rawDrag = curDrag
            dragState.rawExpand = curExpand
            dragState.overshootUpPx = 0f
            dragState.overshootDownPx = 0f

            if (curDrag > 0.5f) {
                if (dragState.dismissible && shouldDismissSheetDrag(
                        curDrag,
                        velocityY,
                        dragState.dismissExtentPx,
                        dragState.startedExpanded
                    )
                ) {
                    // Convert current drag into progress so slide-down dismiss continues smoothly from finger.
                    val remaining = (1f - (curDrag / dragState.travelPx.coerceAtLeast(1f))).coerceIn(0.05f, 1f)
                    dragState.activeSettleJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        progress.snapTo(remaining)
                        dragOffset.snapTo(0f)
                        dragState.rawDrag = 0f
                        dragState.onRequestDismiss()
                    }
                } else {
                    dragState.activeSettleJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            dragOffset.animateTo(0f, sheetDragSpring, initialVelocity = returnVelocity)
                            dragState.rawDrag = 0f
                        }
                        if (curExpand != 0f) {
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                expandProgress.animateTo(0f, FlClashMotionSpecs.SheetPresentationSpring)
                                dragState.rawExpand = 0f
                            }
                        }
                    }
                }
                return
            }

            val targetExpand = if (dragState.canLatchExpanded && curExpand > 0f &&
                shouldExpandSheetDrag(curExpand, velocityY, dragState.expandTravelPx)
            ) {
                1f
            } else {
                0f
            }
            val expandVelocity = if (abs(curDrag) <= 0.5f && (dragState.canLatchExpanded || velocityY > 0f)) {
                (-velocityY / dragState.expandTravelPx.coerceAtLeast(1f))
            } else {
                0f
            }
            dragState.activeSettleJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                if (abs(curDrag) > 0.5f) {
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        dragOffset.animateTo(0f, sheetDragSpring, initialVelocity = returnVelocity)
                        dragState.rawDrag = 0f
                    }
                } else if (curDrag != 0f) {
                    dragOffset.snapTo(0f)
                    dragState.rawDrag = 0f
                }
                if (abs(curExpand - targetExpand) > 0.0005f) {
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        expandProgress.animateTo(
                            targetValue = targetExpand,
                            animationSpec = FlClashMotionSpecs.SheetPresentationSpring,
                            initialVelocity = sheetSettleVelocity(targetExpand - curExpand, expandVelocity)
                        )
                        dragState.rawExpand = targetExpand
                    }
                } else if (curExpand != targetExpand) {
                    expandProgress.snapTo(targetExpand)
                    dragState.rawExpand = targetExpand
                }
            }
        }

        // Safety net: if a system gesture or interrupted nested scroll skips onDragEnd/onPostFling,
        // snap cleanly back to a valid detent once no pointer is touching the sheet.
        LaunchedEffect(isPointerDown, dragOffset.isRunning, expandProgress.isRunning, dismissing) {
            if (isPointerDown || dragOffset.isRunning || expandProgress.isRunning || dismissing) {
                return@LaunchedEffect
            }
            delay(48L)
            if (!isPointerDown && !dragOffset.isRunning && !expandProgress.isRunning && !dragState.dismissing) {
                if (isSheetOffDetent() || dragState.isDirectDragging || dragState.isNestedDragging) {
                    finishDrag(0f)
                }
            }
        }

        fun applyVerticalDelta(
            deltaY: Float,
            allowRubberBandUp: Boolean = true,
            fromNestedScroll: Boolean = false
        ): Float {
            if (deltaY == 0f || dragState.dismissing) return 0f
            cancelSettleIfNeeded()
            dragState.settledInPreFling = false
            if (fromNestedScroll) {
                dragState.isNestedDragging = true
            }
            // Compose reports movement in the scaled card's coordinates. The
            // detents and dismiss distance are in screen pixels.
            val scale = dragState.scale
            var remaining = deltaY * scale
            var curDrag = dragState.rawDrag
            var curExpand = dragState.rawExpand

            if (remaining < 0f) {
                // Upward drag: first pull back from dismiss offset, then smoothly unfloat 0f -> 1f, then rubber-band up.
                if (curDrag > 0f) {
                    if (dragState.dismissible) {
                        val take = remaining.coerceAtLeast(-curDrag)
                        curDrag += take
                        remaining -= take
                    } else {
                        val pullDelta = -remaining
                        val take = pullDelta.coerceAtMost(dragState.overshootDownPx)
                        dragState.overshootDownPx -= take
                        remaining += take
                        curDrag = if (dragState.overshootDownPx > 0f) {
                            -dialogElasticOffset(dragState.overshootDownPx, elasticLimit)
                        } else {
                            0f
                        }
                    }
                }
                if (remaining < 0f && curExpand < 1f) {
                    // Every dialog shares the same upward unfloat/expand morph; short dialogs spring back on release.
                    val travel = dragState.expandTravelPx.coerceAtLeast(1f)
                    val neededPx = (1f - curExpand) * travel
                    val take = remaining.coerceAtLeast(-neededPx)
                    curExpand = (curExpand - take / travel).coerceIn(0f, 1f)
                    remaining -= take
                }
                if (remaining < 0f && allowRubberBandUp) {
                    // dialogElasticOffset returns a negative value (upward displacement).
                    dragState.overshootUpPx += -remaining
                    curDrag = dialogElasticOffset(dragState.overshootUpPx, elasticLimit)
                    remaining = 0f
                }
            } else {
                // Downward drag: first relax upward rubber-band, then smoothly re-float 1f -> 0f, then pull to dismiss.
                if (curDrag < 0f) {
                    val take = remaining.coerceAtMost(dragState.overshootUpPx)
                    dragState.overshootUpPx -= take
                    remaining -= take
                    curDrag = if (dragState.overshootUpPx > 0f) {
                        dialogElasticOffset(dragState.overshootUpPx, elasticLimit)
                    } else {
                        0f
                    }
                }
                if (remaining > 0f && curExpand > 0f) {
                    val travel = dragState.expandTravelPx.coerceAtLeast(1f)
                    val neededPx = curExpand * travel
                    val take = remaining.coerceAtMost(neededPx)
                    curExpand = (curExpand - take / travel).coerceIn(0f, 1f)
                    remaining -= take
                }
                if (remaining > 0f) {
                    curDrag = if (dragState.dismissible) {
                        curDrag + remaining
                    } else {
                        // Negate dialogElasticOffset so downward resistance produces a positive offset.
                        dragState.overshootDownPx += remaining
                        -dialogElasticOffset(dragState.overshootDownPx, elasticLimit)
                    }
                    remaining = 0f
                }
            }

            dragState.rawDrag = curDrag
            dragState.rawExpand = curExpand
            if (curDrag != dragOffset.value || curExpand != expandProgress.value) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    if (curDrag != dragOffset.value) dragOffset.snapTo(curDrag)
                    if (curExpand != expandProgress.value) expandProgress.snapTo(curExpand)
                }
            }
            return deltaY - remaining / scale
        }

        val directDragModifier = Modifier.pointerInput(Unit) {
            val velocityTracker = VelocityTracker()
            var cumulativeY = 0f
            detectVerticalDragGestures(
                onDragStart = {
                    cancelSettleIfNeeded()
                    dragState.settledInPreFling = false
                    dragState.isDirectDragging = true
                    velocityTracker.resetTracking()
                    cumulativeY = 0f
                },
                onDragEnd = {
                    val velocityY = velocityTracker.calculateVelocity().y
                    finishDrag(velocityY)
                },
                onDragCancel = { finishDrag(0f) },
                onVerticalDrag = { change, dragAmount ->
                    cumulativeY += dragAmount
                    velocityTracker.addPosition(change.uptimeMillis, Offset(0f, cumulativeY))
                    if (dragAmount != 0f) {
                        applyVerticalDelta(dragAmount, allowRubberBandUp = true)
                    }
                }
            )
        }

        val sheetNestedScroll = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                    // Upward scroll first restores dismiss drag and smoothly unfloats every dialog 0f -> 1f.
                    if (available.y < 0f && (dragState.rawDrag > 0f || dragState.rawExpand < 1f)) {
                        val consumedY = applyVerticalDelta(
                            deltaY = available.y,
                            allowRubberBandUp = false,
                            fromNestedScroll = true
                        )
                        return Offset(0f, consumedY)
                    }
                    // Downward scroll first relaxes any active upward rubber-band before scrolling content.
                    if (available.y > 0f && dragState.rawDrag < 0f) {
                        val consumedY = applyVerticalDelta(
                            deltaY = available.y,
                            allowRubberBandUp = false,
                            fromNestedScroll = true
                        )
                        return Offset(0f, consumedY)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource
                ): Offset {
                    if (source == NestedScrollSource.UserInput && consumed.y > 0f) {
                        dragState.scrolledContentDown = true
                    }
                    if (source == NestedScrollSource.UserInput && available.y != 0f) {
                        // Pulling down past top of scroll collapses edge-to-edge -> floating -> dismiss;
                        // pushing up past bottom of scroll engages gentle UIKit rubber-band.
                        if (available.y > 0f) {
                            // A drag that returned the list to its first row belongs to that list.
                            // Do not transfer its leftover travel or fling to dismissal.
                            if (dragState.scrolledContentDown) return Offset(0f, available.y)
                            val consumedY = applyVerticalDelta(
                                deltaY = available.y,
                                allowRubberBandUp = false,
                                fromNestedScroll = true
                            )
                            return Offset(0f, consumedY)
                        } else if (available.y < 0f) {
                            applyVerticalDelta(
                                deltaY = available.y,
                                allowRubberBandUp = true,
                                fromNestedScroll = true
                            )
                            return Offset(0f, available.y)
                        }
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    dragState.isNestedDragging = false
                    if (isSheetOffDetent()) {
                        dragState.settledInPreFling = true
                        finishDrag(available.y)
                        return available
                    }
                    dragState.settledInPreFling = false
                    return Velocity.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    dragState.isNestedDragging = false
                    if (dragState.settledInPreFling) {
                        dragState.settledInPreFling = false
                        return Velocity.Zero
                    }
                    if (isSheetOffDetent() && dragState.activeSettleJob?.isActive != true) {
                        finishDrag(available.y)
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }

        val navBottomPx = WindowInsets.navigationBars.getBottom(density)
        val imeBottomPx = WindowInsets.ime.getBottom(density)
        val minThreeButtonNavPx = with(density) { 36.dp.roundToPx() }
        val isThreeButtonNav = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WindowInsets.tappableElement.getBottom(density) >= minThreeButtonNavPx
        } else {
            navBottomPx >= minThreeButtonNavPx
        }
        val outerBottomPx = maxOf(imeBottomPx, if (isThreeButtonNav) navBottomPx else 0)
        val imeFactor = (imeBottomPx / keyboardUnfloatPx).coerceIn(0f, 1f)
        // Downward drags only translate the layer. Only upward overpull changes its height.
        val overpull = remember(dragOffset) {
            derivedStateOf(structuralEqualityPolicy()) { (-dragOffset.value).coerceAtLeast(0f) }
        }
        val scrimOpacity = if (isDark) 0.46f else 0.26f
        SheetViewport(
            bottom = with(density) { outerBottomPx.toDp() },
            dismissible = dismissible,
            onRequestDismiss = onRequestDismiss,
            scrimAlpha = {
                val fade = 1f - (dragOffset.value / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                scrimOpacity * progress.value.coerceIn(0f, 1f) * fade
            }
        ) {
            val availableHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val clampedRestingFraction = restingHeightFraction.coerceIn(0.35f, 0.85f)
            val baseRestingMaxHeightPx = (availableHeightPx * clampedRestingFraction)
                .coerceAtLeast(minRestingPx)
                .coerceAtMost(availableHeightPx)
            // The last measured height may still be expanded on a fast release.
            // Use the floating stop plus the keyboard, matching the distance to hidden.
            dragState.dismissExtentPx = minOf(sheetHeightPx.toFloat(), baseRestingMaxHeightPx) + imeBottomPx
            val fullExpandedMaxHeightPx = (availableHeightPx * DefaultFlClashDialogExpandedFraction)
                .coerceAtLeast(baseRestingMaxHeightPx)
                .coerceAtMost(availableHeightPx)

            val targetExpandedMaxHeightPx = if (scrollContent) {
                naturalSheetHeightPx.toFloat().coerceIn(baseRestingMaxHeightPx, fullExpandedMaxHeightPx)
            } else {
                fullExpandedMaxHeightPx
            }
            val expandDistance = targetExpandedMaxHeightPx - baseRestingMaxHeightPx
            val canLatchExpanded = expandDistance > minExpandableThresholdPx &&
                (canExpandOverride ?: (scrollContent || sheetHeightPx >= baseRestingMaxHeightPx - 2f))
            dragState.canLatchExpanded = canLatchExpanded
            dragState.expandTravelPx = if (canLatchExpanded) expandDistance else shortExpandTravelPx

            // If content shrinks (e.g. multi-page dialog switches to a short page) while expanded,
            // smoothly restore the floating inset state instead of stranding an edge-to-edge card.
            LaunchedEffect(canLatchExpanded) {
                if (!canLatchExpanded &&
                    expandProgress.value > 0.001f &&
                    !isPointerDown &&
                    !dragState.isDirectDragging &&
                    !dragState.isNestedDragging &&
                    !dragState.dismissing
                ) {
                    finishDrag(0f)
                }
            }

            val effectiveExpand = expandProgress.value.coerceIn(0f, 1f)
            val floatFactor = computeSheetFloatFactor(
                expandProgress = effectiveExpand,
                imeBottomPx = imeBottomPx.toFloat(),
                keyboardUnfloatPx = keyboardUnfloatPx
            )
            val floatScale = computeSheetFloatScale(
                sheetWidthPx = minOf(constraints.maxWidth.toFloat(), with(density) { 468.dp.toPx() }),
                floatInsetPx = floatInsetPx,
                floatFactor = floatFactor
            )
            dragState.scale = floatScale
            val (topCornerDp, bottomCornerDp) = computeSheetCornerRadii(
                baseCornerDp = baseRadiusDp,
                floatFactor = floatFactor,
                imeFactor = imeFactor
            )
            val shape = remember(topCornerDp, bottomCornerDp) {
                if (topCornerDp <= 0f && bottomCornerDp <= 0f) {
                    RectangleShape
                } else {
                    YosRoundedCornerShape(
                        topStart = topCornerDp.dp,
                        topEnd = topCornerDp.dp,
                        bottomEnd = bottomCornerDp.dp,
                        bottomStart = bottomCornerDp.dp
                    )
                }
            }

            val expandedHeightPx = baseRestingMaxHeightPx + if (canLatchExpanded) expandDistance * effectiveExpand else 0f
            val currentMaxHeightPx = expandedHeightPx + (fullExpandedMaxHeightPx - expandedHeightPx).coerceAtLeast(0f) * imeFactor

            // FlClash _RenderSheetViewport._placement: the top follows the
            // unscaled height. Compensate for scale at the foot, keeping the
            // card inset at rest and flush at full width.
            val footInsetPx = floatInsetPx * floatFactor
            val contentLimitPx = if (canLatchExpanded) {
                (currentMaxHeightPx - footInsetPx) / floatScale
            } else {
                currentMaxHeightPx
            }

            val borderAlpha = (if (isDark) 0.12f else 0.06f) * (0.35f + 0.65f * floatFactor)
            val borderColor = (if (isDark) Color.White else Color.Black).copy(alpha = borderAlpha)
            val handleColor = (if (isDark) Color.White else Color.Black).copy(alpha = if (isDark) 0.24f else 0.16f)
            val baseBottomPadding = bottomContentPadding.coerceAtLeast(18.dp)
            val effectiveBottomContentPadding = if (isThreeButtonNav) {
                baseBottomPadding
            } else {
                val navDp = with(density) { navBottomPx.toDp() }
                // Reserve navigation clearance once so it cannot move the expanded stop.
                val requiredClearance = (navDp + 12.dp)
                    .coerceAtLeast(0.dp) * (1f - imeFactor)
                maxOf(baseBottomPadding, requiredClearance)
            }

            Box(
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 468.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = floatScale
                        scaleY = floatScale
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        val p = progress.value.coerceIn(0f, 1f)
                        translationY = (1f - p) * travelPx + dragOffset.value.coerceAtLeast(0f) - footInsetPx
                        // Prevent a 1-frame flash at top before first measure completes.
                        alpha = if (sheetHeightPx > 0 || p > 0.02f) 1f else 0f
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                                val down = event.changes.any { it.pressed }
                                if (isPointerDown != down) {
                                    if (down) {
                                        // Header and nested content share the same gesture origin.
                                        dragState.scrolledContentDown = false
                                        dragState.startedExpanded = dragState.canLatchExpanded && expandProgress.value > 0f
                                    }
                                    isPointerDown = down
                                }
                            }
                        }
                    }
                    .nestedScroll(sheetNestedScroll)
                    .graphicsLayer {
                        this.shape = shape
                        shadowElevation = (if (isDark) 24.dp else 18.dp).toPx()
                        ambientShadowColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.16f)
                        spotShadowColor = Color.Black.copy(alpha = if (isDark) 0.50f else 0.18f)
                        clip = true
                    }
                    .background(containerColor, shape)
                    .border(width = 0.67.dp, color = borderColor, shape = shape)
                    .layout { measurable, constraints ->
                        val contentMaxH = contentLimitPx.roundToInt().coerceIn(0, constraints.maxHeight)
                        val placeable = measurable.measure(
                            constraints.copy(
                                minHeight = constraints.minHeight.coerceAtMost(contentMaxH),
                                maxHeight = contentMaxH
                            )
                        )
                        // verticalScroll updates maxValue inside measure. Read it here,
                        // alongside this pass's height. A copied previous-frame range
                        // feeds the drag back into the next detent and makes it oscillate.
                        val overflow = activeScrollState.value?.maxValue ?: 0
                        sheetHeightPx = placeable.height
                        naturalSheetHeightPx = placeable.height + if (overflow == Int.MAX_VALUE) 0 else overflow

                        val stretchPx = (overpull.value / floatScale).roundToInt()
                        val stretchedH = (placeable.height + stretchPx).coerceAtMost(constraints.maxHeight)
                        layout(placeable.width, stretchedH) {
                            placeable.placeRelative(0, 0)
                        }
                    }
            ) {
                CompositionLocalProvider(
                    LocalDialogContainerColor provides containerColor,
                    LocalContentColor provides contentColor
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // FlClash SheetDragHandle pinned at the top of the sheet (always draggable).
                        if (dismissible) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(directDragModifier)
                                    .padding(top = 10.dp, bottom = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(34.dp)
                                        .height(4.dp)
                                        .clip(SmoothPillShape)
                                        .background(handleColor)
                                )
                            }
                        } else {
                            Spacer(Modifier.height(14.dp))
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .padding(
                                    start = 20.dp,
                                    top = 2.dp,
                                    end = 20.dp,
                                    bottom = effectiveBottomContentPadding
                                )
                        ) {
                            content(directDragModifier, activeScrollState)
                        }
                    }
                }
            }
        }
    }

    val hosted = LiquidGlassOverlayPortal(key = portalKey) {
        dialogBody()
    }
    if (!hosted) {
        dialogBody()
    }
}

@Composable
internal fun DialogHeaderButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val isDark = isFlamingoInDarkMode()
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.10f else 1f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 380f),
        label = "FlClashCloseBtnSwell"
    )
    val surfaceColor = (if (isDark) Color.White else Color.Black).copy(
        alpha = if (isDark) 0.12f else 0.075f
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(surfaceColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    Vibrator.click(context)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        val tint = (if (isDark) Color.White else Color.Black).copy(alpha = 0.82f)
        CompositionLocalProvider(LocalContentColor provides tint, content = content)
    }
}

@Composable
private fun FlClashDialogCloseButton(onClick: () -> Unit) {
    DialogHeaderButton(onClick) {
        Icon(Icons.Rounded.Close, "关闭", Modifier.size(19.dp))
    }
}

@Composable
private fun FlClashDialogHeader(
    icon: @Composable () -> Unit,
    title: String,
    subTitle: String? = null,
    horizontal: Boolean = false,
    showCloseButton: Boolean = true,
    onCloseClick: () -> Unit,
    headerAction: (@Composable () -> Unit)?,
    dragModifier: Modifier = Modifier
) {
    if (horizontal) {
        Row(
            modifier = dragModifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showCloseButton) {
                FlClashDialogCloseButton(onClick = onCloseClick)
                Spacer(Modifier.width(12.dp))
            }
            icon()
            Column(
                modifier = Modifier
                    .padding(start = 12.dp)
                    .weight(1f)
            ) {
                Text(
                    text = title,
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (subTitle != null) {
                    Text(
                        text = subTitle,
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier
                            .alpha(0.55f)
                            .padding(top = 2.dp)
                            .basicMarquee(iterations = Int.MAX_VALUE),
                        maxLines = 1
                    )
                }
            }
            headerAction?.invoke()
        }
    } else {
        Column(
            modifier = dragModifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 36.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showCloseButton) {
                    FlClashDialogCloseButton(onClick = onCloseClick)
                } else {
                    Spacer(Modifier.size(36.dp))
                }
                Text(
                    text = title,
                    fontSize = 18.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )
                if (headerAction != null) headerAction() else Spacer(Modifier.size(36.dp))
            }
            Box(
                modifier = Modifier.padding(top = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                icon()
            }
            if (subTitle != null) {
                Text(
                    text = subTitle,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .alpha(0.58f)
                        .padding(top = 6.dp, start = 10.dp, end = 10.dp)
                )
            }
        }
    }
}

@Composable
fun DialogContent(text: String, modifier: Modifier = Modifier) =
    Text(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .alpha(0.62f),
        lineHeight = 20.sp,
        fontSize = 14.5.sp
    )

/** OptionDialog 的单页描述：标题/副标题/图标/内容/按钮按页独立，其余通用参数在 OptionDialog 上 */
class OptionDialogPage(
    val key: Any,
    val title: String,
    val subTitle: String? = null,
    val icon: @Composable () -> Unit = {},
    val content: (@Composable (dismiss: DialogDismissAction) -> Unit)? = null,
    val positiveContent: String? = null,
    val negativeContent: String? = null,
    val dismissOnPositive: Boolean = true,
    val dismissOnNegative: Boolean = true,
    val onPositive: (() -> Unit)? = null,
    val onNegative: (() -> Unit)? = null,
    val horizontalTitle: Boolean = false,
    val headerAction: (@Composable (DialogDismissAction) -> Unit)? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionDialog(
    icon: @Composable () -> Unit,
    title: String,
    subTitle: String? = null,
    content: (@Composable (dismiss: DialogDismissAction) -> Unit)?,
    positiveContent: String? = null,
    negativeContent: String? = null,
    dismissOnPositive: Boolean = true,
    dismissOnNegative: Boolean = true,
    horizontalTitle: Boolean = false,
    contentKey: Any? = null,
    contentBottomSpacing: Dp = 18.dp,
    bottomContentPadding: Dp = 20.dp,
    scrollContent: Boolean = true,
    restingHeightFraction: Float = DefaultFlClashDialogRestingFraction,
    canExpandContent: Boolean? = null,
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties(),
    cornerRadius: () -> Dp = { DefaultFlClashDialogCornerRadius },
    onPositive: (() -> Unit)? = null,
    onNegative: (() -> Unit)? = null,
    onDismissRequest: () -> Unit
) {
    OptionDialog(
        page = OptionDialogPage(
            key = Unit,
            title = title,
            subTitle = subTitle,
            icon = icon,
            content = if (contentKey != null) {
                { dismiss -> AnimatedContent(targetState = contentKey, label = "OptionDialogContent") { content?.invoke(dismiss) } }
            } else content,
            positiveContent = positiveContent,
            negativeContent = negativeContent,
            dismissOnPositive = dismissOnPositive,
            dismissOnNegative = dismissOnNegative,
            onPositive = onPositive,
            onNegative = onNegative,
            horizontalTitle = horizontalTitle
        ),
        contentBottomSpacing = contentBottomSpacing,
        bottomContentPadding = bottomContentPadding,
        scrollContent = scrollContent,
        restingHeightFraction = restingHeightFraction,
        canExpandContent = canExpandContent,
        properties = properties,
        cornerRadius = cornerRadius,
        onDismissRequest = onDismissRequest
    )
}

/**
 * 单页浮动对话框（FlClash 样式：左上角关闭按钮、居中浮动圆角液态玻璃卡片、iOS 27 弹簧动效）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionDialog(
    page: OptionDialogPage,
    contentBottomSpacing: Dp = 18.dp,
    bottomContentPadding: Dp = 20.dp,
    scrollContent: Boolean = true,
    restingHeightFraction: Float = DefaultFlClashDialogRestingFraction,
    canExpandContent: Boolean? = null,
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties(),
    cornerRadius: () -> Dp = { DefaultFlClashDialogCornerRadius },
    onDismissRequest: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val backdrop = LocalLiquidGlassBackdrop.current
    val progress = remember { Animatable(0f) }
    var dismissing by remember { mutableStateOf(false) }

    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val dismissController = remember(scope, progress) {
        DialogDismissController(
            scope = scope,
            hide = {
                dismissing = true
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = FlClashMotionSpecs.SheetDismissDurationMs,
                        easing = FlClashMotionSpecs.SheetDismissEasing
                    )
                )
                true
            },
            dismissed = { currentOnDismiss() }
        )
    }
    val animatedDismiss = remember(dismissController) { DialogDismissAction(dismissController::request) }

    FlClashFloatingDialogHost(
        progress = progress,
        dismissing = dismissing,
        dismissible = properties.shouldDismissOnBackPress,
        cornerRadius = cornerRadius,
        bottomContentPadding = bottomContentPadding,
        scrollContent = scrollContent,
        restingHeightFraction = restingHeightFraction,
        canExpandOverride = canExpandContent,
        backdrop = backdrop,
        onRequestDismiss = animatedDismiss
    ) { dragModifier, activeScrollState ->
        OptionDialogBody(
            page = page,
            contentBottomSpacing = contentBottomSpacing,
            scrollContent = scrollContent,
            activeScrollState = activeScrollState,
            animatedDismiss = animatedDismiss,
            dismissController = dismissController,
            showCloseButton = properties.shouldDismissOnBackPress,
            dragModifier = dragModifier
        )
    }
}

/**
 * 带页面切换的浮动对话框：pages 内按 key 匹配当前页，整页弹簧推入/推出并平滑缩放卡片。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionDialog(
    pages: List<OptionDialogPage>,
    currentPage: Any,
    contentBottomSpacing: Dp = 18.dp,
    bottomContentPadding: Dp = 20.dp,
    scrollContent: Boolean = true,
    restingHeightFraction: Float = DefaultFlClashDialogRestingFraction,
    canExpandContent: Boolean? = null,
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties(),
    cornerRadius: () -> Dp = { DefaultFlClashDialogCornerRadius },
    onDismissRequest: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val backdrop = LocalLiquidGlassBackdrop.current
    val progress = remember { Animatable(0f) }
    var dismissing by remember { mutableStateOf(false) }

    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val dismissController = remember(scope, progress) {
        DialogDismissController(
            scope = scope,
            hide = {
                dismissing = true
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = FlClashMotionSpecs.SheetDismissDurationMs,
                        easing = FlClashMotionSpecs.SheetDismissEasing
                    )
                )
                true
            },
            dismissed = { currentOnDismiss() }
        )
    }
    val animatedDismiss = remember(dismissController) { DialogDismissAction(dismissController::request) }

    FlClashFloatingDialogHost(
        progress = progress,
        dismissing = dismissing,
        dismissible = properties.shouldDismissOnBackPress,
        cornerRadius = cornerRadius,
        bottomContentPadding = bottomContentPadding,
        scrollContent = scrollContent,
        restingHeightFraction = restingHeightFraction,
        canExpandOverride = canExpandContent,
        backdrop = backdrop,
        onRequestDismiss = animatedDismiss
    ) { dragModifier, activeScrollState ->
        AnimatedContent(
            targetState = currentPage,
            transitionSpec = {
                val slideSpec = spring<IntOffset>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 380f
                )
                ((slideInHorizontally(slideSpec) { it / 4 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(slideSpec) { -it / 4 } + fadeOut(tween(190))))
                    .using(SizeTransform(clip = false))
            },
            label = "OptionDialogPages"
        ) { key ->
            val page = pages.firstOrNull { it.key == key } ?: return@AnimatedContent
            OptionDialogBody(
                page = page,
                contentBottomSpacing = contentBottomSpacing,
                scrollContent = scrollContent,
                activeScrollState = if (key == currentPage) activeScrollState else null,
                animatedDismiss = animatedDismiss,
                dismissController = dismissController,
                showCloseButton = properties.shouldDismissOnBackPress,
                dragModifier = dragModifier
            )
        }
    }
}

/** 单页/多页共用的整页渲染：固定 FlClash 顶栏 → 独立可滚动中间内容 → 固定底部 FlClash 胶囊按钮组 */
@Composable
private fun OptionDialogBody(
    page: OptionDialogPage,
    contentBottomSpacing: Dp,
    scrollContent: Boolean,
    activeScrollState: MutableState<ScrollState?>?,
    animatedDismiss: DialogDismissAction,
    dismissController: DialogDismissController,
    showCloseButton: Boolean,
    dragModifier: Modifier
) {
    val hasPositive = page.positiveContent != null && page.onPositive != null
    val hasNegative = page.negativeContent != null && page.onNegative != null
    val hasActions = hasPositive || hasNegative
    val bodyScrollState = if (scrollContent) rememberScrollState() else null

    if (activeScrollState != null) {
        SideEffect {
            activeScrollState.value = if (page.content != null) bodyScrollState else null
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        FlClashDialogHeader(
            icon = page.icon,
            title = page.title,
            subTitle = page.subTitle,
            horizontal = page.horizontalTitle,
            showCloseButton = showCloseButton,
            onCloseClick = animatedDismiss,
            headerAction = page.headerAction?.let { action -> { action(animatedDismiss) } },
            dragModifier = dragModifier
        )

        if (page.content != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .then(
                        if (bodyScrollState != null) Modifier
                            .overScrollVertical(nestedScrollToParent = false, onlyAfterScroll = true)
                            .verticalScroll(bodyScrollState)
                        else dragModifier
                    )
            ) {
                page.content(animatedDismiss)
            }
            if (hasActions && contentBottomSpacing > 0.dp) {
                Spacer(Modifier.height(contentBottomSpacing))
            }
        }

        if (hasPositive || hasNegative) {
            val sideBySide = hasPositive && hasNegative &&
                shouldPlaceDialogActionsSideBySide(page.positiveContent, page.negativeContent)
            val isDark = isFlamingoInDarkMode()
            val secondaryFill = (if (isDark) Color.White else Color.Black).copy(
                alpha = if (isDark) 0.12f else 0.075f
            )

            if (sideBySide) {
                Row(
                    modifier = dragModifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FlClashActionPillButton(
                        label = page.negativeContent!!,
                        backgroundColor = secondaryFill,
                        contentColor = LocalContentColor.current,
                        emphasized = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (page.dismissOnNegative) {
                                dismissController.confirm { page.onNegative?.invoke() }
                            } else {
                                page.onNegative?.invoke()
                            }
                        }
                    )
                    FlClashActionPillButton(
                        label = page.positiveContent!!,
                        backgroundColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        emphasized = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (page.dismissOnPositive) {
                                dismissController.confirm { page.onPositive?.invoke() }
                            } else {
                                page.onPositive?.invoke()
                            }
                        }
                    )
                }
            } else {
                Column(
                    modifier = dragModifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (hasPositive) {
                        FlClashActionPillButton(
                            label = page.positiveContent!!,
                            backgroundColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                            emphasized = true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (page.dismissOnPositive) {
                                    dismissController.confirm { page.onPositive?.invoke() }
                                } else {
                                    page.onPositive?.invoke()
                                }
                            }
                        )
                    }
                    if (hasNegative) {
                        FlClashActionPillButton(
                            label = page.negativeContent!!,
                            backgroundColor = secondaryFill,
                            contentColor = LocalContentColor.current,
                            emphasized = false,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (page.dismissOnNegative) {
                                    dismissController.confirm { page.onNegative?.invoke() }
                                } else {
                                    page.onNegative?.invoke()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private val FlClashDialogActionButtonShape = YosRoundedCornerShape(16.dp)

@Composable
private fun FlClashActionPillButton(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
    emphasized: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "FlClashDialogActionPress"
    )
    Box(
        modifier = modifier
            .height(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(FlClashDialogActionButtonShape)
            .background(backgroundColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    Vibrator.click(context)
                    onClick()
                }
            )
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = 16.sp,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
