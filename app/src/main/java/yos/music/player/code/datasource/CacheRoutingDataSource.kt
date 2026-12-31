package yos.music.player.code.datasource

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.remote.isWebDavSequentialRead
import java.io.File

internal enum class PlaybackDataSourceRoute {
    LOCAL_DOWNLOAD,
    PLAYBACK_CACHE,
    DIRECT
}

internal fun resolvePlaybackDataSourceRoute(
    rawUri: String,
    scheme: String?,
    hasLocalDownload: Boolean
): PlaybackDataSourceRoute = when {
    hasLocalDownload -> PlaybackDataSourceRoute.LOCAL_DOWNLOAD
    shouldRouteToPlaybackCache(rawUri, scheme) -> PlaybackDataSourceRoute.PLAYBACK_CACHE
    else -> PlaybackDataSourceRoute.DIRECT
}

/**
 * Routes remote (WebDAV/SMB/http) requests through the playback cache while local
 * files read directly. Caching local files only duplicates disk content and
 * adds a write turnaround to every first play.
 */
internal fun shouldRouteToPlaybackCache(rawUri: String, scheme: String?): Boolean = when (scheme) {
    "webdav", "smb", "alist", "http", "https" -> true
    else -> scheme == null && (
        rawUri.startsWith("webdav://") ||
            rawUri.startsWith("smb://") ||
            rawUri.startsWith("alist://")
        )
}

/**
 * 从 HTTP/SMB 响应头的 Content-Range（如 `bytes 0-2097151/31457280`）解析文件总长度。
 * 解析失败或总长未知（`*`）返回 [C.LENGTH_UNSET]。
 */
internal fun parseTotalLengthFromContentRange(headers: Map<String, List<String>>): Long {
    val value = headers.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
        ?.value?.firstOrNull() ?: return C.LENGTH_UNSET.toLong()
    val slash = value.lastIndexOf('/')
    if (slash < 0 || slash + 1 >= value.length) return C.LENGTH_UNSET.toLong()
    val total = value.substring(slash + 1).trim().toLongOrNull() ?: return C.LENGTH_UNSET.toLong()
    return if (total > 0L) total else C.LENGTH_UNSET.toLong()
}

internal fun inferTotalLengthFromOpen(
    responseHeaders: Map<String, List<String>>,
    currentPos: Long,
    requestedWindowLen: Long,
    openedLen: Long
): Long {
    val fromHeader = parseTotalLengthFromContentRange(responseHeaders)
    return when {
        fromHeader > 0L -> fromHeader
        openedLen in 0L until requestedWindowLen -> currentPos + openedLen
        else -> C.LENGTH_UNSET.toLong()
    }
}

internal fun resolvePlaybackTotalLength(
    cachedLength: Long,
    inferredFromWindow: Long,
    fallbackLength: () -> Long
): Long {
    if (cachedLength > 0L) return cachedLength
    if (inferredFromWindow > 0L) return inferredFromWindow
    val fallback = fallbackLength()
    return if (fallback > 0L) fallback else C.LENGTH_UNSET.toLong()
}

internal fun withSynthesizedContentRange(
    headers: Map<String, List<String>>,
    rangeStart: Long,
    bytesRemaining: Long,
    totalLength: Long
): Map<String, List<String>> {
    if (totalLength <= 0L || parseTotalLengthFromContentRange(headers) > 0L) return headers
    val safeStart = rangeStart.coerceAtLeast(0L)
    val end = if (bytesRemaining > 0L) {
        (safeStart + bytesRemaining - 1L).coerceAtMost(totalLength - 1L)
    } else {
        safeStart.coerceAtMost(totalLength - 1L)
    }
    return LinkedHashMap(headers).apply {
        put("Content-Range", listOf("bytes $safeStart-$end/$totalLength"))
    }
}

internal const val PLAYBACK_CACHE_WINDOW_BYTES = 2L * 1024 * 1024

internal class CacheRoutingDataSourceFactory(
    private val directFactory: DataSource.Factory,
    private val cachedFactory: DataSource.Factory,
    private val cache: Cache? = null,
    private val downloadedFileResolver: (String?) -> File? = { OfflineDownloadManager.getDownloadedFile(it) },
    private val contentLengthFallback: ((String) -> Long)? = null
) : DataSource.Factory {
    override fun createDataSource(): DataSource = CacheRoutingDataSource(
        directFactory.createDataSource(),
        cachedFactory.createDataSource(),
        cache,
        downloadedFileResolver,
        contentLengthFallback
    )
}

