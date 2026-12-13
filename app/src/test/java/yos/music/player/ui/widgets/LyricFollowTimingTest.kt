package yos.music.player.ui.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.code.utils.lrc.YosLyricToken

class LyricFollowTimingTest {
    @Test fun movementStartsWithHighlightPrerollAndSeekingResolvesBothDirections() {
        val lines = listOf(
            YosLyricLine(1000f, 2000f, emptyList()),
            YosLyricLine(2000f, 6000f, emptyList(), agent = "countdown"),
            YosLyricLine(6000f, 8000f, emptyList())
        )
        assertEquals(-1, lyricVisualFollowIndex(lines, 759f))
        assertEquals(0, lyricVisualFollowIndex(lines, 760f))
        assertEquals(0, lyricVisualFollowIndex(lines, 1999f))
        assertEquals(1, lyricVisualFollowIndex(lines, 2000f))
        assertEquals(1, lyricVisualFollowIndex(lines, 5759f))
        assertEquals(2, lyricVisualFollowIndex(lines, 5760f))
        assertEquals(0, lyricVisualFollowIndex(lines, 1200f))
    }

    @Test fun interleavedLineHoldsUntilPreviousEndsThenAdvancesSmoothly() {
        val lines = listOf(
            YosLyricLine(1000f, 3000f, emptyList()),
            YosLyricLine(2800f, 5000f, emptyList())
        )
        assertEquals(0, lyricVisualFollowIndex(lines, 2799f))
        assertEquals("An interleaved line must not scroll the sung line away mid-note",
            0, lyricVisualFollowIndex(lines, 2999f))
        assertEquals("Once the held line ends, advance immediately to the next line",
            1, lyricVisualFollowIndex(lines, 3000f))
        assertEquals(1, lyricVisualFollowIndex(lines, 4000f))
    }

    @Test fun slightlyOverlappingChainIsStrictlyMonotonicAndNeverBouncesBack() {
        val lines = listOf(
            YosLyricLine(1000f, 4200f, listOf(YosLyricToken(1000f, 4200f, "Line 0"))),
            YosLyricLine(4000f, 7200f, listOf(YosLyricToken(4000f, 7200f, "Line 1"))),
            YosLyricLine(7000f, 10200f, listOf(YosLyricToken(7000f, 10200f, "Line 2"))),
            YosLyricLine(10000f, 13200f, listOf(YosLyricToken(10000f, 13200f, "Line 3")))
        )
        var prev = -1
        for (t in 0..14000 step 20) {
            val current = lyricVisualFollowIndex(lines, t.toFloat())
            assertTrue("Follow index bounced backward from $prev to $current at t=$t", current >= prev)
            prev = current
        }
        assertEquals(0, lyricVisualFollowIndex(lines, 4199f))
        assertEquals(1, lyricVisualFollowIndex(lines, 4200f))
        assertEquals(1, lyricVisualFollowIndex(lines, 7199f))
        assertEquals(2, lyricVisualFollowIndex(lines, 7200f))
        assertEquals(2, lyricVisualFollowIndex(lines, 10199f))
        assertEquals(3, lyricVisualFollowIndex(lines, 10200f))
    }

    @Test fun cascadingOverlapWithNonOverlappingThirdLineNeverBouncesBack() {
        val lines = listOf(
            YosLyricLine(1000f, 3000f, emptyList()),
            YosLyricLine(2900f, 4000f, emptyList()),
            YosLyricLine(3100f, 5000f, emptyList())
        )
        var prev = -1
        for (t in 0..5500 step 10) {
            val current = lyricVisualFollowIndex(lines, t.toFloat())
            assertTrue("Follow index bounced backward from $prev to $current at t=$t", current >= prev)
            prev = current
        }
        assertEquals(0, lyricVisualFollowIndex(lines, 2950f))
        assertEquals(1, lyricVisualFollowIndex(lines, 3000f))
        assertEquals(2, lyricVisualFollowIndex(lines, 4000f))
    }

    @Test fun adjacentLinesKeepThePrerollScroll() {
        val lines = listOf(
            YosLyricLine(1000f, 3000f, emptyList()),
            YosLyricLine(3000f, 5000f, emptyList())
        )
        assertEquals(0, lyricVisualFollowIndex(lines, 2759f))
        assertEquals("Line-by-line lyrics must keep their preroll scroll",
            1, lyricVisualFollowIndex(lines, 2760f))
    }

    @Test fun linesAfterARealGapKeepTheirPreroll() {
        val lines = listOf(
            YosLyricLine(1000f, 3000f, emptyList()),
            YosLyricLine(3400f, 5000f, emptyList())
        )
        assertEquals(0, lyricVisualFollowIndex(lines, 3159f))
        assertEquals(1, lyricVisualFollowIndex(lines, 3160f))
    }

    @Test fun otherSideVocalsNeverHoldTheViewport() {
        val lines = listOf(
            YosLyricLine(1000f, 3000f, emptyList()),
            YosLyricLine(1500f, 5000f, emptyList(), agent = "bg", otherSide = true),
            YosLyricLine(2000f, 4000f, emptyList())
        )
        assertEquals("A main vocal line keeps the viewport while it is sung",
            0, lyricVisualFollowIndex(lines, 2000f))
        assertEquals("Background vocals hand over to the active main line once line 0 ends",
            2, lyricVisualFollowIndex(lines, 3000f))
        assertEquals(2, lyricVisualFollowIndex(lines, 4500f))
    }

    @Test fun countdownTickersHandOverAtTheNextPreroll() {
        val lines = listOf(
            YosLyricLine(1000f, 2000f, emptyList(), agent = "countdown"),
            YosLyricLine(1500f, 4000f, emptyList())
        )
        assertEquals(0, lyricVisualFollowIndex(lines, 1259f))
        assertEquals(1, lyricVisualFollowIndex(lines, 1260f))
    }

    @Test fun leadingSpacesAreStrippedWhileMiddleSpacesArePreserved() {
        assertEquals("Hello world", trimLeadingLyricSpaces("   Hello world"))
        assertEquals("你好 世界", trimLeadingLyricSpaces("\u3000\t 你好 世界"))
        assertEquals("Line one\nLine two", trimLeadingLyricLines("  Line one\n   Line two"))

        val tokens = listOf(
            YosLyricToken(0f, 100f, "   "),
            YosLyricToken(100f, 500f, "  Hello "),
            YosLyricToken(500f, 900f, "world")
        )
        val trimmed = trimLeadingLyricTokens(tokens)
        assertEquals(2, trimmed.size)
        assertEquals("Hello ", trimmed[0].text)
        assertEquals(100f, trimmed[0].startMs)
        assertEquals("world", trimmed[1].text)
        assertEquals("Hello world", trimmed.joinToString("") { it.text })

        val line = YosLyricLine(0f, 900f, tokens)
        assertEquals("Hello world", nativeDisplayTokens(line, wordByWord = true).joinToString("") { it.text })
        assertEquals("Hello world", nativeDisplayTokens(line, wordByWord = false).joinToString("") { it.text })
    }
}
