package yos.music.player.code.utils.lrc

import com.google.gson.JsonParser
import yos.music.player.code.utils.lrc.YosLrcFactory.LyricSegment

private val repeatedOpenBracket = Regex("""\[{2,}""")

private val repeatedCloseBracket = Regex("""\]{2,}""")

// ── LRC / Enhanced LRC / SPL / KRC / YRC / QRC / Lyricify Parsers ──

internal fun YosLrcFactory.parseLrcLike(text: String): List<YosLyricLine> {
    val rawLines = text.lineSequence().filter { raw ->
        val line = raw.trim()
        line.isNotEmpty() && !metadataRegex.matches(line) &&
            !(line.startsWith("{") && line.endsWith("}")) &&
            !(lrcTimeTagRegex.find(line) == null && keyValueRegex.matches(line))
    }
    val parsed = mutableListOf<YosLyricLine>()
    // LRC times are integral milliseconds until applyOffset runs. One lookup
    // handles both interleaved and whole-file translation blocks in source order.
    val indexes = HashMap<Float, Int>()
    rawLines.forEach { rawLine ->
        // Collapse malformed repeated opening/closing brackets independently without
        // breaking the valid `][` boundary between adjacent timestamps.
        val trimmed = rawLine.trim()
        val line = if ("[[" in trimmed || "]]" in trimmed) {
            trimmed.replace(repeatedOpenBracket, "[").replace(repeatedCloseBracket, "]")
        } else trimmed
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
            val target = indexes.getOrPut(entry.startMs) { parsed.size }
            if (target == parsed.size) parsed += entry
            else parsed[target] = mergeLyricLine(parsed[target], entry)
        }
    }
    return parsed
}

private fun dedupeTimestamps(times: List<Float>): List<Float> {
    if (times.size <= 1) return times
    return times.distinct()
}

private fun YosLrcFactory.parseInlineTimedLine(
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

internal fun YosLrcFactory.parseKrc(text: String): List<YosLyricLine> {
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

private fun YosLrcFactory.parseKrcLanguageHeader(text: String): Pair<List<String>, List<String>> {
    val match = krcLanguageRegex.find(text) ?: return emptyList<String>() to emptyList()
    return runCatching {
        val encoded = match.groupValues[1]
        val decoded = String(YosLrcFactory.decodeBase64Bytes(encoded), Charsets.UTF_8)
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

internal fun YosLrcFactory.parseLyricifyLines(text: String): List<YosLyricLine> =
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
internal fun YosLrcFactory.parseLyricifySyllable(text: String): List<YosLyricLine> {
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

internal fun YosLrcFactory.parseYrc(text: String): List<YosLyricLine> =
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

internal fun YosLrcFactory.parseQrc(text: String): List<YosLyricLine> =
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

private fun YosLrcFactory.parseQrcStyleSegments(body: String): List<LyricSegment> =
    qrcWordRegex.findAll(body).mapNotNull { word ->
        val lyric = cleanLyricTokenText(word.groupValues[1])
        val start = word.groupValues[2].toFloatOrNull() ?: return@mapNotNull null
        val duration = word.groupValues[3].toFloatOrNull() ?: 0f
        if (lyric.isEmpty()) null else LyricSegment(start, start + duration, lyric)
    }.toList()
