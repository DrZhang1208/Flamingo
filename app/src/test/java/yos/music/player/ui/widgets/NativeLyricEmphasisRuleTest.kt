package yos.music.player.ui.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import yos.music.player.code.utils.lrc.YosLrcFactory

class NativeLyricEmphasisRuleTest {

    /** 每个音一个字形；syllables 非空时表示由多个音节拼成的拉丁词 */
    private fun note(start: Float, end: Float, x: Float, syllables: List<Pair<Float, Float>> = emptyList()): List<NativeLyricGlyph> {
        val word = NativeWordMotion(start, end, 0f)
        val parts = syllables.ifEmpty { listOf(start to end) }
        return parts.mapIndexed { i, (s, e) ->
            NativeLyricGlyph(x + i, x + i + 1, 0f, 1f, NativeWordMotion(s, e, 0f), false, emphasisMotion = word)
        }
    }

    private fun emphatic(vararg notes: List<NativeLyricGlyph>) = nativeEmphaticNotes(notes.flatMap { it })
        .map { it.endMs - it.startMs }.sorted()

    @Test
    fun shortLineUsesAbsoluteThresholdOnly() {
        // 少于 3 个音：不做相对比较，单字长音照常强调
        assertEquals(listOf(2000f), emphatic(note(0f, 300f, 0f), note(300f, 2300f, 1f)))
        assertEquals(emptyList<Float>(), emphatic(note(0f, 900f, 0f)))
    }

    @Test
    fun longNoteMustStandOutFromTheLine() {
        // 普通快歌：中位 300ms，1.2s 长音明显突出
        assertEquals(listOf(1200f), emphatic(note(0f, 300f, 0f), note(300f, 600f, 1f),
            note(600f, 900f, 2f), note(900f, 2100f, 3f)))
        // 慢歌：人人都超 1s，没有谁突出，全不强调
        assertEquals(emptyList<Float>(), emphatic(note(0f, 1100f, 0f), note(1100f, 2300f, 1f),
            note(2300f, 3500f, 2f), note(3500f, 4900f, 3f)))
        // 慢歌里真正拖长的那个音依然强调
        assertEquals(listOf(3000f), emphatic(note(0f, 1100f, 0f), note(1100f, 2200f, 1f),
            note(2200f, 3300f, 2f), note(3300f, 6300f, 3f)))
    }

    @Test
    fun stitchedWordNeedsOneLongSyllable() {
        // 三个短音节凑满 1.2s：不算长音
        val quick = note(0f, 1200f, 0f, listOf(0f to 400f, 400f to 800f, 800f to 1200f))
        assertTrue(emphatic(quick, note(1200f, 1400f, 5f)).isEmpty())
        // 尾音节拖长：算长音
        val held = note(0f, 1600f, 0f, listOf(0f to 300f, 300f to 1600f))
        assertEquals(listOf(1600f), emphatic(held, note(1600f, 1800f, 5f)))
    }

    @Test
    fun onlyExplicitDurationFormatsEnableEmphasis() {
        val factory = YosLrcFactory()
        // 增强型 LRC：字尾取下一个时间戳，停顿会被算进前一个字
        val enhanced = factory.formatLrcEntries("[00:01.000]<00:01.000>你<00:01.200>好<00:04.000>世<00:04.300>界<00:04.600>")
        assertTrue(enhanced.isNotEmpty())
        assertFalse(enhanced.any { it.ttmlEffects }); assertTrue(enhanced.any { it.hasWordTiming && !it.isCountdown })
        val yrc = factory.formatLrcEntries("[1000,3000](1000,200,0)你(1200,2000,0)好")
        assertTrue(yrc.filter { it.hasWordTiming && !it.isCountdown }.all { it.ttmlEffects })
        assertTrue(yrc.any { it.hasWordTiming })
        val krc = factory.formatLrcEntries("[1000,3000]<0,200,0>你<200,2000,0>好")
        assertTrue(krc.filter { it.hasWordTiming && !it.isCountdown }.all { it.ttmlEffects })
        assertTrue(krc.any { it.hasWordTiming })
    }
}
