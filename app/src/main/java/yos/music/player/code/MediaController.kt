package yos.music.player.code

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import yos.music.player.code.datasource.RemoteDataSourceFactory
import java.io.File
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import yos.music.player.MainActivity
import yos.music.player.R
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.mediaSession
import yos.music.player.code.MediaController.uiRefreshTrigger
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.shuffleEnabled
import yos.music.player.code.MediaController.toggleShuffle
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LocalLyricsLoader
import yos.music.player.code.utils.lrc.LyricTrackInfo
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.StatusBarLyricsPublisher
import yos.music.player.code.utils.player.FadeExo
import yos.music.player.code.utils.player.PlaybackStallAction
import yos.music.player.code.utils.player.PlaybackStallWatchdog
import yos.music.player.code.utils.player.playbackIsWaiting
import yos.music.player.code.utils.player.retryableNetworkPlaybackFailure
import yos.music.player.code.utils.player.networkPlaybackRetryDelayMs
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.MusicLibrary.toYosMediaItem
import yos.music.player.data.libraries.toUriStrings
import yos.music.player.data.libraries.PlayListV1
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.uri
import yos.music.player.data.objects.MainViewModelObject
import yos.music.player.data.objects.MediaViewModelObject

@Stable
object MediaController {
    @Stable
    val mainMusicList: List<YosMediaItem>
        get() = MusicLibrary.songs

    @Stable
    var playingMusicList = mutableStateOf<List<YosMediaItem>?>(null)

    @Stable
    var mediaControl: MediaController? = null

    @Stable
    var musicPlaying = mutableStateOf<YosMediaItem?>(null)

    @Stable
    var mediaSession: MediaSession? = null

    @Stable
    var appContext: android.content.Context? = null

    /** 全局 UI 刷新计数器——扫描器/播放回调更新标签/歌词/封面后自增 */
    @Volatile var uiRefreshTrigger = 0

    /** 当前正在追踪播放次数的歌曲 URI（切歌时重置，过半后计数并清空） */
    internal var countingUri: String? = null

    /** 应用层随机播放标志。ExoPlayer 始终工作在顺序模式。 */
    @Stable
    var shuffleEnabled = mutableStateOf(false)

    /**
     * 漫游模式：队列只保留当前一首，下一首由随机算法产生（不重复），禁用上一首。
     * 任何普通 prepare 调用都会退出漫游模式。使用 Compose 状态以便 UI 置灰上一首按钮。
     */
    val wanderMode = mutableStateOf(false)

    /** 漫游会话中已播放过的 URI，全部播完后重新开始一轮 */
    private val wanderPlayedUris = mutableSetOf<String>()

    /** 漫游随机算法：排除本会话已播曲目；全部播过后清空重来 */
    private fun pickNextWanderTrack(currentUri: String?): YosMediaItem? {
        val songs = MusicLibrary.songs
        if (songs.isEmpty()) return null
        currentUri?.let { wanderPlayedUris.add(it) }
        val candidates = songs.filter { it.uri?.toString() !in wanderPlayedUris }
        val pool = if (candidates.isEmpty()) {
            wanderPlayedUris.clear()
            songs
        } else candidates
        return pool.random()
    }

    /** 开始漫游：随机选一首立即播放 */
    suspend fun startWander() {
        prepareMutex.withLock {
            val songs = MusicLibrary.songs
            if (songs.isEmpty()) return@withLock
            wanderMode.value = true
            wanderPlayedUris.clear()
            val first = songs.random()
            first.uri?.toString()?.let { wanderPlayedUris.add(it) }
            shuffleEnabled.value = false
            sourceMusicList = listOf(first)
            val item = first.toMediaItem()
            withContext(Dispatchers.Main) {
                playingMusicList.value = listOf(first)
                mediaControl?.shuffleModeEnabled = false
                mediaControl?.repeatMode = REPEAT_MODE_OFF
                mediaControl?.setMediaItems(listOf(item), 0, 0L)
                mediaControl?.prepare()
                mediaControl?.fadePlay()
                musicPlaying.value = first
                mediaControl?.let { YosPlaybackService.instance?.setCustomButtons(it) }
            }
            countingUri = first.uri?.toString()
            syncState()
        }
    }

    /** 统一的“下一首”入口：普通模式走队列，漫游模式立即触发下一次漫游选曲（暂停/缓冲态亦可） */
    fun skipToNext() {
        if (wanderMode.value) {
            wanderSkipToNext()
        } else {
            CoroutineScope(Dispatchers.Main.immediate).launch {
                mediaControl?.seekToNextMediaItem()
            }
        }
    }

    /** 漫游中切换下一首（点下一首按钮或当前曲目自然播完） */
    fun wanderSkipToNext() {
        CoroutineScope(Dispatchers.Main.immediate).launch {
            prepareMutex.withLock {
                if (!wanderMode.value) return@withLock
                val next = pickNextWanderTrack(musicPlaying.value?.uri?.toString()) ?: return@withLock
                next.uri?.toString()?.let { wanderPlayedUris.add(it) }
                val mc = mediaControl ?: return@withLock
                mc.addMediaItem(next.toMediaItem())
                if (mc.mediaItemCount > 1) mc.removeMediaItem(0)
                mc.prepare()
                mc.fadePlay()
                playingMusicList.value = listOf(next)
                sourceMusicList = listOf(next)
                countingUri = next.uri?.toString()
                musicPlaying.value = next
                syncState()
            }
        }
    }

    /** 原始播放列表（未打乱），用于关闭随机时恢复自然顺序 */
    var sourceMusicList: List<YosMediaItem>? = null

    internal val restoredPlayStatus = mutableStateOf<PlayStatus?>(null)

    internal fun livePlayer(): Player? =
        YosPlaybackService.instance?.currentPlayerForUi() ?: mediaControl

    internal fun isActivelyPlaying(): Boolean {
        val p = livePlayer() ?: return false
        return p.isPlaying && YosPlaybackService.instance?.isPlaybackStalled != true
    }

    internal fun playbackProgress(): yos.music.player.code.utils.player.PlaybackProgressSnapshot {
        val live = livePlayer()?.takeIf { it.currentMediaItem != null }
        val song = musicPlaying.value
        val restored = restoredPlayStatus.value?.takeIf { it.music?.uri == song?.uri }
        val uriStr = song?.uri?.toString()
        val duration = live?.duration?.takeIf { it > 0L } ?: song?.duration ?: 0L
        // 已缓存进度只对远程曲目有意义：本地文件读取是瞬时的，不展示额外缓冲层（下方 uriStr
        // 为空/本地时 bufferedMs 为 null，snapshot 内退化为与播放位置一致，不出现额外层）。
        // 用缓存自身记录的「已缓存总字节数（不要求从头连续）/ 文件总大小」换算时长——
        // 这才反映后台整曲缓存任务的真实下载进度。注意：不能用「从头连续」字节数，
        // 那个指标受 ExoPlayer 自己持有的前沿写锁限制，只会随播放推进而不是随下载推进，
        // 会让缓存条长期卡住不动直到播放追上来；参见 cachedTotalBytes 的详细注释。
        // 文件总大小暂未知（如刚切到新曲目、还没捕获到 Content-Length）时，退回 ExoPlayer 的
        // 实时预读位置，给一个近似值，避免完全没有缓冲指示。
        val bufferedMs = uriStr?.takeIf { yos.music.player.data.remote.RemoteUri.parseServerId(it) != null }?.let { key ->
            val contentLength = YosPlaybackService.cachedContentLength(key)
            if (contentLength > 0L && duration > 0L) {
                // UI 缓冲条叠加后台长流在途字节，下载过程中实时平滑推进，不必等整块落盘才跳动
                val cachedBytes = YosPlaybackService.cachedDisplayBytes(key, contentLength)
                ((cachedBytes.toDouble() / contentLength.toDouble()) * duration).toLong()
            } else live?.bufferedPosition
        }
        return yos.music.player.code.utils.player.playbackProgressSnapshot(
            live?.currentPosition, live?.duration, restored?.position ?: 0L, song?.duration ?: 0L,
            playerBufferedPositionMs = bufferedMs)
    }

    private val prepareMutex = Mutex()



    suspend fun prepare(
        music: YosMediaItem,
        thisMusicList: List<YosMediaItem>,
        position: Long = 0L,
        shuffleModeEnabled: Boolean = false,
        repeatMode: Int = REPEAT_MODE_ALL,
        play: Boolean = true,
        sourceList: List<YosMediaItem>? = null
    ) {
        prepareMutex.withLock {
            // A user may have started another song while the saved queue was loading.
            if (!play && withContext(Dispatchers.Main) { (mediaControl?.mediaItemCount ?: 0) > 0 }) return@withLock
            // 普通播放请求退出漫游模式
            wanderMode.value = false
            shuffleEnabled.value = shuffleModeEnabled

            if (thisMusicList != playingMusicList.value) {

                // 恢复时（play=false）：列表已保存时就是最终顺序，直接使用
                // 新播放时（play=true）：按需打乱
                val playbackList: List<YosMediaItem>
                val actualSourceList: List<YosMediaItem>

                if (!play && sourceList != null) {
                    // 恢复场景：使用已保存的原始列表和播放列表，不打乱
                    actualSourceList = sourceList
                    playbackList = thisMusicList
                } else if (shuffleModeEnabled) {
                    // 新播放 + 随机：打乱并保持当前曲目在首位
                    actualSourceList = thisMusicList
                    val others = thisMusicList.filter { it.uri != music.uri }.shuffled()
                    playbackList = listOf(music) + others
                } else {
                    // 新播放 + 顺序
                    actualSourceList = thisMusicList
                    playbackList = thisMusicList
                }

                sourceMusicList = actualSourceList

                val startIndex = if (shuffleModeEnabled && play) {
                    0
                } else {
                    playbackList.indexOfFirst { it.uri == music.uri }.coerceAtLeast(0)
                }

                val itemList = playbackList.map { it.toMediaItem() }

                withContext(Dispatchers.Main) {
                    playingMusicList.value = playbackList
                    mediaControl?.shuffleModeEnabled = false
                    mediaControl?.setMediaItems(itemList, startIndex, position)
                    mediaControl?.prepare()
                }

                if (!play) {
                    withContext(Dispatchers.Main) {
                        MediaViewModelObject.isPlaying.value = false
                        musicPlaying.value = music
                    }
                    refresh(music)
                } else {
                    withContext(Dispatchers.Main) {
                        musicPlaying.value = music
                    }
                }

                withContext(Dispatchers.Main) {
                    mediaControl?.repeatMode = repeatMode
                    mediaControl?.let { YosPlaybackService.instance?.setCustomButtons(it) }
                }

                if (play) {
                    withContext(Dispatchers.Main) {
                        mediaControl?.fadePlay()
                    }
                }

                // Immediately persist state on every prepare
                syncState()

            } else {
                val index = thisMusicList.indexOfFirst { it.uri == music.uri }
                withContext(Dispatchers.Main) {
                    val mc = mediaControl
                    if (mc != null && index in 0 until mc.mediaItemCount) {
                        mc.seekToDefaultPosition(index)
                        mc.fadePlay()
                    } else if (mc != null) {
                        val itemList = thisMusicList.map { it.toMediaItem() }
                        val safeIdx = index.coerceAtLeast(0)
                        mc.setMediaItems(itemList, safeIdx, position)
                        mc.prepare()
                        mc.fadePlay()
                    }
                }
            }
        }
    }

    suspend fun syncState() {
        val service = YosPlaybackService.instance
        if (service != null) {
            service.saveDataNow()
            return
        }
        val music = musicPlaying.value ?: return
        val control = mediaControl ?: return
        val playlist = playingMusicList.value ?: listOf(music)
        val (pos, repeat) = withContext(Dispatchers.Main) {
            val rawPos = control.currentPosition
            val duration = control.duration.takeIf { it > 0L } ?: music.duration
            val safePos = yos.music.player.code.utils.player.sanitizePersistedPositionMs(
                rawPos, duration, control.playbackState
            )
            safePos to control.repeatMode
        }
        val shuffle = shuffleEnabled.value
        val mainUris = mainMusicList.toUriStrings()
        val srcList = sourceMusicList
        withContext(Dispatchers.IO) {
            MusicLibrary.updatePlayStatus(PlayStatus(music, pos, shuffle, repeat))
            MusicLibrary.updatePlayList(PlayListV1(mainUris, playlist, srcList))
        }
    }

