package yos.music.player.code.utils.lrc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.objects.NowPlayingLyricState
import java.util.LinkedHashSet
import kotlin.math.abs

internal fun effectiveLyricTimingOffsetMs(): Int =
    SettingsLibrary.LyricTimingOffsetMs.coerceIn(MIN_LYRIC_TIMING_OFFSET_MS, MAX_LYRIC_TIMING_OFFSET_MS)

/**
 * 内嵌歌词与 sidecar 文件的统一胜者选择：LyricPreferEmbedded 决定优先级，
 * 本地 LocalLyricsLoader 与远程 applyTags 共用同一语义，只提交胜者避免二次替换。
 */
internal fun chooseLyricCandidate(
    embedded: String?,
    sidecar: String?
): Pair<String, LyricSource>? = chooseLyricCandidate(embedded, sidecar, SettingsLibrary.LyricPreferEmbedded)

internal fun chooseLyricCandidate(
    embedded: String?,
    sidecar: String?,
    preferEmbedded: Boolean
): Pair<String, LyricSource>? {
    val e = embedded?.takeIf(String::isNotBlank)
    val s = sidecar?.takeIf(String::isNotBlank)
    return if (preferEmbedded) {
        e?.let { it to LyricSource.EMBEDDED_TAG } ?: s?.let { it to LyricSource.SIDECAR_FILE }
    } else {
        s?.let { it to LyricSource.SIDECAR_FILE } ?: e?.let { it to LyricSource.EMBEDDED_TAG }
    }
}

/** Exact identity used by the APK to suppress duplicate parse/publish cycles. */
data class LyricDocumentIdentity(
    val mediaUri: String?,
    val mediaDurationMs: Long,
    val content: String?
)

data class LyricLineResolution(
    val anchorIndex: Int,
    val activeIndexes: Set<Int>,
    val nextBoundaryMs: Long
) {
    val displayIndex: Int
        get() = activeIndexes.firstOrNull() ?: anchorIndex
}

/**
 * Reuse the previous anchor while it still brackets playback. Binary search
 * bounds the work even for dense simultaneous rows or a distant seek.
 */
class LyricLineResolver(entries: List<YosLyricLine>) {
    private val begins = LongArray(entries.size) { entries[it].startMs.toLong() }
    private val ends = LongArray(entries.size) { index ->
        val line = entries[index]
        val childMaxEnd = line.otherLrcEntries.maxOfOrNull { it.endMs } ?: line.endMs
        maxOf(line.endMs, childMaxEnd).toLong()
    }
    // Duplicate times are intentional. An upper bound skips every tie without
    // boxing timestamps, building a distinct set, or walking dense duet rows.
    private val boundaries = (begins + ends).apply { sort() }

    private fun LongArray.after(time: Long): Int {
        var low = 0
        var high = size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (this[middle] <= time) low = middle + 1 else high = middle
        }
        return low
    }

    fun resolve(positionMs: Long, cachedIndex: Int): LyricLineResolution {
        if (begins.isEmpty()) return LyricLineResolution(-1, emptySet(), Long.MAX_VALUE)

        val anchor = if (cachedIndex in begins.indices && begins[cachedIndex] <= positionMs &&
            (cachedIndex == begins.lastIndex || begins[cachedIndex + 1] > positionMs)
        ) cachedIndex else begins.after(positionMs) - 1

        val active = LinkedHashSet<Int>()
        val scanStart = (anchor - ACTIVE_SCAN_RADIUS).coerceAtLeast(0)
        val scanEnd = (anchor + ACTIVE_SCAN_RADIUS).coerceAtMost(begins.lastIndex)
        if (scanStart <= scanEnd) {
            for (index in scanStart..scanEnd) {
                if (positionMs >= begins[index] && positionMs < ends[index]) active += index
            }
        }

        val resolvedAnchor = active.firstOrNull() ?: when {
            anchor < 0 -> -1
            positionMs >= ends[anchor] && anchor < begins.lastIndex -> anchor + 1
            else -> anchor
        }
        val boundaryIndex = boundaries.after(positionMs)
        return LyricLineResolution(
            anchorIndex = resolvedAnchor,
            activeIndexes = active,
            nextBoundaryMs = boundaries.getOrNull(boundaryIndex) ?: Long.MAX_VALUE
        )
    }

    private companion object {
        const val ACTIVE_SCAN_RADIUS = 8
    }
}

