package yos.music.player.data.remote

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * PROPFIND multistatus 解析（纯 JVM，可单测）。
 *
 * 不同 WebDAV 实现的 XML 写法差异很大：
 * - `<D:collection/>`、`<d:collection />`（空格）、`<D:collection xmlns:D="DAV:"/>`
 *   （Go x/net/webdav：Alist/OpenList/rclone）、`<collection></collection>`（默认命名空间）
 * - `<D:response xmlns:...>` 带属性、`ns0:`/`lp1:` 等任意前缀
 * - href 含 `&amp;` 实体、绝对 URL、百分号编码或原始中文
 * 旧的正则实现只认无空格无属性的写法，目录会被当成 0 B 文件、无法进入。
 * 这里优先用命名空间感知的 DOM 按 localName 匹配，XML 不合法时降级正则。
 *
 * 路径语义与旧实现保持一致（parentPath + "/" + href 末段原样），
 * 以免已挂载文件夹的歌曲 URI 变化。
 */
internal object WebDavPropfindParser {

    private data class Entry(
        val href: String,
        val displayName: String?,
        val contentLength: String?,
        val lastModified: String?,
        val isCollection: Boolean
    )

    data class ParseResult(
        val files: List<RemoteFile>,
        val isValidMultistatus: Boolean
    )

    private data class ParsedEntries(
        val entries: List<Entry>,
        val isMultistatus: Boolean
    )

    fun parse(xml: String, parentPath: String, selfPath: String = ""): List<RemoteFile> =
        parseDetailed(xml, parentPath, selfPath).files

    fun parseDetailed(xml: String, parentPath: String, selfPath: String = ""): ParseResult {
        val parsed = runCatching { parseDom(xml) }.getOrNull() ?: parseRegex(xml)
        return ParseResult(
            files = toRemoteFiles(parsed.entries, parentPath, selfPath),
            isValidMultistatus = parsed.isMultistatus
        )
    }

    private fun toRemoteFiles(entries: List<Entry>, parentPath: String, selfPath: String): List<RemoteFile> {
        val parent = parentPath.trimEnd('/')
        val selfDecoded = percentDecode(selfPath.trimEnd('/'))
        val selfLast = selfDecoded.substringAfterLast('/')
        val results = mutableListOf<RemoteFile>()
        entries.forEachIndexed { index, e ->
            val href = e.href.trim()
            if (href.isEmpty()) return@forEachIndexed
            val hrefTrim = href.trimEnd('/')
            val hrefLast = hrefTrim.substringAfterLast('/')

            // 自身条目：完整路径相同；或首条（约定为自身）末段同名（兼容反代改写前缀）。
            // 不再按末段同名跳过任意条目——否则 /音乐/音乐 这种同名子目录会消失。
            val hrefPathDecoded = percentDecode(stripSchemeAndHost(hrefTrim))
            if (hrefPathDecoded == selfDecoded) return@forEachIndexed
            if (index == 0 && percentDecode(hrefLast) == selfLast) return@forEachIndexed

            val resolvedPath = if (parent.isEmpty()) hrefLast else "$parent/$hrefLast"
            if (resolvedPath == parent) return@forEachIndexed

            val name = e.displayName?.takeIf { it.isNotBlank() }?.let { dn ->
                if (PERCENT_ESCAPE.containsMatchIn(dn)) percentDecode(dn) else dn
            } ?: percentDecode(hrefLast)
            if (name.isBlank()) return@forEachIndexed

            // 目录判定：resourcetype 含 collection，或 iscollection=1（IIS），
            // 或 href 以 / 结尾（多数服务器对目录都这么返回）
            val isDir = e.isCollection || href.endsWith("/")
            val size = if (isDir) 0L else e.contentLength?.trim()?.toLongOrNull() ?: 0L
            val modMs = parseHttpDate(e.lastModified) ?: System.currentTimeMillis()
            results.add(RemoteFile(name, resolvedPath, isDir, size, modMs))
        }
        return results
    }

    // ---- DOM ----

