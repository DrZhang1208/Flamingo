package yos.music.player.code.utils.lrc

import java.util.TreeMap
import kotlin.math.abs

/**
 * 统一歌词文本解析器：
 * 支持 TTML（W3C / Apple Music / AMLL，含 iTunesMetadata 与 ttm:agent）、
 * LRC / Enhanced LRC / SPL、KRC（含 [language:] 翻译/音译）、YRC、QRC（含 XML 外壳）、
 * Lyricify Syllable（含 [0..8] 属性位）、Lyricify Lines、ASS / SSA（含卡拉OK \k/\kf/\ko）、
 * WebVTT（含行内时间戳与语音标签）及 SRT。
 */
class YosLrcFactory(internal val formatText: Boolean = true) {

    /**
     * 解析歌词文本为规范化的时间轴行列表。
     * 解析层始终保留源格式时序；显示偏好（逐字/逐行、翻译/音译开关）由渲染层控制。
     */
    fun formatLrcEntries(lrcText: String): List<YosLyricLine> {
        val source = lrcText.removePrefix("\uFEFF")
        if (source.isBlank()) return emptyList()

        val unwrappedQrc = unwrapQrcXml(source)
        val effectiveText = unwrappedQrc ?: source

        val parsedLines = when {
            unwrappedQrc != null -> withEmphasis(parseQrc(unwrappedQrc))
            looksLikeTtml(effectiveText) -> parseTtml(effectiveText)
            looksLikeAss(effectiveText) -> parseAss(effectiveText)
            looksLikeWebVtt(effectiveText) -> parseWebVtt(effectiveText)
            looksLikeSrt(effectiveText) -> parseSrt(effectiveText)
            krcFormattedLineRegex.containsMatchIn(effectiveText) -> withEmphasis(parseKrc(effectiveText))
            yrcFormattedLineRegex.containsMatchIn(effectiveText) -> withEmphasis(parseYrc(effectiveText))
            qrcFormattedLineRegex.containsMatchIn(effectiveText) -> withEmphasis(parseQrc(effectiveText))
            lyricifySyllableLineRegex.containsMatchIn(effectiveText) -> withEmphasis(parseLyricifySyllable(effectiveText))
            lyricifyLineRegex.containsMatchIn(effectiveText) -> parseLyricifyLines(effectiveText)
            // 增强型 LRC / SPL 的字尾取自下一个时间戳，停顿会被算进前一个字，不能据此判断长音强调
            else -> parseLrcLike(effectiveText)
        }
        return normalizeParsedLines(applyOffset(parsedLines, extractOffsetMs(effectiveText)))
    }

    fun formatPlainLyricEntries(lyricText: String): List<YosLyricLine> {
        val text = lyricText.removePrefix("\uFEFF").lines()
            .map { cleanLyricText(it) }
            .filter { it.isNotBlank() && it != "//" }
            .joinToString("\n")
            .takeIf { it.isNotBlank() }
            ?: return emptyList()
        return listOf(
            YosLyricLine(
                startMs = 0f,
                endMs = 0f,
                tokens = listOf(YosLyricToken(0f, 0f, text)),
                explicitWordTiming = false
            )
        )
    }

    /**
     * 将翻译文本合并到已解析的歌词数据中。
     * 翻译文本可以是 LRC 格式（含单/多时间标签与 [offset:]）或纯文本（每行一句翻译）。
     * 纯文本按"真实歌词行"的顺序对齐，自动插入的倒计时行与元信息行不占翻译下标。
     */
    fun mergeTranslation(
        lrcEntries: List<YosLyricLine>,
        translationText: String
    ): List<YosLyricLine> {
        val cleanedSource = translationText.removePrefix("\uFEFF")
        val translationOffsetMs = extractOffsetMs(cleanedSource)
        // Retain file order to break equal-distance ties, including duplicate timestamps.
        val translationLines = TreeMap<Float, IndexedValue<String>>()

        for (rawLine in cleanedSource.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || metadataRegex.matches(trimmed)) continue
            val leadingTags = mutableListOf<MatchResult>()
            var nextStart = 0
            while (nextStart < trimmed.length) {
                val match = lrcTimeTagRegex.find(trimmed, nextStart) ?: break
                if (match.range.first != nextStart) break
                leadingTags += match
                nextStart = match.range.last + 1
            }
            if (leadingTags.isEmpty()) continue
            val text = cleanLyricText(trimmed.substring(leadingTags.last().range.last + 1))
            if (text.isBlank()) continue
            for (tag in leadingTags) {
                val rawTime = parseLrcTimeMs(tag.groupValues[1]) ?: continue
                val adjustedTime = (rawTime - translationOffsetMs).coerceAtLeast(0f)
                translationLines.getOrPut(adjustedTime) { IndexedValue(translationLines.size, text) }
            }
        }

