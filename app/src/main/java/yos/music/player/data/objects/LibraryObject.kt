package yos.music.player.data.objects

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import yos.music.player.code.utils.player.replaceItemsByKey
import yos.music.player.code.utils.player.shouldAcceptMetadataStatus
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.Folder
import yos.music.player.data.libraries.YosMediaItem

/** NormalMusic 页面打开的列表类别：决定使用哪一套独立排序偏好（见 SettingsLibrary） */
enum class LibraryListKind { SONGS, PLAYLIST, FOLDER, RECENT_ADDED, RECENT_PLAYED, DOWNLOADS, UNPLAYED, REPLAY_TOP, CATEGORY }

@Stable
object LibraryObject {
    @Stable
    private val targetAlbumName = mutableStateOf("")
    fun setTargetAlbumName(name: String) {
        targetAlbumName.value = name
    }

    fun getTargetAlbumName(): String {
        return targetAlbumName.value
    }

    @Stable
    private val targetArtistName = mutableStateOf("")
    fun setTargetArtistName(name: String) {
        targetArtistName.value = name
    }

    fun getTargetArtistName(): String {
        return targetArtistName.value
    }

    @Stable
    private val targetList: MutableState<List<YosMediaItem>> = mutableStateOf(emptyList(), referentialEqualityPolicy())
    private val targetFolder = mutableStateOf<Pair<String?, String>?>(null)
    // A display name can belong to multiple playlists or match the favorites label.
    private val targetPlaylistId = mutableStateOf<String?>(null)
    fun getTargetPlaylistId(): String? = targetPlaylistId.value
    @Stable
    private val targetListTitle = mutableStateOf("")
    @Stable
    private val targetListKind = mutableStateOf(LibraryListKind.SONGS)
    @Stable
    val refreshTrigger = mutableStateOf(0)

    fun setTargetListWithTitle(
        title: String,
        list: List<YosMediaItem>,
        kind: LibraryListKind = LibraryListKind.SONGS,
        playlistId: String? = null
    ) {
        targetFolder.value = null
        targetPlaylistId.value = playlistId.takeIf { kind == LibraryListKind.PLAYLIST }
        targetListTitle.value = title
        // Full-library screens observe MusicLibrary directly. Never retain a second stale list.
        targetList.value = when (kind) {
            LibraryListKind.SONGS, LibraryListKind.PLAYLIST -> emptyList()
            else -> list
        }
        targetListKind.value = kind
        refreshTrigger.value++
    }

    fun openFolder(folder: Folder) {
        setTargetListWithTitle(folder.name, emptyList(), LibraryListKind.FOLDER)
        targetFolder.value = folder.serverId to folder.path
    }

    fun updateSongInTargetList(updated: YosMediaItem) = updateSongsInTargetList(listOf(updated))

    fun updateSongsInTargetList(updates: List<YosMediaItem>) {
        val current = targetList.value
        if (current.isEmpty() || updates.isEmpty()) return
        val byUri = HashMap<android.net.Uri, YosMediaItem>(updates.size)
        for (song in updates) {
            val uri = song.uri ?: continue
            byUri[uri] = song
        }
        if (byUri.isEmpty()) return
        val next = replaceItemsByKey(
            list = current,
            updatesByKey = byUri,
            keyOf = { it.uri },
            shouldReplace = { old, fresh ->
                old != fresh && shouldAcceptMetadataStatus(old.tagScanStatus, fresh.tagScanStatus)
            }
        )
        if (next !== current) {
            targetList.value = next
            refreshTrigger.value++
        }
    }

    fun getTargetListWithTitle(): Pair<String, List<YosMediaItem>> {
        val key = targetFolder.value
        val tracks = when {
            key != null -> MusicLibrary.allFolders.firstOrNull {
                it.serverId == key.first && it.path == key.second
            }?.songs.orEmpty()
            targetListKind.value == LibraryListKind.SONGS -> MusicLibrary.songs
            else -> targetList.value
        }
        return targetListTitle.value to tracks
    }

    fun getTargetListKind(): LibraryListKind {
        return targetListKind.value
    }
}
