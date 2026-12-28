@file:Suppress("unused", "RedundantValueArgument")

package com.cormor.overscroll.core

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.DecayAnimation
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.getVelocityFromNanos
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * A parabolic rolling easing curve.
 *
 * When rolling in the same direction, the farther away from 0, the greater the "resistance"; the closer to 0, the smaller the "resistance";
 *
 * No drag effect is applied when the scrolling direction is opposite to the currently existing overscroll offset
 *
 * Note: when [p] = 50f, its performance should be consistent with iOS
 * @param currentOffset Offset value currently out of bounds
 * @param newOffset The offset of the new scroll
 * @param p Key parameters for parabolic curve calculation
 * @param density Without this param, the unit of offset is pixels,
 * so we need this variable to have the same expectations on different devices.
 */
@Stable
fun parabolaScrollEasing(
    currentOffset: Float,
    newOffset: Float,
    p: Float = 50f,
    density: Float = 4f
): Float {
    val realP = p * density
    val ratio =
        (realP / (sqrt(realP * abs(currentOffset + newOffset / 2).coerceAtLeast(Float.MIN_VALUE)))).coerceIn(
            Float.MIN_VALUE,
            1f
        )
    return if (sign(currentOffset) == sign(newOffset)) {
        currentOffset + newOffset * ratio
    } else {
        currentOffset + newOffset
    }
}

/**
 * Linear, you probably wouldn't think of using it.
 */
val LinearScrollEasing: (currentOffset: Float, newOffset: Float) -> Float =
    { currentOffset, newOffset -> currentOffset + newOffset }

internal val DefaultParabolaScrollEasing: (currentOffset: Float, newOffset: Float) -> Float
    @Composable
        get() {
        val density = LocalDensity.current.density
        return remember(density) {
            { currentOffset, newOffset ->
                parabolaScrollEasing(currentOffset, newOffset, density = density)
            }
        }
    }

internal const val OutBoundSpringStiff = 260f
internal const val OutBoundSpringDamp = Spring.DampingRatioNoBouncy
internal const val MinFlingStopVelocity = 35f
internal const val OverscrollVisibilityThreshold = 1f

/**
 * Coordinates tap-through detached inertial flinging with [overScrollVertical]/[overScrollHorizontal]:
 * - Keeps passive fling deceleration outside `ScrollableState.scroll`, so tapping an item during
 *   a fling stops the list immediately AND delivers the tap to child `clickable` on the first press.
 * - Bridges leftover boundary velocity cleanly into the rubber-band overscroll bounce.
 */
@Stable
class OverscrollController internal constructor(
    private val scope: CoroutineScope
) {
    private var flingJob by mutableStateOf<Job?>(null)
    /** Raw deltas keep ScrollableState idle for first-tap handling. Observers can track inertia here. */
    val isFlingInProgress: Boolean get() = flingJob != null
    internal var onBoundaryFling: ((Float) -> Unit)? = null

    fun cancelFling() {
        flingJob?.cancel()
        flingJob = null
    }

    internal fun startDetachedFling(
        initialVelocity: Float,
        decaySpec: DecayAnimationSpec<Float>,
        getScrollState: () -> ScrollableState
    ) {
        cancelFling()
        val releasedAt = System.nanoTime()
        val job = scope.launch {
            val decay = DecayAnimation(decaySpec, Float.VectorConverter, 0f, AnimationVector1D(initialVelocity))
            var start = Long.MIN_VALUE
            var lastValue = 0f
            // Apply movement inside the frame callback. Returning only its
            // timestamp can defer the scroll until after this frame's traversal.
            val step: (Long) -> Boolean = step@{ frame ->
                // Carry the time since finger-up into the first frame. A normal
                // animateDecay starts at zero on that frame, leaving a one-frame
                // pause. Ignore unrelated virtual clock epochs and long stalls.
                if (start == Long.MIN_VALUE) {
                    start = if (frame - releasedAt in 0L..32_000_000L) releasedAt else frame
                }
                val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                val elapsed = if (scale > 0f) ((frame - start) / scale).toLong() else decay.durationNanos
                val value = decay.getValueFromNanos(elapsed)
                val velocityLeft = decay.getVelocityFromNanos(elapsed)
                val state = getScrollState()
                val delta = value - lastValue
                val consumed = state.dispatchRawDelta(delta)
                lastValue = value
                if (abs(velocityLeft) < MinFlingStopVelocity || elapsed >= decay.durationNanos) return@step false
                val cannotConsumeMore = !(velocityLeft < 0f && state.canScrollBackward ||
                    velocityLeft > 0f && state.canScrollForward)
                if (abs(delta - consumed) > 0.5f || cannotConsumeMore) {
                    // ScrollableState positive velocity scrolls content upward (negative screen translationY)
                    onBoundaryFling?.invoke(-velocityLeft)
                    return@step false
                }
                true
            }
            var moving = true
            while (moving) moving = withFrameNanos(step)
        }
        flingJob = job
        job.invokeOnCompletion {
            if (flingJob === job) flingJob = null
        }
    }
}

