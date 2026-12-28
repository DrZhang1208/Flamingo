package yos.music.player.data.playback

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface PlaybackDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSongs(songs: List<PlaybackSongEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQueue(entries: List<PlaybackQueueEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(state: PlaybackStateEntity)

    @Query("DELETE FROM playback_queue WHERE queueType = :queueType")
    suspend fun deleteQueue(queueType: String)

    @Query("SELECT * FROM playback_queue WHERE queueType = :queueType ORDER BY queueIndex")
    suspend fun getQueue(queueType: String): List<PlaybackQueueEntity>

    @Query("SELECT uri FROM playback_queue WHERE queueType = :queueType AND uri IS NOT NULL ORDER BY queueIndex")
    suspend fun getUris(queueType: String): List<String>

    @Query("SELECT storageKey FROM playback_queue WHERE queueType = :queueType AND storageKey IS NOT NULL ORDER BY queueIndex")
    suspend fun getKeys(queueType: String): List<String>

    @Query("INSERT INTO playback_queue (queueType, queueIndex, storageKey, mediaId, uri) " +
        "SELECT :toType, queueIndex, storageKey, mediaId, uri FROM playback_queue WHERE queueType = :fromType")
    suspend fun copyQueue(fromType: String, toType: String)

    @Query("SELECT * FROM playback_songs WHERE storageKey IN (:keys)")
    suspend fun getSongs(keys: List<String>): List<PlaybackSongEntity>

    @Query("SELECT * FROM playback_state WHERE id = 1")
    suspend fun getState(): PlaybackStateEntity?
}