/**
 * 对远程播放的开放式流（dataSpec.length == LENGTH_UNSET）按 [PLAYBACK_CACHE_WINDOW_BYTES]
 * 分窗委托给 [CacheDataSource]：
 *
 * Media3 SimpleCache 对开放式请求会调用 `lockRange(pos, LENGTH_UNSET)`，锁住 `[pos, +∞)`
 * 整首歌区间，导致后台尾部整曲缓存任务 100% 撞锁并静默绕开缓存直读网络丢弃（白白消耗流量
 * 且缓冲条纹丝不动）。改为按 2MB 分窗后，ExoPlayer 每次仅持有当前 2MB 窗口的写锁，
 * 后方区间完全无锁，后台尾部缓存得以 100% 真正落盘并实时推进缓冲条。
 */
private class CacheRoutingDataSource(
    private val direct: DataSource,
    private val cached: DataSource,
    private val cache: Cache?,
    private val downloadedFileResolver: (String?) -> File?,
    private val contentLengthFallback: ((String) -> Long)?
) : DataSource {
    private var active: DataSource? = null
    private var windowed = false
    private var originalSpec: DataSpec? = null
    private var cacheKey: String? = null
    private var currentPos: Long = 0L
    private var knownTotalLength: Long = C.LENGTH_UNSET.toLong()
    private var currentWindowLen: Long = 0L
    private var windowBytesRead: Long = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        direct.addTransferListener(transferListener)
        cached.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val rawUri = uri.toString()
        val localDownload = downloadedFileResolver(rawUri)
        when (resolvePlaybackDataSourceRoute(rawUri, uri.scheme, localDownload != null)) {
            PlaybackDataSourceRoute.LOCAL_DOWNLOAD -> {
                windowed = false
                active = direct
                val localSpec = dataSpec.buildUpon()
                    .setUri(Uri.fromFile(localDownload!!))
                    .build()
                return direct.open(localSpec)
            }
            PlaybackDataSourceRoute.DIRECT -> {
                windowed = false
                active = direct
                return direct.open(dataSpec)
            }
            PlaybackDataSourceRoute.PLAYBACK_CACHE -> Unit
        }

        val canWindow = cache != null &&
            dataSpec.length == C.LENGTH_UNSET.toLong() &&
            !isWebDavSequentialRead(rawUri)

        if (!canWindow) {
            windowed = false
            active = cached
            val opened = cached.open(dataSpec)
            if (dataSpec.length == C.LENGTH_UNSET.toLong() && opened == C.LENGTH_UNSET.toLong()) {
                val key = dataSpec.key ?: rawUri
                val fromCache = cache?.let {
                    runCatching { ContentMetadata.getContentLength(it.getContentMetadata(key)) }
                        .getOrDefault(C.LENGTH_UNSET.toLong())
                } ?: C.LENGTH_UNSET.toLong()
                val total = resolvePlaybackTotalLength(
                    cachedLength = fromCache,
                    inferredFromWindow = parseTotalLengthFromContentRange(cached.responseHeaders),
                    fallbackLength = {
                        runCatching { contentLengthFallback?.invoke(rawUri) ?: C.LENGTH_UNSET.toLong() }
                            .getOrDefault(C.LENGTH_UNSET.toLong())
                    }
                )
                if (total > 0L) {
                    persistTotalLength(key, total)
                    return (total - dataSpec.position).coerceAtLeast(0L)
                }
            }
            return opened
        }

        windowed = true
        active = cached
        originalSpec = dataSpec
        val key = dataSpec.key ?: rawUri
        cacheKey = key
        currentPos = dataSpec.position
        knownTotalLength = runCatching {
            ContentMetadata.getContentLength(cache!!.getContentMetadata(key))
        }.getOrDefault(C.LENGTH_UNSET.toLong())

        if (knownTotalLength > 0L && currentPos >= knownTotalLength) {
            currentWindowLen = 0L
            windowBytesRead = 0L
            return 0L
        }

        openNextWindow()
        if (knownTotalLength <= 0L && active === cached) {
            val fallback = runCatching { contentLengthFallback?.invoke(rawUri) ?: C.LENGTH_UNSET.toLong() }
                .getOrDefault(C.LENGTH_UNSET.toLong())
            if (fallback > 0L) {
                knownTotalLength = fallback
                if (windowed) {
                    currentWindowLen = minOf(currentWindowLen, (knownTotalLength - currentPos).coerceAtLeast(0L))
                }
                cacheKey?.let { persistTotalLength(it, fallback) }
            }
        }
        return if (knownTotalLength > 0L) {
            (knownTotalLength - currentPos).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    private fun persistTotalLength(key: String, total: Long) {
        val target = cache ?: return
        if (total <= 0L) return
        runCatching {
            val mutations = ContentMetadataMutations()
            ContentMetadataMutations.setContentLength(mutations, total)
            target.applyContentMetadataMutations(key, mutations)
        }
    }

    private fun openNextWindow(): Boolean {
        val baseSpec = originalSpec ?: return false
        if (knownTotalLength > 0L && currentPos >= knownTotalLength) return false
        val localDownload = downloadedFileResolver(baseSpec.uri.toString())
        if (localDownload != null) {
            windowed = false
            active = direct
            val localSpec = baseSpec.buildUpon()
                .setUri(Uri.fromFile(localDownload))
                .setPosition(currentPos)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()
            direct.open(localSpec)
            return true
        }
        // 若上一窗口发现该服务端忽略 Range 返回 HTTP 200，立即停止继续分窗，
        // 退回单次开放式读取，避免后续每 2MB 都从头丢弃造成 O(N^2) 流量与超时
        if (isWebDavSequentialRead(baseSpec.uri.toString())) {
            windowed = false
            val openSpec = baseSpec.buildUpon()
                .setPosition(currentPos)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()
            cached.open(openSpec)
            return true
        }
        val windowLen = if (knownTotalLength > 0L) {
            minOf(PLAYBACK_CACHE_WINDOW_BYTES, knownTotalLength - currentPos)
        } else {
            PLAYBACK_CACHE_WINDOW_BYTES
        }
        if (windowLen <= 0L) return false

        val windowSpec = baseSpec.buildUpon()
            .setPosition(currentPos)
            .setLength(windowLen)
            .build()
        val openedLen = cached.open(windowSpec)
        currentWindowLen = if (openedLen > 0L) minOf(openedLen, windowLen) else windowLen
        windowBytesRead = 0L

        if (knownTotalLength <= 0L) {
            val inferred = inferTotalLengthFromOpen(
                responseHeaders = cached.responseHeaders,
                currentPos = currentPos,
                requestedWindowLen = windowLen,
                openedLen = openedLen
            )
            if (inferred > 0L) {
                knownTotalLength = inferred
                cacheKey?.let { persistTotalLength(it, inferred) }
            }
        }
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!windowed) {
            return active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }
        if (length == 0) return 0
        if (knownTotalLength > 0L && currentPos >= knownTotalLength) {
            return C.RESULT_END_OF_INPUT
        }
        while (true) {
            val n = cached.read(buffer, offset, length)
            if (n > 0) {
                currentPos += n
                windowBytesRead += n
                return n
            }
            // 当前窗口读完，立刻关闭释放该 2MB 窗口的缓存锁
            runCatching { cached.close() }
            if (knownTotalLength > 0L && currentPos >= knownTotalLength) {
                return C.RESULT_END_OF_INPUT
            }
            if (windowBytesRead < currentWindowLen) {
                // 下层在窗口末尾之前已自然 EOF
                return C.RESULT_END_OF_INPUT
            }
            if (!openNextWindow()) {
                return C.RESULT_END_OF_INPUT
            }
        }
    }

    override fun getUri(): Uri? = active?.uri ?: originalSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        active?.responseHeaders ?: emptyMap()

    override fun close() {
        val current = active
        active = null
        windowed = false
        originalSpec = null
        cacheKey = null
        currentPos = 0L
        knownTotalLength = C.LENGTH_UNSET.toLong()
        currentWindowLen = 0L
        windowBytesRead = 0L
        current?.close()
    }
}
