package yos.music.player.code.utils.lrc

import com.google.gson.JsonParser
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 统一歌词文本解析器：
 * 支持 TTML（W3C / Apple Music / AMLL，含 iTunesMetadata 与 ttm:agent）、
 * LRC / Enhanced LRC / SPL、KRC（含 [language:] 翻译/音译）、YRC、QRC（含 XML 外壳）、
 * Lyricify Syllable（含 [0..8] 属性位）、Lyricify Lines、ASS / SSA（含卡拉OK \k/\kf/\ko）、
 * WebVTT（含行内时间戳与语音标签）及 SRT。
 */
class YosLrcFactory(private val formatText: Boolean = true) {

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

    private data class LyricSegment(
        val startMs: Float,
        val endMs: Float,
        val text: String,
        val openEnded: Boolean = false
    )

    private data class ParsedBackground(
        val startMs: Float,
        val endMs: Float,
        val segments: List<LyricSegment>,
        val plainText: String,
        val translation: String = "",
        val romaji: String = ""
    )

    private data class MetadataLineText(
        val main: String = "",
        val background: String = ""
    )

    private data class TtmlHeadMetadata(
        val agentSides: Map<String, Boolean>,
        val translationsByKey: Map<String, MetadataLineText>,
        val romajiByKey: Map<String, MetadataLineText>
    )

    // ── Format Detection Patterns ──

