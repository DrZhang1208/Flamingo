package yos.music.player

import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat

abstract class BaseActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        enableHighRefreshRate()
    }
}

internal fun Display.fastestRefreshRate(): Float {
    val current = mode
    return supportedModes.asSequence().filter {
        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
    }.maxOfOrNull { it.refreshRate } ?: current.refreshRate
}

internal fun ComponentActivity.enableHighRefreshRate() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val rate = display?.fastestRefreshRate() ?: return
    window.attributes = window.attributes.apply { preferredRefreshRate = rate }
}

/** The overlays share the activity window. ARR also needs a vote on its drawing view. */
@Composable
internal fun HighRefreshRateVote(view: View) {
    if (Build.VERSION.SDK_INT < 35) return
    DisposableEffect(view) {
        val previous = view.requestedFrameRate
        view.requestedFrameRate = view.display?.fastestRefreshRate() ?: View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        onDispose { view.requestedFrameRate = previous }
    }
}
