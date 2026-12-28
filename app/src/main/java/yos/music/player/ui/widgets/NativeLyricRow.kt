package yos.music.player.ui.widgets

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.*
import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.code.utils.lrc.YosLyricToken
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.theme.YosRoundedCornerShape
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal const val BACKGROUND_VOCAL_FONT_SCALE = 0.78f

internal data class NativeLyricGlyph(
    val left: Float, val right: Float, val top: Float, val bottom: Float,
    val motion: NativeWordMotion, val whitespace: Boolean,
    val highlightStart: Float = 0f, val highlightEnd: Float = 1f,
    val upliftMotion: NativeWordMotion = motion, val rtl: Boolean = false,
    val textOffset: Int = 0, val emphasisDelayMs: Float = 0f,
    val emphasisMotion: NativeWordMotion = motion,
    val emphasisIndex: Int = 0, val emphasisCount: Int = 1,
    val emphasisCenterX: Float = (left + right) * 0.5f,
    val emphasisWordWidth: Float = right - left,
    val textEnd: Int = textOffset + 1,
    val inkLeft: Float = left, val baseline: Float = bottom,
    val independentInk: Boolean = false,
    /** 本行意义上的长音（见 [nativeEmphaticNotes]），只在排版时算一次 */
    val emphatic: Boolean = false,
    val visualLine: Int = 0
)

internal data class NativeLyricVisualRow(val glyphs: List<NativeLyricGlyph>, val left: Float,
    val right: Float, val feather: Float, val rtl: Boolean) {
    private var gradient: android.graphics.LinearGradient? = null
    private var fromColor = 0
    private var toColor = 0
    private val fieldPlacement = android.graphics.Matrix()
    fun colorField(edge: Float, feather: Float, from: Int, to: Int): android.graphics.Shader {
        if (gradient == null || fromColor != from || toColor != to) {
            fromColor = from; toColor = to
            gradient = android.graphics.LinearGradient(0f, 0f, 1f, 0f,
                from, to, android.graphics.Shader.TileMode.CLAMP)
        }
        fieldPlacement.setScale(feather * 2f, 1f)
        fieldPlacement.postTranslate(edge - feather, 0f)
        gradient!!.setLocalMatrix(fieldPlacement)
        return gradient!!
    }
}
internal data class NativeLyricParagraph(val layout: TextLayoutResult, val glyphs: List<NativeLyricGlyph>,
    val rows: List<NativeLyricVisualRow> = emptyList()) {
    val surface by lazy(LazyThreadSafetyMode.NONE) { NativeLyricSurface(layout) }
    // Prepared with shaping, rather than scanned for every frame/redraw.
    val quietBeforeMs = glyphs.minOfOrNull { it.motion.startMs }?.minus(1000f) ?: Float.NEGATIVE_INFINITY
    val quietAfterMs = glyphs.maxOfOrNull { it.motion.endMs }?.plus(1000f) ?: Float.POSITIVE_INFINITY
    val fontSizePx = with(layout.layoutInput.density) {
        if (layout.layoutInput.style.fontSize.isSp) layout.layoutInput.style.fontSize.toPx() else 16.sp.toPx()
    }
    val lastNoteEnd = glyphs.maxOfOrNull { it.motion.endMs } ?: 0f
    val emphasisQuietAfterMs = maxOf(quietAfterMs, glyphs.asSequence()
        .filter { !it.whitespace && !it.rtl && it.emphatic }
        .maxOfOrNull {
            nativeTtmlEmphasisEndMs(it.emphasisMotion.startMs, it.emphasisMotion.endMs,
                it.emphasisCount, it.emphasisMotion.endMs >= lastNoteEnd - 1f)
        } ?: quietAfterMs)
}

private val nativeLatinWords = Regex("[\\p{IsLatin}\\p{M}\\p{N}]+(?:['’\\-][\\p{IsLatin}\\p{M}\\p{N}]+)*")

private const val EMPHASIS_MEDIAN_RATIO = 1.8f
private const val EMPHASIS_MIN_SYLLABLE_MS = 600f

/**
 * 哪些音算长音（以 emphasisMotion 为单位：中文一个 token，拉丁文一个整词）：
 * 1. 时长 ≥ 1s；
 * 2. 本行至少 3 个音时，还要 ≥ 本行中位时长 × 1.8——慢歌里人人都超 1s 时不再全行发光；
 * 3. 拼接自多个音节的词，至少有一个音节自身 ≥ 600ms，
 *    三个短音节凑够 1s 的词不算长音（与中文逐字标准一致）。
 */
