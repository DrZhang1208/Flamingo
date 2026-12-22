package yos.music.player.code

import android.content.Context
import android.media.MediaScannerConnection
import android.widget.Toast
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.CachedTags
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteUri

/**
 * 元信息与内嵌歌词编辑的统一控制器：
 * 1. [prepareForEdit] 负责准备本地可读写文件（远程优先复用已完整缓存，否则独立下载并回报精确进度），
 *    并从真实音频文件读出全量标签、内嵌歌词、封面与技术参数；
 * 2. [saveEdit] 执行副本安全写入 + 回读校验 + 原子替换，实时刷新曲库/播放页/歌词，
 *    远程文件则在后台队列上传覆盖并清理旧缓存。
 */
object AudioMetadataEditController {

    private enum class SessionState { IDLE, SAVING, UPLOADING, RELEASED }

    data class PreparedEditSession(
        val music: YosMediaItem,
        val uri: String,
        val isRemote: Boolean,
        val source: EditableAudioSource,
        val prepared: PreparedAudioFile,
        val metadata: AudioTagEditor.LoadedAudioMetadata
    ) {
        private val state = java.util.concurrent.atomic.AtomicReference(SessionState.IDLE)
        @Volatile private var releasePendingAfterSave = false

        internal fun beginSave(): Boolean = state.compareAndSet(SessionState.IDLE, SessionState.SAVING)

        internal fun markHandedOffToUpload() {
            state.set(SessionState.UPLOADING)
        }

        internal fun finishSaveWithoutUpload() {
            if (releasePendingAfterSave) {
                state.set(SessionState.RELEASED)
                prepared.cleanupIfTemp()
            } else {
                state.compareAndSet(SessionState.SAVING, SessionState.IDLE)
            }
        }

        fun releaseIfNotUploading() {
            while (true) {
                when (state.get()) {
                    SessionState.UPLOADING, SessionState.RELEASED -> return
                    SessionState.SAVING -> {
                        // 正在写盘期间绝不删 workingFile，交由保存结束时清理
                        releasePendingAfterSave = true
                        return
                    }
                    SessionState.IDLE -> {
                        if (state.compareAndSet(SessionState.IDLE, SessionState.RELEASED)) {
                            prepared.cleanupIfTemp()
                            return
                        }
                    }
                }
            }
        }
    }

