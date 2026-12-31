package yos.music.player.code

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.datasource.PLAYBACK_CACHE_WINDOW_BYTES
import yos.music.player.code.datasource.inferTotalLengthFromOpen
import yos.music.player.code.datasource.shouldRouteToPlaybackCache
import yos.music.player.code.utils.player.CacheCompletionUtils
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.remote.RemoteFileNotFoundException
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteUri
import yos.music.player.data.remote.WebDavFileAccessException
import yos.music.player.data.remote.isWebDavSequentialRead
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 进程级远程音频缓存存储与静态查询入口（SimpleCache 保持进程单例避免服务重建时锁死目录）。
 */
@OptIn(UnstableApi::class)
internal object RemoteTrackCacheStore {
    const val AUDIO_PREFETCH_HEAD_BYTES = 512L * 1024
    private const val TAIL_SWEEP_PARALLEL_WORKERS = 2
    private const val TAIL_SWEEP_MIN_CHUNK_BYTES = 4L * 1024 * 1024
    const val TAIL_SWEEP_MAX_CHUNK_BYTES = 16L * 1024 * 1024

    val inFlightDownloadBytes = ConcurrentHashMap<String, AtomicLong>()

    @Volatile private var sharedCache: SimpleCache? = null
    private val sharedCacheLock = Any()
    private val cacheIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun getOrCreateCache(context: Context, desiredBytes: Long): SimpleCache? {
        val finalBytes = if (desiredBytes <= 0L) Long.MAX_VALUE else desiredBytes
        synchronized(sharedCacheLock) {
            sharedCache?.let { return it }
            return runCatching {
                val dir = File(context.cacheDir, "audio_cache")
                dir.mkdirs()
                SimpleCache(
                    dir,
                    LeastRecentlyUsedCacheEvictor(finalBytes),
                    StandaloneDatabaseProvider(context)
                ).also { sharedCache = it }
            }.getOrNull()
        }
    }

    fun removeCachedResources(resourceKeys: Collection<String>) {
        synchronized(sharedCacheLock) {
            val cache = sharedCache ?: return
            resourceKeys.forEach { key ->
                runCatching { cache.removeResource(key) }
            }
        }
    }

    fun clearCachedResources() {
        synchronized(sharedCacheLock) {
            val cache = sharedCache ?: return
            runCatching {
                cache.keys.toList().forEach { key ->
                    runCatching { cache.removeResource(key) }
                }
            }
        }
    }

    fun getCachedResourceBytes(): Long {
        synchronized(sharedCacheLock) {
            return runCatching { sharedCache?.cacheSpace ?: 0L }.getOrDefault(0L)
        }
    }

    fun cachedContentLength(key: String): Long {
        synchronized(sharedCacheLock) {
            val cache = sharedCache ?: return -1L
            return runCatching {
                ContentMetadata.getContentLength(cache.getContentMetadata(key))
            }.getOrDefault(-1L)
        }
    }

    fun cachedBytesFromStart(key: String): Long {
        synchronized(sharedCacheLock) {
            val cache = sharedCache ?: return 0L
            return runCatching {
                val spans = cache.getCachedSpans(key).sortedBy { it.position }
                var expected = 0L
                var total = 0L
                for (span in spans) {
                    if (span.position != expected || span.length < 0L) break
                    total += span.length
                    expected += span.length
                }
                total
            }.getOrDefault(0L)
        }
    }

    fun cachedTotalBytes(key: String): Long {
        synchronized(sharedCacheLock) {
            val cache = sharedCache ?: return 0L
            return runCatching {
                cache.getCachedSpans(key).sumOf { it.length.coerceAtLeast(0L) }
            }.getOrDefault(0L)
        }
    }

    fun cachedDisplayBytes(key: String, contentLength: Long): Long {
        val committed = cachedTotalBytes(key)
        val inFlight = inFlightDownloadBytes[key]?.get()?.coerceAtLeast(0L) ?: 0L
        val sum = committed + inFlight
        return if (contentLength > 0L) sum.coerceAtMost(contentLength) else sum
    }

