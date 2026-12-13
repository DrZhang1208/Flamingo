package yos.music.player.ui.widgets

import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.code.utils.lrc.YosLyricToken

internal data class NativeLyricDocumentRow(val line: YosLyricLine, val sourceIndex: Int, val staticText: Boolean)

/** Long introductions become bounded lazy rows; never shape a whole essay on the UI thread. */
internal fun nativeLyricDocument(entries: List<YosLyricLine>): List<NativeLyricDocumentRow> = buildList {
    entries.forEachIndexed { sourceIndex, line ->
        val static = shouldRenderStaticLyric(line, entries.size)
        if (!static || line.text.length <= 512) {
            add(NativeLyricDocumentRow(line, sourceIndex, static))
        } else {
            val text = line.text
            var start = 0
            while (start < text.length) {
                var end = minOf(start + 512, text.length)
                if (end < text.length) {
                    // Prefer paragraph/sentence boundaries, retaining all source characters.
                    val boundary = (end - 1 downTo start + 256).firstOrNull {
                        text[it] == '\n' || text[it] in "。！？.!?"
                    }
                    if (boundary != null) end = boundary + 1
                    if (text[end - 1].isHighSurrogate()) end--
                }
                val chunk = text.substring(start, end)
                add(NativeLyricDocumentRow(line.copy(
                    tokens = listOf(YosLyricToken(line.startMs, line.startMs, chunk)),
                    lyricsTextLine = chunk,
                    translation = if (end == text.length) line.translation else "",
                    romaji = if (end == text.length) line.romaji else "",
                    otherLrcEntries = if (end == text.length) line.otherLrcEntries else emptyList()
                ), sourceIndex, true))
                start = end
            }
        }
    }
}

/** 忽略整行最前面的空白，但保留行内中间的空格（例如英文单词间距）。 */
internal fun trimLeadingLyricSpaces(text: String): String =
    text.trimStart { it.isWhitespace() }

/** 静态多行文本逐行剥离行首空白，保留换行与行内空格。 */
internal fun trimLeadingLyricLines(text: String): String =
    text.split('\n').joinToString("\n") { it.trimStart { ch -> ch.isWhitespace() } }

/** 逐字 token 剥离整行最前面的纯空白 token 与首词前导空格，保留词间空格与时间戳。 */
internal fun trimLeadingLyricTokens(tokens: List<YosLyricToken>): List<YosLyricToken> {
    if (tokens.isEmpty()) return tokens
    var firstContent = 0
    while (firstContent < tokens.size && tokens[firstContent].text.all { it.isWhitespace() }) {
        firstContent++
    }
    if (firstContent >= tokens.size) return emptyList()
    val first = tokens[firstContent]
    val trimmedText = first.text.trimStart { it.isWhitespace() }
    if (firstContent == 0 && trimmedText.length == first.text.length) return tokens
    return buildList(tokens.size - firstContent) {
        add(first.copy(text = trimmedText, hasSpace = trimmedText.lastOrNull()?.isWhitespace() == true))
        for (i in (firstContent + 1) until tokens.size) add(tokens[i])
    }
}

internal fun nativeStaticDisplayTokens(line: YosLyricLine): List<YosLyricToken> =
    listOf(YosLyricToken(line.startMs, line.startMs, trimLeadingLyricLines(line.text)))

/** Never infer word timings from a line's length or duration. */
internal fun nativeDisplayTokens(line: yos.music.player.code.utils.lrc.YosLyricLine,
    wordByWord: Boolean): List<yos.music.player.code.utils.lrc.YosLyricToken> =
    if (wordByWord && line.hasWordTiming) trimLeadingLyricTokens(line.tokens)
    else listOf(yos.music.player.code.utils.lrc.YosLyricToken(line.startMs, line.startMs, trimLeadingLyricSpaces(line.text)))
