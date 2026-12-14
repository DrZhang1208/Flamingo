package yos.music.player.code.datasource

import android.net.Uri
import androidx.media3.common.C as Media3C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import okhttp3.Request
import okhttp3.Response
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.ServerConfig
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

class WebDavDataSource(
    private val serverConfig: ServerConfig,
    private val remotePath: String
) : BaseDataSource(true) {

    private var response: Response? = null
    private var inputStream: InputStream? = null
    private var bytesRemaining: Long = Media3C.LENGTH_UNSET.toLong()
    private var openedUri: Uri? = null
    private var responseHeadersMap: Map<String, List<String>> = emptyMap()

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        // 防止未 close() 就重入 open() 导致上一个连接泄漏
        close()
        if (dataSpec.length == 0L) {
            openedUri = dataSpec.uri
            bytesRemaining = 0L
            return 0L
        }
        val serverId = serverConfig.id

        val client = RemoteServerManager.getOrCreateWebDavPlaybackClient(serverId)
            ?: throw IOException("WebDAV client not initialized for server $serverId")

        // 对路径中的特殊字符进行编码
        val encodedPath = remotePath.trimStart('/').split('/').joinToString("/") { Uri.encode(it) }
        val url = "${serverConfig.host.trimEnd('/')}/$encodedPath"

        // 始终带 Range 头，哪怕是从第 0 字节开始、长度未知（开放式 bytes=0-）。
        // 换歌从头播放此前走的是不带 Range 的整文件 GET；一部分 WebDAV 服务端/
        // 反代对「无 Range 整文件 GET」和「带 Range 分段 GET」走不同代码路径，
        // 前者会在固定字节数附近被截断，表现为新曲目总在前几秒卡死复位——
        // 带 Range 的请求没有这个问题，统一走这条路径即可避免走到会被截断的分支。
        val rangeStart = dataSpec.position
        val rangeEnd = if (dataSpec.length != Media3C.LENGTH_UNSET.toLong()) (rangeStart + dataSpec.length - 1).toString() else ""
        val request = Request.Builder().url(url)
            .header("Range", "bytes=$rangeStart-$rangeEnd")

        val resp = client.newCall(request.build()).execute()
        // 206 = 服务端支持 Range，按请求返回片段；200 = 服务端忽略 Range 返回整个文件，
        // 两者都算成功——不能像 206-only 校验那样直接拒绝 200，否则这里又会退回整文件 GET 的老问题。
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw IOException("WebDAV request failed: HTTP $code")
        }

        val body = resp.body ?: run {
            resp.close()
            throw IOException("Empty response body")
        }
        response = resp
        responseHeadersMap = resp.headers.toMultimap()
        val stream = body.byteStream()
        val contentLength = body.contentLength()

        try {
            if (resp.code == 200 && (rangeStart > 0 || dataSpec.length != Media3C.LENGTH_UNSET.toLong())) {
                // 标记该服务器忽略 Range，避免后续分窗或后台尾部扫荡反复从头丢弃字节
                rangeUnsupportedServers.add(serverId)
            }
            if (resp.code == 200 && rangeStart > 0) {
                // 服务端忽略了 Range，返回了从 0 开始的整个文件：本地丢弃前 rangeStart 字节
                var toSkip = rangeStart
                val discard = ByteArray(8192)
                while (toSkip > 0) {
                    if (Thread.currentThread().isInterrupted) {
                        throw java.io.InterruptedIOException("WebDAV skip interrupted")
                    }
                    val n = stream.read(discard, 0, minOf(toSkip, discard.size.toLong()).toInt())
                    if (n < 0) {
                        throw EOFException("WebDAV stream ended while skipping to offset $rangeStart")
                    }
                    toSkip -= n
                }
                val available = if (contentLength >= 0L) {
                    (contentLength - rangeStart).coerceAtLeast(0L)
                } else {
                    Media3C.LENGTH_UNSET.toLong()
                }
                bytesRemaining = if (dataSpec.length != Media3C.LENGTH_UNSET.toLong() && available != Media3C.LENGTH_UNSET.toLong()) {
                    minOf(available, dataSpec.length)
                } else if (dataSpec.length != Media3C.LENGTH_UNSET.toLong()) {
                    dataSpec.length
                } else {
                    available
                }
            } else {
                if (resp.code == 206) {
                    rangeUnsupportedServers.remove(serverId)
                }
                val available = if (contentLength >= 0L) {
                    contentLength
                } else {
                    Media3C.LENGTH_UNSET.toLong()
                }
                bytesRemaining = if (dataSpec.length != Media3C.LENGTH_UNSET.toLong() && available != Media3C.LENGTH_UNSET.toLong()) {
                    minOf(available, dataSpec.length)
                } else if (dataSpec.length != Media3C.LENGTH_UNSET.toLong()) {
                    dataSpec.length
                } else {
                    available
                }
            }
        } catch (t: Throwable) {
            close()
            throw t
        }

        inputStream = stream
        openedUri = Uri.parse("webdav://${serverId}/$remotePath")
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return Media3C.RESULT_END_OF_INPUT
        val maxBuf = (buffer.size - offset).coerceAtLeast(0)
        val requested = minOf(length, maxBuf)
        val bytesToRead = if (bytesRemaining == Media3C.LENGTH_UNSET.toLong()) {
            requested
        } else {
            minOf(requested.toLong(), bytesRemaining).toInt()
        }
        val bytesRead = inputStream?.read(buffer, offset, bytesToRead) ?: return Media3C.RESULT_END_OF_INPUT
        if (bytesRead == -1) {
            // 服务端明确声明了剩余长度却提前 EOF，说明网络连接被中断/截断，必须抛异常触发重试
            if (bytesRemaining != Media3C.LENGTH_UNSET.toLong() && bytesRemaining > 0L) {
                throw EOFException("WebDAV stream truncated with $bytesRemaining bytes remaining")
            }
            return Media3C.RESULT_END_OF_INPUT
        }
        if (bytesRemaining != Media3C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= bytesRead
        }
        return bytesRead
    }

    override fun getUri(): Uri? = openedUri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeadersMap

    override fun close() {
        try { inputStream?.close() } catch (_: IOException) {}
        try { response?.close() } catch (_: IOException) {}
        inputStream = null
        response = null
        responseHeadersMap = emptyMap()
        bytesRemaining = Media3C.LENGTH_UNSET.toLong()
    }

    companion object {
        // 使用 Collections.newSetFromMap 兼容 minSdk 23（ConcurrentHashMap.newKeySet 需 API 24+）
        private val rangeUnsupportedServers: MutableSet<String> =
            java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

        fun isRangeUnsupported(serverId: String): Boolean = rangeUnsupportedServers.contains(serverId)
    }
}
