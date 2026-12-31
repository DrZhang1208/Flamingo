package yos.music.player.data.libraries

import android.net.Uri
import android.os.Parcelable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.funny.data_saver.core.mutableDataSaverListStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import yos.music.player.data.PlayListSaver
import java.util.UUID

// DataSaver captures the immutable list at assignment. Serialize its JSON writes so an
// older large edit cannot finish after a newer one. UI state is still published immediately.
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val playlistWriter = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

// Keep edits ordered through menu dismissal/navigation. Disk writes have their own
// queue so a pending JSON serialization cannot stall subsequent taps.
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val playlistEdits = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

@Stable
@Parcelize
data class PlayList(
    val listID: String,
    val name: String,
    val songDataList: List<Uri>
) : Parcelable

@Stable
object PlayListLibrary {
    internal fun edit(block: PlayListLibrary.() -> Unit) = playlistEdits.launch {
        block(this@PlayListLibrary)
    }

    var playList by mutableDataSaverListStateOf(
        dataSaverInterface = PlayListSaver,
        async = true,
        coroutineScope = playlistWriter,
        key = "yos_play_list",
        initialValue = listOf<PlayList>()
    )
        private set

    fun PlayList.addMusic(music: YosMediaItem) {
        synchronized(this@PlayListLibrary) {
            val id = this.listID
            val index = playList.indexOfFirst { it.listID == id }
            if (index < 0) return
            val uri = music.uri ?: return
            val currentList = playList[index].songDataList
            if (currentList.contains(uri)) return  // 已存在，不重复添加
            val new = playList.toMutableList().also {
                it[index] = it[index].copy(songDataList = currentList.toMutableList().apply { add(uri) })
            }
            playList = new
        }
    }

    fun PlayList.removeMusic(music: YosMediaItem) = removeMusic(listID, music)

    internal fun removeMusic(listId: String, music: YosMediaItem) {
        synchronized(this@PlayListLibrary) {
            val index = playList.indexOfFirst { it.listID == listId }
            if (index < 0) return
            val current = playList[index]
            val next = current.songDataList.filterNot { it == music.uri }
            if (next.size == current.songDataList.size) return
            playList = playList.toMutableList().also { it[index] = current.copy(songDataList = next) }
        }
    }

    fun PlayList.rename(name: String) {
        synchronized(this@PlayListLibrary) {
            val id = this.listID
            val index = playList.indexOfFirst { it.listID == id }
            if (index < 0) return
            val new = playList.toMutableList().also { it[index] = it[index].copy(name = name) }
            playList = new
        }
    }

    fun create(name: String) {
        synchronized(this) {
            if (!playList.any { it.name == name }) {
                playList += PlayList(UUID.randomUUID().toString(), name, listOf())
            }
        }
    }

    fun remove(list: PlayList) {
        synchronized(this) {
            playList = playList.filterNot { it.listID == list.listID }
        }
    }

    fun createWithSongs(baseName: String, uris: List<Uri>): PlayList {
        synchronized(this) {
            val trimmed = baseName.trim().ifEmpty { "导入歌单" }
            val existingNames = playList.map { it.name }.toSet()
            var candidate = trimmed
            var suffix = 2
            while (candidate in existingNames) {
                candidate = "$trimmed ($suffix)"
                suffix++
            }
            val created = PlayList(UUID.randomUUID().toString(), candidate, uris.distinct())
            playList += created
            return created
        }
    }

    fun mergeImportedPlaylists(imported: List<PlayList>): Int {
        if (imported.isEmpty()) return 0
        synchronized(this) {
            val next = playList.toMutableList()
            var addedOrUpdated = 0
            for (item in imported) {
                val cleanName = item.name.trim().ifEmpty { continue }
                val idx = next.indexOfFirst { it.listID == item.listID || it.name == cleanName }
                if (idx >= 0) {
                    val existing = next[idx]
                    val mergedUris = (existing.songDataList + item.songDataList).distinct()
                    if (mergedUris.size != existing.songDataList.size) {
                        next[idx] = existing.copy(songDataList = mergedUris)
                        addedOrUpdated++
                    }
                } else {
                    val id = item.listID.ifBlank { UUID.randomUUID().toString() }
                    next.add(PlayList(id, cleanName, item.songDataList.distinct()))
                    addedOrUpdated++
                }
            }
            if (addedOrUpdated > 0) playList = next
            return addedOrUpdated
        }
    }
}

@Stable
object FavPlayListLibrary {
    private var storedFavorites by mutableDataSaverListStateOf(
        dataSaverInterface = PlayListSaver,
        async = true,
        coroutineScope = playlistWriter,
        key = "yos_fav_play_list",
        initialValue = listOf<YosMediaItem>()
    )

    private class Favorites(val source: List<YosMediaItem>) {
        val uris = source.mapTo(HashSet(source.size)) { it.uri }
    }
    // Publish the URI index and the ordered list together. A recomposition can
    // always answer isFavorite without walking a newly published list.
    private var favorites by mutableStateOf(Favorites(storedFavorites))
    val favPlayList: List<YosMediaItem> get() = favorites.source

    private fun publish(rows: List<YosMediaItem>) {
        val next = Favorites(rows)
        storedFavorites = rows
        favorites = next
    }

    internal fun preload() { favorites.uris.size }

    internal fun toggle(music: YosMediaItem) = playlistEdits.launch {
        synchronized(this@FavPlayListLibrary) {
            if (isFavorite(music)) removeMusic(music) else addMusic(music)
        }
    }

    @Synchronized
    fun addMusic(music: YosMediaItem) {
        if (!isFavorite(music)) {
            publish(favPlayList + music)
        }
    }

    @Synchronized
    fun removeMusic(music: YosMediaItem) {
        if (isFavorite(music)) publish(favPlayList.filterNot { it.uri == music.uri })
    }

    fun isFavorite(music: YosMediaItem): Boolean = music.uri in favorites.uris

    @Synchronized
    fun mergeFavorites(uris: List<Uri>, catalog: List<YosMediaItem>): Int {
        if (uris.isEmpty()) return 0
        val byUri = HashMap<Uri, YosMediaItem>(catalog.size)
        for (song in catalog) {
            val u = song.uri ?: continue
            if (u !in byUri) byUri[u] = song
        }
        val existingUris = favorites.uris
        val toAdd = ArrayList<YosMediaItem>()
        val seen = HashSet<Uri>()
        for (uri in uris) {
            if (uri in existingUris || !seen.add(uri)) continue
            byUri[uri]?.let(toAdd::add)
        }
        if (toAdd.isEmpty()) return 0
        publish(favPlayList + toAdd)
        return toAdd.size
    }
}