    fun cachedRanges(key: String): List<CacheCompletionUtils.ByteRange> {
        synchronized(sharedCacheLock) {
            val cache = sharedCache ?: return emptyList()
            return runCatching {
                cache.getCachedSpans(key).mapNotNull { span ->
                    if (span.length > 0L) {
                        CacheCompletionUtils.ByteRange(span.position, span.length)
                    } else null
                }
            }.getOrDefault(emptyList())
        }
    }

    fun materializeCachedFile(key: String, destination: File): Boolean {
        val cache = synchronized(sharedCacheLock) { sharedCache } ?: return false
        return runCatching {
            val cacheDataSource = CacheDataSource.Factory()
                .setCache(cache)
                .createDataSource()
            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(key))
                .build()
            destination.outputStream().use { out ->
                cacheDataSource.open(dataSpec)
                try {
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = cacheDataSource.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                } finally {
                    runCatching { cacheDataSource.close() }
                }
            }
            true
        }.getOrDefault(false)
    }

    /** Local files no longer route through the cache; drop their stale entries once. */
    fun pruneLocalCacheEntries(cache: Cache) {
        cacheIoScope.launch {
            runCatching {
                cache.keys.toList().forEach { key ->
                    val scheme = runCatching { Uri.parse(key).scheme }.getOrNull()
                    if (!shouldRouteToPlaybackCache(key, scheme)) {
                        runCatching { cache.removeResource(key) }
                    }
                }
            }
        }
    }
}

/**
 * 服务内音频缓存协调器：管理下一首头部预热与当前曲目从尾部向前的整曲缓存扫荡。
 */
