package yos.music.player.ui.widgets

import kotlin.math.abs

/**
 * Non-overshooting handoff after the pointer releases; dragging never uses this tween.
 * [durationMs] 默认 90ms 是给「松手那一刻，预览位置本就离目标很近」设计的短时长；
 * 「手动浏览后回到当前行」可能要跨很多行、距离大得多，复用同一个短时长会显得
 * 一瞬间就跳过去，所以该场景传入更长的时长。
 */
internal class LyricSeekScrollMotion(private val durationMs: Float = 90f) {
    private var start = 0f
    private var target = 0f
    private var startedAt = -1L
    var finished = true
        private set

    fun frame(currentOffset: Float, targetOffset: Float, nowMs: Long): Float {
        if (startedAt < 0 || abs(targetOffset - target) > 0.5f) {
            start = currentOffset
            target = targetOffset
            startedAt = nowMs
        }
        val progress = ((nowMs - startedAt) / durationMs).coerceIn(0f, 1f)
        finished = progress >= 1f || abs(target - start) < 0.5f
        return if (finished) target else start + (target - start) * nativeSmoothStep(progress)
    }

    fun shiftBy(delta: Float) {
        start += delta
        target += delta
    }
}
