package yos.music.player.ui.widgets

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.util.lerp
import kotlin.math.abs

/**
 * Legacy Compose-Canvas lyric highlight math and drawing helpers retained for
 * unit/instrumented test compatibility (`LyricFeedbackTest`, `LyricOverlapTest`,
 * `LyricRenderTimelineTest`, `LyricRenderingStabilityTest`, and Canvas draw tests).
 * Production lyric rendering uses `NativeLyricRow` / `NativeLyricSurface`.
 */

private const val LYRIC_INNER_PAUSE_GAP_MS = 180f
private const val UPLIFT_HEIGHT_PX = 10f
private const val UPLIFT_STAGGER_LEAD_RATIO = 0.30f
private const val UPLIFT_STAGGER_TAIL_RATIO = 0.20f
private const val UPLIFT_STAGGER_MAX_LEAD_MS = 160f
private const val UPLIFT_STAGGER_MAX_TAIL_MS = 80f

// 字符裁剪区域的水平缓冲，解决字形溢出（如 J 的左侧投影）导致的跨字符高亮泄漏
private const val CHAR_CLIP_HORIZONTAL_PAD_PX = 2f

private const val LYRIC_PROGRESS_EASE_FULL_MS = 90f
private const val LYRIC_PROGRESS_EASE_NONE_MS = 260f

@Stable
internal data class CharLayoutInfo(
    val textOffset: Int,
    val debugChar: Char?,
    val isWhitespace: Boolean,
    val startMs: Float,
    val endMs: Float,
    val xStartPx: Float,
    val xEndPx: Float,
    val visualLine: Int,
    val upliftStartMs: Float,
    val upliftEndMs: Float,
    val upliftXStartPx: Float,
    val upliftXEndPx: Float,
) {
    fun upliftKey(): String =
        "$visualLine:$upliftStartMs:$upliftEndMs:$upliftXStartPx:$upliftXEndPx"
}

internal data class HighlightMask(
    val completed: Boolean,
    val activeVisualLine: Int,
    val fullyDoneVisualLines: IntRange,
    val maskRightPx: Float,
    val innerFeatherPx: Float,
    val glowWidthPx: Float,
    val highlightLimitPx: Float = Float.POSITIVE_INFINITY,
) {
    /** Back-compat view: the visual line carrying the mask edge. */
    val visualLine: Int get() = activeVisualLine
}

private data class UpliftRun(
    val startIndex: Int,
    val endExclusive: Int,
    val visualLine: Int,
    val startMs: Float,
    val endMs: Float,
)

internal fun staggerUpliftTiming(chars: List<CharLayoutInfo>): List<CharLayoutInfo> {
    if (chars.isEmpty()) return chars
    val staggered = chars.toMutableList()
    val runs = mutableListOf<UpliftRun>()
    var runStart = 0
    while (runStart < staggered.size) {
        val current = staggered[runStart]
        var runEnd = runStart + 1
        while (runEnd < staggered.size && staggered[runEnd].upliftKey() == current.upliftKey()) runEnd++
        runs += UpliftRun(
            startIndex = runStart,
            endExclusive = runEnd,
            visualLine = current.visualLine,
            startMs = current.upliftStartMs,
            endMs = current.upliftEndMs,
        )
        runStart = runEnd
    }

    runs.forEachIndexed { index, run ->
        val durationMs = (run.endMs - run.startMs).coerceAtLeast(0f)
        val leadMs = minOf(durationMs * UPLIFT_STAGGER_LEAD_RATIO, UPLIFT_STAGGER_MAX_LEAD_MS)
        val tailMs = minOf(durationMs * UPLIFT_STAGGER_TAIL_RATIO, UPLIFT_STAGGER_MAX_TAIL_MS)
        val previous = runs.getOrNull(index - 1)
        val next = runs.getOrNull(index + 1)
        val adjustedStart = if (previous != null && run.startMs - previous.endMs < LYRIC_INNER_PAUSE_GAP_MS) {
            maxOf(run.startMs - leadMs, previous.startMs)
        } else {
            run.startMs
        }
        val adjustedEnd = if (next != null && next.startMs - run.endMs < LYRIC_INNER_PAUSE_GAP_MS) {
            maxOf(run.endMs + tailMs, adjustedStart + 0.001f)
        } else {
            maxOf(run.endMs, adjustedStart + 0.001f)
        }
        for (charIndex in run.startIndex until run.endExclusive) {
            staggered[charIndex] = staggered[charIndex].copy(
                upliftStartMs = adjustedStart,
                upliftEndMs = adjustedEnd,
            )
        }
    }
    return staggered
}

