package yos.music.player.code.utils.lrc

import yos.music.player.code.utils.lrc.YosLrcFactory.LyricSegment
import kotlin.math.abs

// ── SRT / WebVTT / ASS Parsers ──

internal fun YosLrcFactory.parseSrt(text: String): List<YosLyricLine> {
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

internal fun YosLrcFactory.parseWebVtt(text: String): List<YosLyricLine> {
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

internal fun YosLrcFactory.parseAss(text: String): List<YosLyricLine> {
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

private fun YosLrcFactory.parseAssDialogueText(startMs: Float, endMs: Float, rawText: String): YosLyricLine? {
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

private fun YosLrcFactory.parseAssTimeMs(raw: String): Float? {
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
