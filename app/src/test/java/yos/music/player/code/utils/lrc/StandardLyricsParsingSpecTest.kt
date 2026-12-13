package yos.music.player.code.utils.lrc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import yos.music.player.code.AudioMetadataUtils
import java.util.Base64

class StandardLyricsParsingSpecTest {

    private val parser = YosLrcFactory()

    // ── TTML / Apple Music / AMLL ──

    @Test
    fun `ttml parses iTunesMetadata translations and transliterations including x-bg`() {
        val ttml = """
            <?xml version="1.0" encoding="utf-8"?>
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal"
                itunes:timing="Word">
              <head>
                <metadata>
                  <ttm:agent type="person" xml:id="v1"/>
                  <ttm:agent type="person" xml:id="v2"/>
                  <ttm:agent type="group" xml:id="v1000"/>
                  <iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal">
                    <translations>
                      <translation xml:lang="zh-Hans" type="subtitle">
                        <text for="L1">樱花飘落<span ttm:role="x-bg">（回声）</span></text>
                        <text for="L2">一起歌唱</text>
                      </translation>
                    </translations>
                    <transliterations>
                      <transliteration xml:lang="ja-Latn">
                        <text for="L1"><span begin="1s" end="2s">sakura </span><span begin="2s" end="3s">chiru</span><span ttm:role="x-bg">(eko)</span></text>
                      </transliteration>
                    </transliterations>
                  </iTunesMetadata>
                </metadata>
              </head>
              <body>
                <div>
                  <p begin="1.000s" end="4.000s" ttm:agent="v1" itunes:key="L1">
                    <span begin="1.000s" end="2.000s">桜</span>
                    <span begin="2.000s" end="3.000s">散る</span>
                    <span ttm:role="x-bg"><span begin="2.500s" end="3.500s">(echo)</span></span>
                  </p>
                  <p begin="5.000s" end="8.000s" ttm:agent="v1000" itunes:key="L2">
                    <span begin="5.000s" end="6.000s">Sing</span> <span begin="6.000s" end="8.000s">together</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val lines = parser.formatLrcEntries(ttml)
        assertEquals(2, lines.size)

        val l1 = lines[0]
        assertEquals("桜散る", l1.text)
        assertEquals("樱花飘落", l1.translation)
        assertEquals("sakura chiru", l1.romaji)
        assertFalse(l1.otherSide)
        assertTrue(l1.hasWordTiming)
        assertTrue(l1.ttmlEffects)

        val bg = l1.otherLrcEntries.single()
        assertTrue(bg.isBackground)
        assertEquals("(echo)", bg.text)
        assertEquals("（回声）", bg.translation)
        assertEquals("(eko)", bg.romaji)
        assertFalse("v1 background inherits v1 left alignment", bg.otherSide)

        val l2 = lines[1]
        assertEquals("Sing together", l2.text)
        assertEquals("一起歌唱", l2.translation)
        assertFalse("group agent v1000 should not be forced right-aligned", l2.otherSide)
    }

    @Test
    fun `ttml line timing mode disables word timing and emphasis`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:itunes="http://music.apple.com/lyric-ttml-internal"
                itunes:timing="Line">
              <body><div>
                <p begin="00:01.000" end="00:05.000">Just a plain line</p>
              </div></body>
            </tt>
        """.trimIndent()

        val line = parser.formatLrcEntries(ttml).single()
        assertEquals("Just a plain line", line.text)
        assertFalse(line.hasWordTiming)
        assertFalse(line.ttmlEffects)
    }

    @Test
    fun `ttml nested translation inside x-bg attaches to background without leaking`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="00:10.000" end="00:14.000">
                  <span begin="00:10.000" end="00:11.000">Hello</span>
                  <span ttm:role="x-bg">
                    <span begin="00:11.500" end="00:12.500">(oh yeah)</span>
                    <span ttm:role="x-translation">（哦耶）</span>
                    <span ttm:role="x-roman">(o ye)</span>
                  </span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()

