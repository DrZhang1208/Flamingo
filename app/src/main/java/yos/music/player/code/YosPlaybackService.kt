package yos.music.player.code

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import coil.Coil
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.MainActivity
import yos.music.player.R
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.toggleShuffle
import yos.music.player.code.datasource.CacheRoutingDataSourceFactory
import yos.music.player.code.datasource.RemoteDataSourceFactory
import yos.music.player.code.utils.lrc.LocalLyricsLoader
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LyricTrackInfo
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.LyricsTextDecoder
import yos.music.player.code.utils.lrc.StatusBarLyricsPublisher
import yos.music.player.code.utils.lrc.chooseLyricCandidate
import yos.music.player.code.utils.player.CacheCompletionUtils
import yos.music.player.code.utils.player.FadeExo
import yos.music.player.code.utils.player.ReplayGainController
import yos.music.player.code.utils.player.bufferingIndicatorDelayMs
import yos.music.player.code.utils.player.crossfadeCurve
import yos.music.player.code.utils.player.effectiveHalfFadeMs
import yos.music.player.code.utils.player.optionalPlaybackTask
import yos.music.player.code.utils.player.playbackIsWaiting
import yos.music.player.code.utils.player.resolveUiPlayingState
import yos.music.player.code.utils.player.shouldApplyCrossfade
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.RemoteFileNotFoundException
import yos.music.player.data.remote.RemoteRetryManager
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteUri
import yos.music.player.data.remote.WebDavFileAccessException
import yos.music.player.ui.widgets.effects.preloadNowPlayingBackground
import yos.music.player.ui.widgets.effects.prefetchQueuedBackground
import yos.music.player.ui.widgets.nowPlayingArtworkRequest
import yos.music.player.ui.widgets.nowPlayingArtworkWidth
import java.io.File

