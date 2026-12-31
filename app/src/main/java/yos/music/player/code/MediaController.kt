package yos.music.player.code

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.session.MediaController as SessionMediaController
import java.util.concurrent.atomic.AtomicBoolean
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
import yos.music.player.code.utils.player.RadioStation
import yos.music.player.code.utils.player.buildRadioPool
import yos.music.player.code.utils.player.clearAfterIndex
import yos.music.player.code.utils.player.moveListItem
import yos.music.player.code.utils.player.naturalQueueIndex
import yos.music.player.code.utils.player.optionalPlaybackTask
import yos.music.player.code.utils.player.pickNextRadioItem
import yos.music.player.code.utils.player.playbackProgressSnapshot
import yos.music.player.code.utils.player.playbackTail
import yos.music.player.code.utils.player.playbackIndex
import yos.music.player.code.utils.player.postPlaybackUpdate
import yos.music.player.code.utils.player.removeListItem
import yos.music.player.code.utils.player.replaceItemsByKey
import yos.music.player.code.utils.player.restoreNaturalQueue
import yos.music.player.code.utils.player.shouldAcceptMetadataStatus
import yos.music.player.code.utils.player.shuffleSource
import yos.music.player.code.utils.player.toRadioTrackInfo
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.uri
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.RemoteTagExtractor
import yos.music.player.ui.widgets.effects.preloadNowPlayingBackground

@Stable
object MediaController {
    @Stable
    val mainMusicList: List<YosMediaItem>
        get() = MusicLibrary.songs

    // Queue edits always replace the list. Comparing two large queues while
    // publishing a snapshot must not walk every item on the player thread.
    val playingMusicList = mutableStateOf<List<YosMediaItem>?>(null, referentialEqualityPolicy())
    internal val currentQueueIndex = mutableIntStateOf(-1)

    @Volatile
    var mediaControl: SessionMediaController? = null

    @Stable
    var musicPlaying = mutableStateOf<YosMediaItem?>(null)

    @Volatile
    var appContext: Context? = null

    /** 全局 UI 刷新计数器——扫描器/播放回调更新标签/歌词/封面后自增 */
    @Volatile var uiRefreshTrigger = 0

    /** 应用层随机播放标志。ExoPlayer 始终工作在顺序模式。 */
    @Stable
    var shuffleEnabled = mutableStateOf(false)

    /** 漫游/广播模式：优先播放手工插入的下一首，并持续在队尾预生成后续电台曲目，禁用上一首。 */
    val wanderMode = mutableStateOf(false)

    /** 当前激活的广播电台（私人漫游 / 我的收藏 / 艺人 / 流派 / 年代），非广播模式为 null */
    val activeRadioStation = mutableStateOf<RadioStation?>(null)

    private const val RADIO_LOOKAHEAD = 3
    private const val RADIO_HISTORY_LIMIT = 15

    /** 电台会话去重状态（均在 prepareMutex 下访问） */
    private val radioPlayedPrimary = mutableSetOf<String>()
    private val radioPlayedRelated = mutableSetOf<String>()
    private val radioRecentKeys = ArrayDeque<String>()
    private var radioLastArtist: String? = null
    private var radioLastWasRelated: Boolean = false

    private val controllerScope by lazy { CoroutineScope(SupervisorJob() + PlaybackThread.dispatcher) }

    /** 原始播放列表（未打乱），用于关闭随机时恢复自然顺序 */
    @Volatile var sourceMusicList: List<YosMediaItem>? = null
        private set

    internal val restoredPlayStatus = mutableStateOf<PlayStatus?>(null)

    private val prepareMutex = Mutex()
    internal var refreshJob: CompletableJob? = null
    private val pendingQueueMetadata = HashMap<Uri, YosMediaItem>()
    private val queueMetadataSyncScheduled = AtomicBoolean(false)

