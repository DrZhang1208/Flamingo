package yos.music.player.code.utils.lrc

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import yos.music.player.code.utils.lrc.YosLrcFactory.LyricSegment
import yos.music.player.code.utils.lrc.YosLrcFactory.MetadataLineText
import yos.music.player.code.utils.lrc.YosLrcFactory.ParsedBackground
import yos.music.player.code.utils.lrc.YosLrcFactory.TtmlHeadMetadata
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

// ── TTML (W3C / Apple Music / AMLL) ──

internal fun YosLrcFactory.parseTtml(text: String): List<YosLyricLine> =
    parseTtmlDom(text).ifEmpty { parseTtmlRegex(text) }

private fun YosLrcFactory.parseTtmlDom(text: String): List<YosLyricLine> = runCatching {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { isXIncludeAware = false }
        runCatching { isExpandEntityReferences = false }
    }
    val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
    val root = doc.documentElement ?: return@runCatching emptyList()

    val timingMode = root.attrLocal("timing")?.trim()?.lowercase()
    val lineOnlyTiming = timingMode == "line"
    val frameRate = root.attrLocal("frameRate")?.toFloatOrNull()?.takeIf { it > 0f } ?: 30f
    val tickRate = root.attrLocal("tickRate")?.toFloatOrNull()?.takeIf { it > 0f } ?: 1000f

    val headMeta = parseTtmlHead(root)
    val lines = mutableListOf<YosLyricLine>()

    fun walkContainer(element: Element, inheritedDivStart: Float, inheritedAgent: String, isSeq: Boolean) {
        var seqCursor = inheritedDivStart
        val children = element.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            when (node.localNameLower()) {
                "body", "div" -> {
                    val containerIsSeq = node.attrLocal("timeContainer")?.equals("seq", ignoreCase = true) == true
                    val rawBegin = parseTtmlTimeMs(node.attrLocal("begin"), frameRate, tickRate)
                    val divStart = when {
                        rawBegin != null -> resolveTtmlTimestamp(rawBegin, inheritedDivStart, isSeq)
                        isSeq -> seqCursor
                        else -> inheritedDivStart
                    }
                    val divAgent = node.attrLocal("agent") ?: inheritedAgent
                    walkContainer(node, divStart, divAgent, containerIsSeq)
                    if (isSeq) {
                        val rawEnd = parseTtmlTimeMs(node.attrLocal("end"), frameRate, tickRate)
                        val rawDur = parseTtmlTimeMs(node.attrLocal("dur"), frameRate, tickRate)
                        seqCursor = rawEnd ?: (divStart + (rawDur ?: 0f))
                    }
                }
                "p" -> {
                    val parsedLine = parseTtmlParagraph(
                        p = node,
                        divStart = inheritedDivStart,
                        divAgent = inheritedAgent,
                        inSeqContainer = isSeq,
                        seqCursor = seqCursor,
                        lineOnlyTiming = lineOnlyTiming,
                        frameRate = frameRate,
                        tickRate = tickRate,
                        headMeta = headMeta
                    )
                    if (parsedLine != null) {
                        lines += parsedLine
                        if (isSeq) seqCursor = parsedLine.endMs
                    }
                }
            }
        }
    }

    walkContainer(root, inheritedDivStart = 0f, inheritedAgent = YosLyricLine.DEFAULT_AGENT, isSeq = false)
    lines
}.getOrElse { emptyList() }

