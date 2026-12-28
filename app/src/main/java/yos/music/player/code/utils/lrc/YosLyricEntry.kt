package yos.music.player.code.utils.lrc

import androidx.compose.runtime.Immutable

@Immutable
data class YosLyricToken(
    val startMs: Float,
    val endMs: Float,
    val text: String,
    val hasSpace: Boolean = text.lastOrNull()?.isWhitespace() == true
)

@Immutable
data class YosLyricLine(
    val startMs: Float,
    val endMs: Float,
    val tokens: List<YosLyricToken>,
    val translation: String = "",
    val romaji: String = "",
    val otherSide: Boolean = false,
    val agent: String = DEFAULT_AGENT,
    val lyricsTextLine: String? = null,
    val otherLrcEntries: List<YosLyricLine> = emptyList(),
    /** 逐字时长由源格式显式给出（TTML Word/KRC/YRC/QRC/LYS/ASS 卡拉OK），允许长音强调；增强型 LRC 为 false */
    val ttmlEffects: Boolean = false,
    /** 是否真正具备逐字/逐词时序；为 null 时兼容历史构造按 tokens 自动推断 */
    val explicitWordTiming: Boolean? = null
) {
    val text: String
        get() = lyricsTextLine ?: tokens.singleOrNull()?.text ?: tokens.joinToString(separator = "") { it.text }

    val isCountdown: Boolean
        get() = agent == COUNTDOWN_AGENT

    val isBackground: Boolean
        get() = agent == BACKGROUND_AGENT

    val hasWordTiming: Boolean
        get() = (explicitWordTiming ?: true) && tokens.isNotEmpty() && tokens.any { it.endMs > it.startMs }

    companion object {
        const val DEFAULT_AGENT = "v1"
        const val COUNTDOWN_AGENT = "countdown"
        const val BACKGROUND_AGENT = "bg"
    }
}
