package yos.music.player.code.utils.lrc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TTML 角色归一与注释行处理。
 *
 * 说明：`XmlPullParserFactory` 在 JVM 单测中是 not-mocked 桩，`parseTtmlXml` 会抛异常并落到
 * 正则兜底路径，所以这里的断言覆盖的是兜底路径的行为；XML 主路径由
 * `app/src/androidTest/.../TtmlXmlRoleInstrumentedTest.kt` 在设备上验证。
 */
class TtmlRoleAndCommentTest {

    private val parser = YosLrcFactory()

    private fun ttml(body: String) = """
        <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
        <body><div>
        $body
        </div></body></tt>
    """.trimIndent()

    @Test
    fun xRomanRoleIsTreatedAsRomaji() {
        // Apple Music / AMLL 规范的音译角色是 x-roman，历史实现只认 x-romaji。
        val line = parser.formatLrcEntries(ttml("""
            <p begin="00:00:01.000" end="00:00:04.000"><span ttm:role="x-roman">sakura</span><span begin="00:00:01.000" end="00:00:02.500">桜</span></p>
        """)).single()

        assertEquals("桜", line.text)
        assertEquals("sakura", line.romaji)
        assertTrue(line.tokens.none { it.text.contains("sakura") })
    }

    @Test
    fun romajiVariantStillWorks() {
        val line = parser.formatLrcEntries(ttml("""
            <p begin="00:00:01.000" end="00:00:04.000"><span ttm:role="x-romaji">kaze</span><span begin="00:00:01.000" end="00:00:02.500">風</span></p>
        """)).single()

        assertEquals("風", line.text)
        assertEquals("kaze", line.romaji)
    }

    @Test
    fun bilingualTranslationKeepsFirstAndNeverConcatenates() {
        // 同一 <p> 同时带 en-US 与 ja-JP 翻译时，不能把两种语言拼成一句。
        val line = parser.formatLrcEntries(ttml("""
            <p begin="00:00:01.000" end="00:00:04.000"><span begin="00:00:01.000" end="00:00:02.500">低等動物</span><span ttm:role="x-translation" xml:lang="en-US">Lower beings</span><span ttm:role="x-translation" xml:lang="ja-JP">劣等な生物たちよ</span></p>
        """)).single()

        assertEquals("低等動物", line.text)
        assertEquals("Lower beings", line.translation)
    }

    @Test
    fun slashSlashInsideLyricTextIsPreserved() {
        // 正文中间的 // 是歌词内容（网址、颜文字），不能被当成注释清掉。
        val line = parser.formatLrcEntries("[00:01.00]rock // roll").single()
        assertEquals("rock // roll", line.text)
    }

    @Test
    fun wholeLineCommentIsDropped() {
        val doc = parser.formatLrcEntries("[00:01.00]// 这一行只是注释")
        assertTrue(doc.isEmpty())
    }

    @Test
    fun commentMarkerInsideTranslationIsPreserved() {
        val line = parser.formatLrcEntries("[00:01.00]a // b").single()
        assertTrue(line.text.contains("//"))
    }
}