internal fun nativeEmphaticNotes(glyphs: List<NativeLyricGlyph>): Set<NativeWordMotion> {
    val units = glyphs.asSequence().filter { !it.whitespace }.groupBy { it.emphasisMotion }
    if (units.isEmpty()) return emptySet()
    val durations = units.keys.map { it.endMs - it.startMs }.sorted()
    val median = if (durations.size % 2 == 1) durations[durations.size / 2]
        else (durations[durations.size / 2 - 1] + durations[durations.size / 2]) / 2f
    return units.filter { (note, members) ->
        val duration = note.endMs - note.startMs
        // 音节 = 源 token，裁剪到词范围内（一个 token 含多词时只算本词部分）
        val longestSyllable = members.maxOf {
            minOf(it.motion.endMs, note.endMs) - maxOf(it.motion.startMs, note.startMs)
        }
        duration >= NATIVE_TTML_MIN_NOTE_MS &&
            (durations.size < 3 || duration >= median * EMPHASIS_MEDIAN_RATIO) &&
            longestSyllable >= EMPHASIS_MIN_SYLLABLE_MS
    }.keys
}

/** Before layout, source-token bounds also cover words joined across syllable tokens. */
internal fun nativeLyricEmphasisEndMs(tokens: List<YosLyricToken>): Float {
    val lastNoteEnd = tokens.maxOfOrNull { it.endMs } ?: return Float.NEGATIVE_INFINITY
    val single = tokens.singleOrNull()
    if (single != null && single.endMs <= single.startMs) return lastNoteEnd
    val text = single?.text ?: tokens.joinToString("") { it.text }
    var word = nativeLatinWords.find(text)
    var wordStart = Float.POSITIVE_INFINITY
    var wordEnd = Float.NEGATIVE_INFINITY
    var wordCount = 0
    var end = lastNoteEnd
    var offset = 0
    // A token can span many words and a word can span multiple tokens. Walk
    // their UTF-16 boundaries together, segmenting each token only once.
    for (token in tokens) {
        val parts = lyricGraphemeRanges(token.text)
        val count = parts.count { part -> part.any { !token.text[it].isWhitespace() } }
        if (count > 0) end = maxOf(end, nativeTtmlEmphasisEndMs(token.startMs, token.endMs,
            count, token.endMs >= lastNoteEnd - 1f))
        val tokenEnd = offset + token.text.length
        var part = 0
        while (word != null && word.range.first < tokenEnd) {
            val range = word.range
            wordStart = minOf(wordStart, token.startMs)
            wordEnd = maxOf(wordEnd, token.endMs)
            while (part < parts.size && offset + parts[part].first <= range.last) {
                if (offset + parts[part].first >= range.first) wordCount++
                part++
            }
            if (range.last >= tokenEnd) break
            end = maxOf(end, nativeTtmlEmphasisEndMs(wordStart, wordEnd, wordCount, wordEnd >= lastNoteEnd - 1f))
            wordStart = Float.POSITIVE_INFINITY
            wordEnd = Float.NEGATIVE_INFINITY
            wordCount = 0
            word = word.next()
        }
        offset = tokenEnd
    }
    return end
}