class YosPlaybackService : MediaSessionService() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(PlaybackThread.dispatcher + serviceJob)

    private var focusPlayer: ExoPlayer? = null
    @Volatile private var mediaSession: MediaSession? = null
    @Volatile private var playingOnTaskRemoval = false
    private var listenDurationJob: Job? = null
    private var bufferingDelayJob: Job? = null
    private var crossfadeJob: Job? = null
    @Volatile private var pendingCrossfadeInMs = 0L
    private var nextTrackJob: Job? = null
    private var nextTrackKey: String? = null
    private lateinit var statusBarLyricsPublisher: StatusBarLyricsPublisher
    @Volatile private var tickerLyric: String? = null

    private val localLyricsLoader by lazy { LocalLyricsLoader(this, serviceScope) }

    private val notificationID = 1145
    private val channelID = "YosMediaControllerChannel"
    private val wanderPrevious = "wander_previous"
    private val shuffleMode = "shuffle_mode"
    private val repeatMode = "repeat_mode"

    private lateinit var cacheManager: RemoteTrackCacheManager
    private lateinit var persistenceManager: PlaybackPersistenceManager
    private val playCounts = PlaybackCountTracker()
    private lateinit var networkRecovery: PlaybackNetworkRecovery
    private lateinit var metadataSync: RemoteTrackMetadataSync

    internal val isPlaybackStalled: Boolean
        get() = if (::networkRecovery.isInitialized) networkRecovery.isPlaybackStalled else false

    internal fun playerOnPlaybackThread(): Player? {
        check(PlaybackThread.isCurrent())
        return focusPlayer
    }

    internal fun sessionPlayerForCommands(): Player? {
        check(PlaybackThread.isCurrent())
        return mediaSession?.player
    }

    suspend fun pauseFullTrackCacheForEdit() = withContext(PlaybackThread.dispatcher) {
        if (serviceJob.isActive) cacheManager.pauseFullTrackCacheForEdit()
    }

    fun resumeFullTrackCacheAfterEdit() {
        serviceScope.launch { cacheManager.resumeFullTrackCacheAfterEdit() }
    }

    @OptIn(UnstableApi::class)
    fun updateAudioFocusHandling(enabled: Boolean) {
        serviceScope.launch { focusPlayer?.let { it.setAudioAttributes(it.audioAttributes, enabled) } }
    }

    internal fun beginPlayCount(uri: Uri?, positionMs: Long = 0L, counted: Boolean? = false) {
        if (uri != null) playCounts.restore(uri.toString(), positionMs, counted)
    }

    private fun resolveRemoteContentLength(rawUri: String): Long {
        val serverId = RemoteUri.parseServerId(rawUri)
        val remotePath = runCatching { Uri.parse(rawUri).path?.trimStart('/') }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: RemoteUri.parseRemotePath(rawUri)
        val liveSize = if (serverId != null && remotePath != null) {
            runCatching { RemoteServerManager.getFileSize(serverId, remotePath) }.getOrDefault(0L)
        } else 0L
        if (liveSize > 0L) return liveSize
        return RemoteTagDatabase.get(rawUri)?.fileSize?.takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()
    }

    private fun countPlayIfDue(player: Player, uri: Uri): Boolean {
        val due = playCounts.takePlay(
            track = uri.toString(),
            positionMs = player.currentPosition,
            durationMs = player.duration,
            playing = player.isPlaying && !FadeExo.isPausePending
        )
        if (due && SettingsLibrary.ListenHistory) {
            MusicLibrary.incrementPlayCount(uri)
            val activeStation = if (MediaController.wanderMode.value) MediaController.activeRadioStation.value else null
            ListenStatsLibrary.onValidPlay(
                uri = uri.toString(),
                radioStationId = activeStation?.id,
                radioStationTitle = activeStation?.title
            )
        }
        return due
    }

    fun saveDataNow() {
        if (::persistenceManager.isInitialized) persistenceManager.saveDataNow()
    }

    fun saveDataWithDelay() {
        if (::persistenceManager.isInitialized) persistenceManager.saveDataWithDelay()
    }

    fun saveStatusOnlyAsync(delayMs: Long = 0) {
        if (::persistenceManager.isInitialized) persistenceManager.saveStatusOnlyAsync(delayMs)
    }

    suspend fun saveDataSync() = withContext(PlaybackThread.dispatcher) {
        persistenceManager.saveDataSync()
    }

    @OptIn(UnstableApi::class)
    fun setCustomButtons() {
        serviceScope.launch {
            val session = mediaSession ?: return@launch
            val wanderMode = MediaController.wanderMode.value
            session.setCustomLayout(
                buildMediaSessionCustomButtons(
                    player = session.player,
                    wanderMode = wanderMode,
                    previousAction = wanderPrevious,
                    previousDisplayName = getString(R.string.playback_previous),
                    shuffleAction = shuffleMode,
                    repeatAction = repeatMode
                )
            )
            session.setSessionExtras(buildWanderSessionExtras(wanderMode))
        }
    }

    private fun isCurrentTrackLocalOrDownloaded(player: Player): Boolean {
        val uri = player.currentMediaItem?.localConfiguration?.uri ?: return true
        val raw = uri.toString()
        val isRemote = RemoteUri.parseServerId(raw) != null ||
            uri.scheme in setOf("http", "https", "webdav", "smb", "alist")
        return !isRemote || OfflineDownloadManager.isDownloaded(raw)
    }

    private fun updateWaitingUi(player: Player) {
        val hasRetry = ::networkRecovery.isInitialized && networkRecovery.hasPendingNetworkRetry
        val stalled = isPlaybackStalled
        val waiting = playbackIsWaiting(
            player.playWhenReady,
            FadeExo.isPausePending,
            player.playbackState == Player.STATE_BUFFERING,
            hasRetry,
            stalled
        )
        if (!waiting) {
            bufferingDelayJob?.cancel()
            bufferingDelayJob = null
            if (MediaViewModelObject.isBuffering.value) {
                MediaViewModelObject.isBuffering.value = false
            }
            return
        }
        if (MediaViewModelObject.isBuffering.value) return
        val delayMs = bufferingIndicatorDelayMs(
            isLocalOrDownloaded = isCurrentTrackLocalOrDownloaded(player),
            networkRetry = hasRetry,
            stalled = stalled
        )
        if (delayMs <= 0L) {
            bufferingDelayJob?.cancel()
            bufferingDelayJob = null
            MediaViewModelObject.isBuffering.value = true
            return
        }
        if (bufferingDelayJob?.isActive == true) return
        bufferingDelayJob = serviceScope.launch {
            delay(delayMs)
            val stillWaiting = playbackIsWaiting(
                player.playWhenReady,
                FadeExo.isPausePending,
                player.playbackState == Player.STATE_BUFFERING,
                ::networkRecovery.isInitialized && networkRecovery.hasPendingNetworkRetry,
                isPlaybackStalled
            )
            if (stillWaiting) {
                MediaViewModelObject.isBuffering.value = true
            }
        }
    }

    internal fun syncPlaybackUiState() {
        serviceScope.launch { focusPlayer?.let(::syncPlaybackUiState) }
    }

    private fun syncPlaybackUiState(p: Player) {
        if (!p.playWhenReady && !FadeExo.isPausePending && FadeExo.isFadeRunning) {
            FadeExo.cancelAnimator()
        }
        if (p.isPlaying && crossfadeJob?.isActive != true) {
            FadeExo.ensureAudibleIfPlaying(p)
        }
        val wanderAutoAdvancing = p.playbackState == Player.STATE_ENDED &&
            MediaController.wanderMode.value &&
            !SleepTimerManager.isFinishingAfterCurrentSong()
        val resolved = resolveUiPlayingState(
            currentUiPlaying = MediaViewModelObject.isPlaying.value,
            playerIsPlaying = p.isPlaying,
            playWhenReady = p.playWhenReady,
            playbackState = p.playbackState,
            suppressionReason = p.playbackSuppressionReason,
            pausePending = FadeExo.isPausePending,
            hasPendingNetworkRetry = ::networkRecovery.isInitialized && networkRecovery.hasPendingNetworkRetry,
            wanderAutoAdvancing = wanderAutoAdvancing
        )
        if (MediaViewModelObject.isPlaying.value != resolved) {
            MediaViewModelObject.isPlaying.value = resolved
        }
        updateWaitingUi(p)
    }

    /**
     * 队列顺序与播放器条目一致：切歌后预解码下一首的封面、背景纹理、本地歌词与音频开头。
     */
    private fun prefetchNextTrack(currentUri: String) {
        val queue = playingMusicList.value ?: return
        if (queue.size < 2) return
        val index = focusPlayer?.currentMediaItemIndex ?: return
        if (queue.getOrNull(index)?.uri?.toString() != currentUri) return
        val next = queue.getOrNull(index + 1)
            ?: queue.firstOrNull().takeIf { focusPlayer?.repeatMode == REPEAT_MODE_ALL }
            ?: return
        val key = next.uri?.toString() ?: return
        if (key == currentUri || key == nextTrackKey) return
        nextTrackJob?.cancel()
        nextTrackKey = key
        fun resolveNextIfUnchanged(): YosMediaItem? {
            val live = playingMusicList.value ?: return null
            if (focusPlayer?.currentMediaItemIndex != index) return null
            if (live.getOrNull(index)?.uri?.toString() != currentUri) return null
            val candidate = live.getOrNull(index + 1)
                ?: live.firstOrNull().takeIf { focusPlayer?.repeatMode == REPEAT_MODE_ALL }
                ?: return null
            return candidate.takeIf { it.uri?.toString() == key }
        }
        nextTrackJob = serviceScope.launch {
            // Coalesce metadata callbacks and avoid contending with the track
            // that just started while the user skips rapidly.
            delay(250)
            val liveNext = resolveNextIfUnchanged() ?: return@launch
            optionalPlaybackTask(
                onFailure = { android.util.Log.w("Flamingo", "下一首预加载失败", it) }
            ) {
                val (thumb, localDownload) = withContext(Dispatchers.IO) {
                    val cover = OfflineDownloadManager.getLocalCoverUri(key) ?: liveNext.thumb
                    val file = if (liveNext.serverId == null) null else OfflineDownloadManager.getDownloadedFile(key)
                    cover to file
                }
                val freshNext = resolveNextIfUnchanged() ?: return@optionalPlaybackTask
                val resolvedThumb = thumb ?: freshNext.thumb
                if (freshNext.serverId == null) {
                    freshNext.uri?.path?.let { localLyricsLoader.prefetchNext(key, it, freshNext.duration) }
                } else {
                    if (localDownload == null) cacheManager.prefetchAudioHead(key)
                    if (!LyricsController.isCached(key)) {
                        withContext(Dispatchers.IO) { prefetchRemoteLyrics(key, localDownload, freshNext.duration) }
                    }
                }
                // Give the current cover (400ms debounce) priority. Execute in
                // the same job so a new track can also cancel a pending Coil load.
                if (resolvedThumb == null) return@optionalPlaybackTask
                delay(400)
                if (resolveNextIfUnchanged() == null ||
                    MediaViewModelObject.nowPlayingBackground.value.artworkUri == resolvedThumb
                ) return@optionalPlaybackTask
                val context = applicationContext
                val width = nowPlayingArtworkWidth(context)
                Coil.imageLoader(context).execute(nowPlayingArtworkRequest(context, resolvedThumb, width))
                prefetchQueuedBackground(context, resolvedThumb)
            }
        }
    }

    private fun prefetchRemoteLyrics(key: String, localDownload: File?, durationMs: Long) {
        val cached = RemoteTagDatabase.get(key)
        val record = if (localDownload != null) OfflineDownloadManager.getRecord(key) else null
        fun readSidecar(path: String?): String? = path?.let { name ->
            runCatching {
                val file = File(name)
                if (file.isFile && file.length() > 0L) LyricsTextDecoder.decode(file.readBytes()) else null
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        val sidecar = readSidecar(record?.localSidecarLyricPath) ?: cached?.sidecarLyrics
        val embedded = localDownload?.let {
            runCatching { AudioMetadataUtils.extractEmbeddedLyrics(it.absolutePath) }.getOrNull()
        }?.takeIf { it.isNotBlank() } ?: cached?.lyrics
        val candidate = chooseLyricCandidate(embedded, sidecar) ?: return
        val translation = readSidecar(record?.localTranslationLyricPath) ?: cached?.translationLyrics
        LyricsController.cacheRawLyrics(
            key, candidate.first, if (localDownload == null) LyricSource.REMOTE_CACHE else candidate.second,
            durationMs, translationText = translation
        )
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        MediaController.appContext = applicationContext

        cacheManager = RemoteTrackCacheManager(
            serviceScope = serviceScope,
            currentPlayer = { focusPlayer },
            isPlaybackStalled = { isPlaybackStalled },
            hasPendingNetworkRetry = { ::networkRecovery.isInitialized && networkRecovery.hasPendingNetworkRetry }
        )
        persistenceManager = PlaybackPersistenceManager(
            serviceScope = serviceScope,
            playerProvider = { focusPlayer },
            playCounts = playCounts
        )
        networkRecovery = PlaybackNetworkRecovery(
            context = this,
            serviceScope = serviceScope,
            playerProvider = { focusPlayer },
            onPauseCacheForError = { cacheManager.pauseFullTrackCacheOnError() },
            onPauseCacheForBuffering = { cacheManager.pauseFullTrackCacheForBuffering() },
            onScheduleCacheResume = { uri -> cacheManager.scheduleFullTrackCacheResume(uri) },
            onWaitingStateChanged = { player -> updateWaitingUi(player) }
        )
        metadataSync = RemoteTrackMetadataSync(
            serviceScope = serviceScope,
            localLyricsLoader = localLyricsLoader,
            onPrefetchNextTrack = { uri -> prefetchNextTrack(uri) },
            onStartFullTrackCache = { uri -> cacheManager.cacheRemainingTrack(uri) },
            onPreloadBackground = { key, thumb -> preloadNowPlayingBackground(this, key, thumb) }
        )

        val audioAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val cacheSizeBytes = SettingsLibrary.RemoteCacheSizeMB.toLong() * 1024L * 1024L
        val cache = RemoteTrackCacheStore.getOrCreateCache(this, cacheSizeBytes)
        val directFactory = RemoteDataSourceFactory(this, preferLocalDownload = true)
        val networkUpstreamFactory = RemoteDataSourceFactory(this, preferLocalDownload = false)
        if (cache != null) RemoteTrackCacheStore.pruneLocalCacheEntries(cache)
        cacheManager.attach(cache, networkUpstreamFactory)

        val playbackDataSourceFactory = if (cache != null) {
            CacheRoutingDataSourceFactory(
                directFactory,
                CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(networkUpstreamFactory),
                cache,
                contentLengthFallback = ::resolveRemoteContentLength
            )
        } else {
            directFactory
        }
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000,
                50_000,
                250,
                1_000
            )
            .build()

        val player = ExoPlayer.Builder(
            this,
            YosRenderFactory(this)
                .setEnableAudioFloatOutput(SettingsLibrary.AudioFloatOutput)
                .setEnableDecoderFallback(true)
                .setEnableAudioTrackPlaybackParams(SettingsLibrary.HardwareAudioTrackPlayBackParams)
                .setExtensionRendererMode(
                    when (SettingsLibrary.Codec) {
                        "Auto" -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                        "System" -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                        else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    }
                )
        )
            .setLoadControl(loadControl)
            .setLooper(PlaybackThread.looper)
            .setMediaSourceFactory(
                ProgressiveMediaSource.Factory(
                    playbackDataSourceFactory,
                    extractorsFactory
                ).setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy() {
                    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                        if (loadErrorInfo.exception is WebDavFileAccessException ||
                            loadErrorInfo.exception is RemoteFileNotFoundException
                        ) return C.TIME_UNSET
                        return super.getRetryDelayMsFor(loadErrorInfo)
                    }
                })
            )
            .setAudioAttributes(audioAttributes, SettingsLibrary.AudioAttributes)
            .setHandleAudioBecomingNoisy(true)
            .build()
        focusPlayer = player
        networkRecovery.registerNetworkMonitor()

        val forwardingPlayer = PlaybackForwardingPlayer(player)
        serviceScope.launch {
            MediaViewModelObject.repeatMode.intValue = player.repeatMode
            forwardingPlayer.addListener(ServicePlayerListener(player))
        }

        listenDurationJob?.cancel()
        listenDurationJob = serviceScope.launch {
            var persistTicks = 0
            while (isActive) {
                delay(1000)
                val uri = player.currentMediaItem?.localConfiguration?.uri ?: continue
                if (!player.isPlaying || FadeExo.isPausePending) continue
                if (SettingsLibrary.ListenHistory) {
                    ListenStatsLibrary.addListenDuration(uri.toString(), 1000L)
                }
                // Crossing halfway during uninterrupted playback emits no Media3 event.
                if (countPlayIfDue(player, uri) || ++persistTicks >= 5) {
                    persistTicks = 0
                    persistenceManager.saveStatusOnlyAsync(delayMs = 0)
                }
                maybeStartCrossfade(player)
            }
        }
        networkRecovery.startStallWatchdog(player)

        val sessionCallback = YosMediaSessionCallback(player)
        mediaSession = MediaSession
            .Builder(this, forwardingPlayer)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setShowPlayButtonIfPlaybackIsSuppressed(true)
            .setCallback(sessionCallback)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelID,
                "Flamingo Media Control",
                NotificationManager.IMPORTANCE_NONE
            ).apply {
                description = "Flamingo Media Control Notification Channel"
                enableVibration(false)
                vibrationPattern = longArrayOf(0)
                setSound(null, null)
            }
            val notificationManager = ContextCompat.getSystemService(this, NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(notificationID)
            .setChannelId(channelID)
            .build()
        notificationProvider.setSmallIcon(R.drawable.flamingo_icon_notification)
        setMediaNotificationProvider(
            TickerMediaNotificationProvider(notificationProvider) { tickerLyric }
        )
        statusBarLyricsPublisher = StatusBarLyricsPublisher(
            context = this,
            scope = serviceScope,
            trackKeyProvider = { musicPlaying.value?.uri?.toString() },
            positionProvider = { player.currentPosition },
            playingProvider = { player.isPlaying },
            trackInfoProvider = {
                musicPlaying.value?.let { music ->
                    LyricTrackInfo(
                        title = music.title ?: "",
                        artist = music.artists ?: "",
                        mediaId = music.mediaId ?: music.uri?.toString().orEmpty(),
                        mediaUri = music.uri?.toString().orEmpty(),
                        durationMs = music.duration
                    )
                }
            },
            mediaSessionPublisher = { line, subtitle, lyricInfo ->
                publishMediaSessionLyrics(forwardingPlayer, line, subtitle, lyricInfo)
            },
            tickerPublisher = { line ->
                if (tickerLyric != line) {
                    tickerLyric = line
                    serviceScope.launch(Dispatchers.Main.immediate) {
                        if (mediaSession != null) triggerNotificationUpdate()
                    }
                }
            }
        )
        instance = this
        setCustomButtons()
        statusBarLyricsPublisher.start()
    }

    @OptIn(UnstableApi::class)
    private inner class PlaybackForwardingPlayer(private val player: ExoPlayer) : ForwardingPlayer(player) {
        private val remoteSchemes = setOf("http", "https", "webdav", "smb", "alist")

        override fun prepare() {
            val uri = player.currentMediaItem?.localConfiguration?.uri
            val retryRemote = player.playerError != null &&
                uri?.scheme in remoteSchemes &&
                !OfflineDownloadManager.isDownloaded(uri.toString())
            if (retryRemote) {
                networkRecovery.cancelNetworkPlaybackRetry()
                serviceScope.launch {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        yos.music.player.data.remote.RemoteServerManager.onNetworkRestored()
                    }
                    if (player.currentMediaItem?.localConfiguration?.uri == uri) {
                        player.prepare()
                    }
                }
            } else {
                super.prepare()
            }
        }

        override fun play() {
            val uri = player.currentMediaItem?.localConfiguration?.uri
            val retryRemote = player.playerError != null &&
                uri?.scheme in remoteSchemes &&
                !OfflineDownloadManager.isDownloaded(uri.toString())
            if (retryRemote) {
                prepare()
                player.playWhenReady = true
                MediaViewModelObject.isPlaying.value = true
            } else {
                with(FadeExo) { player.fadePlay() }
            }
        }

        override fun pause() {
            cancelCrossfade(player)
            with(FadeExo) { player.fadePause() }
        }

        override fun seekTo(positionMs: Long) {
            cancelCrossfade(player)
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            cancelCrossfade(player)
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekTo(mediaItemIndex, positionMs)
        }

        override fun seekBack() {
            cancelCrossfade(player)
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekBack()
        }

        override fun seekForward() {
            cancelCrossfade(player)
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekForward()
        }

        // MediaSessionService.onTaskRemoved queries and pauses sessions on Main.
        // Never block Main behind the player's legacy queue publication.
        override fun isPlaying(): Boolean =
            if (PlaybackThread.isCurrent()) player.isPlaying else playingOnTaskRemoval

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (PlaybackThread.isCurrent()) {
                player.playWhenReady = playWhenReady
            } else {
                serviceScope.launch { player.playWhenReady = playWhenReady }
            }
        }

        override fun getAvailableCommands(): Player.Commands =
            resolveWanderAvailableCommands(
                base = super.getAvailableCommands(),
                wanderMode = MediaController.wanderMode.value
            )

        override fun isCommandAvailable(command: Int): Boolean =
            resolveWanderCommandAvailable(
                command = command,
                wanderMode = MediaController.wanderMode.value,
                fallback = { super.isCommandAvailable(it) }
            )

        override fun seekToPreviousMediaItem() {
            if (!MediaController.wanderMode.value) super.seekToPreviousMediaItem()
        }

        override fun seekToPrevious() {
            if (!MediaController.wanderMode.value) super.seekToPrevious()
        }

        override fun hasPreviousMediaItem(): Boolean =
            !MediaController.wanderMode.value && super.hasPreviousMediaItem()

        override fun hasNextMediaItem(): Boolean =
            MediaController.wanderMode.value || super.hasNextMediaItem()

        override fun seekToNextMediaItem() {
            if (MediaController.wanderMode.value) {
                MediaController.wanderSkipToNext()
            } else super.seekToNextMediaItem()
        }

        override fun seekToNext() {
            if (MediaController.wanderMode.value) {
                MediaController.wanderSkipToNext()
            } else super.seekToNext()
        }
    }

    @OptIn(UnstableApi::class)
    private inner class ServicePlayerListener(private val player: ExoPlayer) : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            metadataSync.onTracksChanged(player, tracks)
        }

        override fun onMediaMetadataChanged(metadata: MediaMetadata) {
            super.onMediaMetadataChanged(metadata)
            metadataSync.onMediaMetadataChanged(metadata)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                serviceScope.launch(Dispatchers.Main.immediate) { SleepTimerManager.onManualPause() }
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            MediaViewModelObject.repeatMode.intValue = repeatMode
            setCustomButtons()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playingOnTaskRemoval = isPlaying
            super.onIsPlayingChanged(isPlaying)
            syncPlaybackUiState(player)
        }

        override fun onPlayerError(error: PlaybackException) {
            android.util.Log.e("Flamingo", "播放错误: ${error.errorCodeName}", error)
            super.onPlayerError(error)
            networkRecovery.handlePlayerError(player, error)
            syncPlaybackUiState(player)
            val denied = error.cause as? WebDavFileAccessException
            if (denied != null && player.playWhenReady && !FadeExo.isPausePending) {
                serviceScope.launch(Dispatchers.Main.immediate) {
                    Toast.makeText(applicationContext, denied.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            networkRecovery.cancelStaleRetryIfNeeded(player)
            if (events.containsAny(
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION
                )
            ) {
                networkRecovery.onPlaybackStateSample(player)
            }
            val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
            if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady && !FadeExo.isPausePending) {
                cacheManager.pauseFullTrackCacheForBuffering()
            } else if (player.playbackState == Player.STATE_READY && !isPlaybackStalled && !networkRecovery.hasPendingNetworkRetry) {
                currentUri?.let { cacheManager.scheduleFullTrackCacheResume(it) }
            }
            if (events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                    Player.EVENT_PLAYER_ERROR,
                    Player.EVENT_MEDIA_ITEM_TRANSITION
                )
            ) {
                syncPlaybackUiState(player)
            } else {
                updateWaitingUi(player)
            }
            super.onEvents(player, events)

            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) {
                val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
                SleepTimerManager.checkFinishCurrentSong(currentUri)
                if (MediaController.wanderMode.value && !SleepTimerManager.isFinishingAfterCurrentSong()) {
                    MediaController.wanderSkipToNext()
                }
            }

            if (events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED
                )
            ) {
                // Player state and track changes do not rebuild the queue.
                // A pending queue replacement is detected by snapshot identity.
                persistenceManager.saveStatusOnlyAsync(delayMs = 200)
            } else if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                persistenceManager.saveStatusOnlyAsync(delayMs = 300)
            } else if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                persistenceManager.onTimelineChanged()
            }
            val uri = player.currentMediaItem?.localConfiguration?.uri
            if (uri != null && countPlayIfDue(player, uri)) {
                // Flush the count marker now, retaining any pending queue save.
                persistenceManager.saveStatusOnlyAsync()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            MediaController.currentQueueIndex.intValue = if (mediaItem == null) -1 else player.currentMediaItemIndex
            bufferingDelayJob?.cancel()
            bufferingDelayJob = null
            if (MediaViewModelObject.isBuffering.value && isCurrentTrackLocalOrDownloaded(player)) {
                MediaViewModelObject.isBuffering.value = false
            }
            crossfadeJob?.cancel()
            crossfadeJob = null
            ReplayGainController.updateTrackTags(null)
            val fadeInMs = pendingCrossfadeInMs
            pendingCrossfadeInMs = 0L
            if (fadeInMs > 0L && player.playWhenReady && mediaItem != null) {
                startCrossfadeIn(player, fadeInMs, mediaItem.localConfiguration?.uri?.toString())
            } else if (!FadeExo.isFadeRunning && player.volume < 0.99f) {
                player.volume = 1f
            }
            nextTrackJob?.cancel()
            nextTrackKey = null
            cacheManager.onTrackChanged()
            networkRecovery.onTrackChanged()
            val newUri = mediaItem?.localConfiguration?.uri?.toString()
            playCounts.onTransition(
                newUri,
                playlistChanged = reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            )
            RemoteRetryManager.onTrackChanged(newUri)
            serviceScope.launch(Dispatchers.Main.immediate) { SleepTimerManager.onTrackChanged(newUri, reason) }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                SleepTimerManager.checkFinishCurrentSong(newUri)
            }
            if (mediaItem != null) {
                metadataSync.handleTrackTransition(mediaItem)
                if (MediaController.wanderMode.value) {
                    MediaController.ensureRadioLookahead()
                }
            } else {
                metadataSync.cancelTagExtract()
            }
            super.onMediaItemTransition(mediaItem, reason)
        }
    }

    @OptIn(UnstableApi::class)
    private inner class YosMediaSessionCallback(private val player: ExoPlayer) : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(wanderPrevious, Bundle.EMPTY))
                .add(SessionCommand(shuffleMode, Bundle.EMPTY))
                .add(SessionCommand(repeatMode, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == wanderPrevious) {
                // Disabled placeholder button in Wander mode; keep as a no-op.
            } else if (customCommand.customAction == shuffleMode) {
                toggleShuffle()
                setCustomButtons()
            } else if (customCommand.customAction == repeatMode) {
                if (!MediaController.wanderMode.value) {
                    player.repeatMode = when (player.repeatMode) {
                        REPEAT_MODE_OFF -> REPEAT_MODE_ALL
                        REPEAT_MODE_ALL -> REPEAT_MODE_ONE
                        else -> REPEAT_MODE_OFF
                    }
                }
                setCustomButtons()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun publishMediaSessionLyrics(
        player: Player,
        line: String?,
        subtitle: String?,
        lyricInfo: String?
    ) {
        val index = player.currentMediaItemIndex.takeIf { it >= 0 } ?: return
        val current = player.currentMediaItem ?: return
        val music = musicPlaying.value
        val title = line ?: music?.title ?: current.mediaMetadata.title
        val artist = subtitle ?: music?.artists ?: current.mediaMetadata.artist
        val oldExtras = current.mediaMetadata.extras
        val extras = Bundle(oldExtras ?: Bundle.EMPTY).apply {
            if (SettingsLibrary.ColorOsLockScreenLyricEnabled && !lyricInfo.isNullOrBlank()) {
                putString("lyricInfo", lyricInfo)
            } else {
                remove("lyricInfo")
            }
        }
        if (current.mediaMetadata.title == title &&
            current.mediaMetadata.artist == artist &&
            oldExtras?.getString("lyricInfo") == extras.getString("lyricInfo")
        ) return

        val metadata = current.mediaMetadata.buildUpon()
            .setTitle(title)
            .setArtist(artist)
            .setExtras(extras)
            .build()
        player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(metadata).build())
    }

    private fun cancelCrossfade(player: ExoPlayer) {
        val hadJob = crossfadeJob != null || pendingCrossfadeInMs > 0L
        crossfadeJob?.cancel()
        crossfadeJob = null
        pendingCrossfadeInMs = 0L
        if (hadJob && !FadeExo.isFadeRunning) {
            player.volume = 1f
        }
    }

    private fun maybeStartCrossfade(player: ExoPlayer) {
        if (crossfadeJob?.isActive == true || FadeExo.isPausePending) return
        val crossfadeSec = SettingsLibrary.CrossfadeDurationSec
        if (crossfadeSec <= 0) return
        val durationMs = player.duration
        val halfFadeMs = effectiveHalfFadeMs(crossfadeSec, durationMs)
        if (halfFadeMs <= 0L) return
        val remainingMs = durationMs - player.currentPosition
        if (remainingMs !in 300L..(halfFadeMs + 250L)) return

        val queue = playingMusicList.value
        val curIdx = player.currentMediaItemIndex
        val current = queue?.getOrNull(curIdx) ?: musicPlaying.value
        val isWander = MediaController.wanderMode.value
        val next = when {
            isWander -> queue?.getOrNull(curIdx + 1) ?: current
            queue != null && curIdx >= 0 -> queue.getOrNull(curIdx + 1)
                ?: queue.firstOrNull().takeIf { player.repeatMode == REPEAT_MODE_ALL }
            else -> null
        }
        val shouldFade = if (isWander) {
            !SleepTimerManager.isFinishingAfterCurrentSong()
        } else {
            shouldApplyCrossfade(
                crossfadeSec = crossfadeSec,
                current = current,
                next = next,
                isShuffled = MediaController.shuffleEnabled.value,
                repeatMode = player.repeatMode,
                albumDisableEnabled = SettingsLibrary.CrossfadeDisableForAlbum,
                sleepFinishingTrack = SleepTimerManager.isFinishingAfterCurrentSong()
            )
        }
        if (!shouldFade) return

        val startUri = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: return
        val actualFadeMs = minOf(halfFadeMs, remainingMs - 150L).coerceAtLeast(300L)
        val steps = (actualFadeMs / 50L).toInt().coerceAtLeast(4)
        val stepMs = actualFadeMs / steps
        crossfadeJob = serviceScope.launch {
            try {
                for (i in 1..steps) {
                    delay(stepMs)
                    if (!player.isPlaying || FadeExo.isPausePending ||
                        player.currentMediaItem?.localConfiguration?.uri?.toString() != startUri
                    ) {
                        if (!FadeExo.isFadeRunning) player.volume = 1f
                        return@launch
                    }
                    player.volume = crossfadeCurve(i.toFloat() / steps.toFloat()).coerceIn(0f, 1f)
                }
                if (player.isPlaying && player.currentMediaItem?.localConfiguration?.uri?.toString() == startUri) {
                    pendingCrossfadeInMs = actualFadeMs
                    if (MediaController.wanderMode.value) {
                        MediaController.wanderSkipToNext()
                    } else if (player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                    } else {
                        pendingCrossfadeInMs = 0L
                        player.volume = 1f
                    }
                } else if (!FadeExo.isFadeRunning) {
                    player.volume = 1f
                }
            } finally {
                if (crossfadeJob === coroutineContext[Job]) crossfadeJob = null
            }
        }
    }

    private fun startCrossfadeIn(player: ExoPlayer, fadeInMs: Long, trackUri: String?) {
        val steps = (fadeInMs / 50L).toInt().coerceAtLeast(4)
        val stepMs = fadeInMs / steps
        player.volume = 0f
        crossfadeJob = serviceScope.launch {
            try {
                for (i in 1..steps) {
                    delay(stepMs)
                    if (FadeExo.isPausePending ||
                        (trackUri != null && player.currentMediaItem?.localConfiguration?.uri?.toString() != trackUri)
                    ) {
                        if (!FadeExo.isFadeRunning) player.volume = 1f
                        return@launch
                    }
                    player.volume = (1f - crossfadeCurve(i.toFloat() / steps.toFloat())).coerceIn(0f, 1f)
                }
                player.volume = 1f
            } finally {
                if (crossfadeJob === coroutineContext[Job]) crossfadeJob = null
            }
        }
    }

    override fun onDestroy() {
        // Unregister the session ID now so an immediate rebind can create its
        // replacement. Media3 posts the listener teardown to the player looper.
        if (instance === this) instance = null
        mediaSession?.let { session ->
            removeSession(session)
            session.release()
        }
        mediaSession = null
        PlaybackThread.handler.post {
            networkRecovery.destroy()
            cacheManager.destroy()
            metadataSync.cancelTagExtract()
            listenDurationJob?.cancel()
            bufferingDelayJob?.cancel()
            bufferingDelayJob = null
            crossfadeJob?.cancel()
            crossfadeJob = null
            pendingCrossfadeInMs = 0L
            if (::statusBarLyricsPublisher.isInitialized) statusBarLyricsPublisher.stop()
            localLyricsLoader.cancel()
            MediaController.refreshJob?.cancel()
            MediaViewModelObject.isBuffering.value = false
            RemoteRetryManager.clearPlaybackRetries()
            serviceScope.cancel()
            FadeExo.cancelAnimator()
            try {
                persistenceManager.saveDataSync()
                ListenStatsLibrary.flush()
            } finally {
                focusPlayer?.release()
                focusPlayer = null
            }
        }
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Ongoing playback can outlive the task. Final teardown is ordered on the same looper.
        serviceScope.launch(Dispatchers.IO) { ListenStatsLibrary.flush() }
        persistenceManager.saveDataNow()
        super.onTaskRemoved(rootIntent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    companion object {
        @Volatile var instance: YosPlaybackService? = null

        fun removeCachedResources(resourceKeys: Collection<String>) =
            RemoteTrackCacheStore.removeCachedResources(resourceKeys)

        fun clearCachedResources() =
            RemoteTrackCacheStore.clearCachedResources()

        fun getCachedResourceBytes(): Long =
            RemoteTrackCacheStore.getCachedResourceBytes()

        fun cachedContentLength(key: String): Long =
            RemoteTrackCacheStore.cachedContentLength(key)

        fun cachedBytesFromStart(key: String): Long =
            RemoteTrackCacheStore.cachedBytesFromStart(key)

        fun cachedTotalBytes(key: String): Long =
            RemoteTrackCacheStore.cachedTotalBytes(key)

        fun cachedDisplayBytes(key: String, contentLength: Long): Long =
            RemoteTrackCacheStore.cachedDisplayBytes(key, contentLength)

        fun cachedRanges(key: String): List<CacheCompletionUtils.ByteRange> =
            RemoteTrackCacheStore.cachedRanges(key)

        fun materializeCachedFile(key: String, destination: File): Boolean =
            RemoteTrackCacheStore.materializeCachedFile(key, destination)
    }
}