enum class LyricSource(val basePriority: Int) {
    MEMORY_CACHE(0),
    REMOTE_CACHE(10),
    REMOTE_SCAN(20),
    TRACK_METADATA(30),
    SIDECAR_FILE(40),
    EMBEDDED_TAG(40)
}

/** Single owner of lyric document selection, parsing, caching and timeline state. */
object LyricsController {
    private const val CACHE_LIMIT = 50
    private const val RESOLUTION_REUSE_WINDOW_MS = 1_000L

    private data class CachedDocument(
        val identity: LyricDocumentIdentity,
        val entries: List<YosLyricLine>,
        val source: LyricSource
    ) {
        // Construct on the parsing worker. Reactivating a prefetched song is O(1).
        val resolver = LyricLineResolver(entries)
    }

    private val cache = object : LinkedHashMap<String, CachedDocument>(CACHE_LIMIT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDocument>?): Boolean =
            size > CACHE_LIMIT
    }
    private val lock = Any()
    private val parserScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val pending = mutableMapOf<LyricSource, Job>()
    private var cacheEpoch = 0L
    private var positionRevision = 0L
    private var latestPositionMs = 0L

    @Volatile private var activeTrackKey: String? = null
    @Volatile private var activeDurationMs: Long = 0L
    @Volatile private var activeDocument: CachedDocument? = null
    @Volatile private var generation: Int = 0

    fun activateTrack(trackKey: String?, currentPositionMs: Int = 0, durationMs: Long = 0L) {
        synchronized(lock) {
            val changed = trackKey != activeTrackKey
            if (changed) {
                cancelPending()
                activeDurationMs = 0L
            }
            val cached = trackKey?.let(cache::get) ?: activeDocument.takeUnless { changed }
            if (changed || (durationMs > 0 && durationMs != activeDurationMs) || cached !== activeDocument) {
                generation++
            }
            activeTrackKey = trackKey
            if (durationMs > 0) activeDurationMs = durationMs
            else if (changed) activeDurationMs = cached?.identity?.mediaDurationMs ?: 0L
            activeDocument = cached
            positionRevision++
            latestPositionMs = currentPositionMs.toLong()
            publish(cached, latestPositionMs, loading = cached == null && trackKey != null)
        }
    }

    private fun cancelPending() {
        val jobs = pending.values.toList()
        pending.clear()
        jobs.forEach { it.cancel() }
    }

    fun isCached(trackKey: String?): Boolean =
        trackKey != null && synchronized(lock) { cache.containsKey(trackKey) }

    /**
     * Warm the LRU for an upcoming track without touching the active document.
     * A later activateTrack() for the same key then renders lyrics from memory
     * instead of waiting for file reads and tag extraction.
     */
    fun cacheRawLyrics(
        trackKey: String,
        rawLyrics: String,
        source: LyricSource,
        durationMs: Long,
        translationText: String? = null
    ): Boolean {
        val content = rawLyrics.takeIf { it.isNotBlank() } ?: return false
        val epoch = synchronized(lock) {
            if (cache.containsKey(trackKey)) return true
            cacheEpoch
        }
        val document = parseDocument(trackKey, content, translationText, durationMs, source) ?: return false
        synchronized(lock) {
            if (epoch != cacheEpoch) return false
            // Another producer may have filled the slot while we were parsing.
            if (cache.containsKey(trackKey)) return true
            cache[trackKey] = document
        }
        return true
    }

    /**
     * Keep the expensive parse, normalization and timeline construction off the
     * player callback. Replace only the same source, so a valid lower-priority
     * fallback can still win if the preferred document fails to parse.
     */
    fun submitRawLyricsAsync(
        trackKey: String?,
        rawLyrics: String?,
        currentPositionMs: Int,
        source: LyricSource,
        durationMs: Long = activeDurationMs,
        translationText: String? = null
    ): Job? {
        if (trackKey == null || rawLyrics.isNullOrBlank()) return null
        val job: Job
        synchronized(lock) {
            if (trackKey != activeTrackKey || !canReplaceActiveSource(source)) return null
            val current = activeDocument
            val revision = positionRevision
            job = parserScope.launch(start = CoroutineStart.LAZY) {
                val request = coroutineContext[Job]!!
                try {
                    val document = withContext(Dispatchers.Default) {
                        parseDocument(trackKey, rawLyrics, translationText, durationMs, source, current)
                    }
                    synchronized(lock) {
                        // Job identity also protects A → B → A and clearing the cache
                        // while a parser that cannot be interrupted is still running.
                        if (pending[source] !== request || trackKey != activeTrackKey) return@launch
                        val position = if (positionRevision == revision) currentPositionMs.toLong() else latestPositionMs
                        if (document == null) {
                            if (activeDocument == null && pending.size == 1) publish(null, position, loading = false)
                        } else if (document !== activeDocument && canReplaceActiveSource(source)) {
                            install(document, position)
                        }
                    }
                } finally {
                    synchronized(lock) {
                        if (pending[source] === request) pending.remove(source)
                    }
                }
            }
            pending.put(source, job)?.cancel()
        }
        job.start()
        return job
    }

    private fun parseDocument(
        trackKey: String,
        content: String,
        translationText: String?,
        durationMs: Long,
        source: LyricSource,
        current: CachedDocument? = null
    ): CachedDocument? {
        val identity = LyricDocumentIdentity(trackKey, durationMs.coerceAtLeast(0L), identityContent(content, translationText))
        if (current != null && identity == current.identity) return current
        val entries = runCatching {
            parseLyrics(YosLrcFactory(), content, translationText)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return CachedDocument(identity, entries.sortedWith(lineOrder), source)
    }

    private val lineOrder = compareBy<YosLyricLine> { it.startMs }.thenBy { it.endMs }

    fun submitRawLyrics(
        trackKey: String?,
        rawLyrics: String?,
        currentPositionMs: Int,
        source: LyricSource,
        durationMs: Long = activeDurationMs,
        translationText: String? = null
    ): Boolean {
        val content = rawLyrics?.takeIf { it.isNotBlank() } ?: return false
        if (trackKey == null || trackKey != activeTrackKey) return false

        if (!canReplaceActiveSource(source)) return false
        val document = parseDocument(trackKey, content, translationText, durationMs, source, activeDocument)
            ?: return false
        return submitDocument(document, currentPositionMs)
    }

    /** 统一解析入口：可选的独立翻译文本在主文档解析后合并 */
    private fun parseLyrics(parser: YosLrcFactory, content: String, translationText: String?): List<YosLyricLine> {
        val parsed = parser.formatLrcEntries(content).ifEmpty { parser.formatPlainLyricEntries(content) }
        if (translationText.isNullOrBlank()) return parsed
        return parser.mergeTranslation(parsed, translationText).ifEmpty { parsed }
    }

    /** 翻译文本参与 identity，避免"同原文不同翻译"被去重跳过 */
    private fun identityContent(content: String, translationText: String?): String =
        if (translationText.isNullOrBlank()) content else "$content\n\u2425translation\u2425\n$translationText"

    /** 该曲目确认无任何可用歌词源：结束 loading 状态，UI 不再等待歌词 */
    fun submitNone(trackKey: String?, currentPositionMs: Int) {
        synchronized(lock) {
            if (trackKey == null || trackKey != activeTrackKey || activeDocument != null || pending.isNotEmpty()) return
            publish(null, currentPositionMs.toLong(), loading = false)
        }
    }

    fun submitParsedLyrics(
        trackKey: String?,
        entries: List<YosLyricLine>,
        currentPositionMs: Int,
        source: LyricSource
    ): Boolean {
        if (trackKey == null || entries.isEmpty() || trackKey != activeTrackKey) return false
        val syntheticContent = entries.joinToString("\u0000") { line ->
            buildString {
                append(line.agent).append('|').append(line.startMs).append('|').append(line.endMs)
                append('|').append(line.text).append('|').append(line.translation)
            }
        }
        val identity = LyricDocumentIdentity(trackKey, activeDurationMs, syntheticContent)
        return submitDocument(CachedDocument(identity, entries.sortedWith(lineOrder), source), currentPositionMs)
    }

    fun updatePosition(trackKey: String?, currentPositionMs: Float): Unit = synchronized(lock) {
        if (trackKey == null || trackKey != activeTrackKey) return
        latestPositionMs = currentPositionMs.toLong()
        positionRevision++
        val state = MediaViewModelObject.nowPlayingLyrics.value
        if (state.trackKey != trackKey || state.entries.isEmpty()) return

        val effective = currentPositionMs.toLong() + effectiveLyricTimingOffsetMs()
        if (
            effective >= state.effectivePositionMs &&
            effective < state.nextBoundaryMs &&
            abs(effective - state.effectivePositionMs) <= RESOLUTION_REUSE_WINDOW_MS &&
            state.currentLineIndex in state.entries.indices
        ) {
            if (effective != state.effectivePositionMs) {
                MediaViewModelObject.nowPlayingLyrics.value = state.copy(effectivePositionMs = effective)
            }
            return
        }

        val resolution = activeDocument?.resolver?.resolve(effective, state.currentLineIndex)
            ?: LyricLineResolution(-1, emptySet(), Long.MAX_VALUE)
        MediaViewModelObject.nowPlayingLyrics.value = state.copy(
            currentLineIndex = resolution.displayIndex,
            activeLineIndexes = resolution.activeIndexes,
            effectivePositionMs = effective,
            nextBoundaryMs = resolution.nextBoundaryMs
        )
    }

    fun currentState(): NowPlayingLyricState = MediaViewModelObject.nowPlayingLyrics.value

    fun clearCache() {
        synchronized(lock) {
            cacheEpoch++
            cancelPending()
            cache.clear()
            activeDocument = null
            generation++
            publish(null, 0L, loading = activeTrackKey != null)
        }
    }

    private fun submitDocument(document: CachedDocument, currentPositionMs: Int): Boolean = synchronized(lock) {
        if (document.identity.mediaUri != activeTrackKey || !canReplaceActiveSource(document.source)) return false
        pending.remove(document.source)?.cancel()
        if (activeDocument !== document) install(document, currentPositionMs.toLong())
        true
    }

    private fun install(document: CachedDocument, positionMs: Long) {
        activeDurationMs = document.identity.mediaDurationMs
        activeDocument = document
        generation++
        cache[document.identity.mediaUri!!] = document
        publish(document, positionMs, loading = false)
    }

    private fun publish(document: CachedDocument?, positionMs: Long, loading: Boolean) {
        val entries = document?.entries.orEmpty()
        val effective = positionMs + effectiveLyricTimingOffsetMs()
        val resolution = document?.resolver?.resolve(effective, -1)
            ?: LyricLineResolution(-1, emptySet(), Long.MAX_VALUE)
        MediaViewModelObject.nowPlayingLyrics.value = NowPlayingLyricState(
            trackKey = activeTrackKey,
            entries = entries,
            currentLineIndex = resolution.displayIndex,
            activeLineIndexes = resolution.activeIndexes,
            effectivePositionMs = effective,
            nextBoundaryMs = resolution.nextBoundaryMs,
            documentIdentity = document?.identity,
            source = document?.source,
            generation = generation,
            isLoading = loading
        )
    }

    private fun canReplaceActiveSource(candidate: LyricSource): Boolean {
        val current = activeDocument?.source ?: return true
        if (candidate == LyricSource.MEMORY_CACHE) return activeDocument == null
        return sourcePriority(candidate) >= sourcePriority(current)
    }

    private fun sourcePriority(source: LyricSource): Int = when (source) {
        LyricSource.EMBEDDED_TAG -> if (SettingsLibrary.LyricPreferEmbedded) 60 else 50
        LyricSource.SIDECAR_FILE -> if (SettingsLibrary.LyricPreferEmbedded) 50 else 60
        LyricSource.TRACK_METADATA -> 55
        else -> source.basePriority
    }
}

internal const val MIN_LYRIC_TIMING_OFFSET_MS = -1_000
internal const val MAX_LYRIC_TIMING_OFFSET_MS = 1_000
