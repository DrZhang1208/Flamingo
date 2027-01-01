package yos.music.player.ui.widgets.basic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import yos.music.liquidglass.FlClashMotionSpecs
import yos.music.liquidglass.RetargetableSpring
import yos.music.liquidglass.RetargetableSpringSpec
import yos.music.liquidglass.computePopupMotionFrame

private val OpenSpring = FlClashMotionSpecs.PopupOpenSpring.let {
    RetargetableSpringSpec(stiffness = it.stiffness, dampingRatio = it.dampingRatio)
}

// A critically damped spring reaches the 0.001 rest threshold at roughly 9.23 / omega.
private val VisibilitySpring = (9230f / FlClashMotionSpecs.PopupDismissDurationMs).let { omega ->
    RetargetableSpringSpec(stiffness = omega * omega, dampingRatio = 1f)
}

/** One menu stays mounted across reversals, including its glass capture and submenu stack. */
@Stable
internal class PopupMenuMotion(private val onDismiss: () -> Unit) {
    private enum class Phase { Waiting, Showing, Closing, Finished }

    private var phase by mutableStateOf(Phase.Waiting)
    private var action: (() -> Unit)? = null
    private val bloom = RetargetableSpring(0f)
    private val visibility = RetargetableSpring(1f)

    val dismissing: Boolean get() = phase == Phase.Closing || phase == Phase.Finished
    val running: Boolean get() = phase == Phase.Closing ||
        (phase == Phase.Showing && (bloom.isActive || visibility.isActive))

    val progress: Float get() = bloom.value * visibility.value
    val frame by derivedStateOf { computePopupMotionFrame(bloom.value, visibility.value) }

    fun show(): Boolean {
        if (phase != Phase.Waiting) return false
        phase = Phase.Showing
        bloom.springTo(1f, OpenSpring)
        return true
    }

    fun dismiss(after: (() -> Unit)? = null): Boolean {
        if (dismissing) return false
        action = after
        phase = Phase.Closing
        visibility.springTo(0f, VisibilitySpring)
        return true
    }

    fun reopen(): Boolean {
        if (phase != Phase.Closing || action != null) return false
        phase = Phase.Showing
        // A second press can arrive before the first layout's show effect.
        if (bloom.target == 0f) bloom.springTo(1f, OpenSpring)
        visibility.springTo(1f, VisibilitySpring)
        return true
    }

    fun step(dtSec: Float) {
        if (!running) return
        // Pause the entrance during exit. Reversing resumes it without starting a new
        // bloom or applying the 0.8 shrink a second time to an already shrinking card.
        if (phase == Phase.Showing) bloom.step(dtSec)
        visibility.step(dtSec)
        if (phase == Phase.Closing && (!visibility.isActive || bloom.value == 0f)) {
            phase = Phase.Finished
            val selected = action
            action = null
            onDismiss()
            selected?.invoke()
        }
    }
}
