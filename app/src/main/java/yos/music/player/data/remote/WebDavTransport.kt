package yos.music.player.data.remote

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * WebDAV 传输实现：OkHttp 手写 PROPFIND / Range GET，解析失败降级 HTML 目录页。
 * 逻辑自 RemoteServerManager 平移，语义不变。
 */
internal fun parseHeadContentLength(response: Response): Long {
    if (!response.isSuccessful) return 0L
    val fromHeader = response.header("Content-Length")?.trim()?.toLongOrNull()
    if (fromHeader != null && fromHeader >= 0L) return fromHeader
    return response.body?.contentLength()?.coerceAtLeast(0L) ?: 0L
}

internal class WebDavTransport(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) : RemoteTransport {

    private val clients = ConcurrentHashMap<String, OkHttpClient>()
    private val playbackClients = ConcurrentHashMap<String, OkHttpClient>()

    var lastListBody: String = ""
        private set

    fun clientFor(serverId: String): OkHttpClient? = clients[serverId]

    /** 播放时按需获取客户端：兼容 API 23（避免 computeIfAbsent）并共享 baseClient 连接池与线程池 */
    fun getOrCreateClient(config: ServerConfig): OkHttpClient {
        clients[config.id]?.let { return it }
        val created = buildClient(config, null)
        return clients.putIfAbsent(config.id, created) ?: created
    }

    /** 音频流播放专用客户端：收敛弱网连/读超时（10s/12s）以更快触发重连，共享连接池且不影响目录/上传操作 */
    fun getOrCreatePlaybackClient(config: ServerConfig): OkHttpClient {
        playbackClients[config.id]?.let { return it }
        val created = getOrCreateClient(config).newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
        return playbackClients.putIfAbsent(config.id, created) ?: created
    }

    /** 网络切换/恢复时驱逐连接池中可能已半开失效的 TCP 连接 */
    fun evictConnections() {
        clients.values.forEach { client ->
            runCatching { client.connectionPool.evictAll() }
        }
    }

    override fun connect(config: ServerConfig, password: String?) {
        val client = buildClient(config, password)
        verifyClient(config, client)
        clients[config.id] = client
        playbackClients.remove(config.id)
    }

    override fun disconnect(serverId: String) {
        clients.remove(serverId)
        playbackClients.remove(serverId)
    }

    override fun hasClient(serverId: String): Boolean = clients.containsKey(serverId)

    override fun testConnection(config: ServerConfig, password: String?): String {
        val client = buildClient(config, password)
        client.newCall(
            Request.Builder().url(config.host).method("PROPFIND", propfindBody).header("Depth", "0").build()
        ).execute().use { resp ->
            return if (resp.isSuccessful) "连接成功，根目录可达" else "连接失败: HTTP ${resp.code}"
        }
    }