    fun toggleShuffle() {
        CoroutineScope(Dispatchers.Main.immediate).launch {
            prepareMutex.withLock {
                // 漫游模式本身就是随机播放，切换随机开关会造成状态分裂，忽略
                if (wanderMode.value) return@withLock
                val mc = mediaControl ?: return@withLock
                if (!mc.isConnected) return@withLock
                val actual = mc.currentMediaItem ?: return@withLock
                val uri = actual.localConfiguration?.uri ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                val current = queue.firstOrNull { it.uri == uri } ?: actual.toYosMediaItem()
                val enabled = !shuffleEnabled.value
                val tail = yos.music.player.code.utils.player.playbackTail(
                    queue, sourceMusicList, uri, enabled
                ) { it.uri }
                // Build and commit without suspending, so a transition cannot change the head.
                val tailItems = tail.map { it.toMediaItem() }
                val index = mc.currentMediaItemIndex
                if (index > 0) mc.moveMediaItem(index, 0)
                if (mc.mediaItemCount > 1) mc.removeMediaItems(1, mc.mediaItemCount)
                if (tailItems.isNotEmpty()) mc.addMediaItems(1, tailItems)
                playingMusicList.value = listOf(current) + tail
                shuffleEnabled.value = enabled
                YosPlaybackService.instance?.setCustomButtons(mc)
                yos.music.player.code.utils.player.optionalPlaybackTask(
                    onFailure = { android.util.Log.e("Flamingo", "随机播放状态保存失败", it) }
                ) { syncState() }
            }
        }
    }

    fun onCase(mediaItem: YosMediaItem) {
        refresh(mediaItem)
    }

    internal var refreshJob: CompletableJob? = null

    /** RemoteRetryManager 回调：应用已提取的标签 */
    fun applyExtractedTags(
        uri: String, serverId: String, remotePath: String,
        result: yos.music.player.data.remote.RemoteTagExtractor.ExtractedResult
    ) {
        val cur = musicPlaying.value ?: return
        if (cur.uri?.toString() != uri) return
        yos.music.player.data.remote.RemoteTagDatabase.put(uri, yos.music.player.data.remote.CachedTags(
            uri = uri,
            title = result.title ?: cur.title,
            artist = result.artist ?: cur.artists,
            album = result.album ?: cur.album,
            albumArtist = result.albumArtist ?: cur.albumArtists,
            genre = result.genre ?: cur.genre,
            year = result.year ?: cur.releaseYear ?: cur.recordingYear,
            duration = if ((result.duration ?: 0) > 0) result.duration else null,
            trackNumber = result.trackNumber ?: cur.trackNumber,
            discNumber = result.discNumber ?: cur.discNumber,
            composer = result.composer ?: cur.composer,
            coverPath = result.coverUri?.toString(),
            lyrics = result.lyrics,
            sidecarLyrics = result.sidecarLyrics,
            translationLyrics = result.translationLyrics,
            bitrate = AudioMetadataUtils.reliableBitrateKbps(result.bitrate ?: cur.bitrate, cur.fileSize, result.duration ?: cur.duration),
            sampleRate = result.sampleRate ?: cur.sampleRate,
            channels = result.channels ?: cur.channels,
            fileSize = cur.fileSize
        ))
        val reliableBitrate = AudioMetadataUtils.reliableBitrateKbps(result.bitrate ?: cur.bitrate, cur.fileSize, result.duration ?: cur.duration)
        val newDuration = result.duration
        val u = cur.copy(
            title = result.title ?: cur.title,
            artists = result.artist ?: cur.artists,
            album = result.album ?: cur.album,
            albumArtists = result.albumArtist ?: cur.albumArtists,
            genre = result.genre ?: cur.genre,
            composer = result.composer ?: cur.composer,
            thumb = result.coverUri ?: cur.thumb,
            releaseYear = result.year ?: cur.releaseYear,
            recordingYear = result.year ?: cur.recordingYear,
            trackNumber = result.trackNumber ?: cur.trackNumber,
            discNumber = result.discNumber ?: cur.discNumber,
            bitrate = reliableBitrate ?: result.bitrate ?: cur.bitrate,
            sampleRate = result.sampleRate ?: cur.sampleRate,
            channels = result.channels ?: cur.channels,
            tagScanStatus = "COMPLETE",
            duration = if (newDuration != null && newDuration > 0 && newDuration != cur.duration) newDuration else cur.duration
        )
        musicPlaying.value = u
        refreshJob?.cancel()
        if (u.thumb != null && u.thumb != cur.thumb) {
            MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(u.uri?.toString(), u.thumb)
        }
        if (u.thumb != cur.thumb || u.title != cur.title || u.artists != cur.artists || u.album != cur.album) {
            val mc = mediaControl
            val idx = mc?.currentMediaItemIndex
            if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                mc.currentMediaItem?.localConfiguration?.uri == u.uri) {
                mc.replaceMediaItem(idx, u.toMediaItem())
            }
        }
        MusicLibrary.updateSongInFullList(u)
        uiRefreshTrigger++
        val lyricCandidate = yos.music.player.code.utils.lrc.chooseLyricCandidate(result.lyrics, result.sidecarLyrics)
        if (lyricCandidate != null) {
            LyricsController.submitRawLyrics(
                trackKey = uri,
                rawLyrics = lyricCandidate.first,
                currentPositionMs = mediaControl?.currentPosition?.toInt() ?: 0,
                source = LyricSource.REMOTE_SCAN,
                translationText = result.translationLyrics
            )
        }
    }

    private fun refresh(music: YosMediaItem) {
        refreshJob?.cancel()
        val job = Job()
        refreshJob = job
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        yos.music.player.code.utils.player.postPlaybackUpdate(job, { handler.post(it) }) {
            val trackKey = music.uri?.toString()
            val actualKey = mediaControl?.currentMediaItem?.localConfiguration?.uri?.toString()
            if (actualKey != null && actualKey != trackKey) return@postPlaybackUpdate
            musicPlaying.value = music
            MediaViewModelObject.setNowPlayingBackground(trackKey, music.thumb)
            appContext?.let {
                yos.music.player.ui.widgets.effects.preloadNowPlayingBackground(it, trackKey, music.thumb)
            }
            LyricsController.activateTrack(trackKey, mediaControl?.currentPosition?.toInt() ?: 0)
        }
    }

}

@OptIn(UnstableApi::class)
private class TickerMediaNotificationProvider(
    private val delegate: DefaultMediaNotificationProvider,
    private val tickerProvider: () -> String?
) : MediaNotification.Provider {
    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        val result = delegate.createNotification(
            mediaSession,
            customLayout,
            actionFactory,
            onNotificationChangedCallback
        )
        val ticker = tickerProvider()
        result.notification.tickerText = ticker
        if (!ticker.isNullOrBlank()) {
            result.notification.extras.putInt("ticker_icon", R.drawable.flamingo_ticker_icon)
            result.notification.extras.putBoolean("ticker_icon_switch", false)
        }
        return result
    }

    override fun handleCustomCommand(mediaSession: MediaSession, action: String, extras: Bundle): Boolean =
        delegate.handleCustomCommand(mediaSession, action, extras)
}

class YosPlaybackService : MediaSessionService() {
    private var focusPlayer: ExoPlayer? = null
    @Volatile internal var isPlaybackStalled: Boolean = false

    internal fun currentPlayerForUi(): Player? = focusPlayer
    // 下一首音频预热用：与播放同一份缓存/上游工厂，预热进缓存后正式播放直接命中
    private var playbackCache: androidx.media3.datasource.cache.Cache? = null
    private var cacheWarmUpstreamFactory: androidx.media3.datasource.DataSource.Factory? = null
    private var audioPrefetchJob: kotlinx.coroutines.Job? = null
    // 后台提取当前远程曲目最新标签的任务：切歌时取消旧任务防止快速切歌堆积并发连接
    private var tagExtractJob: kotlinx.coroutines.Job? = null
    // 持续后台缓存「当前」曲目剩余内容的任务：与 audioPrefetchJob（预热「下一首」的开头）是两件事
    private var fullTrackCacheJob: kotlinx.coroutines.Job? = null
    // seek 期间暂停整曲缓存后，稳定下来延迟重新发起的任务；记录目标 key 以便续传
    private var fullTrackCacheResumeJob: kotlinx.coroutines.Job? = null
    private var fullTrackCacheUriString: String? = null

    /** 元信息编辑页需要「先缓存完整才能编辑」时，主动触发整曲缓存（复用后台持续缓存的同一套逻辑） */
    fun startFullTrackCacheNow(uriString: String) {
        cacheRemainingTrack(uriString)
    }

    /** seek 触发时调用：暂停整曲后台缓存，避免跟这次 seek 抢同一个资源的缓存锁 */
    fun pauseFullTrackCacheForSeek() {
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
        val uriString = fullTrackCacheUriString ?: return
        fullTrackCacheResumeJob = serviceScope.launch {
            delay(1500L) // 等 seek 相关的数据源重新打开/稳定下来，再继续缓存，避免再次撞锁
            if (uriString == musicPlaying.value?.uri?.toString()) cacheRemainingTrack(uriString)
        }
    }

    /** 编辑页开始下载远程音频前调用：让出服务器并发连接与带宽，避免编辑下载被后台长流排队卡住 */
    fun pauseFullTrackCacheForEdit() {
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
    }

    /** 编辑页下载结束或取消后调用：若当前曲目仍未缓完则恢复后台缓存 */
    fun resumeFullTrackCacheAfterEdit() {
        val uriString = musicPlaying.value?.uri?.toString() ?: return
        if (yos.music.player.data.remote.RemoteUri.parseServerId(uriString) == null) return
        val len = cachedContentLength(uriString)
        if (len > 0L && cachedTotalBytes(uriString) >= len) return
        cacheRemainingTrack(uriString)
    }

    private fun pauseFullTrackCacheForBuffering() {
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
    }

    private fun scheduleFullTrackCacheResume(uriString: String, delayMs: Long = 2000L) {
        if (yos.music.player.data.remote.RemoteUri.parseServerId(uriString) == null) return
        val len = cachedContentLength(uriString)
        if (len > 0L && cachedTotalBytes(uriString) >= len) return
        if (fullTrackCacheJob?.isActive == true || fullTrackCacheResumeJob?.isActive == true) return
        fullTrackCacheResumeJob = serviceScope.launch {
            delay(delayMs)
            val p = focusPlayer ?: return@launch
            if (uriString == musicPlaying.value?.uri?.toString() &&
                p.playbackState == Player.STATE_READY &&
                !isPlaybackStalled &&
                networkRetryUri == null
            ) {
                cacheRemainingTrack(uriString)
            }
        }
    }

    private fun updateWaitingUi(player: Player) {
        MediaViewModelObject.isBuffering.value = playbackIsWaiting(
            player.playWhenReady,
            FadeExo.isPausePending,
            player.playbackState == Player.STATE_BUFFERING,
            networkRetryUri != null,
            isPlaybackStalled
        )
    }

    @OptIn(UnstableApi::class)
    fun updateAudioFocusHandling(enabled: Boolean) {
        focusPlayer?.let { it.setAudioAttributes(it.audioAttributes, enabled) }
    }

    private val notificationID = 1145
    private val channelID = "YosMediaControllerChannel"

