package org.xmlpull.v1

/**
 * 单元测试专用的 XmlPullParserFactory 替身。
 *
 * Android 的 mockable android.jar 把 `XmlPullParserFactory.newInstance()` 变成抛异常的桩，
 * 导致 `YosLrcFactory.parseTtmlXml` 在 JVM 测试里永远失败并静默回退到正则路径。
 * 这里用 kxml2 的真实实现顶上，让 TTML 主路径可以在 JVM 上被测试。
 */
class XmlPullParserFactory {
    var isNamespaceAware: Boolean = false

    fun newPullParser(): XmlPullParser {
        val parser = org.kxml2.io.KXmlParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, isNamespaceAware)
        return parser
    }

    companion object {
        @JvmStatic
        fun newInstance(): XmlPullParserFactory = XmlPullParserFactory()
    }
}