    override fun listFolder(config: ServerConfig, remotePath: String): List<RemoteFile> {
        val client = getOrCreateClient(config)
        val url = buildUrl(config, remotePath).trimEnd('/') + "/"

        val (propfindCode, body) = client.newCall(
            Request.Builder().url(url)
                .method("PROPFIND", propfindBody)
                .header("Depth", "1")
                .header("User-Agent", WEBDAV_USER_AGENT)
                .build()
        ).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw java.io.IOException("WebDAV PROPFIND failed: HTTP ${resp.code}")
            }
            resp.code to (resp.body?.string() ?: "")
        }

        lastListBody = body

        if (body.isNotBlank()) {
            val selfPath = android.net.Uri.parse(url).path?.trimEnd('/') ?: ""
            val parsed = WebDavPropfindParser.parseDetailed(body, remotePath, selfPath)
            // 合法的 WebDAV multistatus 响应（含仅返回自身条目的空目录）直接返回，
            // 不能降级去 GET 目录——OpenList/AList 等严格 WebDAV 服务端对目录 GET 返回 405。
            if (parsed.isValidMultistatus || parsed.files.isNotEmpty()) {
                return parsed.files
            }
        } else if (propfindCode == 207) {
            return emptyList()
        }

        val getBody = client.newCall(
            Request.Builder().url(url).header("User-Agent", WEBDAV_USER_AGENT).build()
        ).execute().use { resp ->
            if (resp.code == 405 && propfindCode == 207) {
                return emptyList()
            }
            if (!resp.isSuccessful) {
                throw java.io.IOException("WebDAV list fallback failed: HTTP ${resp.code}")
            }
            resp.body?.string() ?: ""
        }
        return if (getBody.isNotBlank()) parseHtmlDirectory(getBody, remotePath, url) else emptyList()
    }

    override fun readFileBytes(config: ServerConfig, remotePath: String, offset: Long, length: Int): ByteArray {
        val client = getOrCreateClient(config)
        return client.openFile(config, remotePath, "bytes=$offset-${offset + length - 1}").use { resp ->
            readHttpRange(resp, offset, length)
        }
    }

    override fun openFileStream(config: ServerConfig, remotePath: String): java.io.InputStream {
        val client = getOrCreateClient(config)
        val resp = client.openFile(config, remotePath)
        val body = resp.body
        if (body == null) {
            resp.close()
            throw java.io.IOException("WebDAV empty body for $remotePath")
        }
        return body.byteStream()
    }

    override fun getFileSize(config: ServerConfig, remotePath: String): Long {
        val client = getOrCreateClient(config)
        val url = buildUrl(config, remotePath)
        val resp = client.newCall(
            Request.Builder().url(url).head().header("User-Agent", WEBDAV_USER_AGENT).build()
        ).execute()
        // HEAD 响应也必须关闭，否则连接占住直到 GC；错误响应（如 403/404）不能把错误正文长度当文件大小
        resp.use { return parseHeadContentLength(it) }
    }

    override fun headMetadata(config: ServerConfig, remotePath: String): RemoteFileIdentity {
        val client = getOrCreateClient(config)
        val url = buildUrl(config, remotePath)
        val resp = client.newCall(
            Request.Builder().url(url).head().header("User-Agent", WEBDAV_USER_AGENT).build()
        ).execute()
        resp.use {
            if (!it.isSuccessful) return RemoteFileIdentity()
            val etag = it.header("ETag")?.trim('"')
            val lastModified = it.header("Last-Modified")?.let { raw ->
                runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).parse(raw)?.time }.getOrNull()
            }
            val size = it.body?.contentLength()?.takeIf { len -> len >= 0 }
            return RemoteFileIdentity(etag = etag, lastModified = lastModified, size = size)
        }
    }

    override fun uploadFile(config: ServerConfig, remotePath: String, localFile: java.io.File): RemoteFileIdentity {
        val baseClient = getOrCreateClient(config)
        // 上传可能是几十甚至上百 MB 的无损音频，配合限速的私有 WebDAV 服务器耗时
        // 远超常规请求共用的 30 秒超时；单独为这次 PUT 延长超时，不改动共享客户端，
        // 避免影响其余请求（包括正常播放）原有的故障检测速度。
        val client = baseClient.newBuilder()
            .writeTimeout(30, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()
        val url = buildUrl(config, remotePath)
        val mediaType = "application/octet-stream".toMediaType()
        val body = localFile.asRequestBody(mediaType)
        val resp = client.newCall(Request.Builder().url(url).put(body).build()).execute()
        resp.use {
            if (!it.isSuccessful) {
                throw java.io.IOException("WebDAV upload failed: HTTP ${it.code} for $remotePath")
            }
            val etag = it.header("ETag")?.trim('"')
            val lastModified = it.header("Last-Modified")?.let { raw ->
                runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).parse(raw)?.time }.getOrNull()
            }
            // 不是所有 WebDAV 服务器 PUT 响应都带 ETag/Last-Modified（很多实现省略），
            // 没拿到就立即补一次 HEAD 去确认新版本的指纹，保证返回值尽量可靠。
            return if (etag != null || lastModified != null) {
                RemoteFileIdentity(etag = etag, lastModified = lastModified, size = localFile.length())
            } else {
                runCatching { headMetadata(config, remotePath) }.getOrDefault(RemoteFileIdentity(size = localFile.length()))
            }
        }
    }

    override fun downloadFile(
        config: ServerConfig,
        remotePath: String,
        destination: java.io.File,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        val client = getOrCreateClient(config).newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        try {
            client.openFile(config, remotePath, "bytes=0-", isCancelled).use { resp ->
                val body = resp.body ?: throw java.io.IOException("WebDAV 响应正文为空")
                val total = body.contentLength()
                onProgress(0L, total)
                destination.parentFile?.mkdirs()
                destination.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            if (isCancelled()) {
                                throw java.util.concurrent.CancellationException("下载已取消")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastReport >= 100L || (total > 0L && downloaded >= total)) {
                                lastReport = now
                                onProgress(downloaded, total)
                            }
                        }
                        if (total > 0L && downloaded < total) {
                            throw java.io.EOFException("下载流被提前截断 ($downloaded / $total)")
                        }
                        onProgress(downloaded, if (total > 0L) total else downloaded)
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { destination.delete() }
            throw t
        }
    }

    // --- helpers ---

    private fun OkHttpClient.openFile(
        config: ServerConfig,
        path: String,
        range: String? = null,
        isCancelled: () -> Boolean = { false }
    ): Response = openWebDavFile(
        url = buildUrl(config, path),
        fileUri = RemoteUri.buildUri(config.id, path, config.type),
        range = range,
        isCancelled = isCancelled
    )

    private fun buildClient(config: ServerConfig, password: String?): OkHttpClient {
        // 基于共享 baseClient 派生，复用同一个 ConnectionPool 与 Dispatcher 线程池，防止连接池/线程泄漏
        val builder = baseClient.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                if (config.authRequired) {
                    req.header("Authorization", Credentials.basic(config.username ?: "", password ?: RemoteServerManager.getPassword(config.id) ?: ""))
                }
                chain.proceed(req.build())
            }
        if (config.skipSslVerify) {
            val trustAll = object : javax.net.ssl.X509TrustManager {
                override fun checkClientTrusted(c: Array<java.security.cert.X509Certificate>, a: String) {}
                override fun checkServerTrusted(c: Array<java.security.cert.X509Certificate>, a: String) {}
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
            }
            val sslContext = javax.net.ssl.SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustAll), java.security.SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    private fun buildUrl(config: ServerConfig, path: String): String {
        val base = config.host.trimEnd('/')
        val clean = path.trimStart('/')
        if (clean.isEmpty()) return base
        // 统一逐段编码：先 decode 再 encode，兼容「原始中文路径」和「已含 %XX 编码路径」，
        // 彻底避免二次编码（%25XX）导致 WebDAV 返回 404
        val encoded = clean.split('/').joinToString("/") { segment ->
            android.net.Uri.encode(android.net.Uri.decode(segment))
        }
        return "$base/$encoded"
    }

    private fun verifyClient(config: ServerConfig, client: OkHttpClient) {
        client.newCall(
            Request.Builder()
                .url(config.host)
                .method("PROPFIND", propfindBody)
                .header("Depth", "0")
                .build()
        ).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw java.io.IOException("HTTP ${resp.code}")
            }
        }
    }

    private val propfindBody = """
        <?xml version="1.0" encoding="utf-8"?>
        <D:propfind xmlns:D="DAV:"><D:prop><D:displayname/><D:getcontentlength/><D:getlastmodified/><D:resourcetype/></D:prop></D:propfind>
    """.trimIndent().toRequestBody("application/xml".toMediaType())

    private fun parseHtmlDirectory(html: String, parentPath: String, baseUrl: String): List<RemoteFile> {
        val results = mutableListOf<RemoteFile>()
        val linkRegex = Regex("""<a\s+href\s*=\s*["']([^"']+)["'][^>]*>\s*(.*?)\s*</a>""", RegexOption.IGNORE_CASE)
        for (m in linkRegex.findAll(html)) {
            val href = m.groupValues[1]
            val name = m.groupValues[2].ifBlank { href.trimEnd('/').substringAfterLast('/') }
            if (name == ".." || name == "../" || name == "Parent Directory" || href == "../") continue
            val isDir = href.endsWith("/")
            val cleanHref = href.trimEnd('/')
            val resolvedPath = if (parentPath.isEmpty()) cleanHref else "$parentPath/$cleanHref"
            results.add(RemoteFile(name, resolvedPath, isDir, 0L, System.currentTimeMillis()))
        }
        return results
    }

    // 解析交给 WebDavPropfindParser：命名空间感知 DOM，兼容各家服务器的
    // collection/response 写法（旧正则不认 `<D:collection />` 等，目录变 0 B 文件）
    private fun parsePropfind(xml: String, parentPath: String, selfPath: String = ""): List<RemoteFile> =
        WebDavPropfindParser.parse(xml, parentPath, selfPath)
}