private fun featherForDuration(durationMs: Float): Float =
    (durationMs / 25f).coerceIn(8f, 42f)

internal fun lyricGlowWidth(durationMs: Float, glyphWidthPx: Float): Float =
    maxOf((durationMs / 12f).coerceIn(36f, 144f), glyphWidthPx * 1.6f)

private fun smoothStep(alpha: Float): Float {
    val t = alpha.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun calculateLyricProgress(
    rawAlpha: Float,
    durationMs: Float,
    smoothTiming: Boolean,
): Float {
    val clampedRaw = rawAlpha.coerceIn(0f, 1f)
    if (!smoothTiming) return clampedRaw
    val eased = smoothStep(clampedRaw)
    val easeBlend = (((LYRIC_PROGRESS_EASE_NONE_MS - durationMs) /
        (LYRIC_PROGRESS_EASE_NONE_MS - LYRIC_PROGRESS_EASE_FULL_MS)).coerceIn(0f, 1f)) * 0.35f
    return lerp(clampedRaw, eased, easeBlend)
}

internal fun calculateHighlightMask(
    chars: List<CharLayoutInfo>,
    currentTimeMs: Float,
    smoothVelocity: Boolean = true,
    enableGlow: Boolean = true,
): HighlightMask {
    val empty = HighlightMask(
        completed = false, activeVisualLine = -1, fullyDoneVisualLines = -1..-2,
        maskRightPx = 0f, innerFeatherPx = 0f, glowWidthPx = 0f
    )
    if (chars.isEmpty()) return empty

    val lastVisualLine = chars.last().visualLine

    val lineMaxDurationMs = HashMap<Int, Float>()
    val lineMaxGlyphWidth = HashMap<Int, Float>()
    for (c in chars) {
        val d = (c.endMs - c.startMs).coerceAtLeast(0f)
        val cur = lineMaxDurationMs[c.visualLine] ?: 0f
        if (d > cur) lineMaxDurationMs[c.visualLine] = d
        if (!c.isWhitespace) {
            lineMaxGlyphWidth[c.visualLine] = maxOf(
                lineMaxGlyphWidth[c.visualLine] ?: 0f, c.xEndPx - c.xStartPx
            )
        }
    }

    val lastCharEnd = chars.last().let { it.endMs.coerceAtLeast(it.startMs) }
    if (currentTimeMs >= lastCharEnd) {
        return HighlightMask(
            completed = true,
            activeVisualLine = Int.MAX_VALUE,
            fullyDoneVisualLines = 0..lastVisualLine,
            maskRightPx = chars.last().xEndPx, innerFeatherPx = 0f, glowWidthPx = 0f,
        )
    }

    val firstCharStart = chars.first().startMs
    if (currentTimeMs <= firstCharStart) {
        val firstLine = chars.first().visualLine
        val lineDur = lineMaxDurationMs[firstLine] ?: 0f
        val feather = featherForDuration(lineDur)
        val glow = lyricGlowWidth(lineDur, lineMaxGlyphWidth[firstLine] ?: 0f)
        val prerollAlpha = if (currentTimeMs >= firstCharStart - LYRIC_LINE_PREROLL_MS) {
            ((currentTimeMs - (firstCharStart - LYRIC_LINE_PREROLL_MS)) / LYRIC_LINE_PREROLL_MS)
                .coerceIn(0f, 1f)
        } else 0f
        val lineLeft = chars.first().xStartPx
        return HighlightMask(
            completed = false,
            activeVisualLine = firstLine,
            fullyDoneVisualLines = -1..-2,
            maskRightPx = lineLeft - (1f - prerollAlpha) * if (enableGlow) glow else 0f,
            innerFeatherPx = if (enableGlow) feather else 0f,
            glowWidthPx = if (enableGlow) glow else 0f,
            highlightLimitPx = nextLyricPhraseBoundary(chars, 0),
        )
    }

    var doneLineMax = -1
    var doneXRight = (chars.firstOrNull { !it.isWhitespace } ?: chars.first()).xStartPx
    var activeLine = -1
    var maskRightPx = 0f
    var innerFeather = 0f
    var glowWidth = 0f
    var highlightLimit = Float.POSITIVE_INFINITY
    for (idx in chars.indices) {
        val char = chars[idx]
        val charStart = char.startMs
        val charEnd = char.endMs.coerceAtLeast(charStart)
        val zeroWidth = (charEnd <= charStart)
        val isDone = if (zeroWidth) currentTimeMs > charStart else currentTimeMs >= charEnd

        if (char.isWhitespace) {
            continue
        }

        if (isDone) {
            doneXRight = char.xEndPx
            if (char.visualLine > doneLineMax) doneLineMax = char.visualLine
            continue
        }

        val isActive = if (zeroWidth) false else currentTimeMs > charStart
        val startX = if (char.visualLine != doneLineMax.coerceAtLeast(-1)) {
            chars.first { it.visualLine == char.visualLine }.xStartPx
        } else {
            doneXRight
        }
        val charWidth = char.xEndPx - startX
        val previousVisibleChar = (idx - 1 downTo 0)
            .asSequence()
            .map { chars[it] }
            .firstOrNull { !it.isWhitespace }
        val previousVisibleCharEnd = previousVisibleChar?.endMs?.coerceAtLeast(previousVisibleChar.startMs) ?: charStart
        val hasInnerPause = previousVisibleChar != null &&
            charStart - previousVisibleCharEnd >= LYRIC_INNER_PAUSE_GAP_MS
        val followsSpace = idx > 0 && chars[idx - 1].isWhitespace
        highlightLimit = nextLyricPhraseBoundary(chars, idx)

        if (isActive) {
            activeLine = char.visualLine
            val duration = (charEnd - charStart).coerceAtLeast(0.001f)
            val rawAlpha = ((currentTimeMs - charStart) / duration).coerceIn(0f, 1f)
            val smoothAlpha = calculateLyricProgress(
                rawAlpha = rawAlpha,
                durationMs = duration,
                smoothTiming = smoothVelocity,
            )

            maskRightPx = startX + smoothAlpha * charWidth
            val lineDur = lineMaxDurationMs[char.visualLine] ?: (charEnd - charStart)
            innerFeather = if (enableGlow) featherForDuration(lineDur) else 0f
            glowWidth = if (enableGlow) lyricGlowWidth(lineDur, lineMaxGlyphWidth[char.visualLine] ?: 0f) else 0f
            if (hasInnerPause || followsSpace) {
                val entrance = smoothStep((currentTimeMs - charStart) / minOf(240f, duration))
                glowWidth *= entrance
                innerFeather *= entrance
            }
        } else {
            if (activeLine == -1) {
                activeLine = char.visualLine
                maskRightPx = startX
                if (hasInnerPause || followsSpace) {
                    innerFeather = 0f
                    glowWidth = 0f
                } else {
                    val lineDur = lineMaxDurationMs[char.visualLine] ?: (charEnd - charStart)
                    innerFeather = if (enableGlow) featherForDuration(lineDur) else 0f
                    glowWidth = if (enableGlow) lyricGlowWidth(lineDur, lineMaxGlyphWidth[char.visualLine] ?: 0f) else 0f
                }
            }
        }
        break
    }

    if (activeLine == -1) {
        val lastChar = chars.last()
        return HighlightMask(
            completed = false,
            activeVisualLine = lastChar.visualLine,
            fullyDoneVisualLines = 0..(lastChar.visualLine - 1),
            maskRightPx = lastChar.xEndPx,
            innerFeatherPx = 0f, glowWidthPx = 0f,
        )
    }

    return HighlightMask(
        completed = false,
        activeVisualLine = activeLine,
        fullyDoneVisualLines = 0..(doneLineMax.coerceAtMost(activeLine - 1)),
        maskRightPx = maskRightPx,
        innerFeatherPx = innerFeather,
        glowWidthPx = glowWidth,
        highlightLimitPx = highlightLimit,
    )
}

private fun nextLyricPhraseBoundary(chars: List<CharLayoutInfo>, index: Int): Float {
    var previous = chars[index]
    var crossedSpace = false
    for (nextIndex in index + 1 until chars.size) {
        val next = chars[nextIndex]
        if (next.visualLine != previous.visualLine) break
        if (next.isWhitespace) { crossedSpace = true; continue }
        if (crossedSpace || next.startMs - previous.endMs >= LYRIC_INNER_PAUSE_GAP_MS) return next.xStartPx
        previous = next
    }
    return Float.POSITIVE_INFINITY
}

private fun seamlessClipBounds(
    sortedChars: List<CharLayoutInfo>,
    index: Int,
    clipLeft: Float,
    clipRight: Float,
): Pair<Float, Float> {
    val char = sortedChars[index]
    val charLeft = char.upliftXStartPx
    val charRight = char.upliftXEndPx
    val left = if (index == 0) {
        charLeft - CHAR_CLIP_HORIZONTAL_PAD_PX
    } else {
        (sortedChars[index - 1].upliftXEndPx + charLeft) / 2f
    }
    val right = if (index == sortedChars.lastIndex) {
        charRight + CHAR_CLIP_HORIZONTAL_PAD_PX
    } else {
        (charRight + sortedChars[index + 1].upliftXStartPx) / 2f
    }
    return maxOf(left, clipLeft) to minOf(right, clipRight)
}

/** Draw each glyph once, using the same geometry for dim and highlighted portions. */
internal fun DrawScope.drawTimedHighlight(
    layout: TextLayoutResult,
    masks: Map<Int, HighlightMask>,
    chars: List<CharLayoutInfo>,
    currentTimeMs: Float,
    focusedColor: Color,
    dimColor: Color,
    enableUplift: Boolean,
    preparedCharsByLine: Map<Int, List<CharLayoutInfo>>? = null,
    batchEqualUplift: Boolean = true,
) {
    for (line in 0 until layout.lineCount) {
        val mask = masks[line] ?: continue
        val lineLeft = layout.getLineLeft(line) - CHAR_CLIP_HORIZONTAL_PAD_PX
        val lineRight = layout.getLineRight(line) + CHAR_CLIP_HORIZONTAL_PAD_PX
        drawLineChars(
            layout = layout,
            chars = chars,
            currentTimeMs = currentTimeMs,
            brush = lyricSurfaceBrush(mask, lineLeft, lineRight, focusedColor, dimColor),
            visualLine = line,
            clipLeft = lineLeft,
            clipRight = lineRight,
            enableUplift = enableUplift,
            preparedChars = preparedCharsByLine?.get(line),
            batchEqualUplift = batchEqualUplift,
        )
    }
}

internal fun lyricSurfaceBrush(mask: HighlightMask, left: Float, right: Float, bright: Color, dim: Color): Brush {
    if (mask.completed) return SolidColor(bright)
    val edge = mask.maskRightPx
    val glow = mask.glowWidthPx.coerceAtLeast(0f)
    val start = minOf(left, edge)
    val end = maxOf(right, edge + glow, start + 1f)
    val width = end - start
    fun stop(x: Float) = ((x - start) / width).coerceIn(0f, 1f)
    val limit = mask.highlightLimitPx.coerceAtMost(end)
    if (limit <= start) return SolidColor(dim)
    val stops = mutableListOf(0f to bright)
    if (edge < limit) stops += stop(edge) to bright
    val featherEnd = minOf(edge + glow, limit)
    val alpha = if (glow > 0f) (1f - (featherEnd - edge) / glow).coerceIn(0f, 1f) else 1f
    stops += stop(featherEnd) to lerpColor(dim, bright, alpha)
    stops += stop(featherEnd) to dim
    stops += 1f to dim
    return Brush.horizontalGradient(*stops.toTypedArray(), startX = start, endX = end)
}

private fun calculateCharUplift(char: CharLayoutInfo, currentTimeMs: Float, enabled: Boolean = true): Float {
    if (!enabled) return 0f
    return lyricUpliftProgress(currentTimeMs, char.upliftStartMs, char.upliftEndMs) * UPLIFT_HEIGHT_PX
}

private fun DrawScope.drawLineChars(
    layout: TextLayoutResult,
    chars: List<CharLayoutInfo>,
    currentTimeMs: Float,
    brush: Brush,
    visualLine: Int,
    clipLeft: Float,
    clipRight: Float,
    enableUplift: Boolean = true,
    preparedChars: List<CharLayoutInfo>? = null,
    batchEqualUplift: Boolean = true,
) {
    val sorted = preparedChars ?: chars.filter { it.visualLine == visualLine }.distinctBy { it.upliftKey() }
    val uniformY = uniformLyricUplift(sorted, currentTimeMs, enableUplift)
    if (uniformY != null && clipRight > clipLeft) {
        val (top, bottom) = visualLineClip(layout, visualLine, uniformY)
        clipRect(clipLeft, top, clipRight, bottom) {
            drawLyricHighlightText(layout, brush, Offset(0f, -uniformY))
        }
        return
    }
    var first = 0
    while (first < sorted.size) {
        val upliftY = calculateCharUplift(sorted[first], currentTimeMs, enableUplift)
        var last = first
        if (batchEqualUplift) {
            while (last + 1 < sorted.size &&
                abs(calculateCharUplift(sorted[last + 1], currentTimeMs, enableUplift) - upliftY) <= 0.001f
            ) last++
        }
        val left = seamlessClipBounds(sorted, first, clipLeft, clipRight).first
        val right = seamlessClipBounds(sorted, last, clipLeft, clipRight).second
        if (right > left) {
            val (top, bottom) = visualLineClip(layout, visualLine, upliftY)
            clipRect(left, top, right, bottom) {
                drawLyricHighlightText(layout, brush, Offset(0f, -upliftY))
            }
        }
        first = last + 1
    }
}

private fun visualLineClip(layout: TextLayoutResult, visualLine: Int, upliftY: Float): Pair<Float, Float> {
    val line = visualLine.coerceIn(0, layout.lineCount - 1)
    val top = layout.getLineTop(line) - upliftY
    val bottom = layout.getLineBottom(line) - upliftY
    return top to bottom
}

/** Static/equally moving rows need one paragraph draw, not one per character. */
internal fun uniformLyricUplift(chars: List<CharLayoutInfo>, positionMs: Float, enabled: Boolean): Float? {
    var value: Float? = null
    for (char in chars) {
        if (char.isWhitespace) continue
        val y = calculateCharUplift(char, positionMs, enabled)
        if (value != null && abs(y - value) > 0.001f) return null
        value = y
    }
    return value
}

/** Long notes rise, hold, then settle alongside the next glyph's early start. */
internal fun lyricUpliftProgress(positionMs: Float, startMs: Float, endMs: Float): Float {
    val duration = (endMs - startMs).coerceAtLeast(220f)
    val elapsed = positionMs - startMs
    if (duration <= 900f) return smoothStep(elapsed / duration)
    val rise = smoothStep(elapsed / 650f)
    val settle = smoothStep((elapsed - (duration - 320f)) / 320f)
    return 0.8f * rise + 0.2f * settle
}

internal fun DrawScope.drawLyricHighlightText(
    layout: TextLayoutResult,
    brush: Brush,
    topLeft: Offset = Offset.Zero
) {
    // Dim text and highlight reuse the paragraph's Android TextPaint. A brush
    // with unspecified alpha inherits its last alpha, unlike a solid color pass.
    drawText(textLayoutResult = layout, brush = brush, alpha = 1f, topLeft = topLeft)
}