    /**
     * Propagates freshly scanned, downloaded, or edited track metadata into the live
     * playback queue (`playingMusicList`), natural unshuffled order (`sourceMusicList`),
     * and active track (`musicPlaying`) without blocking callers.
     */
    internal fun syncQueueMetadata(updates: List<YosMediaItem>) {
        if (updates.isEmpty()) return
        var shouldLaunch = false
        synchronized(pendingQueueMetadata) {
            var added = false
            for (song in updates) {
                val uri = song.uri ?: continue
                val existing = pendingQueueMetadata[uri]
                if (existing == null || shouldAcceptMetadataStatus(existing.tagScanStatus, song.tagScanStatus)) {
                    pendingQueueMetadata[uri] = song
                    added = true
                }
            }
            if (added && queueMetadataSyncScheduled.compareAndSet(false, true)) {
                shouldLaunch = true
            }
        }
        if (shouldLaunch) {
            controllerScope.launch { drainQueueMetadataSync() }
        }
    }

    private suspend fun drainQueueMetadataSync() {
        while (true) {
            val snapshot = synchronized(pendingQueueMetadata) {
                if (pendingQueueMetadata.isEmpty()) {
                    queueMetadataSyncScheduled.set(false)
                    return
                }
                HashMap(pendingQueueMetadata).also { pendingQueueMetadata.clear() }
            }
            prepareMutex.withLock {
                val queue = playingMusicList.value
                val source = sourceMusicList
                var changed = false
                if (!queue.isNullOrEmpty()) {
                    val updatedQueue = replaceItemsByKey(
                        list = queue,
                        updatesByKey = snapshot,
                        keyOf = { it.uri },
                        shouldReplace = { current, incoming ->
                            current != incoming &&
                                shouldAcceptMetadataStatus(current.tagScanStatus, incoming.tagScanStatus)
                        }
                    )
                    if (updatedQueue !== queue) {
                        playingMusicList.value = updatedQueue
                        changed = true
                    }
                }
                if (!source.isNullOrEmpty()) {
                    val updatedSource = if (source === queue) {
                        playingMusicList.value ?: source
                    } else {
                        replaceItemsByKey(
                            list = source,
                            updatesByKey = snapshot,
                            keyOf = { it.uri },
                            shouldReplace = { current, incoming ->
                                current != incoming &&
                                    shouldAcceptMetadataStatus(current.tagScanStatus, incoming.tagScanStatus)
                            }
                        )
                    }
                    if (updatedSource !== source) {
                        sourceMusicList = updatedSource
                        changed = true
                    }
                }
                val cur = musicPlaying.value
                val curFresh = cur?.uri?.let { snapshot[it] }
                if (cur != null && curFresh != null && curFresh != cur &&
                    shouldAcceptMetadataStatus(cur.tagScanStatus, curFresh.tagScanStatus)
                ) {
                    musicPlaying.value = curFresh
                    if (curFresh.thumb != cur.thumb) {
                        MediaViewModelObject.updateNowPlayingBackgroundIfCurrent(
                            curFresh.uri?.toString(),
                            curFresh.thumb
                        )
                    }
                    if (curFresh.thumb != cur.thumb || curFresh.title != cur.title ||
                        curFresh.artists != cur.artists || curFresh.album != cur.album
                    ) {
                        val mc = commandPlayer()
                        val idx = mc?.currentMediaItemIndex
                        if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                            mc.currentMediaItem?.localConfiguration?.uri == curFresh.uri
                        ) {
                            mc.replaceMediaItem(idx, curFresh.toMediaItem(loadRemoteTags = false))
                        }
                    }
                    changed = true
                }
                if (changed) {
                    uiRefreshTrigger++
                    YosPlaybackService.instance?.saveDataWithDelay()
                }
            }
        }
    }

    private fun resetRadioState() {
        radioPlayedPrimary.clear()
        radioPlayedRelated.clear()
        radioRecentKeys.clear()
        radioLastArtist = null
        radioLastWasRelated = false
    }

    private fun pickRadioBatch(
        station: RadioStation,
        count: Int,
        includeInitial: Boolean
    ): List<YosMediaItem> {
        if (count <= 0) return emptyList()
        val allInfos = MusicLibrary.songs.map { it.toRadioTrackInfo() }
        val favInfos = if (station is RadioStation.Favorites) {
            FavPlayListLibrary.favPlayList.map { it.toRadioTrackInfo() }
        } else emptyList()
        val pool = buildRadioPool(station, allInfos, favInfos)
        if (pool.primary.isEmpty() && pool.related.isEmpty()) return emptyList()

        val picks = ArrayList<YosMediaItem>(count)
        for (i in 0 until count) {
            val result = pickNextRadioItem(
                pool = pool,
                playedPrimaryKeys = radioPlayedPrimary,
                playedRelatedKeys = radioPlayedRelated,
                recentKeys = radioRecentKeys,
                lastArtist = radioLastArtist,
                lastWasRelated = radioLastWasRelated,
                isInitial = includeInitial && i == 0
            ) ?: break
            picks.add(result.picked.item)
            radioLastArtist = result.picked.artists.firstOrNull()
            radioLastWasRelated = result.fromRelated
        }
        return picks
    }

    /** 启动任意广播电台（无限滚动队列，预生成 RADIO_LOOKAHEAD 首待播曲目） */
    suspend fun startRadio(station: RadioStation): Boolean = prepareMutex.withLock {
        val prepared = withContext(Dispatchers.Default) {
            val savedPrimary = radioPlayedPrimary.toSet()
            val savedRelated = radioPlayedRelated.toSet()
            val savedRecent = radioRecentKeys.toList()
            val savedArtist = radioLastArtist
            val savedWasRelated = radioLastWasRelated
            resetRadioState()
            val picks = pickRadioBatch(station, count = 1 + RADIO_LOOKAHEAD, includeInitial = true)
            if (picks.isEmpty()) {
                radioPlayedPrimary.addAll(savedPrimary)
                radioPlayedRelated.addAll(savedRelated)
                radioRecentKeys.addAll(savedRecent)
                radioLastArtist = savedArtist
                radioLastWasRelated = savedWasRelated
                null
            } else {
                val items = picks.mapIndexed { idx, song -> song.toMediaItem(loadRemoteTags = idx == 0) }
                picks to items
            }
        } ?: return@withLock false

        val (queue, items) = prepared
        val first = queue.first()
        withContext(PlaybackThread.dispatcher) {
            val mc = commandPlayer() ?: return@withContext false
            restoredPlayStatus.value = null
            wanderMode.value = true
            activeRadioStation.value = station
            shuffleEnabled.value = false
            sourceMusicList = queue
            playingMusicList.value = queue
            currentQueueIndex.intValue = 0
            mc.shuffleModeEnabled = false
            mc.repeatMode = REPEAT_MODE_OFF
            YosPlaybackService.instance?.beginPlayCount(first.uri)
            mc.setMediaItems(items, 0, 0L)
            mc.prepare()
            mc.fadePlay()
            musicPlaying.value = first
            YosPlaybackService.instance?.setCustomButtons()
            syncState()
            true
        }
    }

    /** 开始私人漫游：委托给无限电台引擎 */
    suspend fun startWander() {
        startRadio(RadioStation.PersonalWander)
    }

    /** 在电台模式下维持队尾预生成曲目，并裁剪过旧历史防止内存增长 */
    internal fun ensureRadioLookahead() {
        controllerScope.launch {
            prepareMutex.withLock {
                if (!wanderMode.value) return@withLock
                val target = commandPlayer() ?: return@withLock
                val existing = playingMusicList.value ?: return@withLock
                val curIdx = target.currentMediaItemIndex
                if (curIdx < 0) return@withLock

                var workingQueue = existing
                var workingIdx = curIdx
                if (workingIdx > RADIO_HISTORY_LIMIT) {
                    val trim = (workingIdx - 8).coerceAtMost(target.mediaItemCount - 1)
                    if (trim > 0) {
                        target.removeMediaItems(0, trim)
                        workingQueue = if (trim < workingQueue.size) {
                            workingQueue.subList(trim, workingQueue.size).toList()
                        } else emptyList()
                        workingIdx = target.currentMediaItemIndex.coerceAtLeast(0)
                        sourceMusicList = workingQueue
                        playingMusicList.value = workingQueue
                        currentQueueIndex.intValue = workingIdx
                    }
                }

                val ahead = (workingQueue.size - 1 - workingIdx).coerceAtLeast(0)
                val needed = RADIO_LOOKAHEAD - ahead
                if (needed <= 0) return@withLock

                val station = activeRadioStation.value ?: RadioStation.PersonalWander
                val (extraSongs, extraItems) = withContext(Dispatchers.Default) {
                    val picks = pickRadioBatch(station, count = needed, includeInitial = false)
                    picks to picks.map { it.toMediaItem(loadRemoteTags = false) }
                }
                if (extraSongs.isEmpty() || !wanderMode.value || commandPlayer() !== target) return@withLock
                target.addMediaItems(extraItems)
                val updated = workingQueue + extraSongs
                sourceMusicList = updated
                playingMusicList.value = updated
                currentQueueIndex.intValue = target.currentMediaItemIndex
                syncState()
            }
        }
    }

    /** 统一的“下一首”入口：普通模式走队列，广播/漫游模式立即触发下一首并保持预补 */
    fun skipToNext() {
        if (wanderMode.value) {
            wanderSkipToNext()
        } else {
            controllerScope.launch {
                commandPlayer()?.seekToNextMediaItem()
            }
        }
    }

    /** 统一的“上一首”入口：广播/漫游模式不支持上一首 */
    fun skipToPrevious() {
        if (wanderMode.value) return
        controllerScope.launch {
            commandPlayer()?.seekToPreviousMediaItem()
        }
    }

    /** 广播/漫游中切换下一首（点下一首按钮或当前曲目自然播完） */
    fun wanderSkipToNext() {
        controllerScope.launch {
            var shouldTopUp = false
            prepareMutex.withLock {
                if (!wanderMode.value) return@withLock
                val target = commandPlayer() ?: return@withLock
                val pending = target.currentMediaItemIndex + 1
                if (pending in 1 until target.mediaItemCount) {
                    val next = playingMusicList.value?.getOrNull(pending) ?: return@withLock
                    seekQueueItem(target, pending, next)
                    shouldTopUp = true
                } else {
                    val station = activeRadioStation.value ?: RadioStation.PersonalWander
                    val (picks, items) = withContext(Dispatchers.Default) {
                        val batch = pickRadioBatch(station, count = 1 + RADIO_LOOKAHEAD, includeInitial = false)
                        batch to batch.mapIndexed { idx, song -> song.toMediaItem(loadRemoteTags = idx == 0) }
                    }
                    if (picks.isEmpty() || commandPlayer() !== target) return@withLock
                    val next = picks.first()
                    YosPlaybackService.instance?.beginPlayCount(next.uri)
                    target.setMediaItems(items, 0, 0L)
                    target.prepare()
                    target.fadePlay()
                    sourceMusicList = picks
                    playingMusicList.value = picks
                    currentQueueIndex.intValue = 0
                    musicPlaying.value = next
                    syncState()
                }
            }
            if (shouldTopUp) ensureRadioLookahead()
        }
    }

    // The UI owns Media3's controller mirror. Queue mutations and service
    // callbacks use the authoritative player only from its application looper.
    internal fun commandPlayer(): Player? = if (PlaybackThread.isCurrent()) {
        YosPlaybackService.instance?.sessionPlayerForCommands()
    } else {
        mediaControl?.takeIf { it.applicationLooper == android.os.Looper.myLooper() && it.isConnected }
    }

    internal fun livePlayer(): Player? = if (PlaybackThread.isCurrent()) {
        YosPlaybackService.instance?.playerOnPlaybackThread()
    } else commandPlayer()

    // Main's controller receives a timeline asynchronously. A transition may have
    // already published the new song on PlaybackThread (including a duplicate URI).
    internal fun playerForCurrentTrack(song: YosMediaItem? = musicPlaying.value): Player? {
        if (song == null) return null
        val player = livePlayer() ?: return null
        val index = currentQueueIndex.intValue
        if (index >= 0 && player.currentMediaItemIndex != index) return null
        val item = player.currentMediaItem ?: return null
        val uri = item.localConfiguration?.uri
        return when {
            uri != null && uri != song.uri -> null
            item.mediaId != (song.mediaId ?: song.uri?.toString()) -> null
            else -> player
        }
    }

    internal fun isActivelyPlaying(player: Player?): Boolean =
        player?.isPlaying == true && YosPlaybackService.instance?.isPlaybackStalled != true

    internal fun playbackProgress(
        bufferKey: String? = null,
        bufferedFraction: Double? = null,
        sampledPositionMs: Long? = null
    ): PlaybackProgressSnapshot {
        val song = musicPlaying.value
        val live = playerForCurrentTrack(song)
        val restored = restoredPlayStatus.value?.takeIf {
            it.music?.uri == song?.uri && (currentQueueIndex.intValue < 0 ||
                it.queueIndex == null || it.queueIndex == currentQueueIndex.intValue)
        }
        val duration = live?.duration?.takeIf { it > 0L } ?: song?.duration ?: 0L
        val bufferedMs = when {
            bufferKey == null || bufferKey != song?.uri?.toString() -> null
            bufferedFraction != null && duration > 0L -> (bufferedFraction * duration).toLong()
            else -> live?.bufferedPosition
        }
        return playbackProgressSnapshot(
            live?.let { sampledPositionMs ?: it.currentPosition }, duration, restored?.position ?: 0L, song?.duration ?: 0L,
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
        restoredPlayCounted: Boolean? = null,
        queueIndex: Int? = null,
        restoredWander: Boolean = false,
        restoreOwner: YosPlaybackService? = null
    ) = withContext(PlaybackThread.dispatcher) {
        prepareMutex.withLock {
            if (restoreOwner != null && YosPlaybackService.instance !== restoreOwner) return@withLock
            val target = commandPlayer() ?: return@withLock
            if (!play && target.mediaItemCount > 0) return@withLock
            val currentQueue = playingMusicList.value
            val canSeek = play && !wanderMode.value && shuffleModeEnabled == shuffleEnabled.value &&
                target.mediaItemCount == thisMusicList.size && thisMusicList.isNotEmpty()
            if (canSeek) {
                val index = if (thisMusicList === currentQueue && queueIndex != null &&
                    queueIndex in thisMusicList.indices && thisMusicList[queueIndex].uri == music.uri
                ) queueIndex else withContext(Dispatchers.Default) {
                    if (thisMusicList == currentQueue) {
                        playbackIndex(thisMusicList, queueIndex, music.uri) { it.uri }
                    } else -1
                }
                if (index >= 0 && commandPlayer() === target) {
                    seekQueueItem(target, index, music)
                    return@withLock
                }
            }
            // No player or shared UI state is mutated during queue construction.
            val (queue, index, items, original) = withContext(Dispatchers.Default) {
                val ordered = if (shuffleModeEnabled && play) {
                    listOf(music) + playbackTail(thisMusicList, null, music.uri, true, queueIndex) { it.uri }
                } else thisMusicList
                val start = playbackIndex(ordered, if (play && shuffleModeEnabled) 0 else queueIndex, music.uri) { it.uri }
                val selected = if (start < 0) listOf(music) else ordered
                val source = when {
                    !play -> sourceList ?: selected
                    shuffleModeEnabled && queueIndex != null && thisMusicList.getOrNull(queueIndex)?.uri == music.uri ->
                        shuffleSource(thisMusicList, queueIndex) { it.uri }
                    else -> thisMusicList
                }
                val initial = start.coerceAtLeast(0)
                val mediaItems = selected.mapIndexed { i, song ->
                    song.toMediaItem(loadRemoteTags = i == initial)
                }
                PreparedQueue(selected, initial, mediaItems, source)
            }
            if (commandPlayer() !== target || (!play && target.mediaItemCount > 0)) return@withLock
            if (play) restoredPlayStatus.value = null
            wanderMode.value = !play && restoredWander
            if (wanderMode.value) {
                resetRadioState()
                if (activeRadioStation.value == null) {
                    activeRadioStation.value = RadioStation.PersonalWander
                }
            } else {
                activeRadioStation.value = null
            }
            shuffleEnabled.value = shuffleModeEnabled
            sourceMusicList = original
            playingMusicList.value = queue
            currentQueueIndex.intValue = index
            target.shuffleModeEnabled = false
            YosPlaybackService.instance?.beginPlayCount(
                music.uri, position, if (play) false else restoredPlayCounted
            )
            target.setMediaItems(items, index, position)
            target.prepare()
            musicPlaying.value = music
            if (!play) {
                MediaViewModelObject.isPlaying.value = false
                refresh(music)
            }
            target.repeatMode = repeatMode
            YosPlaybackService.instance?.setCustomButtons()
            if (play) target.fadePlay()
            syncState()
        }
    }

    private data class PreparedQueue(
        val songs: List<YosMediaItem>,
        val index: Int,
        val items: List<MediaItem>,
        val source: List<YosMediaItem>
    )

    /** A stale row click must not select an unrelated song after a shuffle or edit. */
    internal fun playQueueItem(index: Int, expected: YosMediaItem) {
        controllerScope.launch {
            prepareMutex.withLock {
                val target = commandPlayer() ?: return@withLock
                val current = playingMusicList.value?.getOrNull(index) ?: return@withLock
                if (current.uri != expected.uri) return@withLock
                seekQueueItem(target, index, current)
            }
        }
    }

    private fun seekQueueItem(target: Player, index: Int, song: YosMediaItem) {
        if (index !in 0 until target.mediaItemCount) return
        restoredPlayStatus.value = null
        // Selecting the current item again may only emit a seek.
        YosPlaybackService.instance?.beginPlayCount(song.uri)
        currentQueueIndex.intValue = index
        target.seekToDefaultPosition(index)
        target.fadePlay()
        YosPlaybackService.instance?.setCustomButtons()
    }

    internal fun playNext(music: YosMediaItem, onAdded: () -> Unit) {
        controllerScope.launch {
            prepareMutex.withLock {
                val target = commandPlayer() ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                val source = sourceMusicList ?: queue
                while (commandPlayer() === target) {
                    val index = target.currentMediaItemIndex
                    val current = queue.getOrNull(index) ?: return@withLock
                    if (current.uri != target.currentMediaItem?.localConfiguration?.uri) return@withLock
                    val (updated, ordered, item) = withContext(Dispatchers.Default) {
                        val next = queue.toMutableList().apply { add(index + 1, music) }
                        val original = if (source === queue) next else source.toMutableList().apply {
                            val anchor = naturalQueueIndex(queue, source, index) { it.uri }
                            add(if (anchor < 0) size else anchor + 1, music)
                        }
                        Triple(next, original, music.toMediaItem())
                    }
                    if (index != target.currentMediaItemIndex) continue
                    if (commandPlayer() !== target) return@withLock
                    target.addMediaItem(index + 1, item)
                    sourceMusicList = ordered
                    playingMusicList.value = updated
                    controllerScope.launch(Dispatchers.Main.immediate) { onAdded() }
                    syncState()
                    break
                }
            }
        }
    }

    internal fun playLast(music: YosMediaItem, onAdded: () -> Unit) {
        controllerScope.launch {
            val target = commandPlayer() ?: return@launch
            val currentQueue = playingMusicList.value
            if (currentQueue.isNullOrEmpty() || target.mediaItemCount == 0) {
                prepare(music, listOf(music), play = true)
                controllerScope.launch(Dispatchers.Main.immediate) { onAdded() }
                return@launch
            }
            prepareMutex.withLock {
                val activeTarget = commandPlayer() ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                val source = sourceMusicList ?: queue
                val (updated, ordered, item) = withContext(Dispatchers.Default) {
                    val next = queue + music
                    val original = if (source === queue) next else source + music
                    Triple(next, original, music.toMediaItem())
                }
                if (commandPlayer() !== activeTarget) return@withLock
                activeTarget.addMediaItem(item)
                sourceMusicList = ordered
                playingMusicList.value = updated
                controllerScope.launch(Dispatchers.Main.immediate) { onAdded() }
                syncState()
            }
        }
    }

    internal fun removeQueueItem(index: Int, expected: YosMediaItem) {
        controllerScope.launch {
            prepareMutex.withLock {
                val target = commandPlayer() ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                if (queue.size <= 1 || queue.getOrNull(index)?.uri != expected.uri) return@withLock
                if (index !in 0 until target.mediaItemCount) return@withLock
                val source = sourceMusicList ?: queue
                val updated = removeListItem(queue, index)
                val updatedSource = if (source === queue) updated else {
                    val matchIndex = source.indexOfFirst { it.uri == expected.uri }
                    if (matchIndex >= 0) removeListItem(source, matchIndex) else source
                }
                target.removeMediaItem(index)
                sourceMusicList = updatedSource
                playingMusicList.value = updated
                currentQueueIndex.intValue = target.currentMediaItemIndex
                syncState()
            }
            if (wanderMode.value) ensureRadioLookahead()
        }
    }

    internal fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        controllerScope.launch {
            prepareMutex.withLock {
                val target = commandPlayer() ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                if (fromIndex == toIndex || fromIndex !in queue.indices || toIndex !in queue.indices) return@withLock
                if (fromIndex !in 0 until target.mediaItemCount || toIndex !in 0 until target.mediaItemCount) return@withLock
                val updated = moveListItem(queue, fromIndex, toIndex)
                target.moveMediaItem(fromIndex, toIndex)
                playingMusicList.value = updated
                if (!shuffleEnabled.value) {
                    sourceMusicList = updated
                }
                currentQueueIndex.intValue = target.currentMediaItemIndex
                syncState()
            }
        }
    }

    internal fun clearUpcomingQueue() {
        controllerScope.launch {
            prepareMutex.withLock {
                if (wanderMode.value) return@withLock
                val target = commandPlayer() ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                val idx = target.currentMediaItemIndex
                if (idx < 0 || idx + 1 >= target.mediaItemCount) return@withLock
                target.removeMediaItems(idx + 1, target.mediaItemCount)
                val updated = clearAfterIndex(queue, idx)
                playingMusicList.value = updated
                sourceMusicList = updated
                currentQueueIndex.intValue = target.currentMediaItemIndex
                syncState()
            }
        }
    }

    private fun syncState() {
        YosPlaybackService.instance?.saveDataNow()
    }

    fun toggleShuffle() {
        controllerScope.launch {
            prepareMutex.withLock {
                if (wanderMode.value) return@withLock
                val target = commandPlayer() ?: return@withLock
                val queue = playingMusicList.value ?: return@withLock
                val enabled = !shuffleEnabled.value
                val source = if (enabled) queue else sourceMusicList ?: queue
                while (true) {
                    val index = target.currentMediaItemIndex
                    val current = queue.getOrNull(index) ?: return@withLock
                    if (current.uri != target.currentMediaItem?.localConfiguration?.uri) return@withLock
                    if (enabled) {
                        val (updated, tailItems, original) = withContext(Dispatchers.Default) {
                            val tail = playbackTail(queue, source, current.uri, true, index) { it.uri }
                            val next = listOf(current) + tail
                            val original = shuffleSource(queue, index) { it.uri }
                            Triple(next, tail.map { it.toMediaItem(loadRemoteTags = false) }, original)
                        }
                        if (commandPlayer() !== target) return@withLock
                        // Automatic playback can advance while a large shuffle is prepared.
                        if (target.currentMediaItemIndex != index) continue
                        if (index > 0) target.moveMediaItem(index, 0)
                        if (target.mediaItemCount > 1 || tailItems.isNotEmpty()) {
                            target.replaceMediaItems(1, target.mediaItemCount, tailItems)
                        }
                        sourceMusicList = original
                        playingMusicList.value = updated
                        currentQueueIndex.intValue = 0
                    } else {
                        val (plan, prefixItems, suffixItems) = withContext(Dispatchers.Default) {
                            val restored = restoreNaturalQueue(queue, source, index) { it.uri }
                            Triple(
                                restored,
                                restored.prefix.map { it.toMediaItem(loadRemoteTags = false) },
                                restored.suffix.map { it.toMediaItem(loadRemoteTags = false) }
                            )
                        }
                        if (commandPlayer() !== target) return@withLock
                        if (target.currentMediaItemIndex != index) continue
                        if (index > 0 || prefixItems.isNotEmpty()) {
                            target.replaceMediaItems(0, index, prefixItems)
                        }
                        val tailStart = plan.currentIndex + 1
                        if (target.mediaItemCount > tailStart || suffixItems.isNotEmpty()) {
                            target.replaceMediaItems(tailStart, target.mediaItemCount, suffixItems)
                        }
                        sourceMusicList = plan.queue
                        playingMusicList.value = plan.queue
                        currentQueueIndex.intValue = plan.currentIndex
                    }
                    break
                }
                shuffleEnabled.value = enabled
                YosPlaybackService.instance?.setCustomButtons()
                optionalPlaybackTask(
                    onFailure = { android.util.Log.e("Flamingo", "随机播放状态保存失败", it) }
                ) { syncState() }
            }
        }
    }

    fun onCase(mediaItem: YosMediaItem) {
        refresh(mediaItem)
    }

    /** Only the selected, successfully scanned track can update live metadata. */
    internal fun onTrackScanned(uri: String, result: RemoteTagExtractor.ExtractedResult) {
        if (musicPlaying.value?.uri?.toString() != uri) return
        controllerScope.launch { applyExtractedTags(uri, result, updateLibrary = false) }
    }

    /** RemoteRetryManager 回调：应用已提取的标签 */
    internal fun applyExtractedTags(
        uri: String,
        result: RemoteTagExtractor.ExtractedResult,
        updateLibrary: Boolean = true
    ) {
        val cur = musicPlaying.value ?: return
        if (cur.uri?.toString() != uri || livePlayer()?.currentMediaItem?.localConfiguration?.uri != cur.uri) return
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
            val mc = commandPlayer()
            val idx = mc?.currentMediaItemIndex
            if (mc != null && idx != null && idx in 0 until mc.mediaItemCount &&
                mc.currentMediaItem?.localConfiguration?.uri == u.uri
            ) {
                mc.replaceMediaItem(idx, u.toMediaItem(loadRemoteTags = false))
            }
        }
        syncQueueMetadata(listOf(u))
        if (updateLibrary) MusicLibrary.postSongUpdate(u)
        uiRefreshTrigger++
        val lyricCandidate = chooseLyricCandidate(result.lyrics, result.sidecarLyrics)
        if (lyricCandidate != null) {
            LyricsController.submitRawLyricsAsync(
                trackKey = uri,
                rawLyrics = lyricCandidate.first,
                currentPositionMs = livePlayer()?.currentPosition?.toInt() ?: 0,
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
            val actualKey = livePlayer()?.currentMediaItem?.localConfiguration?.uri?.toString()
            if (actualKey != null && actualKey != trackKey) return@postPlaybackUpdate
            musicPlaying.value = music
            MediaViewModelObject.setNowPlayingBackground(trackKey, music.thumb)
            appContext?.let {
                preloadNowPlayingBackground(it, trackKey, music.thumb)
            }
            LyricsController.activateTrack(trackKey, livePlayer()?.currentPosition?.toInt() ?: 0)
        }
    }
}
