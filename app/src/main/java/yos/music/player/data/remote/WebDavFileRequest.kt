package yos.music.player.data.remote

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

internal const val WEBDAV_USER_AGENT = "Flamingo/1.0"

/** 文件访问被拒不代表服务器离线。消息可直接显示，不包含地址、签名或响应正文。 */
internal class WebDavFileAccessException(message: String) : IOException(message)

/** 远程文件不存在不代表服务器离线。 */
internal class RemoteFileNotFoundException(message: String) : IOException(message)

/** 统一规范化远程曲目键，避免百分号编码与解码后的 URI 在 sequentialReads 中无法命中同一记录。 */
internal fun normalizeRemoteTrackKey(uri: String): String {
    val schemeEnd = uri.indexOf("://")
    if (schemeEnd < 0) return uri
    val pathStart = uri.indexOf('/', schemeEnd + 3)
    if (pathStart < 0) return uri
    val prefix = uri.substring(0, pathStart)
    val path = uri.substring(pathStart)
    return prefix + WebDavPropfindParser.percentDecode(path)
}

// 一台 WebDAV 服务器可以挂载多个网盘。按曲目短暂记录已成功的整文件读取，
// 避免播放、标签和下载重复触发 403，也不让临时的代理策略永久影响分段请求。
private data class SequentialRead(val omitRange: Boolean, val since: Long = System.nanoTime())

private val sequentialReads = Collections.synchronizedMap(
    object : LinkedHashMap<String, SequentialRead>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SequentialRead>) = size > 128
    }
)

private fun sequentialRead(uri: String) = sequentialReads[normalizeRemoteTrackKey(uri)]?.takeIf {
    System.nanoTime() - it.since < TimeUnit.MINUTES.toNanos(2)
}

internal fun isWebDavSequentialRead(uri: String): Boolean = sequentialRead(uri) != null

/** 调用方持有成功响应并负责关闭。仅文件 GET 使用此策略。 */
internal fun OkHttpClient.openWebDavFile(
    url: String,
    fileUri: String,
    range: String? = null,
    extraHeaders: Map<String, String> = emptyMap(),
    isCancelled: () -> Boolean = { false }
): Response {
    val trackKey = normalizeRemoteTrackKey(fileUri)

    fun execute(requestRange: String?, refresh: Boolean = false): Response {
        if (isCancelled()) throw CancellationException("下载已取消")
        val request = Request.Builder().url(url)
            .header("User-Agent", WEBDAV_USER_AGENT)
            .header("Accept-Encoding", "identity")
            .apply {
                for ((k, v) in extraHeaders) {
                    header(k, v)
                }
                if (requestRange != null) header("Range", requestRange)
                if (refresh) header("Cache-Control", "no-cache")
            }
            .build()
        return newCall(request).execute()
    }

    // 优先分段，只有刚确认过该文件拒绝 Range 时才优先普通 GET。遇到 403 仅切换一次，
    // 始终从原始地址重新获取链接，跨站认证头仍由 OkHttp 按默认规则处理。
    var requestRange = range?.takeUnless { sequentialRead(trackKey)?.omitRange == true }
    var response = execute(requestRange)
    if (response.code == 403 && range != null) {
        response.close()
        requestRange = if (requestRange == null) range else null
        response = execute(requestRange, refresh = true)
    }

    val subtype = response.body?.contentType()?.subtype
    val error = when {
        response.code == 403 || response.code == 412 -> WebDavFileAccessException(
            if (response.priorResponse?.isRedirect == true) "跳转后的存储服务拒绝读取（HTTP ${response.code}），请检查网盘授权或代理策略"
            else "WebDAV 拒绝读取文件（HTTP ${response.code}），请检查文件读取权限"
        )
        response.code == 404 || response.code == 410 ->
            RemoteFileNotFoundException("远程文件不存在（HTTP ${response.code}）")
        response.code != 200 && !(response.code == 206 && requestRange != null) ->
            IOException("WebDAV 文件读取失败（HTTP ${response.code}）")
        subtype == "html" || subtype == "xhtml+xml" ->
            WebDavFileAccessException("WebDAV 返回了网页，请检查登录状态或文件地址")
        else -> null
    }
    if (error != null) {
        response.close()
        sequentialReads.remove(trackKey)
        throw error
    }
    when {
        response.code == 206 -> sequentialReads.remove(trackKey)
        range != null && requestRange == null -> sequentialReads[trackKey] = SequentialRead(omitRange = true)
        // 忽略 Range 的服务器仍保留请求头，部分反代不带它会截断文件。
        requestRange != null && requestRange != "bytes=0-" -> sequentialReads[trackKey] = SequentialRead(omitRange = false)
    }
    return response
}