@Composable
fun rememberOverscrollController(): OverscrollController {
    val scope = rememberCoroutineScope()
    return remember(scope) { OverscrollController(scope) }
}

/**
 * @see overScrollOutOfBound
 */
fun Modifier.overScrollVertical(
    nestedScrollToParent: Boolean = true,
    scrollEasing: ((currentOffset: Float, newOffset: Float) -> Float)? = null,
    springStiff: Float = OutBoundSpringStiff,
    springDamp: Float = OutBoundSpringDamp,
    controller: OverscrollController? = null,
): Modifier = overScrollOutOfBound(
    isVertical = true,
    nestedScrollToParent = nestedScrollToParent,
    scrollEasing = scrollEasing,
    springStiff = springStiff,
    springDamp = springDamp,
    controller = controller,
)

/**
 * @see overScrollOutOfBound
 */
fun Modifier.overScrollHorizontal(
    nestedScrollToParent: Boolean = true,
    scrollEasing: ((currentOffset: Float, newOffset: Float) -> Float)? = null,
    springStiff: Float = OutBoundSpringStiff,
    springDamp: Float = OutBoundSpringDamp,
    controller: OverscrollController? = null,
): Modifier = overScrollOutOfBound(
    isVertical = false,
    nestedScrollToParent = nestedScrollToParent,
    scrollEasing = scrollEasing,
    springStiff = springStiff,
    springDamp = springDamp,
    controller = controller,
)

/**
 * OverScroll effect for scrollable Composable .
 *
 * - You should call it before Modifiers with similar semantics such as [Modifier.scrollable], so that nested scrolling can work normally
 * - You should use it with [rememberOverscrollFlingBehavior]
 * @Author: cormor
 * @Email: cangtiansuo@gmail.com
 * @param isVertical is vertical, or horizontal ?
 * @param nestedScrollToParent Whether to dispatch nested scroll events to parent
 * @param scrollEasing U can refer to [DefaultParabolaScrollEasing], The incoming values are the currently existing overscroll Offset
 * and the new offset from the gesture.
 * modify it to cooperate with [springStiff] to customize the sliding damping effect.
 * The current default easing comes from iOS, you don't need to modify it!
 * @param springStiff springStiff for overscroll effect，For better user experience, the new value is not recommended to be higher than[Spring.StiffnessMediumLow]
 * @param springDamp springDamp for overscroll effect，generally do not need to set
 */
