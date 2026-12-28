package yos.music.player.data.remote

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import yos.music.player.data.libraries.MusicLibrary
import kotlin.coroutines.coroutineContext
import yos.music.player.data.libraries.YosMediaItem

/**
 * 远程文件夹扫描状态
 */
data class ScanProgress(
    val serverId: String = "",
    val total: Int = 0,
    val completed: Int = 0,
    val currentFile: String = "",
    val isScanning: Boolean = false
)

object RemoteMetadataScanner {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class Scan {
        lateinit var job: Job
        val removed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        var progress = ScanProgress()
    }

    // Registry mutations and the currently displayed server change atomically.
    // Do not hold this lock during I/O or calls into MusicLibrary.
    private val scans = mutableMapOf<String, Scan>()

    private val _scanProgress = MutableStateFlow(ScanProgress())
    val scanProgress: StateFlow<ScanProgress> = _scanProgress

    /**
     * 阶段一：快速列举远程目录中的音频文件。
     * 返回带基本文件信息的 YosMediaItem 列表（tagScanStatus = PENDING）。
     */
    internal fun resourceKey(config: ServerConfig, file: RemoteFile): String =
        "${RemoteUri.schemeFor(config.type)}://${config.id}/${file.path.trimStart('/')}"

    fun fromFiles(files: List<RemoteFile>, serverConfig: ServerConfig): List<YosMediaItem> {
        val scheme = RemoteUri.schemeFor(serverConfig.type)
        val now = System.currentTimeMillis()
        return files.map { rf ->
            val uri = Uri.parse(resourceKey(serverConfig, rf))
            val title = rf.name.substringBeforeLast('.')
            val mimeType = inferMimeType(rf.name)

            YosMediaItem(
                uri = uri,
                mediaId = "$scheme:${serverConfig.id}:${rf.path}",
                mimeType = mimeType,
                title = title,
                album = null,
                artists = null,
                thumb = null,
                duration = 0L,
                modifiedDate = rf.modifiedDate,
                trackNumber = null,
                discNumber = null,
                genre = null,
                recordingDay = null,
                recordingMonth = null,
                recordingYear = null,
                releaseYear = null,
                artistId = null,
                albumId = null,
                genreId = null,
                author = null,
                addDate = now,
                writer = null,
                compilation = null,
                composer = null,
                albumArtists = null,
                cdTrackNumber = null,
                serverId = serverConfig.id,
                tagScanStatus = "PENDING",
                fileSize = rf.size
            )
        }
    }