private fun YosLrcFactory.parseTtmlHead(root: Element): TtmlHeadMetadata {
    val agents = mutableListOf<Pair<String, String>>() // id -> type
    val translationsByLang = LinkedHashMap<String, MutableMap<String, MetadataLineText>>()
    val romajiByLang = LinkedHashMap<String, MutableMap<String, MetadataLineText>>()

    fun walkHead(el: Element) {
        val children = el.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            when (child.localNameLower()) {
                "agent" -> {
                    val id = child.attrLocal("id")?.trim().orEmpty()
                    val type = child.attrLocal("type")?.trim()?.lowercase().orEmpty()
                    if (id.isNotEmpty()) agents += id to type
                }
                "translation" -> {
                    val lang = child.attrLocal("lang")?.trim().orEmpty()
                    val map = translationsByLang.getOrPut(lang) { LinkedHashMap() }
                    collectMetadataTexts(child, map)
                }
                "transliteration" -> {
                    val lang = child.attrLocal("lang")?.trim().orEmpty()
                    val map = romajiByLang.getOrPut(lang) { LinkedHashMap() }
                    collectMetadataTexts(child, map)
                }
                else -> walkHead(child)
            }
        }
    }

    val children = root.childNodes
    for (i in 0 until children.length) {
        val child = children.item(i) as? Element ?: continue
        if (child.localNameLower() == "head") walkHead(child)
    }

    val agentSides = LinkedHashMap<String, Boolean>()
    val primaryPersonId: String? = agents.firstOrNull { it.first.equals("v1", ignoreCase = true) }?.first
        ?: agents.firstOrNull { it.second.isEmpty() || it.second == "person" }?.first
    for ((id, type) in agents) {
        val side = when {
            type == "group" || type == "other" -> false
            id == primaryPersonId -> false
            else -> true
        }
        agentSides[id.lowercase()] = side
    }

    val preferredTranslations = selectPreferredMetadataTrack(translationsByLang)
    val preferredRomaji = selectPreferredMetadataTrack(romajiByLang)
    return TtmlHeadMetadata(agentSides, preferredTranslations, preferredRomaji)
}

private fun YosLrcFactory.collectMetadataTexts(container: Element, target: MutableMap<String, MetadataLineText>) {
    val children = container.childNodes
    for (i in 0 until children.length) {
        val node = children.item(i) as? Element ?: continue
        if (node.localNameLower() != "text") continue
        val key = node.attrLocal("for")?.trim().orEmpty()
        if (key.isEmpty()) continue
        val mainBuf = StringBuilder()
        val bgBuf = StringBuilder()
        extractMetadataNodeText(node, inBg = false, mainBuf = mainBuf, bgBuf = bgBuf)
        val main = cleanDomLyricText(mainBuf.toString())
        val bg = cleanDomLyricText(bgBuf.toString())
        if (main.isNotBlank() || bg.isNotBlank()) {
            target[key] = MetadataLineText(main = main, background = bg)
        }
    }
}

private fun extractMetadataNodeText(node: Node, inBg: Boolean, mainBuf: StringBuilder, bgBuf: StringBuilder) {
    val children = node.childNodes
    for (i in 0 until children.length) {
        val child = children.item(i)
        when (child.nodeType) {
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                val value = child.nodeValue.orEmpty()
                if (inBg) bgBuf.append(value) else mainBuf.append(value)
            }
            Node.ELEMENT_NODE -> {
                val el = child as Element
                when (el.localNameLower()) {
                    "br" -> if (inBg) bgBuf.append('\n') else mainBuf.append('\n')
                    else -> {
                        val role = normalizeTtmlRole(el.attrLocal("role"))
                        extractMetadataNodeText(el, inBg || role == "x-bg", mainBuf, bgBuf)
                    }
                }
            }
        }
    }
}

private fun selectPreferredMetadataTrack(
    tracks: Map<String, Map<String, MetadataLineText>>
): Map<String, MetadataLineText> {
    if (tracks.isEmpty()) return emptyMap()
    if (tracks.size == 1) return tracks.values.first()
    val deviceLang = Locale.getDefault().language.lowercase()
    val matched = tracks.entries.firstOrNull { (lang, _) ->
        lang.isNotEmpty() && lang.lowercase().substringBefore('-').substringBefore('_') == deviceLang
    }
    return matched?.value ?: tracks.values.first()
}