/** Geometry is built only when text, font or constraints change. Shaping remains paragraph based. */
internal fun nativeLyricParagraph(layout: TextLayoutResult, tokens: List<YosLyricToken>): NativeLyricParagraph {
    val text = layout.layoutInput.text.text
    val glyphs = ArrayList<NativeLyricGlyph>()
    var tokenOffset = 0
    var previousEnd = Float.NEGATIVE_INFINITY
    val lastNoteEnd = tokens.maxOfOrNull { max(it.endMs, it.startMs + 1f) } ?: 0f
    tokens.forEach { token ->
        val startOffset = tokenOffset
        tokenOffset += token.text.length
        val firstGlyph = glyphs.size
        val motion = NativeWordMotion(token.startMs, max(token.endMs, token.startMs + 1f),
            if (previousEnd == Float.NEGATIVE_INFINITY || token.startMs - previousEnd <= 180f) 160f else 0f)
        previousEnd = max(previousEnd, token.endMs)
        lyricGraphemeRanges(token.text).forEach { range ->
            val offset = startOffset + range.first
            if (offset >= text.length) return@forEach
            val bounds = layout.getBoundingBox(offset)
            val visualLine = layout.getLineForOffset(offset)
            // A single paragraph still handles ligatures, bidi and fallback fonts.
            var left = bounds.left
            var right = bounds.right
            for (part in range.first..range.last) {
                val partOffset = startOffset + part
                if (partOffset < text.length && layout.getLineForOffset(partOffset) == visualLine) {
                    val box = layout.getBoundingBox(partOffset)
                    left = min(left, box.left); right = max(right, box.right)
                }
            }
            if (right > left) glyphs += NativeLyricGlyph(left, right, layout.getLineTop(visualLine),
                layout.getLineBottom(visualLine), motion,
                range.all { token.text[it].isWhitespace() },
                rtl = layout.getBidiRunDirection(offset) == ResolvedTextDirection.Rtl, textOffset = offset,
                textEnd = (startOffset + range.last + 1).coerceAtMost(text.length),
                inkLeft = left, baseline = layout.getLineBaseline(visualLine),
                independentInk = range.any { token.text[it].code in 33..126 },
                visualLine = visualLine)
        }
        // A source word can span spaces and visual lines. Allocate its sweep over
        // measured advances while keeping one uplift envelope for the whole word.
        val emphasizedGlyphs = (firstGlyph until glyphs.size).filter { !glyphs[it].whitespace }
        val emphasisWidth = emphasizedGlyphs.sumOf { (glyphs[it].right - glyphs[it].left).toDouble() }.toFloat()
        emphasizedGlyphs.forEachIndexed { index, glyphIndex ->
            glyphs[glyphIndex] = glyphs[glyphIndex].copy(
                emphasisDelayMs = nativeTtmlGlyphDelayMs(index, emphasizedGlyphs.size, motion.endMs - motion.startMs,
                    terminal = motion.endMs >= lastNoteEnd - 1f),
                emphasisIndex = index, emphasisCount = emphasizedGlyphs.size, emphasisWordWidth = emphasisWidth)
        }
        val total = (firstGlyph until glyphs.size).sumOf { (glyphs[it].right - glyphs[it].left).toDouble() }.toFloat()
        var advance = 0f
        for (index in firstGlyph until glyphs.size) {
            val glyph = glyphs[index]
            val width = glyph.right - glyph.left
            val firstFraction = advance / total.coerceAtLeast(1f)
            val lastFraction = (advance + width) / total.coerceAtLeast(1f)
            val duration = motion.endMs - motion.startMs
            glyphs[index] = glyph.copy(highlightStart = firstFraction, highlightEnd = lastFraction,
                upliftMotion = NativeWordMotion(motion.startMs + duration * firstFraction,
                    motion.startMs + duration * lastFraction,
                    if (index == firstGlyph) motion.leadMs else 200f))
            advance += width
        }
    }
    // Latin letters must retain one shaped surface while moving. Source timing can
    // split a word into multiple tokens, so group by paragraph text instead.
    // Glyphs are still in source order here, including wrapped and bidi text.
    var cursor = 0
    for (word in nativeLatinWords.findAll(text)) {
        val range = word.range
        while (cursor < glyphs.size && glyphs[cursor].textOffset < range.first) cursor++
        val first = cursor
        var start = Float.POSITIVE_INFINITY
        var end = Float.NEGATIVE_INFINITY
        var width = 0.0
        while (cursor < glyphs.size && glyphs[cursor].textOffset <= range.last) {
            val glyph = glyphs[cursor++]
            start = minOf(start, glyph.upliftMotion.startMs)
            end = maxOf(end, glyph.upliftMotion.endMs)
            width += (glyph.right - glyph.left).toDouble()
        }
        val count = cursor - first
        if (count == 0) continue
        val motion = NativeWordMotion(start, end, glyphs[first].upliftMotion.leadMs)
        for (index in first until cursor) glyphs[index] = glyphs[index].copy(
            upliftMotion = motion, emphasisMotion = motion, independentInk = true,
            emphasisDelayMs = nativeTtmlGlyphDelayMs(index - first, count, end - start,
                terminal = end >= lastNoteEnd - 1f),
            emphasisIndex = index - first, emphasisCount = count, emphasisWordWidth = width.toFloat())
    }
    val emphatic = nativeEmphaticNotes(glyphs)
    for (index in glyphs.indices) if (glyphs[index].emphasisMotion in emphatic)
        glyphs[index] = glyphs[index].copy(emphatic = true)
    // Split whitespace at its centre and let each half move with its neighbour.
    // Cuts now fall in empty space, preserving j/f overhangs and word-edge ink.
    val spaced = glyphs.groupBy { it.visualLine }.values.flatMap { row ->
        val ordered = row.sortedBy { it.left }
        var previousInk: NativeLyricGlyph? = null
        var nextInk = 0
        ordered.flatMapIndexed { index, glyph ->
            if (!glyph.whitespace) {
                previousInk = glyph
                listOf(glyph)
            } else {
                if (nextInk <= index) {
                    nextInk = index + 1
                    while (nextInk < ordered.size && ordered[nextInk].whitespace) nextInk++
                }
                val before = previousInk
                val after = ordered.getOrNull(nextInk)
                val middle = (glyph.left + glyph.right) / 2f
                val fraction = (glyph.highlightStart + glyph.highlightEnd) / 2f
                listOf(glyph.copy(right = middle, highlightEnd = fraction,
                    upliftMotion = (before ?: after)?.upliftMotion ?: glyph.upliftMotion,
                    independentInk = (before ?: after)?.independentInk ?: false,
                    emphasisDelayMs = (before ?: after)?.emphasisDelayMs ?: glyph.emphasisDelayMs,
                    emphasisMotion = (before ?: after)?.emphasisMotion ?: glyph.emphasisMotion,
                    emphasisCenterX = (before ?: after)?.emphasisCenterX ?: glyph.emphasisCenterX,
                    emphasisIndex = (before ?: after)?.emphasisIndex ?: glyph.emphasisIndex,
                    emphasisCount = (before ?: after)?.emphasisCount ?: glyph.emphasisCount,
                    emphasisWordWidth = (before ?: after)?.emphasisWordWidth ?: glyph.emphasisWordWidth,
                    emphatic = (before ?: after)?.emphatic ?: false),
                    glyph.copy(left = middle, highlightStart = fraction,
                        upliftMotion = (after ?: before)?.upliftMotion ?: glyph.upliftMotion,
                        independentInk = (after ?: before)?.independentInk ?: false,
                        emphasisDelayMs = (after ?: before)?.emphasisDelayMs ?: glyph.emphasisDelayMs,
                        emphasisMotion = (after ?: before)?.emphasisMotion ?: glyph.emphasisMotion,
                        emphasisCenterX = (after ?: before)?.emphasisCenterX ?: glyph.emphasisCenterX,
                        emphasisIndex = (after ?: before)?.emphasisIndex ?: glyph.emphasisIndex,
                        emphasisCount = (after ?: before)?.emphasisCount ?: glyph.emphasisCount,
                        emphasisWordWidth = (after ?: before)?.emphasisWordWidth ?: glyph.emphasisWordWidth,
                        emphatic = (after ?: before)?.emphatic ?: false))
            }
        }
    }
    // Sort by visual coordinates, not logical order, so RTL clips partition the surface too.
    val partitioned = spaced.groupBy { it.visualLine }.values.flatMap { row ->
        val ordered = row.sortedBy { it.left }
        val lineIdx = ordered.first().visualLine.coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
        ordered.mapIndexed { index, glyph ->
            glyph.copy(left = if (index == 0) layout.getLineLeft(lineIdx)
                else (ordered[index - 1].right + glyph.left) / 2f,
                right = if (index == ordered.lastIndex) layout.getLineRight(lineIdx)
                else (glyph.right + ordered[index + 1].left) / 2f)
        }
    }
    val rows = partitioned.groupBy { it.visualLine }.values.map { row ->
        NativeLyricVisualRow(row, row.first().left, row.last().right,
            row.maxOf { it.right - it.left } * 1.2f, row.count { it.rtl } > row.size / 2)
    }
    return NativeLyricParagraph(layout, partitioned, rows)
}

