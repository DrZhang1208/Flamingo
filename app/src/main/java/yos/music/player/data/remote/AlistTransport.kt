package yos.music.player.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import yos.music.player.SharedGson
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

private const val ALIST_LINK_CACHE_MAX_SIZE = 256
private const val ALIST_LIST_MAX_PAGES = 50
private val ALIST_JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val ALIST_PUT_MEDIA_TYPE = "application/octet-stream".toMediaType()
private val ALIST_HOP_BY_HOP_HEADERS = setOf(
    "host", "content-length", "range", "connection", "transfer-encoding", "authorization"
)
private val ALIST_ISO_REGEX = Regex(
    """^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?(Z|[+-]\d{2}:?\d{2})$"""
)
private const val HEX_UPPER = "0123456789ABCDEF"

internal data class AlistFileLink(
    val rawUrl: String,
    val size: Long,
    val modifiedMs: Long,
    val headers: Map<String, String>,
    val cachedAtNanos: Long
)

/** 将 basePath 与相对 remotePath 合并为规范化的 `/` 开头 AList 逻辑路径（不做百分号解码）。 */
internal fun buildAlistPath(basePath: String, remotePath: String): String {
    val parts = ArrayList<String>()
    basePath.split('/').forEach { segment ->
        if (segment.isNotEmpty()) parts.add(segment)
    }
    remotePath.split('/').forEach { segment ->
        if (segment.isNotEmpty()) parts.add(segment)
    }
    return if (parts.isEmpty()) "/" else parts.joinToString("/", prefix = "/")
}

/** 逐段 RFC 3986 路径编码，保留 `A-Za-z0-9-._~`，其余 UTF-8 字节编码为 `%XX`。 */
internal fun encodeAlistUriPath(relativePath: String): String {
    val trimmed = relativePath.trimStart('/')
    if (trimmed.isEmpty()) return ""
    return trimmed.split('/').joinToString("/") { segment -> encodeRfc3986Component(segment) }
}

private fun encodeRfc3986Component(raw: String): String {
    val bytes = raw.toByteArray(Charsets.UTF_8)
    val sb = StringBuilder(bytes.size)
    for (b in bytes) {
        val code = b.toInt() and 0xFF
        val unreserved = (code in 'A'.code..'Z'.code) ||
            (code in 'a'.code..'z'.code) ||
            (code in '0'.code..'9'.code) ||
            code == '-'.code || code == '.'.code || code == '_'.code || code == '~'.code
        if (unreserved) {
            sb.append(code.toChar())
        } else {
            sb.append('%')
            sb.append(HEX_UPPER[code ushr 4])
            sb.append(HEX_UPPER[code and 0x0F])
        }
    }
    return sb.toString()
}

/** 兼容 API 23 的 ISO-8601 时间解析（支持 Z / +08:00 / -0530 与任意小数秒位数）。 */
internal fun parseAlistIsoDate(raw: String?): Long? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val match = ALIST_ISO_REGEX.matchEntire(text) ?: return null
    return runCatching {
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        val hour = match.groupValues[4].toInt()
        val minute = match.groupValues[5].toInt()
        val second = match.groupValues[6].toInt()
        val frac = match.groupValues[7]
        val millis = if (frac.isEmpty()) 0 else frac.take(3).padEnd(3, '0').toInt()
        val tz = match.groupValues[8]
        val offsetMs = if (tz == "Z") {
            0L
        } else {
            val sign = if (tz[0] == '-') -1L else 1L
            val digits = tz.substring(1).replace(":", "")
            val tzHours = digits.substring(0, 2).toLong()
            val tzMinutes = digits.substring(2, 4).toLong()
            sign * (tzHours * 60L + tzMinutes) * 60_000L
        }
        val cal = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            isLenient = false
            clear()
            set(year, month - 1, day, hour, minute, second)
            set(GregorianCalendar.MILLISECOND, millis)
        }
        cal.timeInMillis - offsetMs
    }.getOrNull()
}

