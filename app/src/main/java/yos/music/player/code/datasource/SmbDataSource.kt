package yos.music.player.code.datasource

import android.net.Uri
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteUri
import yos.music.player.data.remote.ServerConfig
import yos.music.player.data.remote.SmbTransport
import java.io.IOException

/**
 * SMB 播放 DataSource。统一走 SmbRandomAccessFile：open 时按 dataSpec.position
 * seek，后续顺序读由 jcifs-ng 内部分块请求完成。会话与连接池复用 SmbTransport
 * 缓存的 CIFSContext，因此每次 open 的开销只剩一次文件打开。
 */
class SmbDataSource(
    private val serverConfig: ServerConfig,
    private val remotePath: String
) : BaseDataSource(true) {

    private var smbFile: jcifs.smb.SmbFile? = null
    private var randomAccessFile: jcifs.smb.SmbRandomAccessFile? = null
    private var bytesRemaining: Long = 0
    private var openedUri: Uri? = null
    private var responseHeadersMap: Map<String, List<String>> = emptyMap()

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        close()
        val serverId = serverConfig.id
        val context = RemoteServerManager.getOrCreateSmbContext(serverId)
            ?: throw IOException("SMB session not initialized for server $serverId")

        val cleanPath = remotePath.trimStart('/')
        val url = SmbTransport.buildUrlFor(serverConfig, cleanPath)
        val file = try {
            jcifs.smb.SmbFile(url, context)
        } catch (e: java.net.MalformedURLException) {
            throw IOException("Invalid SMB URL for $remotePath", e)
        }
        smbFile = file

        try {
            val fileLength = try {
                file.length()
            } catch (e: jcifs.smb.SmbException) {
                throw IOException("SMB open failed for $remotePath", e)
            }
            if (fileLength <= 0) {
                throw IOException("SMB file is empty or missing: $remotePath")
            }

            val raf = try {
                jcifs.smb.SmbRandomAccessFile(file, "r")
            } catch (e: jcifs.smb.SmbException) {
                throw IOException("SMB open failed for $remotePath", e)
            }
            randomAccessFile = raf
            if (dataSpec.position > 0) {
                raf.seek(dataSpec.position)
            }

            bytesRemaining = if (dataSpec.length != -1L) {
                minOf(dataSpec.length, (fileLength - dataSpec.position).coerceAtLeast(0L))
            } else {
                (fileLength - dataSpec.position).coerceAtLeast(0L)
            }

            val rangeEnd = (dataSpec.position + bytesRemaining - 1).coerceAtLeast(dataSpec.position)
            responseHeadersMap = mapOf("Content-Range" to listOf("bytes ${dataSpec.position}-$rangeEnd/$fileLength"))
            openedUri = Uri.parse(RemoteUri.buildUri(serverId, remotePath, yos.music.player.data.remote.ServerType.SMB))
            return bytesRemaining
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (bytesRemaining <= 0) return C.RESULT_END_OF_INPUT
        val bytesToRead = minOf(
            length.toLong(),
            bytesRemaining,
            (buffer.size - offset).toLong().coerceAtLeast(0)
        ).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val raf = randomAccessFile ?: return C.RESULT_END_OF_INPUT
        val bytesRead = try {
            raf.read(buffer, offset, bytesToRead)
        } catch (e: jcifs.smb.SmbException) {
            throw IOException("SMB read failed for $remotePath", e)
        }
        if (bytesRead == -1) {
            if (bytesRemaining > 0L) {
                throw java.io.EOFException("SMB stream truncated for $remotePath with $bytesRemaining bytes remaining")
            }
            return C.RESULT_END_OF_INPUT
        }
        if (bytesRead > 0) bytesRemaining -= bytesRead
        return bytesRead
    }

    override fun getUri(): Uri? = openedUri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeadersMap

    override fun close() {
        try { randomAccessFile?.close() } catch (_: Exception) {}
        try { smbFile?.close() } catch (_: Exception) {}
        randomAccessFile = null
        smbFile = null
        responseHeadersMap = emptyMap()
        bytesRemaining = 0
    }

    private object C {
        const val RESULT_END_OF_INPUT = -1
    }
}