private fun NativeLyricGlyph.highlightProgress(timeMs: Float): Float =
    ((motion.highlight(timeMs) - highlightStart) / (highlightEnd - highlightStart).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)

/** Each glyph has one surface: the colour field and rise move together. No dim underlay. */
internal fun DrawScope.drawNativeLyricParagraph(
    paragraph: NativeLyricParagraph, timeMs: Float, bright: Color, dim: Color,
    upliftPx: Float, highlight: Boolean = true, feathered: Boolean = true,
    lineHighlight: NativeLineHighlight? = null, ttmlEffects: Boolean = false, effectStrength: Float = 1f,
    // 长音强调（辉光/放大/上浮）。ttmlEffects 只管拉丁词独立着墨，强调另需显式逐字时长。
    emphasis: Boolean = ttmlEffects
) {
    // At full press all letters share the same fill and baseline, including
    // wrapped Latin words that normally use individual animated masks.
    if (effectStrength <= 0f && upliftPx == 0f && bright == dim) {
        paragraph.surface.drawSolid(this, bright, 0f)
        return
    }
    if (lineHighlight != null) {
        // Line-only lyrics share one colour across all wrapped fragments. Keep
        // this before the quiet-row shortcut: a long gap can outlive word timing
        // while the outgoing line still needs its full brightness transition.
        val strength = if (highlight) lineHighlight.strengthAt(timeMs) else 0f
        val color = when {
            strength <= 0f -> dim
            strength >= 1f -> bright
            else -> lerp(dim, bright, strength)
        }
        // Line timing changes only the colour; keep the whole paragraph's baseline fixed.
        paragraph.surface.drawSolid(this, color, 0f)
        return
    }
    // Settled rows have one colour and one vertical offset. Draw the shaped
    // paragraph once instead of clipping/redrawing it for each visual row/word.
    // Emphasis tails can outlive the note, so wait for their envelope too.
    val settledAfterMs = if (emphasis && highlight && effectStrength > 0f)
        paragraph.emphasisQuietAfterMs else paragraph.quietAfterMs
    if (timeMs <= paragraph.quietBeforeMs || timeMs >= settledAfterMs) {
        val finished = timeMs >= settledAfterMs
        val lit = highlight && finished
        paragraph.surface.drawSolid(this, if (lit) bright else dim, if (finished) upliftPx else 0f)
        return
    }
    val sweep = highlight && bright != dim
    for (row in paragraph.rows) {
        val glyphs = row.glyphs
        if (glyphs.isEmpty() || row.right <= row.left) continue
        val feather = if (feathered) max(row.feather, 8.dp.toPx()) else 0.1f
        var cursor = if (row.rtl) row.right else row.left
        if (sweep) for (glyph in glyphs) {
            val start = glyph.motion.startMs + (glyph.motion.endMs - glyph.motion.startMs) * glyph.highlightStart
            if (timeMs < start) continue
            val progress = glyph.highlightProgress(timeMs)
            val candidate = if (row.rtl) glyph.right - (glyph.right - glyph.left) * progress
                else glyph.left + (glyph.right - glyph.left) * progress
            cursor = if (row.rtl) min(cursor, candidate) else max(cursor, candidate)
        }
        val edge = nativeLineHighlightEdge(row.left, row.right, cursor, feather)
        // The same colour field covers all words; it never restarts at a character
        // boundary. Only the clip/vertical motion differs between neighbouring glyphs.
        val complete = if (row.rtl) cursor <= row.left else cursor >= row.right
        val untouched = if (row.rtl) cursor >= row.right else cursor <= row.left
        // Solid endpoints also avoid shader/solid alpha rounding differences in
        // antialiased text. The animated field approaches these colours continuously.
        val colorField = if (complete || untouched) null else
            row.colorField(edge, feather,
                if (row.rtl) dim.toArgb() else bright.toArgb(),
                if (row.rtl) bright.toArgb() else dim.toArgb())
        var index = 0
        while (index < glyphs.size) {
            val first = glyphs[index]
            val rise = first.upliftMotion.uplift(timeMs) * upliftPx
            val note = first.emphasisMotion
            val noteDuration = note.endMs - note.startMs
            // Keep joined RTL scripts on their existing shaped-word path.
            val emphasize = emphasis && first.emphatic && highlight && effectStrength > 0f && !first.rtl &&
                noteDuration >= NATIVE_TTML_MIN_NOTE_MS
            val separateInk = ttmlEffects && first.independentInk && !first.rtl
            var end = index + 1
            while (!separateInk && !emphasize && end < glyphs.size &&
                !(ttmlEffects && glyphs[end].independentInk && !glyphs[end].rtl) &&
                abs(glyphs[end].upliftMotion.uplift(timeMs) * upliftPx - rise) <= 0.01f &&
                (!ttmlEffects || (glyphs[end].motion == first.motion &&
                    glyphs[end].emphasisDelayMs == first.emphasisDelayMs))) end++
            val noteTime = timeMs - first.emphasisDelayMs
            val terminal = note.endMs >= paragraph.lastNoteEnd - 1f
            val glow = if (emphasize) nativeTtmlGlowStrength(note.startMs, note.endMs, noteTime,
                terminal) * effectStrength else 0f
            // Lift runs on its own longer envelope so the rise keeps breathing
            // after the crest has passed, instead of snapping back with it.
            val lift = if (emphasize) nativeTtmlLiftStrength(note.startMs, note.endMs, noteTime,
                terminal) * effectStrength else 0f
            val visualRise = rise + if (upliftPx > 0f) nativeTtmlExtraRiseDp(lift).dp.toPx() else 0f
            val solid = if (complete) bright else dim
            if (separateInk || glow > 0f || lift > 0f) {
                val zoom = nativeTtmlEmphasisScale(glow, noteDuration, terminal,
                    first.emphasisWordWidth / paragraph.fontSizePx.coerceAtLeast(1f))
                scale(zoom, zoom, pivot = Offset(first.emphasisCenterX,
                    (first.top + first.bottom) * 0.5f - visualRise)) {
                    paragraph.surface.drawEmphasized(this, first, colorField, solid, bright, visualRise, glow)
                }
            } else {
                clipRect(first.left, first.top - rise, glyphs[end - 1].right, first.bottom - rise) {
                    if (colorField == null) paragraph.surface.drawSolid(this, solid, rise)
                    else paragraph.surface.draw(this, colorField, rise)
                }
            }
            index = end
        }
    }
}

