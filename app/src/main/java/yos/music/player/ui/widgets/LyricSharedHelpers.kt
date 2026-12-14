package yos.music.player.ui.widgets

import android.graphics.Typeface
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.code.utils.lrc.YosLyricToken
import yos.music.player.data.libraries.SettingsLibrary
import java.io.File
import java.text.BreakIterator
import kotlin.math.pow
import kotlin.math.sqrt

// 行首光晕预热：第一字开始前 240ms 让 maskEdge 从 lineLeft - glow 渐进推到 lineLeft，
// 视觉上光晕从行外滑入贴近第一字左缘，避免"光晕在第一字突然出现"。
internal const val LYRIC_LINE_PREROLL_MS = 240f
private const val LYRIC_MAX_BOUNDARY_EXTRA_MS = 500f

/** Physical parameters used by WavyLazyColumn (mass, damping, stiffness). */
internal data class WavySpringParams(
    val mass: Float,
    val damping: Float,
    val stiffness: Float
) {
    fun asComposeSpec(): SpringSpec<Float> {
        val physicalRatio = damping / (2f * sqrt(stiffness * mass))
        // Clamp every ratio >= 1 to critical damping so rows never crawl in an over-damped tail.
        return spring(
            stiffness = stiffness / mass,
            dampingRatio = if (physicalRatio >= 1f) 1f else physicalRatio,
            visibilityThreshold = 0.01f
        )
    }
}

internal fun wavySpringParams(lines: List<YosLyricLine>, index: Int): WavySpringParams {
    val line = lines.getOrNull(index)
    if (index <= 0 || line == null || line.text.isBlank()) {
        return WavySpringParams(mass = 0.9f, damping = 15f, stiffness = 90f)
    }

    val gapMs = (line.startMs - lines[index - 1].startMs).coerceIn(100f, 800f)
    val proximity = (1f - (gapMs - 100f) / 700f).coerceIn(0f, 1f)
    val stiffness = 170f + 50f * proximity.pow(0.2f)
    return WavySpringParams(
        mass = 0.9f,
        damping = sqrt(stiffness) * 2.2f,
        stiffness = stiffness
    )
}

internal fun wavyRowDelayMs(index: Int, anchorIndex: Int): Long {
    var stepMs = 24f
    var delayMs = 0f
    repeat((index - anchorIndex).coerceIn(0, 8)) {
        delayMs += stepMs
        stepMs /= 1.08f
    }
    return delayMs.toLong()
}

private data class CachedLyricFont(val path: String, val modified: Long, val length: Long, val family: FontFamily?)
private var cachedLyricFont: CachedLyricFont? = null

@Composable
internal fun rememberLyricFontFamily(): FontFamily? {
    val path = SettingsLibrary.LyricCustomFontPath
    val enabled = SettingsLibrary.LyricCustomFontEnabled
    return remember(path, enabled) {
        if (!enabled || path.isBlank()) null
        else {
            val file = File(path)
            val modified = file.lastModified()
            val length = file.length()
            val cached = cachedLyricFont
            if (cached != null && cached.path == path && cached.modified == modified && cached.length == length) cached.family
            else runCatching { FontFamily(Typeface.createFromFile(file)) }.getOrNull().also {
                // Keep only one custom face across player composition disposal;
                // replacing the file at the same path still invalidates it.
                cachedLyricFont = CachedLyricFont(path, modified, length, it)
            }
        }
    }
}

// ── Mutual-exclusive line state machine ──
// Modeled after AMLL's timeline.ts: at any instant a lyric line is exactly one of
// Past / Active / Future, decided purely by the (already unique) currentIndex.
enum class LineState { Past, Active, Future }

fun computeLineState(index: Int, currentIndex: Int): LineState = when {
    index < currentIndex -> LineState.Past
    index == currentIndex -> LineState.Active
    else -> LineState.Future
}

@Composable
fun mainTextStyle(
    fontFamily: FontFamily? = rememberLyricFontFamily(),
    fontSize: Float = SettingsLibrary.LyricFontSize * SettingsLibrary.LyricFontScale.coerceIn(0.8f, 1.2f)
): TextStyle = TextStyle(
    fontSize = fontSize.sp,
    lineHeight = (fontSize + 8.5f).sp,
    fontWeight =
    when (SettingsLibrary.LyricFontWeight) {
        "Thin" -> FontWeight.Thin
        "ExtraLight" -> FontWeight.ExtraLight
        "Light" -> FontWeight.Light
        "Regular" -> FontWeight.Normal
        "Medium" -> FontWeight.Medium
        "SemiBold" -> FontWeight.SemiBold
        "Bold" -> FontWeight.Bold
        "ExtraBold" -> FontWeight.ExtraBold
        "Black" -> FontWeight.Black
        else -> FontWeight.ExtraBold
    },
    fontFamily = fontFamily,
    letterSpacing = 0.05.sp,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    ),
    lineBreak = LineBreak(
        strategy = if (SettingsLibrary.LyricLineBalance) LineBreak.Strategy.Balanced else LineBreak.Strategy.Simple,
        LineBreak.Strictness.Default,
        LineBreak.WordBreak.Default
    )
)

internal fun lyricBoundaryExtraMs(tokens: List<YosLyricToken>): Float {
    val longestCharDuration = tokens.maxOfOrNull { token ->
        val length = token.text.length.coerceAtLeast(1)
        ((token.endMs - token.startMs).coerceAtLeast(0f) / length)
    } ?: 0f
    return (longestCharDuration * 0.5f).coerceIn(0f, LYRIC_MAX_BOUNDARY_EXTRA_MS)
}

/** UTF-16 offsets are layout indices, never independently timed halves of a glyph. */
internal fun lyricGraphemeRanges(text: String): List<IntRange> {
    val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
    return buildList {
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            add(start until end)
            start = end
            end = iterator.next()
        }
    }
}

internal fun Modifier.lyricCountdownLayout(
    positionMs: () -> Float, startMs: Float, endMs: Float, centerContent: Boolean = false
): Modifier =
    clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints.copy(minHeight = 0))
        val fraction = countdownLayoutFraction(positionMs(), startMs, endMs)
        val height = (child.height * fraction).toInt()
        layout(child.width, height) {
            child.placeRelative(0, if (centerContent) (height - child.height) / 2 else 0)
        }
    }