@OptIn(UnstableApi::class)
internal class RemoteTrackCacheManager(
    private val serviceScope: CoroutineScope,
    private val currentPlayer: () -> Player?,
    private val isPlaybackStalled: () -> Boolean,
    private val hasPendingNetworkRetry: () -> Boolean
) {
    private var playbackCache: Cache? = null
    private var cacheWarmUpstreamFactory: DataSource.Factory? = null
    private var audioPrefetchJob: Job? = null
    private var fullTrackCacheJob: Job? = null
    private var fullTrackCacheResumeJob: Job? = null
    private var fullTrackCacheUriString: String? = null

    private enum class TailCacheRoundResult {
        DONE,
        PROGRESSED,
        WAITING_FOR_LOCK,
        NO_PROGRESS
    }

    private enum class ChunkCacheResult {
        DOWNLOADED,
        ALREADY_CACHED,
        LOCKED
    }

    fun attach(cache: Cache?, upstreamFactory: DataSource.Factory) {
        playbackCache = cache
        cacheWarmUpstreamFactory = upstreamFactory
    }

    fun startFullTrackCacheNow(uriString: String) {
        cacheRemainingTrack(uriString)
    }

    fun pauseFullTrackCacheForSeek() {
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
        val uriString = fullTrackCacheUriString ?: return
        fullTrackCacheResumeJob = serviceScope.launch {
            delay(1500L)
            if (uriString == musicPlaying.value?.uri?.toString()) cacheRemainingTrack(uriString)
        }
    }

    fun pauseFullTrackCacheForEdit() {
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
    }

    fun resumeFullTrackCacheAfterEdit() {
        val uriString = musicPlaying.value?.uri?.toString() ?: return
        cacheRemainingTrack(uriString)
    }

    fun pauseFullTrackCacheForBuffering() {
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
    }

    fun pauseFullTrackCacheOnError() {
        fullTrackCacheJob?.cancel()
    }

    fun scheduleFullTrackCacheResume(uriString: String, delayMs: Long = 2000L) {
        if (fullTrackCacheJob?.isActive == true || fullTrackCacheResumeJob?.isActive == true) return
        if (playbackCache == null || RemoteUri.parseServerId(uriString) == null) return
        // This method is reached by every READY event, including lyric changes.
        // File validation and SimpleCache locks belong to the delayed IO job.
        fullTrackCacheResumeJob = serviceScope.launch {
            delay(delayMs)
            val p = currentPlayer() ?: return@launch
            if (uriString == musicPlaying.value?.uri?.toString() &&
                p.playbackState == Player.STATE_READY &&
                !isPlaybackStalled() &&
                !hasPendingNetworkRetry()
            ) {
                cacheRemainingTrack(uriString)
            }
        }
    }

    fun onTrackChanged() {
        audioPrefetchJob?.cancel()
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
    }

    fun destroy() {
        audioPrefetchJob?.cancel()
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
    }

    fun prefetchAudioHead(uriString: String) {
        if (uriString == musicPlaying.value?.uri?.toString()) return
        if (isWebDavSequentialRead(uriString)) return
        val cache = playbackCache ?: return
        val upstream = cacheWarmUpstreamFactory ?: return
        audioPrefetchJob?.cancel()
        audioPrefetchJob = serviceScope.launch(Dispatchers.IO) {
            runCatching {
                if (OfflineDownloadManager.isDownloaded(uriString)) return@launch
                if (isWebDavSequentialRead(uriString)) return@launch
                val cacheDataSource = CacheDataSource.Factory()
                    .setCache(cache)
                    .setUpstreamDataSourceFactory(upstream)
                    .createDataSource()
                val dataSpec = DataSpec.Builder()
                    .setUri(Uri.parse(uriString))
                    .setPosition(0)
                    .setLength(RemoteTrackCacheStore.AUDIO_PREFETCH_HEAD_BYTES)
                    .build()
                fun persistKnownLength(opened: Long) {
                    if (RemoteTrackCacheStore.cachedContentLength(uriString) > 0L) return
                    val inferred = inferTotalLengthFromOpen(
                        responseHeaders = cacheDataSource.responseHeaders,
                        currentPos = 0L,
                        requestedWindowLen = RemoteTrackCacheStore.AUDIO_PREFETCH_HEAD_BYTES,
                        openedLen = opened
                    )
                    if (inferred > 0L) {
                        runCatching {
                            val mutations = ContentMetadataMutations()
                            ContentMetadataMutations.setContentLength(mutations, inferred)
                            cache.applyContentMetadataMutations(uriString, mutations)
                        }
                    }
                }
                var openedLen = -1L
                try {
                    openedLen = cacheDataSource.open(dataSpec)
                    persistKnownLength(openedLen)
                    val buffer = ByteArray(32 * 1024)
                    var totalRead = 0L
                    while (totalRead < RemoteTrackCacheStore.AUDIO_PREFETCH_HEAD_BYTES &&
                        currentCoroutineContext().isActive &&
                        uriString != musicPlaying.value?.uri?.toString()
                    ) {
                        val read = cacheDataSource.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        totalRead += read
                    }
                } finally {
                    persistKnownLength(openedLen)
                    runCatching { cacheDataSource.close() }
                }
            }
        }
    }

    fun cacheRemainingTrack(uriString: String) {
        val serverId = RemoteUri.parseServerId(uriString) ?: return
        if (isWebDavSequentialRead(uriString)) return
        val cache = playbackCache ?: return
        val upstream = cacheWarmUpstreamFactory ?: return
        fullTrackCacheUriString = uriString
        val previousJob = fullTrackCacheJob
        previousJob?.cancel()
        fullTrackCacheJob = serviceScope.launch(Dispatchers.IO) {
            previousJob?.join()
            if (OfflineDownloadManager.isDownloaded(uriString)) return@launch
            var attempt = 0
            var noProgressRounds = 0
            while (currentCoroutineContext().isActive) {
                if (isWebDavSequentialRead(uriString)) break
                val contentLengthNow = RemoteTrackCacheStore.cachedContentLength(uriString)
                val totalCachedNow = RemoteTrackCacheStore.cachedTotalBytes(uriString)
                if (contentLengthNow > 0L && totalCachedNow >= contentLengthNow) break

                val result = runCatching {
                    cacheRemainingTrackOnce(uriString, serverId, cache, upstream)
                }

                if (!currentCoroutineContext().isActive ||
                    result.exceptionOrNull() is WebDavFileAccessException ||
                    result.exceptionOrNull() is RemoteFileNotFoundException
                ) break
                if (result.isSuccess) {
                    when (result.getOrThrow()) {
                        TailCacheRoundResult.DONE -> break
                        TailCacheRoundResult.PROGRESSED -> {
                            attempt = 0
                            noProgressRounds = 0
                            delay(300L)
                        }
                        TailCacheRoundResult.WAITING_FOR_LOCK -> {
                            attempt = 0
                            noProgressRounds = 0
                            delay(2000L)
                        }
                        TailCacheRoundResult.NO_PROGRESS -> {
                            noProgressRounds++
                            if (noProgressRounds >= 2) break
                            delay(3000L)
                        }
                    }
                } else {
                    attempt++
                    val backoffMs = (1000L * (1 shl (attempt - 1).coerceAtMost(5))).coerceAtMost(30_000L)
                    delay(backoffMs)
                }
            }
        }
    }

    private suspend fun cacheRemainingTrackOnce(
        uriString: String,
        serverId: String,
        cache: Cache,
        upstream: DataSource.Factory
    ): TailCacheRoundResult {
        var contentLength = RemoteTrackCacheStore.cachedContentLength(uriString)
        val isCurrentTrack = uriString == musicPlaying.value?.uri?.toString()
        var waitedMs = 0L
        val maxWaitMs = if (isCurrentTrack) 4000L else 600L
        while (contentLength <= 0L && waitedMs < maxWaitMs && currentCoroutineContext().isActive) {
            delay(80L)
            waitedMs += 80L
            contentLength = RemoteTrackCacheStore.cachedContentLength(uriString)
        }
        if (contentLength <= 0L) {
            val decodedPath = runCatching { Uri.parse(uriString).path?.trimStart('/') }.getOrNull()
            val remotePath = decodedPath?.takeIf { it.isNotEmpty() } ?: RemoteUri.parseRemotePath(uriString)
            if (remotePath != null) {
                val remoteSize = runCatching {
                    RemoteServerManager.getFileSize(serverId, remotePath)
                }.getOrDefault(0L)
                if (remoteSize > 0L) {
                    runCatching {
                        val mutations = ContentMetadataMutations()
                        ContentMetadataMutations.setContentLength(mutations, remoteSize)
                        cache.applyContentMetadataMutations(uriString, mutations)
                    }
                    contentLength = remoteSize
                }
            }
        }
        if (contentLength <= 0L) return TailCacheRoundResult.DONE

        val cachedSpans = RemoteTrackCacheStore.cachedRanges(uriString)
        val frontBoundary = RemoteTrackCacheStore.cachedBytesFromStart(uriString)
        val playbackWindow = PLAYBACK_CACHE_WINDOW_BYTES
        val tailRemaining = (contentLength - (frontBoundary + playbackWindow)).coerceAtLeast(0L)
        val largeChunkBytes = ((tailRemaining + TAIL_SWEEP_PARALLEL_WORKERS - 1) / TAIL_SWEEP_PARALLEL_WORKERS)
            .coerceIn(TAIL_SWEEP_MIN_CHUNK_BYTES, TAIL_SWEEP_MAX_CHUNK_BYTES)
        val tailChunks = CacheCompletionUtils.planTailCacheChunks(
            contentLength = contentLength,
            cachedRanges = cachedSpans,
            frontBoundary = frontBoundary,
            frontGuardBytes = playbackWindow,
            chunkBytes = largeChunkBytes
        )
        val chunks = if (tailChunks.isNotEmpty()) {
            tailChunks
        } else {
            CacheCompletionUtils.planTailCacheChunks(
                contentLength = contentLength,
                cachedRanges = cachedSpans,
                frontBoundary = 0L,
                frontGuardBytes = 0L,
                chunkBytes = playbackWindow
            )
        }
        if (chunks.isEmpty()) return TailCacheRoundResult.DONE

        val beforeBytes = RemoteTrackCacheStore.cachedTotalBytes(uriString)
        val nextIndex = AtomicInteger(0)
        val lockedCount = AtomicInteger(0)
        val downloadedCount = AtomicInteger(0)

        coroutineScope {
            val workerCount = minOf(TAIL_SWEEP_PARALLEL_WORKERS, chunks.size)
            repeat(workerCount) {
                launch(Dispatchers.IO) {
                    while (currentCoroutineContext().isActive) {
                        if (isWebDavSequentialRead(uriString)) return@launch
                        val idx = nextIndex.getAndIncrement()
                        if (idx >= chunks.size) return@launch
                        val chunk = chunks[idx]
                        when (downloadCacheRange(uriString, cache, upstream, chunk.start, chunk.length)) {
                            ChunkCacheResult.DOWNLOADED -> downloadedCount.incrementAndGet()
                            ChunkCacheResult.LOCKED -> lockedCount.incrementAndGet()
                            ChunkCacheResult.ALREADY_CACHED -> {}
                        }
                    }
                }
            }
        }

        val afterBytes = RemoteTrackCacheStore.cachedTotalBytes(uriString)
        return when {
            afterBytes >= contentLength -> TailCacheRoundResult.DONE
            afterBytes > beforeBytes -> TailCacheRoundResult.PROGRESSED
            lockedCount.get() > 0 && downloadedCount.get() == 0 -> TailCacheRoundResult.WAITING_FOR_LOCK
            else -> TailCacheRoundResult.NO_PROGRESS
        }
    }

    private suspend fun downloadCacheRange(
        uriString: String,
        cache: Cache,
        upstream: DataSource.Factory,
        position: Long,
        length: Long
    ): ChunkCacheResult {
        val probe = runCatching {
            cache.startReadWriteNonBlocking(uriString, position, length)
        }.getOrNull() ?: return ChunkCacheResult.LOCKED
        val alreadyCovered = probe.isCached && probe.length >= length
        if (!probe.isCached) {
            runCatching { cache.releaseHoleSpan(probe) }
        }
        if (alreadyCovered) return ChunkCacheResult.ALREADY_CACHED

        val sinkFactory = CacheDataSink.Factory()
            .setCache(cache)
            .setFragmentSize(RemoteTrackCacheStore.TAIL_SWEEP_MAX_CHUNK_BYTES)
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory(sinkFactory)
            .createDataSource()
        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(uriString))
            .setPosition(position)
            .setLength(length)
            .build()
        val counter = RemoteTrackCacheStore.inFlightDownloadBytes.getOrPut(uriString) { AtomicLong(0L) }
        var localInFlight = 0L
        try {
            cacheDataSource.open(dataSpec)
            val buffer = ByteArray(64 * 1024)
            while (currentCoroutineContext().isActive) {
                val read = cacheDataSource.read(buffer, 0, buffer.size)
                if (read < 0) break
                localInFlight += read
                counter.addAndGet(read.toLong())
            }
        } finally {
            runCatching { cacheDataSource.close() }
            if (localInFlight > 0L) {
                val remaining = counter.addAndGet(-localInFlight)
                if (remaining <= 0L) RemoteTrackCacheStore.inFlightDownloadBytes.remove(uriString, counter)
            }
        }
        return ChunkCacheResult.DOWNLOADED
    }

    companion object {
        private const val TAIL_SWEEP_PARALLEL_WORKERS = 2
        private const val TAIL_SWEEP_MIN_CHUNK_BYTES = 4L * 1024 * 1024
        private const val TAIL_SWEEP_MAX_CHUNK_BYTES = 16L * 1024 * 1024
    }
}
