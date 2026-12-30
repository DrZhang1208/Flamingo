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

    fun onDownloadsRemoved(removed: List<DownloadRecord>) {}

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
        notifyActiveState(null, 0f)
        scheduleWorkersAsync()
    }

    fun pauseAll() {
        val actives = pendingTasks.value.filter { it.isActive }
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
        val candidates = pendingTasks.value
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
        val failed = pendingTasks.value.filter { it.status == DownloadStatus.FAILED }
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
        val pending = pendingTasks.value
        if (pending.isEmpty()) return
        for (record in pending) {
            val task = activeTasks.remove(record.uri)
            if (task != null) {
                task.cancelReason = CancelReason.CANCELLED
                task.job?.cancel()
            }
        }
        val removed = repository.removeAll(pending.map { it.uri })
        // File names are reused. Finish cleanup on the manager's serial IO dispatcher
        // before a subsequent enqueue command can install a replacement.
        removed.forEach(repository::deleteAssetFiles)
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
            runCatching { backend.onDownloadsRemoved(listOf(removed)) }
        }
        notifyActiveState(null, 0f)
        scheduleWorkersAsync()
    }

    fun clearAllDownloads() {
        for (record in pendingTasks.value) {
            val task = activeTasks.remove(record.uri)
            if (task != null) {
                task.cancelReason = CancelReason.CANCELLED
                task.job?.cancel()
            }
        }
        val removed = repository.clearAll()
        removed.forEach(repository::deleteAssetFiles)
        if (removed.isNotEmpty()) {
            runCatching { backend.onDownloadsRemoved(removed) }
        }
        batchCompletedCount.set(0)
        batchTotalCount.set(0)
        notifyActiveState(null, 0f)
    }

    fun onNetworkCapabilitiesChanged(isWifiOrUnmetered: Boolean) {
        if (!wifiOnlyProvider()) return
        applyNetworkPolicy(isWifiOrUnmetered)
    }

    private fun applyNetworkPolicy(allowDownloads: Boolean) {
        if (allowDownloads) {
            val waiting = pendingTasks.value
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
            val actives = pendingTasks.value.filter { it.isActive }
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
                notifyActiveState(null, 0f)
            }
        }
    }

    fun onWifiOnlySettingChanged() {
        applyNetworkPolicy(!wifiOnlyProvider() || backend.isWifiOrUnmeteredConnected())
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
            while (activeTasks.size < maxConcurrent && activeTasks.size < summary.value.activeCount) {
                // The pending snapshot already orders running and queued tasks before paused/failed ones.
                val nextUri = pendingTasks.value.firstOrNull {
                    it.status == DownloadStatus.QUEUED && !activeTasks.containsKey(it.uri)
                }?.uri ?: break
                val next = repository.getRecord(nextUri) ?: continue
                if (next.status != DownloadStatus.QUEUED) continue

                val starting = next.copy(
                    status = DownloadStatus.DOWNLOADING,
                    downloadedBytes = 0L,
                    errorMessage = null
                )
                val task = ActiveTask(token = nextTaskToken.getAndIncrement())
                activeTasks[next.uri] = task
                // Restart recovery treats queued and running tasks identically. The queued
                // record is already durable, so starting it needs no additional full write.
                if (!repository.updateIfCurrent(next, starting, persist = false)) {
                    activeTasks.remove(next.uri, task)
                    continue
                }
                val job = scope.launch {
                    runTask(starting, task)
                }
                task.job = job
                notifyActiveState(starting.title, starting.progressFraction)
            }
            if (activeTasks.isEmpty() && summary.value.activeCount == 0) {
                val completed = batchCompletedCount.get()
                val total = batchTotalCount.get()
                batchCompletedCount.set(0)
                batchTotalCount.set(0)
                backend.onActiveCountChanged(0, null, completed, total, 0)
            }
        }
    }

    private inline fun updateRunning(
        uri: String,
        task: ActiveTask,
        persist: Boolean,
        update: (DownloadRecord) -> DownloadRecord
    ): DownloadRecord? {
        val record = repository.getRecord(uri) ?: return null
        if (record.status != DownloadStatus.DOWNLOADING || activeTasks[uri] !== task) return null
        val next = update(record)
        return next.takeIf { repository.updateIfCurrent(record, it, persist) }
    }

    private suspend fun runTask(initial: DownloadRecord, task: ActiveTask) {
        val uri = initial.uri
        if (activeTasks[uri] !== task) return
        // Pause + immediate resume can overlap a blocking backend unwinding its old attempt.
        val partFile = File(repository.audioDir, "${initial.fileName}.${task.token}.part")
        val audioFile = repository.audioFileFor(initial)
        repository.ensureDirs()
        runCatching { partFile.delete() }

        val lastEmitMs = AtomicLong(0L)
        val lastEmitPct = AtomicInteger(-1)
        val lastNotificationMs = AtomicLong(-1L)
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
                        val previousPct = lastEmitPct.get()
                        val pctDelta = kotlin.math.abs(pct - previousPct)
                        val reachedEnd = pct == 100 && previousPct < 100
                        if (elapsed >= progressThrottleMs || pctDelta >= 2 || reachedEnd) {
                            lastEmitMs.set(now)
                            lastEmitPct.set(pct)
                            val updated = updateRunning(uri, task, persist = false) {
                                it.copy(
                                    downloadedBytes = downloaded.coerceAtLeast(0L),
                                    totalBytes = effectiveTotal.coerceAtLeast(0L)
                                )
                            }
                            // Keep fine-grained UI progress without rebuilding an Android notification
                            // for every two percent of a fast transfer. State changes notify separately.
                            val last = lastNotificationMs.get()
                            val notify = last < 0L || now < last || now - last >= progressThrottleMs || reachedEnd
                            if (updated != null && notify && pendingTasks.value.firstOrNull()?.uri == uri) {
                                lastNotificationMs.set(now)
                                notifyActiveState(updated.title, updated.progressFraction)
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
            if (updateRunning(uri, task, persist = true) { completed } == null) {
                if (activeTasks[uri] == null && repository.getRecord(uri)?.isCompleted != true) {
                    repository.deleteAssetFiles(completed)
                }
                throw CancellationException("Download cancelled")
            }
            batchCompletedCount.incrementAndGet()
            runCatching { backend.onDownloadCompleted(completed) }
        } catch (_: CancellationException) {
            runCatching { partFile.delete() }
            updateRunning(uri, task, persist = true) {
                it.copy(status = DownloadStatus.PAUSED, downloadedBytes = 0L, errorMessage = null)
            }
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            updateRunning(uri, task, persist = true) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    downloadedBytes = 0L,
                    errorMessage = t.message?.takeIf { message -> message.isNotBlank() } ?: "下载失败"
                )
            }
        } finally {
            activeTasks.remove(uri, task)
            scheduleWorkers()
        }
    }

    private fun notifyActiveState(currentTitle: String?, currentProgress: Float) {
        val activeCount = summary.value.activeCount
        val activeDownload = pendingTasks.value.firstOrNull()?.takeIf { it.status == DownloadStatus.DOWNLOADING }
        val title = activeDownload?.title ?: currentTitle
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
