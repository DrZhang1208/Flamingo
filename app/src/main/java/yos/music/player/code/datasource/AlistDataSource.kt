package yos.music.player.code.datasource

import android.net.Uri
import androidx.media3.common.C as Media3C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import okhttp3.Response
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.ServerConfig
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

class AlistDataSource(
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
        close()
        if (dataSpec.length == 0L) {
            openedUri = dataSpec.uri
            bytesRemaining = 0L
            return 0L
        }
        val rangeStart = dataSpec.position
        val rangeEnd = if (dataSpec.length != Media3C.LENGTH_UNSET.toLong()) {
            (rangeStart + dataSpec.length - 1).toString()
        } else ""
        val resp = RemoteServerManager.openAlistPlaybackResponse(
            serverId = serverConfig.id,
            remotePath = remotePath,
            fileUri = dataSpec.uri.toString(),
            range = "bytes=$rangeStart-$rangeEnd"
        )
        val body = resp.body ?: run {
            resp.close()
            throw IOException("Empty response body")
        }
        response = resp
        responseHeadersMap = resp.headers.toMultimap()
        val stream = body.byteStream()
        val contentLength = body.contentLength().takeIf { it >= 0L }
            ?: resp.header("Content-Length")?.trim()?.toLongOrNull()
            ?: -1L

        try {
            if (resp.code == 200 && rangeStart > 0) {
                var toSkip = rangeStart
                val discard = ByteArray(8192)
                while (toSkip > 0) {
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedIOException("AList skip interrupted")
                    }
                    val n = stream.read(discard, 0, minOf(toSkip, discard.size.toLong()).toInt())
                    if (n < 0) {
                        throw EOFException("AList stream ended while skipping to offset $rangeStart")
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

        val totalLength = parseTotalLengthFromContentRange(responseHeadersMap).takeIf { it > 0L }
            ?: if (resp.code == 200 && contentLength > 0L) contentLength else 0L
        val resolvedTotal = if (totalLength > 0L) totalLength else {
            runCatching { RemoteServerManager.getFileSize(serverConfig.id, remotePath) }.getOrDefault(0L)
        }
        if (bytesRemaining == Media3C.LENGTH_UNSET.toLong() && resolvedTotal > 0L) {
            val available = (resolvedTotal - rangeStart).coerceAtLeast(0L)
            bytesRemaining = if (dataSpec.length != Media3C.LENGTH_UNSET.toLong()) {
                minOf(available, dataSpec.length)
            } else {
                available
            }
        }
        if (resolvedTotal > 0L) {
            responseHeadersMap = withSynthesizedContentRange(
                responseHeadersMap, rangeStart, bytesRemaining, resolvedTotal
            )
        }
        inputStream = stream
        openedUri = dataSpec.uri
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
            if (bytesRemaining != Media3C.LENGTH_UNSET.toLong() && bytesRemaining > 0L) {
                throw EOFException("AList stream truncated with $bytesRemaining bytes remaining")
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
}