    private val shuffleMode = "shuffle_mode"
    private val repeatMode = "repeat_mode"
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceJob)
    private var networkPlaybackRetry: Job? = null
    private var listenDurationJob: Job? = null
    private val stallWatchdog = PlaybackStallWatchdog()
    private var stallWatchdogJob: Job? = null
    private var stallRecoveryJob: Job? = null
    private var networkRetryUri: String? = null
    private var networkRetryAttempt = 0
    private var connectivityManager: android.net.ConnectivityManager? = null
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkLost = false

    private fun cancelNetworkPlaybackRetry() {
        networkPlaybackRetry?.cancel()
        networkPlaybackRetry = null
        networkRetryUri = null
        networkRetryAttempt = 0
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return
        connectivityManager = cm
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onLost(network: android.net.Network) {
                networkLost = true
            }

            override fun onAvailable(network: android.net.Network) {
                serviceScope.launch {
                    val player = focusPlayer ?: return@launch
                    val uri = player.currentMediaItem?.localConfiguration?.uri
                    val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb")
                    val hadError = player.playerError != null || networkRetryUri != null
                    if (!networkLost && !hadError) return@launch
                    networkLost = false
                    // 网络恢复/切换时驱逐 OkHttp 连接池中的半开连接并重置陈旧 SMB 会话
                    withContext(Dispatchers.IO) {
                        yos.music.player.data.remote.RemoteServerManager.onNetworkRestored()
                    }
                    if (!isRemote) return@launch
                    val shouldResume = (networkRetryUri != null ||
                        (player.playerError != null && player.playbackState == Player.STATE_IDLE)) &&
                        player.playWhenReady && !FadeExo.isPausePending &&
                        player.currentMediaItem?.localConfiguration?.uri == uri
                    if (shouldResume) {
                        networkPlaybackRetry?.cancel()
                        networkPlaybackRetry = null
                        networkRetryAttempt = 0
                        MediaViewModelObject.isBuffering.value = true
                        player.prepare()
                    }
                }
            }
        }
        networkCallback = callback
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val req = android.net.NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, callback)
            }
        }
    }

    private fun unregisterNetworkMonitor() {
        val cm = connectivityManager
        val cb = networkCallback
        connectivityManager = null
        networkCallback = null
        if (cm != null && cb != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    private val localLyricsLoader by lazy { LocalLyricsLoader(this, serviceScope) }

    /**
     * 队列顺序与播放器条目一致：切歌后预解码下一首的封面、背景纹理与本地歌词，
     * 换歌首帧全部命中缓存（内存换流畅的主项）。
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
        val thumb = next.thumb ?: return
        // 服务自身即 Context；应用级 ImageLoader 单例持有预解码结果
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        coil.Coil.imageLoader(this).enqueue(
            yos.music.player.ui.widgets.nowPlayingArtworkRequest(this, thumb, width))
        yos.music.player.ui.widgets.effects.preloadNowPlayingBackground(this, key, thumb)
        if (next.serverId == null) {
            next.uri?.path?.let { path ->
                localLyricsLoader.prefetchNext(key, path, next.duration ?: 0L)
            }
        } else {
            // 远程下一首的歌词预热：DB 缓存里已有歌词（内嵌或 sidecar）就先解析进内存
            val cached = yos.music.player.data.remote.RemoteTagDatabase.get(key)
            val candidate = yos.music.player.code.utils.lrc.chooseLyricCandidate(cached?.lyrics, cached?.sidecarLyrics)
            if (candidate != null) {
                val translation = cached?.translationLyrics
                serviceScope.launch(Dispatchers.IO) {
                    LyricsController.cacheRawLyrics(
                        key, candidate.first, LyricSource.REMOTE_CACHE, next.duration ?: 0L,
                        translationText = translation
                    )
                }
            }
            // 远程音频预热：切歌后把下一首的开头预先读进播放缓存，正式切到它时
            // CacheDataSource 命中本地缓存不再发起网络请求，从头播放不再有空等。
            // 只读固定大小的头部（约可覆盖十余秒音频），不追求整曲缓存，避免大量预热流量。
            prefetchAudioHead(key)
        }
    }

    /** 预热下一首远程音频的开头到播放缓存；同一时刻只保留一个预热任务，避免叠加占满带宽 */
    private fun prefetchAudioHead(uriString: String) {
        // 目标已经是正在播放的曲目：真实播放的数据源已经在用这个 key，
        // 不要再用另一个 CacheDataSource 并发读写同一资源（缓存按 key 加锁，
        // 并发访问可能导致 seek 等需要重新 open 数据源的操作短暂失败/被挤掉）
        if (uriString == musicPlaying.value?.uri?.toString()) return
        val cache = playbackCache ?: return
        val upstream = cacheWarmUpstreamFactory ?: return
        audioPrefetchJob?.cancel()
        audioPrefetchJob = serviceScope.launch(Dispatchers.IO) {
            runCatching {
                val cacheDataSource = androidx.media3.datasource.cache.CacheDataSource.Factory()
                    .setCache(cache)
                    .setUpstreamDataSourceFactory(upstream)
                    .createDataSource()
                val dataSpec = androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse(uriString))
                    .setPosition(0)
                    .setLength(AUDIO_PREFETCH_HEAD_BYTES)
                    .build()
                try {
                    cacheDataSource.open(dataSpec)
                    val buffer = ByteArray(32 * 1024)
                    var totalRead = 0L
                    // 每轮读取前都重新确认目标仍不是当前播放曲目：切歌发生在本任务运行期间时
                    // 立刻让出，不跟真实播放的数据源竞争同一个缓存 key
                    while (totalRead < AUDIO_PREFETCH_HEAD_BYTES &&
                        kotlinx.coroutines.currentCoroutineContext().isActive &&
                        uriString != musicPlaying.value?.uri?.toString()) {
                        val read = cacheDataSource.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        totalRead += read
                    }
                } finally {
                    runCatching { cacheDataSource.close() }
                }
            }
        }
    }

    /**
     * 持续在后台把「当前」曲目剩余内容缓存完整（仅远程曲目），不等播放进度推进到哪再缓存到哪。
     *
     * === 为什么只能从尾部往前缓存，不能去抢前沿 ===
     * ExoPlayer 自己正常播放时，会为「当前前沿」这段字节持有一把【长期独占】的写锁——
     * 不是读一次就放，而是在整个加载会话期间持续占着，直到切歌/seek/播放器销毁才释放，
     * 哪怕已经缓冲够了、暂停了网络读取，这把锁也不会主动松开。后台任务不管加不加
     * FLAG_BLOCK_ON_CACHE，都抢不到这把锁：不加会被 Media3 静默绕开缓存直接读网络再
     * 丢弃（读了但不存），加了则会在这里傻等到播放器自己放手——两种结果都等于白做。
     * 所以从文件【尾部】往前分块缓存是唯一正确的方向：和播放器占用的前沿区间完全
     * 不重叠，不会被这把锁卡住，能以网络/磁盘允许的全速推进。
     *
     * === 为什么进度展示不能用「从头连续」这个指标 ===
     * 「从头连续已缓存」的推进速度完全由播放器自己的预读窗口（上限几十秒）决定，
     * 和这个后台任务的下载速度无关——即使尾部早已缓存完，只要「从头连续」的前沿
     * 还没被播放器自己读到，这个指标就不会动，表现就是「缓存条长期不动，直到
     * 播放追上来才突然跳一截」。真正反映后台任务进度的是已缓存的【总字节数】
     * （不要求连续）——这才是尾部扫荡任务实际写入磁盘的量；参见 [cachedTotalBytes]
     * 的详细说明：数学上，当总字节数等于文件总大小时，缓存分片必然无缺口地铺满
     * 整个区间，这与「从头连续缓存完」在「100%」这一刻完全等价，但中间过程能
     * 及时反映真实下载进度。
     */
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

    private fun cacheRemainingTrack(uriString: String) {
        val serverId = yos.music.player.data.remote.RemoteUri.parseServerId(uriString) ?: return
        // 不支持 HTTP Range 的服务器若做尾部扫荡，每次分块都要从头丢弃前面字节，会成倍放大流量
        if (yos.music.player.code.datasource.WebDavDataSource.isRangeUnsupported(serverId)) return
        val cache = playbackCache ?: return
        val upstream = cacheWarmUpstreamFactory ?: return
        fullTrackCacheUriString = uriString
        val previousJob = fullTrackCacheJob
        previousJob?.cancel()
        fullTrackCacheJob = serviceScope.launch(Dispatchers.IO) {
            previousJob?.join()
            var attempt = 0
            var noProgressRounds = 0
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                if (yos.music.player.code.datasource.WebDavDataSource.isRangeUnsupported(serverId)) break
                val contentLengthNow = YosPlaybackService.cachedContentLength(uriString)
                val totalCachedNow = YosPlaybackService.cachedTotalBytes(uriString)
                if (contentLengthNow > 0L && totalCachedNow >= contentLengthNow) break // 已整曲缓存完

                val result = runCatching {
                    cacheRemainingTrackOnce(uriString, serverId, cache, upstream)
                }

                if (!kotlinx.coroutines.currentCoroutineContext().isActive) break
                if (result.isSuccess) {
                    when (result.getOrThrow()) {
                        TailCacheRoundResult.DONE -> break
                        TailCacheRoundResult.PROGRESSED -> {
                            attempt = 0
                            noProgressRounds = 0
                            delay(300L)
                        }
                        TailCacheRoundResult.WAITING_FOR_LOCK -> {
                            // 仅剩 ExoPlayer 当前 2MB 窗口持锁的区间（本轮 0 网络流量），
                            // 温和等待窗口释放后补齐最后一段达到 100% 完整缓存
                            attempt = 0
                            noProgressRounds = 0
                            delay(2000L)
                        }
                        TailCacheRoundResult.NO_PROGRESS -> {
                            // 实际发起了下载却没有任何新字节落盘（如缓存上限导致 LRU 逐出），
                            // 停止重试避免白白消耗流量
                            noProgressRounds++
                            if (noProgressRounds >= 2) break
                            delay(3000L)
                        }
                    }
                } else {
                    // 失败（网络异常等）：指数退避后重试，上限 30 秒，避免过于频繁地打服务器
                    attempt++
                    val backoffMs = (1000L * (1 shl (attempt - 1).coerceAtMost(5))).coerceAtMost(30_000L)
                    delay(backoffMs)
                }
            }
        }
    }

    /**
     * 单次尝试：从尾部往前下载所有未缓存空洞；
     * 遇到 ExoPlayer 当前 2MB 窗口持锁的区间时直接 0 流量跳过（返回 WAITING_FOR_LOCK），
     * 等播放器读完释放锁后自动补齐至 100% 完整缓存（供元信息编辑页直接使用）。
     */
    private suspend fun cacheRemainingTrackOnce(
        uriString: String,
        serverId: String,
        cache: androidx.media3.datasource.cache.Cache,
        upstream: androidx.media3.datasource.DataSource.Factory
    ): TailCacheRoundResult {
        var contentLength = YosPlaybackService.cachedContentLength(uriString)
        val isCurrentTrack = uriString == musicPlaying.value?.uri?.toString()
        var waitedMs = 0L
        val maxWaitMs = if (isCurrentTrack) 4000L else 600L
        while (contentLength <= 0L && waitedMs < maxWaitMs &&
            kotlinx.coroutines.currentCoroutineContext().isActive) {
            delay(80L)
            waitedMs += 80L
            contentLength = YosPlaybackService.cachedContentLength(uriString)
        }
        // 未播放过的曲目（如在列表里直接点「编辑信息 -> 开始缓存」）或播放器尚未写入总长时，
        // 主动查一次远程文件大小并写入 SimpleCache 元数据，确保整曲缓存可直接启动。
        if (contentLength <= 0L) {
            val remotePath = yos.music.player.data.remote.RemoteUri.parseRemotePath(uriString)
            if (remotePath != null) {
                val remoteSize = runCatching {
                    yos.music.player.data.remote.RemoteServerManager.getFileSize(serverId, remotePath)
                }.getOrDefault(0L)
                if (remoteSize > 0L) {
                    runCatching {
                        val mutations = androidx.media3.datasource.cache.ContentMetadataMutations()
                        androidx.media3.datasource.cache.ContentMetadataMutations.setContentLength(mutations, remoteSize)
                        cache.applyContentMetadataMutations(uriString, mutations)
                    }
                    contentLength = remoteSize
                }
            }
        }
        if (contentLength <= 0L) return TailCacheRoundResult.DONE

        val cachedSpans = YosPlaybackService.cachedRanges(uriString)
        val frontBoundary = YosPlaybackService.cachedBytesFromStart(uriString)
        val playbackWindow = yos.music.player.code.datasource.PLAYBACK_CACHE_WINDOW_BYTES
        // 阶段一：先用大块连续长流（4MB~16MB）把 ExoPlayer 当前 2MB 窗口之后的所有未缓存区间一次拉满，
        // 避免切成大量 1.5MB 碎块反复产生 RTT 与 SimpleCache 提交开销。
        val tailRemaining = (contentLength - (frontBoundary + playbackWindow)).coerceAtLeast(0L)
        val largeChunkBytes = ((tailRemaining + TAIL_SWEEP_PARALLEL_WORKERS - 1) / TAIL_SWEEP_PARALLEL_WORKERS)
            .coerceIn(TAIL_SWEEP_MIN_CHUNK_BYTES, TAIL_SWEEP_MAX_CHUNK_BYTES)
        val tailChunks = yos.music.player.code.utils.player.CacheCompletionUtils.planTailCacheChunks(
            contentLength = contentLength,
            cachedRanges = cachedSpans,
            frontBoundary = frontBoundary,
            frontGuardBytes = playbackWindow,
            chunkBytes = largeChunkBytes
        )
        // 阶段二：尾部全下完后，再按 2MB 粒度补齐前沿剩余空洞（撞锁则 0 流量跳过等待释放）
        val chunks = if (tailChunks.isNotEmpty()) {
            tailChunks
        } else {
            yos.music.player.code.utils.player.CacheCompletionUtils.planTailCacheChunks(
                contentLength = contentLength,
                cachedRanges = cachedSpans,
                frontBoundary = 0L,
                frontGuardBytes = 0L,
                chunkBytes = playbackWindow
            )
        }
        if (chunks.isEmpty()) return TailCacheRoundResult.DONE

        val beforeBytes = YosPlaybackService.cachedTotalBytes(uriString)
        val nextIndex = java.util.concurrent.atomic.AtomicInteger(0)
        val lockedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val downloadedCount = java.util.concurrent.atomic.AtomicInteger(0)

        kotlinx.coroutines.coroutineScope {
            val workerCount = minOf(TAIL_SWEEP_PARALLEL_WORKERS, chunks.size)
            repeat(workerCount) {
                launch(Dispatchers.IO) {
                    while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                        if (yos.music.player.code.datasource.WebDavDataSource.isRangeUnsupported(serverId)) {
                            return@launch
                        }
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

        val afterBytes = YosPlaybackService.cachedTotalBytes(uriString)
        return when {
            afterBytes >= contentLength -> TailCacheRoundResult.DONE
            afterBytes > beforeBytes -> TailCacheRoundResult.PROGRESSED
            lockedCount.get() > 0 && downloadedCount.get() == 0 -> TailCacheRoundResult.WAITING_FOR_LOCK
            else -> TailCacheRoundResult.NO_PROGRESS
        }
    }

    /** 把 [position, position+length) 这一段读入 CacheDataSource（即落盘到缓存），不保留数据本身 */
    private suspend fun downloadCacheRange(
        uriString: String,
        cache: androidx.media3.datasource.cache.Cache,
        upstream: androidx.media3.datasource.DataSource.Factory,
        position: Long,
        length: Long
    ): ChunkCacheResult {
        // 先非阻塞探测目标区间是否已被占用或已完整缓存：
        // Media3 CacheDataSource 拿不到写锁时会静默绕开缓存直连网络并丢弃数据，
        // 探测返回 null 时直接放弃本块，确保 0 字节白白消耗流量。
        val probe = runCatching {
            cache.startReadWriteNonBlocking(uriString, position, length)
        }.getOrNull() ?: return ChunkCacheResult.LOCKED
        val alreadyCovered = probe.isCached && probe.length >= length
        if (!probe.isCached) {
            runCatching { cache.releaseHoleSpan(probe) }
        }
        if (alreadyCovered) return ChunkCacheResult.ALREADY_CACHED

        // 将单分片落盘上限与长流最大块大小对齐（16MB）：既减少中途切文件提交开销，
        // 又保证 close() 前不会提前计入 cachedTotalBytes 导致与在途字节双算。
        val sinkFactory = androidx.media3.datasource.cache.CacheDataSink.Factory()
            .setCache(cache)
            .setFragmentSize(TAIL_SWEEP_MAX_CHUNK_BYTES)
        val cacheDataSource = androidx.media3.datasource.cache.CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory(sinkFactory)
            .createDataSource()
        val dataSpec = androidx.media3.datasource.DataSpec.Builder()
            .setUri(android.net.Uri.parse(uriString))
            .setPosition(position)
            .setLength(length)
            .build()
        val counter = inFlightDownloadBytes.getOrPut(uriString) { java.util.concurrent.atomic.AtomicLong(0L) }
        var localInFlight = 0L
        try {
            cacheDataSource.open(dataSpec)
            val buffer = ByteArray(64 * 1024)
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val read = cacheDataSource.read(buffer, 0, buffer.size)
                if (read < 0) break
                localInFlight += read
                counter.addAndGet(read.toLong())
            }
        } finally {
            runCatching { cacheDataSource.close() }
            if (localInFlight > 0L) {
                val remaining = counter.addAndGet(-localInFlight)
                if (remaining <= 0L) inFlightDownloadBytes.remove(uriString, counter)
            }
        }
        return ChunkCacheResult.DOWNLOADED
    }

    private lateinit var statusBarLyricsPublisher: StatusBarLyricsPublisher
    @Volatile private var tickerLyric: String? = null

    companion object {
        @Volatile var instance: YosPlaybackService? = null

        /** 下一首预热只读这么多字节（约覆盖十余秒音频），不追求整曲缓存 */
        private const val AUDIO_PREFETCH_HEAD_BYTES = 512L * 1024

        /** 尾部整曲缓存并发 worker 数：限制为 2，给主播放请求留足 OkHttp 单主机并发余量（默认 5），
         * 避免断网/弱网时后台下载占满连接池导致播放请求排队卡死。 */
        private const val TAIL_SWEEP_PARALLEL_WORKERS = 2

        /** 尾部整曲缓存大块长流下限（4MB）与上限（16MB），避免小碎块频繁 RTT 与提交开销 */
        private const val TAIL_SWEEP_MIN_CHUNK_BYTES = 4L * 1024 * 1024
        private const val TAIL_SWEEP_MAX_CHUNK_BYTES = 16L * 1024 * 1024

        /** 各曲目后台长流正在读取但尚未 commitFile 的在途字节数（仅用于 UI 缓冲条平滑展示） */
        private val inFlightDownloadBytes = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()

        @Volatile private var sharedCache: SimpleCache? = null
        private val sharedCacheLock = Any()

        private fun getOrCreateCache(context: android.content.Context, desiredBytes: Long): SimpleCache? {
            val finalBytes = if (desiredBytes <= 0L) Long.MAX_VALUE else desiredBytes
            synchronized(sharedCacheLock) {
                sharedCache?.let { return it }
                return runCatching {
                    val dir = File(context.cacheDir, "audio_cache")
                    dir.mkdirs()
                    SimpleCache(
                        dir,
                        LeastRecentlyUsedCacheEvictor(finalBytes),
                        androidx.media3.database.StandaloneDatabaseProvider(context)
                    ).also { sharedCache = it }
                }.getOrNull()
            }
        }

        private fun releaseSharedCache() {
            synchronized(sharedCacheLock) {
                runCatching { sharedCache?.release() }
                sharedCache = null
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

        /** 缓存记录的该资源总大小（字节），未知返回 -1；key 即播放时用的 URI 字符串 */
        fun cachedContentLength(key: String): Long {
            synchronized(sharedCacheLock) {
                val cache = sharedCache ?: return -1L
                return runCatching {
                    androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(key))
                }.getOrDefault(-1L)
            }
        }

        /** 从字节 0 起连续已缓存的字节数：中间有缺口就在缺口处截断，不把断续缓存算作连续进度。
         * 仅用于「尾部扫荡该在哪里止步」这类需要知道「连续前沿」具体位置的内部判断；
         * 展示进度/完整性判定改用 [cachedTotalBytes]，见其注释。 */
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

        /**
         * 该资源已缓存的总字节数：所有缓存分片长度相加，不要求从头连续。
         *
         * 为什么改用这个指标而不是 [cachedBytesFromStart]：ExoPlayer 自己播放时会为
         * 「当前前沿」这段字节持有一把长期独占的写锁，直到切歌/seek/销毁才释放——
         * 后台任务无法从外部提前抢到这把锁，「从头连续」的推进速度完全由播放器自己的
         * 预读窗口（上限几十秒）决定，和后台「尾部扫荡」任务的下载速度无关。尾部扫荡
         * 任务本身一直在正常往磁盘写数据，只是写的是文件末尾，不会反映在「从头连续」
         * 这个指标上，表现就是「缓存条长期不动，直到播放追上来才突然跳一截」。
         *
         * Media3 同一资源的缓存分片互不重叠：当总字节数等于文件总大小时，可以严格
         * 推出这些分片必然无缺口地铺满了整个 [0, contentLength) 区间——这与「从头
         * 连续缓存完」在「达到 100%」这一刻是完全等价的判断，但中间过程中能及时
         * 反映尾部扫荡任务的真实下载进度，不会被播放器独占的那把锁卡住显示。
         */
        fun cachedTotalBytes(key: String): Long {
            synchronized(sharedCacheLock) {
                val cache = sharedCache ?: return 0L
                return runCatching {
                    cache.getCachedSpans(key).sumOf { it.length.coerceAtLeast(0L) }
                }.getOrDefault(0L)
            }
        }

        /** 用于 UI 缓冲条展示的实时进度：已落盘字节 + 后台长流在途字节（上限钳制为 contentLength） */
        fun cachedDisplayBytes(key: String, contentLength: Long): Long {
            val committed = cachedTotalBytes(key)
            val inFlight = inFlightDownloadBytes[key]?.get()?.coerceAtLeast(0L) ?: 0L
            val sum = committed + inFlight
            return if (contentLength > 0L) sum.coerceAtMost(contentLength) else sum
        }

        /** 该资源当前已落盘的所有缓存分片区间（用于尾部缓存跳过已缓存部分） */
        fun cachedRanges(key: String): List<yos.music.player.code.utils.player.CacheCompletionUtils.ByteRange> {
            synchronized(sharedCacheLock) {
                val cache = sharedCache ?: return emptyList()
                return runCatching {
                    cache.getCachedSpans(key).mapNotNull { span ->
                        if (span.length > 0L) {
                            yos.music.player.code.utils.player.CacheCompletionUtils.ByteRange(span.position, span.length)
                        } else null
                    }
                }.getOrDefault(emptyList())
            }
        }

        /**
         * 把某个 key 已缓存的全部字节顺序写出成一份本地临时文件（标签编辑读取入口）。
         * 调用前必须已经用 cachedContentLength/cachedBytesFromStart 确认该资源
         * 已从头连续完整缓存——这里只负责搬运，不负责判定，也不会触发任何网络请求
         * （upstream 工厂只在缓存意外出现缺口时才会被 CacheDataSource 使用，
         * 正常的「已完整缓存」路径完全走本地磁盘）。
         */
        fun materializeCachedFile(key: String, destination: java.io.File): Boolean {
            val cache = synchronized(sharedCacheLock) { sharedCache } ?: return false
            return runCatching {
                val cacheDataSource = androidx.media3.datasource.cache.CacheDataSource.Factory()
                    .setCache(cache)
                    .createDataSource() // 不设置 upstream：缺口时直接失败，不静默发起网络请求
                val dataSpec = androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse(key))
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
        private fun pruneLocalCacheEntries(cache: androidx.media3.datasource.cache.Cache) {
            // One-shot bounded cleanup; the cache is not yet serving playback at onCreate.
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching {
                    cache.keys.toList().forEach { key ->
                        val scheme = runCatching { android.net.Uri.parse(key).scheme }.getOrNull()
                        if (!yos.music.player.code.datasource.shouldRouteToPlaybackCache(key, scheme)) {
                            runCatching { cache.removeResource(key) }
                        }
                    }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun setCustomButtons(player: ForwardingPlayer) {
        if (SettingsLibrary.NotificationEnableIcon) {
            val useSmallerIcon = SettingsLibrary.NotificationSmallerIcon

            val shuffleButtonIcon =
                if (shuffleEnabled.value) {
                    if (useSmallerIcon) R.drawable.ic_mini_shuffle else R.drawable.ic_shuffle
                } else {
                    if (useSmallerIcon) R.drawable.ic_mini_shuffle_off else R.drawable.ic_shuffle_off
                }
            val shuffleButton = CommandButton.Builder()
                .setIconResId(shuffleButtonIcon)
                .setDisplayName(shuffleMode)
                .setSessionCommand(SessionCommand(shuffleMode, Bundle()))
                .build()

            val repeatButtonIcon =
                when (player.repeatMode) {
                    REPEAT_MODE_ONE -> if (useSmallerIcon) R.drawable.ic_mini_repeat_one else R.drawable.ic_repeat_one
                    REPEAT_MODE_ALL -> if (useSmallerIcon) R.drawable.ic_mini_repeat else R.drawable.ic_repeat
                    else -> if (useSmallerIcon) R.drawable.ic_mini_repeat_off else R.drawable.ic_repeat_off
                }
            val repeatButton = CommandButton.Builder()
                .setIconResId(repeatButtonIcon)
                .setDisplayName(repeatMode)
                .setSessionCommand(SessionCommand(repeatMode, Bundle()))
                .build()

            mediaSession?.setCustomLayout(ImmutableList.of(shuffleButton, repeatButton))
        } else {
            mediaSession?.setCustomLayout(emptyList())
        }
    }

    fun setCustomButtons(player: MediaController) {
        if (SettingsLibrary.NotificationEnableIcon) {
            val useSmallerIcon = SettingsLibrary.NotificationSmallerIcon

            val shuffleButtonIcon =
                if (shuffleEnabled.value) {
                    if (useSmallerIcon) R.drawable.ic_mini_shuffle else R.drawable.ic_shuffle
                } else {
                    if (useSmallerIcon) R.drawable.ic_mini_shuffle_off else R.drawable.ic_shuffle_off
                }
            val shuffleButton = CommandButton.Builder()
                .setIconResId(shuffleButtonIcon)
                .setDisplayName(shuffleMode)
                .setSessionCommand(SessionCommand(shuffleMode, Bundle()))
                .build()

            val repeatButtonIcon =
                when (player.repeatMode) {
                    REPEAT_MODE_ONE -> if (useSmallerIcon) R.drawable.ic_mini_repeat_one else R.drawable.ic_repeat_one
                    REPEAT_MODE_ALL -> if (useSmallerIcon) R.drawable.ic_mini_repeat else R.drawable.ic_repeat
                    else -> if (useSmallerIcon) R.drawable.ic_mini_repeat_off else R.drawable.ic_repeat_off
                }
            val repeatButton = CommandButton.Builder()
                .setIconResId(repeatButtonIcon)
                .setDisplayName(repeatMode)
                .setSessionCommand(SessionCommand(repeatMode, Bundle()))
                .build()

            mediaSession?.setCustomLayout(ImmutableList.of(shuffleButton, repeatButton))
        } else {
            mediaSession?.setCustomLayout(emptyList())
        }
    }

    private data class PlaybackPersistenceSnapshot(
        val status: PlayStatus,
        val playList: PlayListV1
    )

    private var saveJob: Job? = null
    private var pendingSaveIncludesPlaylist: Boolean = false

    /**
     * 在主线程直接从服务内的本地 ExoPlayer 采样权威播放状态。
     * 避免自动切歌瞬间因 musicPlaying.value（Handler.post 延后更新）和
     * MediaController IPC 代理尚未同步，而误将“上一首歌 + 结尾位置”落盘。
     */
    private fun capturePlaybackSnapshot(): PlaybackPersistenceSnapshot? {
        val player: Player = mediaSession?.player ?: mediaControl ?: return null
        val currentItem = player.currentMediaItem ?: return null
        val playerUri = currentItem.localConfiguration?.uri?.toString() ?: return null
        val playlist = playingMusicList.value
        val music = yos.music.player.code.utils.player.resolvePersistedTrack(
            playerUri = playerUri,
            musicPlaying = musicPlaying.value,
            playingList = playlist,
            fallbackItem = currentItem.toYosMediaItem()
        ) ?: return null
        val duration = player.duration.takeIf { it > 0L } ?: music.duration
        val pos = yos.music.player.code.utils.player.sanitizePersistedPositionMs(
            positionMs = player.currentPosition,
            durationMs = duration,
            playbackState = player.playbackState
        )
        val shuffle = shuffleEnabled.value
        val repeat = runCatching { player.repeatMode }.getOrDefault(REPEAT_MODE_ALL)
        val mainListUris = yos.music.player.code.MediaController.mainMusicList.toUriStrings()
        val srcList = yos.music.player.code.MediaController.sourceMusicList
        return PlaybackPersistenceSnapshot(
            status = PlayStatus(music, pos, shuffle, repeat),
            playList = PlayListV1(mainListUris, playlist ?: listOf(music), srcList)
        )
    }

    fun saveDataNow() {
        saveDataAsync(delayMs = 0, includePlaylist = true)
    }

    fun saveDataWithDelay() {
        saveDataAsync(delayMs = 200, includePlaylist = true)
    }

    fun saveStatusOnlyAsync(delayMs: Long = 0) {
        saveDataAsync(delayMs = delayMs, includePlaylist = false)
    }

    private fun saveDataAsync(delayMs: Long, includePlaylist: Boolean) {
        pendingSaveIncludesPlaylist = pendingSaveIncludesPlaylist || includePlaylist
        saveJob?.cancel()
        saveJob = serviceScope.launch {
            // 先防抖等待，再在主线程读取最新权威状态，避免保存 200ms 前的旧曲目/旧进度
            if (delayMs > 0) delay(delayMs)
            val saveList = pendingSaveIncludesPlaylist
            val snapshot = capturePlaybackSnapshot() ?: return@launch
            pendingSaveIncludesPlaylist = false
            // 序列化和 Room/MMKV 写入移到 IO 线程
            withContext(Dispatchers.IO) {
                yos.music.player.code.utils.player.optionalPlaybackTask(
                    onFailure = { android.util.Log.e("Flamingo", "播放状态保存失败，继续播放", it) }
                ) {
                    MusicLibrary.updatePlayStatus(snapshot.status)
                    if (saveList) {
                        MusicLibrary.updatePlayList(snapshot.playList)
                    }
                }
            }
        }
    }

    fun saveDataSync() {
        // 同步保存，用于 onDestroy / onTaskRemoved / 定时关闭退出进程前
        saveJob?.cancel()
        val snapshot = capturePlaybackSnapshot() ?: return
        pendingSaveIncludesPlaylist = false
        runBlocking(Dispatchers.IO) {
            yos.music.player.code.utils.player.optionalPlaybackTask(
                onFailure = { android.util.Log.e("Flamingo", "播放状态保存失败", it) }
            ) {
                MusicLibrary.updatePlayStatus(snapshot.status)
                MusicLibrary.updatePlayList(snapshot.playList)
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        yos.music.player.code.MediaController.appContext = this
        val audioAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val cacheSizeBytes = SettingsLibrary.RemoteCacheSizeMB.toLong() * 1024L * 1024L
        val cache = getOrCreateCache(this, cacheSizeBytes)
        val upstreamFactory = RemoteDataSourceFactory(this)
        if (cache != null) pruneLocalCacheEntries(cache)
        // 预热下一首音频时复用同一份缓存/上游工厂，命中同一个 CacheDataSource 写入点，
        // 正式播放到这首歌时能直接读到已缓存的数据，而不是重新发起网络请求
        playbackCache = cache
        cacheWarmUpstreamFactory = upstreamFactory

        val player = ExoPlayer.Builder(
            this,
            YosRenderFactory(this)
                .setEnableAudioFloatOutput(
                    SettingsLibrary.AudioFloatOutput
                )
                .setEnableDecoderFallback(true)
                .setEnableAudioTrackPlaybackParams(
                    SettingsLibrary.HardwareAudioTrackPlayBackParams
                )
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
                        yos.music.player.code.datasource.CacheRoutingDataSourceFactory(
                            upstreamFactory,
                            CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstreamFactory),
                            cache
                        )
                    } else {
                        upstreamFactory
                    }
                )
            )
            .setAudioAttributes(
                audioAttributes,
                // Media3 owns pause/duck/resume. Permanent focus loss waits for explicit play.
                SettingsLibrary.AudioAttributes
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        focusPlayer = player
        registerNetworkMonitor()

        val forwardingPlayer = object : ForwardingPlayer(player) {
            override fun prepare() {
                val uri = player.currentMediaItem?.localConfiguration?.uri
                val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb")
                if (isRemote && player.playerError != null) {
                    // 从网络错误态手动恢复播放时，先清掉可能已半开失效的底层连接再重连
                    cancelNetworkPlaybackRetry()
                    serviceScope.launch {
                        withContext(Dispatchers.IO) {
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
                val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb")
                if (isRemote && player.playerError != null) {
                    prepare()
                    player.playWhenReady = true
                    MediaViewModelObject.isPlaying.value = true
                } else {
                    player.fadePlay()
                }
            }

            override fun pause() {
                player.fadePause()
            }

            // seek 期间暂停整曲后台缓存：该任务会反复重开/关闭同一资源 key 的数据源，
            // 如果恰好跟这次 seek 撞上缓存锁，表现就是 seek 卡住、几秒后又弹回去。
            // seek 稳定下来后延迟重新发起，不丢失缓存进度（任务本身从已缓存边界续传）。
            override fun seekTo(positionMs: Long) {
                pauseFullTrackCacheForSeek()
                super.seekTo(positionMs)
            }

            override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
                pauseFullTrackCacheForSeek()
                super.seekTo(mediaItemIndex, positionMs)
            }

            override fun seekBack() {
                pauseFullTrackCacheForSeek()
                super.seekBack()
            }

            override fun seekForward() {
                pauseFullTrackCacheForSeek()
                super.seekForward()
            }

            override fun isPlaying(): Boolean {
                return player.isPlaying
            }

            // 漫游模式：禁用上一首，下一首走漫游随机算法
            override fun getAvailableCommands(): Player.Commands {
                val base = super.getAvailableCommands()
                return if (yos.music.player.code.MediaController.wanderMode.value) {
                    base.buildUpon()
                        .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                        .build()
                } else base
            }

            override fun isCommandAvailable(command: Int): Boolean {
                if (yos.music.player.code.MediaController.wanderMode.value &&
                    (command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                        command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                ) {
                    return false
                }
                return super.isCommandAvailable(command)
            }

            override fun seekToPreviousMediaItem() {
                if (!yos.music.player.code.MediaController.wanderMode.value) super.seekToPreviousMediaItem()
            }

            override fun seekToPrevious() {
                if (!yos.music.player.code.MediaController.wanderMode.value) super.seekToPrevious()
            }

            override fun hasPreviousMediaItem(): Boolean {
                return !yos.music.player.code.MediaController.wanderMode.value && super.hasPreviousMediaItem()
            }

            override fun seekToNextMediaItem() {
                if (yos.music.player.code.MediaController.wanderMode.value) {
                    yos.music.player.code.MediaController.wanderSkipToNext()
                } else super.seekToNextMediaItem()
            }

            override fun seekToNext() {
                if (yos.music.player.code.MediaController.wanderMode.value) {
                    yos.music.player.code.MediaController.wanderSkipToNext()
                } else super.seekToNext()
            }
        }

        forwardingPlayer.addListener(
            object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    if (tracks.isEmpty) return

                    val path = player.currentMediaItem?.uri
                    val thisPath = path?.path
                    val rawUri = path?.toString() ?: ""
                    val isRemote = yos.music.player.data.remote.RemoteUri.parseServerId(rawUri) != null

                    var samplingRate = 0
                    var bitrate = 0
                    var haveJOC = false

                    for (i in tracks.groups) {
                        for (j in 0 until i.length) {
                            if (!i.isTrackSelected(j)) continue
                            val trackFormat = i.getTrackFormat(j)
                            samplingRate = trackFormat.sampleRate
                            bitrate = AudioMetadataUtils.normalizeBitrateKbps(trackFormat.bitrate)
                            haveJOC =
                                trackFormat.sampleMimeType?.contains("-joc", ignoreCase = true)
                                    ?: false
                            break
                        }
                    }

                    val handler = android.os.Handler(android.os.Looper.getMainLooper())
                    val playerDuration = player.duration
                    handler.post {
                        if (player.currentMediaItem?.uri?.toString() != rawUri) return@post
                        MediaViewModelObject.isDolby.value = haveJOC
                        if (samplingRate > 0) MediaViewModelObject.samplingRate.intValue = samplingRate
                        if (bitrate > 0) MediaViewModelObject.bitrate.intValue = bitrate
                        // 用 ExoPlayer 实际时长修正存储的 duration，合并在同一个 handler post 中避免多次重组
                        if (playerDuration > 0L && !isRemote) {
                            val cur = musicPlaying.value
                            if (cur != null && cur.uri?.toString() == rawUri && cur.serverId == null && cur.duration != playerDuration) {
                                val corrected = cur.copy(duration = playerDuration)
                                musicPlaying.value = corrected
                                MusicLibrary.updateSongInFullList(corrected)
                            }
                        }
                    }

                    // 将文件 I/O 移到后台线程，避免阻塞 UI
                    if (!isRemote && thisPath != null) {
                        val capturedUri = rawUri // 捕获当前曲目 URI，用于回调时校验
                        localLyricsLoader.load(
                            trackKey = capturedUri,
                            audioPath = thisPath,
                            durationMs = playerDuration.coerceAtLeast(0L),
                            currentPositionMs = player.currentPosition.toInt()
                        )
                        prefetchNextTrack(capturedUri)
                        serviceScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                if (samplingRate == 0 || bitrate == 0) {
                                    val audioInfo = AudioMetadataUtils.getQualityInfos(thisPath)
                                    handler.post {
                                        if (player.currentMediaItem?.uri?.toString() != capturedUri) return@post
                                        if (samplingRate == 0) MediaViewModelObject.samplingRate.intValue = audioInfo.second
                                        if (bitrate == 0) MediaViewModelObject.bitrate.intValue = audioInfo.first
                                    }
                                }
                                // 从文件中提取音轨号和碟号，补充未扫描歌曲的缺失字段
                                val cur = musicPlaying.value
                                if (cur != null && (cur.trackNumber == null || cur.discNumber == null)) {
                                    val trackNo = AudioMetadataUtils.getTrackNumber(thisPath)
                                    val discNo = AudioMetadataUtils.getDiscNumber(thisPath)
                                    if (trackNo != null || discNo != null) {
                                        handler.post {
                                            if (player.currentMediaItem?.uri?.toString() == capturedUri) {
                                                applyTags(cur, "TAGLIB",
                                                    title = null, artist = null, album = null,
                                                    thumb = null, year = null, lyrics = null,
                                                    trackNumber = trackNo, discNumber = discNo)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (isRemote && (samplingRate == 0 || bitrate == 0)) {
                        // 远程歌曲：ExoPlayer TrackFormat 未提供时，从 YosMediaItem 或缓存回退
                        val cur = musicPlaying.value
                        val capturedUri = rawUri
                        if (cur != null && ((cur.bitrate ?: 0) > 0 || (cur.sampleRate ?: 0) > 0)) {
                            handler.post {
                                if (player.currentMediaItem?.uri?.toString() != capturedUri) return@post
                                if (samplingRate == 0) MediaViewModelObject.samplingRate.intValue = cur.sampleRate ?: 0
                                if (bitrate == 0) MediaViewModelObject.bitrate.intValue =
                                    AudioMetadataUtils.reliableBitrateKbps(cur.bitrate, cur.fileSize, cur.duration) ?: 0
                            }
                        } else {
                            serviceScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val cached = yos.music.player.data.remote.RemoteTagDatabase.get(capturedUri)
                                handler.post {
                                    if (player.currentMediaItem?.uri?.toString() != capturedUri) return@post
                                    if (samplingRate == 0) MediaViewModelObject.samplingRate.intValue = cached?.sampleRate ?: 0
                                    if (bitrate == 0) MediaViewModelObject.bitrate.intValue =
                                        AudioMetadataUtils.reliableBitrateKbps(cached?.bitrate, cached?.fileSize ?: cur?.fileSize, cached?.duration ?: cur?.duration) ?: 0
                                }
                            }
                        }
                    }
                }

                /** TAGLIB 来源可覆盖所有字段；其他来源永不覆盖已有数据 */
                private fun applyTags(
                    item: yos.music.player.data.libraries.YosMediaItem,
                    source: String,
                    title: String?,
                    artist: String?,
                    album: String?,
                    thumb: android.net.Uri?,
                    year: Int?,
                    lyrics: String?,
                    duration: Long? = null,
                    trackNumber: Int? = null,
                    discNumber: Int? = null,
                    albumArtist: String? = null,
                    genre: String? = null,
                    composer: String? = null,
                    bitrate: Int? = null,
                    sampleRate: Int? = null,
                    channels: Int? = null,
                    sidecarLyrics: String? = null,
                    translationLyrics: String? = null
                ) {
                    val cur = musicPlaying.value ?: return
                    if (item.uri != null && cur.uri != item.uri) return
                    val overwrite = source != "EXOPLAYER"
                    val u = cur.copy(
                        title = if (overwrite && title != null) title else cur.title,
                        artists = if (overwrite && artist != null) artist else cur.artists,
                        album = if (overwrite && album != null) album else cur.album,
                        albumArtists = if (overwrite && albumArtist != null) albumArtist else cur.albumArtists,
                        genre = if (overwrite && genre != null) genre else cur.genre,
                        composer = if (overwrite && composer != null) composer else cur.composer,
                        thumb = if (overwrite && thumb != null) thumb else cur.thumb,
                        releaseYear = year ?: cur.releaseYear, recordingYear = year ?: cur.recordingYear,
                        trackNumber = if (overwrite && trackNumber != null) trackNumber else cur.trackNumber,
                        discNumber = if (overwrite && discNumber != null) discNumber else cur.discNumber,
                            bitrate = AudioMetadataUtils.reliableBitrateKbps(bitrate ?: cur.bitrate, cur.fileSize, duration ?: cur.duration) ?: bitrate ?: cur.bitrate,
                        sampleRate = sampleRate ?: cur.sampleRate,
                        channels = channels ?: cur.channels,
                        tagScanStatus = if (overwrite) "COMPLETE" else cur.tagScanStatus,
                        duration = if (overwrite && duration != null && duration > 0 && duration != cur.duration) duration else cur.duration
                    )
                    musicPlaying.value = u
                    // EXOPLAYER 源不覆盖 thumb，跳过背景更新避免晚到元数据覆写当前曲目背景。
                    if (source != "EXOPLAYER") {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(
                                trackKey = u.uri?.toString(),
                                artworkUri = u.thumb
                            )
                        }
                    }
                    // 标签变更后同步更新 Media3 通知栏 Metadata
                    if (u.thumb != cur.thumb || u.title != cur.title || u.artists != cur.artists || u.album != cur.album) {
                        val mc = yos.music.player.code.MediaController.mediaControl
                        val idx = mc?.currentMediaItemIndex
                        if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                            mc.currentMediaItem?.localConfiguration?.uri == u.uri) {
                            mc.replaceMediaItem(idx, u.toMediaItem())
                        }
                    }
                    MusicLibrary.updateSongInFullList(u)
                    uiRefreshTrigger++
                    // 内嵌与 sidecar 二选一提交（LyricPreferEmbedded 决定胜者），与本地 selectLyricSource 同语义
                    val lyricCandidate = yos.music.player.code.utils.lrc.chooseLyricCandidate(lyrics, sidecarLyrics)
                    if (lyricCandidate != null) {
                        LyricsController.submitRawLyrics(
                            item.uri?.toString(),
                            lyricCandidate.first,
                            mediaControl?.currentPosition?.toInt() ?: 0,
                            when (source) {
                                "DB_CACHE" -> LyricSource.REMOTE_CACHE
                                "REMOTE_SCAN" -> LyricSource.REMOTE_SCAN
                                else -> lyricCandidate.second
                            },
                            translationText = translationLyrics
                        )
                    }
                    if (item.serverId != null) {
                        val tagUri = item.uri?.toString() ?: ""
                        val cachedForMerge = yos.music.player.data.remote.RemoteTagDatabase.get(tagUri)
                        yos.music.player.data.remote.RemoteTagDatabase.put(tagUri, yos.music.player.data.remote.CachedTags(
                            uri = tagUri,
                            title = u.title,
                            artist = u.artists,
                            album = u.album,
                            albumArtist = u.albumArtists,
                            genre = u.genre,
                            year = u.releaseYear ?: u.recordingYear,
                            duration = if (u.duration > 0) u.duration else null,
                            trackNumber = u.trackNumber,
                            discNumber = u.discNumber,
                            composer = u.composer,
                            coverPath = u.thumb?.toString() ?: cachedForMerge?.coverPath,
                            lyrics = lyrics ?: cachedForMerge?.lyrics,
                            sidecarLyrics = sidecarLyrics ?: cachedForMerge?.sidecarLyrics,
                            translationLyrics = translationLyrics ?: cachedForMerge?.translationLyrics,
                            bitrate = u.bitrate,
                            sampleRate = u.sampleRate,
                            channels = u.channels,
                            fileSize = u.fileSize
                        ))
                    }
                    yos.music.player.data.objects.LibraryObject.updateSongInTargetList(u)
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // 尽快取消旧的预热任务：切歌瞬间真实播放和预热可能短暂同时持有同一个
                    // 共享缓存的同一资源 key，越早取消这个重叠窗口越小
                    audioPrefetchJob?.cancel()
                    // 旧曲目已经不再播放，停止继续缓存它的剩余部分；待恢复的旧 seek 恢复任务
                    // 同样失效，不能在切歌后还对旧曲目的 key 发起缓存
                    fullTrackCacheJob?.cancel()
                    fullTrackCacheResumeJob?.cancel()
                    tagExtractJob?.cancel()
                    cancelNetworkPlaybackRetry()
                    stallWatchdog.reset()
                    isPlaybackStalled = false
                    stallRecoveryJob?.cancel()
                    yos.music.player.data.remote.RemoteRetryManager.onTrackChanged(
                        mediaItem?.localConfiguration?.uri?.toString()
                    )
                    
                    // 定时关闭: 切歌时检查是否需要取消
                    // reason == TRANSITION_REASON_AUTO 表示歌曲自然播放结束，不算切歌
                    val newUri = mediaItem?.localConfiguration?.uri?.toString()
                    SleepTimerManager.onTrackChanged(newUri, reason)
                    
                    // 定时关闭: 歌曲自然播放完毕时检查是否应该退出
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        SleepTimerManager.checkFinishCurrentSong(newUri)
                    }
                    
                    mediaItem?.let {
                        val yosItem = it.toYosMediaItem()
                        // 开始追踪新歌的播放次数
                        yos.music.player.code.MediaController.countingUri = yosItem.uri?.toString()
                        val handler = android.os.Handler(android.os.Looper.getMainLooper())
                        if (yosItem.serverId != null) {
                            val cached = yos.music.player.data.remote.RemoteTagDatabase.get(yosItem.uri?.toString() ?: "")
                            // 验证封面缓存文件是否仍然存在（系统清除缓存会删除 cover 文件）
                            val coverMissing = cached?.coverPath != null && !java.io.File(cached.coverPath.removePrefix("file://").removePrefix("file:")).exists()
                            val coverUri = if (!coverMissing) cached?.coverPath?.let { android.net.Uri.parse(it) } else null
                            val hasTags = cached != null && (cached.artist != null || cached.album != null || cached.lyrics != null)
                            // 投递到主线程消息队列，避免在组合帧内触发重组导致 deactivated node
                            handler.post {
                                if (mediaControl?.currentMediaItem?.localConfiguration?.uri != yosItem.uri) return@post
                                val trackKey = yosItem.uri?.toString()
                                LyricsController.activateTrack(
                                    trackKey,
                                    mediaControl?.currentPosition?.toInt() ?: 0
                                )
                                prefetchNextTrack(trackKey ?: "")
                                // 网络歌曲：持续在后台把这首歌剩余的部分缓存完，
                                // 不受 ExoPlayer 实时预读窗口（上限几十秒）限制
                                trackKey?.let { cacheRemainingTrack(it) }
                                musicPlaying.value = yosItem
                                MediaViewModelObject.setNowPlayingBackground(
                                    trackKey = yosItem.uri?.toString(),
                                    artworkUri = coverUri ?: yosItem.thumb
                                )
                                // 远程曲目与本地一致预载背景纹理，避免打开播放页时首帧现算闪黑
                                yos.music.player.ui.widgets.effects.preloadNowPlayingBackground(
                                    this@YosPlaybackService, trackKey, coverUri ?: yosItem.thumb)
                                if (hasTags) {
                                    applyTags(
                                        yosItem,
                                        "DB_CACHE",
                                        cached!!.title,
                                        cached.artist,
                                        cached.album,
                                        coverUri,
                                        cached.year,
                                        cached.lyrics,
                                        cached.duration,
                                        cached.trackNumber,
                                        cached.discNumber,
                                        cached.albumArtist,
                                        cached.genre,
                                        cached.composer,
                                        cached.bitrate,
                                        cached.sampleRate,
                                        cached.channels,
                                        sidecarLyrics = cached.sidecarLyrics,
                                        translationLyrics = cached.translationLyrics
                                    )
                                }
                                // 从缓存恢复质量信息，避免后台扫描结果丢失
                                val q = cached
                                if (q != null && ((q.bitrate ?: 0) > 0 || (q.sampleRate ?: 0) > 0)) {
                                    val updated = (musicPlaying.value ?: yosItem).copy(
                                        bitrate = AudioMetadataUtils.reliableBitrateKbps(q.bitrate ?: yosItem.bitrate, q.fileSize ?: yosItem.fileSize, q.duration ?: yosItem.duration) ?: q.bitrate ?: yosItem.bitrate,
                                        sampleRate = q.sampleRate ?: yosItem.sampleRate,
                                        channels = q.channels ?: yosItem.channels
                                    )
                                    musicPlaying.value = updated
                                    MusicLibrary.updateSongInFullList(updated)
                                    MediaViewModelObject.samplingRate.intValue = q.sampleRate ?: 0
                                    MediaViewModelObject.bitrate.intValue =
                                        AudioMetadataUtils.reliableBitrateKbps(q.bitrate, q.fileSize ?: yosItem.fileSize, q.duration ?: yosItem.duration) ?: 0
                                }
                            }
                            // 始终后台提取最新标签（远程文件标签可能已更新），缓存先展示
                            tagExtractJob?.cancel()
                            tagExtractJob = serviceScope.launch(Dispatchers.IO) { extractAndApplyTags(yosItem) }
                        } else {
                            yos.music.player.code.MediaController.onCase(yosItem)
                        }
                    }
                    super.onMediaItemTransition(mediaItem, reason)
                }

                /**
                 * 只取元数据、不取内容：比对本地记录的版本指纹与远程当前指纹。
                 * 不一致时清掉 SimpleCache 里该资源已缓存的音频字节（标签/封面缓存不动，
                 * 交给紧随其后的 extract 调用重新写入）——下次需要这些字节时会重新下载，
                 * 这正是 taglib 写标签可能改变文件长度后唯一安全的处理方式。
                 */
                private suspend fun checkRemoteIdentityAndInvalidateIfChanged(serverId: String, remotePath: String, uri: String) {
                    val cachedIdentity = yos.music.player.data.remote.RemoteTagDatabase.getIdentity(uri)
                    if (cachedIdentity == null) return // 从未记录过，没有比对基准，交给首次提取流程
                    val current = withContext(Dispatchers.IO) {
                        runCatching { yos.music.player.data.remote.RemoteServerManager.headMetadata(serverId, remotePath) }
                            .getOrDefault(yos.music.player.data.remote.RemoteFileIdentity())
                    }
                    if (current.isUnknown) return // 请求失败/服务器不支持：静默放弃，不误删好用的缓存
                    if (yos.music.player.data.remote.RemoteCacheInvalidation.shouldInvalidate(cachedIdentity, current)) {
                        removeCachedResources(listOf(uri))
                    }
                }

                private suspend fun extractAndApplyTags(item: yos.music.player.data.libraries.YosMediaItem) {
                    val path = item.uri?.path ?: return
                    val serverId = item.serverId ?: return
                    val uri = item.uri?.toString() ?: return
                    try {
                        if (!yos.music.player.data.remote.RemoteServerManager.isConnected(serverId)) {
                            yos.music.player.data.remote.RemoteServerManager.connect(serverId)
                        }
                        // 2026-11-28 起不再在每次切歌时自动做指纹比对清缓存：WebDAV 服务器对
                        // ETag/Last-Modified 的实现千差万别，一次误判就会把刚缓存好的整曲
                        // 删掉，表现为「明明缓存完了却显示没缓存、无法编辑」。先保留判定函数
                        // （checkRemoteIdentityAndInvalidateIfChanged）供将来更谨慎的场景使用，
                        // 不在这条常规播放路径里调用。
                        val result = yos.music.player.data.remote.RemoteTagExtractor.extract(serverId, path, uri)
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        yos.music.player.data.remote.RemoteTagDatabase.put(uri, yos.music.player.data.remote.CachedTags(
                            uri = uri,
                            title = result.title ?: item.title,
                            artist = result.artist ?: item.artists,
                            album = result.album ?: item.album,
                            albumArtist = result.albumArtist ?: item.albumArtists,
                            genre = result.genre ?: item.genre,
                            year = result.year ?: item.releaseYear ?: item.recordingYear,
                            duration = if ((result.duration ?: 0) > 0) result.duration else null,
                            trackNumber = result.trackNumber ?: item.trackNumber,
                            discNumber = result.discNumber ?: item.discNumber,
                            composer = result.composer ?: item.composer,
                            coverPath = result.coverUri?.toString(),
                            lyrics = result.lyrics,
                            sidecarLyrics = result.sidecarLyrics,
                            translationLyrics = result.translationLyrics,
                            bitrate = AudioMetadataUtils.reliableBitrateKbps(result.bitrate, item.fileSize, result.duration ?: item.duration),
                            sampleRate = result.sampleRate,
                            channels = result.channels,
                            fileSize = item.fileSize
                        ))
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            if (musicPlaying.value?.uri != item.uri) return@withContext
                            yos.music.player.data.remote.RemoteRetryManager.onTagExtractSuccess(uri)
                            yos.music.player.code.MediaController.refreshJob?.cancel()
                            applyTags(item, "TAGLIB",
                                result.title ?: item.title,
                                result.artist ?: item.artists,
                                result.album ?: item.album,
                                result.coverUri, result.year, result.lyrics,
                                result.duration,
                                result.trackNumber,
                                result.discNumber,
                                result.albumArtist,
                                result.genre,
                                result.composer,
                                result.bitrate,
                                result.sampleRate,
                                result.channels,
                                sidecarLyrics = result.sidecarLyrics,
                                translationLyrics = result.translationLyrics)
                            // 同步更新质量信息到 musicPlaying
                            val q = musicPlaying.value
                            if (q != null && ((result.bitrate ?: 0) > 0 || (result.sampleRate ?: 0) > 0 || (result.channels ?: 0) > 0)) {
                                musicPlaying.value = q.copy(
                                    bitrate = AudioMetadataUtils.reliableBitrateKbps(result.bitrate ?: q.bitrate, q.fileSize, result.duration ?: q.duration) ?: result.bitrate ?: q.bitrate,
                                    sampleRate = result.sampleRate ?: q.sampleRate,
                                    channels = result.channels ?: q.channels
                                )
                            }
                            musicPlaying.value?.let { MusicLibrary.updateSongInFullList(it) }
                            uiRefreshTrigger++
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        yos.music.player.data.remote.RemoteRetryManager.onTagExtractFailed(uri, serverId, path)
                    }
                }

                /*override fun onIsPlayingChanged(isPlaying: Boolean) {
                    saveData()
                    super.onIsPlayingChanged(isPlaying)
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    saveData()
                    super.onRepeatModeChanged(repeatMode)
                }

                override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                    saveData()
                    super.onShuffleModeEnabledChanged(shuffleModeEnabled)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState != Player.STATE_BUFFERING) {
                        saveData()
                    }
                    super.onPlaybackStateChanged(playbackState)
                }*/

                override fun onMediaMetadataChanged(metadata: androidx.media3.common.MediaMetadata) {
                    super.onMediaMetadataChanged(metadata)
                    val current = musicPlaying.value ?: return
                    val newTitle = metadata.title?.toString()
                    val newArtist = metadata.artist?.toString()
                    val newAlbum = metadata.albumTitle?.toString()
                    val newArtwork = metadata.artworkUri
                    val newTrackNumber = metadata.trackNumber?.toString()?.toIntOrNull()
                    val newDiscNumber = metadata.discNumber?.toString()?.toIntOrNull()
                    val newYear = metadata.releaseYear ?: metadata.recordingYear
                    val changed = (newTitle != null && newTitle != current.title) ||
                                  (newArtist != null && newArtist != current.artists) ||
                                  (newAlbum != null && newAlbum != current.album) ||
                                  (newArtwork != null && newArtwork != current.thumb)
                    val needTrackDisc = (newTrackNumber != null && current.trackNumber == null) ||
                                        (newDiscNumber != null && current.discNumber == null)
                    val needYear = newYear != null && current.releaseYear != newYear && current.recordingYear != newYear
                    if (changed || needYear) {
                        // EXOPLAYER 源只填充空字段，不覆盖已有标签
                        applyTags(current, "EXOPLAYER", newTitle, newArtist, newAlbum, newArtwork,
                            newYear, null)
                    }
                    if (needTrackDisc) {
                        // 音轨号/碟号为 null 时从 ExoPlayer 元数据补充
                        applyTags(current, "TAGLIB",
                            title = null, artist = null, album = null, thumb = null,
                            year = null, lyrics = null,
                            trackNumber = if (current.trackNumber == null) newTrackNumber else null,
                            discNumber = if (current.discNumber == null) newDiscNumber else null)
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                        SleepTimerManager.onManualPause()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    super.onIsPlayingChanged(isPlaying)
                    // 只在主动暂停时（playWhenReady=false）同步 UI，避免切歌/缓冲/拖进度条误触发
                    // Buffering may finish during fade-out after an explicit pause.
                    // Do not replace that requested pause with a transient playing event.
                    if (!yos.music.player.code.utils.player.shouldPublishPlaybackState(
                            isPlaying, player.playWhenReady, FadeExo.isPausePending
                        )) return
                    MediaViewModelObject.isPlaying.value = isPlaying
                    
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    android.util.Log.e("Flamingo", "播放错误: ${error.errorCodeName}", error)
                    super.onPlayerError(error)
                    val uri = player.currentMediaItem?.localConfiguration?.uri
                    if (uri != null && player.playWhenReady && !FadeExo.isPausePending &&
                        retryableNetworkPlaybackFailure(error.errorCode, uri.scheme, error.cause)) {
                        // 断网重试期间暂停后台尾部扫荡，避免继续占满连接池与主播放抢资源
                        fullTrackCacheJob?.cancel()
                        networkPlaybackRetry?.cancel()
                        networkRetryUri = uri.toString()
                        val retryDelay = networkPlaybackRetryDelayMs(networkRetryAttempt++)
                        MediaViewModelObject.isBuffering.value = true
                        networkPlaybackRetry = serviceScope.launch {
                            delay(retryDelay)
                            networkPlaybackRetry = null
                            withContext(Dispatchers.IO) {
                                yos.music.player.data.remote.RemoteServerManager.onNetworkRestored()
                            }
                            // Never resume a paused track or prepare an old song after a switch.
                            if (networkRetryUri == uri.toString() && player.playWhenReady &&
                                !FadeExo.isPausePending &&
                                player.currentMediaItem?.localConfiguration?.uri == uri) {
                                player.prepare()
                            }
                        }
                    } else {
                        cancelNetworkPlaybackRetry()
                        MediaViewModelObject.isBuffering.value = false
                        MediaViewModelObject.isPlaying.value = false
                    }
                }

                override fun onEvents(player: Player, events: Player.Events) {
                    if (!player.playWhenReady || FadeExo.isPausePending ||
                        (networkRetryUri != null && player.currentMediaItem?.localConfiguration?.uri?.toString() != networkRetryUri) ||
                        player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) {
                        cancelNetworkPlaybackRetry()
                    }
                    if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady && !FadeExo.isPausePending) {
                        pauseFullTrackCacheForBuffering()
                    } else if (player.playbackState == Player.STATE_READY && !isPlaybackStalled && networkRetryUri == null) {
                        player.currentMediaItem?.localConfiguration?.uri?.toString()?.let {
                            scheduleFullTrackCacheResume(it)
                        }
                    }
                    updateWaitingUi(player)
                    super.onEvents(player, events)

                    // 定时关闭: 检测歌曲播放完毕(STATE_ENDED)
                    if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                        if (player.playbackState == Player.STATE_ENDED) {
                            val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
                            SleepTimerManager.checkFinishCurrentSong(currentUri)
                            // 漫游模式：当前曲目自然播完后接续随机下一首。
                            // 定时关闭处于"播完当前歌退出"状态时不接续，否则切歌事件
                            // 会被定时器误判为手动切歌而取消退出。
                            if (yos.music.player.code.MediaController.wanderMode.value &&
                                !SleepTimerManager.isFinishingAfterCurrentSong()
                            ) {
                                yos.music.player.code.MediaController.wanderSkipToNext()
                            }
                        }
                    }

                    // 播放次数统计：播放超过一半时长才算一次有效播放
                    val counting = yos.music.player.code.MediaController.countingUri
                    if (counting != null) {
                        val duration = player.duration
                        val position = player.currentPosition
                        if (duration > 0 && position >= duration / 2) {
                            val uri = player.currentMediaItem?.localConfiguration?.uri
                            if (uri != null && SettingsLibrary.ListenHistory) {
                                MusicLibrary.incrementPlayCount(uri)
                                yos.music.player.data.libraries.ListenStatsLibrary.onValidPlay(uri.toString())
                            }
                            yos.music.player.code.MediaController.countingUri = null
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
                        saveDataWithDelay()
                    } else if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                        saveStatusOnlyAsync(delayMs = 300)
                    }
                }

            }
        )

        // 听歌统计 + 轻量级定期进度持久化：
        // 1. 每秒累计一次真实聆听的墙钟时间（严格 isPlaying 判定）；
        // 2. 每 5 秒将当前曲目与进度落盘（不重写整个播放队列），确保进程被强杀/adb 更新后
        //    仍能恢复到当前曲目与最近进度。
        listenDurationJob?.cancel()
        listenDurationJob = serviceScope.launch {
            var persistTicks = 0
            while (isActive) {
                delay(1000)
                val uri = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: continue
                if (!player.isPlaying) continue
                if (FadeExo.isPausePending) continue
                if (SettingsLibrary.ListenHistory) {
                    yos.music.player.data.libraries.ListenStatsLibrary.addListenDuration(
                        uri, 1000L
                    )
                }
                if (++persistTicks >= 5) {
                    persistTicks = 0
                    saveStatusOnlyAsync(delayMs = 0)
                }
            }
        }

        // 弱网欠载僵尸态看门狗：打破高延迟设备下 AudioTrackPositionTracker.hasPendingData() 误判
        // 导致的「STATE_READY 却零声响、进度停滞并每 3 秒回弹」闭环
        stallWatchdogJob?.cancel()
        stallWatchdogJob = serviceScope.launch {
            while (isActive) {
                delay(500L)
                val uri = player.currentMediaItem?.localConfiguration?.uri
                val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb")
                val shouldMonitor = player.playWhenReady &&
                    player.playbackState == Player.STATE_READY &&
                    !FadeExo.isPausePending
                val decision = stallWatchdog.onTick(
                    nowMs = android.os.SystemClock.elapsedRealtime(),
                    trackUri = uri?.toString(),
                    isRemote = isRemote,
                    shouldMonitor = shouldMonitor,
                    positionMs = player.currentPosition,
                    bufferedPositionMs = player.bufferedPosition,
                    isLoading = player.isLoading
                )
                when (decision.action) {
                    PlaybackStallAction.ENTER_STALLED -> {
                        isPlaybackStalled = true
                        updateWaitingUi(player)
                        pauseFullTrackCacheForBuffering()
                    }
                    PlaybackStallAction.RECOVER_STREAM -> {
                        isPlaybackStalled = true
                        updateWaitingUi(player)
                        pauseFullTrackCacheForBuffering()
                        if (uri != null && stallRecoveryJob?.isActive != true) {
                            stallRecoveryJob = serviceScope.launch {
                                android.util.Log.w(
                                    "Flamingo",
                                    "Playback stalled at ${decision.seekPositionMs}ms, forcing reconnect"
                                )
                                withContext(Dispatchers.IO) {
                                    yos.music.player.data.remote.RemoteServerManager.onNetworkRestored()
                                }
                                if (player.currentMediaItem?.localConfiguration?.uri == uri &&
                                    player.playWhenReady &&
                                    !FadeExo.isPausePending
                                ) {
                                    player.seekTo(decision.seekPositionMs)
                                    player.prepare()
                                }
                            }
                        }
                    }
                    PlaybackStallAction.RECOVERED -> {
                        isPlaybackStalled = false
                        updateWaitingUi(player)
                        uri?.toString()?.let { scheduleFullTrackCacheResume(it) }
                    }
                    PlaybackStallAction.NONE -> {
                        if (isPlaybackStalled != decision.isStalled) {
                            isPlaybackStalled = decision.isStalled
                            updateWaitingUi(player)
                        }
                    }
                }
            }
        }

        /*val repeatButton = CommandButton.Builder()
            .setIconResId(android.R.drawable.ic_media_rew)
            .setSessionCommand(SessionCommand(SAVE_TO_FAVORITES, Bundle()))
            .build()*/

        @Suppress("DEPRECATION")
        class YosMediaSessionCallback : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val sessionCommands =
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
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
                    setCustomButtons(forwardingPlayer)
                } else if (customCommand.customAction == repeatMode) {
                    when (player.repeatMode) {
                        REPEAT_MODE_OFF -> {
                            player.repeatMode = REPEAT_MODE_ALL
                        }

                        REPEAT_MODE_ALL -> {
                            player.repeatMode = REPEAT_MODE_ONE
                        }

                        else -> {
                            player.repeatMode = REPEAT_MODE_OFF
                        }
                    }
                    setCustomButtons(forwardingPlayer)
                }
                return Futures.immediateFuture(
                    SessionResult(SessionResult.RESULT_SUCCESS)
                )
            }
            /*override fun onMediaButtonEvent(
                session: MediaSession,
                controllerInfo: MediaSession.ControllerInfo,
                intent: Intent
            ): Boolean {
                val keyEvent = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                if (keyEvent != null) {
                    when (keyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            player.fadePlay()
                        }

                        KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            player.fadePause()
                        }

                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            player.seekToNextMediaItem()
                        }

                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            player.seekToPreviousMediaItem()
                        }
                    }
                }
                return super.onMediaButtonEvent(session, controllerInfo, intent)
            }*/
        }

        mediaSession =
            MediaSession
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
                .setCallback(YosMediaSessionCallback())
                .build()
        /*
                val mediaButtonReceiver = ComponentName(this, MediaButtonReceiver::class.java)
                val mediaButtonIntent = Intent(Intent.ACTION_MEDIA_BUTTON)
                mediaButtonIntent.component = mediaButtonReceiver
                val pendingIntent = PendingIntent.getBroadcast(this, 0, mediaButtonIntent, PendingIntent.FLAG_UPDATE_CURRENT)
                mediaSession.setMediaButtonReceiver(pendingIntent)
        */

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Flamingo Media Control"
            val descriptionText = "Flamingo Media Control Notification Channel"
            val importance = NotificationManager.IMPORTANCE_NONE
            val channel = NotificationChannel(channelID, name, importance).apply {
                description = descriptionText
                enableVibration(false)
                vibrationPattern = longArrayOf(0)
                setSound(null, null)
            }
            val notificationManager: NotificationManager =
                ContextCompat.getSystemService(
                    this,
                    NotificationManager::class.java
                ) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }

        val notificationProvider =
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(notificationID)
                .setChannelId(channelID)
                .build()

        /*DefaultMediaNotificationProvider(
            this,
            {
                notificationID
            },
            channelID,
            notificationID
        )*/

        notificationProvider.setSmallIcon(R.drawable.flamingo_icon_notification)

        this.setMediaNotificationProvider(
            TickerMediaNotificationProvider(notificationProvider) { tickerLyric }
        )

        setCustomButtons(forwardingPlayer)

        statusBarLyricsPublisher = StatusBarLyricsPublisher(
            context = this,
            scope = serviceScope,
            trackKeyProvider = { musicPlaying.value?.uri?.toString() },
            // 服务端直读进程内 ExoPlayer：发布器 10Hz 轮询不再走会话 binder 往返。
            positionProvider = { player.currentPosition },
            playingProvider = { player.isPlaying },
            trackInfoProvider = {
                musicPlaying.value?.let { music ->
                    LyricTrackInfo(
                        title = music.title.orEmpty(),
                        artist = music.artists.orEmpty(),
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
        if (
            current.mediaMetadata.title == title &&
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
        unregisterNetworkMonitor()
        focusPlayer = null
        audioPrefetchJob?.cancel()
        fullTrackCacheJob?.cancel()
        fullTrackCacheResumeJob?.cancel()
        tagExtractJob?.cancel()
        cancelNetworkPlaybackRetry()
        listenDurationJob?.cancel()
        stallWatchdogJob?.cancel()
        stallRecoveryJob?.cancel()
        stallWatchdog.reset()
        isPlaybackStalled = false
        yos.music.player.data.libraries.ListenStatsLibrary.flush()
        if (::statusBarLyricsPublisher.isInitialized) statusBarLyricsPublisher.stop()
        localLyricsLoader.cancel()
        yos.music.player.code.MediaController.refreshJob?.cancel()
        instance = null
        MediaViewModelObject.isBuffering.value = false
        yos.music.player.data.remote.RemoteRetryManager.clearPlaybackRetries()
        saveDataSync()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        // SimpleCache 保持进程级单例，不在此处 release()：避免 IO 线程仍在读/写缓存时触发
        // IllegalStateException/SQLiteException 或服务重建时锁死 audio_cache 目录
        FadeExo.cancelAnimator()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        yos.music.player.data.libraries.ListenStatsLibrary.flush()
        saveDataSync()
        super.onTaskRemoved(rootIntent)
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo
    ): MediaSession? = mediaSession
}