        val line = parser.formatLrcEntries(ttml).single()
        assertEquals("Hello", line.text)
        val bg = line.otherLrcEntries.single()
        assertEquals("(oh yeah)", bg.text)
        assertEquals("（哦耶）", bg.translation)
        assertEquals("(o ye)", bg.romaji)
    }

    @Test
    fun `ttml span slightly before paragraph begin is not treated as relative offset`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="00:30.000" end="00:34.000">
                  <span begin="00:29.900" end="00:31.000">Early </span>
                  <span begin="00:31.000" end="00:34.000">start</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()

        val line = parser.formatLrcEntries(ttml).single { !it.isCountdown }
        assertEquals(29_900f, line.tokens[0].startMs, 0.5f)
        assertEquals(31_000f, line.tokens[0].endMs, 0.5f)
        assertEquals(31_000f, line.tokens[1].startMs, 0.5f)
    }

    @Test
    fun `ttml preserves entities inside translation without truncating or double decoding`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="1s" end="4s">
                  <span begin="1s" end="4s">Rock &amp;amp; Roll &#39;n&#x27; Soul</span>
                  <span ttm:role="x-translation">Don&apos;t stop &amp; keep going</span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()

        val line = parser.formatLrcEntries(ttml).single()
        assertEquals("Rock &amp; Roll 'n' Soul", line.text)
        assertEquals("Don't stop & keep going", line.translation)
    }

    @Test
    fun `ttml supports w3c time expressions including frames ticks minutes hours`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttp="http://www.w3.org/ns/ttml#parameter"
                ttp:frameRate="25" ttp:tickRate="1000">
              <body><div>
                <p begin="500t" end="00:00:02:10">
                  <span begin="500t" end="25f">One </span>
                  <span begin="25f" end="00:00:02:10">two</span>
                </p>
                <p begin="1m" end="62s">Three</p>
              </div></body>
            </tt>
        """.trimIndent()

        val lines = parser.formatLrcEntries(ttml).filterNot { it.isCountdown }
        assertEquals(2, lines.size)
        assertEquals(500f, lines[0].startMs, 0.5f)
        assertEquals(1000f, lines[0].tokens[0].endMs, 0.5f)
        assertEquals(2400f, lines[0].endMs, 0.5f)
        assertEquals(60_000f, lines[1].startMs, 0.5f)
        assertEquals(62_000f, lines[1].endMs, 0.5f)
    }

    // ── LRC / Enhanced LRC / SPL ──

    @Test
    fun `lrc supports colon centiseconds comma decimals hours and microsecond fractions`() {
        val lrc = """
            [00:01:25]Colon centis
            [00:02,500]Comma millis
            [00:03.123456]Micros
            [01:02:03.45]One hour
        """.trimIndent()

        val lines = parser.formatLrcEntries(lrc).filterNot { it.isCountdown }
        assertEquals(4, lines.size)
        assertEquals(1_250f, lines[0].startMs, 0.5f)
        assertEquals(2_500f, lines[1].startMs, 0.5f)
        assertEquals(3_123f, lines[2].startMs, 1f)
        assertEquals(3_723_450f, lines[3].startMs, 1f)
        assertTrue(lines.none { it.hasWordTiming })
    }

    @Test
    fun `lrc deduplicates repeated leading timestamps so bracket elrc never becomes its own translation`() {
        val lrc = "[00:01.00][00:01.00]Hello [00:01.50]world[00:02.00]"
        val line = parser.formatLrcEntries(lrc).single()

        assertEquals("Hello world", line.text)
        assertEquals("", line.translation)
        assertTrue(line.hasWordTiming)
        assertFalse(line.ttmlEffects)
    }

    @Test
    fun `enhanced lrc clamps open ended final word to next line start`() {
        val lrc = """
            [00:01.00]<00:01.00>Hello <00:01.20>world
            [00:01.60]<00:01.60>Next<00:02.00>
        """.trimIndent()

        val lines = parser.formatLrcEntries(lrc)
        assertEquals(2, lines.size)
        assertEquals(1_600f, lines[0].endMs, 0.5f)
        assertEquals(1_600f, lines[0].tokens.last().endMs, 0.5f)
    }

    @Test
    fun `lrc three lines at same timestamp separate original romaji and translation`() {
        val lrc = """
            [00:01.00]こんにちは
            [00:01.00]Konnichiwa
            [00:01.00]你好
        """.trimIndent()

        val line = parser.formatLrcEntries(lrc).single()
        assertEquals("こんにちは", line.text)
        assertEquals("Konnichiwa", line.romaji)
        assertEquals("你好", line.translation)
    }

    @Test
    fun `mergeTranslation supports offset multi timestamps and centisecond tolerance`() {
        val source = parser.formatLrcEntries("[00:01.045]First\n[00:05.000]Chorus\n[00:08.000]Chorus")
        val translation = """
            [ti:Ignored Header]
            [offset:+100]
            [00:01.10]第一句
            [00:05.10][00:08.10]副歌
        """.trimIndent()

        val merged = parser.mergeTranslation(source, translation)
        assertEquals("第一句", merged[0].translation)
        assertEquals("副歌", merged[1].translation)
        assertEquals("副歌", merged[2].translation)
    }

    // ── KRC ──

    @Test
    fun `krc always adds relative word offsets even early in song and decodes language header`() {
        val langJson = """{"content":[{"type":1,"lyricContent":[["你好世界"]]},{"type":0,"lyricContent":[["ni","hao"]]}]}"""
        val b64 = Base64.getEncoder().encodeToString(langJson.toByteArray(Charsets.UTF_8))
        val krc = """
            [language:$b64]
            [500,2000]<0,400,0>Hello<400,50,0> <800,600,0>world
        """.trimIndent()

        val line = parser.formatLrcEntries(krc).single()
        assertEquals("Hello world", line.text)
        assertEquals(500f, line.tokens[0].startMs, 0.5f)
        assertEquals(900f, line.tokens[0].endMs, 0.5f)
        assertEquals(" ", line.tokens[1].text)
        assertEquals(1300f, line.tokens[2].startMs, 0.5f)
        assertEquals(1900f, line.tokens[2].endMs, 0.5f)
        assertEquals("你好世界", line.translation)
        assertEquals("ni hao", line.romaji)
        assertTrue(line.ttmlEffects)
    }

    // ── YRC & QRC ──

    @Test
    fun `yrc skips json credits and preserves whitespace and literal parentheses`() {
        val yrc = """
            {"t":0,"c":[{"tx":"作词: "},{"tx":"测试"}]}
            [1000,1500](1000,400,0)Hello(1400,50,0) (1450,500,0)(yeah)
        """.trimIndent()

        val line = parser.formatLrcEntries(yrc).single()
        assertEquals("Hello (yeah)", line.text)
        assertEquals(3, line.tokens.size)
        assertEquals(" ", line.tokens[1].text)
        assertEquals("(yeah)", line.tokens[2].text)
    }

    @Test
    fun `qrc unwraps xml envelope and preserves spaces and literal parentheses`() {
        val qrcXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <QrcInfos>
              <LyricInfo LyricCount="1">
                <Lyric_1 LyricType="1" LyricContent="[1000,1500]Hello(1000,400) (1400,50)(yo)(1450,500)"/>
              </LyricInfo>
            </QrcInfos>
        """.trimIndent()

        val line = parser.formatLrcEntries(qrcXml).single()
        assertEquals("Hello (yo)", line.text)
        assertEquals(3, line.tokens.size)
        assertEquals("(yo)", line.tokens[2].text)
        assertTrue(line.ttmlEffects)
    }

    // ── Lyricify Syllable & Lines ──

    @Test
    fun `lyricify syllable parses duet and background properties`() {
        val lys = """
            [4]Lead (1000,500)line(1500,500)
            [6](echo)(1800,600)
            [5]Duet (3000,500)reply(3500,500)
        """.trimIndent()

        val lines = parser.formatLrcEntries(lys)
        assertEquals(2, lines.size)
        assertFalse(lines[0].otherSide)
        assertEquals("Lead line", lines[0].text)
        val bg = lines[0].otherLrcEntries.single()
        assertTrue(bg.isBackground)
        assertEquals("(echo)", bg.text)
        assertFalse(bg.otherSide)

        assertTrue(lines[1].otherSide)
        assertEquals("v2", lines[1].agent)
        assertEquals("Duet reply", lines[1].text)
    }

    @Test
    fun `lyricify lines are marked line-only without word timing`() {
        val lines = parser.formatLrcEntries("[1000,4000]Line only text")
        val line = lines.single()
        assertEquals("Line only text", line.text)
        assertFalse(line.hasWordTiming)
        assertFalse(line.ttmlEffects)
    }

    // ── SRT / WebVTT / ASS ──

    @Test
    fun `srt strips markup and disables word timing`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,250
            <i>Hello</i> <b>world</b>
            Second line
        """.trimIndent()

        val line = parser.formatLrcEntries(srt).single()
        assertEquals(1_000f, line.startMs, 0.5f)
        assertEquals(4_250f, line.endMs, 0.5f)
        assertEquals("Hello world\nSecond line", line.text)
        assertFalse(line.hasWordTiming)
        assertFalse(line.ttmlEffects)
    }

    @Test
    fun `webvtt parses voice speakers and inline karaoke timestamps`() {
        val vtt = """
            WEBVTT

            NOTE ignore this comment

            00:01.000 --> 00:03.000 align:center
            <v Alice>Hello <00:01.800>world

            00:04.000 --> 00:06.000
            <v Bob>Reply line
        """.trimIndent()

        val lines = parser.formatLrcEntries(vtt)
        assertEquals(2, lines.size)
        assertEquals("Hello world", lines[0].text)
        assertTrue(lines[0].hasWordTiming)
        assertFalse(lines[0].otherSide)
        assertEquals(1_000f, lines[0].tokens[0].startMs, 0.5f)
        assertEquals(1_800f, lines[0].tokens[1].startMs, 0.5f)

        assertEquals("Reply line", lines[1].text)
        assertFalse(lines[1].hasWordTiming)
        assertTrue(lines[1].otherSide)
    }

    @Test
    fun `ass parses karaoke tags and merges bilingual dialogues`() {
        val ass = """
            [Script Info]
            Title: Demo

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.50,JP,,0,0,0,,{\k40}Hel{\kf60}lo {\K50}world
            Dialogue: 0,0:00:01.00,0:00:03.50,CN,,0,0,0,,{\an8}你好\N世界
        """.trimIndent()

        val line = parser.formatLrcEntries(ass).single()
        assertEquals("Hello world", line.text)
        assertEquals("你好\n世界", line.translation)
        assertTrue(line.hasWordTiming)
        assertTrue(line.ttmlEffects)
        assertEquals(3, line.tokens.size)
        assertEquals(1_000f, line.tokens[0].startMs, 0.5f)
        assertEquals(1_400f, line.tokens[0].endMs, 0.5f)
        assertEquals(1_400f, line.tokens[1].startMs, 0.5f)
        assertEquals(2_000f, line.tokens[1].endMs, 0.5f)
        assertEquals(2_000f, line.tokens[2].startMs, 0.5f)
        assertEquals(2_500f, line.tokens[2].endMs, 0.5f)
    }

    // ── Edge Cases: Non-monotonic tokens, Decoder & Richness Selection ──

    @Test
    fun `out of order word timestamps preserve reading order instead of scrambling text`() {
        val yrc = "[1000,1200](1050,400,0)First (1020,400,0)Second"
        val line = parser.formatLrcEntries(yrc).single()

        assertEquals("First Second", line.text)
        assertEquals(listOf("First ", "Second"), line.tokens.map { it.text })
        assertTrue(line.tokens[1].startMs >= line.tokens[0].startMs)
    }

    @Test
    fun `strict utf8 decoder preserves valid utf8 containing replacement character`() {
        val text = "[00:01.00]Valid \uFFFD text"
        val decoded = LyricsTextDecoder.decode(text.toByteArray(Charsets.UTF_8))
        assertEquals(text, decoded)
    }

    @Test
    fun `embedded lyric selector prefers timed lyrics over longer plain text`() {
        val plain = "This is a very long unsynced plain lyric paragraph that happens to have many more characters than the synced version."
        val synced = "[00:01.00]Short synced"
        val selected = AudioMetadataUtils.selectRichestLyricCandidate(listOf(plain, synced))
        assertEquals(synced, selected)
    }

    @Test
    fun `all YosLrcFactory regexes are compatible with Android ICU4C regex rules`() {
        // Android ART compiles regexes with ICU4C (PatternNative), which rejects unescaped
        // '{' or '}' outside character classes and valid quantifiers ({n}, {n,}, {n,m}),
        // whereas desktop HotSpot JVM silently accepts lone '}'.
        val factory = YosLrcFactory()
        val regexFields = YosLrcFactory::class.java.declaredFields
            .filter { it.type == Regex::class.java }
            .onEach { it.isAccessible = true }

        assertTrue("Expected compiled Regex fields on YosLrcFactory", regexFields.isNotEmpty())
        for (field in regexFields) {
            val regex = field.get(factory) as Regex
            assertAndroidIcuBraceSafety(field.name, regex.pattern)
        }
        // Also exercise inline ASS/SRT tag-stripping paths.
        val srtWithAssTag = "1\n00:00:01,000 --> 00:00:02,000\n{\\an8}<i>Clean line</i>"
        assertEquals("Clean line", factory.formatLrcEntries(srtWithAssTag).single().text)
    }

    private fun assertAndroidIcuBraceSafety(name: String, pattern: String) {
        var i = 0
        var inCharClass = false
        while (i < pattern.length) {
            val c = pattern[i]
            if (c == '\\') {
                // Skip escaped character; also skip \p{...} / \P{...} / \x{...} / \u{...}
                if (i + 2 < pattern.length && (pattern[i + 1] == 'p' || pattern[i + 1] == 'P') && pattern[i + 2] == '{') {
                    val close = pattern.indexOf('}', i + 3)
                    assertTrue("Unclosed \\p{...} in $name: $pattern", close > i + 2)
                    i = close + 1
                    continue
                }
                i += 2
                continue
            }
            if (inCharClass) {
                if (c == ']') inCharClass = false
                i++
                continue
            }
            when (c) {
                '[' -> {
                    inCharClass = true
                    // Handle leading ']' inside [...] or [^...]
                    if (i + 1 < pattern.length && pattern[i + 1] == '^') i++
                    if (i + 1 < pattern.length && pattern[i + 1] == ']') i++
                }
                '{' -> {
                    val close = pattern.indexOf('}', i + 1)
                    val body = if (close > i) pattern.substring(i + 1, close) else ""
                    val validQuantifier = close > i && Regex("""\d+(?:,\d*)?""").matches(body)
                    assertTrue(
                        "Unescaped '{' outside quantifier in $name at index $i: $pattern",
                        validQuantifier
                    )
                    i = close + 1
                    continue
                }
                '}' -> {
                    assertTrue(
                        "Unescaped '}' in $name at index $i (rejected by Android ICU PatternNative): $pattern",
                        false
                    )
                }
            }
            i++
        }
    }
}