@Suppress("NAME_SHADOWING")
fun Modifier.overScrollOutOfBound(
    isVertical: Boolean = true,
    nestedScrollToParent: Boolean = true,
    scrollEasing: ((currentOffset: Float, newOffset: Float) -> Float)?,
    springStiff: Float = OutBoundSpringStiff,
    springDamp: Float = OutBoundSpringDamp,
    controller: OverscrollController? = null,
): Modifier = composed {
    val nestedScrollToParent by rememberUpdatedState(nestedScrollToParent)
    val scrollEasing by rememberUpdatedState(scrollEasing ?: DefaultParabolaScrollEasing)
    val springStiff by rememberUpdatedState(springStiff)
    val springDamp by rememberUpdatedState(springDamp)
    val isVertical by rememberUpdatedState(isVertical)
    val dispatcher = remember { NestedScrollDispatcher() }
    val bounceScope = rememberCoroutineScope()
    var offset by remember { mutableFloatStateOf(0f) }

    val nestedConnection = remember {
        object : NestedScrollConnection {
            val visibilityThreshold = OverscrollVisibilityThreshold
            var lastFlingAnimator: Animatable<Float, AnimationVector1D>? = null
            var bounceJob: Job? = null

            fun stopBounce() {
                bounceJob?.cancel()
                bounceJob = null
                val animator = lastFlingAnimator
                if (animator != null && animator.isRunning) {
                    bounceScope.launch { animator.stop() }
                }
            }

            fun launchBoundaryBounce(initialVelocity: Float) {
                if (abs(offset) < visibilityThreshold && abs(initialVelocity) < MinFlingStopVelocity) {
                    offset = 0f
                    return
                }
                bounceJob?.cancel()
                val direction = when {
                    abs(offset) >= visibilityThreshold -> sign(offset)
                    else -> sign(initialVelocity)
                }
                bounceJob = bounceScope.launch {
                    val animator = Animatable(offset).apply {
                        when {
                            direction > 0f -> updateBounds(lowerBound = 0f)
                            direction < 0f -> updateBounds(upperBound = 0f)
                        }
                    }
                    lastFlingAnimator = animator
                    animator.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(springDamp, springStiff, visibilityThreshold),
                        initialVelocity = initialVelocity
                    ) {
                        offset = scrollEasing(offset, value - offset)
                    }
                    if (abs(offset) <= visibilityThreshold) {
                        offset = 0f
                    }
                }
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Found fling behavior in the wrong direction.
                if (source != NestedScrollSource.UserInput) {
                    return dispatcher.dispatchPreScroll(available, source)
                }
                controller?.cancelFling()
                stopBounce()
                val realAvailable = when {
                    nestedScrollToParent -> available - dispatcher.dispatchPreScroll(
                        available,
                        source
                    )

                    else -> available
                }
                val realOffset = if (isVertical) realAvailable.y else realAvailable.x

                val isSameDirection = sign(realOffset) == sign(offset)
                if (abs(offset) <= visibilityThreshold || isSameDirection) {
                    return available - realAvailable
                }
                val offsetAtLast = scrollEasing(offset, realOffset)
                // sign changed, coerce to start scrolling and exit
                return if (sign(offset) != sign(offsetAtLast)) {
                    offset = 0f
                    if (isVertical) {
                        Offset(
                            x = available.x - realAvailable.x,
                            y = available.y - realAvailable.y + realOffset
                        )
                    } else {
                        Offset(
                            x = available.x - realAvailable.x + realOffset,
                            y = available.y - realAvailable.y
                        )
                    }
                } else {
                    offset = offsetAtLast
                    if (isVertical) {
                        Offset(x = available.x - realAvailable.x, y = available.y)
                    } else {
                        Offset(x = available.x, y = available.y - realAvailable.y)
                    }
                }
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                // Found fling behavior in the wrong direction.
                if (source != NestedScrollSource.UserInput) {
                    return dispatcher.dispatchPostScroll(consumed, available, source)
                }
                val realAvailable = when {
                    nestedScrollToParent -> available - dispatcher.dispatchPostScroll(
                        consumed,
                        available,
                        source
                    )

                    else -> available
                }
                val realDelta = if (isVertical) realAvailable.y else realAvailable.x
                if (realDelta != 0f) {
                    offset = scrollEasing(offset, realDelta)
                }
                return if (isVertical) {
                    Offset(x = available.x - realAvailable.x, y = available.y)
                } else {
                    Offset(x = available.x, y = available.y - realAvailable.y)
                }
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                stopBounce()
                val parentConsumed = when {
                    nestedScrollToParent -> dispatcher.dispatchPreFling(available)
                    else -> Velocity.Zero
                }
                val realAvailable = available - parentConsumed
                var leftVelocity = if (isVertical) realAvailable.y else realAvailable.x

                if (abs(offset) >= visibilityThreshold && sign(leftVelocity) != sign(offset)) {
                    val animator = Animatable(offset).apply {
                        when {
                            leftVelocity < 0 -> updateBounds(lowerBound = 0f)
                            leftVelocity > 0 -> updateBounds(upperBound = 0f)
                        }
                    }
                    lastFlingAnimator = animator
                    leftVelocity = animator.animateTo(
                        0f,
                        spring(springDamp, springStiff, visibilityThreshold),
                        leftVelocity
                    ) {
                        offset = scrollEasing(offset, value - offset)
                    }.endState.velocity
                }
                return if (isVertical) {
                    Velocity(parentConsumed.x, y = available.y - leftVelocity)
                } else {
                    Velocity(available.x - leftVelocity, y = parentConsumed.y)
                }
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val realAvailable = when {
                    nestedScrollToParent -> available - dispatcher.dispatchPostFling(
                        consumed,
                        available
                    )

                    else -> available
                }
                val initialVelocity = if (isVertical) realAvailable.y else realAvailable.x
                // 异步执行弹性回弹，立即释放 Scrollable 的 fling 锁定，避免回弹尾段吞掉首次点击
                launchBoundaryBounce(initialVelocity)
                return if (isVertical) {
                    Velocity(x = available.x - realAvailable.x, y = available.y)
                } else {
                    Velocity(x = available.x, y = available.y - realAvailable.y)
                }
            }
        }
    }

    DisposableEffect(controller, nestedConnection) {
        if (controller != null) {
            controller.onBoundaryFling = { velocity ->
                nestedConnection.launchBoundaryBounce(velocity)
            }
        }
        onDispose {
            if (controller != null) {
                controller.onBoundaryFling = null
            }
        }
    }

    this
        .then(
            if (controller != null) {
                Modifier.pointerInput(controller) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) {
                                // 按下瞬间停止惯性滑行但不消费事件，使滑动中可直接触发首击
                                controller.cancelFling()
                            }
                        }
                    }
                }
            } else {
                Modifier
            }
        )
        .clipToBounds()
        .nestedScroll(nestedConnection, dispatcher)
        .graphicsLayer {
            if (isVertical) translationY = offset else translationX = offset
        }
}