private class NativeParagraphCache {
    var key: Any? = null
    var paragraph: NativeLyricParagraph? = null
    var topInsetPx = 0f
    var bottomInsetPx = 0f
}

@Composable
private fun NativeLyricText(
    tokens: List<YosLyricToken>, style: TextStyle, measurer: TextMeasurer,
    time: () -> Float, bright: Color, dim: Color, staticText: Boolean,
    highlight: Boolean, feathered: Boolean, uplift: Boolean,
    lineHighlight: NativeLineHighlight?, ttmlEffects: Boolean, emphasis: Boolean, feedback: () -> Float
) {
    val cache = remember { NativeParagraphCache() }
    val preparedCache = LocalNativeLyricRenderCache.current
    val timeRef = rememberUpdatedState(time)
    val feedbackRef = rememberUpdatedState(feedback)
    val text = remember(tokens) { tokens.joinToString("") { it.text } }
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val density = LocalDensity.current
    val independentStyle = remember(style, ttmlEffects, staticText, lineHighlight != null) {
        if (ttmlEffects && !staticText && lineHighlight == null) nativeIndependentGlyphStyle(style) else style
    }
    // Explicit padding reserves ascender space, without a second size callback/layout pass.
    val risePx = with(density) { 4.dp.toPx() }
    Layout(content = {
        Canvas(Modifier.fillMaxWidth()) {
            val paragraph = cache.paragraph ?: return@Canvas
            translate(top = cache.topInsetPx) {
                if (staticText) drawText(paragraph.layout, color = bright)
                else {
                    val held = feedbackRef.value().coerceIn(0f, 1f)
                    // Hover is a readable whole line. Playback timing continues underneath,
                    // while individual word rise/stroke blend gently back to the baseline.
                    drawNativeLyricParagraph(paragraph, timeRef.value(), bright, lerp(dim, bright, held),
                        if (uplift) risePx * 0.5f * (1f - held) else 0f,
                        highlight, feathered, lineHighlight, ttmlEffects, effectStrength = 1f - held,
                        emphasis = emphasis)
                }
            }
        }
    }) { children, constraints ->
        val layoutKey = NativeLyricLayoutKey(tokens, independentStyle, constraints.maxWidth,
            density.density, density.fontScale, direction, staticText, wordTiming = !staticText && lineHighlight == null)
        if (cache.key != layoutKey) {
            cache.paragraph = preparedCache?.borrow(layoutKey) ?: run {
                val result = measurer.measure(AnnotatedString(text), independentStyle,
                    constraints = Constraints(maxWidth = constraints.maxWidth), layoutDirection = direction)
                layoutKey.paragraph(result)
                // 主线程兜底构建的段落也回填仓内：回滚或重开时同样的行秒命中。
            }.also { built -> preparedCache?.put(layoutKey, built) }
            // Halo/scale are drawing effects, not extra line spacing. The row's
            // existing 10dp/14dp outer padding accommodates their visual overflow.
            cache.topInsetPx = risePx
            cache.bottomInsetPx = 2f
            cache.key = layoutKey
        }
        val result = checkNotNull(cache.paragraph).layout
        val height = constraints.constrainHeight(result.size.height + kotlin.math.ceil(cache.topInsetPx + cache.bottomInsetPx).toInt())
        val child = children.single().measure(Constraints.fixed(constraints.maxWidth, height))
        layout(child.width, child.height) { child.place(0, 0) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NativeLyricRow(
    line: YosLyricLine, tokens: List<YosLyricToken>, staticText: Boolean,
    active: Boolean, focused: Boolean, past: Boolean, blur: () -> Float, nextStart: Float?,
    seekRevision: Int = 0, nextIsCountdown: Boolean = false,
    time: () -> Float, showTranslation: Boolean, showRomaji: Boolean, mainColor: Color, subColor: Color,
    measurer: TextMeasurer, fontFamily: FontFamily?, onClick: () -> Unit, onLongClick: () -> Unit,
    interactionEnabled: Boolean = true, onPressChanged: (Boolean) -> Unit = {},
    animationsEnabled: Boolean = true,
    seekPreview: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val feedbackEnabled = interactionEnabled && !line.isCountdown
    val holding = feedbackEnabled && (pressed || hovered)
    val onPressChangedRef = rememberUpdatedState(onPressChanged)
    LaunchedEffect(feedbackEnabled, pressed) { onPressChangedRef.value(feedbackEnabled && pressed) }
    DisposableEffect(interactionSource) {
        onDispose { onPressChangedRef.value(false) }
    }
    val hoverShape = remember { YosRoundedCornerShape(14.dp) }
    val feedback = animateFloatAsState(if (holding) 1f else 0f,
        if (animationsEnabled) spring(dampingRatio = 1f, stiffness = 650f) else snap(), label = "NativeLyricPress")
    val animatedFocus by animateFloatAsState(if (focused) 1f else 0f,
        if (animationsEnabled) spring(dampingRatio = 0.9f, stiffness = 320f) else snap(), label = "NativeLyricFocus")
    // A seek changes the sweep immediately. Reset emphasis in the same composition
    // so skipped rows never draw a new sweep through their old opacity animation.
    val animatedAlpha by key(seekRevision, SettingsLibrary.EnableWordByWordLyric) {
        animateFloatAsState(if (active || staticText || !past) 1f else 0.3f,
            if (animationsEnabled) spring(dampingRatio = 1f, stiffness = 700f) else snap(), label = "NativeLyricEmphasis")
    }
    val scale = SettingsLibrary.LyricFontScale.coerceIn(0.8f, 1.2f)
    val isBg = line.isBackground
    val side = line.otherSide
    val rowFontSize = SettingsLibrary.LyricFontSize * scale * if (isBg) BACKGROUND_VOCAL_FONT_SCALE else 1f
    val style = mainTextStyle(fontFamily, rowFontSize)
        .copy(textAlign = if (side) TextAlign.End else TextAlign.Start)
    val lineByLine = !SettingsLibrary.EnableWordByWordLyric || !line.hasWordTiming
    val rowMainColor = if (isBg) mainColor.copy(alpha = mainColor.alpha * 0.78f) else mainColor
    val lineHighlight = remember(lineByLine, line.startMs, nextStart, nextIsCountdown) {
        if (lineByLine) nativePlaybackLineHighlight(line.startMs, nextStart, nextIsCountdown) else null
    }
    val highlight = SettingsLibrary.DebugLyricEnableHighlight
    val feathered = SettingsLibrary.DebugLyricEnableGlow
    val uplift = SettingsLibrary.DebugLyricEnableUplift
    val end = nextStart?.takeIf { it > line.startMs } ?: max(line.endMs, line.startMs + 1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val trailingInset = if (line.isCountdown || staticText) 29.dp else
        with(LocalDensity.current) { nativeLyricFocusTrailingInset(maxWidth.toPx(), 29.dp.toPx()).toDp() }
    Column(Modifier
        // A shrinking countdown slot would reverse the list near its end even
        // while pointer time moves forward. Scrubbing keeps its layout space fixed.
        .then(if (line.isCountdown && !seekPreview) Modifier.lyricCountdownLayout(time, line.startMs, end, centerContent = true) else Modifier)
        .padding(start = if (side) trailingInset else 29.dp, end = if (side) 29.dp else trailingInset)
        .graphicsLayer {
            // Keep the leading baseline fixed through emphasis. Growth is
            // reserved at the other edge, so layout and wrapping stay stable.
            // Read animated properties inside the layer, so display frames never
            // recompose the text tree just to scale it or change its opacity.
            val focus = if (animationsEnabled) animatedFocus else if (focused) 1f else 0f
            val focusScale = if (line.isCountdown || staticText) 1f else 1f + focus * (NATIVE_LYRIC_FOCUS_SCALE - 1f)
            // Stay inside the existing emphasis margins; pressing must not reflow text.
            scaleX = focusScale * (1f - feedback.value * 0.012f)
            scaleY = scaleX
            translationY = -1.5.dp.toPx() * feedback.value
            transformOrigin = TransformOrigin(if (side) 1f else 0f, 0.5f)
        }
        .drawWithCache {
            val inset = 8.dp.toPx()
            val outline = hoverShape.createOutline(Size(size.width + inset * 2f, size.height), layoutDirection, this)
            onDrawBehind {
                val strength = feedback.value
                if (strength > 0f) translate(left = -inset) {
                    drawOutline(outline, mainColor.copy(alpha = 0.09f * strength))
                }
            }
        }
        .graphicsLayer {
            // Keep this node in place. Removing a blur modifier during DOWN can
            // detach/cancel the click recognizer on quiet, blurred rows.
            val radius = blur()
            renderEffect = if (radius > 0.25f && !staticText && !holding)
                BlurEffect(radius.dp.toPx(), radius.dp.toPx(), TileMode.Decal) else null
        }
        .hoverable(interactionSource, enabled = feedbackEnabled)
        .combinedClickable(enabled = interactionEnabled, indication = null, interactionSource = interactionSource,
            onClick = onClick, onLongClick = onLongClick)
        .padding(top = if (isBg) 2.dp else 10.dp, bottom = if (isBg) 10.dp else 14.dp)) {
        if (line.isCountdown) {
            Canvas(Modifier.fillMaxWidth().height(40.dp)) {
                drawNativeCountdown(time(), line.startMs, end, mainColor)
            }
        } else {
            Box(Modifier.graphicsLayer {
                val playbackAlpha = when {
                    staticText || lineByLine -> 1f
                    animationsEnabled -> animatedAlpha
                    active || !past -> 1f
                    else -> 0.3f
                }
                this.alpha = playbackAlpha + (1f - playbackAlpha) * feedback.value
            }) {
                NativeLyricText(tokens, style, measurer, time, rowMainColor, rowMainColor.copy(alpha = 0.28f),
                    staticText, highlight, feathered, uplift, lineHighlight,
                    ttmlEffects = line.hasWordTiming && !lineByLine,
                    emphasis = line.ttmlEffects && !lineByLine,
                    feedback = { feedback.value })
            }
            // Apple Music 行序：原文 → 罗马音 → 翻译；样式与翻译一致（恒定低亮度、不参与强调动画）
            if (showRomaji && line.romaji.isNotBlank()) {
                Text(trimLeadingLyricSpaces(line.romaji), fontSize = (SettingsLibrary.TranslationFontSize * scale).sp,
                    lineHeight = (SettingsLibrary.TranslationFontSize * scale + 5f).sp,
                    color = subColor.copy(alpha = subColor.alpha * 0.35f),
                    fontFamily = fontFamily, fontWeight = style.fontWeight,
                    textAlign = style.textAlign,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            if (showTranslation && line.translation.isNotBlank()) {
                Text(trimLeadingLyricSpaces(line.translation), fontSize = (SettingsLibrary.TranslationFontSize * scale).sp,
                    lineHeight = (SettingsLibrary.TranslationFontSize * scale + 5f).sp,
                    color = subColor.copy(alpha = subColor.alpha * 0.35f),
                    fontFamily = fontFamily, fontWeight = style.fontWeight,
                    textAlign = style.textAlign,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
    }
    }
}
