package yos.music.player.code

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.Player
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.session.MediaController as SessionMediaController
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import yos.music.player.code.utils.lrc.LyricSource
import yos.music.player.code.utils.lrc.LyricsController
import yos.music.player.code.utils.lrc.chooseLyricCandidate
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.code.utils.player.PlaybackProgressSnapshot
import yos.music.player.code.utils.player.optionalPlaybackTask
import yos.music.player.code.utils.player.playbackProgressSnapshot
import yos.music.player.code.utils.player.playbackTail
import yos.music.player.code.utils.player.postPlaybackUpdate
import yos.music.player.code.utils.player.sanitizePersistedPositionMs
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.MusicLibrary.toYosMediaItem
import yos.music.player.data.libraries.PlayListV1
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.toUriStrings
import yos.music.player.data.libraries.uri
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.CachedTags
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteTagExtractor
import yos.music.player.ui.widgets.effects.preloadNowPlayingBackground

@Stable
object MediaController {
    @Stable
    val mainMusicList: List<YosMediaItem>
        get() = MusicLibrary.songs

    @Stable
    var playingMusicList = mutableStateOf<List<YosMediaItem>?>(null)

    @Stable
    var mediaControl: SessionMediaController? = null

    @Stable
    var musicPlaying = mutableStateOf<YosMediaItem?>(null)

    @Stable
    var mediaSession: MediaSession? = null

    @Stable
    var appContext: Context? = null

    /** 全局 UI 刷新计数器——扫描器/播放回调更新标签/歌词/封面后自增 */
    @Volatile var uiRefreshTrigger = 0

    /** 应用层随机播放标志。ExoPlayer 始终工作在顺序模式。 */
    @Stable
    var shuffleEnabled = mutableStateOf(false)

    /** 漫游模式：队列只保留当前一首，下一首由随机算法产生（不重复），禁用上一首。 */
    val wanderMode = mutableStateOf(false)

    /** 漫游会话中已播放过的 URI，全部播完后重新开始一轮 */
    private val wanderPlayedUris = mutableSetOf<String>()

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 原始播放列表（未打乱），用于关闭随机时恢复自然顺序 */
    var sourceMusicList: List<YosMediaItem>? = null

    internal val restoredPlayStatus = mutableStateOf<PlayStatus?>(null)