/**
 * You should use it with [overScrollVertical]
 * @param decaySpec Defaults to [rememberSplineBasedDecay] for a crisp Android/iOS deceleration curve without a long sub-pixel tail
 * @param controller Optional [OverscrollController] shared with [overScrollVertical]/[overScrollHorizontal] to enable tap-through during flings
 * @param getScrollState Pass in your [ScrollableState], for [LazyColumn]/[LazyRow] , it's [LazyListState]
 */
@Composable
fun rememberOverscrollFlingBehavior(
    decaySpec: DecayAnimationSpec<Float> = rememberSplineBasedDecay(),
    controller: OverscrollController? = null,
    getScrollState: () -> ScrollableState,
): FlingBehavior = remember(decaySpec, controller, getScrollState) {
    object : FlingBehavior {
        /**
         * - We should check it every frame of fling
         * - Should stop fling when returning true and return the remaining speed immediately.
         * - Without this detection, scrollBy() will continue to consume velocity,
         * which will cause a velocity error in nestedScroll.
         */
        private val Float.canNotBeConsumed: Boolean // this is Velocity
            get() {
                val state = getScrollState()
                return !(this < 0 && state.canScrollBackward || this > 0 && state.canScrollForward)
            }

        override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
            if (initialVelocity.canNotBeConsumed) {
                return initialVelocity
            }
            if (controller != null) {
                if (abs(initialVelocity) >= MinFlingStopVelocity) {
                    controller.startDetachedFling(
                        initialVelocity = initialVelocity,
                        decaySpec = decaySpec,
                        getScrollState = getScrollState
                    )
                    return 0f
                }
                return initialVelocity
            }
            return if (abs(initialVelocity) >= MinFlingStopVelocity) {
                var velocityLeft = initialVelocity
                var lastValue = 0f
                AnimationState(
                    initialValue = 0f,
                    initialVelocity = initialVelocity,
                ).animateDecay(decaySpec) {
                    val delta = value - lastValue
                    val consumed = scrollBy(delta)
                    lastValue = value
                    velocityLeft = this.velocity
                    // avoid rounding errors and stop if anything is unconsumed or velocity is visually stopped
                    if (abs(delta - consumed) > 0.5f || velocityLeft.canNotBeConsumed) {
                        cancelAnimation()
                    } else if (abs(velocityLeft) < MinFlingStopVelocity) {
                        velocityLeft = 0f
                        cancelAnimation()
                    }
                }
                velocityLeft
            } else {
                initialVelocity
            }
        }
    }
}
