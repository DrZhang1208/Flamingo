package yos.music.player.code

import android.util.Log
import androidx.media3.common.Player
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.shuffleEnabled
import yos.music.player.code.MediaController.sourceMusicList
import yos.music.player.code.utils.player.optionalPlaybackTask
import yos.music.player.code.utils.player.playerMatchesQueuePosition
import yos.music.player.code.utils.player.resolvePersistedTrack
import yos.music.player.code.utils.player.sanitizePersistedPositionMs
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toYosMediaItem
import yos.music.player.data.libraries.PlayListV1
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.toUriStrings

internal class PlaybackSnapshot(
    val sequence: Long,
    val libraryRevision: Long,
    val status: PlayStatus,
    val playing: List<YosMediaItem>,
    val source: List<YosMediaItem>?
)

/**
 * Runs exclusively on IO. A delayed tick must never overwrite a newer shutdown
 * snapshot, and a failed transaction must not mark its queue clean.
 */
internal class PlaybackSnapshotWriter(
    private val library: () -> List<YosMediaItem>,
    private val commit: suspend (PlayStatus, PlayListV1?) -> Unit
) {
    private val mutex = Mutex()
    private var saved: PlaybackSnapshot? = null
    private var previousLibrary: WeakReference<List<YosMediaItem>>? = null
    private var mainUris: List<String> = emptyList()

    suspend fun write(snapshot: PlaybackSnapshot) = mutex.withLock {
        val previous = saved
        if (previous != null && previous.sequence >= snapshot.sequence) return@withLock
        // All controller mutations publish a new list. No structural equality,
        // URI conversion or library access on pause, seek and progress ticks.
        val queueChanged = previous == null || previous.playing !== snapshot.playing || previous.source !== snapshot.source
        val checkLibrary = previous?.libraryRevision != snapshot.libraryRevision || queueChanged
        val main = if (checkLibrary) library() else null
        val libraryChanged = main != null && previousLibrary?.get() !== main
        val uris = if (libraryChanged) checkNotNull(main).toUriStrings() else mainUris
        val queue = if (queueChanged || libraryChanged) {
            PlayListV1(uris, snapshot.playing, snapshot.source)
        } else null
        commit(snapshot.status, queue)
        saved = snapshot
        if (main != null && libraryChanged) {
            previousLibrary = WeakReference(main)
            mainUris = uris
        }
    }
}

/** ExoPlayer is sampled on its application thread. Only the pending delay is cancellable. */
internal class PlaybackPersistenceManager(
    private val serviceScope: CoroutineScope,
    private val playerProvider: () -> Player?,
    private val playCounts: PlaybackCountTracker
) {
    private val writer = PlaybackSnapshotWriter({ MediaController.mainMusicList }, MusicLibrary::updatePlayback)
    private var delayedSave: Job? = null
    private var awaitingPlayerQueue = false
    private var libraryRevision = 0L
    @Volatile private var sequence = 0L

    private fun capturePlaybackSnapshot(): PlaybackSnapshot? {
        val player = playerProvider() ?: return null
        val currentItem = player.currentMediaItem ?: return null
        val uri = currentItem.localConfiguration?.uri ?: return null
        val playlist = playingMusicList.value
        val index = player.currentMediaItemIndex
        if (!playerMatchesQueuePosition(
                playlist?.size ?: 0, MediaController.currentQueueIndex.intValue,
                player.mediaItemCount, index
            )
        ) return null
        val music = resolvePersistedTrack(
            uri.toString(), musicPlaying.value, playlist, index, { currentItem.toYosMediaItem() }
        ) { it.uri?.toString() } ?: return null
        val duration = player.duration.takeIf { it > 0L } ?: music.duration
        val rawPosition = player.currentPosition
        val pos = sanitizePersistedPositionMs(rawPosition, duration, player.playbackState)
        val playCounted = if (pos == 0L && (rawPosition > 0L || player.playbackState == Player.STATE_ENDED)) {
            false
        } else {
            playCounts.countedFor(uri.toString(), duration)
        }
        val repeat = runCatching { player.repeatMode }.getOrDefault(Player.REPEAT_MODE_ALL)
        return PlaybackSnapshot(
            sequence = ++sequence,
            libraryRevision = libraryRevision,
            status = PlayStatus(music, pos, shuffleEnabled.value, repeat, playCounted,
                wanderMode = MediaController.wanderMode.value, queueIndex = index),
            playing = playlist ?: listOf(music),
            source = sourceMusicList
        )
    }

    fun saveDataNow() = schedule(0, checkLibrary = true)

    fun saveDataWithDelay() = schedule(200, checkLibrary = true)

    fun saveStatusOnlyAsync(delayMs: Long = 0) = schedule(delayMs, checkLibrary = false)

    fun onTimelineChanged() {
        // Moving the current item to the head during a shuffle may only emit
        // TIMELINE_CHANGED. Do not save on every metadata-only lyric refresh.
        if (awaitingPlayerQueue) saveStatusOnlyAsync(delayMs = 200)
    }

    private fun schedule(delayMs: Long, checkLibrary: Boolean) {
        // Library scans and queue preparation can finish on a worker thread.
        serviceScope.launch {
            if (checkLibrary) libraryRevision++
            delayedSave?.cancel()
            if (delayMs > 0) {
                delayedSave = serviceScope.launch {
                    delay(delayMs)
                    saveCurrent()
                }
            } else saveCurrent()
        }
    }

    private fun saveCurrent() {
        val snapshot = capturePlaybackSnapshot()
        awaitingPlayerQueue = snapshot == null && playingMusicList.value != null
        if (snapshot == null) return
        serviceScope.launch(Dispatchers.IO) {
            if (snapshot.sequence != sequence) return@launch
            persist(snapshot)
        }
    }

    private suspend fun persist(snapshot: PlaybackSnapshot) {
        optionalPlaybackTask(onFailure = { Log.e("Flamingo", "播放状态保存失败", it) }) {
            writer.write(snapshot)
        }
    }

    // Called only on the playback looper during teardown or a forced exit.
    // Preserve write ordering across service recreation without blocking Main.
    fun saveDataSync() {
        check(PlaybackThread.isCurrent())
        delayedSave?.cancel()
        val snapshot = capturePlaybackSnapshot() ?: return
        runBlocking(Dispatchers.IO) { persist(snapshot) }
    }
}