private fun YosLrcFactory.parseTtmlParagraph(
    p: Element,
    divStart: Float,
    divAgent: String,
    inSeqContainer: Boolean,
    seqCursor: Float,
    lineOnlyTiming: Boolean,
    frameRate: Float,
    tickRate: Float,
    headMeta: TtmlHeadMetadata
): YosLyricLine? {
    val rawBegin = parseTtmlTimeMs(p.attrLocal("begin"), frameRate, tickRate)
    val lineStart = when {
        rawBegin != null -> resolveTtmlTimestamp(rawBegin, divStart, inSeqContainer)
        inSeqContainer -> seqCursor
        else -> divStart
    }
    val rawEnd = parseTtmlTimeMs(p.attrLocal("end"), frameRate, tickRate)
    val rawDur = parseTtmlTimeMs(p.attrLocal("dur"), frameRate, tickRate)
    val lineEnd = when {
        rawEnd != null -> resolveTtmlTimestamp(rawEnd, divStart, inSeqContainer).coerceAtLeast(lineStart)
        rawDur != null -> (lineStart + rawDur).coerceAtLeast(lineStart)
        else -> lineStart
    }
    val agent = p.attrLocal("agent")?.trim()?.ifEmpty { null } ?: divAgent
    val otherSide = isSecondaryAgent(agent, headMeta.agentSides)
    val lineKey = p.attrLocal("key")?.trim().orEmpty()

    val plainBuf = StringBuilder()
    var translation = ""
    var romaji = ""
    val mainSegments = mutableListOf<LyricSegment>()
    val backgrounds = mutableListOf<ParsedBackground>()
    val pendingPrefix = StringBuilder()

    fun resolveSpanTime(raw: String?, baseStart: Float, parentHasExplicitTime: Boolean): Float? {
        val parsed = parseTtmlTimeMs(raw, frameRate, tickRate) ?: return null
        // Apple Music / AMLL <span> 时间戳均为绝对媒体时间；
        // 只有当父节点明确远大于子节点且子节点接近 0（相对偏移）时才加 baseStart，
        // 绝不把早于 <p begin> 几十~几百毫秒的绝对时间错判为相对偏移！
        return if (parentHasExplicitTime && baseStart >= 10_000f && parsed < 5_000f && baseStart - parsed > 5_000f) {
            baseStart + parsed
        } else {
            parsed
        }
    }

    fun appendToSegments(target: MutableList<LyricSegment>, prefixBuf: StringBuilder, rawText: String) {
        if (!isInlineTtmlText(rawText)) return
        val cleaned = cleanDomTokenText(rawText)
        if (cleaned.isEmpty()) return
        if (target.isNotEmpty()) {
            val last = target.lastIndex
            target[last] = target[last].copy(text = target[last].text + cleaned)
        } else if (cleaned.isNotBlank()) {
            prefixBuf.append(cleaned)
        }
    }

    fun parseBackgroundSpan(bgEl: Element): ParsedBackground? {
        val bgBegin = resolveSpanTime(bgEl.attrLocal("begin"), lineStart, rawBegin != null)
        val bgEnd = resolveSpanTime(bgEl.attrLocal("end"), lineStart, rawBegin != null)
            ?: bgBegin?.let { start -> parseTtmlTimeMs(bgEl.attrLocal("dur"), frameRate, tickRate)?.let { start + it } }
        val bgSegments = mutableListOf<LyricSegment>()
        val bgPlain = StringBuilder()
        val bgPrefix = StringBuilder()
        var bgTrans = ""
        var bgRomaji = ""

        fun walkBg(node: Node) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                        val value = child.nodeValue.orEmpty()
                        bgPlain.append(value)
                        appendToSegments(bgSegments, bgPrefix, value)
                    }
                    Node.ELEMENT_NODE -> {
                        val el = child as Element
                        when (el.localNameLower()) {
                            "br" -> bgPlain.append('\n')
                            "span" -> {
                                when (normalizeTtmlRole(el.attrLocal("role"))) {
                                    "x-translation" -> if (bgTrans.isBlank()) {
                                        bgTrans = cleanDomLyricText(collectPlainText(el))
                                    }
                                    "x-roman" -> if (bgRomaji.isBlank()) {
                                        bgRomaji = cleanDomLyricText(collectPlainText(el))
                                    }
                                    else -> {
                                        val sStart = resolveSpanTime(el.attrLocal("begin"), bgBegin ?: lineStart, rawBegin != null)
                                        val sEnd = resolveSpanTime(el.attrLocal("end"), bgBegin ?: lineStart, rawBegin != null)
                                            ?: sStart?.let { st ->
                                                parseTtmlTimeMs(el.attrLocal("dur"), frameRate, tickRate)?.let { st + it }
                                            }
                                        val innerText = collectPlainText(el)
                                        bgPlain.append(innerText)
                                        val cleanedToken = cleanDomTokenText(innerText)
                                        if (sStart != null && sEnd != null && cleanedToken.isNotEmpty()) {
                                            val prefixText = if (bgPrefix.isNotEmpty()) {
                                                val pStr = bgPrefix.toString()
                                                bgPrefix.setLength(0)
                                                pStr
                                            } else ""
                                            bgSegments += LyricSegment(
                                                sStart,
                                                sEnd.coerceAtLeast(sStart),
                                                prefixText + cleanedToken
                                            )
                                        } else if (cleanedToken.isNotEmpty()) {
                                            appendToSegments(bgSegments, bgPrefix, innerText)
                                        }
                                    }
                                }
                            }
                            else -> walkBg(el)
                        }
                    }
                }
            }
        }

        walkBg(bgEl)

        // 如果 <span ttm:role="x-bg" begin="..." end="..."> 自身带时间且内部无子定时 span
        val cleanedPlain = cleanDomLyricText(bgPlain.toString())
        if (bgSegments.isEmpty() && bgBegin != null && bgEnd != null && cleanedPlain.isNotBlank()) {
            bgSegments += LyricSegment(bgBegin, bgEnd.coerceAtLeast(bgBegin), cleanedPlain)
        }
        if (bgSegments.isEmpty() && cleanedPlain.isBlank()) return null
        val effectiveStart = bgSegments.firstOrNull()?.startMs ?: bgBegin ?: lineStart
        val effectiveEnd = bgSegments.maxOfOrNull { it.endMs } ?: bgEnd ?: lineEnd
        return ParsedBackground(
            startMs = effectiveStart,
            endMs = effectiveEnd.coerceAtLeast(effectiveStart),
            segments = bgSegments,
            plainText = cleanedPlain,
            translation = bgTrans,
            romaji = bgRomaji
        )
    }

    fun walkParagraph(node: Node) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val value = child.nodeValue.orEmpty()
                    plainBuf.append(value)
                    appendToSegments(mainSegments, pendingPrefix, value)
                }
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    when (el.localNameLower()) {
                        "br" -> plainBuf.append('\n')
                        "span" -> {
                            when (normalizeTtmlRole(el.attrLocal("role"))) {
                                "x-translation" -> if (translation.isBlank()) {
                                    translation = cleanDomLyricText(collectPlainText(el))
                                }
                                "x-roman" -> if (romaji.isBlank()) {
                                    romaji = cleanDomLyricText(collectPlainText(el))
                                }
                                "x-bg" -> {
                                    parseBackgroundSpan(el)?.let { backgrounds += it }
                                }
                                else -> {
                                    val sStart = resolveSpanTime(el.attrLocal("begin"), lineStart, rawBegin != null)
                                    val sEnd = resolveSpanTime(el.attrLocal("end"), lineStart, rawBegin != null)
                                        ?: sStart?.let { st ->
                                            parseTtmlTimeMs(el.attrLocal("dur"), frameRate, tickRate)?.let { st + it }
                                        }
                                    val hasSpecialDescendant = hasSpecialRoleChild(el)
                                    if (hasSpecialDescendant) {
                                        walkParagraph(el)
                                    } else {
                                        val innerText = collectPlainText(el)
                                        plainBuf.append(innerText)
                                        val cleanedToken = cleanDomTokenText(innerText)
                                        if (sStart != null && sEnd != null && cleanedToken.isNotEmpty()) {
                                            val prefixText = if (pendingPrefix.isNotEmpty()) {
                                                val pStr = pendingPrefix.toString()
                                                pendingPrefix.setLength(0)
                                                pStr
                                            } else ""
                                            mainSegments += LyricSegment(
                                                sStart,
                                                sEnd.coerceAtLeast(sStart),
                                                prefixText + cleanedToken
                                            )
                                        } else if (cleanedToken.isNotEmpty()) {
                                            appendToSegments(mainSegments, pendingPrefix, innerText)
                                        }
                                    }
                                }
                            }
                        }
                        else -> walkParagraph(el)
                    }
                }
            }
        }
    }

    walkParagraph(p)

    // 合并 Apple Music <iTunesMetadata> 中的翻译与音译（不覆盖已有内联值）
    val metaTrans = if (lineKey.isNotEmpty()) headMeta.translationsByKey[lineKey] else null
    val metaRomaji = if (lineKey.isNotEmpty()) headMeta.romajiByKey[lineKey] else null
    if (translation.isBlank() && metaTrans != null && metaTrans.main.isNotBlank()) {
        translation = metaTrans.main
    }
    if (romaji.isBlank() && metaRomaji != null && metaRomaji.main.isNotBlank()) {
        romaji = metaRomaji.main
    }

    val plain = cleanDomLyricText(plainBuf.toString())
    val main = when {
        mainSegments.isNotEmpty() -> {
            val wordTimed = !lineOnlyTiming && mainSegments.any { it.endMs > it.startMs }
            lineOf(
                lineStart = lineStart,
                segments = mainSegments,
                translation = translation,
                agent = agent,
                romaji = romaji,
                otherSide = otherSide,
                explicitWordTiming = wordTimed
            ).copy(ttmlEffects = wordTimed)
        }
        plain.isNotBlank() -> lineOf(
            lineStart = lineStart,
            segments = listOf(LyricSegment(lineStart, lineEnd, plain)),
            translation = translation,
            agent = agent,
            romaji = romaji,
            otherSide = otherSide,
            explicitWordTiming = false
        ).copy(ttmlEffects = false)
        lineEnd > lineStart -> blankLine(lineStart, lineEnd)
        else -> null
    } ?: return null

    if (backgrounds.isEmpty()) return main

    val bgLines = backgrounds.mapIndexed { idx, bg ->
        val bgTranslation = bg.translation.ifBlank {
            if (idx == 0) metaTrans?.background.orEmpty() else ""
        }
        val bgRomaji = bg.romaji.ifBlank {
            if (idx == 0) metaRomaji?.background.orEmpty() else ""
        }
        if (bg.segments.isNotEmpty()) {
            val wordTimed = !lineOnlyTiming && bg.segments.any { it.endMs > it.startMs }
            lineOf(
                lineStart = bg.startMs,
                segments = bg.segments,
                translation = bgTranslation,
                agent = YosLyricLine.BACKGROUND_AGENT,
                romaji = bgRomaji,
                otherSide = otherSide,
                explicitWordTiming = wordTimed
            ).copy(ttmlEffects = wordTimed)
        } else {
            lineOf(
                lineStart = bg.startMs,
                segments = listOf(LyricSegment(bg.startMs, bg.endMs, bg.plainText)),
                translation = bgTranslation,
                agent = YosLyricLine.BACKGROUND_AGENT,
                romaji = bgRomaji,
                otherSide = otherSide,
                explicitWordTiming = false
            ).copy(ttmlEffects = false)
        }
    }
    return main.copy(otherLrcEntries = bgLines)
}