    private fun parseDom(xml: String): ParsedEntries {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml.trim())))
        val out = mutableListOf<Entry>()
        val rootLocal = doc.documentElement?.let(::localName)
        var hasMultistatusTag = rootLocal == "multistatus"
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as? Element ?: continue
            val name = localName(el)
            if (name == "multistatus") hasMultistatusTag = true
            if (name != "response") continue
            val href = firstText(el, "href") ?: continue
            val resourceType = firstElement(el, "resourcetype")
            val isCollection = (resourceType != null && firstElement(resourceType, "collection") != null) ||
                firstText(el, "iscollection")?.trim()?.let { it == "1" || it.equals("true", true) } == true
            out.add(
                Entry(
                    href = href,
                    displayName = firstText(el, "displayname"),
                    contentLength = firstText(el, "getcontentlength"),
                    lastModified = firstText(el, "getlastmodified"),
                    isCollection = isCollection
                )
            )
        }
        return ParsedEntries(entries = out, isMultistatus = hasMultistatusTag || out.isNotEmpty())
    }

    private fun localName(node: Node): String =
        (node.localName ?: node.nodeName.substringAfter(':')).lowercase()

    private fun firstElement(root: Element, name: String): Element? {
        val all = root.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as? Element ?: continue
            if (localName(el) == name) return el
        }
        return null
    }

    private fun firstText(root: Element, name: String): String? =
        firstElement(root, name)?.textContent?.trim()

    // ---- 正则降级（XML 不合法时） ----

    private fun parseRegex(xml: String): ParsedEntries {
        val out = mutableListOf<Entry>()
        val multistatus = Regex("<(?:[\\w.-]+:)?multistatus(?:\\s[^>]*)?/?>", RegexOption.IGNORE_CASE)
        val open = Regex("<(?:[\\w.-]+:)?response(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
        val close = Regex("</(?:[\\w.-]+:)?response\\s*>", RegexOption.IGNORE_CASE)
        val collection = Regex("<(?:[\\w.-]+:)?collection(?:\\s[^>]*)?/?>", RegexOption.IGNORE_CASE)
        var from = 0
        while (true) {
            val start = open.find(xml, from)?.range?.last?.plus(1) ?: break
            val end = close.find(xml, start)?.range?.first ?: break
            val block = xml.substring(start, end)
            from = end + 1
            val href = regexTag(block, "href") ?: continue
            out.add(
                Entry(
                    href = unescapeXml(href),
                    displayName = regexTag(block, "displayname")?.let(::unescapeXml),
                    contentLength = regexTag(block, "getcontentlength"),
                    lastModified = regexTag(block, "getlastmodified"),
                    isCollection = collection.containsMatchIn(block) ||
                        regexTag(block, "iscollection")?.trim() == "1"
                )
            )
        }
        return ParsedEntries(entries = out, isMultistatus = out.isNotEmpty() || multistatus.containsMatchIn(xml))
    }

    private fun regexTag(xml: String, tag: String): String? {
        val open = Regex("<(?:[\\w.-]+:)?$tag(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
        val close = Regex("</(?:[\\w.-]+:)?$tag\\s*>", RegexOption.IGNORE_CASE)
        val m = open.find(xml) ?: return null
        if (m.value.endsWith("/>")) return ""
        val start = m.range.last + 1
        val end = close.find(xml, start)?.range?.first ?: return null
        return xml.substring(start, end).trim()
    }

    private fun unescapeXml(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.let { c -> String(Character.toChars(c)) } ?: it.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { it.groupValues[1].toIntOrNull(16)?.let { c -> String(Character.toChars(c)) } ?: it.value }
        .replace("&amp;", "&")

    // ---- helpers ----

    private val PERCENT_ESCAPE = Regex("%[0-9A-Fa-f]{2}")
    private val SCHEME_HOST = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]*")

    private fun stripSchemeAndHost(href: String): String = href.replaceFirst(SCHEME_HOST, "")

    /** 路径百分号解码：不把 '+' 当空格（URLDecoder 是表单语义） */
    internal fun percentDecode(s: String): String =
        runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun parseHttpDate(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        val patterns = listOf("EEE, dd MMM yyyy HH:mm:ss zzz", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ssXXX")
        for (p in patterns) {
            val t = runCatching {
                java.text.SimpleDateFormat(p, java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.parse(s.trim())?.time
            }.getOrNull()
            if (t != null) return t
        }
        return null
    }
}
