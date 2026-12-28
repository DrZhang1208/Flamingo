package yos.music.player.ui.widgets

import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.effectiveLyricTimingOffsetMs
import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.code.utils.lrc.YosMediaEvent
import yos.music.player.code.utils.lrc.YosUIConfig
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.NowPlayingLyricState
import kotlin.math.abs

private const val MAX_INLINE_LYRIC_LINES = 512

/** Native lyrics page. Parsing belongs to the controller; presentation owns its clock and motion. */
@Composable
fun YosLyricView(
    lyricStateLambda: () -> NowPlayingLyricState,
    liveTimeLambda: () -> Int,
    mediaEvent: YosMediaEvent,
    translationLambda: () -> Boolean = { true },
    romajiLambda: () -> Boolean = { true },
    blurLambda: () -> Boolean = { false },
    uiConfig: YosUIConfig = YosUIConfig(),
    weightLambda: () -> Boolean,
    modifier: Modifier,
    userScrollEnabled: Boolean = true,
    interactionEnabled: Boolean = true,
    renderActive: Boolean = true,
    onLineLongPress: (Int) -> Unit = {},
    onBackClick: () -> Unit,
    seekPreviewState: LyricSeekPreviewState? = null
) {
    val canInteract = interactionEnabled && renderActive
    val interactionAllowed = androidx.compose.runtime.rememberUpdatedState(canInteract)
    val lyricStateSource = rememberUpdatedState(lyricStateLambda)
    val presentationState = remember {
        lyricPresentationState { lyricStateSource.value() }
    }
    val lyricState = presentationState.value
    val entries = lyricState.entries
    val renderCache = LocalNativeLyricRenderCache.current ?: remember { NativeLyricRenderCache() }
    val preparedDocument = if (entries.size > MAX_INLINE_LYRIC_LINES) {
        val prepared = remember(entries, renderCache) { mutableStateOf(renderCache.documentFor(entries)) }
        val ready = prepared.value
        if (ready == null) {
            // Large transcripts can take longer than a frame to index on first open.
            // Keep the pane measured without showing the empty-lyrics message.
            LaunchedEffect(prepared) { prepared.value = renderCache.prepare(entries) }
            Box(modifier.fillMaxSize())
            return
        }
        ready
    } else remember(entries, renderCache) { renderCache.prepareNow(entries) }
    val document = preparedDocument.rows
    val documentLines = preparedDocument.lines
    val followTargets = preparedDocument.followTargets
    val followTimeline = preparedDocument.followTimeline
    val seekTimeline = preparedDocument.seekTimeline
    val context = LocalContext.current
    val mainColor = Color(uiConfig.mainTextBasicColor)
    val subColor = Color(uiConfig.subTextBasicColor)

    if (entries.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxHeight(if (weightLambda()) 0.56f else 1f)
                .fillMaxWidth()
                .clickable(
                    enabled = canInteract,
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onBackClick
                )
        ) {
            Text(uiConfig.noLrcText, fontSize = 18.sp, color = mainColor)
        }
        return
    }

    val columnState = remember(lyricState.trackKey, entries) {
        WavyLyricsColumnState(preparedDocument.countdownIndexes)
    }
    val pressedRows = remember(columnState) { androidx.compose.runtime.mutableStateMapOf<YosLyricLine, Boolean>() }
    val holdingLyric = renderActive && pressedRows.isNotEmpty()
    LaunchedEffect(renderActive, pressedRows) {
        if (!renderActive) pressedRows.clear()
    }
    val framePosition = remember(lyricState.trackKey) {
        mutableFloatStateOf(Snapshot.withoutReadObservation {
            lyricStateSource.value().effectivePositionMs.toFloat()
        })
    }
    val visualPosition = remember(lyricState.trackKey) {
        mutableFloatStateOf(framePosition.floatValue)
    }
    val clock = remember(lyricState.trackKey, lyricState.generation) {
        NativeLyricClock(Snapshot.withoutReadObservation {
            lyricStateSource.value().effectivePositionMs.toFloat()
        })
    }
    val seekRevision = remember(lyricState.trackKey) { mutableIntStateOf(0) }
    val previewStateRef = androidx.compose.runtime.rememberUpdatedState(seekPreviewState)
    val isSeekPreview by remember(seekPreviewState) {
        derivedStateOf(structuralEqualityPolicy()) { seekPreviewState?.positionMs != null }
    }
    val seekToLyric: (Float) -> Unit = seek@{ startMs ->
        if (!interactionAllowed.value) return@seek
        val target = startMs.toInt()
        columnState.resumeFollowing()
        val now = SystemClock.uptimeMillis()
        seekRevision.intValue++
        // Capture the travel while an active countdown still occupies its slot.
        // Updating playback first can collapse that slot during measurement,
        // leaving the later follow effect with zero distance to animate.
        val presentationTime = (target + effectiveLyricTimingOffsetMs()).toFloat()
        followTargets[followTimeline.resolve(presentationTime)]?.let {
            columnState.jumpTo(it, animateRows = columnState.waveAnchorIndex >= 0)
        }
        clock.seek(presentationTime, now)
        framePosition.floatValue = clock.positionMs
        visualPosition.floatValue = clock.visualPositionMs
        LyricsController.updatePosition(lyricState.trackKey, startMs)
        mediaEvent.onSeek(target)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val samples = LocalPlaybackFrameSampler.current ?: remember(lyricState.trackKey) { PlaybackFrameSampler() }
    LaunchedEffect(lifecycleOwner, samples, lyricState.trackKey, lyricState.generation, columnState, renderActive) {
        if (!renderActive) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            clock.restartFrames()
            var previousSample: PlaybackFrameSample? = null
            var lastCommit = previewStateRef.value?.committedSeek
            var wasSeekPreview = false
            while (isActive) {
                withFrameMillis { frameTime ->
                    val preview = previewStateRef.value
                    val commit = preview?.committedSeek
                    if (commit != null && commit != lastCommit) {
                        lastCommit = commit
                        clock.seek(commit.positionMs + effectiveLyricTimingOffsetMs(), frameTime)
                        seekRevision.intValue++
                        columnState.resumeFollowing()
                    }
                    val previewPosition = preview?.positionMs?.plus(effectiveLyricTimingOffsetMs())
                    if (previewPosition != null && !wasSeekPreview) {
                        seekRevision.intValue++
                        columnState.resumeFollowing()
                    }
                    wasSeekPreview = previewPosition != null
                    val sample = samples.at(frameTime)
                    val report = if (sample !== previousSample) {
                        previousSample = sample
                        (sample.positionMs?.toFloat() ?: liveTimeLambda().toFloat()) + effectiveLyricTimingOffsetMs()
                    } else null
                    val livePosition = clock.frame(frameTime, sample.playing, sample.speed, report)
                    // Preview is sampled every display frame, without player polling,
                    // report jitter filtering or resume smoothing delaying the finger.
                    val position = previewPosition ?: livePosition
                    if (previewPosition != null) {
                        seekTimeline.resolve(previewPosition)?.let(columnState::previewAt)
                    } else if (columnState.isSeekScrollActive) {
                        followTargets[followTimeline.resolve(position).coerceAtLeast(0)]?.let {
                            columnState.settleSeekPreviewTo(it, frameTime)
                        }
                    } else if (pressedRows.isEmpty() && abs(position - framePosition.floatValue) > SEEK_BACKWARD_JITTER_MS) {
                        followTargets[followTimeline.resolve(position)]?.let {
                            columnState.jumpTo(it, animateRows = columnState.waveAnchorIndex >= 0)
                        }
                    }
                    framePosition.floatValue = position
                    visualPosition.floatValue = previewPosition ?: clock.visualPositionMs
                }
            }
        }
    }

    // A document owns its measurements and scroll position. Font/layout changes
    // update those measurements in place instead of recreating every animated row.
    LyricPreviewResumeEffect(columnState)
    // 快速滚动时新行的首帧会在主线程惰性光栅化逐字笔画；围绕合成窗口在
    // 消息队列空闲时段预热段落，行进入视口前即命中缓存。
    val warmupHandleState = LocalNativeLyricWarmup.current
    LaunchedEffect(columnState, warmupHandleState, renderActive) {
        val state = warmupHandleState ?: return@LaunchedEffect
        // 预热句柄在文档就绪后才发布，先观察句柄再跟随合成窗口。
        snapshotFlow { state.value }.collectLatest { warmup ->
            if (warmup == null || !renderActive) return@collectLatest
            var lastRequested = -2
            snapshotFlow {
                val visible = columnState.visibleIndexes(0f)
                if (visible.isEmpty()) -1 else if (columnState.isUserScrolling) {
                    // 滚动期间预热不取消：锚点偏向行程方向的前缘，先暖到达区；
                    // 预热内部的空闲门控让滚动帧先行。
                    val (leadTop, leadBottom) = columnState.compositionLeadPx()
                    when {
                        leadBottom > 0f -> visible.last
                        leadTop > 0f -> visible.first
                        else -> (visible.first + visible.last) / 2
                    }
                } else (visible.first + visible.last) / 2
            }.collect { anchor ->
                // 锚点移动不足两行不重启请求：快甩逐帧换锚会反复取消预热，
                // 让任何一次请求都完成不了。
                if (anchor >= 0) {
                    if (abs(anchor - lastRequested) >= 2) {
                        lastRequested = anchor
                        // Up to 33 main rows, leaving room for backing vocals in the 64-entry cache.
                        warmup.requestAround(anchor, radius = 16)
                    }
                } else {
                    lastRequested = -2
                    warmup.cancelRequests()
                }
            }
        }
    }
    // Follow the same frame clock and preroll as the highlight, rather than
    // waiting for the service's later current-line notification.
    val followIndex by remember(followTimeline, framePosition) {
        derivedStateOf(structuralEqualityPolicy()) { followTimeline.resolve(framePosition.floatValue) }
    }
    val fontFamily = rememberLyricFontFamily()
    val showTranslation = translationLambda()
    val showRomaji = romajiLambda()
    LaunchedEffect(
        columnState,
        renderActive,
        followIndex,
        columnState.viewportHeightPx,
        columnState.isUserScrolling,
        columnState.isPreviewing,
        holdingLyric,
        isSeekPreview,
        columnState.isSeekScrollActive,
        showTranslation,
        showRomaji,
        fontFamily,
        SettingsLibrary.LyricFontSize,
        SettingsLibrary.TranslationFontSize,
        SettingsLibrary.LyricFontWeight,
        SettingsLibrary.LyricFontScale,
        SettingsLibrary.LyricLineBalance
    ) {
        if (!renderActive || columnState.viewportHeightPx == 0 ||
            columnState.isUserScrolling || columnState.isPreviewing || holdingLyric ||
            isSeekPreview || columnState.isSeekScrollActive) return@LaunchedEffect
        // One transition, directly to the requested line. Measurement corrections
        // are handled by the column, without delayed jumps or a next-line detour.
        val target = followTargets[followIndex.coerceAtLeast(0)] ?: return@LaunchedEffect
        columnState.followTo(target, animateRows = columnState.waveAnchorIndex >= 0)
    }

    // A new document arrives gently; playback frames never restart this entrance.
    val entrance = remember(lyricState.trackKey, entries) { Animatable(0f) }
    LaunchedEffect(entrance, renderActive) {
        if (renderActive && entrance.value < 1f) entrance.animateTo(1f, tween(210))
    }
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    key(columnState) {
    WavyLyricsColumn(
        itemCount = document.size,
        state = columnState,
        userScrollEnabled = userScrollEnabled && canInteract,
        renderActive = renderActive,
        animationsEnabled = !isSeekPreview && !columnState.isSeekScrollActive,
        // key(columnState) already isolates documents. Index keys stay unique even
        // for duets and avoid rebuilding every line's text on a track change.
        rowSpringParams = { index -> wavySpringParams(documentLines, index) },
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = entrance.value
                translationY = (1f - entrance.value) * 8.dp.toPx()
            }
            .clickable(
                    enabled = canInteract,
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onBackClick
            )
    ) { index ->
        val row = document.getOrNull(index) ?: return@WavyLyricsColumn
        val line = row.line
        val nextLine = remember(entries, row.sourceIndex) { nextDistinctLyricLine(entries, row.sourceIndex) }
        val nextStart = nextLine?.startMs
        val endMs = remember(line) { nativeLyricEffectiveEndMs(line) }
        val hasWordTiming = remember(line) { line.hasWordTiming }
        val lineState by remember(line, row.sourceIndex, followIndex, isSeekPreview, framePosition) {
            derivedStateOf(structuralEqualityPolicy()) {
                resolveNativeLyricRowState(
                    index = row.sourceIndex,
                    line = line,
                    followIndex = followIndex,
                    positionMs = framePosition.floatValue,
                    isSeekPreview = isSeekPreview,
                    endMs = endMs,
                    hasWordTiming = hasWordTiming
                )
            }
        }
        val active = lineState == LineState.Active
        val browsing = isSeekPreview || columnState.isUserScrolling || columnState.isPreviewing || holdingLyric
        val blur = if (browsing || !blurLambda() || !supportsBlur || active) 0f
        else (abs(row.sourceIndex - followIndex) * 2.5f).coerceAtMost(8f)

        val rowAnimationsEnabled = !isSeekPreview &&
            (!columnState.isSeekScrollActive || columnState.isManualReturnScrolling)

        key(lyricState.trackKey, index) {
            Column {
                RenderNativeLyricRow(
                    line = line,
                    nextStart = nextStart,
                    nextIsCountdown = nextLine?.isCountdown == true,
                    lineState = lineState,
                    active = active,
                    seekRevision = seekRevision.intValue,
                    focused = index == followTargets[followIndex],
                    staticText = row.staticText,
                    blur = blur,
                    browsing = browsing,
                    animationsEnabled = rowAnimationsEnabled,
                    seekPreview = isSeekPreview,
                    liveTime = { visualPosition.floatValue },
                    showTranslation = showTranslation,
                    showRomaji = showRomaji,
                    mainColor = mainColor,
                    subColor = subColor,
                    measurer = measurer,
                    fontFamily = fontFamily,
                    interactionEnabled = canInteract,
                    onPressChanged = { pressed ->
                        if (pressed) pressedRows[line] = true else pressedRows.remove(line)
                    },
                    onClick = {
                        if (!interactionAllowed.value) return@RenderNativeLyricRow
                        Vibrator.doubleClick(context)
                        seekToLyric(line.startMs)
                    },
                    onLongClick = {
                        if (!interactionAllowed.value) return@RenderNativeLyricRow
                        Vibrator.longClick(context)
                        onLineLongPress(row.sourceIndex)
                    }
                )
                line.otherLrcEntries.forEach { background ->
                    val bgHasOwnEnd = background.endMs > background.startMs
                    val bgNextStart = if (bgHasOwnEnd) background.endMs else nextStart
                    val bgEndMs = remember(background) { nativeLyricEffectiveEndMs(background) }
                    val bgLineState by remember(background, lineState, isSeekPreview, framePosition) {
                        derivedStateOf(structuralEqualityPolicy()) {
                            resolveNativeBackgroundRowState(
                                background = background,
                                parentState = lineState,
                                positionMs = framePosition.floatValue,
                                isSeekPreview = isSeekPreview,
                                endMs = bgEndMs
                            )
                        }
                    }
                    val bgActive = bgLineState == LineState.Active
                    val bgBlur = if (browsing || !blurLambda() || !supportsBlur || bgActive) 0f
                    else (abs(row.sourceIndex - followIndex) * 2.5f).coerceAtMost(8f)
                    RenderNativeLyricRow(
                        line = background,
                        nextStart = bgNextStart,
                        nextIsCountdown = if (bgHasOwnEnd) false else nextLine?.isCountdown == true,
                        lineState = bgLineState,
                        active = bgActive,
                        focused = false,
                        seekRevision = seekRevision.intValue,
                        blur = bgBlur,
                        browsing = browsing,
                        animationsEnabled = rowAnimationsEnabled,
                        seekPreview = isSeekPreview,
                        liveTime = { visualPosition.floatValue },
                        showTranslation = showTranslation,
                        showRomaji = showRomaji,
                        mainColor = mainColor,
                        subColor = subColor,
                        measurer = measurer,
                        fontFamily = fontFamily,
                        interactionEnabled = canInteract,
                        onPressChanged = { pressed ->
                            if (pressed) pressedRows[background] = true else pressedRows.remove(background)
                        },
                        onClick = { seekToLyric(background.startMs) },
                        onLongClick = { if (interactionAllowed.value) onLineLongPress(row.sourceIndex) }
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun RenderNativeLyricRow(
    line: YosLyricLine,
    nextStart: Float?,
    nextIsCountdown: Boolean,
    lineState: LineState,
    active: Boolean,
    focused: Boolean,
    seekRevision: Int,
    staticText: Boolean = false,
    blur: Float,
    browsing: Boolean,
    animationsEnabled: Boolean,
    seekPreview: Boolean,
    liveTime: () -> Float,
    showTranslation: Boolean,
    showRomaji: Boolean,
    mainColor: Color,
    subColor: Color,
    measurer: androidx.compose.ui.text.TextMeasurer,
    fontFamily: FontFamily?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    interactionEnabled: Boolean = true,
    onPressChanged: (Boolean) -> Unit = {}
) {
    val committedBlur by animateFloatAsState(
        targetValue = blur,
        animationSpec = if (browsing) snap() else TweenSpec(durationMillis = 180),
        label = "LyricRowBlur"
    )
    val displayTokens = remember(line, staticText, SettingsLibrary.EnableWordByWordLyric) {
        if (staticText) nativeStaticDisplayTokens(line)
        else nativeDisplayTokens(line, SettingsLibrary.EnableWordByWordLyric)
    }
    // Stationary past/future rows must not repaint for every playback tick.
    // Keep a conservative margin for preroll and overlapping uplift at each edge,
    // and let long-note emphasis tails finish before the row freezes.
    val renderWindow = remember(line, displayTokens) {
        (minOf(line.startMs, displayTokens.minOfOrNull { it.startMs } ?: line.startMs) - 1000f) to
            maxOf(maxOf(line.endMs, displayTokens.maxOfOrNull { it.endMs } ?: line.endMs) + 1000f,
                nativeLyricEmphasisEndMs(displayTokens))
    }
    val lineHighlight = remember(line.startMs, nextStart, nextIsCountdown, line.hasWordTiming, SettingsLibrary.EnableWordByWordLyric) {
        if (!SettingsLibrary.EnableWordByWordLyric || !line.hasWordTiming) nativePlaybackLineHighlight(line.startMs, nextStart, nextIsCountdown) else null
    }
    val liveTimeRef = androidx.compose.runtime.rememberUpdatedState(liveTime)
    val rowTime = remember(renderWindow, lineHighlight) {
        derivedStateOf(structuralEqualityPolicy()) {
            val time = liveTimeRef.value()
            lineHighlight?.renderTime(time, renderWindow) ?: time.coerceIn(renderWindow.first, renderWindow.second)
        }
    }
    NativeLyricRow(
        line = line, tokens = displayTokens, staticText = staticText,
        active = active, focused = focused, past = lineState == LineState.Past, seekRevision = seekRevision, blur = { if (browsing) 0f else committedBlur }, nextStart = nextStart, nextIsCountdown = nextIsCountdown,
        animationsEnabled = animationsEnabled,
        seekPreview = seekPreview,
        time = { rowTime.value }, showTranslation = showTranslation, showRomaji = showRomaji,
        mainColor = mainColor, subColor = subColor, measurer = measurer,
        fontFamily = fontFamily, onClick = onClick, onLongClick = onLongClick, interactionEnabled = interactionEnabled,
        onPressChanged = onPressChanged
    )
}

internal fun shouldRenderStaticLyric(line: YosLyricLine, documentSize: Int): Boolean {
    if (line.isCountdown) return false
    var timedWords = 0
    for (token in line.tokens) {
        if (token.endMs > token.startMs && token.text.isNotBlank() && ++timedWords > 1) return false
    }
    return documentSize == 1 || line.text.length > 160
}
/**
 * A line whose timeline truly interleaves with the held one — it begins before
 * the held line finishes — must not scroll the held line away mid-note: hold
 * until [keeper.endMs], then advance smoothly to the interleaved line.
 * Breaking on hold guarantees strict monotonicity across chains of slightly
 * overlapping lines so the viewport never jumps ahead and bounces back.
 */
internal fun lyricVisualFollowIndex(entries: List<YosLyricLine>, positionMs: Float): Int {
    var held = -1
    for (index in entries.indices) {
        val line = entries[index]
        if (positionMs < nativeLyricVisualStartMs(line.startMs, line.isCountdown)) continue
        val keeper = entries.getOrNull(held)
        if (keeper != null && !keeper.isCountdown && !keeper.otherSide &&
            line.startMs < keeper.endMs &&
            positionMs < keeper.endMs
        ) break
        held = index
    }
    return held
}

/**
 * Next entry strictly later than [index]'s start time, so simultaneous duet lines
 * sharing one timestamp dim together when the following line begins.
 */
internal fun nextDistinctLyricLine(entries: List<YosLyricLine>, index: Int): YosLyricLine? {
    val current = entries.getOrNull(index) ?: return null
    for (candidate in (index + 1) until entries.size) {
        val next = entries[candidate]
        if (next.startMs > current.startMs) return next
    }
    return null
}

/**
 * Effective end of a single lyric row, ignoring trailing blank tokens and
 * detached background vocals (`otherLrcEntries`) which track their own span.
 */
internal fun nativeLyricEffectiveEndMs(line: YosLyricLine): Float {
    if (!line.hasWordTiming) return line.endMs
    return line.tokens
        .asSequence()
        .filter { it.text.isNotBlank() }
        .maxOfOrNull { it.endMs }
        ?.coerceAtLeast(line.startMs)
        ?: line.endMs
}

/**
 * Frame-accurate line state for a main row. Preserves genuine overlaps and duets
 * until each row's own end time without waiting for the service's 100ms polling loop.
 */
internal fun resolveNativeLyricRowState(
    index: Int,
    line: YosLyricLine,
    followIndex: Int,
    positionMs: Float,
    isSeekPreview: Boolean,
    endMs: Float = nativeLyricEffectiveEndMs(line),
    hasWordTiming: Boolean = line.hasWordTiming
): LineState {
    val active = index == followIndex ||
        (!isSeekPreview && !line.isCountdown && positionMs >= line.startMs && positionMs < endMs)
    return when {
        active -> LineState.Active
        index < followIndex || (hasWordTiming && positionMs >= endMs) -> LineState.Past
        else -> LineState.Future
    }
}

/**
 * Frame-accurate line state for an attached background vocal (`otherLrcEntries`).
 * Uses the background vocal's own span when explicitly timed; otherwise follows its parent.
 */
internal fun resolveNativeBackgroundRowState(
    background: YosLyricLine,
    parentState: LineState,
    positionMs: Float,
    isSeekPreview: Boolean,
    endMs: Float = nativeLyricEffectiveEndMs(background)
): LineState {
    if (endMs <= background.startMs) return parentState
    if (isSeekPreview) {
        return when {
            parentState == LineState.Active -> LineState.Active
            positionMs >= endMs -> LineState.Past
            else -> parentState
        }
    }
    return when {
        positionMs >= background.startMs && positionMs < endMs -> LineState.Active
        positionMs >= endMs -> LineState.Past
        else -> LineState.Future
    }
}
private const val SEEK_BACKWARD_JITTER_MS = 500f
internal fun reconcileLyricClock(previous: Float, reported: Float): Float =
    if (abs(reported - previous) > SEEK_BACKWARD_JITTER_MS) reported else maxOf(previous, reported)

internal const val LYRIC_PREVIEW_IDLE_MS = 4_000L

@Composable
internal fun LyricPreviewResumeEffect(state: WavyLyricsColumnState) {
    LaunchedEffect(state, state.previewInteractionGeneration, state.isPreviewing) {
        if (state.isPreviewing && !state.isUserScrolling) {
            delay(LYRIC_PREVIEW_IDLE_MS)
            state.resumeFollowing()
        }
    }
}
