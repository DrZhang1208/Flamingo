package yos.music.player.ui.widgets

import android.os.Looper
import android.os.MessageQueue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.code.utils.lrc.YosLyricToken
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.NowPlayingLyricState
import kotlin.coroutines.resume
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.TransitionWork

internal data class NativeLyricLayoutKey(
    val tokens: List<YosLyricToken>,
    val style: TextStyle,
    val maxWidth: Int,
    val density: Float,
    val fontScale: Float,
    val direction: LayoutDirection,
    val staticText: Boolean,
    val wordTiming: Boolean = !staticText
) {
    // Static text and line highlights draw the whole layout at one baseline.
    // Only per-word rendering consumes glyph geometry or individual masks.
    fun paragraph(layout: androidx.compose.ui.text.TextLayoutResult): NativeLyricParagraph =
        if (wordTiming && !staticText) nativeLyricParagraph(layout, tokens)
        else NativeLyricParagraph(layout, emptyList())
}

internal class PreparedLyricDocument(val entries: List<YosLyricLine>) {
    val rows = nativeLyricDocument(entries)
    val lines = rows.map { it.line }
    val followTargets = buildMap(entries.size) {
        rows.forEachIndexed { index, row ->
            if (index == 0 || row.sourceIndex != rows[index - 1].sourceIndex) put(row.sourceIndex, index)
        }
    }
    val countdownIndexes = buildSet {
        rows.forEachIndexed { index, row -> if (row.line.isCountdown) add(index) }
    }
    val followTimeline = NativeLyricFollowTimeline(entries)
    val seekTimeline = LyricSeekTimeline(entries, followTargets)
}

internal class NativeLyricRenderCache(
    private val maxEntries: Int = 64,
    private val maxBytes: Long = 24L * 1024 * 1024
) {
    private var document: PreparedLyricDocument? = null
    private val documentLock = Mutex()

    fun documentFor(entries: List<YosLyricLine>): PreparedLyricDocument? =
        document?.takeIf { it.entries === entries }

    fun prepareNow(entries: List<YosLyricLine>): PreparedLyricDocument =
        documentFor(entries) ?: PreparedLyricDocument(entries).also { document = it }

    // The idle warmer and the first on-screen composition can race. Share one
    // build, publishing on the UI thread only if the owning effect is still live.
    suspend fun prepare(entries: List<YosLyricLine>): PreparedLyricDocument = documentLock.withLock {
        documentFor(entries) ?: withContext(Dispatchers.Default) {
            PreparedLyricDocument(entries)
        }.let { prepared -> documentFor(entries) ?: prepared.also { document = it } }
    }

    private val paragraphs = LinkedHashMap<NativeLyricLayoutKey, NativeLyricParagraph>(8, 0.75f, true)

    fun contains(key: NativeLyricLayoutKey): Boolean = paragraphs.containsKey(key)

    /** 借用而不移除：行释放后段落仍留在仓内，重开页面或行回到视口时秒命中。 */
    fun borrow(key: NativeLyricLayoutKey): NativeLyricParagraph? = paragraphs[key]

    fun put(key: NativeLyricLayoutKey, paragraph: NativeLyricParagraph) {
        if (paragraphs.containsKey(key)) return
        paragraphs[key] = paragraph
        var retained = paragraphs.values.sumOf { it.surface.retainedByteCount }
        val iterator = paragraphs.entries.iterator()
        while ((paragraphs.size > maxEntries || retained > maxBytes) && iterator.hasNext()) {
            retained -= iterator.next().value.surface.retainedByteCount
            iterator.remove()
        }
    }
}

internal val LocalNativeLyricRenderCache = staticCompositionLocalOf<NativeLyricRenderCache?> { null }

/**
 * 进程级按曲目缓存仓：播放页关闭后保留已光栅化的段落与解析文档，重开同一
 * 曲目时视口行直接借用成品段落，免去主线程重建排版与笔画光栅化。歌词重新
 * 解析会自增 generation，产生新的仓键，旧仓由最近使用逐出。
 */
internal object NativeLyricWarmStore {
    private const val MAX_TRACKS = 2
    private val tracks = LinkedHashMap<String, NativeLyricRenderCache>(4, 0.75f, true)

    @Synchronized
    fun cacheFor(trackKey: String): NativeLyricRenderCache {
        val cache = tracks.getOrPut(trackKey) { NativeLyricRenderCache() }
        val iterator = tracks.entries.iterator()
        while (tracks.size > MAX_TRACKS && iterator.hasNext()) {
            val eldest = iterator.next()
            if (eldest.key != trackKey) iterator.remove()
        }
        return cache
    }
}

/**
 * Live handle to the paragraph warmer. Fast lyric scrolls compose rows whose
 * first draw would otherwise lazily rasterize word-by-word ink on the main
 * thread; the handle lets the lyric view warm rows around the scroll position
 * during message-queue idle time, replacing any previous request.
 */
internal val LocalNativeLyricWarmup = staticCompositionLocalOf<androidx.compose.runtime.MutableState<NativeLyricWarmupHandle?>?> { null }

/** Warm by increasing distance from the anchor, alternating sides. */
internal fun nativeLyricWarmupOrder(anchorRow: Int, radius: Int, count: Int): List<Int> {
    if (count == 0) return emptyList()
    val anchor = anchorRow.coerceIn(0, count - 1)
    return buildList {
        for (distance in 0..radius) {
            if (distance > 0) (anchor + distance).takeIf { it in 0 until count }?.let(::add)
            (anchor - distance).takeIf { it in 0 until count }?.let(::add)
        }
    }
}

