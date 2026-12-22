package yos.music.player.data.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

interface DownloadTransferBackend {
    fun tryMaterializeFromPlaybackCache(uri: String, destination: File): Boolean

    suspend fun downloadRemoteFile(
        serverId: String,
        remotePath: String,
        destination: File,
        isCancelled: () -> Boolean,
        onProgress: (downloaded: Long, total: Long) -> Unit
    )

    suspend fun hydrateOfflineAssets(
        record: DownloadRecord,
        audioFile: File,
        coversDir: File,
        lyricsDir: File
    ): HydratedOfflineAssets

    fun isWifiOrUnmeteredConnected(): Boolean

    fun onDownloadCompleted(record: DownloadRecord)

    fun onActiveCountChanged(
        activeCount: Int,
        currentTitle: String?,
        completedInBatch: Int,
        totalInBatch: Int,
        progressPct: Int
    )
}

class DownloadEngine(
    val repository: DownloadRepository,
    private val backend: DownloadTransferBackend,
    private val wifiOnlyProvider: () -> Boolean,
    private val scope: CoroutineScope,
    private val maxConcurrent: Int = 2,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val progressThrottleMs: Long = 250L
) {
    private enum class CancelReason {
        PAUSED,
        CANCELLED,
        WIFI_WAIT
    }

    private class ActiveTask(
        val token: Long,
        @Volatile var job: Job? = null,
        @Volatile var cancelReason: CancelReason? = null
    )

    private val schedulerMutex = Mutex()
    private val nextTaskToken = AtomicLong(1L)
    private val activeTasks = ConcurrentHashMap<String, ActiveTask>()
    private val batchCompletedCount = AtomicInteger(0)
    private val batchTotalCount = AtomicInteger(0)

    val records: StateFlow<Map<String, DownloadRecord>> get() = repository.records
    val pendingTasks: StateFlow<List<DownloadRecord>> get() = repository.pendingTasks
    val completedUris: StateFlow<Set<String>> get() = repository.completedUris
    val summary: StateFlow<DownloadSummary> get() = repository.summary

    fun enqueue(item: DownloadRequestItem): EnqueueOutcome {
        val outcome = enqueueInternal(item)
        if (outcome == EnqueueOutcome.ENQUEUED) {
            scheduleWorkersAsync()
        }
        return outcome
    }

    fun enqueueBatch(items: List<DownloadRequestItem>): BatchEnqueueResult {
        var enqueued = 0
        var activeAdded = 0
        var alreadyDownloaded = 0
        var alreadyQueued = 0
        var skippedLocal = 0
        var pausedForWifi = false
        val waitForWifi = wifiOnlyProvider() && !backend.isWifiOrUnmeteredConnected()
        val seenUris = HashSet<String>(items.size * 2)
        val toInsert = ArrayList<DownloadRecord>(items.size)
        val nowMs = clockMs()
        for (item in items) {
            if (item.serverId.isBlank() || item.remotePath.isBlank()) {
                skippedLocal++
                continue
            }
            if (!seenUris.add(item.uri)) {
                alreadyQueued++
                continue
            }
            val existing = repository.getRecord(item.uri)
            if (existing != null) {
                if (existing.isCompleted && repository.getCompletedFile(item.uri) != null) {
                    alreadyDownloaded++
                    continue
                }
                if (existing.isActive) {
                    alreadyQueued++
                    continue
                }
            }
            toInsert.add(buildQueuedRecord(item, waitForWifi, nowMs))
            enqueued++
            if (waitForWifi) {
                pausedForWifi = true
            } else {
                activeAdded++
            }
        }
        if (toInsert.isNotEmpty()) {
            repository.upsertAll(toInsert, persist = true)
            if (activeAdded > 0) {
                batchTotalCount.addAndGet(activeAdded)
                notifyActiveState(toInsert.firstOrNull { it.status == DownloadStatus.QUEUED }?.title, 0f)
                scheduleWorkersAsync()
            }
        }
        return BatchEnqueueResult(
            enqueuedCount = enqueued,
            alreadyDownloadedCount = alreadyDownloaded,
            alreadyQueuedCount = alreadyQueued,
            skippedLocalCount = skippedLocal,
            pausedForWifiOnly = pausedForWifi
        )
    }

    private fun buildQueuedRecord(
        item: DownloadRequestItem,
        waitForWifi: Boolean,
        createdAtMs: Long
    ): DownloadRecord {
        val fileName = DownloadFileNaming.audioFileName(item.uri, item.remotePath, item.mimeType)
        return DownloadRecord(
            uri = item.uri,
            serverId = item.serverId,
            remotePath = item.remotePath,
            title = item.title,
            artists = item.artists,
            album = item.album,
            albumArtists = item.albumArtists,
            genre = item.genre,
            composer = item.composer,
            duration = item.duration,
            releaseYear = item.releaseYear,
            trackNumber = item.trackNumber,
            discNumber = item.discNumber,
            mimeType = item.mimeType,
            fileName = fileName,
            coverThumbUri = item.coverThumbUri,
            totalBytes = item.fileSize.coerceAtLeast(0L),
            downloadedBytes = 0L,
            status = if (waitForWifi) DownloadStatus.PAUSED else DownloadStatus.QUEUED,
            errorMessage = if (waitForWifi) WIFI_WAIT_REASON else null,
            createdAtMs = createdAtMs,
            bitrate = item.bitrate,
            sampleRate = item.sampleRate,
            channels = item.channels
        )
    }

    private fun enqueueInternal(item: DownloadRequestItem): EnqueueOutcome {
        if (item.serverId.isBlank() || item.remotePath.isBlank()) {
            return EnqueueOutcome.SKIPPED_LOCAL
        }
        val existing = repository.getRecord(item.uri)
        if (existing != null) {
            if (existing.isCompleted && repository.getCompletedFile(item.uri) != null) {
                return EnqueueOutcome.ALREADY_DOWNLOADED
            }
            if (existing.isActive) {
                return EnqueueOutcome.ALREADY_QUEUED
            }
        }

        val waitForWifi = wifiOnlyProvider() && !backend.isWifiOrUnmeteredConnected()
        val record = buildQueuedRecord(item, waitForWifi, clockMs())
        repository.upsert(record, persist = true)
        if (!waitForWifi) {
            batchTotalCount.incrementAndGet()
            notifyActiveState(record.title, record.progressFraction)
            return EnqueueOutcome.ENQUEUED
        }
        return EnqueueOutcome.PAUSED_FOR_WIFI
    }

    fun pause(uri: String) {
        val record = repository.getRecord(uri) ?: return
        if (!record.isActive) return
        val task = activeTasks.remove(uri)
        if (task != null) {
            task.cancelReason = CancelReason.PAUSED
            task.job?.cancel()
        }
        repository.upsert(
            record.copy(
                status = DownloadStatus.PAUSED,
                downloadedBytes = 0L,
                errorMessage = null
            ),
            persist = true
        )
        runCatching { repository.partFileFor(record).delete() }
        notifyActiveState(null, 0f)
        scheduleWorkersAsync()
    }

    fun pauseAll() {
        val actives = repository.getAllRecords().filter { it.isActive }
        if (actives.isEmpty()) return
        val updated = ArrayList<DownloadRecord>(actives.size)
        for (record in actives) {
            val task = activeTasks.remove(record.uri)
            if (task != null) {
                task.cancelReason = CancelReason.PAUSED
                task.job?.cancel()
            }
            updated.add(
                record.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = 0L,
                    errorMessage = null
                )
            )
        }
        repository.upsertAll(updated, persist = true)
        scope.launch {
            for (record in actives) {
                runCatching { repository.partFileFor(record).delete() }
            }
        }
        notifyActiveState(null, 0f)
    }

    fun resume(uri: String) {
        val record = repository.getRecord(uri) ?: return
        if (record.status != DownloadStatus.PAUSED && record.status != DownloadStatus.FAILED) return
        if (wifiOnlyProvider() && !backend.isWifiOrUnmeteredConnected()) {
            repository.upsert(
                record.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = 0L,
                    errorMessage = WIFI_WAIT_REASON
                ),
                persist = true
            )
            return
        }
        repository.upsert(
            record.copy(
                status = DownloadStatus.QUEUED,
                downloadedBytes = 0L,
                errorMessage = null
            ),
            persist = true
        )
        batchTotalCount.incrementAndGet()
        notifyActiveState(record.title, 0f)
        scheduleWorkersAsync()
    }

    fun retry(uri: String) = resume(uri)

    fun resumeAll() {
        val candidates = repository.getAllRecords()
            .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
        if (candidates.isEmpty()) return
        val waitForWifi = wifiOnlyProvider() && !backend.isWifiOrUnmeteredConnected()
        val updated = candidates.map { record ->
            if (waitForWifi) {
                record.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = 0L,
                    errorMessage = WIFI_WAIT_REASON
                )
            } else {
                record.copy(
                    status = DownloadStatus.QUEUED,
                    downloadedBytes = 0L,
                    errorMessage = null
                )
            }
        }
        repository.upsertAll(updated, persist = true)
        if (!waitForWifi) {
            batchTotalCount.addAndGet(updated.size)
            notifyActiveState(candidates.firstOrNull()?.title, 0f)
            scheduleWorkersAsync()
        }
    }

    fun retryAllFailed() {
        val failed = repository.getAllRecords().filter { it.status == DownloadStatus.FAILED }
        if (failed.isEmpty()) return
        val waitForWifi = wifiOnlyProvider() && !backend.isWifiOrUnmeteredConnected()
        val updated = failed.map { record ->
            if (waitForWifi) {
                record.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = 0L,
                    errorMessage = WIFI_WAIT_REASON
                )
            } else {
                record.copy(
                    status = DownloadStatus.QUEUED,
                    downloadedBytes = 0L,
                    errorMessage = null
                )
            }
        }
        repository.upsertAll(updated, persist = true)
        if (!waitForWifi) {
            batchTotalCount.addAndGet(updated.size)
            notifyActiveState(failed.firstOrNull()?.title, 0f)
            scheduleWorkersAsync()
        }
    }

    fun cancel(uri: String) {
        val record = repository.getRecord(uri) ?: return
        if (record.isCompleted) return
        val task = activeTasks.remove(uri)
        if (task != null) {
            task.cancelReason = CancelReason.CANCELLED
            task.job?.cancel()
        }
        repository.remove(uri)
        repository.deleteAssetFiles(record)
        notifyActiveState(null, 0f)
        scheduleWorkersAsync()
    }

    fun cancelAllActive() {
        val pending = repository.getAllRecords().filter { !it.isCompleted }
        if (pending.isEmpty()) return
        for (record in pending) {
            val task = activeTasks.remove(record.uri)
            if (task != null) {
                task.cancelReason = CancelReason.CANCELLED
                task.job?.cancel()
            }
        }
        val removed = repository.removeAll(pending.map { it.uri })
        if (removed.isNotEmpty()) {
            scope.launch {
                for (record in removed) {
                    repository.deleteAssetFiles(record)
                }
            }
        }
        batchCompletedCount.set(0)
        batchTotalCount.set(0)
        notifyActiveState(null, 0f)
    }

    fun removeDownload(uri: String) {
        val task = activeTasks.remove(uri)
        if (task != null) {
            task.cancelReason = CancelReason.CANCELLED
            task.job?.cancel()
        }
        val removed = repository.remove(uri)
        if (removed != null) {
            repository.deleteAssetFiles(removed)
        }
        notifyActiveState(null, 0f)
        scheduleWorkersAsync()
    }

    fun clearAllDownloads() {
        val all = repository.getAllRecords()
        for (record in all) {
            val task = activeTasks.remove(record.uri)
            if (task != null) {
                task.cancelReason = CancelReason.CANCELLED
                task.job?.cancel()
            }
        }
        val cleared = repository.clearAll()
        if (cleared.isNotEmpty()) {
            scope.launch {
                for (record in cleared) {
                    repository.deleteAssetFiles(record)
                }
            }
        }
        batchCompletedCount.set(0)
        batchTotalCount.set(0)
        notifyActiveState(null, 0f)
    }

    fun onNetworkCapabilitiesChanged(isWifiOrUnmetered: Boolean) {
        if (!wifiOnlyProvider()) return
        if (isWifiOrUnmetered) {
            val waiting = repository.getAllRecords()
                .filter { it.status == DownloadStatus.PAUSED && it.errorMessage == WIFI_WAIT_REASON }
            if (waiting.isNotEmpty()) {
                val updated = waiting.map { record ->
                    record.copy(
                        status = DownloadStatus.QUEUED,
                        downloadedBytes = 0L,
                        errorMessage = null
                    )
                }
                repository.upsertAll(updated, persist = true)
                batchTotalCount.addAndGet(updated.size)
                notifyActiveState(waiting.firstOrNull()?.title, 0f)
                scheduleWorkersAsync()
            }
        } else {
            val actives = repository.getAllRecords().filter { it.isActive }
            if (actives.isNotEmpty()) {
                val updated = ArrayList<DownloadRecord>(actives.size)
                for (record in actives) {
                    val task = activeTasks.remove(record.uri)
                    if (task != null) {
                        task.cancelReason = CancelReason.WIFI_WAIT
                        task.job?.cancel()
                    }
                    updated.add(
                        record.copy(
                            status = DownloadStatus.PAUSED,
                            downloadedBytes = 0L,
                            errorMessage = WIFI_WAIT_REASON
                        )
                    )
                }
                repository.upsertAll(updated, persist = true)
                scope.launch {
                    for (record in actives) {
                        runCatching { repository.partFileFor(record).delete() }
                    }
                }
                notifyActiveState(null, 0f)
            }
        }
    }

    fun onWifiOnlySettingChanged() {
        onNetworkCapabilitiesChanged(backend.isWifiOrUnmeteredConnected())
    }

    private fun scheduleWorkersAsync() {
        scope.launch {
            scheduleWorkers()
        }
    }

    suspend fun scheduleWorkers() {
        schedulerMutex.withLock {
            if (wifiOnlyProvider() && !backend.isWifiOrUnmeteredConnected()) {
                return
            }
            while (activeTasks.size < maxConcurrent) {
                val next = repository.getAllRecords()
                    .filter { it.status == DownloadStatus.QUEUED && !activeTasks.containsKey(it.uri) }
                    .minByOrNull { it.createdAtMs }
                    ?: break

                val starting = next.copy(
                    status = DownloadStatus.DOWNLOADING,
                    downloadedBytes = 0L,
                    errorMessage = null
                )
                val task = ActiveTask(token = nextTaskToken.getAndIncrement())
                activeTasks[next.uri] = task
                repository.upsert(starting, persist = true)
                val job = scope.launch {
                    runTask(starting, task)
                }
                task.job = job
                notifyActiveState(starting.title, starting.progressFraction)
            }
            if (activeTasks.isEmpty() && repository.getAllRecords().none { it.isActive }) {
                val completed = batchCompletedCount.get()
                val total = batchTotalCount.get()
                batchCompletedCount.set(0)
                batchTotalCount.set(0)
                backend.onActiveCountChanged(0, null, completed, total, 0)
            }
        }
    }

    private suspend fun runTask(initial: DownloadRecord, task: ActiveTask) {
        val uri = initial.uri
        val partFile = repository.partFileFor(initial)
        val audioFile = repository.audioFileFor(initial)
        repository.ensureDirs()
        runCatching { partFile.delete() }

        val lastEmitMs = AtomicLong(0L)
        val lastEmitPct = AtomicInteger(-1)
        val isCancelledLambda: () -> Boolean = { task.cancelReason != null }

        try {
            val materialized = runCatching {
                backend.tryMaterializeFromPlaybackCache(uri, partFile) &&
                    partFile.isFile &&
                    partFile.length() > 0L
            }.getOrDefault(false)

            if (!materialized) {
                if (isCancelledLambda()) throw CancellationException("Download cancelled")
                backend.downloadRemoteFile(
                    serverId = initial.serverId,
                    remotePath = initial.remotePath,
                    destination = partFile,
                    isCancelled = isCancelledLambda,
                    onProgress = { downloaded, total ->
                        if (isCancelledLambda()) return@downloadRemoteFile
                        val now = clockMs()
                        val effectiveTotal = if (total > 0L) total else initial.totalBytes
                        val pct = if (effectiveTotal > 0L) {
                            ((downloaded * 100.0) / effectiveTotal).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        val elapsed = now - lastEmitMs.get()
                        val pctDelta = kotlin.math.abs(pct - lastEmitPct.get())
                        if (elapsed >= progressThrottleMs || pctDelta >= 2 || (effectiveTotal > 0L && downloaded >= effectiveTotal)) {
                            lastEmitMs.set(now)
                            lastEmitPct.set(pct)
                            if (activeTasks[uri] === task) {
                                val latest = repository.getRecord(uri) ?: initial
                                if (latest.status == DownloadStatus.DOWNLOADING) {
                                    val updated = latest.copy(
                                        downloadedBytes = downloaded.coerceAtLeast(0L),
                                        totalBytes = effectiveTotal.coerceAtLeast(0L)
                                    )
                                    repository.upsert(updated, persist = false)
                                    notifyActiveState(updated.title, updated.progressFraction)
                                }
                            }
                        }
                    }
                )
            }

            if (isCancelledLambda() || activeTasks[uri] !== task) throw CancellationException("Download cancelled")
            if (!partFile.isFile || partFile.length() <= 0L) {
                throw IOException("下载文件为空")
            }

            if (audioFile.exists()) {
                runCatching { audioFile.delete() }
            }
            if (!partFile.renameTo(audioFile)) {
                partFile.copyTo(audioFile, overwrite = true)
                runCatching { partFile.delete() }
            }

            val finalBytes = audioFile.length()
            val assets = runCatching {
                backend.hydrateOfflineAssets(initial, audioFile, repository.coversDir, repository.lyricsDir)
            }.getOrNull()

            if (isCancelledLambda() || activeTasks[uri] !== task) {
                runCatching { audioFile.delete() }
                assets?.localCoverPath?.let { runCatching { File(it).delete() } }
                assets?.localSidecarLyricPath?.let { runCatching { File(it).delete() } }
                assets?.localTranslationLyricPath?.let { runCatching { File(it).delete() } }
                throw CancellationException("Download cancelled")
            }

            val completed = initial.copy(
                title = assets?.title?.takeIf { it.isNotBlank() } ?: initial.title,
                artists = assets?.artists?.takeIf { it.isNotBlank() } ?: initial.artists,
                album = assets?.album?.takeIf { it.isNotBlank() } ?: initial.album,
                albumArtists = assets?.albumArtists?.takeIf { it.isNotBlank() } ?: initial.albumArtists,
                genre = assets?.genre?.takeIf { it.isNotBlank() } ?: initial.genre,
                composer = assets?.composer?.takeIf { it.isNotBlank() } ?: initial.composer,
                releaseYear = assets?.releaseYear ?: initial.releaseYear,
                trackNumber = assets?.trackNumber ?: initial.trackNumber,
                discNumber = assets?.discNumber ?: initial.discNumber,
                duration = assets?.duration?.takeIf { it > 0L } ?: initial.duration,
                bitrate = assets?.bitrate ?: initial.bitrate,
                sampleRate = assets?.sampleRate ?: initial.sampleRate,
                channels = assets?.channels ?: initial.channels,
                localAudioPath = audioFile.absolutePath,
                localCoverPath = assets?.localCoverPath,
                localSidecarLyricPath = assets?.localSidecarLyricPath,
                localTranslationLyricPath = assets?.localTranslationLyricPath,
                coverThumbUri = assets?.localCoverPath?.let { "file://$it" } ?: initial.coverThumbUri,
                totalBytes = finalBytes,
                downloadedBytes = finalBytes,
                status = DownloadStatus.COMPLETED,
                errorMessage = null,
                completedAtMs = clockMs()
            )
            repository.upsert(completed, persist = true)
            batchCompletedCount.incrementAndGet()
            runCatching { backend.onDownloadCompleted(completed) }
        } catch (_: CancellationException) {
            runCatching { partFile.delete() }
            // Only the active owner may update state; if another attempt replaced us, leave it untouched.
            if (task.cancelReason != null) {
                // State was already updated synchronously by pause()/cancel()/onNetworkCapabilitiesChanged().
            } else if (activeTasks[uri] === task) {
                val current = repository.getRecord(uri) ?: initial
                if (!current.isCompleted) {
                    repository.upsert(
                        current.copy(
                            status = DownloadStatus.PAUSED,
                            downloadedBytes = 0L,
                            errorMessage = null
                        ),
                        persist = true
                    )
                }
            }
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            if (task.cancelReason == null && activeTasks[uri] === task) {
                val current = repository.getRecord(uri) ?: initial
                repository.upsert(
                    current.copy(
                        status = DownloadStatus.FAILED,
                        downloadedBytes = 0L,
                        errorMessage = t.message?.takeIf { it.isNotBlank() } ?: "下载失败"
                    ),
                    persist = true
                )
            }
        } finally {
            activeTasks.remove(uri, task)
            scheduleWorkers()
        }
    }

    private fun notifyActiveState(currentTitle: String?, currentProgress: Float) {
        val all = repository.getAllRecords()
        val activeCount = all.count { it.isActive }
        val activeDownload = all.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
        val title = currentTitle ?: activeDownload?.title
        val pct = ((activeDownload?.progressFraction ?: currentProgress) * 100f).toInt().coerceIn(0, 100)
        backend.onActiveCountChanged(
            activeCount = activeCount,
            currentTitle = title,
            completedInBatch = batchCompletedCount.get(),
            totalInBatch = batchTotalCount.get(),
            progressPct = pct
        )
    }
}