        return if (translationLines.isNotEmpty()) {
            // LRC 格式翻译：优先 50ms 精确匹配，未命中时允许 150ms 内且明确最接近本行的容差匹配
            lrcEntries.mapIndexed { index, line ->
                if (line.isCountdown) return@mapIndexed line
                val lineTime = line.startMs
                val before = translationLines.floorEntry(lineTime)
                val after = translationLines.ceilingEntry(lineTime)
                val beforeDistance = before?.let { lineTime - it.key } ?: Float.POSITIVE_INFINITY
                val afterDistance = after?.let { it.key - lineTime } ?: Float.POSITIVE_INFINITY
                val distance = minOf(beforeDistance, afterDistance)
                if (distance > 150f) return@mapIndexed line
                val candidate = when {
                    before == null || afterDistance < beforeDistance -> after
                    after == null || beforeDistance < afterDistance -> before
                    before.value.index < after.value.index -> before
                    else -> after
                } ?: return@mapIndexed line
                if (distance >= 50f) {
                    fun closerOrEqual(neighbor: YosLyricLine?): Boolean =
                        neighbor != null && !neighbor.isCountdown && abs(candidate.key - neighbor.startMs) <= distance
                    if (closerOrEqual(lrcEntries.getOrNull(index - 1)) ||
                        closerOrEqual(lrcEntries.getOrNull(index + 1))) return@mapIndexed line
                }
                line.copy(translation = candidate.value.value)
            }
        } else {
            // 纯文本翻译（过滤元信息头与注释行，按真实歌词行顺序对齐）
            val plainLines = cleanedSource.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !metadataRegex.matches(it) && !isLyricCommentLine(it) }
                .map { cleanLyricText(it) }
                .filter { it.isNotBlank() }
            if (plainLines.isEmpty()) return lrcEntries
            var plainIndex = 0
            lrcEntries.map { line ->
                if (line.isCountdown) {
                    line
                } else if (plainIndex < plainLines.size) {
                    line.copy(translation = plainLines[plainIndex++])
                } else {
                    line
                }
            }
        }
    }

    internal data class LyricSegment(
        val startMs: Float,
        val endMs: Float,
        val text: String,
        val openEnded: Boolean = false
    )

    internal data class ParsedBackground(
        val startMs: Float,
        val endMs: Float,
        val segments: List<LyricSegment>,
        val plainText: String,
        val translation: String = "",
        val romaji: String = ""
    )

    internal data class MetadataLineText(
        val main: String = "",
        val background: String = ""
    )

    internal data class TtmlHeadMetadata(
        val agentSides: Map<String, Boolean>,
        val translationsByKey: Map<String, MetadataLineText>,
        val romajiByKey: Map<String, MetadataLineText>
    )

    // ── Format Detection & Parser Patterns ──
    // Keep all compiled Regex fields on YosLrcFactory for Android ICU4C brace-safety audit.

    internal val ttmlRootRegex = Regex("""<tt\b""", RegexOption.IGNORE_CASE)
    internal val qrcXmlContentRegex = Regex(
        """LyricContent\s*=\s*(?:"([^"]*)"|'([^']*)')""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    internal val assHeaderRegex = Regex("""(?m)^\s*\[Script Info\]\s*$""", RegexOption.IGNORE_CASE)
    internal val assDialogueLineRegex = Regex("""(?m)^\s*Dialogue\s*:""", RegexOption.IGNORE_CASE)
    internal val webVttHeaderRegex = Regex("""^\s*WEBVTT(?:\s|$)""")
    internal val srtCueTimingRegex = Regex(
        """(?m)^\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3})(?:[^\r\n]*)?$"""
    )

    // LRC timestamp: [mm:ss], [mm:ss.f..ffffff], [mm:ss,fff], [mm:ss:ff], [hh:mm:ss.fff]
    private val timeExpr = """(?:\d{1,3}:\d{2}:\d{2}[.,]\d{1,6}|\d{1,3}:\d{2}(?:[.,:]\d{1,6})?)"""
    internal val timeTextRegex = Regex("""^$timeExpr$""")
    internal val lrcTimeTagRegex = Regex("""\[($timeExpr)\]""")
    internal val inlineTimeTagRegex = Regex("""[<\[]\s*($timeExpr)\s*[>\]]""")

    internal val agentPrefixRegex = Regex("""^(v\d+)\s*[:：]\s*""", RegexOption.IGNORE_CASE)
    internal val backgroundLineRegex = Regex(
        """^\[bg:\s*(.*)\]\s*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    internal val offsetRegex = Regex("""(?m)^\s*\[offset\s*:\s*([+-]?\d+)\s*\]\s*$""", RegexOption.IGNORE_CASE)
    internal val metadataRegex = Regex(
        """^\[(ti|ar|al|au|by|lr|length|offset|re|ve|la|tool|id|hash|sign|qq|total|kana|language|ver|_)\s*:.*\]$""",
        RegexOption.IGNORE_CASE
    )
    internal val keyValueRegex = Regex("""^[A-Za-z_]+\s*[=＝:：].*""", RegexOption.IGNORE_CASE)

    // KRC / YRC / QRC / Lyricify patterns
    internal val krcLineRegex = Regex("""^\s*\[(\d+),(\d+)\]""")
    internal val krcWordRegex = Regex("""<(\d+),(\d+)(?:,\d+)?>([\s\S]*?)(?=(?:<\d+,\d+(?:,\d+)?>)|$)""")
    internal val krcFormattedLineRegex = Regex("""(?m)^\s*\[\d+,\d+\]\s*<\d+,\d+(?:,\d+)?>""")
    internal val krcLanguageRegex = Regex("""(?m)^\s*\[language\s*:\s*([A-Za-z0-9+/=_-]+)\s*\]\s*$""", RegexOption.IGNORE_CASE)

    internal val yrcLineRegex = Regex("""^\s*\[(\d+),(\d+)\]""")
    internal val yrcWordRegex = Regex("""\((\d+),(\d+)(?:,\d+)?\)([\s\S]*?)(?=(?:\(\d+,\d+(?:,\d+)?\))|$)""")
    internal val yrcFormattedLineRegex = Regex("""(?m)^\s*\[\d+,\d+\]\s*\(\d+,\d+(?:,\d+)?\)""")

    internal val qrcLineRegex = Regex("""^\s*\[(\d+),(\d+)\]""")
    internal val qrcWordRegex = Regex("""(.+?)\((\d+),(\d+)\)""")
    internal val qrcFormattedLineRegex = Regex("""(?m)^\s*\[\d+,\d+\]\s*[^\r\n]+?\(\d+,\d+\)""")

    internal val lyricifyLineRegex = Regex("""(?m)^\s*\[(\d+),(\d+)\]([^\r\n]*)$""")
    internal val lyricifySyllableLineRegex = Regex("""(?m)^\s*\[[0-8]\]\s*[^\r\n]+?\(\d+,\d+\)""")
    internal val lyricifySyllableLineHeadRegex = Regex("""^\s*\[([0-8])\]""")

    // WebVTT & ASS patterns
    internal val vttTimingRegex = Regex(
        """^\s*((?:\d{1,2}:)?\d{2}:\d{2}\.\d{1,3})\s*-->\s*((?:\d{1,2}:)?\d{2}:\d{2}\.\d{1,3})(?:\s+.*)?$"""
    )
    internal val vttInlineTimestampRegex = Regex("""<((?:\d{1,2}:)?\d{2}:\d{2}\.\d{1,3})>""")
    internal val vttVoiceTagRegex = Regex("""<v(?:\.[^>\s]+)*\s+([^>]+)>""", RegexOption.IGNORE_CASE)

    internal val assOverrideBlockRegex = Regex("""\{([^}]*)\}""")
    internal val assKaraokeTagRegex = Regex("""\\(?:kf|ko|kt|K|k)(\d+)""")

    // TTML regex fallback patterns (only used when DOM XML parsing fails on malformed XML)
    internal val ttmlAttrRegex = Regex("""([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    internal val ttmlPRegex = Regex("""<p\b([^>]*)>(.*?)</p\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    internal val ttmlAnySpanRegex = Regex(
        """<span\b([^>]*)>(.*?)</span\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private fun looksLikeTtml(text: String): Boolean =
        ttmlRootRegex.containsMatchIn(text)

    private fun looksLikeAss(text: String): Boolean =
        assDialogueLineRegex.containsMatchIn(text) && (assHeaderRegex.containsMatchIn(text) || text.contains("[Events]", ignoreCase = true))

    private fun looksLikeWebVtt(text: String): Boolean =
        webVttHeaderRegex.containsMatchIn(text)

    private fun looksLikeSrt(text: String): Boolean =
        srtCueTimingRegex.containsMatchIn(text)

    private fun unwrapQrcXml(text: String): String? {
        if (!text.contains("LyricContent", ignoreCase = true)) return null
        val match = qrcXmlContentRegex.find(text) ?: return null
        val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val decoded = decodeXmlEntities(raw)
        return decoded.takeIf { qrcFormattedLineRegex.containsMatchIn(it) }
    }

    internal companion object {
        const val WAITING_LINE_MIN_DURATION_MS = 10_000f
        val numericEntityRegex = Regex("""&#(x[0-9a-fA-F]+|\d+);""")

        /** 纯 Kotlin Base64 解码，兼容 minSdk 23 与 JVM 单测（不依赖 API 26 java.util.Base64 或 android.util.Base64）。 */
        fun decodeBase64Bytes(input: String): ByteArray {
            val out = java.io.ByteArrayOutputStream((input.length * 3) / 4)
            var buffer = 0
            var bits = 0
            for (ch in input) {
                val value = when (ch) {
                    in 'A'..'Z' -> ch - 'A'
                    in 'a'..'z' -> ch - 'a' + 26
                    in '0'..'9' -> ch - '0' + 52
                    '+', '-' -> 62
                    '/', '_' -> 63
                    '=' -> break
                    else -> continue
                }
                buffer = (buffer shl 6) or value
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((buffer shr bits) and 0xFF)
                }
            }
            return out.toByteArray()
        }
    }
}
