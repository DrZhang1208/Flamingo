package yos.music.player.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavPropfindParserTest {

    private fun wrap(vararg responses: String, root: String = "<D:multistatus xmlns:D=\"DAV:\">") =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>$root${responses.joinToString("")}</D:multistatus>"

    @Test
    fun goWebdavCollectionWithXmlnsIsDirectory() {
        // Alist / OpenList / rclone (golang.org/x/net/webdav) 写法
        val xml = wrap(
            """<D:response><D:href>/dav/</D:href><D:propstat><D:prop><D:displayname>dav</D:displayname><D:resourcetype><D:collection xmlns:D="DAV:"/></D:resourcetype></D:prop></D:propstat></D:response>""",
            """<D:response><D:href>/dav/%E9%9F%B3%E4%B9%90/</D:href><D:propstat><D:prop><D:displayname>音乐</D:displayname><D:resourcetype><D:collection xmlns:D="DAV:"/></D:resourcetype></D:prop></D:propstat></D:response>""",
            """<D:response><D:href>/dav/a.flac</D:href><D:propstat><D:prop><D:displayname>a.flac</D:displayname><D:getcontentlength>1234</D:getcontentlength><D:resourcetype></D:resourcetype></D:prop></D:propstat></D:response>"""
        )
        val r = WebDavPropfindParser.parse(xml, "", "/dav")
        assertEquals(2, r.size)
        val dir = r.first { it.name == "音乐" }
        assertTrue(dir.isDirectory)
        assertEquals("%E9%9F%B3%E4%B9%90", dir.path)
        val file = r.first { it.name == "a.flac" }
        assertFalse(file.isDirectory)
        assertEquals(1234L, file.size)
    }

    @Test
    fun collectionWithSpaceAndResponseAttributes() {
        val xml = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response xmlns:x="urn:x"><d:href>/music/</d:href><d:propstat><d:prop><d:resourcetype><d:collection /></d:resourcetype></d:prop></d:propstat></d:response><d:response xmlns:x="urn:x"><d:href>/music/Sub</d:href><d:propstat><d:prop><d:resourcetype><d:collection /></d:resourcetype></d:prop></d:propstat></d:response></d:multistatus>"""
        val r = WebDavPropfindParser.parse(xml, "", "/music")
        assertEquals(1, r.size)
        assertTrue(r[0].isDirectory)
        assertEquals("Sub", r[0].name)
    }

    @Test
    fun defaultNamespaceAndAbsoluteHref() {
        val xml = """<?xml version="1.0"?><multistatus xmlns="DAV:"><response><href>http://nas:8080/share/</href><propstat><prop><resourcetype><collection></collection></resourcetype></prop></propstat></response><response><href>http://nas:8080/share/Tom%20%26%20Jerry/</href><propstat><prop><resourcetype/></prop></propstat></response></multistatus>"""
        val r = WebDavPropfindParser.parse(xml, "", "/share")
        assertEquals(1, r.size)
        assertEquals("Tom & Jerry", r[0].name)
        assertTrue(r[0].isDirectory) // 末尾 / 兜底
    }

    @Test
    fun xmlEntityInHrefAndSameNameChildKept() {
        val xml = wrap(
            """<D:response><D:href>/音乐/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>""",
            """<D:response><D:href>/音乐/音乐/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>""",
            """<D:response><D:href>/音乐/A&amp;B+C.mp3</D:href><D:propstat><D:prop><D:getcontentlength>9</D:getcontentlength><D:resourcetype/></D:prop></D:propstat></D:response>"""
        )
        val r = WebDavPropfindParser.parse(xml, "音乐", "/音乐")
        assertEquals(2, r.size)
        assertTrue(r.first { it.name == "音乐" }.isDirectory)
        assertEquals("音乐/音乐", r.first { it.name == "音乐" }.path)
        val f = r.first { !it.isDirectory }
        assertEquals("A&B+C.mp3", f.name)
        assertEquals("音乐/A&B+C.mp3", f.path)
    }

    @Test
    fun malformedXmlFallsBackToRegex() {
        val xml = """<D:multistatus xmlns:D="DAV:"><D:response xmlns:lp1="DAV:"><D:href>/d/x/</D:href><D:propstat><D:prop><lp1:resourcetype><D:collection /></lp1:resourcetype></D:prop></D:propstat></D:response><D:response><D:href>/d/x/s &amp; t/</D:href><D:propstat><D:prop><lp1:resourcetype><D:collection xmlns:D="DAV:"/></lp1:resourcetype></D:prop></D:propstat></D:response>""" // 缺闭合标签
        val r = WebDavPropfindParser.parse(xml, "x", "/d/x")
        assertEquals(1, r.size)
        assertTrue(r[0].isDirectory)
        assertEquals("s & t", r[0].name)
    }

    @Test
    fun emptyFolderWithSelfOnlyResponseIsValidMultistatus() {
        val xml = wrap(
            """<D:response><D:href>/dav/%E5%89%A7%E9%9B%86/</D:href><D:propstat><D:prop><D:displayname>剧集</D:displayname><D:resourcetype><D:collection xmlns:D="DAV:"/></D:resourcetype></D:prop></D:propstat></D:response>"""
        )
        val parsed = WebDavPropfindParser.parseDetailed(xml, "阿里云盘/东/影视/剧集", "/dav/%E5%89%A7%E9%9B%86")
        assertTrue(parsed.isValidMultistatus)
        assertTrue(parsed.files.isEmpty())
    }

    @Test
    fun emptySelfClosingMultistatusIsValidMultistatus() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><D:multistatus xmlns:D="DAV:"/>"""
        val parsed = WebDavPropfindParser.parseDetailed(xml, "empty", "/dav/empty")
        assertTrue(parsed.isValidMultistatus)
        assertTrue(parsed.files.isEmpty())
    }

    @Test
    fun htmlListingIsNotValidMultistatus() {
        val html = """<html><body><a href="song.flac">song.flac</a></body></html>"""
        val parsed = WebDavPropfindParser.parseDetailed(html, "", "/")
        assertFalse(parsed.isValidMultistatus)
        assertTrue(parsed.files.isEmpty())
    }
}