internal class NativeLyricWarmupHandle internal constructor(
    private val scope: CoroutineScope,
    private val document: PreparedLyricDocument,
    private val cache: NativeLyricRenderCache,
    private val measurer: TextMeasurer,
    private val baseStyle: TextStyle,
    private val density: Density,
    private val direction: LayoutDirection,
    private val widthPx: Int,
    private val wordByWord: Boolean,
    private val transitions: TransitionWork? = null
) {
    private var job: Job? = null

    /** Stop the in-flight warm request, e.g. while the user is actively scrolling. */
    fun cancelRequests() {
        job?.cancel()
        job = null
    }

    /** Accept document coordinates, including split paragraphs in long introductions. */
    fun requestAround(anchorRow: Int, radius: Int) {
        if (!scope.isActive) return
        job?.cancel()
        job = scope.launch {
            val rows = document.rows
            if (rows.isEmpty()) return@launch
            for (index in nativeLyricWarmupOrder(anchorRow, radius, rows.size)) warmRow(rows[index])
        }
    }

    private suspend fun warmRow(row: NativeLyricDocumentRow) {
        for (line in listOf(row.line) + row.line.otherLrcEntries) {
            if (line.isCountdown) continue
            awaitLyricIdle(transitions)
            currentCoroutineContext().ensureActive()
            val staticText = row.staticText && line === row.line
            val tokens = if (staticText) nativeStaticDisplayTokens(line)
                else nativeDisplayTokens(line, wordByWord)
            val side = line.otherSide
            val sizedStyle = if (line.isBackground) {
                val bgSize = baseStyle.fontSize.value * BACKGROUND_VOCAL_FONT_SCALE
                baseStyle.copy(
                    fontSize = androidx.compose.ui.unit.TextUnit(bgSize, baseStyle.fontSize.type),
                    lineHeight = androidx.compose.ui.unit.TextUnit(bgSize + 8.5f, baseStyle.lineHeight.type),
                    textAlign = if (side) TextAlign.End else TextAlign.Start
                )
            } else {
                baseStyle.copy(textAlign = if (side) TextAlign.End else TextAlign.Start)
            }
            val wordTiming = !staticText && wordByWord && line.hasWordTiming
            val independent = if (wordTiming)
                nativeIndependentGlyphStyle(sizedStyle) else sizedStyle
            val inset = with(density) { 29.dp.toPx() }
            val trailing = if (staticText) inset else nativeLyricFocusTrailingInset(widthPx.toFloat(), inset)
            val textWidth = (widthPx - inset.roundToInt() - trailing.roundToInt()).coerceAtLeast(1)
            val key = NativeLyricLayoutKey(tokens, independent, textWidth,
                density.density, density.fontScale, direction, staticText, wordTiming)
            if (cache.contains(key)) continue
            val layout = measurer.measure(AnnotatedString(tokens.joinToString("") { it.text }),
                independent, constraints = Constraints(maxWidth = textWidth),
                layoutDirection = direction, skipCache = true)
            val paragraph = withContext(Dispatchers.Default) {
                val result = key.paragraph(layout)
                if (!staticText) result.surface.prepare(result.glyphs, wordTiming)
                result
            }
            cache.put(key, paragraph)
        }
    }
}

private suspend fun awaitLyricIdle(transitions: TransitionWork?) {
    do {
        if (transitions?.moving == true) snapshotFlow { transitions.moving }.first { !it }
        awaitIdleQueue()
    } while (transitions?.moving == true)
}

private suspend fun awaitIdleQueue() = suspendCancellableCoroutine { continuation ->
    // 预排版等待的是 UI 线程空闲。异步测量恢复时，执行协程的线程可能没有 Looper。
    val queue = Looper.getMainLooper().queue
    val handler = MessageQueue.IdleHandler {
        if (continuation.isActive) continuation.resume(Unit)
        false
    }
    queue.addIdleHandler(handler)
    continuation.invokeOnCancellation { queue.removeIdleHandler(handler) }
}

@Composable
internal fun PrepareNativeLyrics(
    cache: NativeLyricRenderCache,
    entries: List<YosLyricLine>,
    lyricState: () -> NowPlayingLyricState,
    widthPx: Int,
    allowed: () -> Boolean,
    warmupState: androidx.compose.runtime.MutableState<NativeLyricWarmupHandle?>? = null
) {
    val transitions = LocalTransitionWork.current
    val mayPrepare by remember(allowed) { derivedStateOf(structuralEqualityPolicy()) { allowed() } }
    val owner = LocalLifecycleOwner.current
    val source = rememberUpdatedState(lyricState)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val fontFamily = rememberLyricFontFamily()
    val style = mainTextStyle(fontFamily)
    val wordByWord = SettingsLibrary.EnableWordByWordLyric
    LaunchedEffect(cache, entries, widthPx, mayPrepare, style, density, direction, wordByWord, owner, warmupState, transitions) {
        if (!mayPrepare || entries.isEmpty() || widthPx <= 0) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            awaitLyricIdle(transitions)
            val document = cache.prepare(entries)
            // Publish the warmer only while resumed; exiting the block cancels
            // its scope so in-flight idle work cannot outlive the page.
            coroutineScope {
                val warmupScope = CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob(coroutineContext[kotlinx.coroutines.Job]))
                val handle = NativeLyricWarmupHandle(
                    warmupScope,
                    document, cache, measurer, style, density, direction, widthPx, wordByWord, transitions
                )
                warmupState?.value = handle
                try {
                    snapshotFlow {
                        source.value().currentLineIndex
                    }.collectLatest { sourceIndex ->
                        handle.requestAround(document.followTargets[sourceIndex] ?: 0, radius = 2)
                    }
                } finally {
                    warmupState?.value = null
                    handle.cancelRequests()
                    warmupScope.cancel()
                }
            }
        }
    }
}
