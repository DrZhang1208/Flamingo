package yos.music.player.ui.widgets

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.exp

/** Retained above hidden controls; only automatic updates use a catch-up animation. */
@Stable
internal class PlayerProgressState(initialPositionMs: Float, initialDurationMs: Long) {
    private val clock = NativeLyricClock(initialPositionMs)
    private val seek = SeekProgressPresentation(initialPositionMs)
    private val liveMotion = SeekProgressReturnMotion()
    private var resumePending = true
    private var lastLiveMs = initialPositionMs
    private var lastBufferFrameMs = -1L
    var positionMs by mutableFloatStateOf(initialPositionMs)
        private set
    var durationMs by mutableLongStateOf(initialDurationMs)
    // 已缓冲进度（毫秒）：仅用于绘制缓冲条，不参与播放位置/拖拽逻辑；
    // 采样点按 80ms 节流更新，与播放位置同一来源同一帧提交，避免相互撕裂。
    // 展示值朝采样目标做指数平滑，缓冲条每次增长都是连续动画，不是整块跳变。
    private var bufferedTargetMs = initialPositionMs
    private var bufferResumePending = true
    private var hasBufferTarget = false
    var bufferedPositionMs by mutableFloatStateOf(initialPositionMs)
        private set
    var dragging by mutableStateOf(false)
        private set
    val livePositionMs: Float get() = clock.positionMs
    val isSeekTransitioning: Boolean get() = seek.isTransitioning

    fun restartFrames() {
        clock.restartFrames()
        resumePending = true
        // 离开/返回页面期间的缓冲进度跳变不是真实的连续下载过程，直接对齐，不补动画
        bufferResumePending = true
        hasBufferTarget = false
    }

    /** 更新缓冲目标；展示值在下一次 frame() 里朝它做平滑过渡，而不是直接赋值跳变 */
    fun updateBufferedTarget(target: Float) {
        bufferedTargetMs = target
        hasBufferTarget = true
    }

    fun frame(nowMs: Long, playing: Boolean, speed: Float, report: Float?): Float {
        val live = bounded(clock.frame(nowMs, playing, speed, report))
        val target = seek.frame(nowMs, live)
        if (dragging || seek.isTransitioning) {
            liveMotion.reset()
            positionMs = bounded(target)
        } else {
            if (resumePending || abs(live - lastLiveMs) > 500f) liveMotion.start(positionMs, nowMs)
            positionMs = bounded(liveMotion.frame(nowMs, target))
        }
        resumePending = false
        lastLiveMs = live
        if (hasBufferTarget) bufferedPositionMs = nextBufferedFrame(nowMs)
        return positionMs
    }

    private fun nextBufferedFrame(nowMs: Long): Float {
        val elapsed = if (lastBufferFrameMs < 0L) 0f else (nowMs - lastBufferFrameMs).coerceIn(0L, 200L).toFloat()
        lastBufferFrameMs = nowMs
        if (bufferResumePending) {
            bufferResumePending = false
            return bufferedTargetMs
        }
        val diff = bufferedTargetMs - bufferedPositionMs
        if (abs(diff) < 1f || elapsed <= 0f) return if (abs(diff) < 1f) bufferedTargetMs else bufferedPositionMs
        // 指数平滑：约 350ms 时间常数追上目标，缓冲条每次增长都是连续滑动，不是整块跳变
        val rate = 1f - exp(-elapsed / 350f)
        return bufferedPositionMs + diff * rate
    }

    fun begin() {
        liveMotion.reset()
        seek.begin()
        dragging = true
    }

    fun preview(position: Float, cancelled: Boolean, nowMs: Long): Float {
        positionMs = seek.preview(positionMs, position, cancelled, nowMs)
        return positionMs
    }

    fun finish(committedMs: Float?, nowMs: Long): Float {
        positionMs = seek.finish(positionMs, committedMs, nowMs)
        if (committedMs != null) {
            clock.seek(committedMs, nowMs)
            lastLiveMs = committedMs
        }
        dragging = false
        resumePending = false
        liveMotion.reset()
        return positionMs
    }

    private fun bounded(value: Float) = if (durationMs > 0L) value.coerceIn(0f, durationMs.toFloat()) else value.coerceAtLeast(0f)

    companion object {
        val Saver = listSaver<PlayerProgressState, Any>(
            save = { listOf(it.positionMs, it.durationMs) },
            restore = { PlayerProgressState((it[0] as Number).toFloat(), (it[1] as Number).toLong()) }
        )
    }
}