    private val ttmlRootRegex = Regex("""<tt\b""", RegexOption.IGNORE_CASE)
    private val qrcXmlContentRegex = Regex(
        """LyricContent\s*=\s*(?:"([^"]*)"|'([^']*)')""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val assHeaderRegex = Regex("""(?m)^\s*\[Script Info\]\s*$""", RegexOption.IGNORE_CASE)
    private val assDialogueLineRegex = Regex("""(?m)^\s*Dialogue\s*:""", RegexOption.IGNORE_CASE)
    private val webVttHeaderRegex = Regex("""^\s*WEBVTT(?:\s|$)""")
    private val srtCueTimingRegex = Regex(
        """(?m)^\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3})(?:[^\r\n]*)?$"""
    )

    // LRC timestamp: [mm:ss], [mm:ss.f..ffffff], [mm:ss,fff], [mm:ss:ff], [hh:mm:ss.fff]
    private val timeExpr = """(?:\d{1,3}:\d{2}:\d{2}[.,]\d{1,6}|\d{1,3}:\d{2}(?:[.,:]\d{1,6})?)"""
    private val timeTextRegex = Regex("""^$timeExpr$""")
    private val lrcTimeTagRegex = Regex("""\[($timeExpr)\]""")
    private val inlineTimeTagRegex = Regex("""[<\[]\s*($timeExpr)\s*[>\]]""")

    private val agentPrefixRegex = Regex("""^(v\d+)\s*[:：]\s*""", RegexOption.IGNORE_CASE)
    private val backgroundLineRegex = Regex(
        """^\[bg:\s*(.*)\]\s*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val offsetRegex = Regex("""(?m)^\s*\[offset\s*:\s*([+-]?\d+)\s*\]\s*$""", RegexOption.IGNORE_CASE)
    private val metadataRegex = Regex(
        """^\[(ti|ar|al|au|by|lr|length|offset|re|ve|la|tool|id|hash|sign|qq|total|kana|language|ver|_)\s*:.*\]$""",
        RegexOption.IGNORE_CASE
    )
    private val keyValueRegex = Regex("""^[A-Za-z_]+\s*[=＝:：].*""", RegexOption.IGNORE_CASE)

    // KRC / YRC / QRC / Lyricify patterns
    private val krcLineRegex = Regex("""^\s*\[(\d+),(\d+)\]""")
    private val krcWordRegex = Regex("""<(\d+),(\d+)(?:,\d+)?>([\s\S]*?)(?=(?:<\d+,\d+(?:,\d+)?>)|$)""")
    private val krcFormattedLineRegex = Regex("""(?m)^\s*\[\d+,\d+\]\s*<\d+,\d+(?:,\d+)?>""")
    private val krcLanguageRegex = Regex("""(?m)^\s*\[language\s*:\s*([A-Za-z0-9+/=_-]+)\s*\]\s*$""", RegexOption.IGNORE_CASE)

    private val yrcLineRegex = Regex("""^\s*\[(\d+),(\d+)\]""")
    private val yrcWordRegex = Regex("""\((\d+),(\d+)(?:,\d+)?\)([\s\S]*?)(?=(?:\(\d+,\d+(?:,\d+)?\))|$)""")
    private val yrcFormattedLineRegex = Regex("""(?m)^\s*\[\d+,\d+\]\s*\(\d+,\d+(?:,\d+)?\)""")

    private val qrcLineRegex = Regex("""^\s*\[(\d+),(\d+)\]""")
    private val qrcWordRegex = Regex("""(.+?)\((\d+),(\d+)\)""")
    private val qrcFormattedLineRegex = Regex("""(?m)^\s*\[\d+,\d+\]\s*[^\r\n]+?\(\d+,\d+\)""")

    private val lyricifyLineRegex = Regex("""(?m)^\s*\[(\d+),(\d+)\]([^\r\n]*)$""")
    private val lyricifySyllableLineRegex = Regex("""(?m)^\s*\[[0-8]\]\s*[^\r\n]+?\(\d+,\d+\)""")
    private val lyricifySyllableLineHeadRegex = Regex("""^\s*\[([0-8])\]""")

    // TTML regex fallback patterns (only used when DOM XML parsing fails on malformed XML)
    private val ttmlAttrRegex = Regex("""([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val ttmlPRegex = Regex("""<p\b([^>]*)>(.*?)</p\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ttmlAnySpanRegex = Regex(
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

    // ── LRC / Enhanced LRC / SPL ──

    private fun parseLrcLike(text: String): List<YosLyricLine> {
        val rawLines = text.lines().filter { raw ->
            val line = raw.trim()
            line.isNotEmpty() && !metadataRegex.matches(line) &&
                !(line.startsWith("{") && line.endsWith("}")) &&
                !(lrcTimeTagRegex.find(line) == null && keyValueRegex.matches(line))
        }
        val parsed = mutableListOf<YosLyricLine>()
        rawLines.forEach { rawLine ->
            // Collapse malformed repeated opening/closing brackets independently without
            // breaking the valid `][` boundary between adjacent timestamps.
            val line = rawLine.trim()
                .replace(Regex("""\[{2,}"""), "[")
                .replace(Regex("""\]{2,}"""), "]")
            val leadingTags = mutableListOf<MatchResult>()
            var nextStart = 0
            while (nextStart < line.length) {
                val match = lrcTimeTagRegex.find(line, nextStart) ?: break
                if (match.range.first != nextStart) break
                leadingTags += match
                nextStart = match.range.last + 1
            }
            if (leadingTags.isEmpty()) return@forEach
            val contentStart = leadingTags.last().range.last + 1
            // Deduplicate identical leading timestamps (e.g. bracket-ELRC `[00:10.00][00:10.00]Hello`)
            // so a line never merges into itself as its own translation.
            val rawTimes = leadingTags.mapNotNull { parseLrcTimeMs(it.groupValues[1]) }
            val lineTimes = dedupeTimestamps(rawTimes)
            if (lineTimes.isEmpty()) return@forEach
            val rawContent = line.substring(contentStart)
            val backgroundContent = backgroundLineRegex.matchEntire(rawContent.trim())
                ?.groupValues
                ?.getOrNull(1)
            if (backgroundContent != null) {
                val lineStart = lineTimes.first()
                val ownerOtherSide = parsed.lastOrNull()?.otherSide ?: false
                val background = if (inlineTimeTagRegex.containsMatchIn(backgroundContent)) {
                    parseInlineTimedLine(lineStart, backgroundContent, agent = YosLyricLine.BACKGROUND_AGENT, otherSide = ownerOtherSide)
                } else {
                    lineOf(
                        lineStart = lineStart,
                        segments = listOf(LyricSegment(lineStart, lineStart, cleanLyricText(backgroundContent))),
                        translation = "",
                        agent = YosLyricLine.BACKGROUND_AGENT,
                        otherSide = ownerOtherSide,
                        explicitWordTiming = false
                    )
                }
                if (parsed.isNotEmpty() && background.text.isNotBlank()) {
                    val ownerIndex = parsed.lastIndex
                    parsed[ownerIndex] = parsed[ownerIndex].copy(
                        otherLrcEntries = parsed[ownerIndex].otherLrcEntries + background
                    )
                }
                return@forEach
            }
            val agentMatch = agentPrefixRegex.find(rawContent.trimStart())
            val agent = agentMatch?.groupValues?.get(1)?.lowercase() ?: YosLyricLine.DEFAULT_AGENT
            val otherSide = isSecondaryAgent(agent, emptyMap())
            val content = if (agentMatch != null) {
                rawContent.trimStart().substring(agentMatch.range.last + 1)
            } else {
                rawContent
            }
            lineTimes.forEach { lineStart ->
                val entry = if (content.isBlank()) {
                    blankLine(lineStart)
                } else if (inlineTimeTagRegex.containsMatchIn(content)) {
                    parseInlineTimedLine(lineStart, content, agent = agent, otherSide = otherSide)
                } else {
                    lineOf(
                        lineStart = lineStart,
                        segments = listOf(LyricSegment(lineStart, lineStart, cleanLyricText(content))),
                        translation = "",
                        agent = agent,
                        otherSide = otherSide,
                        explicitWordTiming = false
                    )
                }
                addOrMergeLine(parsed, entry)
            }
        }
        return parsed
    }

    private fun dedupeTimestamps(times: List<Float>): List<Float> {
        if (times.size <= 1) return times
        val result = ArrayList<Float>(times.size)
        for (time in times) {
            if (result.none { abs(it - time) < 1f }) result += time
        }
        return result
    }

    private fun parseInlineTimedLine(
        lineStart: Float,
        content: String,
        agent: String = YosLyricLine.DEFAULT_AGENT,
        otherSide: Boolean = isSecondaryAgent(agent, emptyMap())
    ): YosLyricLine {
        val markers = inlineTimeTagRegex.findAll(content).toList()
        val segments = mutableListOf<LyricSegment>()
        if (markers.isEmpty()) {
            return lineOf(
                lineStart = lineStart,
                segments = listOf(LyricSegment(lineStart, lineStart, cleanLyricText(content))),
                translation = "",
                agent = agent,
                otherSide = otherSide,
                explicitWordTiming = false
            )
        }

        val prefix = content.substring(0, markers.first().range.first)
        if (prefix.isNotEmpty()) {
            val firstTime = parseLrcTimeMs(markers.first().groupValues[1]) ?: lineStart
            val cleanedPrefix = cleanLyricTokenText(prefix)
            if (cleanedPrefix.isNotEmpty()) {
                segments += LyricSegment(lineStart, firstTime.coerceAtLeast(lineStart), cleanedPrefix)
            }
        }

        markers.forEachIndexed { index, marker ->
            val start = parseLrcTimeMs(marker.groupValues[1]) ?: return@forEachIndexed
            val textStart = marker.range.last + 1
            val nextMarker = markers.getOrNull(index + 1)
            val textEnd = nextMarker?.range?.first ?: content.length
            val lyric = cleanLyricTokenText(content.substring(textStart, textEnd))
            // A space between timestamps still has layout width, even when both
            // timestamps are equal. Only an empty marker has no text.
            if (lyric.isNotEmpty()) {
                val explicitEnd = nextMarker?.let { parseLrcTimeMs(it.groupValues[1]) }
                val end = explicitEnd ?: (start + estimateSegmentDuration(lyric))
                segments += LyricSegment(
                    startMs = start,
                    endMs = end.coerceAtLeast(start),
                    text = lyric,
                    openEnded = explicitEnd == null
                )
            }
        }
        if (segments.isEmpty()) {
            val lastMarkerTime = markers.lastOrNull()?.let { parseLrcTimeMs(it.groupValues[1]) } ?: lineStart
            return blankLine(lineStart, lastMarkerTime.coerceAtLeast(lineStart))
        }
        val explicitWordTiming = segments.any { it.endMs > it.startMs }
        return lineOf(
            lineStart = lineStart,
            segments = segments,
            translation = "",
            agent = agent,
            otherSide = otherSide,
            explicitWordTiming = explicitWordTiming
        )
    }

    // ── KRC ──

    private fun parseKrc(text: String): List<YosLyricLine> {
        val (translations, pronunciations) = parseKrcLanguageHeader(text)
        val rawParsed = text.lines().mapNotNull { rawLine ->
            val line = rawLine.trim()
            val lineMatch = krcLineRegex.find(line) ?: return@mapNotNull null
            val lineStart = lineMatch.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
            val lineDuration = lineMatch.groupValues[2].toFloatOrNull() ?: 0f
            val body = line.substring(lineMatch.range.last + 1)
            val segments = krcWordRegex.findAll(body).mapNotNull { word ->
                val rawOffset = word.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
                val duration = word.groupValues[2].toFloatOrNull() ?: 0f
                // KRC 词偏移量始终相对于本行起始时刻（ms）
                val start = lineStart + rawOffset
                val lyric = cleanLyricTokenText(word.groupValues[3])
                if (lyric.isEmpty()) null else LyricSegment(start, start + duration, lyric)
            }.toList()
            val fallbackText = cleanLyricText(body.replace(krcWordRegex, ""))
            when {
                segments.isNotEmpty() -> lineOf(lineStart, segments, "", explicitWordTiming = true)
                fallbackText.isNotBlank() -> lineOf(
                    lineStart,
                    listOf(LyricSegment(lineStart, lineStart + lineDuration, fallbackText)),
                    "",
                    explicitWordTiming = false
                )
                lineDuration > 0f -> blankLine(lineStart, lineStart + lineDuration)
                else -> null
            }
        }
        if (translations.isEmpty() && pronunciations.isEmpty()) return rawParsed
        var lyricRowIdx = 0
        return rawParsed.map { line ->
            if (line.text.isBlank()) {
                line
            } else {
                val idx = lyricRowIdx++
                val trans = translations.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: line.translation
                val romaji = pronunciations.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: line.romaji
                line.copy(translation = trans, romaji = romaji)
            }
        }
    }

    private fun parseKrcLanguageHeader(text: String): Pair<List<String>, List<String>> {
        val match = krcLanguageRegex.find(text) ?: return emptyList<String>() to emptyList()
        return runCatching {
            val encoded = match.groupValues[1]
            val decoded = String(decodeBase64Bytes(encoded), Charsets.UTF_8)
            val root = JsonParser.parseString(decoded).asJsonObject
            val contentArray = root.getAsJsonArray("content") ?: return@runCatching emptyList<String>() to emptyList()
            var translations: List<String> = emptyList()
            var pronunciations: List<String> = emptyList()
            for (element in contentArray) {
                val obj = element.asJsonObject
                val type = obj.get("type")?.asInt ?: continue
                val rows = obj.getAsJsonArray("lyricContent") ?: continue
                val parsedRows = rows.map { row ->
                    if (row.isJsonArray) {
                        row.asJsonArray.joinToString(if (type == 0) " " else "") { it.asString.trim() }.trim()
                    } else {
                        row.asString.trim()
                    }
                }
                when (type) {
                    1 -> if (translations.isEmpty()) translations = parsedRows
                    0 -> if (pronunciations.isEmpty()) pronunciations = parsedRows
                }
            }
            translations to pronunciations
        }.getOrElse { emptyList<String>() to emptyList() }
    }

    // ── Lyricify Lines & Lyricify Syllable (.lys) ──

    private fun parseLyricifyLines(text: String): List<YosLyricLine> =
        text.lines().mapNotNull { rawLine ->
            val line = rawLine.trim()
            val match = lyricifyLineRegex.matchEntire(line) ?: return@mapNotNull null
            val lineStart = match.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
            val lineEnd = match.groupValues[2].toFloatOrNull() ?: return@mapNotNull null
            val lyric = cleanLyricText(match.groupValues[3])
            if (lyric.isBlank()) blankLine(lineStart, lineEnd.coerceAtLeast(lineStart))
            else lineOf(
                lineStart = lineStart,
                segments = listOf(LyricSegment(lineStart, lineEnd.coerceAtLeast(lineStart), lyric)),
                translation = "",
                explicitWordTiming = false
            )
        }

    /**
     * Lyricify Syllable 属性位表：
     * 0: unset/unset, 1: unset/left, 2: unset/right,
     * 3: main/unset,  4: main/left,  5: main/right,
     * 6: bg/unset,    7: bg/left,    8: bg/right
     */
    private fun parseLyricifySyllable(text: String): List<YosLyricLine> {
        val result = mutableListOf<YosLyricLine>()
        text.lines().forEach { rawLine ->
            val line = rawLine.trim()
            val head = lyricifySyllableLineHeadRegex.find(line) ?: return@forEach
            val prop = head.groupValues[1].toIntOrNull() ?: 0
            val isBg = prop in 6..8
            val isRight = prop == 2 || prop == 5 || prop == 8
            val body = line.substring(head.range.last + 1)
            val segments = parseQrcStyleSegments(body)
            val lineStart = segments.firstOrNull()?.startMs ?: return@forEach
            if (segments.isEmpty()) return@forEach

            if (isBg) {
                val ownerIndex = result.indexOfLast { !it.isBackground }
                val bgOtherSide = when (prop) {
                    7 -> false
                    8 -> true
                    else -> result.getOrNull(ownerIndex)?.otherSide ?: false
                }
                val bgLine = lineOf(
                    lineStart = lineStart,
                    segments = segments,
                    translation = "",
                    agent = YosLyricLine.BACKGROUND_AGENT,
                    otherSide = bgOtherSide,
                    explicitWordTiming = true
                )
                if (ownerIndex >= 0) {
                    result[ownerIndex] = result[ownerIndex].copy(
                        otherLrcEntries = result[ownerIndex].otherLrcEntries + bgLine
                    )
                } else {
                    result += bgLine
                }
            } else {
                val agent = if (isRight) "v2" else YosLyricLine.DEFAULT_AGENT
                result += lineOf(
                    lineStart = lineStart,
                    segments = segments,
                    translation = "",
                    agent = agent,
                    otherSide = isRight,
                    explicitWordTiming = true
                )
            }
        }
        return result
    }

    // ── YRC & QRC ──

    private fun parseYrc(text: String): List<YosLyricLine> =
        text.lines().mapNotNull { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || (line.startsWith("{") && line.endsWith("}"))) return@mapNotNull null
            val lineMatch = yrcLineRegex.find(line) ?: return@mapNotNull null
            val lineStart = lineMatch.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
            val lineDuration = lineMatch.groupValues[2].toFloatOrNull() ?: 0f
            val body = line.substring(lineMatch.range.last + 1)
            val segments = yrcWordRegex.findAll(body).mapNotNull { word ->
                val rawStart = word.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
                val duration = word.groupValues[2].toFloatOrNull() ?: 0f
                val lyric = cleanLyricTokenText(word.groupValues[3])
                if (lyric.isEmpty()) null else LyricSegment(rawStart, rawStart + duration, lyric)
            }.toList()
            val fallbackText = cleanLyricText(body.replace(yrcWordRegex, ""))
            when {
                segments.isNotEmpty() -> lineOf(lineStart, segments, "", explicitWordTiming = true)
                fallbackText.isNotBlank() -> lineOf(
                    lineStart,
                    listOf(LyricSegment(lineStart, lineStart + lineDuration, fallbackText)),
                    "",
                    explicitWordTiming = false
                )
                lineDuration > 0f -> blankLine(lineStart, lineStart + lineDuration)
                else -> null
            }
        }

    private fun parseQrc(text: String): List<YosLyricLine> =
        text.lines().mapNotNull { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || metadataRegex.matches(line)) return@mapNotNull null
            val lineMatch = qrcLineRegex.find(line) ?: return@mapNotNull null
            val lineStart = lineMatch.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
            val lineDuration = lineMatch.groupValues[2].toFloatOrNull() ?: 0f
            val body = line.substring(lineMatch.range.last + 1)
            val suffixSegments = parseQrcStyleSegments(body)
            val prefixSegments = if (suffixSegments.isEmpty()) {
                yrcWordRegex.findAll(body).mapNotNull { word ->
                    val start = word.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
                    val duration = word.groupValues[2].toFloatOrNull() ?: 0f
                    val lyric = cleanLyricTokenText(word.groupValues[3])
                    if (lyric.isEmpty()) null else LyricSegment(start, start + duration, lyric)
                }.toList()
            } else emptyList()
            val segments = if (suffixSegments.isNotEmpty()) suffixSegments else prefixSegments
            val fallbackText = cleanLyricText(body.replace(qrcWordRegex, "").replace(yrcWordRegex, ""))
            when {
                segments.isNotEmpty() -> lineOf(lineStart, segments, "", explicitWordTiming = true)
                fallbackText.isNotBlank() -> lineOf(
                    lineStart,
                    listOf(LyricSegment(lineStart, lineStart + lineDuration, fallbackText)),
                    "",
                    explicitWordTiming = false
                )
                lineDuration > 0f -> blankLine(lineStart, lineStart + lineDuration)
                else -> null
            }
        }

    private fun parseQrcStyleSegments(body: String): List<LyricSegment> =
        qrcWordRegex.findAll(body).mapNotNull { word ->
            val lyric = cleanLyricTokenText(word.groupValues[1])
            val start = word.groupValues[2].toFloatOrNull() ?: return@mapNotNull null
            val duration = word.groupValues[3].toFloatOrNull() ?: 0f
            if (lyric.isEmpty()) null else LyricSegment(start, start + duration, lyric)
        }.toList()

    // ── SRT ──

    private fun parseSrt(text: String): List<YosLyricLine> {
        val blocks = text.replace("\r\n", "\n").replace('\r', '\n').split(Regex("""\n\s*\n"""))
        val lines = mutableListOf<YosLyricLine>()
        for (block in blocks) {
            val blockLines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (blockLines.isEmpty()) continue
            val timingIdx = blockLines.indexOfFirst { srtCueTimingRegex.matches(it) }
            if (timingIdx < 0) continue
            val match = srtCueTimingRegex.matchEntire(blockLines[timingIdx]) ?: continue
            val startMs = parseSubtitleTimeMs(match.groupValues[1]) ?: continue
            val endMs = (parseSubtitleTimeMs(match.groupValues[2]) ?: startMs).coerceAtLeast(startMs)
            val contentLines = blockLines.drop(timingIdx + 1)
                .map { cleanLyricText(stripSubtitleMarkup(it)) }
                .filter { it.isNotBlank() }
            if (contentLines.isEmpty()) continue
            val textBody = contentLines.joinToString("\n")
            lines += lineOf(
                lineStart = startMs,
                segments = listOf(LyricSegment(startMs, endMs, textBody)),
                translation = "",
                explicitWordTiming = false
            )
        }
        return lines
    }

    // ── WebVTT ──

    private val vttTimingRegex = Regex(
        """^\s*((?:\d{1,2}:)?\d{2}:\d{2}\.\d{1,3})\s*-->\s*((?:\d{1,2}:)?\d{2}:\d{2}\.\d{1,3})(?:\s+.*)?$"""
    )
    private val vttInlineTimestampRegex = Regex("""<((?:\d{1,2}:)?\d{2}:\d{2}\.\d{1,3})>""")
    private val vttVoiceTagRegex = Regex("""<v(?:\.[^>\s]+)*\s+([^>]+)>""", RegexOption.IGNORE_CASE)

    private fun parseWebVtt(text: String): List<YosLyricLine> {
        val blocks = text.replace("\r\n", "\n").replace('\r', '\n').split(Regex("""\n\s*\n"""))
        val lines = mutableListOf<YosLyricLine>()
        val speakers = LinkedHashMap<String, String>()
        for (block in blocks) {
            val blockLines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (blockLines.isEmpty()) continue
            val first = blockLines.first().trim()
            if (first.startsWith("WEBVTT") || first.startsWith("NOTE") ||
                first.startsWith("STYLE") || first.startsWith("REGION")
            ) continue
            val timingIdx = blockLines.indexOfFirst { vttTimingRegex.matches(it.trim()) }
            if (timingIdx < 0) continue
            val match = vttTimingRegex.matchEntire(blockLines[timingIdx].trim()) ?: continue
            val startMs = parseSubtitleTimeMs(match.groupValues[1]) ?: continue
            val endMs = (parseSubtitleTimeMs(match.groupValues[2]) ?: startMs).coerceAtLeast(startMs)
            val rawCue = blockLines.drop(timingIdx + 1).joinToString("\n").trim()
            if (rawCue.isEmpty()) continue

            val voiceMatch = vttVoiceTagRegex.find(rawCue)
            val speaker = voiceMatch?.groupValues?.get(1)?.trim()
            val agent = if (speaker != null) {
                speakers.getOrPut(speaker) { "v${speakers.size + 1}" }
            } else YosLyricLine.DEFAULT_AGENT
            val otherSide = isSecondaryAgent(agent, emptyMap())

            if (vttInlineTimestampRegex.containsMatchIn(rawCue)) {
                val markers = vttInlineTimestampRegex.findAll(rawCue).toList()
                val segments = mutableListOf<LyricSegment>()
                val prefix = cleanLyricTokenText(stripVttMarkup(rawCue.substring(0, markers.first().range.first)))
                val firstMarkerMs = parseSubtitleTimeMs(markers.first().groupValues[1]) ?: startMs
                if (prefix.isNotEmpty()) {
                    segments += LyricSegment(startMs, firstMarkerMs.coerceAtLeast(startMs), prefix)
                }
                markers.forEachIndexed { i, marker ->
                    val segStart = parseSubtitleTimeMs(marker.groupValues[1]) ?: return@forEachIndexed
                    val segEndRaw = markers.getOrNull(i + 1)?.let { parseSubtitleTimeMs(it.groupValues[1]) } ?: endMs
                    val textStart = marker.range.last + 1
                    val textEnd = markers.getOrNull(i + 1)?.range?.first ?: rawCue.length
                    val segText = cleanLyricTokenText(stripVttMarkup(rawCue.substring(textStart, textEnd)))
                    if (segText.isNotEmpty()) {
                        segments += LyricSegment(segStart, segEndRaw.coerceAtLeast(segStart), segText)
                    }
                }
                if (segments.isNotEmpty()) {
                    lines += lineOf(
                        lineStart = startMs,
                        segments = segments,
                        translation = "",
                        agent = agent,
                        otherSide = otherSide,
                        explicitWordTiming = segments.any { it.endMs > it.startMs }
                    )
                }
            } else {
                val cleaned = cleanLyricText(stripVttMarkup(rawCue))
                if (cleaned.isNotBlank()) {
                    lines += lineOf(
                        lineStart = startMs,
                        segments = listOf(LyricSegment(startMs, endMs, cleaned)),
                        translation = "",
                        agent = agent,
                        otherSide = otherSide,
                        explicitWordTiming = false
                    )
                }
            }
        }
        return lines
    }

    private fun stripVttMarkup(raw: String): String =
        raw.replace(Regex("""<rt\b[^>]*>.*?</rt\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""</?(?:c|i|b|u|v|lang|ruby|rp)\b[^>]*>""", RegexOption.IGNORE_CASE), "")

    private fun stripSubtitleMarkup(raw: String): String =
        raw.replace(Regex("""\{\\[^}]*\}"""), "")
            .replace(Regex("""</?(?:i|b|u|s|font|span)\b[^>]*>""", RegexOption.IGNORE_CASE), "")

    // ── ASS / SSA ──

    private val assOverrideBlockRegex = Regex("""\{([^}]*)\}""")
    private val assKaraokeTagRegex = Regex("""\\(?:kf|ko|kt|K|k)(\d+)""")

    private fun parseAss(text: String): List<YosLyricLine> {
        var inEvents = false
        var startCol = 1
        var endCol = 2
        var styleCol = 3
        var textCol = 9
        var columnCount = 10

        val lines = mutableListOf<YosLyricLine>()
        val metaByEntry = mutableListOf<Triple<Float, Float, String>>() // startMs, declaredEndMs, style

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                inEvents = line.equals("[Events]", ignoreCase = true)
                continue
            }
            if (inEvents && line.startsWith("Format:", ignoreCase = true)) {
                val cols = line.substringAfter(":").split(",").map { it.trim().lowercase() }
                startCol = cols.indexOf("start").takeIf { it >= 0 } ?: startCol
                endCol = cols.indexOf("end").takeIf { it >= 0 } ?: endCol
                styleCol = cols.indexOf("style").takeIf { it >= 0 } ?: styleCol
                textCol = cols.indexOf("text").takeIf { it >= 0 } ?: (cols.size - 1)
                columnCount = cols.size
                continue
            }
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
            val payload = line.substringAfter(":").trimStart()
            val parts = payload.split(",", limit = columnCount)
            if (parts.size <= maxOf(startCol, endCol, textCol)) continue
            val startMs = parseAssTimeMs(parts[startCol].trim()) ?: continue
            val endMs = (parseAssTimeMs(parts[endCol].trim()) ?: startMs).coerceAtLeast(startMs)
            val style = parts.getOrNull(styleCol)?.trim().orEmpty()
            val rawText = parts[textCol]

            val entry = parseAssDialogueText(startMs, endMs, rawText) ?: continue
            // 双语 ASS 常见两条同起止时间、不同 Style 的 Dialogue：按声明起止时间合入前一条作翻译
            val existingIdx = metaByEntry.indexOfLast { (prevStart, prevDeclaredEnd, prevStyle) ->
                prevStyle != style &&
                    abs(prevStart - startMs) < 15f &&
                    abs(prevDeclaredEnd - endMs) < 50f
            }
            if (existingIdx >= 0 && lines[existingIdx].translation.isBlank()) {
                lines[existingIdx] = lines[existingIdx].copy(translation = entry.text)
            } else {
                lines += entry
                metaByEntry += Triple(startMs, endMs, style)
            }
        }
        return lines
    }

    private fun parseAssDialogueText(startMs: Float, endMs: Float, rawText: String): YosLyricLine? {
        val hasKaraoke = assOverrideBlockRegex.findAll(rawText).any { assKaraokeTagRegex.containsMatchIn(it.groupValues[1]) }
        if (!hasKaraoke) {
            val cleaned = cleanLyricText(normalizeAssEscapes(rawText.replace(assOverrideBlockRegex, "")))
            if (cleaned.isBlank()) return null
            return lineOf(
                lineStart = startMs,
                segments = listOf(LyricSegment(startMs, endMs, cleaned)),
                translation = "",
                explicitWordTiming = false
            )
        }
        // 解析卡拉 OK 标签：{\k35}字，单位为厘秒（10ms）
        val segments = mutableListOf<LyricSegment>()
        var cursorMs = startMs
        var lastIndex = 0
        var pendingDurationMs: Float? = null

        fun flushChunk(chunkRaw: String) {
            val chunk = cleanLyricTokenText(normalizeAssEscapes(chunkRaw))
            val dur = pendingDurationMs
            if (chunk.isNotEmpty()) {
                val segEnd = if (dur != null) cursorMs + dur else cursorMs
                segments += LyricSegment(cursorMs, segEnd.coerceAtLeast(cursorMs), chunk)
                cursorMs = segEnd
            } else if (dur != null) {
                // 纯停顿 {\k50} 后紧跟下一个标签，推进游标
                cursorMs += dur
            }
            pendingDurationMs = null
        }

        for (match in assOverrideBlockRegex.findAll(rawText)) {
            val before = rawText.substring(lastIndex, match.range.first)
            if (before.isNotEmpty() || pendingDurationMs != null) {
                flushChunk(before)
            }
            val tags = match.groupValues[1]
            val kMatches = assKaraokeTagRegex.findAll(tags).toList()
            if (kMatches.isNotEmpty()) {
                val totalCs = kMatches.sumOf { it.groupValues[1].toIntOrNull() ?: 0 }
                pendingDurationMs = totalCs * 10f
            }
            lastIndex = match.range.last + 1
        }
        if (lastIndex < rawText.length || pendingDurationMs != null) {
            flushChunk(rawText.substring(lastIndex))
        }
        if (segments.isEmpty()) return null
        val explicitWord = segments.any { it.endMs > it.startMs }
        return lineOf(
            lineStart = startMs,
            segments = segments,
            translation = "",
            explicitWordTiming = explicitWord
        ).copy(ttmlEffects = explicitWord)
    }

    private fun normalizeAssEscapes(raw: String): String =
        raw.replace("\\N", "\n")
            .replace("\\n", "\n")
            .replace("\\h", " ")

    private fun parseAssTimeMs(raw: String): Float? {
        val parts = raw.split(":")
        if (parts.size != 3) return null
        val hours = parts[0].toIntOrNull() ?: return null
        val minutes = parts[1].toIntOrNull() ?: return null
        val secStr = parts[2].replace(',', '.')
        val seconds = secStr.substringBefore('.').toIntOrNull() ?: return null
        val fracStr = secStr.substringAfter('.', "")
        val fracMs = parseFractionalMs(fracStr)
        return (hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + fracMs).toFloat()
    }

    // ── TTML (W3C / Apple Music / AMLL) ──

    private fun parseTtml(text: String): List<YosLyricLine> =
        parseTtmlDom(text).ifEmpty { parseTtmlRegex(text) }

    /** 逐字时长由源格式显式给出（TTML Word/KRC/YRC/QRC/Lyricify 逐字），长音强调才可信 */
    private fun withEmphasis(lines: List<YosLyricLine>): List<YosLyricLine> = lines.map { line ->
        val enable = line.hasWordTiming
        line.copy(
            ttmlEffects = enable,
            otherLrcEntries = line.otherLrcEntries.map { child ->
                child.copy(ttmlEffects = child.hasWordTiming)
            }
        )
    }

    private fun parseTtmlDom(text: String): List<YosLyricLine> = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { isXIncludeAware = false }
            runCatching { isExpandEntityReferences = false }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
        val root = doc.documentElement ?: return@runCatching emptyList()

        val timingMode = root.attrLocal("timing")?.trim()?.lowercase()
        val lineOnlyTiming = timingMode == "line"
        val frameRate = root.attrLocal("frameRate")?.toFloatOrNull()?.takeIf { it > 0f } ?: 30f
        val tickRate = root.attrLocal("tickRate")?.toFloatOrNull()?.takeIf { it > 0f } ?: 1000f

        val headMeta = parseTtmlHead(root)
        val lines = mutableListOf<YosLyricLine>()

        fun walkContainer(element: Element, inheritedDivStart: Float, inheritedAgent: String, isSeq: Boolean) {
            var seqCursor = inheritedDivStart
            val children = element.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.localNameLower()) {
                    "body", "div" -> {
                        val containerIsSeq = node.attrLocal("timeContainer")?.equals("seq", ignoreCase = true) == true
                        val rawBegin = parseTtmlTimeMs(node.attrLocal("begin"), frameRate, tickRate)
                        val divStart = when {
                            rawBegin != null -> resolveTtmlTimestamp(rawBegin, inheritedDivStart, isSeq)
                            isSeq -> seqCursor
                            else -> inheritedDivStart
                        }
                        val divAgent = node.attrLocal("agent") ?: inheritedAgent
                        walkContainer(node, divStart, divAgent, containerIsSeq)
                        if (isSeq) {
                            val rawEnd = parseTtmlTimeMs(node.attrLocal("end"), frameRate, tickRate)
                            val rawDur = parseTtmlTimeMs(node.attrLocal("dur"), frameRate, tickRate)
                            seqCursor = rawEnd ?: (divStart + (rawDur ?: 0f))
                        }
                    }
                    "p" -> {
                        val parsedLine = parseTtmlParagraph(
                            p = node,
                            divStart = inheritedDivStart,
                            divAgent = inheritedAgent,
                            inSeqContainer = isSeq,
                            seqCursor = seqCursor,
                            lineOnlyTiming = lineOnlyTiming,
                            frameRate = frameRate,
                            tickRate = tickRate,
                            headMeta = headMeta
                        )
                        if (parsedLine != null) {
                            lines += parsedLine
                            if (isSeq) seqCursor = parsedLine.endMs
                        }
                    }
                }
            }
        }

        walkContainer(root, inheritedDivStart = 0f, inheritedAgent = YosLyricLine.DEFAULT_AGENT, isSeq = false)
        lines
    }.getOrElse { emptyList() }

    private fun parseTtmlHead(root: Element): TtmlHeadMetadata {
        val agents = mutableListOf<Pair<String, String>>() // id -> type
        val translationsByLang = LinkedHashMap<String, MutableMap<String, MetadataLineText>>()
        val romajiByLang = LinkedHashMap<String, MutableMap<String, MetadataLineText>>()

        fun walkHead(el: Element) {
            val children = el.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                when (child.localNameLower()) {
                    "agent" -> {
                        val id = child.attrLocal("id")?.trim().orEmpty()
                        val type = child.attrLocal("type")?.trim()?.lowercase().orEmpty()
                        if (id.isNotEmpty()) agents += id to type
                    }
                    "translation" -> {
                        val lang = child.attrLocal("lang")?.trim().orEmpty()
                        val map = translationsByLang.getOrPut(lang) { LinkedHashMap() }
                        collectMetadataTexts(child, map)
                    }
                    "transliteration" -> {
                        val lang = child.attrLocal("lang")?.trim().orEmpty()
                        val map = romajiByLang.getOrPut(lang) { LinkedHashMap() }
                        collectMetadataTexts(child, map)
                    }
                    else -> walkHead(child)
                }
            }
        }

        val children = root.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (child.localNameLower() == "head") walkHead(child)
        }

        val agentSides = LinkedHashMap<String, Boolean>()
        var primaryPersonId: String? = agents.firstOrNull { it.first.equals("v1", ignoreCase = true) }?.first
            ?: agents.firstOrNull { it.second.isEmpty() || it.second == "person" }?.first
        for ((id, type) in agents) {
            val side = when {
                type == "group" || type == "other" -> false
                id == primaryPersonId -> false
                else -> true
            }
            agentSides[id.lowercase()] = side
        }

        val preferredTranslations = selectPreferredMetadataTrack(translationsByLang)
        val preferredRomaji = selectPreferredMetadataTrack(romajiByLang)
        return TtmlHeadMetadata(agentSides, preferredTranslations, preferredRomaji)
    }

    private fun collectMetadataTexts(container: Element, target: MutableMap<String, MetadataLineText>) {
        val children = container.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.localNameLower() != "text") continue
            val key = node.attrLocal("for")?.trim().orEmpty()
            if (key.isEmpty()) continue
            val mainBuf = StringBuilder()
            val bgBuf = StringBuilder()
            extractMetadataNodeText(node, inBg = false, mainBuf = mainBuf, bgBuf = bgBuf)
            val main = cleanDomLyricText(mainBuf.toString())
            val bg = cleanDomLyricText(bgBuf.toString())
            if (main.isNotBlank() || bg.isNotBlank()) {
                target[key] = MetadataLineText(main = main, background = bg)
            }
        }
    }

    private fun extractMetadataNodeText(node: Node, inBg: Boolean, mainBuf: StringBuilder, bgBuf: StringBuilder) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val value = child.nodeValue.orEmpty()
                    if (inBg) bgBuf.append(value) else mainBuf.append(value)
                }
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    when (el.localNameLower()) {
                        "br" -> if (inBg) bgBuf.append('\n') else mainBuf.append('\n')
                        else -> {
                            val role = normalizeTtmlRole(el.attrLocal("role"))
                            extractMetadataNodeText(el, inBg || role == "x-bg", mainBuf, bgBuf)
                        }
                    }
                }
            }
        }
    }

    private fun selectPreferredMetadataTrack(
        tracks: Map<String, Map<String, MetadataLineText>>
    ): Map<String, MetadataLineText> {
        if (tracks.isEmpty()) return emptyMap()
        if (tracks.size == 1) return tracks.values.first()
        val deviceLang = Locale.getDefault().language.lowercase()
        val matched = tracks.entries.firstOrNull { (lang, _) ->
            lang.isNotEmpty() && lang.lowercase().substringBefore('-').substringBefore('_') == deviceLang
        }
        return matched?.value ?: tracks.values.first()
    }

    private fun parseTtmlParagraph(
        p: Element,
        divStart: Float,
        divAgent: String,
        inSeqContainer: Boolean,
        seqCursor: Float,
        lineOnlyTiming: Boolean,
        frameRate: Float,
        tickRate: Float,
        headMeta: TtmlHeadMetadata
    ): YosLyricLine? {
        val rawBegin = parseTtmlTimeMs(p.attrLocal("begin"), frameRate, tickRate)
        val lineStart = when {
            rawBegin != null -> resolveTtmlTimestamp(rawBegin, divStart, inSeqContainer)
            inSeqContainer -> seqCursor
            else -> divStart
        }
        val rawEnd = parseTtmlTimeMs(p.attrLocal("end"), frameRate, tickRate)
        val rawDur = parseTtmlTimeMs(p.attrLocal("dur"), frameRate, tickRate)
        val lineEnd = when {
            rawEnd != null -> resolveTtmlTimestamp(rawEnd, divStart, inSeqContainer).coerceAtLeast(lineStart)
            rawDur != null -> (lineStart + rawDur).coerceAtLeast(lineStart)
            else -> lineStart
        }
        val agent = p.attrLocal("agent")?.trim()?.ifEmpty { null } ?: divAgent
        val otherSide = isSecondaryAgent(agent, headMeta.agentSides)
        val lineKey = p.attrLocal("key")?.trim().orEmpty()

        val plainBuf = StringBuilder()
        var translation = ""
        var romaji = ""
        val mainSegments = mutableListOf<LyricSegment>()
        val backgrounds = mutableListOf<ParsedBackground>()
        val pendingPrefix = StringBuilder()

        fun resolveSpanTime(raw: String?, baseStart: Float, parentHasExplicitTime: Boolean): Float? {
            val parsed = parseTtmlTimeMs(raw, frameRate, tickRate) ?: return null
            // Apple Music / AMLL <span> 时间戳均为绝对媒体时间；
            // 只有当父节点明确远大于子节点且子节点接近 0（相对偏移）时才加 baseStart，
            // 绝不把早于 <p begin> 几十~几百毫秒的绝对时间错判为相对偏移！
            return if (parentHasExplicitTime && baseStart >= 10_000f && parsed < 5_000f && baseStart - parsed > 5_000f) {
                baseStart + parsed
            } else {
                parsed
            }
        }

        fun appendToSegments(target: MutableList<LyricSegment>, prefixBuf: StringBuilder, rawText: String) {
            if (!isInlineTtmlText(rawText)) return
            val cleaned = cleanDomTokenText(rawText)
            if (cleaned.isEmpty()) return
            if (target.isNotEmpty()) {
                val last = target.lastIndex
                target[last] = target[last].copy(text = target[last].text + cleaned)
            } else if (cleaned.isNotBlank()) {
                prefixBuf.append(cleaned)
            }
        }

        fun parseBackgroundSpan(bgEl: Element): ParsedBackground? {
            val bgBegin = resolveSpanTime(bgEl.attrLocal("begin"), lineStart, rawBegin != null)
            val bgEnd = resolveSpanTime(bgEl.attrLocal("end"), lineStart, rawBegin != null)
                ?: bgBegin?.let { start -> parseTtmlTimeMs(bgEl.attrLocal("dur"), frameRate, tickRate)?.let { start + it } }
            val bgSegments = mutableListOf<LyricSegment>()
            val bgPlain = StringBuilder()
            val bgPrefix = StringBuilder()
            var bgTrans = ""
            var bgRomaji = ""

            fun walkBg(node: Node) {
                val children = node.childNodes
                for (i in 0 until children.length) {
                    val child = children.item(i)
                    when (child.nodeType) {
                        Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                            val value = child.nodeValue.orEmpty()
                            bgPlain.append(value)
                            appendToSegments(bgSegments, bgPrefix, value)
                        }
                        Node.ELEMENT_NODE -> {
                            val el = child as Element
                            when (el.localNameLower()) {
                                "br" -> bgPlain.append('\n')
                                "span" -> {
                                    when (normalizeTtmlRole(el.attrLocal("role"))) {
                                        "x-translation" -> if (bgTrans.isBlank()) {
                                            bgTrans = cleanDomLyricText(collectPlainText(el))
                                        }
                                        "x-roman" -> if (bgRomaji.isBlank()) {
                                            bgRomaji = cleanDomLyricText(collectPlainText(el))
                                        }
                                        else -> {
                                            val sStart = resolveSpanTime(el.attrLocal("begin"), bgBegin ?: lineStart, rawBegin != null)
                                            val sEnd = resolveSpanTime(el.attrLocal("end"), bgBegin ?: lineStart, rawBegin != null)
                                                ?: sStart?.let { st ->
                                                    parseTtmlTimeMs(el.attrLocal("dur"), frameRate, tickRate)?.let { st + it }
                                                }
                                            val innerText = collectPlainText(el)
                                            bgPlain.append(innerText)
                                            val cleanedToken = cleanDomTokenText(innerText)
                                            if (sStart != null && sEnd != null && cleanedToken.isNotEmpty()) {
                                                val prefixText = if (bgPrefix.isNotEmpty()) {
                                                    val pStr = bgPrefix.toString()
                                                    bgPrefix.setLength(0)
                                                    pStr
                                                } else ""
                                                bgSegments += LyricSegment(
                                                    sStart,
                                                    sEnd.coerceAtLeast(sStart),
                                                    prefixText + cleanedToken
                                                )
                                            } else if (cleanedToken.isNotEmpty()) {
                                                appendToSegments(bgSegments, bgPrefix, innerText)
                                            }
                                        }
                                    }
                                }
                                else -> walkBg(el)
                            }
                        }
                    }
                }
            }

            walkBg(bgEl)

            // 如果 <span ttm:role="x-bg" begin="..." end="..."> 自身带时间且内部无子定时 span
            val cleanedPlain = cleanDomLyricText(bgPlain.toString())
            if (bgSegments.isEmpty() && bgBegin != null && bgEnd != null && cleanedPlain.isNotBlank()) {
                bgSegments += LyricSegment(bgBegin, bgEnd.coerceAtLeast(bgBegin), cleanedPlain)
            }
            if (bgSegments.isEmpty() && cleanedPlain.isBlank()) return null
            val effectiveStart = bgSegments.firstOrNull()?.startMs ?: bgBegin ?: lineStart
            val effectiveEnd = bgSegments.maxOfOrNull { it.endMs } ?: bgEnd ?: lineEnd
            return ParsedBackground(
                startMs = effectiveStart,
                endMs = effectiveEnd.coerceAtLeast(effectiveStart),
                segments = bgSegments,
                plainText = cleanedPlain,
                translation = bgTrans,
                romaji = bgRomaji
            )
        }

        fun walkParagraph(node: Node) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                        val value = child.nodeValue.orEmpty()
                        plainBuf.append(value)
                        appendToSegments(mainSegments, pendingPrefix, value)
                    }
                    Node.ELEMENT_NODE -> {
                        val el = child as Element
                        when (el.localNameLower()) {
                            "br" -> plainBuf.append('\n')
                            "span" -> {
                                when (normalizeTtmlRole(el.attrLocal("role"))) {
                                    "x-translation" -> if (translation.isBlank()) {
                                        translation = cleanDomLyricText(collectPlainText(el))
                                    }
                                    "x-roman" -> if (romaji.isBlank()) {
                                        romaji = cleanDomLyricText(collectPlainText(el))
                                    }
                                    "x-bg" -> {
                                        parseBackgroundSpan(el)?.let { backgrounds += it }
                                    }
                                    else -> {
                                        val sStart = resolveSpanTime(el.attrLocal("begin"), lineStart, rawBegin != null)
                                        val sEnd = resolveSpanTime(el.attrLocal("end"), lineStart, rawBegin != null)
                                            ?: sStart?.let { st ->
                                                parseTtmlTimeMs(el.attrLocal("dur"), frameRate, tickRate)?.let { st + it }
                                            }
                                        val hasSpecialDescendant = hasSpecialRoleChild(el)
                                        if (hasSpecialDescendant) {
                                            walkParagraph(el)
                                        } else {
                                            val innerText = collectPlainText(el)
                                            plainBuf.append(innerText)
                                            val cleanedToken = cleanDomTokenText(innerText)
                                            if (sStart != null && sEnd != null && cleanedToken.isNotEmpty()) {
                                                val prefixText = if (pendingPrefix.isNotEmpty()) {
                                                    val pStr = pendingPrefix.toString()
                                                    pendingPrefix.setLength(0)
                                                    pStr
                                                } else ""
                                                mainSegments += LyricSegment(
                                                    sStart,
                                                    sEnd.coerceAtLeast(sStart),
                                                    prefixText + cleanedToken
                                                )
                                            } else if (cleanedToken.isNotEmpty()) {
                                                appendToSegments(mainSegments, pendingPrefix, innerText)
                                            }
                                        }
                                    }
                                }
                            }
                            else -> walkParagraph(el)
                        }
                    }
                }
            }
        }

        walkParagraph(p)

        // 合并 Apple Music <iTunesMetadata> 中的翻译与音译（不覆盖已有内联值）
        val metaTrans = if (lineKey.isNotEmpty()) headMeta.translationsByKey[lineKey] else null
        val metaRomaji = if (lineKey.isNotEmpty()) headMeta.romajiByKey[lineKey] else null
        if (translation.isBlank() && metaTrans != null && metaTrans.main.isNotBlank()) {
            translation = metaTrans.main
        }
        if (romaji.isBlank() && metaRomaji != null && metaRomaji.main.isNotBlank()) {
            romaji = metaRomaji.main
        }

        val plain = cleanDomLyricText(plainBuf.toString())
        val main = when {
            mainSegments.isNotEmpty() -> {
                val wordTimed = !lineOnlyTiming && mainSegments.any { it.endMs > it.startMs }
                lineOf(
                    lineStart = lineStart,
                    segments = mainSegments,
                    translation = translation,
                    agent = agent,
                    romaji = romaji,
                    otherSide = otherSide,
                    explicitWordTiming = wordTimed
                ).copy(ttmlEffects = wordTimed)
            }
            plain.isNotBlank() -> lineOf(
                lineStart = lineStart,
                segments = listOf(LyricSegment(lineStart, lineEnd, plain)),
                translation = translation,
                agent = agent,
                romaji = romaji,
                otherSide = otherSide,
                explicitWordTiming = false
            ).copy(ttmlEffects = false)
            lineEnd > lineStart -> blankLine(lineStart, lineEnd)
            else -> null
        } ?: return null

        if (backgrounds.isEmpty()) return main

        val bgLines = backgrounds.mapIndexed { idx, bg ->
            val bgTranslation = bg.translation.ifBlank {
                if (idx == 0) metaTrans?.background.orEmpty() else ""
            }
            val bgRomaji = bg.romaji.ifBlank {
                if (idx == 0) metaRomaji?.background.orEmpty() else ""
            }
            if (bg.segments.isNotEmpty()) {
                val wordTimed = !lineOnlyTiming && bg.segments.any { it.endMs > it.startMs }
                lineOf(
                    lineStart = bg.startMs,
                    segments = bg.segments,
                    translation = bgTranslation,
                    agent = YosLyricLine.BACKGROUND_AGENT,
                    romaji = bgRomaji,
                    otherSide = otherSide,
                    explicitWordTiming = wordTimed
                ).copy(ttmlEffects = wordTimed)
            } else {
                lineOf(
                    lineStart = bg.startMs,
                    segments = listOf(LyricSegment(bg.startMs, bg.endMs, bg.plainText)),
                    translation = bgTranslation,
                    agent = YosLyricLine.BACKGROUND_AGENT,
                    romaji = bgRomaji,
                    otherSide = otherSide,
                    explicitWordTiming = false
                ).copy(ttmlEffects = false)
            }
        }
        return main.copy(otherLrcEntries = bgLines)
    }

    private fun hasSpecialRoleChild(el: Element): Boolean {
        val children = el.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (child.localNameLower() == "span" && normalizeTtmlRole(child.attrLocal("role")) != null) return true
            if (hasSpecialRoleChild(child)) return true
        }
        return false
    }

    private fun collectPlainText(node: Node): String {
        val buf = StringBuilder()
        fun walk(current: Node) {
            val children = current.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> buf.append(child.nodeValue.orEmpty())
                    Node.ELEMENT_NODE -> {
                        val el = child as Element
                        if (el.localNameLower() == "br") buf.append('\n') else walk(el)
                    }
                }
            }
        }
        walk(node)
        return buf.toString()
    }

    private fun Element.localNameLower(): String =
        (localName ?: tagName.substringAfter(':')).lowercase()

    private fun Element.attrLocal(name: String): String? {
        val attrs = attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val local = attr.localName ?: attr.nodeName.substringAfter(':')
            if (local == name) return attr.nodeValue
        }
        return null
    }

    private fun resolveTtmlTimestamp(raw: Float, parentStart: Float, inSeq: Boolean): Float =
        if (inSeq && parentStart > 0f && raw < parentStart) parentStart + raw else raw

    /** 仅在 XML 畸形无法通过 DOM 解析时兜底使用 */
    private fun parseTtmlRegex(text: String): List<YosLyricLine> =
        ttmlPRegex.findAll(text).mapNotNull { p ->
            val pAttrs = parseXmlAttrs(p.groupValues[1])
            val body = p.groupValues[2]
            val lineStart = parseTtmlTimeMs(pAttrs["begin"]) ?: 0f
            val lineEnd = parseTtmlTimeMs(pAttrs["end"]) ?: (lineStart + (parseTtmlTimeMs(pAttrs["dur"]) ?: 0f))
            val agent = pAttrs["agent"] ?: YosLyricLine.DEFAULT_AGENT
            val otherSide = isSecondaryAgent(agent, emptyMap())
            val spans = mutableListOf<LyricSegment>()
            val backgroundSpans = mutableListOf<LyricSegment>()
            var translation = ""
            var romaji = ""
            ttmlAnySpanRegex.findAll(body).forEach { span ->
                val attrs = parseXmlAttrs(span.groupValues[1])
                val lyric = cleanLyricTokenText(stripXml(span.groupValues[2]))
                if (lyric.isBlank()) return@forEach
                val role = normalizeTtmlRole(attrs["role"])
                if (role == "x-translation") {
                    if (translation.isBlank()) translation = cleanLyricText(lyric)
                    return@forEach
                }
                if (role == "x-roman") {
                    if (romaji.isBlank()) romaji = cleanLyricText(lyric)
                    return@forEach
                }
                val start = parseTtmlTimeMs(attrs["begin"]) ?: lineStart
                val end = parseTtmlTimeMs(attrs["end"])
                    ?: (start + (parseTtmlTimeMs(attrs["dur"]) ?: estimateSegmentDuration(lyric)))
                val segment = LyricSegment(start, end.coerceAtLeast(start), lyric)
                if (role == "x-bg") backgroundSpans += segment else spans += segment
            }
            val plain = cleanLyricText(stripXml(body))
            val main = when {
                spans.isNotEmpty() -> {
                    val wordTimed = spans.any { it.endMs > it.startMs }
                    lineOf(lineStart, spans, translation, agent, romaji, otherSide, explicitWordTiming = wordTimed)
                        .copy(ttmlEffects = wordTimed)
                }
                plain.isNotBlank() -> lineOf(
                    lineStart,
                    listOf(LyricSegment(lineStart, lineEnd.coerceAtLeast(lineStart), plain)),
                    translation,
                    agent,
                    romaji,
                    otherSide,
                    explicitWordTiming = false
                ).copy(ttmlEffects = false)
                lineEnd > lineStart -> blankLine(lineStart, lineEnd)
                else -> null
            }
            val background = backgroundSpans.takeIf { it.isNotEmpty() }?.let {
                val wordTimed = it.any { seg -> seg.endMs > seg.startMs }
                lineOf(
                    it.minOf(LyricSegment::startMs),
                    it,
                    "",
                    YosLyricLine.BACKGROUND_AGENT,
                    otherSide = otherSide,
                    explicitWordTiming = wordTimed
                ).copy(ttmlEffects = wordTimed)
            }
            if (main != null && background != null) main.copy(otherLrcEntries = listOf(background)) else main
        }.toList()

    // ── Line Construction & Normalization ──

    private fun isSecondaryAgent(agent: String, agentSides: Map<String, Boolean>): Boolean {
        val key = agent.trim().lowercase()
        agentSides[key]?.let { return it }
        if (key.isEmpty() || key == YosLyricLine.DEFAULT_AGENT || key == YosLyricLine.BACKGROUND_AGENT ||
            key == "v1000" || key == "group" || key == "other"
        ) return false
        return true
    }

    /**
     * 构造规范化的单行歌词：
     * 绝不按时间戳重排 token（避免乱序时间戳把歌词文字打乱），改为保持原文阅读顺序并单调修复时间戳。
     */
    private fun lineOf(
        lineStart: Float,
        segments: List<LyricSegment>,
        translation: String,
        agent: String = YosLyricLine.DEFAULT_AGENT,
        romaji: String = "",
        otherSide: Boolean = isSecondaryAgent(agent, emptyMap()),
        explicitWordTiming: Boolean? = null
    ): YosLyricLine {
        val nonEmpty = segments.filter { it.text.isNotEmpty() }
        val effectiveLineStart = nonEmpty.firstOrNull()?.let { minOf(lineStart, it.startMs) } ?: lineStart
        var monotonicStart = effectiveLineStart
        val tokens = nonEmpty.map { segment ->
            val start = maxOf(segment.startMs, monotonicStart)
            val end = maxOf(segment.endMs, start)
            monotonicStart = start
            YosLyricToken(
                startMs = start,
                endMs = end,
                text = segment.text
            )
        }
        val endMs = tokens.maxOfOrNull { it.endMs } ?: effectiveLineStart
        return YosLyricLine(
            startMs = effectiveLineStart,
            endMs = endMs.coerceAtLeast(effectiveLineStart),
            tokens = tokens,
            translation = translation,
            romaji = romaji,
            agent = agent,
            otherSide = otherSide,
            explicitWordTiming = explicitWordTiming
        )
    }

    private fun blankLine(startMs: Float, endMs: Float = startMs): YosLyricLine =
        YosLyricLine(
            startMs = startMs,
            endMs = endMs.coerceAtLeast(startMs),
            tokens = emptyList(),
            explicitWordTiming = false
        )

    private fun extractOffsetMs(text: String): Float =
        offsetRegex.find(text)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f

    private fun applyOffset(
        lines: List<YosLyricLine>,
        offsetMs: Float
    ): List<YosLyricLine> {
        if (offsetMs == 0f) return lines
        return lines.map { line ->
            val startMs = (line.startMs - offsetMs).coerceAtLeast(0f)
            line.copy(
                startMs = startMs,
                endMs = (line.endMs - offsetMs).coerceAtLeast(startMs),
                tokens = line.tokens.map { token ->
                    val tokenStart = (token.startMs - offsetMs).coerceAtLeast(0f)
                    token.copy(
                        startMs = tokenStart,
                        endMs = (token.endMs - offsetMs).coerceAtLeast(tokenStart)
                    )
                },
                otherLrcEntries = applyOffset(line.otherLrcEntries, offsetMs)
            )
        }
    }

    private fun addOrMergeLine(lines: MutableList<YosLyricLine>, line: YosLyricLine) {
        val lineStart = line.startMs
        val existingIndex = lines.indexOfFirst { abs(it.startMs - lineStart) < 1f }
        if (existingIndex >= 0) {
            val existing = lines[existingIndex]
            lines[existingIndex] = when {
                line.agent != existing.agent -> existing.copy(otherLrcEntries = existing.otherLrcEntries + line)
                line.text.isBlank() -> existing
                existing.text.isBlank() -> line.copy(
                    translation = existing.translation.ifBlank { line.translation },
                    romaji = existing.romaji.ifBlank { line.romaji },
                    otherLrcEntries = existing.otherLrcEntries + line.otherLrcEntries
                )
                existing.translation.isBlank() -> existing.copy(translation = line.text)
                existing.romaji.isBlank() -> {
                    // 三行同时间戳（原文 + 罗马音 + 翻译 或 原文 + 翻译 + 罗马音）
                    val existingTransLooksRoman = looksLikeRomanization(existing.translation, existing.text)
                    val incomingLooksRoman = looksLikeRomanization(line.text, existing.text)
                    when {
                        existingTransLooksRoman && !incomingLooksRoman ->
                            existing.copy(romaji = existing.translation, translation = line.text)
                        incomingLooksRoman ->
                            existing.copy(romaji = line.text)
                        else -> existing.copy(translation = "${existing.translation}\n${line.text}")
                    }
                }
                else -> existing
            }
        } else {
            lines += line
        }
    }

    /** 判断某行是否是针对非拉丁原文的拉丁化音译（如日/韩/中文歌词配罗马音） */
    private fun looksLikeRomanization(candidate: String, original: String): Boolean {
        val originalHasNonLatin = original.any { ch ->
            ch.code > 0x024F && ch.isLetter()
        }
        if (!originalHasNonLatin) return false
        val letters = candidate.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        val latinCount = letters.count { it.code <= 0x024F }
        return latinCount.toFloat() / letters.length >= 0.85f
    }

    private fun normalizeParsedLines(lines: List<YosLyricLine>): List<YosLyricLine> {
        val normalized = lines.asSequence()
            .map { line ->
                val tokens = line.tokens.map { token ->
                    token.copy(text = normalizeWhitespaceOnly(token.text))
                }.filter { it.text.isNotEmpty() }
                val startMs = line.startMs.coerceAtLeast(0f)
                val endMs = (tokens.maxOfOrNull { it.endMs } ?: line.endMs).coerceAtLeast(startMs)
                line.copy(
                    startMs = startMs,
                    endMs = endMs,
                    tokens = tokens,
                    translation = cleanDomLyricText(line.translation),
                    romaji = cleanDomLyricText(line.romaji)
                )
            }
            .filter { line ->
                val text = line.text.trim().uppercase()
                text.isBlank() || (!text.startsWith("TITLE=") && !text.startsWith("ARTIST=") &&
                    !text.startsWith("ALBUM=") && !text.startsWith("GENRE=") &&
                    !text.startsWith("DATE=") && !text.startsWith("YEAR=") &&
                    !text.startsWith("TRACK=") && !text.startsWith("COMPOSER=") &&
                    !text.startsWith("WRITER=") && !text.startsWith("ENCODER=") &&
                    !text.startsWith("LENGTH="))
            }
            .sortedBy { it.startMs }
            .toList()

        val timed = normalized.mapIndexedNotNull { index, line ->
            val nextStart = normalized.getOrNull(index + 1)?.startMs
            if (line.text.isBlank()) {
                val end = maxOf(line.endMs, nextStart ?: line.endMs)
                if (end - line.startMs > WAITING_LINE_MIN_DURATION_MS) countdownLine(line.startMs, end) else null
            } else if (line.endMs <= line.startMs) {
                val estimatedEnd = nextStart ?: (line.startMs + estimateUntimedLineDuration(line.text))
                line.copy(endMs = estimatedEnd.coerceAtLeast(line.startMs))
            } else {
                // 增强型 LRC（非 ttmlEffects）末词如果没有尾标签，可能估算过头越过下一行起点；裁剪到下一行起点
                if (line.hasWordTiming && !line.ttmlEffects && nextStart != null &&
                    nextStart > line.startMs && line.endMs > nextStart && line.tokens.isNotEmpty()
                ) {
                    val last = line.tokens.last()
                    if (last.startMs < nextStart && last.endMs > nextStart) {
                        val clampedTokens = line.tokens.dropLast(1) + last.copy(endMs = nextStart)
                        line.copy(
                            endMs = clampedTokens.maxOf { it.endMs }.coerceAtLeast(line.startMs),
                            tokens = clampedTokens
                        )
                    } else line
                } else line
            }
        }

        val result = ArrayList<YosLyricLine>(timed.size * 2)
        timed.forEach { line ->
            val previousEnd = result.lastOrNull()?.let(::effectiveEndMs) ?: 0f
            if (!line.isCountdown && line.startMs - previousEnd > WAITING_LINE_MIN_DURATION_MS) {
                result += countdownLine(previousEnd, line.startMs)
            }
            result += line
        }
        return result
    }

    private fun effectiveEndMs(line: YosLyricLine): Float =
        maxOf(line.endMs, line.otherLrcEntries.maxOfOrNull { it.endMs } ?: line.endMs)

    private fun countdownLine(startMs: Float, endMs: Float): YosLyricLine =
        blankLine(startMs, endMs).copy(agent = YosLyricLine.COUNTDOWN_AGENT)

    // ── Time Parsing Utilities ──

    private fun parseFractionalMs(rawFraction: String): Long {
        if (rawFraction.isEmpty()) return 0L
        val normalized = when {
            rawFraction.length == 1 -> rawFraction.toLongOrNull()?.times(100L)
            rawFraction.length == 2 -> rawFraction.toLongOrNull()?.times(10L)
            rawFraction.length == 3 -> rawFraction.toLongOrNull()
            else -> {
                val scaled = ("0.$rawFraction").toDoubleOrNull()?.times(1000.0)
                scaled?.roundToInt()?.toLong()
            }
        }
        return normalized ?: 0L
    }

    private fun parseLrcTimeMs(raw: String): Float? {
        val trimmed = raw.trim()
        if (!timeTextRegex.matches(trimmed)) return null
        val normalized = trimmed.replace(',', '.')
        val parts = normalized.split(":")
        return when (parts.size) {
            2 -> {
                val minutes = parts[0].toLongOrNull() ?: return null
                val secPart = parts[1]
                val seconds = secPart.substringBefore('.').toLongOrNull() ?: return null
                val fracMs = parseFractionalMs(secPart.substringAfter('.', ""))
                (minutes * 60_000L + seconds * 1_000L + fracMs).toFloat()
            }
            3 -> {
                if (parts[2].contains('.')) {
                    // HH:MM:SS.fff
                    val hours = parts[0].toLongOrNull() ?: return null
                    val minutes = parts[1].toLongOrNull() ?: return null
                    val seconds = parts[2].substringBefore('.').toLongOrNull() ?: return null
                    val fracMs = parseFractionalMs(parts[2].substringAfter('.', ""))
                    (hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + fracMs).toFloat()
                } else {
                    // 传统 LRC 冒号百分秒：[mm:ss:xx]
                    val minutes = parts[0].toLongOrNull() ?: return null
                    val seconds = parts[1].toLongOrNull() ?: return null
                    val fracMs = parseFractionalMs(parts[2])
                    (minutes * 60_000L + seconds * 1_000L + fracMs).toFloat()
                }
            }
            else -> null
        }
    }

    private fun parseSubtitleTimeMs(raw: String): Float? {
        val normalized = raw.trim().replace(',', '.')
        val parts = normalized.split(":")
        return when (parts.size) {
            3 -> {
                val hours = parts[0].toLongOrNull() ?: return null
                val minutes = parts[1].toLongOrNull() ?: return null
                val seconds = parts[2].substringBefore('.').toLongOrNull() ?: return null
                val fracMs = parseFractionalMs(parts[2].substringAfter('.', ""))
                (hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + fracMs).toFloat()
            }
            2 -> {
                val minutes = parts[0].toLongOrNull() ?: return null
                val seconds = parts[1].substringBefore('.').toLongOrNull() ?: return null
                val fracMs = parseFractionalMs(parts[1].substringAfter('.', ""))
                (minutes * 60_000L + seconds * 1_000L + fracMs).toFloat()
            }
            else -> null
        }
    }

    private fun parseTtmlTimeMs(raw: String?, frameRate: Float = 30f, tickRate: Float = 1000f): Float? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = value.replace(',', '.')
        val parsed = when {
            normalized.endsWith("ms") -> normalized.removeSuffix("ms").toFloatOrNull()
            normalized.endsWith("s") -> normalized.removeSuffix("s").toFloatOrNull()?.times(1000f)
            normalized.endsWith("m") -> normalized.removeSuffix("m").toFloatOrNull()?.times(60_000f)
            normalized.endsWith("h") -> normalized.removeSuffix("h").toFloatOrNull()?.times(3_600_000f)
            normalized.endsWith("f") -> normalized.removeSuffix("f").toFloatOrNull()?.times(1000f / frameRate)
            normalized.endsWith("t") -> normalized.removeSuffix("t").toFloatOrNull()?.times(1000f / tickRate)
            normalized.matches(Regex("""\d+(?:\.\d+)?""")) -> normalized.toFloatOrNull()?.times(1000f)
            else -> {
                val parts = normalized.split(":")
                when (parts.size) {
                    4 -> {
                        // W3C SMPTE frames: HH:MM:SS:ff
                        val hours = parts[0].toFloatOrNull() ?: return null
                        val minutes = parts[1].toFloatOrNull() ?: return null
                        val seconds = parts[2].toFloatOrNull() ?: return null
                        val frames = parts[3].toFloatOrNull() ?: return null
                        ((hours * 3600f + minutes * 60f + seconds + frames / frameRate) * 1000f)
                    }
                    3 -> {
                        val hours = parts[0].toFloatOrNull() ?: return null
                        val minutes = parts[1].toFloatOrNull() ?: return null
                        val seconds = parts[2].toFloatOrNull() ?: return null
                        ((hours * 3600f + minutes * 60f + seconds) * 1000f)
                    }
                    2 -> parseSubtitleTimeMs(normalized)
                    else -> null
                }
            }
        }
        return parsed?.takeIf { it.isFinite() && it >= 0f }
    }

    private companion object {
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

    private fun estimateSegmentDuration(text: String): Float =
        (text.length.coerceAtLeast(1) * 220f).coerceIn(180f, 1600f)

    private fun estimateUntimedLineDuration(text: String): Float =
        (text.length.coerceAtLeast(1) * 90f).coerceIn(1_200f, 12_000f)

    private fun cleanLyricText(raw: String): String {
        val text = decodeXmlEntities(raw)
            .replace(Regex("(?!\\n)\\s+"), " ")
        // 社区约定用整行 // 标记注释行；正文中间出现的 // 必须原样保留。
        if (isLyricCommentLine(text)) return ""
        return if (formatText) text.trim() else text
    }

    /** DOM 解析已自动解码 XML 实体，禁止二次 decodeXmlEntities，仅规范化空白与整行注释。 */
    private fun cleanDomLyricText(raw: String): String {
        val text = normalizeWhitespaceOnly(raw)
        if (isLyricCommentLine(text)) return ""
        return if (formatText) text.trim() else text
    }

    private fun cleanDomTokenText(raw: String): String =
        normalizeWhitespaceOnly(raw)

    private fun normalizeWhitespaceOnly(raw: String): String =
        raw.replace('\u00A0', ' ')
            .replace(Regex("(?!\\n)\\s+"), " ")

    private fun cleanLyricTokenText(raw: String): String =
        decodeXmlEntities(raw)
            .replace(Regex("(?!\\n)\\s+"), " ")

    private fun isLyricCommentLine(text: String): Boolean = text.trimStart().startsWith("//")

    private fun isInlineTtmlText(raw: String): Boolean =
        raw.isNotEmpty() && !raw.contains('\n') && !raw.contains('\r')

    private fun parseXmlAttrs(raw: String): Map<String, String> =
        ttmlAttrRegex.findAll(raw).associate { match ->
            match.groupValues[1].substringAfter(":") to match.groupValues[2].ifEmpty { match.groupValues[3] }
        }

    /**
     * TTML 角色归一。Apple Music 与 AMLL TTML 规范用 x-roman 表示音译，
     * 部分制作工具写作 x-romaji；两者必须是同一角色，否则音译会落进正文。
     */
    private fun normalizeTtmlRole(raw: String?): String? =
        when (raw?.trim()?.lowercase()) {
            "x-translation" -> "x-translation"
            "x-roman", "x-romaji", "x-romanization", "x-romanisation" -> "x-roman"
            "x-bg", "x-background" -> "x-bg"
            else -> null
        }

    private fun stripXml(raw: String): String =
        raw.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")

    private fun decodeXmlEntities(raw: String): String {
        if (!raw.contains('&') && !raw.contains('\u00A0')) return raw
        val numericDecoded = numericEntityRegex.replace(raw) { match ->
            val codeStr = match.groupValues[1]
            val codePoint = if (codeStr.startsWith('x', ignoreCase = true)) {
                codeStr.substring(1).toIntOrNull(16)
            } else {
                codeStr.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
        // &amp; 必须最后解码，避免 &amp;lt; 被二次反转义为 <
        return numericDecoded
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace('\u00A0', ' ')
            .replace("&amp;", "&")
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
        val translationLines = mutableListOf<Pair<Float, String>>()

        for (rawLine in cleanedSource.lines()) {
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
                translationLines += adjustedTime to text
            }
        }

        return if (translationLines.isNotEmpty()) {
            // LRC 格式翻译：优先 50ms 精确匹配，未命中时允许 150ms 内且明确最接近本行的容差匹配
            lrcEntries.mapIndexed { index, line ->
                if (line.isCountdown) return@mapIndexed line
                val lineTime = line.startMs
                val exact = translationLines
                    .filter { abs(it.first - lineTime) < 50f }
                    .minByOrNull { abs(it.first - lineTime) }
                val matched = exact ?: translationLines
                    .filter { abs(it.first - lineTime) <= 150f }
                    .minByOrNull { abs(it.first - lineTime) }
                    ?.takeIf { candidate ->
                        val distSelf = abs(candidate.first - lineTime)
                        val prevDist = lrcEntries.getOrNull(index - 1)
                            ?.takeUnless { it.isCountdown }
                            ?.let { abs(candidate.first - it.startMs) } ?: Float.POSITIVE_INFINITY
                        val nextDist = lrcEntries.getOrNull(index + 1)
                            ?.takeUnless { it.isCountdown }
                            ?.let { abs(candidate.first - it.startMs) } ?: Float.POSITIVE_INFINITY
                        distSelf < prevDist && distSelf < nextDist
                    }
                if (matched != null) line.copy(translation = matched.second) else line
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
}
