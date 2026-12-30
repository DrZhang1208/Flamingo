package yos.music.player.data.download

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.kyant.taglib.AudioPropertiesReadStyle
import com.kyant.taglib.TagLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.AudioMetadataUtils
import yos.music.player.code.AudioTagEditor
import yos.music.player.code.MediaController
import yos.music.player.code.YosPlaybackService
import yos.music.player.code.utils.player.CacheCompletionUtils
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.remote.CachedTags
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteTagExtractor
import yos.music.player.data.remote.RemoteUri
import java.io.File

object OfflineDownloadManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Serialize user commands behind startup reconciliation, independently of the transfer workers.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val commands = Dispatchers.IO.limitedParallelism(1)

    @Volatile private var appContext: Context? = null
    @Volatile private var repository: DownloadRepository? = null
    @Volatile private var engine: DownloadEngine? = null
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val emptyRecords = MutableStateFlow<Map<String, DownloadRecord>>(emptyMap())
    private val emptyPendingTasks = MutableStateFlow<List<DownloadRecord>>(emptyList())
    private val emptyCompleted = MutableStateFlow<Set<String>>(emptySet())
    private val emptySummary = MutableStateFlow(DownloadSummary())
    private val _offlineMediaItems = MutableStateFlow<List<YosMediaItem>>(emptyList())
    private val offlineRefresh = MutableStateFlow(0L)

    val records: StateFlow<Map<String, DownloadRecord>>
        get() = engine?.records ?: emptyRecords

    val pendingTasks: StateFlow<List<DownloadRecord>>
        get() = engine?.pendingTasks ?: emptyPendingTasks

    val completedUris: StateFlow<Set<String>>
        get() = engine?.completedUris ?: emptyCompleted

    val summary: StateFlow<DownloadSummary>
        get() = engine?.summary ?: emptySummary

    val offlineMediaItems: StateFlow<List<YosMediaItem>>
        get() = _offlineMediaItems.asStateFlow()

    fun init(context: Context) {
        if (engine != null) return
        synchronized(this) {
            if (engine != null) return
            val appCtx = context.applicationContext
            appContext = appCtx
            val rootDir = File(appCtx.filesDir, "downloads")
            val repo = DownloadRepository(MmkvDownloadKeyValueStore(), rootDir)
            repository = repo
            val newEngine = DownloadEngine(
                repository = repo,
                backend = AndroidDownloadTransferBackend(appCtx),
                wifiOnlyProvider = { SettingsLibrary.DownloadWifiOnly },
                scope = scope,
                maxConcurrent = 2
            )
            scope.launch(commands) {
                repo.reconcileOnStartup()
                registerNetworkMonitor(appCtx, newEngine)
                scope.launch {
                    // One worker serializes edits and completions. Only the storage settings page
                    // needs an exact disk traversal, not each song in a batch download.
                    repo.completedUris.combine(offlineRefresh) { completed, _ -> completed }
                        .collect { completed -> _offlineMediaItems.value = buildOfflineMediaItems(repo, completed) }
                }
            }
            engine = newEngine
        }
    }

    private fun registerNetworkMonitor(context: Context, targetEngine: DownloadEngine) {
        if (networkCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch(commands) { targetEngine.onNetworkCapabilitiesChanged(isWifiOrUnmetered(context)) }
            }

            override fun onLost(network: Network) {
                scope.launch(commands) { targetEngine.onNetworkCapabilitiesChanged(isWifiOrUnmetered(context)) }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val allowed = isCapabilitiesWifiOrUnmetered(networkCapabilities)
                scope.launch(commands) { targetEngine.onNetworkCapabilitiesChanged(allowed) }
            }
        }
        networkCallback = callback
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
            }
        }
    }

    fun getDownloadedFile(uri: String?): File? = repository?.getCompletedFile(uri)

    fun isDownloaded(uri: String?): Boolean = repository?.isDownloaded(uri) == true

    fun getRecord(uri: String?): DownloadRecord? = repository?.getRecord(uri)

    fun getLocalCoverUri(uri: String?): Uri? {
        val path = repository?.getRecord(uri)?.localCoverPath ?: return null
        val file = File(path)
        return if (file.isFile && file.length() > 0L) Uri.fromFile(file) else null
    }

    suspend fun computeFreshDiskBytes(): Long = withContext(Dispatchers.IO) {
        repository?.computeTotalDiskBytes() ?: 0L
    }

    fun getOfflineMediaItems(): List<YosMediaItem> = _offlineMediaItems.value

    private fun buildOfflineMediaItems(repo: DownloadRepository, completed: Set<String>): List<YosMediaItem> {
        if (completed.isEmpty()) return emptyList()
        val libraryByUri = MusicLibrary.indexSongs(MusicLibrary.songs)
        val records = repo.records.value
        return completed.mapNotNull { uri ->
            records[uri]?.takeIf { it.isCompleted && repo.getCompletedFile(uri) != null }
        }
            .sortedByDescending { it.completedAtMs }
            .map { record ->
                val uri = Uri.parse(record.uri)
                val existing = libraryByUri[uri]
                val localCover = record.localCoverPath
                    ?.let { File(it) }
                    ?.takeIf { it.isFile && it.length() > 0L }
                    ?.let { Uri.fromFile(it) }
                if (existing != null) {
                    existing.copy(
                        thumb = localCover ?: existing.thumb,
                        bitrate = existing.bitrate ?: record.bitrate,
                        sampleRate = existing.sampleRate ?: record.sampleRate,
                        channels = existing.channels ?: record.channels,
                        fileSize = existing.fileSize ?: record.totalBytes.takeIf { it > 0L }
                    )
                } else {
                    YosMediaItem(
                        uri = uri,
                        mediaId = record.uri,
                        mimeType = record.mimeType,
                        title = record.title,
                        writer = null,
                        compilation = null,
                        composer = record.composer,
                        artists = record.artists,
                        album = record.album,
                        albumArtists = record.albumArtists,
                        thumb = localCover,
                        trackNumber = record.trackNumber,
                        discNumber = record.discNumber,
                        genre = record.genre,
                        recordingDay = null,
                        recordingMonth = null,
                        recordingYear = record.releaseYear,
                        releaseYear = record.releaseYear,
                        artistId = null,
                        albumId = null,
                        genreId = null,
                        author = null,
                        addDate = record.completedAtMs.takeIf { it > 0L }?.div(1000L),
                        duration = record.duration,
                        modifiedDate = record.completedAtMs.takeIf { it > 0L }?.div(1000L),
                        cdTrackNumber = record.trackNumber,
                        serverId = record.serverId,
                        tagScanStatus = "COMPLETE",
                        bitrate = record.bitrate,
                        sampleRate = record.sampleRate,
                        channels = record.channels,
                        fileSize = record.totalBytes.takeIf { it > 0L }
                    )
                }
            }
    }

    fun enqueue(music: YosMediaItem, onResult: (EnqueueOutcome) -> Unit) {
        scope.launch(commands) {
            val result = toRequestItem(music)?.let { engine?.enqueue(it) } ?: EnqueueOutcome.SKIPPED_LOCAL
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }

    suspend fun enqueueBatch(songs: List<YosMediaItem>): BatchEnqueueResult = withContext(commands) {
        val target = engine ?: return@withContext BatchEnqueueResult(0, 0, 0, songs.size, false)
        val requests = songs.mapNotNull { toRequestItem(it) }
        val result = target.enqueueBatch(requests)
        result.copy(skippedLocalCount = result.skippedLocalCount + songs.size - requests.size)
    }

    private fun submit(action: DownloadEngine.() -> Unit) {
        scope.launch(commands) { engine?.action() }
    }

    internal fun stopFromNotification(cancel: Boolean, finished: () -> Unit) {
        scope.launch(commands) {
            try {
                if (cancel) engine?.cancelAllActive() else engine?.pauseAll()
            } finally {
                withContext(Dispatchers.Main.immediate) { finished() }
            }
        }
    }

    fun pause(uri: String) = submit { pause(uri) }
    fun pauseAll() = submit { pauseAll() }
    fun resume(uri: String) = submit { resume(uri) }
    fun resumeAll() = submit { resumeAll() }
    fun retry(uri: String) = submit { retry(uri) }
    fun retryAllFailed() = submit { retryAllFailed() }
    fun cancel(uri: String) = submit { cancel(uri) }
    fun cancelAllActive() = submit { cancelAllActive() }
    fun removeDownload(uri: String) = submit { removeDownload(uri) }
    fun onWifiOnlySettingChanged() = submit { onWifiOnlySettingChanged() }

    suspend fun clearAllDownloads() = withContext(commands) { engine?.clearAllDownloads() }

    fun syncEditedTrack(
        uri: String,
        editedFile: File,
        fields: AudioTagEditor.EditableFields,
        coverAction: AudioTagEditor.CoverAction
    ) {
        val repo = repository ?: return
        val record = repo.getRecord(uri) ?: return
        if (!record.isCompleted) return
        val targetAudio = repo.audioFileFor(record)
        runCatching {
            if (editedFile.canonicalPath != targetAudio.canonicalPath) {
                val tmp = repo.partFileFor(record)
                editedFile.copyTo(tmp, overwrite = true)
                if (targetAudio.exists()) targetAudio.delete()
                if (!tmp.renameTo(targetAudio)) {
                    tmp.copyTo(targetAudio, overwrite = true)
                    tmp.delete()
                }
            }
        }
        val nextCoverPath = when (coverAction) {
            AudioTagEditor.CoverAction.Keep -> record.localCoverPath
            AudioTagEditor.CoverAction.Clear -> {
                record.localCoverPath?.let { runCatching { File(it).delete() } }
                null
            }
            is AudioTagEditor.CoverAction.Replace -> {
                val coverFile = File(repo.coversDir, DownloadFileNaming.coverFileName(uri))
                repo.coversDir.mkdirs()
                runCatching {
                    writeFileAtomically(coverFile, coverAction.bytes)
                    coverFile.absolutePath
                }.getOrElse { record.localCoverPath }
            }
        }
        val nextLen = targetAudio.length().takeIf { it > 0L } ?: record.totalBytes
        repo.upsert(
            record.copy(
                title = fields.title?.ifBlank { null } ?: record.title,
                artists = fields.artist?.ifBlank { null },
                album = fields.album?.ifBlank { null },
                albumArtists = fields.albumArtist?.ifBlank { null },
                genre = fields.genre?.ifBlank { null },
                composer = fields.composer?.ifBlank { null },
                releaseYear = fields.year,
                trackNumber = fields.trackNumber,
                discNumber = fields.discNumber,
                localAudioPath = targetAudio.absolutePath,
                localCoverPath = nextCoverPath,
                coverThumbUri = nextCoverPath?.let { "file://$it" },
                totalBytes = nextLen,
                downloadedBytes = nextLen
            ),
            persist = true
        )
        offlineRefresh.update { it + 1 }
    }

    /** After clearing RemoteTagDatabase, restore downloaded tracks' persistent cover URIs in MusicLibrary. */
    fun refreshCoversAfterTagCacheCleared() {
        val repo = repository ?: return
        val updates = mutableListOf<YosMediaItem>()
        repo.getAllRecords().forEach { record ->
            if (!record.isCompleted) return@forEach
            val coverPath = record.localCoverPath ?: return@forEach
            val coverFile = File(coverPath)
            if (!coverFile.isFile || coverFile.length() <= 0L) return@forEach
            val coverUri = Uri.fromFile(coverFile)
            val existing = MusicLibrary.findSongByUri(record.uri) ?: return@forEach
            if (existing.thumb != coverUri) {
                updates.add(existing.copy(thumb = coverUri))
            }
        }
        MusicLibrary.updateSongsInFullList(updates)
        offlineRefresh.update { it + 1 }
    }

    private fun toRequestItem(music: YosMediaItem): DownloadRequestItem? {
        val uriString = music.uri?.toString() ?: return null
        val serverId = music.serverId ?: RemoteUri.parseServerId(uriString) ?: return null
        val decodedPath = runCatching { Uri.parse(uriString).path?.trimStart('/') }.getOrNull()
        val remotePath = decodedPath?.takeIf { it.isNotEmpty() } ?: RemoteUri.parseRemotePath(uriString) ?: return null
        return DownloadRequestItem(
            uri = uriString,
            serverId = serverId,
            remotePath = remotePath,
            title = music.title?.takeIf { it.isNotBlank() } ?: defaultTitle,
            artists = music.artists,
            album = music.album,
            albumArtists = music.albumArtists,
            genre = music.genre,
            composer = music.composer,
            duration = music.duration,
            releaseYear = music.releaseYear ?: music.recordingYear,
            trackNumber = music.trackNumber,
            discNumber = music.discNumber,
            mimeType = music.mimeType,
            fileSize = music.fileSize ?: 0L,
            bitrate = music.bitrate,
            sampleRate = music.sampleRate,
            channels = music.channels,
            coverThumbUri = music.thumb?.toString()
        )
    }

    private fun isWifiOrUnmetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            isCapabilitiesWifiOrUnmetered(caps)
        } else {
            @Suppress("DEPRECATION")
            val info = cm.activeNetworkInfo ?: return false
            @Suppress("DEPRECATION")
            info.isConnected && info.type == ConnectivityManager.TYPE_WIFI
        }
    }

    private fun isCapabilitiesWifiOrUnmetered(caps: NetworkCapabilities): Boolean {
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun writeFileAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
            }
        } finally {
            runCatching { tmp.delete() }
        }
    }

    private class AndroidDownloadTransferBackend(
        private val context: Context
    ) : DownloadTransferBackend {

        override fun tryMaterializeFromPlaybackCache(uri: String, destination: File): Boolean {
            val contentLength = YosPlaybackService.cachedContentLength(uri)
            val cachedBytes = YosPlaybackService.cachedTotalBytes(uri)
            if (!CacheCompletionUtils.isFullyCached(contentLength, cachedBytes)) return false
            return YosPlaybackService.materializeCachedFile(uri, destination)
        }

        override suspend fun downloadRemoteFile(
            serverId: String,
            remotePath: String,
            destination: File,
            isCancelled: () -> Boolean,
            onProgress: (downloaded: Long, total: Long) -> Unit
        ) {
            if (RemoteServerManager.getServer(serverId) == null) {
                val saved = MusicLibrary.loadRemoteServers()
                if (!saved.isNullOrBlank()) RemoteServerManager.loadConfigs(saved)
            }
            RemoteServerManager.downloadFileTo(
                serverId = serverId,
                remotePath = remotePath,
                destination = destination,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
        }

        override suspend fun hydrateOfflineAssets(
            record: DownloadRecord,
            audioFile: File,
            coversDir: File,
            lyricsDir: File
        ): HydratedOfflineAssets {
            coversDir.mkdirs()
            lyricsDir.mkdirs()

            var title: String? = null
            var artist: String? = null
            var album: String? = null
            var albumArtist: String? = null
            var genre: String? = null
            var composer: String? = null
            var year: Int? = null
            var trackNumber: Int? = null
            var discNumber: Int? = null
            var duration: Long? = null
            var bitrate: Int? = null
            var sampleRate: Int? = null
            var channels: Int? = null
            var coverBytes: ByteArray? = null

            runCatching {
                val meta = ParcelFileDescriptor.open(audioFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    TagLib.getMetadata(pfd.dup().detachFd(), false)
                }
                val props = ParcelFileDescriptor.open(audioFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    TagLib.getAudioProperties(pfd.dup().detachFd(), AudioPropertiesReadStyle.Fast)
                }
                val map = meta?.propertyMap ?: emptyMap()
                title = map["TITLE"]?.lastOrNull()
                artist = map["ARTIST"]?.lastOrNull()
                album = map["ALBUM"]?.lastOrNull()
                albumArtist = map["ALBUMARTIST"]?.lastOrNull()
                genre = map["GENRE"]?.lastOrNull()
                composer = map["COMPOSER"]?.lastOrNull()
                year = AudioMetadataUtils.extractYearFromTags(map)
                trackNumber = map["TRACKNUMBER"]?.lastOrNull()?.toIntOrNull()
                discNumber = map["DISCNUMBER"]?.lastOrNull()?.toIntOrNull()
                val rawLength = props?.length?.toLong() ?: 0L
                duration = if (rawLength in 1..10_000) rawLength * 1000L else rawLength.takeIf { it > 0L }
                bitrate = AudioMetadataUtils.reliableBitrateKbps(props?.bitrate, audioFile.length(), duration ?: record.duration)
                sampleRate = props?.sampleRate?.takeIf { it > 0 }
                channels = props?.channels?.takeIf { it > 0 }
            }

            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(audioFile.absolutePath)
                    coverBytes = retriever.embeddedPicture
                    if (title.isNullOrBlank()) title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    if (artist.isNullOrBlank()) artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    if (album.isNullOrBlank()) album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    if (albumArtist.isNullOrBlank()) albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    if (genre.isNullOrBlank()) genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                    if (composer.isNullOrBlank()) composer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
                    if (year == null) year = AudioMetadataUtils.parseYear(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR))
                    if (duration == null) duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    if (trackNumber == null) trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.toIntOrNull()
                    if (discNumber == null) discNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.toIntOrNull()
                } finally {
                    retriever.release()
                }
            }

            val cachedTags = runCatching { RemoteTagDatabase.get(record.uri) }.getOrNull()
            val embeddedCover = coverBytes
            val cachedCoverPath = cachedTags?.coverPath
            val localCoverPath = runCatching {
                val coverFile = File(coversDir, DownloadFileNaming.coverFileName(record.uri))
                when {
                    embeddedCover != null && embeddedCover.isNotEmpty() -> {
                        writeFileAtomically(coverFile, embeddedCover)
                        coverFile.absolutePath
                    }
                    !cachedCoverPath.isNullOrBlank() -> {
                        val src = File(cachedCoverPath.removePrefix("file://").removePrefix("file:"))
                        if (src.isFile && src.length() > 0L) {
                            src.copyTo(coverFile, overwrite = true)
                            coverFile.absolutePath
                        } else null
                    }
                    else -> null
                }
            }.getOrNull()

            val cachedSidecar = cachedTags?.sidecarLyrics?.takeIf { it.isNotBlank() }
            val cachedTranslation = cachedTags?.translationLyrics?.takeIf { it.isNotBlank() }
            val sidecarText: String?
            val translationText: String?
            if (cachedSidecar != null) {
                sidecarText = cachedSidecar
                translationText = cachedTranslation
            } else {
                val (remoteSidecar, remoteTranslation) = runCatching {
                    RemoteTagExtractor.fetchRemoteSidecarLyrics(record.serverId, record.remotePath)
                }.getOrDefault(null to null)
                sidecarText = remoteSidecar?.takeIf { it.isNotBlank() }
                translationText = remoteTranslation?.takeIf { it.isNotBlank() } ?: cachedTranslation
            }

            val localSidecarPath = sidecarText?.let { text ->
                runCatching {
                    val file = File(lyricsDir, DownloadFileNaming.sidecarLyricFileName(record.uri))
                    writeFileAtomically(file, text.toByteArray(Charsets.UTF_8))
                    file.absolutePath
                }.getOrNull()
            }
            val localTranslationPath = translationText?.let { text ->
                runCatching {
                    val file = File(lyricsDir, DownloadFileNaming.translationLyricFileName(record.uri))
                    writeFileAtomically(file, text.toByteArray(Charsets.UTF_8))
                    file.absolutePath
                }.getOrNull()
            }

            return HydratedOfflineAssets(
                localCoverPath = localCoverPath,
                localSidecarLyricPath = localSidecarPath,
                localTranslationLyricPath = localTranslationPath,
                title = title,
                artists = artist,
                album = album,
                albumArtists = albumArtist,
                genre = genre,
                composer = composer,
                releaseYear = year,
                trackNumber = trackNumber,
                discNumber = discNumber,
                duration = duration,
                bitrate = bitrate,
                sampleRate = sampleRate,
                channels = channels
            )
        }

        override fun isWifiOrUnmeteredConnected(): Boolean = isWifiOrUnmetered(context)

        override fun onDownloadCompleted(record: DownloadRecord) {
            // Avoid keeping a duplicate full copy in SimpleCache unless actively playing.
            val currentUri = MediaController.musicPlaying.value?.uri?.toString()
            if (currentUri != record.uri) {
                runCatching { YosPlaybackService.removeCachedResources(listOf(record.uri)) }
            }

            // Enrich RemoteTagDatabase & MusicLibrary so UI shows persistent cover/tags immediately.
            val coverUri = record.localCoverPath
                ?.let { File(it) }
                ?.takeIf { it.isFile && it.length() > 0L }
                ?.let { Uri.fromFile(it) }
            val existingCached = runCatching { RemoteTagDatabase.get(record.uri) }.getOrNull()
            val sidecarText = record.localSidecarLyricPath?.let { path ->
                runCatching { File(path).readText(Charsets.UTF_8) }.getOrNull()
            } ?: existingCached?.sidecarLyrics
            val translationText = record.localTranslationLyricPath?.let { path ->
                runCatching { File(path).readText(Charsets.UTF_8) }.getOrNull()
            } ?: existingCached?.translationLyrics
            runCatching {
                RemoteTagDatabase.put(
                    record.uri,
                    (existingCached ?: CachedTags(uri = record.uri)).copy(
                        title = record.title,
                        artist = record.artists ?: existingCached?.artist,
                        album = record.album ?: existingCached?.album,
                        albumArtist = record.albumArtists ?: existingCached?.albumArtist,
                        genre = record.genre ?: existingCached?.genre,
                        composer = record.composer ?: existingCached?.composer,
                        year = record.releaseYear ?: existingCached?.year,
                        duration = record.duration.takeIf { it > 0L } ?: existingCached?.duration,
                        trackNumber = record.trackNumber ?: existingCached?.trackNumber,
                        discNumber = record.discNumber ?: existingCached?.discNumber,
                        coverPath = coverUri?.toString() ?: existingCached?.coverPath,
                        sidecarLyrics = sidecarText,
                        translationLyrics = translationText,
                        bitrate = record.bitrate ?: existingCached?.bitrate,
                        sampleRate = record.sampleRate ?: existingCached?.sampleRate,
                        channels = record.channels ?: existingCached?.channels,
                        fileSize = record.totalBytes.takeIf { it > 0L } ?: existingCached?.fileSize
                    )
                )
            }

            val existingSong = MusicLibrary.findSongByUri(record.uri)
            if (existingSong != null) {
                val updated = existingSong.copy(
                    title = record.title,
                    artists = record.artists ?: existingSong.artists,
                    album = record.album ?: existingSong.album,
                    albumArtists = record.albumArtists ?: existingSong.albumArtists,
                    genre = record.genre ?: existingSong.genre,
                    composer = record.composer ?: existingSong.composer,
                    releaseYear = record.releaseYear ?: existingSong.releaseYear,
                    trackNumber = record.trackNumber ?: existingSong.trackNumber,
                    discNumber = record.discNumber ?: existingSong.discNumber,
                    duration = record.duration.takeIf { it > 0L } ?: existingSong.duration,
                    thumb = coverUri ?: existingSong.thumb,
                    bitrate = record.bitrate ?: existingSong.bitrate,
                    sampleRate = record.sampleRate ?: existingSong.sampleRate,
                    channels = record.channels ?: existingSong.channels,
                    fileSize = record.totalBytes.takeIf { it > 0L } ?: existingSong.fileSize
                )
                MusicLibrary.updateSongInFullList(updated)
            }
        }

        override fun onDownloadsRemoved(removed: List<DownloadRecord>) {
            val coverDir = RemoteTagDatabase.coverDir()
            val songUpdates = mutableListOf<YosMediaItem>()
            for (record in removed) {
                val deletedCover = record.localCoverPath ?: continue
                val deletedCoverUri = Uri.fromFile(File(deletedCover)).toString()
                val fallbackUri = coverDir
                    ?.let { File(it, "${record.uri.hashCode()}.jpg") }
                    ?.takeIf { it.isFile && it.length() > 0L }
                    ?.let { Uri.fromFile(it) }
                val existingTags = runCatching { RemoteTagDatabase.get(record.uri) }.getOrNull()
                if (existingTags != null && matchesCoverPath(existingTags.coverPath, deletedCover, deletedCoverUri)) {
                    runCatching {
                        RemoteTagDatabase.put(record.uri, existingTags.copy(coverPath = fallbackUri?.toString()))
                    }
                }
                val existingSong = MusicLibrary.findSongByUri(record.uri)
                if (existingSong != null && matchesCoverPath(existingSong.thumb?.toString(), deletedCover, deletedCoverUri)) {
                    songUpdates.add(existingSong.copy(thumb = fallbackUri))
                }
            }
            if (songUpdates.isNotEmpty()) {
                MusicLibrary.updateSongsInFullList(songUpdates)
            }
        }

        private fun matchesCoverPath(candidate: String?, deletedPath: String, deletedFileUri: String): Boolean {
            if (candidate.isNullOrBlank()) return false
            if (candidate == deletedPath || candidate == deletedFileUri) return true
            val normalized = candidate.removePrefix("file://").removePrefix("file:")
            return normalized == deletedPath
        }

        override fun onActiveCountChanged(
            activeCount: Int,
            currentTitle: String?,
            completedInBatch: Int,
            totalInBatch: Int,
            progressPct: Int
        ) {
            DownloadForegroundService.updateProgress(
                context = context,
                activeCount = activeCount,
                currentTitle = currentTitle,
                completedInBatch = completedInBatch,
                totalInBatch = totalInBatch,
                progressPct = progressPct
            )
        }
    }
}
