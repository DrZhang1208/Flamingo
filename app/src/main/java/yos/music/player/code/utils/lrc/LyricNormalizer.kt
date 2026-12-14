package yos.music.player.code.utils.lrc

import yos.music.player.code.utils.lrc.YosLrcFactory.LyricSegment
import kotlin.math.abs
import kotlin.math.roundToInt

// ── Line Construction, Normalization, Time Parsing & Text Cleanup ──

/** 逐字时长由源格式显式给出（TTML Word/KRC/YRC/QRC/Lyricify 逐字），长音强调才可信 */
internal fun withEmphasis(lines: List<YosLyricLine>): List<YosLyricLine> = lines.map { line ->
    val enable = line.hasWordTiming
    line.copy(
        ttmlEffects = enable,
        otherLrcEntries = line.otherLrcEntries.map { child ->
            child.copy(ttmlEffects = child.hasWordTiming)
        }
    )
}

internal fun isSecondaryAgent(agent: String, agentSides: Map<String, Boolean>): Boolean {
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
internal fun lineOf(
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

internal fun blankLine(startMs: Float, endMs: Float = startMs): YosLyricLine =
    YosLyricLine(
        startMs = startMs,
        endMs = endMs.coerceAtLeast(startMs),
        tokens = emptyList(),
        explicitWordTiming = false
    )

internal fun YosLrcFactory.extractOffsetMs(text: String): Float =
    offsetRegex.find(text)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f

internal fun applyOffset(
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

internal fun addOrMergeLine(lines: MutableList<YosLyricLine>, line: YosLyricLine) {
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

internal fun YosLrcFactory.normalizeParsedLines(lines: List<YosLyricLine>): List<YosLyricLine> {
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
            if (end - line.startMs > YosLrcFactory.WAITING_LINE_MIN_DURATION_MS) countdownLine(line.startMs, end) else null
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
        if (!line.isCountdown && line.startMs - previousEnd > YosLrcFactory.WAITING_LINE_MIN_DURATION_MS) {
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

internal fun parseFractionalMs(rawFraction: String): Long {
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

internal fun YosLrcFactory.parseLrcTimeMs(raw: String): Float? {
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

internal fun parseSubtitleTimeMs(raw: String): Float? {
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

internal fun parseTtmlTimeMs(raw: String?, frameRate: Float = 30f, tickRate: Float = 1000f): Float? {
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

internal fun estimateSegmentDuration(text: String): Float =
    (text.length.coerceAtLeast(1) * 220f).coerceIn(180f, 1600f)

private fun estimateUntimedLineDuration(text: String): Float =
    (text.length.coerceAtLeast(1) * 90f).coerceIn(1_200f, 12_000f)

internal fun YosLrcFactory.cleanLyricText(raw: String): String {
    val text = decodeXmlEntities(raw)
        .replace(Regex("(?!\\n)\\s+"), " ")
    // 社区约定用整行 // 标记注释行；正文中间出现的 // 必须原样保留。
    if (isLyricCommentLine(text)) return ""
    return if (formatText) text.trim() else text
}

/** DOM 解析已自动解码 XML 实体，禁止二次 decodeXmlEntities，仅规范化空白与整行注释。 */
internal fun YosLrcFactory.cleanDomLyricText(raw: String): String {
    val text = normalizeWhitespaceOnly(raw)
    if (isLyricCommentLine(text)) return ""
    return if (formatText) text.trim() else text
}

internal fun cleanDomTokenText(raw: String): String =
    normalizeWhitespaceOnly(raw)

private fun normalizeWhitespaceOnly(raw: String): String =
    raw.replace('\u00A0', ' ')
        .replace(Regex("(?!\\n)\\s+"), " ")

internal fun cleanLyricTokenText(raw: String): String =
    decodeXmlEntities(raw)
        .replace(Regex("(?!\\n)\\s+"), " ")

internal fun isLyricCommentLine(text: String): Boolean = text.trimStart().startsWith("//")

internal fun isInlineTtmlText(raw: String): Boolean =
    raw.isNotEmpty() && !raw.contains('\n') && !raw.contains('\r')

internal fun YosLrcFactory.parseXmlAttrs(raw: String): Map<String, String> =
    ttmlAttrRegex.findAll(raw).associate { match ->
        match.groupValues[1].substringAfter(":") to match.groupValues[2].ifEmpty { match.groupValues[3] }
    }

/**
 * TTML 角色归一。Apple Music 与 AMLL TTML 规范用 x-roman 表示音译，
 * 部分制作工具写作 x-romaji；两者必须是同一角色，否则音译会落进正文。
 */
internal fun normalizeTtmlRole(raw: String?): String? =
    when (raw?.trim()?.lowercase()) {
        "x-translation" -> "x-translation"
        "x-roman", "x-romaji", "x-romanization", "x-romanisation" -> "x-roman"
        "x-bg", "x-background" -> "x-bg"
        else -> null
    }

internal fun stripXml(raw: String): String =
    raw.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "")

internal fun decodeXmlEntities(raw: String): String {
    if (!raw.contains('&') && !raw.contains('\u00A0')) return raw
    val numericDecoded = YosLrcFactory.numericEntityRegex.replace(raw) { match ->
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