    /**
     * 阶段二：后台逐首读取远程文件头部，提取 duration 并更新 YosMediaItem。
     * 同时在服务器上更新 MusicLibrary 的 songs/folders。
     */
    fun startBackgroundScan(
        items: List<YosMediaItem>,
        serverId: String,
        forceRescan: Boolean = false
    ) {
        val scan = Scan()
        scan.job = scope.launch(start = CoroutineStart.LAZY) {
            val pending = items.filter {
                it.tagScanStatus == "PENDING" || RemoteRetryManager.isRecoverable(it.tagScanStatus)
            }
            val completeRetry = if (forceRescan) {
                items.filter { it.tagScanStatus == "COMPLETE" || it.tagScanStatus == null }
            } else emptyList()
            val toProcess = (pending + completeRetry).distinctBy { it.uri?.toString() }
            val batch = ArrayList<YosMediaItem>(32)
            var lastWrite = android.os.SystemClock.elapsedRealtime()
            fun publish() {
                if (batch.isEmpty()) return
                if (scan.removed.isNotEmpty()) batch.removeAll { it.uri?.toString() in scan.removed }
                MusicLibrary.updateSongsInFullList(batch)
                batch.clear()
                lastWrite = android.os.SystemClock.elapsedRealtime()
            }
            try {
                if (toProcess.isEmpty()) return@launch
                for ((i, item) in toProcess.withIndex()) {
                    coroutineContext.ensureActive()
                    val path = item.uri?.path ?: continue
                    val uri = item.uri.toString()
                    if (uri in scan.removed) continue
                    synchronized(scans) {
                        if (scans[serverId] !== scan) return@launch
                        scan.progress = ScanProgress(serverId, toProcess.size, i, item.title ?: path, true)
                        _scanProgress.value = scan.progress
                    }

                    try {
                        val result = RemoteTagExtractor.extract(serverId, path, uri)
                        coroutineContext.ensureActive()
                        if (uri in scan.removed) continue
                        val duration = result.duration ?: item.duration
                        val bitrate = yos.music.player.code.AudioMetadataUtils.reliableBitrateKbps(
                            result.bitrate ?: item.bitrate,
                            item.fileSize,
                            duration.takeIf { it > 0L }
                        )
                        val updated = item.copy(
                            duration = result.duration ?: item.duration,
                            title = result.title ?: item.title,
                            artists = result.artist ?: item.artists,
                            albumArtists = result.albumArtist ?: item.albumArtists,
                            album = result.album ?: item.album,
                            genre = result.genre ?: item.genre,
                            releaseYear = result.year ?: item.releaseYear,
                            recordingYear = result.year ?: item.recordingYear,
                            trackNumber = result.trackNumber ?: item.trackNumber,
                            discNumber = result.discNumber ?: item.discNumber,
                            composer = result.composer ?: item.composer,
                            thumb = result.coverUri ?: item.thumb,
                            bitrate = bitrate ?: result.bitrate ?: item.bitrate,
                            sampleRate = result.sampleRate ?: item.sampleRate,
                            channels = result.channels ?: item.channels,
                            tagScanStatus = "COMPLETE"
                        )
                        RemoteTagDatabase.put(uri, CachedTags(
                            uri = uri,
                            title = updated.title,
                            artist = updated.artists,
                            album = updated.album,
                            albumArtist = updated.albumArtists,
                            genre = updated.genre,
                            year = updated.releaseYear ?: updated.recordingYear,
                            duration = if (updated.duration > 0) updated.duration else null,
                            trackNumber = updated.trackNumber,
                            discNumber = updated.discNumber,
                            composer = updated.composer,
                            coverPath = result.coverUri?.toString(),
                            lyrics = result.lyrics,
                            bitrate = updated.bitrate,
                            sampleRate = result.sampleRate,
                            channels = result.channels,
                            fileSize = updated.fileSize
                        ))
                        RemoteRetryManager.onBackgroundScanSuccess(uri)
                        batch.add(updated)
                        yos.music.player.code.MediaController.onTrackScanned(uri, result)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        coroutineContext.ensureActive()
                        if (uri in scan.removed) continue
                        val failCount = RemoteRetryManager.onBackgroundScanFailed(uri, serverId, path)
                        val newStatus = if (failCount >= RemoteRetryManager.MAX_BACKGROUND_RETRIES) "FAILED"
                            else RemoteRetryManager.encodeFailStatus(failCount)
                        val failed = item.copy(tagScanStatus = newStatus)
                        batch.add(failed)
                    }
                    if (batch.size >= 32 || android.os.SystemClock.elapsedRealtime() - lastWrite >= 750L) publish()
                }
                publish()
            } finally {
                synchronized(scans) {
                    if (scans[serverId] === scan) removeScan(serverId)
                }
            }
        }
        val previous = synchronized(scans) { scans.put(serverId, scan) }
        previous?.job?.cancel()
        scan.job.start()
    }

    private fun removeScan(serverId: String): Scan? {
        val removed = scans.remove(serverId)
        if (_scanProgress.value.serverId == serverId) {
            _scanProgress.value = scans.values.lastOrNull()?.progress ?: ScanProgress()
        }
        return removed
    }

    fun cancelScanForUris(serverId: String, uris: Collection<String>) {
        if (uris.isEmpty()) return
        // Detaching one folder should not abandon the other folders on this server.
        synchronized(scans) { scans[serverId] }?.removed?.addAll(uris)
    }

    fun cancelScanForServer(serverId: String) {
        synchronized(scans) { removeScan(serverId) }?.job?.cancel()
    }

    // --- Helpers ---

    fun inferMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            "wma" -> "audio/x-ms-wma"
            "opus" -> "audio/opus"
            "ape" -> "audio/ape"
            "aiff" -> "audio/aiff"
            else -> "audio/*"
        }
    }

}