private fun hasSpecialRoleChild(el: Element): Boolean {
    val children = el.childNodes
    for (i in 0 until children.length) {
        val child = children.item(i) as? Element ?: continue
        if (child.localNameLower() == "span" && normalizeTtmlRole(child.attrLocal("role")) != null) return true
        if (hasSpecialRoleChild(child)) return true
    }
    return false
}

private fun collectPlainText(node: Node): String {
    val buf = StringBuilder()
    fun walk(current: Node) {
        val children = current.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> buf.append(child.nodeValue.orEmpty())
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    if (el.localNameLower() == "br") buf.append('\n') else walk(el)
                }
            }
        }
    }
    walk(node)
    return buf.toString()
}

private fun Element.localNameLower(): String =
    (localName ?: tagName.substringAfter(':')).lowercase()

private fun Element.attrLocal(name: String): String? {
    val attrs = attributes
    for (i in 0 until attrs.length) {
        val attr = attrs.item(i)
        val local = attr.localName ?: attr.nodeName.substringAfter(':')
        if (local == name) return attr.nodeValue
    }
    return null
}

private fun resolveTtmlTimestamp(raw: Float, parentStart: Float, inSeq: Boolean): Float =
    if (inSeq && parentStart > 0f && raw < parentStart) parentStart + raw else raw