/** 解析 `/api/fs/get` 返回的 `header` 字段（可能是空串、JSON 字符串或 JSON 对象），并剔除逐跳/冲突头。 */
internal fun parseAlistHeaders(element: JsonElement?): Map<String, String> {
    if (element == null || element.isJsonNull) return emptyMap()
    val obj = when {
        element.isJsonObject -> element.asJsonObject
        element.isJsonPrimitive && element.asJsonPrimitive.isString -> {
            val raw = element.asString.trim()
            if (raw.isEmpty()) return emptyMap()
            runCatching { JsonParser.parseString(raw) }.getOrNull()
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?: return emptyMap()
        }
        else -> return emptyMap()
    }
    val out = LinkedHashMap<String, String>()
    for ((key, value) in obj.entrySet()) {
        val k = key.trim()
        if (k.isEmpty() || k.lowercase() in ALIST_HOP_BY_HOP_HEADERS) continue
        val v = when {
            value == null || value.isJsonNull -> null
            value.isJsonPrimitive -> value.asString
            value.isJsonArray -> value.asJsonArray
                .firstOrNull { it != null && it.isJsonPrimitive && it.asString.isNotBlank() }
                ?.asString
            else -> null
        }?.trim()
        if (!v.isNullOrEmpty()) {
            out[k] = v
        }
    }
    return out
}

/** 解析或回退生成 `/api/fs/get` 对应的媒体直链 URL。 */
internal fun resolveAlistRawUrl(
    host: String,
    fullPath: String,
    rawUrl: String?,
    sign: String?
): String {
    val base = host.trimEnd('/')
    val candidate = rawUrl?.trim().orEmpty()
    if (candidate.isNotEmpty()) {
        if (candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        ) {
            return candidate
        }
        base.toHttpUrlOrNull()?.resolve(candidate)?.toString()?.let { return it }
    }
    val encodedPath = encodeAlistUriPath(fullPath.trimStart('/'))
    val dUrl = if (encodedPath.isEmpty()) "$base/d" else "$base/d/$encodedPath"
    val cleanSign = sign?.trim().orEmpty()
    return if (cleanSign.isNotEmpty()) "$dUrl?sign=${encodeRfc3986Component(cleanSign)}" else dUrl
}

/**
 * AList v3 / OpenList 原生 HTTP JSON API 传输实现。
 * 通过 `/api/auth/login` + `/api/fs/list` + `/api/fs/get` + `/api/fs/put` 访问，
 * 让开启了 `web_proxy`（`/p/...`）或需要附加请求头的网盘挂载与网页端保持一致。
 */
