package yos.music.player.ui.pages.library

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.ui.widgets.basic.BATCH_DOWNLOAD_CONFIRM_THRESHOLD
import yos.music.player.ui.widgets.basic.BatchDownloadConfirmDialog
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.triggerBatchDownloadWithFeedback
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.LibrarySearch
import yos.music.player.data.libraries.LibrarySortIndex
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary.SongSortEnum
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.matchesSong
import yos.music.player.data.libraries.sortSongs

internal suspend fun shuffleLibrarySongs(songs: List<YosMediaItem>) {
    if (songs.isEmpty()) return
    val index = songs.indices.random()
    MediaController.prepare(songs[index], songs, shuffleModeEnabled = true, queueIndex = index)
}

/** A new catalog snapshot is a new key, even if a long prefix of its rows is equal. */
internal class LibraryRef<T : Any>(val source: T) {
    override fun equals(other: Any?) = other is LibraryRef<*> && source === other.source
    override fun hashCode() = System.identityHashCode(source)
}

/** Keep the current rows while a changed catalog or a new sort order is prepared. */
@Composable
internal fun <T, M> rememberCatalogRows(
    source: List<YosMediaItem>,
    mode: M,
    descending: Boolean,
    cached: LibrarySortIndex<T, M>?,
    load: () -> LibrarySortIndex<T, M>
): List<T> {
    val rows = remember {
        mutableStateOf(cached?.peek(mode, descending).orEmpty(), referentialEqualityPolicy())
    }
    LaunchedEffect(LibraryRef(source), mode, descending) {
        rows.value = cached?.peek(mode, descending)
            ?: withContext(Dispatchers.Default) { (cached ?: load()).ordered(mode, descending) }
    }
    return rows.value
}

@Composable
internal fun <T> rememberLibrarySearch(
    ordered: List<T>,
    search: State<String>,
    matches: (T, String) -> Boolean
): List<T> {
    val key = LibraryRef(ordered)
    // Keep matching rows visible across a sort or a metadata refresh. Clearing the result
    // list for one frame would reset a long LazyColumn to the beginning of the search.
    val results = remember(search) {
        mutableStateOf(if (search.value.isEmpty()) ordered else emptyList(), referentialEqualityPolicy())
    }
    LaunchedEffect(key, search) {
        val session = LibrarySearch(ordered, matches)
        snapshotFlow { search.value }.collectLatest { query ->
            results.value = if (query.isEmpty()) ordered else withContext(Dispatchers.Default) {
                session.filter(query)
            }
        }
    }
    return if (ordered.isEmpty()) emptyList() else results.value
}

@Composable
internal fun rememberDisplayedSongs(
    source: List<YosMediaItem>,
    sortValue: Int,
    descending: Boolean,
    search: State<String>
): List<YosMediaItem> {
    if (source.isEmpty()) return emptyList()
    val key = LibraryRef(source)
    val mode = SongSortEnum.entries.getOrElse(sortValue) { SongSortEnum.MUSIC_TITLE }
    val version = if (mode == SongSortEnum.PLAY_COUNT) MusicLibrary.playCountVersion else 0L
    // Track changes can write corrected metadata back as a new catalog snapshot.
    // Keep the last sorted rows on screen until the replacement is ready.
    val ordered = remember {
        val initial = LibraryIndexCache.peekSortedSongs(source, sortValue, descending, version)
            ?: if (source.size == 1 || mode == SongSortEnum.ORIGINAL_ORDER) {
                sortSongs(source, mode, descending)
            } else emptyList()
        mutableStateOf(initial, referentialEqualityPolicy())
    }
    LaunchedEffect(key, sortValue, descending, version) {
        val cached = LibraryIndexCache.peekSortedSongs(source, sortValue, descending, version)
        ordered.value = cached ?: withContext(Dispatchers.Default) {
            val counts = if (mode == SongSortEnum.PLAY_COUNT) MusicLibrary.getPlayCountSnapshot() else emptyMap()
            sortSongs(source, mode, descending, counts)
        }.also { LibraryIndexCache.putSortedSongs(source, sortValue, descending, it, version) }
    }
    return rememberLibrarySearch(ordered.value, search, ::matchesSong)
}

@Composable
internal fun LibraryDownloadButton(
    songs: List<YosMediaItem>,
    completed: Set<String>,
    title: String = "批量下载离线音乐",
    addSpacing: Boolean = false
) {
    val downloaded by produceState<Boolean?>(null, LibraryRef(songs), LibraryRef(completed)) {
        value = withContext(Dispatchers.Default) {
            var allDownloaded: Boolean? = null
            for (song in songs) {
                if (song.serverId == null) continue
                allDownloaded = song.uri?.toString() in completed
                if (!allDownloaded) break
            }
            allDownloaded
        }
    }
    val download = rememberBatchDownload(title) { songs }
    downloaded?.let { done ->
        TitleBarIcon(
            icon = if (done) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
            onBack = download
        )
        if (addSpacing) Spacer(Modifier.width(8.dp))
    }
}

/** Capture exactly the pending selection the user confirmed, even when search or downloads change. */
@Composable
internal fun rememberBatchDownload(title: String, songs: () -> List<YosMediaItem>): () -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val currentSongs by rememberUpdatedState(songs)
    var confirmation by remember { mutableStateOf<List<YosMediaItem>?>(null, referentialEqualityPolicy()) }
    confirmation?.let { pending ->
        BatchDownloadConfirmDialog(
            pendingCount = pending.size,
            title = title,
            onConfirm = { scope.launch { triggerBatchDownloadWithFeedback(pending, context) } },
            onDismiss = { confirmation = null }
        )
    }
    return remember(scope, context) {
        {
            val selection = currentSongs
            scope.launch {
                val pending = withContext(Dispatchers.Default) {
                    val completed = OfflineDownloadManager.completedUris.value
                    selection().filter { it.serverId != null && it.uri?.toString() !in completed }
                }
                when {
                    pending.size > BATCH_DOWNLOAD_CONFIRM_THRESHOLD -> confirmation = pending
                    pending.isEmpty() -> android.widget.Toast.makeText(
                        context, "所有远程歌曲均可离线播放", android.widget.Toast.LENGTH_SHORT
                    ).show()
                    else -> triggerBatchDownloadWithFeedback(pending, context)
                }
            }
            Unit
        }
    }
}