/** 仅在 XML 畸形无法通过 DOM 解析时兜底使用 */
private fun YosLrcFactory.parseTtmlRegex(text: String): List<YosLyricLine> =
    ttmlPRegex.findAll(text).mapNotNull { p ->
        val pAttrs = parseXmlAttrs(p.groupValues[1])
        val body = p.groupValues[2]
        val lineStart = parseTtmlTimeMs(pAttrs["begin"]) ?: 0f
        val lineEnd = parseTtmlTimeMs(pAttrs["end"]) ?: (lineStart + (parseTtmlTimeMs(pAttrs["dur"]) ?: 0f))
        val agent = pAttrs["agent"] ?: YosLyricLine.DEFAULT_AGENT
        val otherSide = isSecondaryAgent(agent, emptyMap())
        val spans = mutableListOf<LyricSegment>()
        val backgroundSpans = mutableListOf<LyricSegment>()
        var translation = ""
        var romaji = ""
        ttmlAnySpanRegex.findAll(body).forEach { span ->
            val attrs = parseXmlAttrs(span.groupValues[1])
            val lyric = cleanLyricTokenText(stripXml(span.groupValues[2]))
            if (lyric.isBlank()) return@forEach
            val role = normalizeTtmlRole(attrs["role"])
            if (role == "x-translation") {
                if (translation.isBlank()) translation = cleanLyricText(lyric)
                return@forEach
            }
            if (role == "x-roman") {
                if (romaji.isBlank()) romaji = cleanLyricText(lyric)
                return@forEach
            }
            val start = parseTtmlTimeMs(attrs["begin"]) ?: lineStart
            val end = parseTtmlTimeMs(attrs["end"])
                ?: (start + (parseTtmlTimeMs(attrs["dur"]) ?: estimateSegmentDuration(lyric)))
            val segment = LyricSegment(start, end.coerceAtLeast(start), lyric)
            if (role == "x-bg") backgroundSpans += segment else spans += segment
        }
        val plain = cleanLyricText(stripXml(body))
        val main = when {
            spans.isNotEmpty() -> {
                val wordTimed = spans.any { it.endMs > it.startMs }
                lineOf(lineStart, spans, translation, agent, romaji, otherSide, explicitWordTiming = wordTimed)
                    .copy(ttmlEffects = wordTimed)
            }
            plain.isNotBlank() -> lineOf(
                lineStart,
                listOf(LyricSegment(lineStart, lineEnd.coerceAtLeast(lineStart), plain)),
                translation,
                agent,
                romaji,
                otherSide,
                explicitWordTiming = false
            ).copy(ttmlEffects = false)
            lineEnd > lineStart -> blankLine(lineStart, lineEnd)
            else -> null
        }
        val background = backgroundSpans.takeIf { it.isNotEmpty() }?.let {
            val wordTimed = it.any { seg -> seg.endMs > seg.startMs }
            lineOf(
                it.minOf(LyricSegment::startMs),
                it,
                "",
                YosLyricLine.BACKGROUND_AGENT,
                otherSide = otherSide,
                explicitWordTiming = wordTimed
            ).copy(ttmlEffects = wordTimed)
        }
        if (main != null && background != null) main.copy(otherLrcEntries = listOf(background)) else main
    }.toList()