    // 上传耗时可能达到几分钟（限速服务器 + 大文件），用独立 scope 承载，关闭弹窗不中断上传
    private val uploadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun prepareForEdit(
        context: Context,
        music: YosMediaItem,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): PreparedEditSession = withContext(Dispatchers.IO) {
        val uri = music.uri?.toString() ?: throw IllegalArgumentException("歌曲缺少 URI")
        val isRemote = RemoteUri.parseServerId(uri) != null
        val localFile = if (isRemote) null else music.uri?.path?.let { File(it) }
        val source = EditableAudioSourceFactory.create(uri, localFile)
            ?: throw IllegalArgumentException("无法确定文件来源: $uri")

        if (!AudioTagEditor.isFormatWritable(source.fileName)) {
            val ext = source.fileName.substringAfterLast('.', "").uppercase()
            throw IOException("当前音频格式（$ext）不支持安全写入标签")
        }

        val prepared = source.prepareLocalFile(
            cacheDir = context.cacheDir,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
        try {
            val metadata = AudioTagEditor.readFullMetadata(prepared.file, source.fileName)
            PreparedEditSession(
                music = music,
                uri = uri,
                isRemote = isRemote,
                source = source,
                prepared = prepared,
                metadata = metadata
            )
        } catch (t: Throwable) {
            prepared.cleanupIfTemp()
            throw t
        }
    }

    suspend fun saveEdit(
        context: Context,
        session: PreparedEditSession,
        fields: AudioTagEditor.EditableFields,
        coverAction: AudioTagEditor.CoverAction = AudioTagEditor.CoverAction.Keep
    ) = withContext(Dispatchers.IO) {
        if (!session.beginSave()) return@withContext
        var handedOff = false
        try {
            val workingFile = session.prepared.file
            AudioTagEditor.writeSafely(
                targetFile = workingFile,
                originalRaw = session.metadata.rawProperties,
                fields = fields,
                coverAction = coverAction
            )

            if (session.isRemote) {
                if (OfflineDownloadManager.isDownloaded(session.uri)) {
                    OfflineDownloadManager.syncEditedTrack(session.uri, workingFile, fields, coverAction)
                }
                applyRemoteResult(session.music, session.uri, fields, coverAction)
                session.markHandedOffToUpload()
                handedOff = true
                val appContext = context.applicationContext
                val displayTitle = fields.title?.ifBlank { null }
                    ?: session.music.title
                    ?: session.source.fileName
                uploadScope.launch {
                    try {
                        session.source.commit(appContext, workingFile)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(appContext, "「$displayTitle」已同步到服务器", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(appContext, "「$displayTitle」同步到服务器失败: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        session.prepared.cleanupIfTemp()
                    }
                }
            } else {
                session.source.commit(context, workingFile)
                val targetLocal = (session.source as? LocalAudioSource)?.originalFile ?: workingFile
                applyLocalResult(context, session.music, targetLocal, fields)
            }
        } finally {
            if (!handedOff) session.finishSaveWithoutUpload()
        }
    }

    private suspend fun applyRemoteResult(
        music: YosMediaItem,
        uri: String,
        fields: AudioTagEditor.EditableFields,
        coverAction: AudioTagEditor.CoverAction
    ) {
        val existing = RemoteTagDatabase.get(uri)
        val coverPath = when (coverAction) {
            AudioTagEditor.CoverAction.Keep -> existing?.coverPath
            AudioTagEditor.CoverAction.Clear -> {
                deleteLocalCoverCache(uri)
                null
            }
            is AudioTagEditor.CoverAction.Replace -> {
                writeLocalCoverCache(uri, coverAction.bytes) ?: existing?.coverPath
            }
        }

        RemoteTagDatabase.put(uri, (existing ?: CachedTags(uri = uri)).copy(
            title = fields.title?.ifBlank { null },
            artist = fields.artist?.ifBlank { null },
            album = fields.album?.ifBlank { null },
            albumArtist = fields.albumArtist?.ifBlank { null },
            genre = fields.genre?.ifBlank { null },
            year = fields.year,
            trackNumber = fields.trackNumber,
            discNumber = fields.discNumber,
            composer = fields.composer?.ifBlank { null },
            lyrics = fields.lyrics?.ifBlank { null },
            coverPath = coverPath
        ))

        val updatedThumb = when (coverAction) {
            AudioTagEditor.CoverAction.Keep -> music.thumb
            AudioTagEditor.CoverAction.Clear -> null
            is AudioTagEditor.CoverAction.Replace -> coverPath?.let { android.net.Uri.parse(it) } ?: music.thumb
        }

        val updated = music.copy(
            title = fields.title?.ifBlank { null } ?: music.title,
            artists = fields.artist?.ifBlank { null },
            album = fields.album?.ifBlank { null },
            albumArtists = fields.albumArtist?.ifBlank { null },
            genre = fields.genre?.ifBlank { null },
            composer = fields.composer?.ifBlank { null },
            releaseYear = fields.year,
            recordingYear = fields.year,
            trackNumber = fields.trackNumber,
            discNumber = fields.discNumber,
            thumb = updatedThumb
        )
        MusicLibrary.updateSongInFullList(updated)
        val serverId = RemoteUri.parseServerId(uri)
        val remotePath = RemoteUri.parseRemotePath(uri)
        if (serverId != null && remotePath != null) {
            val folderPath = remotePath.substringBeforeLast('/', "")
            MusicLibrary.updateFolderSongs(serverId, folderPath, updated)
        }
        syncNowPlayingIfCurrent(updated, fields.lyrics, coverChanged = coverAction != AudioTagEditor.CoverAction.Keep)
    }

    private fun writeLocalCoverCache(uri: String, bytes: ByteArray): String? {
        val dir = RemoteTagDatabase.coverDir() ?: return null
        dir.mkdirs()
        val file = File(dir, "${uri.hashCode()}.jpg")
        return runCatching {
            file.writeBytes(bytes)
            android.net.Uri.fromFile(file).toString()
        }.getOrNull()
    }

    private fun deleteLocalCoverCache(uri: String) {
        val dir = RemoteTagDatabase.coverDir() ?: return
        runCatching { File(dir, "${uri.hashCode()}.jpg").delete() }
    }

    private suspend fun applyLocalResult(
        context: Context,
        music: YosMediaItem,
        file: File,
        fields: AudioTagEditor.EditableFields
    ) {
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
        }

        val updated = music.copy(
            title = fields.title?.ifBlank { null } ?: music.title,
            artists = fields.artist?.ifBlank { null },
            album = fields.album?.ifBlank { null },
            albumArtists = fields.albumArtist?.ifBlank { null },
            genre = fields.genre?.ifBlank { null },
            composer = fields.composer?.ifBlank { null },
            releaseYear = fields.year,
            recordingYear = fields.year,
            trackNumber = fields.trackNumber,
            discNumber = fields.discNumber
        )
        MusicLibrary.updateSongInFullList(updated)
        syncNowPlayingIfCurrent(updated, fields.lyrics, coverChanged = false)
    }

    private suspend fun syncNowPlayingIfCurrent(
        updated: YosMediaItem,
        newEmbeddedLyrics: String?,
        coverChanged: Boolean
    ) = withContext(Dispatchers.Main) {
        val cur = MediaController.musicPlaying.value ?: return@withContext
        if (cur.uri != updated.uri) return@withContext
        MediaController.musicPlaying.value = updated
        if (coverChanged) {
            MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(updated.uri?.toString(), updated.thumb)
        }
        val mc = MediaController.mediaControl
        val idx = mc?.currentMediaItemIndex
        if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
            mc.currentMediaItem?.localConfiguration?.uri == updated.uri) {
            mc.replaceMediaItem(idx, updated.toMediaItem())
        }
        // 内嵌歌词变更后，当前正在播这首歌时立即刷新歌词展示
        val trackKey = updated.uri?.toString()
        if (!newEmbeddedLyrics.isNullOrBlank()) {
            LyricsController.submitRawLyrics(
                trackKey = trackKey,
                rawLyrics = newEmbeddedLyrics,
                currentPositionMs = MediaController.mediaControl?.currentPosition?.toInt() ?: 0,
                source = LyricSource.EMBEDDED_TAG
            )
        }
        MediaController.uiRefreshTrigger++
    }
}
