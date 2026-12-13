package yos.music.player.code.utils.lrc

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TTML XML 主路径的角色语义回归。
 *
 * 这些断言必须在设备（或模拟器）上执行：`XmlPullParserFactory` 在 JVM 单测里是 not-mocked
 * 桩，解析会抛异常并静默落到正则兜底路径，兜底路径无法表达嵌套 span。
 */
@RunWith(AndroidJUnit4::class)
class TtmlXmlRoleInstrumentedTest {

    private val parser = YosLrcFactory()

    private fun ttml(body: String) = """
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
        <body><div>
        $body
        </div></body></tt>
    """.trimIndent()

    @Test
    fun xRomanNeverLeaksIntoMainText() {
        val line = parser.formatLrcEntries(ttml("""
            <p begin="00:00:01.000" end="00:00:04.000" ttm:agent="v1" itunes:key="L1"><span begin="00:00:01.000" end="00:00:02.500">桜</span><span ttm:role="x-roman">sakura</span></p>
        """)).single()

        assertEquals("桜", line.text)
        assertEquals("sakura", line.romaji)
    }

    @Test
    fun bilingualTranslationOnXmlPathKeepsFirst() {
        val line = parser.formatLrcEntries(ttml("""
            <p begin="00:00:01.000" end="00:00:04.000"><span begin="00:00:01.000" end="00:00:02.500">低等動物</span><span ttm:role="x-translation" xml:lang="en-US">Lower beings</span><span ttm:role="x-translation" xml:lang="ja-JP">劣等な生物たちよ</span></p>
        """)).single()

        assertEquals("低等動物", line.text)
        assertEquals("Lower beings", line.translation)
    }

    @Test
    fun nestedBackgroundVocalsKeepWordTiming() {
        // AMLL 规范的背景人声是 <span role="x-bg"><span begin end>…</span></span>。
        val line = parser.formatLrcEntries(ttml("""
            <p begin="00:10.000" end="00:14.000"><span begin="00:10.000" end="00:10.500">Hello </span><span begin="00:10.500" end="00:11.000">world</span><span ttm:role="x-bg"><span begin="00:12.000" end="00:12.300">(oh </span><span begin="00:12.300" end="00:13.000">yeah)</span></span></p>
        """)).single()

        assertEquals("Hello world", line.text)
        val background = line.otherLrcEntries.single()
        assertEquals("bg", background.agent)
        assertEquals(2, background.tokens.size)
        assertEquals(12_000f, background.tokens[0].startMs, 0.5f)
        assertEquals(12_300f, background.tokens[0].endMs, 0.5f)
        assertEquals(12_300f, background.tokens[1].startMs, 0.5f)
        assertEquals(13_000f, background.tokens[1].endMs, 0.5f)
        assertTrue(background.tokens[1].text.startsWith("yeah"))
    }
}
