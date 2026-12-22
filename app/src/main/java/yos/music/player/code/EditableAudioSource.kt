package yos.music.player.code

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import yos.music.player.code.utils.player.CacheCompletionUtils
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteUri

/** Android 11+ Scoped Storage 下无直接写权限时，携带系统 MediaStore 授权 IntentSender 交由 UI 拉起弹窗 */
class NeedMediaWritePermissionException(val intentSender: IntentSender) :
    IOException("需要系统授权以修改此本地音频文件")

data class PreparedAudioFile(
    val file: File,
    /** 是否为编辑期创建的临时副本（关闭编辑页或写回/上传完成后需清理） */
    val isTempCopy: Boolean
) {
    fun cleanupIfTemp() {
        if (isTempCopy) runCatching { file.delete() }
    }
}

/**
 * 元信息编辑的统一来源抽象：本地文件与远程文件（WebDAV/SMB）统一产出本地可读写文件，
 * 完全解耦播放器 SimpleCache，不打断正在播放曲目的缓存，也不受播放缓存大小限制。
 */
sealed interface EditableAudioSource {
    val displayUri: String
    val fileName: String

    suspend fun prepareLocalFile(
        cacheDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): PreparedAudioFile

    suspend fun commit(context: Context, editedFile: File)
}

class LocalAudioSource(
    val originalFile: File,
    override val displayUri: String
) : EditableAudioSource {
    override val fileName: String get() = originalFile.name

    override suspend fun prepareLocalFile(
        cacheDir: File,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): PreparedAudioFile {
        if (!originalFile.exists()) throw IOException("本地音频文件不存在: ${originalFile.name}")
        if (!originalFile.canRead()) throw IOException("没有读取该音频文件的权限")
        val len = originalFile.length()
        if (originalFile.canWrite()) {
            onProgress(len, len)
            return PreparedAudioFile(file = originalFile, isTempCopy = false)
        }
        // Android 11+ Scoped Storage 受限目录：先拷贝到私有临时目录编辑，保存时走 MediaStore 授权写回
        val ext = fileName.substringAfterLast('.', "").lowercase().ifBlank { "audio" }
        val editDir = File(cacheDir, "tag_edit").apply { mkdirs() }
        val tempFile = File(editDir, "local_${displayUri.hashCode()}_${System.currentTimeMillis()}.$ext")
        onProgress(0L, len)
        originalFile.copyTo(tempFile, overwrite = true)
        onProgress(len, len)
        return PreparedAudioFile(file = tempFile, isTempCopy = true)
    }

    override suspend fun commit(context: Context, editedFile: File) {
        // 若直接编辑的就是原文件（AudioTagEditor.writeSafely 已原子替换），无需额外回写
        if (editedFile.canonicalPath == originalFile.canonicalPath) return

        // 优先尝试直接覆盖（如果已获得直接写权限）
        if (originalFile.canWrite()) {
            editedFile.copyTo(originalFile, overwrite = true)
            return
        }

        // 通过 MediaStore ContentUri 写回（Android 11+ Scoped Storage 标准路径）
        val contentUri = findMediaStoreAudioUri(context, originalFile)
            ?: throw IOException("无法在系统媒体库中定位此文件，请检查存储权限")

        try {
            val pfd = context.contentResolver.openFileDescriptor(contentUri, "rwt")
                ?: throw IOException("无法打开系统媒体文件写入句柄")
            pfd.use { fd ->
                java.io.FileOutputStream(fd.fileDescriptor).use { out ->
                    editedFile.inputStream().use { input -> input.copyTo(out) }
                    out.fd.sync()
                }
            }
        } catch (se: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val pending = MediaStore.createWriteRequest(context.contentResolver, listOf(contentUri))
                throw NeedMediaWritePermissionException(pending.intentSender)
            }
            throw IOException("没有修改此音频文件的写入权限", se)
        }
    }

    private fun findMediaStoreAudioUri(context: Context, file: File): Uri? {
        val projection = arrayOf(MediaStore.Audio.Media._ID)
        val selection = "${MediaStore.Audio.Media.DATA} = ?"
        val selectionArgs = arrayOf(file.absolutePath)
        return runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                } else null
            }
        }.getOrNull()
    }
}