    private val prepareMutex = Mutex()
    internal var refreshJob: CompletableJob? = null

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
                YosPlaybackService.instance?.beginPlayCount(first.uri)
                mediaControl?.setMediaItems(listOf(item), 0, 0L)
                mediaControl?.prepare()
                mediaControl?.fadePlay()
                musicPlaying.value = first
                mediaControl?.let { YosPlaybackService.instance?.setCustomButtons(it) }
            }
            syncState()
        }
    }

    /** 统一的“下一首”入口：普通模式走队列，漫游模式立即触发下一次漫游选曲（暂停/缓冲态亦可） */
    fun skipToNext() {
        if (wanderMode.value) {
            wanderSkipToNext()
        } else {
            controllerScope.launch {
                mediaControl?.seekToNextMediaItem()
            }
        }
    }

    /** 漫游中切换下一首（点下一首按钮或当前曲目自然播完） */
    fun wanderSkipToNext() {
        controllerScope.launch {
            prepareMutex.withLock {
                if (!wanderMode.value) return@withLock
                val next = pickNextWanderTrack(musicPlaying.value?.uri?.toString()) ?: return@withLock
                next.uri?.toString()?.let { wanderPlayedUris.add(it) }
                val mc = mediaControl ?: return@withLock
                YosPlaybackService.instance?.beginPlayCount(next.uri)
                mc.addMediaItem(next.toMediaItem())
                if (mc.mediaItemCount > 1) mc.removeMediaItem(0)
                mc.prepare()
                mc.fadePlay()
                playingMusicList.value = listOf(next)
                sourceMusicList = listOf(next)
                musicPlaying.value = next
                syncState()
            }
        }
    }

    internal fun livePlayer(): Player? =
        YosPlaybackService.instance?.currentPlayerForUi() ?: mediaControl

    internal fun isActivelyPlaying(player: Player? = livePlayer()): Boolean =
        player?.isPlaying == true && YosPlaybackService.instance?.isPlaybackStalled != true

    internal fun playbackProgress(
        bufferKey: String? = null,
        bufferedFraction: Double? = null,
        sampledPositionMs: Long? = null
    ): PlaybackProgressSnapshot {
        val live = livePlayer()?.takeIf { it.currentMediaItem != null }
        val song = musicPlaying.value
        val restored = restoredPlayStatus.value?.takeIf { it.music?.uri == song?.uri }
        val duration = live?.duration?.takeIf { it > 0L } ?: song?.duration ?: 0L
        val bufferedMs = when {
            bufferKey == null || bufferKey != song?.uri?.toString() -> null
            bufferedFraction != null && duration > 0L -> (bufferedFraction * duration).toLong()
            else -> live?.bufferedPosition
        }
        return playbackProgressSnapshot(
            sampledPositionMs ?: live?.currentPosition, duration, restored?.position ?: 0L, song?.duration ?: 0L,
            playerBufferedPositionMs = bufferedMs
        )
    }

    suspend fun prepare(
        music: YosMediaItem,
        thisMusicList: List<YosMediaItem>,
        position: Long = 0L,
        shuffleModeEnabled: Boolean = false,
        repeatMode: Int = REPEAT_MODE_ALL,
        play: Boolean = true,
        sourceList: List<YosMediaItem>? = null,
        restoredPlayCounted: Boolean? = null
    ) {
        prepareMutex.withLock {
            if (!play && withContext(Dispatchers.Main) { (mediaControl?.mediaItemCount ?: 0) > 0 }) return@withLock
            wanderMode.value = false
            shuffleEnabled.value = shuffleModeEnabled

            if (!play || thisMusicList != playingMusicList.value) {
                val playbackList: List<YosMediaItem>
                val actualSourceList: List<YosMediaItem>

                if (!play && sourceList != null) {
                    actualSourceList = sourceList
                    playbackList = thisMusicList
                } else if (shuffleModeEnabled) {
                    actualSourceList = thisMusicList
                    val others = thisMusicList.filter { it.uri != music.uri }.shuffled()
                    playbackList = listOf(music) + others
                } else {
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
                    YosPlaybackService.instance?.beginPlayCount(
                        music.uri, position, if (play) false else restoredPlayCounted
                    )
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

                syncState()
            } else {
                val index = thisMusicList.indexOfFirst { it.uri == music.uri }
                withContext(Dispatchers.Main) {
                    val mc = mediaControl
                    // Selecting the current item again may only emit a seek.
                    if (mc != null) YosPlaybackService.instance?.beginPlayCount(music.uri)
                    if (mc != null && index in 0 until mc.mediaItemCount) {
                        mc.seekToDefaultPosition(index)
                        mc.fadePlay()
                        YosPlaybackService.instance?.setCustomButtons(mc)
                    } else if (mc != null) {
                        val itemList = thisMusicList.map { it.toMediaItem() }
                        val safeIdx = index.coerceAtLeast(0)
                        mc.setMediaItems(itemList, safeIdx, position)
                        mc.prepare()
                        mc.fadePlay()
                        YosPlaybackService.instance?.setCustomButtons(mc)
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
            val safePos = sanitizePersistedPositionMs(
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
        controllerScope.launch {
            prepareMutex.withLock {
                if (wanderMode.value) return@withLock
                val mc = mediaControl ?: return@withLock
                if (!mc.isConnected) return@withLock
                val actual = mc.currentMediaItem ?: return@withLock
                val uri = actual.localConfiguration?.uri ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                val current = queue.firstOrNull { it.uri == uri } ?: actual.toYosMediaItem()
                val enabled = !shuffleEnabled.value
                val tail = playbackTail(queue, sourceMusicList, uri, enabled) { it.uri }
                val tailItems = tail.map { it.toMediaItem() }
                val index = mc.currentMediaItemIndex
                if (index > 0) mc.moveMediaItem(index, 0)
                if (mc.mediaItemCount > 1) mc.removeMediaItems(1, mc.mediaItemCount)
                if (tailItems.isNotEmpty()) mc.addMediaItems(1, tailItems)
                playingMusicList.value = listOf(current) + tail
                shuffleEnabled.value = enabled
                YosPlaybackService.instance?.setCustomButtons(mc)
                optionalPlaybackTask(
                    onFailure = { android.util.Log.e("Flamingo", "随机播放状态保存失败", it) }
                ) { syncState() }
            }
        }
    }

    fun onCase(mediaItem: YosMediaItem) {
        refresh(mediaItem)
    }

    /** RemoteRetryManager 回调：应用已提取的标签 */
    fun applyExtractedTags(
        uri: String,
        serverId: String,
        remotePath: String,
        result: RemoteTagExtractor.ExtractedResult
    ) {
        val cur = musicPlaying.value ?: return
        if (cur.uri?.toString() != uri) return
        RemoteTagDatabase.put(
            uri,
            CachedTags(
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
            )
        )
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
                mc.currentMediaItem?.localConfiguration?.uri == u.uri
            ) {
                mc.replaceMediaItem(idx, u.toMediaItem())
            }
        }
        MusicLibrary.updateSongInFullList(u)
        uiRefreshTrigger++
        val lyricCandidate = chooseLyricCandidate(result.lyrics, result.sidecarLyrics)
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
        postPlaybackUpdate(job, { controllerScope.launch { it() } }) {
            val trackKey = music.uri?.toString()
            val actualKey = mediaControl?.currentMediaItem?.localConfiguration?.uri?.toString()
            if (actualKey != null && actualKey != trackKey) return@postPlaybackUpdate
            musicPlaying.value = music
            MediaViewModelObject.setNowPlayingBackground(trackKey, music.thumb)
            appContext?.let {
                preloadNowPlayingBackground(it, trackKey, music.thumb)
            }
            LyricsController.activateTrack(trackKey, mediaControl?.currentPosition?.toInt() ?: 0)
        }
    }
}