internal class AlistTransport(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val passwordProvider: (String) -> String? = { RemoteServerManager.getPassword(it) },
    private val clockNanos: () -> Long = { System.nanoTime() }
) : RemoteTransport {

    private val gson get() = SharedGson
    private val apiClients = ConcurrentHashMap<String, OkHttpClient>()
    private val mediaClients = ConcurrentHashMap<String, OkHttpClient>()
    private val mediaPlaybackClients = ConcurrentHashMap<String, OkHttpClient>()
    private val tokens = ConcurrentHashMap<String, String>()
    private val loginLocks = ConcurrentHashMap<String, Any>()

    private val linkCache: MutableMap<String, AlistFileLink> = Collections.synchronizedMap(
        object : LinkedHashMap<String, AlistFileLink>(ALIST_LINK_CACHE_MAX_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AlistFileLink>) =
                size > ALIST_LINK_CACHE_MAX_SIZE
        }
    )

    private fun loginLockFor(serverId: String): Any {
        loginLocks[serverId]?.let { return it }
        val lock = Any()
        return loginLocks.putIfAbsent(serverId, lock) ?: lock
    }

    private fun buildClient(config: ServerConfig, connectSec: Long = 30, readSec: Long = 30): OkHttpClient {
        val builder = baseClient.newBuilder()
            .connectTimeout(connectSec, TimeUnit.SECONDS)
            .readTimeout(readSec, TimeUnit.SECONDS)
        if (config.skipSslVerify) {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
                override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    private fun getOrCreateApiClient(config: ServerConfig): OkHttpClient {
        apiClients[config.id]?.let { return it }
        val created = buildClient(config)
        return apiClients.putIfAbsent(config.id, created) ?: created
    }

    private fun getOrCreateMediaClient(config: ServerConfig): OkHttpClient {
        mediaClients[config.id]?.let { return it }
        val created = buildClient(config)
        return mediaClients.putIfAbsent(config.id, created) ?: created
    }

    private fun getOrCreateMediaPlaybackClient(config: ServerConfig): OkHttpClient {
        mediaPlaybackClients[config.id]?.let { return it }
        val created = getOrCreateMediaClient(config).newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
        return mediaPlaybackClients.putIfAbsent(config.id, created) ?: created
    }

    fun evictConnections() {
        apiClients.values.forEach { runCatching { it.connectionPool.evictAll() } }
        mediaClients.values.forEach { runCatching { it.connectionPool.evictAll() } }
        mediaPlaybackClients.values.forEach { runCatching { it.connectionPool.evictAll() } }
        linkCache.clear()
    }

    private fun purgeLinksForServer(serverId: String) {
        val prefix = "$serverId|"
        synchronized(linkCache) {
            val it = linkCache.entries.iterator()
            while (it.hasNext()) {
                if (it.next().key.startsWith(prefix)) it.remove()
            }
        }
    }

    override fun connect(config: ServerConfig, password: String?) {
        val client = buildClient(config)
        val newToken = if (config.authRequired) login(client, config, password) else null
        verifyRootDirectory(client, config, newToken)
        apiClients[config.id] = client
        if (newToken != null) tokens[config.id] = newToken else tokens.remove(config.id)
        mediaClients.remove(config.id)
        mediaPlaybackClients.remove(config.id)
        purgeLinksForServer(config.id)
    }

    override fun disconnect(serverId: String) {
        apiClients.remove(serverId)
        mediaClients.remove(serverId)
        mediaPlaybackClients.remove(serverId)
        tokens.remove(serverId)
        purgeLinksForServer(serverId)
    }

    override fun hasClient(serverId: String): Boolean = apiClients.containsKey(serverId)

    override fun testConnection(config: ServerConfig, password: String?): String {
        val client = buildClient(config)
        val token = if (config.authRequired) login(client, config, password) else null
        verifyRootDirectory(client, config, token)
        return "连接成功，可访问服务器目录"
    }

    private fun verifyRootDirectory(client: OkHttpClient, config: ServerConfig, token: String?) {
        val payload = mapOf(
            "path" to buildAlistPath(config.basePath, ""),
            "password" to "",
            "page" to 1,
            "per_page" to 1,
            "refresh" to false
        )
        val (httpCode, json) = rawJsonCall(client, config, "/api/fs/list", payload, token)
        val apiCode = json.getIntOrDefault("code", httpCode)
        val msg = json.getStringOrNull("message")
        when {
            httpCode == 401 || apiCode == 401 -> {
                if (!config.authRequired) {
                    throw IOException("服务器未开启游客访问，请填写账号和密码")
                }
                throw IOException("认证失败：账号或密码错误，或登录已过期")
            }
            apiCode != 200 -> throw IOException(normalizeAlistApiError(apiCode, msg))
        }
    }

    private fun login(client: OkHttpClient, config: ServerConfig, passwordOverride: String?): String {
        val payload = mapOf(
            "username" to (config.username ?: ""),
            "password" to (passwordOverride ?: passwordProvider(config.id) ?: "")
        )
        val (httpCode, json) = rawJsonCall(client, config, "/api/auth/login", payload, token = null)
        val apiCode = json.getIntOrDefault("code", httpCode)
        val msg = json.getStringOrNull("message")
        val token = json.getObjectOrNull("data")?.getStringOrNull("token")
        if (apiCode != 200 || token.isNullOrBlank()) {
            throw IOException(normalizeAlistApiError(apiCode, msg))
        }
        return token
    }

    private fun ensureToken(client: OkHttpClient, config: ServerConfig, forceRefresh: Boolean, failedToken: String?): String {
        if (!forceRefresh) {
            tokens[config.id]?.let { return it }
        }
        synchronized(loginLockFor(config.id)) {
            val current = tokens[config.id]
            if (current != null && (!forceRefresh || current != failedToken)) {
                return current
            }
            val fresh = login(client, config, passwordOverride = null)
            tokens[config.id] = fresh
            return fresh
        }
    }

    private fun executeApi(
        client: OkHttpClient,
        config: ServerConfig,
        endpoint: String,
        body: Any?
    ): JsonObject {
        var token = if (config.authRequired) ensureToken(client, config, forceRefresh = false, failedToken = null) else null
        var (httpCode, json) = rawJsonCall(client, config, endpoint, body, token)
        var apiCode = json.getIntOrDefault("code", httpCode)
        if (httpCode == 401 || apiCode == 401) {
            if (!config.authRequired) {
                throw IOException("服务器未开启游客访问，请填写账号和密码")
            }
            token = ensureToken(client, config, forceRefresh = true, failedToken = token)
            val retried = rawJsonCall(client, config, endpoint, body, token)
            httpCode = retried.first
            json = retried.second
            apiCode = json.getIntOrDefault("code", httpCode)
            if (httpCode == 401 || apiCode == 401) {
                throw IOException("认证失败：账号或密码错误，或登录已过期")
            }
        }
        return json
    }

    private fun rawJsonCall(
        client: OkHttpClient,
        config: ServerConfig,
        endpoint: String,
        body: Any?,
        token: String?
    ): Pair<Int, JsonObject> {
        val base = config.host.trimEnd('/')
        val url = base + endpoint
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", WEBDAV_USER_AGENT)
            .apply {
                if (!token.isNullOrBlank()) header("Authorization", token)
                if (body != null) {
                    post(gson.toJson(body).toRequestBody(ALIST_JSON_MEDIA_TYPE))
                } else {
                    get()
                }
            }
        client.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if ((resp.code == 404 || resp.code == 405) && base.endsWith("/dav", ignoreCase = true)) {
                throw IOException("未找到 AList/OpenList 接口，请填写站点根地址（不要包含 /dav）")
            }
            if (!resp.isSuccessful && resp.code != 401) {
                throw IOException("AList / OpenList 请求失败（HTTP ${resp.code}）")
            }
            val parsed = runCatching { JsonParser.parseString(raw) }.getOrNull()
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?: throw IOException("AList / OpenList 返回了无效响应（HTTP ${resp.code}）")
            return resp.code to parsed
        }
    }

    override fun listFolder(config: ServerConfig, remotePath: String): List<RemoteFile> {
        val client = getOrCreateApiClient(config)
        val fullPath = buildAlistPath(config.basePath, remotePath)
        val parent = remotePath.trim('/').trimEnd('/')
        val results = ArrayList<RemoteFile>()
        var page = 1
        var perPage = 0
        while (page <= ALIST_LIST_MAX_PAGES) {
            val payload = mapOf(
                "path" to fullPath,
                "password" to "",
                "page" to page,
                "per_page" to perPage,
                "refresh" to false
            )
            val json = executeApi(client, config, "/api/fs/list", payload)
            val apiCode = json.getIntOrDefault("code", 500)
            val msg = json.getStringOrNull("message")
            if (apiCode != 200) {
                throw IOException(normalizeAlistApiError(apiCode, msg))
            }
            val data = json.getObjectOrNull("data") ?: break
            val total = data.getIntOrDefault("total", 0)
            val content = data.get("content")?.takeIf { it.isJsonArray }?.asJsonArray ?: break
            if (content.size() == 0) break
            for (elem in content) {
                val item = elem?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val name = item.getStringOrNull("name")?.takeIf { it.isNotEmpty() } ?: continue
                val isDir = item.getBooleanOrDefault("is_dir", false)
                val size = if (isDir) 0L else item.getLongOrDefault("size", 0L).coerceAtLeast(0L)
                val modified = parseAlistIsoDate(item.getStringOrNull("modified")) ?: System.currentTimeMillis()
                val relPath = if (parent.isEmpty()) name else "$parent/$name"
                results.add(
                    RemoteFile(
                        name = name,
                        path = encodeAlistUriPath(relPath),
                        isDirectory = isDir,
                        size = size,
                        modifiedDate = modified
                    )
                )
            }
            if (total <= results.size) break
            if (perPage == 0) perPage = content.size()
            page++
        }
        return results
    }

    private fun resolveFileLink(
        config: ServerConfig,
        remotePath: String,
        forceRefresh: Boolean
    ): Pair<AlistFileLink, Boolean> {
        val fullPath = buildAlistPath(config.basePath, remotePath)
        val cacheKey = "${config.id}|$fullPath"
        if (!forceRefresh) {
            val cached = linkCache[cacheKey]
            if (cached != null && clockNanos() - cached.cachedAtNanos < LINK_TTL_NANOS) {
                return cached to true
            }
        }
        val client = getOrCreateApiClient(config)
        val payload = mapOf("path" to fullPath, "password" to "")
        val json = executeApi(client, config, "/api/fs/get", payload)
        val apiCode = json.getIntOrDefault("code", 500)
        val msg = json.getStringOrNull("message")
        when {
            apiCode == 404 || (apiCode == 500 && isNotFoundMessage(msg)) ->
                throw RemoteFileNotFoundException("远程文件不存在: $remotePath")
            apiCode == 403 ->
                throw WebDavFileAccessException("AList / OpenList 拒绝访问文件（HTTP 403）")
            apiCode != 200 ->
                throw IOException("AList / OpenList 获取文件失败：${msg ?: "code $apiCode"}")
        }
        val data = json.getObjectOrNull("data")
            ?: throw IOException("AList / OpenList 返回的文件信息为空")
        val rawUrl = resolveAlistRawUrl(
            host = config.host,
            fullPath = fullPath,
            rawUrl = data.getStringOrNull("raw_url"),
            sign = data.getStringOrNull("sign")
        )
        val size = data.getLongOrDefault("size", 0L).coerceAtLeast(0L)
        val modifiedMs = parseAlistIsoDate(data.getStringOrNull("modified")) ?: 0L
        val headers = parseAlistHeaders(data.get("header"))
        val link = AlistFileLink(
            rawUrl = rawUrl,
            size = size,
            modifiedMs = modifiedMs,
            headers = headers,
            cachedAtNanos = clockNanos()
        )
        linkCache[cacheKey] = link
        return link to false
    }

    private fun openMediaFile(
        config: ServerConfig,
        remotePath: String,
        fileUri: String,
        range: String?,
        mediaClient: OkHttpClient,
        isCancelled: () -> Boolean = { false }
    ): Response {
        val fullPath = buildAlistPath(config.basePath, remotePath)
        val cacheKey = "${config.id}|$fullPath"
        val (firstLink, fromCache) = resolveFileLink(config, remotePath, forceRefresh = false)
        return try {
            mediaClient.openWebDavFile(
                url = firstLink.rawUrl,
                fileUri = fileUri,
                range = range,
                isCancelled = isCancelled,
                extraHeaders = firstLink.headers
            )
        } catch (e: Exception) {
            if (fromCache && (e is WebDavFileAccessException || e is RemoteFileNotFoundException)) {
                linkCache.remove(cacheKey)
                val (freshLink, _) = resolveFileLink(config, remotePath, forceRefresh = true)
                mediaClient.openWebDavFile(
                    url = freshLink.rawUrl,
                    fileUri = fileUri,
                    range = range,
                    isCancelled = isCancelled,
                    extraHeaders = freshLink.headers
                )
            } else {
                throw e
            }
        }
    }

    fun openPlaybackResponse(
        config: ServerConfig,
        remotePath: String,
        fileUri: String,
        range: String?
    ): Response = openMediaFile(
        config = config,
        remotePath = remotePath,
        fileUri = fileUri,
        range = range,
        mediaClient = getOrCreateMediaPlaybackClient(config)
    )

    override fun readFileBytes(config: ServerConfig, remotePath: String, offset: Long, length: Int): ByteArray {
        val fileUri = RemoteUri.buildUri(config.id, remotePath, ServerType.ALIST)
        return openMediaFile(
            config = config,
            remotePath = remotePath,
            fileUri = fileUri,
            range = "bytes=$offset-${offset + length - 1}",
            mediaClient = getOrCreateMediaClient(config)
        ).use { resp ->
            readHttpRange(resp, offset, length)
        }
    }

    override fun openFileStream(config: ServerConfig, remotePath: String): InputStream {
        val fileUri = RemoteUri.buildUri(config.id, remotePath, ServerType.ALIST)
        val resp = openMediaFile(
            config = config,
            remotePath = remotePath,
            fileUri = fileUri,
            range = null,
            mediaClient = getOrCreateMediaClient(config)
        )
        val body = resp.body
        if (body == null) {
            resp.close()
            throw IOException("AList / OpenList empty body for $remotePath")
        }
        return body.byteStream()
    }

    override fun getFileSize(config: ServerConfig, remotePath: String): Long {
        return try {
            resolveFileLink(config, remotePath, forceRefresh = false).first.size
        } catch (_: RemoteFileNotFoundException) {
            0L
        } catch (_: WebDavFileAccessException) {
            0L
        }
    }

    override fun headMetadata(config: ServerConfig, remotePath: String): RemoteFileIdentity {
        return try {
            val link = resolveFileLink(config, remotePath, forceRefresh = false).first
            RemoteFileIdentity(
                lastModified = link.modifiedMs.takeIf { it > 0L },
                size = link.size.takeIf { it > 0L }
            )
        } catch (_: Exception) {
            RemoteFileIdentity()
        }
    }

    override fun uploadFile(config: ServerConfig, remotePath: String, localFile: File): RemoteFileIdentity {
        val client = getOrCreateApiClient(config).newBuilder()
            .writeTimeout(30, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()
        val fullPath = buildAlistPath(config.basePath, remotePath)
        val encodedHeaderPath = "/" + encodeAlistUriPath(fullPath.trimStart('/'))
        val url = config.host.trimEnd('/') + "/api/fs/put"

        fun executePut(token: String?): Pair<Int, JsonObject> {
            val body = localFile.asRequestBody(ALIST_PUT_MEDIA_TYPE)
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", WEBDAV_USER_AGENT)
                .header("File-Path", encodedHeaderPath)
                .header("As-Task", "false")
                .apply {
                    if (!token.isNullOrBlank()) header("Authorization", token)
                }
                .put(body)
                .build()
            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful && resp.code != 401) {
                    throw IOException("AList / OpenList upload failed: HTTP ${resp.code} for $remotePath")
                }
                val parsed = runCatching { JsonParser.parseString(raw) }.getOrNull()
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?: JsonObject().apply { addProperty("code", resp.code) }
                return resp.code to parsed
            }
        }

        var token = if (config.authRequired) ensureToken(client, config, forceRefresh = false, failedToken = null) else null
        var (httpCode, json) = executePut(token)
        var apiCode = json.getIntOrDefault("code", httpCode)
        if (httpCode == 401 || apiCode == 401) {
            if (!config.authRequired) {
                throw IOException("服务器未开启游客访问，请填写账号和密码")
            }
            token = ensureToken(client, config, forceRefresh = true, failedToken = token)
            val retried = executePut(token)
            httpCode = retried.first
            json = retried.second
            apiCode = json.getIntOrDefault("code", httpCode)
        }
        if (apiCode != 200) {
            val msg = json.getStringOrNull("message")
            throw IOException("AList / OpenList upload failed: ${msg ?: "code $apiCode"}")
        }
        linkCache.remove("${config.id}|$fullPath")
        val updated = headMetadata(config, remotePath)
        return if (updated.isUnknown) RemoteFileIdentity(size = localFile.length()) else updated
    }

    override fun downloadFile(
        config: ServerConfig,
        remotePath: String,
        destination: File,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        if (isCancelled()) throw CancellationException("下载已取消")
        val client = getOrCreateMediaClient(config).newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val fileUri = RemoteUri.buildUri(config.id, remotePath, ServerType.ALIST)
        try {
            openMediaFile(
                config = config,
                remotePath = remotePath,
                fileUri = fileUri,
                range = "bytes=0-",
                mediaClient = client,
                isCancelled = isCancelled
            ).use { resp ->
                val body = resp.body ?: throw IOException("AList / OpenList 响应正文为空")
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
                                throw CancellationException("下载已取消")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            val now = System.nanoTime() / 1_000_000L
                            if (now - lastReport >= 100L || (total > 0L && downloaded >= total)) {
                                lastReport = now
                                onProgress(downloaded, total)
                            }
                        }
                        if (total > 0L && downloaded < total) {
                            throw EOFException("下载流被提前截断 ($downloaded / $total)")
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

    private fun isNotFoundMessage(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        return m.contains("object not found") || m.contains("not found") || m.contains("no such file")
    }

    private fun normalizeAlistApiError(code: Int, message: String?): String = when {
        code == 401 -> "认证失败：账号或密码错误，或登录已过期"
        !message.isNullOrBlank() -> "AList / OpenList 错误（$code）：$message"
        else -> "AList / OpenList 错误（$code）"
    }

    private fun JsonObject.getObjectOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.getStringOrNull(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.getIntOrDefault(key: String, default: Int): Int =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
            runCatching { it.asInt }.getOrDefault(default)
        } ?: default

    private fun JsonObject.getLongOrDefault(key: String, default: Long): Long =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
            runCatching { it.asLong }.getOrDefault(default)
        } ?: default

    private fun JsonObject.getBooleanOrDefault(key: String, default: Boolean): Boolean =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let {
            runCatching { it.asBoolean }.getOrDefault(default)
        } ?: default

    companion object {
        internal val LINK_TTL_NANOS = TimeUnit.MINUTES.toNanos(2)
    }
}