class RemoteAudioSource(
    private val serverId: String,
    private val remotePath: String,
    override val displayUri: String
) : EditableAudioSource {

    override val fileName: String get() = remotePath.substringAfterLast('/', remotePath)

    override suspend fun prepareLocalFile(
        cacheDir: File,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): PreparedAudioFile {
        val ext = fileName.substringAfterLast('.', "").lowercase().ifBlank { "audio" }
        val editDir = File(cacheDir, "tag_edit").apply { mkdirs() }
        // 保留真实扩展名，确保 TagLib 按容器类型准确解析/写回
        val tempFile = File(editDir, "edit_${displayUri.hashCode()}_${System.currentTimeMillis()}.$ext")

        // 最快路径：若该远程歌曲已离线下载，直接复制本地离线文件，零网络开销
        val localDownload = OfflineDownloadManager.getDownloadedFile(displayUri)
        if (localDownload != null) {
            val len = localDownload.length()
            onProgress(0L, len)
            localDownload.copyTo(tempFile, overwrite = true)
            onProgress(len, len)
            return PreparedAudioFile(file = tempFile, isTempCopy = true)
        }

        // 快路径：若播放缓存刚好已 100% 完整，直接从本地缓存物化，免重复走网络
        val contentLength = YosPlaybackService.cachedContentLength(displayUri)
        val cachedBytes = YosPlaybackService.cachedTotalBytes(displayUri)
        if (CacheCompletionUtils.isFullyCached(contentLength, cachedBytes)) {
            onProgress(0L, contentLength)
            if (YosPlaybackService.materializeCachedFile(displayUri, tempFile) && tempFile.length() > 0L) {
                onProgress(tempFile.length(), tempFile.length())
                return PreparedAudioFile(file = tempFile, isTempCopy = true)
            }
            runCatching { tempFile.delete() }
        }

        // 独立下载路径：先暂停播放器的后台长流缓存，避免抢占同一 WebDAV/SMB 服务器的并发连接上限
        YosPlaybackService.instance?.pauseFullTrackCacheForEdit()
        try {
            RemoteServerManager.downloadFileTo(
                serverId = serverId,
                remotePath = remotePath,
                destination = tempFile,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
            return PreparedAudioFile(file = tempFile, isTempCopy = true)
        } finally {
            YosPlaybackService.instance?.resumeFullTrackCacheAfterEdit()
        }
    }

    override suspend fun commit(context: Context, editedFile: File) {
        val key = "$serverId|$remotePath"
        val mutex = uploadMutexes.getOrPut(key) { Mutex() }
        mutex.withLock {
            val identity = RemoteServerManager.uploadFile(serverId, remotePath, editedFile)
            // 上传成功后更新远端指纹，并失效旧的播放缓存，确保后续播放/再编辑读到新文件
            RemoteTagDatabase.updateIdentity(displayUri, identity)
            YosPlaybackService.removeCachedResources(listOf(displayUri))
        }
    }

    companion object {
        private val uploadMutexes = ConcurrentHashMap<String, Mutex>()
    }
}

object EditableAudioSourceFactory {
    fun create(uri: String, localFile: File?): EditableAudioSource? {
        val serverId = RemoteUri.parseServerId(uri)
        if (serverId != null) {
            // 与 RemoteDataSource 保持一致：优先取 Uri.parse().path（已解码），避免把 %XX 二次编码导致 404
            val decodedPath = runCatching { Uri.parse(uri).path?.trimStart('/') }.getOrNull()
            val remotePath = decodedPath?.takeIf { it.isNotEmpty() } ?: RemoteUri.parseRemotePath(uri) ?: return null
            return RemoteAudioSource(serverId, remotePath, uri)
        }
        return localFile?.let { LocalAudioSource(it, uri) }
    }
}
