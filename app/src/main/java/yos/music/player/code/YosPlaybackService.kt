package yos.music.player.code

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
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
import yos.music.player.MainActivity
import yos.music.player.R
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.toggleShuffle
import yos.music.player.code.datasource.CacheRoutingDataSourceFactory
import yos.music.player.code.datasource.RemoteDataSourceFactory
import yos.music.player.code.utils.lrc.LocalLyricsLoader
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LyricTrackInfo
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.StatusBarLyricsPublisher
import yos.music.player.code.utils.lrc.chooseLyricCandidate
import yos.music.player.code.utils.player.CacheCompletionUtils
import yos.music.player.code.utils.player.FadeExo
import yos.music.player.code.utils.player.playbackIsWaiting
import yos.music.player.code.utils.player.resolveUiPlayingState
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.RemoteRetryManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.ui.widgets.effects.preloadNowPlayingBackground
import yos.music.player.ui.widgets.nowPlayingArtworkRequest
import yos.music.player.ui.widgets.nowPlayingArtworkWidth
import java.io.File

class YosPlaybackService : MediaSessionService() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceJob)

    private var focusPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var listenDurationJob: Job? = null
    private lateinit var statusBarLyricsPublisher: StatusBarLyricsPublisher
    @Volatile private var tickerLyric: String? = null

    private val localLyricsLoader by lazy { LocalLyricsLoader(this, serviceScope) }

    private val notificationID = 1145
    private val channelID = "YosMediaControllerChannel"
    private val shuffleMode = "shuffle_mode"
    private val repeatMode = "repeat_mode"

    private lateinit var cacheManager: RemoteTrackCacheManager
    private lateinit var persistenceManager: PlaybackPersistenceManager
    private val playCounts = PlaybackCountTracker()
    private lateinit var networkRecovery: PlaybackNetworkRecovery
    private lateinit var metadataSync: RemoteTrackMetadataSync

    internal val isPlaybackStalled: Boolean
        get() = if (::networkRecovery.isInitialized) networkRecovery.isPlaybackStalled else false

    internal fun currentPlayerForUi(): Player? = focusPlayer

    fun startFullTrackCacheNow(uriString: String) {
        if (::cacheManager.isInitialized) cacheManager.startFullTrackCacheNow(uriString)
    }

    fun pauseFullTrackCacheForSeek() {
        if (::cacheManager.isInitialized) cacheManager.pauseFullTrackCacheForSeek()
    }

    fun pauseFullTrackCacheForEdit() {
        if (::cacheManager.isInitialized) cacheManager.pauseFullTrackCacheForEdit()
    }

    fun resumeFullTrackCacheAfterEdit() {
        if (::cacheManager.isInitialized) cacheManager.resumeFullTrackCacheAfterEdit()
    }

    @OptIn(UnstableApi::class)
    fun updateAudioFocusHandling(enabled: Boolean) {
        focusPlayer?.let { it.setAudioAttributes(it.audioAttributes, enabled) }
    }

    internal fun beginPlayCount(uri: Uri?, positionMs: Long = 0L, counted: Boolean? = false) {
        if (uri != null) playCounts.restore(uri.toString(), positionMs, counted)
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
            ListenStatsLibrary.onValidPlay(uri.toString())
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

    fun saveDataSync() {
        if (::persistenceManager.isInitialized) persistenceManager.saveDataSync()
    }

    @OptIn(UnstableApi::class)
    fun setCustomButtons(player: Player) {
        val session = mediaSession ?: return
        session.setCustomLayout(
            buildMediaSessionCustomButtons(player, shuffleMode, repeatMode)
        )
        session.setSessionExtras(
            buildWanderSessionExtras(MediaController.wanderMode.value)
        )
    }

    private fun updateWaitingUi(player: Player) {
        MediaViewModelObject.isBuffering.value = playbackIsWaiting(
            player.playWhenReady,
            FadeExo.isPausePending,
            player.playbackState == Player.STATE_BUFFERING,
            ::networkRecovery.isInitialized && networkRecovery.hasPendingNetworkRetry,
            isPlaybackStalled
        )
    }

    internal fun syncPlaybackUiState(player: Player? = focusPlayer) {
        val p = player ?: return
        if (!p.playWhenReady && !FadeExo.isPausePending && FadeExo.isFadeRunning) {
            FadeExo.cancelAnimator()
        }
        if (p.isPlaying) {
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
        val index = queue.indexOfFirst { it.uri?.toString() == currentUri }
        if (index < 0) return
        val next = queue.getOrNull(index + 1)
            ?: queue.firstOrNull().takeIf { mediaControl?.repeatMode == REPEAT_MODE_ALL }
            ?: return
        val key = next.uri?.toString() ?: return
        val thumb = OfflineDownloadManager.getLocalCoverUri(key) ?: next.thumb ?: return
        val width = nowPlayingArtworkWidth(this)
        Coil.imageLoader(this).enqueue(nowPlayingArtworkRequest(this, thumb, width))
        preloadNowPlayingBackground(this, key, thumb)
        val localDownload = OfflineDownloadManager.getDownloadedFile(key)
        if (next.serverId == null) {
            next.uri?.path?.let { path ->
                localLyricsLoader.prefetchNext(key, path, next.duration)
            }
        } else if (localDownload != null) {
            val dlRecord = OfflineDownloadManager.getRecord(key)
            val cached = RemoteTagDatabase.get(key)
            serviceScope.launch(Dispatchers.IO) {
                val sidecar = dlRecord?.localSidecarLyricPath
                    ?.let { File(it) }
                    ?.takeIf { it.isFile && it.length() > 0L }
                    ?.let { runCatching { yos.music.player.code.utils.lrc.LyricsTextDecoder.decode(it.readBytes()) }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }
                    ?: cached?.sidecarLyrics
                val translation = dlRecord?.localTranslationLyricPath
                    ?.let { File(it) }
                    ?.takeIf { it.isFile && it.length() > 0L }
                    ?.let { runCatching { yos.music.player.code.utils.lrc.LyricsTextDecoder.decode(it.readBytes()) }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }
                    ?: cached?.translationLyrics
                val embedded = runCatching {
                    AudioMetadataUtils.extractEmbeddedLyrics(localDownload.absolutePath)
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: cached?.lyrics
                val candidate = chooseLyricCandidate(embedded, sidecar)
                if (candidate != null) {
                    LyricsController.cacheRawLyrics(
                        key, candidate.first, candidate.second, next.duration,
                        translationText = translation
                    )
                }
            }
        } else {
            val cached = RemoteTagDatabase.get(key)
            val candidate = chooseLyricCandidate(cached?.lyrics, cached?.sidecarLyrics)
            if (candidate != null) {
                val translation = cached?.translationLyrics
                serviceScope.launch(Dispatchers.IO) {
                    LyricsController.cacheRawLyrics(
                        key, candidate.first, LyricSource.REMOTE_CACHE, next.duration,
                        translationText = translation
                    )
                }
            }
            if (::cacheManager.isInitialized) cacheManager.prefetchAudioHead(key)
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        MediaController.appContext = this

        cacheManager = RemoteTrackCacheManager(
            serviceScope = serviceScope,
            currentPlayer = { focusPlayer },
            isPlaybackStalled = { isPlaybackStalled },
            hasPendingNetworkRetry = { ::networkRecovery.isInitialized && networkRecovery.hasPendingNetworkRetry }
        )
        persistenceManager = PlaybackPersistenceManager(
            serviceScope = serviceScope,
            playerProvider = { mediaSession?.player ?: mediaControl },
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
        val upstreamFactory = RemoteDataSourceFactory(this)
        if (cache != null) RemoteTrackCacheStore.pruneLocalCacheEntries(cache)
        cacheManager.attach(cache, upstreamFactory)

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
            .setMediaSourceFactory(
                ProgressiveMediaSource.Factory(
                    if (cache != null) {
                        CacheRoutingDataSourceFactory(
                            upstreamFactory,
                            CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstreamFactory),
                            cache
                        )
                    } else {
                        upstreamFactory
                    }
                )
            )
            .setAudioAttributes(audioAttributes, SettingsLibrary.AudioAttributes)
            .setHandleAudioBecomingNoisy(true)
            .build()
        focusPlayer = player
        networkRecovery.registerNetworkMonitor()

        val forwardingPlayer = PlaybackForwardingPlayer(player)
        MediaViewModelObject.repeatMode.intValue = player.repeatMode
        forwardingPlayer.addListener(ServicePlayerListener(player))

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
        setCustomButtons(forwardingPlayer)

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
                    mediaSession?.let { onUpdateNotification(it, false) }
                }
            }
        ).also { it.start() }
    }

    @OptIn(UnstableApi::class)
    private inner class PlaybackForwardingPlayer(private val player: ExoPlayer) : ForwardingPlayer(player) {
        override fun prepare() {
            val uri = player.currentMediaItem?.localConfiguration?.uri
            val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb") &&
                !OfflineDownloadManager.isDownloaded(uri.toString())
            if (isRemote && player.playerError != null) {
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
            val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb") &&
                !OfflineDownloadManager.isDownloaded(uri.toString())
            if (isRemote && player.playerError != null) {
                prepare()
                player.playWhenReady = true
                MediaViewModelObject.isPlaying.value = true
            } else {
                with(FadeExo) { player.fadePlay() }
            }
        }

        override fun pause() {
            with(FadeExo) { player.fadePause() }
        }

        override fun seekTo(positionMs: Long) {
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekTo(positionMs)
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekTo(mediaItemIndex, positionMs)
        }

        override fun seekBack() {
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekBack()
        }

        override fun seekForward() {
            cacheManager.pauseFullTrackCacheForSeek()
            super.seekForward()
        }

        override fun isPlaying(): Boolean = player.isPlaying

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
                SleepTimerManager.onManualPause()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            MediaViewModelObject.repeatMode.intValue = repeatMode
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            super.onIsPlayingChanged(isPlaying)
            syncPlaybackUiState(player)
        }

        override fun onPlayerError(error: PlaybackException) {
            android.util.Log.e("Flamingo", "播放错误: ${error.errorCodeName}", error)
            super.onPlayerError(error)
            networkRecovery.handlePlayerError(player, error)
            syncPlaybackUiState(player)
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
                persistenceManager.saveDataWithDelay()
            } else if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                persistenceManager.saveStatusOnlyAsync(delayMs = 300)
            }
            val uri = player.currentMediaItem?.localConfiguration?.uri
            if (uri != null && countPlayIfDue(player, uri)) {
                // Flush the count marker now, retaining any pending queue save.
                persistenceManager.saveStatusOnlyAsync()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            cacheManager.onTrackChanged()
            networkRecovery.onTrackChanged()
            val newUri = mediaItem?.localConfiguration?.uri?.toString()
            playCounts.onTransition(
                newUri,
                playlistChanged = reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            )
            RemoteRetryManager.onTrackChanged(newUri)
            SleepTimerManager.onTrackChanged(newUri, reason)
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                SleepTimerManager.checkFinishCurrentSong(newUri)
            }
            if (mediaItem != null) {
                metadataSync.handleTrackTransition(mediaItem)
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
            if (customCommand.customAction == shuffleMode) {
                toggleShuffle()
                setCustomButtons(player)
            } else if (customCommand.customAction == repeatMode) {
                if (!MediaController.wanderMode.value) {
                    player.repeatMode = when (player.repeatMode) {
                        REPEAT_MODE_OFF -> REPEAT_MODE_ALL
                        REPEAT_MODE_ALL -> REPEAT_MODE_ONE
                        else -> REPEAT_MODE_OFF
                    }
                }
                setCustomButtons(player)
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

    override fun onDestroy() {
        networkRecovery.destroy()
        focusPlayer = null
        cacheManager.destroy()
        metadataSync.cancelTagExtract()
        listenDurationJob?.cancel()
        ListenStatsLibrary.flush()
        if (::statusBarLyricsPublisher.isInitialized) statusBarLyricsPublisher.stop()
        localLyricsLoader.cancel()
        MediaController.refreshJob?.cancel()
        instance = null
        MediaViewModelObject.isBuffering.value = false
        RemoteRetryManager.clearPlaybackRetries()
        persistenceManager.saveDataSync()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        FadeExo.cancelAnimator()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        ListenStatsLibrary.flush()
        persistenceManager.saveDataSync()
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
