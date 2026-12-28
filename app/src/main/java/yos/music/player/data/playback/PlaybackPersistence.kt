package yos.music.player.data.playback

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.tencent.mmkv.MMKV
import java.lang.ref.WeakReference
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import yos.music.player.UriTypeAdapter
import yos.music.player.data.libraries.PlayListV1
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.YosMediaItem

interface PlaybackPersistence {
    suspend fun savePlayList(playList: PlayListV1)
    suspend fun loadPlayList(): PlayListV1
    suspend fun savePlayStatus(status: PlayStatus)
    suspend fun loadPlayStatus(): PlayStatus
    suspend fun savePlayback(status: PlayStatus, playlist: PlayListV1?)
}

/**
 * Room-backed playback storage. Old MMKV values are imported once and deliberately
 * retained so a previous app build can still be used as a rollback path.
 */
class RoomPlaybackPersistence internal constructor(
    private val database: PlaybackDatabase,
    private val migrationPreferences: SharedPreferences,
    private val writePreview: (PlayStatus) -> Unit
) : PlaybackPersistence {
    constructor(context: Context) : this(
        PlaybackDatabase.get(context),
        context.applicationContext.getSharedPreferences(MIGRATION_PREFERENCES, Context.MODE_PRIVATE),
        { PlaybackStartupCache.write(it) }
    )

    private val dao = database.playbackDao()
    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(Uri::class.java, UriTypeAdapter())
        .create()
    private val writeMutex = Mutex()

    // The controller publishes immutable list snapshots. A status tick and a
    // shuffle need not rewrite every entry in the other unchanged queues.
    // Weak references avoid keeping a superseded library alive through Room.
    private class SavedQueues(playlist: PlayListV1) {
        val main = WeakReference(playlist.mainMusicList.orEmpty())
        val playing = WeakReference(playlist.playingMusicList.orEmpty())
        val source = WeakReference(playlist.sourceMusicList.orEmpty())
    }
    private var committed: SavedQueues? = null

    override suspend fun savePlayList(playList: PlayListV1) = writeMutex.withLock {
        persistLocked(null, playList, force = true)
    }

    override suspend fun savePlayStatus(status: PlayStatus) = savePlayback(status, null)

    override suspend fun savePlayback(status: PlayStatus, playlist: PlayListV1?) = writeMutex.withLock {
        persistLocked(status, playlist, force = false)
    }

    private suspend fun persistLocked(status: PlayStatus?, playlist: PlayListV1?, force: Boolean) {
        database.withTransaction {
            if (playlist != null) saveQueues(playlist, if (force) null else committed)
            // Write the enriched current track last. A stale queue entry with the
            // same URI must not replace its downloaded artwork or updated tags.
            if (status != null) {
                status.music?.let { dao.upsertSongs(listOf(toEntity(it))) }
                dao.upsertState(
                    PlaybackStateEntity(
                        currentStorageKey = status.music?.let(::songStorageKey),
                        positionMs = status.position.coerceAtLeast(0L),
                        shuffleEnabled = status.shuffleModeEnabled,
                        repeatMode = status.repeatMode,
                        playCounted = status.playCounted,
                        wanderMode = status.wanderMode,
                        queueIndex = status.queueIndex,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        if (playlist != null) committed = SavedQueues(playlist)
        if (status != null) runCatching { writePreview(status) }
        migrationPreferences.edit().apply {
            if (status != null) putBoolean(STATUS_MIGRATED, true)
            if (playlist != null) putBoolean(PLAYLIST_MIGRATED, true)
        }.apply()
    }

    private suspend fun saveQueues(playlist: PlayListV1, previous: SavedQueues?) {
        val main = playlist.mainMusicList.orEmpty()
        val playing = playlist.playingMusicList.orEmpty()
        val source = playlist.sourceMusicList.orEmpty()
        if (previous?.main?.get() != main) {
            replaceQueue(PlaybackQueueType.MAIN, main) { index, uri ->
                PlaybackQueueEntity(PlaybackQueueType.MAIN, index, null, null, uri)
            }
        }
        val playingChanged = previous?.playing?.get() !== playing
        val sourceChanged = previous?.source?.get() !== source
        if (!playingChanged && !sourceChanged) return

        val written = HashSet<String>()
        val songs = ArrayList<PlaybackSongEntity>(BATCH_SIZE)
        suspend fun saveEntries(type: String, items: List<YosMediaItem>) {
            replaceQueue(type, items) { index, song ->
                val key = songStorageKey(song)
                if (written.add(key)) songs.add(toEntity(song, key))
                if (songs.size == BATCH_SIZE) {
                    dao.upsertSongs(songs)
                    songs.clear()
                }
                PlaybackQueueEntity(type, index, key, song.mediaId, song.uri?.toString())
            }
        }
        if (playingChanged) saveEntries(PlaybackQueueType.PLAYING, playing)
        if (sourceChanged) {
            if (source === playing) {
                dao.deleteQueue(PlaybackQueueType.SOURCE)
                dao.copyQueue(PlaybackQueueType.PLAYING, PlaybackQueueType.SOURCE)
            } else {
                saveEntries(PlaybackQueueType.SOURCE, source)
            }
        }
        if (songs.isNotEmpty()) dao.upsertSongs(songs)
    }

    override suspend fun loadPlayList(): PlayListV1 {
        return writeMutex.withLock {
            migrateLegacyPlayListIfNeeded()
            val playlist = database.withTransaction {
                val main = dao.getUris(PlaybackQueueType.MAIN)
                val playing = dao.getKeys(PlaybackQueueType.PLAYING)
                val source = dao.getKeys(PlaybackQueueType.SOURCE)
                val decoded = HashMap<String, YosMediaItem?>()
                val batch = ArrayList<String>(BATCH_SIZE)
                suspend fun flush() {
                    if (batch.isEmpty()) return
                    for (entity in dao.getSongs(batch)) decoded[entity.storageKey] = decodeSong(entity)
                    batch.clear()
                }
                // Decode each URI once, even when the two queues have different
                // orders or repeated entries. Batches stay below SQLite's 999 bind limit.
                for (keys in listOf(playing, source)) {
                    for (key in keys) {
                        if (decoded.containsKey(key)) continue
                        decoded[key] = null
                        batch.add(key)
                        if (batch.size == BATCH_SIZE) flush()
                    }
                }
                flush()
                val queue = playing.mapNotNull(decoded::get).ifEmpty { null }
                PlayListV1(
                    mainMusicList = main.ifEmpty { null },
                    playingMusicList = queue,
                    sourceMusicList = if (source == playing) queue else source.mapNotNull(decoded::get).ifEmpty { null }
                )
            }
            committed = SavedQueues(playlist)
            playlist
        }
    }

    override suspend fun loadPlayStatus(): PlayStatus = writeMutex.withLock {
        migrateLegacyStatusIfNeeded()
        database.withTransaction {
            val state = dao.getState() ?: return@withTransaction emptyStatus()
            val music = state.currentStorageKey
                ?.let { dao.getSongs(listOf(it)).firstOrNull() }
                ?.let(::decodeSong)
            PlayStatus(music, state.positionMs, state.shuffleEnabled, state.repeatMode, state.playCounted,
                state.wanderMode, state.queueIndex)
        }
    }

    private suspend fun migrateLegacyPlayListIfNeeded() {
        if (migrationPreferences.getBoolean(PLAYLIST_MIGRATED, false)) return
        val legacy = loadLegacy<PlayListV1>(LEGACY_PLAYLIST_KEY) ?: PlayListV1(null, null)
        if (!legacy.mainMusicList.isNullOrEmpty() || !legacy.playingMusicList.isNullOrEmpty()) {
            persistLocked(null, legacy, force = true)
        } else {
            migrationPreferences.edit().putBoolean(PLAYLIST_MIGRATED, true).apply()
        }
    }

    private suspend fun migrateLegacyStatusIfNeeded() {
        if (migrationPreferences.getBoolean(STATUS_MIGRATED, false)) return
        val legacy = loadLegacy<PlayStatus>(LEGACY_STATUS_KEY)
        if (legacy != null) persistLocked(legacy, null, force = false)
        else migrationPreferences.edit().putBoolean(STATUS_MIGRATED, true).apply()
    }

    private suspend inline fun <T> replaceQueue(
        type: String, items: List<T>, row: (Int, T) -> PlaybackQueueEntity
    ) {
        dao.deleteQueue(type)
        val batch = ArrayList<PlaybackQueueEntity>(BATCH_SIZE)
        for ((index, item) in items.withIndex()) {
            batch.add(row(index, item))
            if (batch.size == BATCH_SIZE) {
                dao.upsertQueue(batch)
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) dao.upsertQueue(batch)
    }

    private fun toEntity(song: YosMediaItem, key: String = songStorageKey(song)) = PlaybackSongEntity(
        storageKey = key,
        mediaId = song.mediaId,
        uri = song.uri?.toString(),
        payload = gson.toJson(song),
        updatedAt = System.currentTimeMillis()
    )

    private fun decodeSong(entity: PlaybackSongEntity): YosMediaItem? =
        runCatching { gson.fromJson(entity.payload, YosMediaItem::class.java) }.getOrNull()

    private fun songStorageKey(song: YosMediaItem): String =
        song.uri?.toString()?.takeIf { it.isNotBlank() }
            ?: song.mediaId?.takeIf { it.isNotBlank() }
            ?: "anonymous:${gson.toJson(song).hashCode()}"

    private inline fun <reified T> loadLegacy(key: String): T? {
        val raw = MMKV.mmkvWithID(LEGACY_MMKV_ID).decodeString(key) ?: return null
        return runCatching {
            val type = object : TypeToken<T>() {}.type
            gson.fromJson<T>(raw, type)
        }.getOrNull()
    }

    private fun emptyStatus() = PlayStatus(null, 0L, false, 0)

    private companion object {
        const val BATCH_SIZE = 512
        const val LEGACY_MMKV_ID = "yos_player_core"
        const val LEGACY_PLAYLIST_KEY = "yos_play_list_v1"
        const val LEGACY_STATUS_KEY = "yos_player_play_status"
        const val MIGRATION_PREFERENCES = "playback_room_migration"
        const val PLAYLIST_MIGRATED = "playlist_migrated_v1"
        const val STATUS_MIGRATED = "status_migrated_v1"
    }
}
