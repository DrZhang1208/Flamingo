package yos.music.player.code

import android.util.Log
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.shuffleEnabled
import yos.music.player.code.MediaController.sourceMusicList
import yos.music.player.code.utils.player.optionalPlaybackTask
import yos.music.player.code.utils.player.resolvePersistedTrack
import yos.music.player.code.utils.player.sanitizePersistedPositionMs
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.MusicLibrary.toYosMediaItem
import yos.music.player.data.libraries.PlayListV1
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.toUriStrings

/**
 * 权威播放进度与队列持久化管理器：
 * 在主线程直接从服务端 ExoPlayer 采样当前曲目与进度，并做防抖异步落盘或销毁前同步落盘。
 */
internal class PlaybackPersistenceManager(
    private val serviceScope: CoroutineScope,
    private val playerProvider: () -> Player?,
    private val playCounts: PlaybackCountTracker
) {
    private data class PlaybackPersistenceSnapshot(
        val status: PlayStatus,
        val playing: List<YosMediaItem>,
        val source: List<YosMediaItem>?
    ) {
        // Only full saves need a library scan. Build its URI list on the IO dispatcher.
        fun playList() = PlayListV1(MediaController.mainMusicList.toUriStrings(), playing, source)
    }

    private var saveJob: Job? = null
    private var pendingSaveIncludesPlaylist: Boolean = false

    private fun capturePlaybackSnapshot(): PlaybackPersistenceSnapshot? {
        val player: Player = playerProvider() ?: return null
        val currentItem = player.currentMediaItem ?: return null
        val playerUri = currentItem.localConfiguration?.uri?.toString() ?: return null
        val playlist = playingMusicList.value
        val music = resolvePersistedTrack(
            playerUri = playerUri,
            musicPlaying = musicPlaying.value,
            playingList = playlist,
            fallbackItem = currentItem.toYosMediaItem()
        ) ?: return null
        val duration = player.duration.takeIf { it > 0L } ?: music.duration
        val rawPosition = player.currentPosition
        val pos = sanitizePersistedPositionMs(
            positionMs = rawPosition,
            durationMs = duration,
            playbackState = player.playbackState
        )
        // A completed track is restored at the beginning as a new playback.
        val playCounted = if (pos == 0L && (rawPosition > 0L || player.playbackState == Player.STATE_ENDED)) {
            false
        } else {
            playCounts.countedFor(playerUri, duration)
        }
        val shuffle = shuffleEnabled.value
        val repeat = runCatching { player.repeatMode }.getOrDefault(Player.REPEAT_MODE_ALL)
        return PlaybackPersistenceSnapshot(
            status = PlayStatus(music, pos, shuffle, repeat, playCounted),
            playing = playlist ?: listOf(music),
            source = sourceMusicList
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
            if (delayMs > 0) delay(delayMs)
            val saveList = pendingSaveIncludesPlaylist
            val snapshot = capturePlaybackSnapshot() ?: return@launch
            pendingSaveIncludesPlaylist = false
            withContext(Dispatchers.IO) {
                optionalPlaybackTask(
                    onFailure = { Log.e("Flamingo", "播放状态保存失败，继续播放", it) }
                ) {
                    MusicLibrary.updatePlayStatus(snapshot.status)
                    if (saveList) {
                        MusicLibrary.updatePlayList(snapshot.playList())
                    }
                }
            }
        }
    }

    fun saveDataSync() {
        saveJob?.cancel()
        val snapshot = capturePlaybackSnapshot() ?: return
        pendingSaveIncludesPlaylist = false
        runBlocking(Dispatchers.IO) {
            optionalPlaybackTask(
                onFailure = { Log.e("Flamingo", "播放状态保存失败", it) }
            ) {
                MusicLibrary.updatePlayStatus(snapshot.status)
                MusicLibrary.updatePlayList(snapshot.playList())
            }
        }
    }

    fun cancel() {
        saveJob?.cancel()
    }
}
