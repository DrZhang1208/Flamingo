@file:Suppress("SameParameterValue")

package yos.music.player.data.libraries

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.util.fastMap
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.funny.data_saver.core.mutableDataSaverListStateOf
import com.google.gson.reflect.TypeToken
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uk.akane.libphonograph.constructor.ItemConstructor
import uk.akane.libphonograph.reader.Reader
import uk.akane.libphonograph.reader.ReaderConfiguration
import uk.akane.libphonograph.reader.ReaderResult
import yos.music.player.SharedGson
import yos.music.player.code.YosPlaybackService
import yos.music.player.data.NormalSaver
import yos.music.player.data.SongListSaver
import yos.music.player.data.playback.PlaybackPersistence
import yos.music.player.data.playback.RoomPlaybackPersistence
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteUri
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

@Stable
object MusicLibrary {
    // yos_player_core 负责歌曲列表 V1、播放状态记录

    private const val mmkvID = "yos_player_core"
    private const val playCountKey = "yos_play_count"
    private const val remoteServersKey = "yos_remote_servers"
    private const val remoteFoldersMetaKey = "yos_remote_folders_meta"

    @Volatile private var playbackPersistence: PlaybackPersistence? = null

    fun initPlaybackPersistence(context: Context) {
        if (playbackPersistence == null) {
            synchronized(this) {
                if (playbackPersistence == null) {
                    playbackPersistence = RoomPlaybackPersistence(context)
                }
            }
        }
    }

    private fun requirePlaybackPersistence(): PlaybackPersistence =
        playbackPersistence ?: error("MusicLibrary.initPlaybackPersistence(context) must be called first")

    // ComposeDataSaver decodes lists in the delegate constructor. Keep that work
    // separate from the playback database, which is needed before the first frame.
    private object Catalog {
        var hideSongs by mutableDataSaverListStateOf(
            dataSaverInterface = SongListSaver,
            key = "hide_songs",
            initialValue = listOf<YosMediaItem>()
        )

        var folders by mutableDataSaverListStateOf(
            dataSaverInterface = SongListSaver,
            key = "folders",
            initialValue = listOf<Folder>()
        )

        var hideFoldersSaver by mutableDataSaverListStateOf(
            dataSaverInterface = NormalSaver, key = "hide_folders", initialValue = listOf<YosStringWrapper>()
        )

        val hideFolders: List<String>
            get() = hideFoldersSaver.map { it.value }

        val songStore = SongCatalogStore(MmkvCatalogStorage(), cachedGson)
        var songs by mutableStateOf(songStore.load(), referentialEqualityPolicy())
    }

    var hideSongs: List<YosMediaItem>
        get() = Catalog.hideSongs
        private set(value) { Catalog.hideSongs = value }

    var folders: List<Folder>
        get() = Catalog.folders
        private set(value) { Catalog.folders = value }

    private var hideFoldersSaver: List<YosStringWrapper>
        get() = Catalog.hideFoldersSaver
        set(value) { Catalog.hideFoldersSaver = value }

    private val songSaver: List<YosMediaItem> get() = Catalog.songs

    val hideFolders: List<String> get() = Catalog.hideFolders

    internal fun getSongSaverRaw(): List<YosMediaItem> = songSaver
    internal val catalogReadable: Boolean get() = Catalog.songStore.readable
    internal fun setSongSaverRaw(songs: List<YosMediaItem>): Boolean {
        val previous = songSaver
        val committed = Catalog.songStore.replaceIfChanged(previous, songs) ?: return false
        if (committed === previous) return true
        Catalog.songs = committed
        rawIndex = null
        indexedRows = null
        pendingMetadata.clear()
        return true
    }

    internal fun setFoldersRaw(nextFolders: List<Folder>) {
        folders = nextFolders
    }

    private class VisibleLibrary(
        val source: List<YosMediaItem>,
        val hidden: List<YosMediaItem>,
        val hiddenFolders: List<YosStringWrapper>,
        val folderSource: List<Folder>,
        val excludeShort: Boolean
    ) {
        val items: List<YosMediaItem>
        val remoteCount: Int
        val byUri: Map<Uri?, YosMediaItem> by lazy { items.associateBy { it.uri } }
        val byAlbum: Map<String, List<YosMediaItem>> by lazy {
            items.groupBy { it.album ?: defaultAlbum }
        }
        val byArtist: Map<String, List<YosMediaItem>> by lazy {
            val map = HashMap<String, MutableList<YosMediaItem>>()
            for (song in items) {
                val artists = song.artistsList ?: defaultArtists
                val seen = if (artists.size > 1) HashSet<String>(artists.size) else null
                for (artist in artists) {
                    if (seen == null || seen.add(artist)) {
                        map.getOrPut(artist) { ArrayList() }.add(song)
                    }
                }
            }
            map
        }
        val sortedAlbums: List<String> by lazy { byAlbum.keys.sorted() }
        val sortedArtists: List<String> by lazy { byArtist.keys.sorted() }

        init {
            val hiddenUris = HashSet<Uri>()
            hidden.mapNotNullTo(hiddenUris) { it.uri }
            val missingUri = hidden.filterTo(HashSet()) { it.uri == null }
            if (hiddenFolders.isNotEmpty()) {
                val keys = hiddenFolderKeys(hiddenFolders)
                for (folder in folderSource) {
                    if (folderVisibilityKey(folder) in keys) folder.songs.mapNotNullTo(hiddenUris) { it.uri }
                }
            }
            var remote = 0
            var filtered: ArrayList<YosMediaItem>? = null
            source.forEachIndexed { index, song ->
                val isHidden = if (song.uri != null) song.uri in hiddenUris else song in missingUri
                if (isHidden || (excludeShort && song.serverId == null && song.duration < 60_000L)) {
                    if (filtered == null) filtered = ArrayList(source.subList(0, index))
                } else {
                    if (!song.serverId.isNullOrBlank()) remote++
                    filtered?.add(song)
                }
            }
            items = filtered ?: source
            remoteCount = remote
        }
    }

    @Volatile private var visibleCache: VisibleLibrary? = null

    // Read every observable input even on a cache hit. A background warmup must never
    // leave a screen subscribed only to a stale, non-observable version number.
    private fun visibleLibrary(): VisibleLibrary {
        val source = songSaver
        val hidden = hideSongs
        val hiddenFolders = hideFoldersSaver
        val folders = if (hiddenFolders.isEmpty()) emptyList() else allFolders
        val excludeShort = SettingsLibrary.EnableExcludeSongsUnderOneMinute
        val cached = visibleCache
        if (cached != null && cached.source === source && cached.hidden === hidden &&
            cached.hiddenFolders === hiddenFolders && cached.folderSource === folders &&
            cached.excludeShort == excludeShort
        ) return cached
        return VisibleLibrary(source, hidden, hiddenFolders, folders, excludeShort).also { visibleCache = it }
    }

    fun preload() {
        // Hidden remote folders must participate in the very first visible snapshot.
        rebuildRemoteFolders()
        visibleLibrary()
        sortedFolders.size
        playCountMap.size
    }

    val songs: List<YosMediaItem> get() = visibleLibrary().items
    val remoteSongCount: Int get() = visibleLibrary().remoteCount

    // Readers run on workers and may be holding an older, still valid snapshot.
    internal fun indexSongs(source: List<YosMediaItem>): Map<Uri?, YosMediaItem> {
        val current = visibleCache
        return if (current != null && current.items === source) current.byUri else source.associateBy { it.uri }
    }

    val artists: List<String> get() = visibleLibrary().sortedArtists

    val albums: List<String> get() = visibleLibrary().sortedAlbums

    @Stable
    object Album {
        operator fun get(albumName: String) =
            visibleLibrary().byAlbum[albumName].orEmpty()
    }

    fun albumYear(albumName: String): Int? =
        inferAlbumYear(Album[albumName])

    fun inferAlbumYear(albumSongs: List<YosMediaItem>): Int? =
        albumSongs
            .mapNotNull { it.releaseYear ?: it.recordingYear }
            .groupingBy { it }
            .eachCount()
            .minWithOrNull(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            ?.key

    @Stable
    object Artist {
        operator fun get(artistName: String) =
            visibleLibrary().byArtist[artistName].orEmpty()
    }

    suspend fun updatePlayList(playListV1: PlayListV1) =
        requirePlaybackPersistence().savePlayList(playListV1)

    suspend fun loadPlayList(): PlayListV1 =
        requirePlaybackPersistence().loadPlayList()

    fun MediaItem.toYosMediaItem(): YosMediaItem {
        // 从 URI 提取远程 serverId（webdav:// 或 smb://）
        val rawUri = this.localConfiguration?.uri?.toString() ?: ""
        val serverId = RemoteUri.parseServerId(rawUri)
        return YosMediaItem(
            uri = this.localConfiguration?.uri,
            mediaId = this.mediaId,
            mimeType = this.localConfiguration?.mimeType,
            title = this.title,
            writer = this.writer,
            compilation = this.compilation,
            composer = this.composer,
            artists = this.artistsName,
            album = this.album,
            albumArtists = this.albumArtists,
            thumb = this.thumb,
            trackNumber = this.trackNumber,
            discNumber = this.discNumber,
            genre = this.genre,
            recordingDay = this.recordingDay,
            recordingMonth = this.recordingMonth,
            recordingYear = this.recordingYear,
            releaseYear = this.releaseYear,
            artistId = this.artistId,
            albumId = this.albumId,
            genreId = this.genreId,
            author = this.author,
            addDate = this.addDate,
            duration = this.duration,
            modifiedDate = this.modifiedDate,
            cdTrackNumber = this.cdTrackNumber,
            serverId = serverId,
            fileSize = this.mediaMetadata.extras?.getLong("FileSize")?.takeIf { it > 0L }
        )
    }

    // A queue already carries library metadata. Only resolve the initial selection
    // eagerly. Other remote tags (including full lyric documents) load on transition.
    fun YosMediaItem.toMediaItem(loadRemoteTags: Boolean = true): MediaItem {
        val cachedTags = if (loadRemoteTags && serverId != null) {
            RemoteTagDatabase.get(this.uri?.toString() ?: "")
        } else null

        val displayTitle = cachedTags?.title ?: this.title
        val displayArtist = cachedTags?.artist ?: this.artists
        val displayAlbum = cachedTags?.album ?: this.album
        val displayAlbumArtist = cachedTags?.albumArtist ?: this.albumArtists
        val displayComposer = cachedTags?.composer ?: this.composer
        val displayGenre = cachedTags?.genre ?: this.genre
        val displayTrackNumber = cachedTags?.trackNumber ?: this.trackNumber
        val displayDiscNumber = cachedTags?.discNumber ?: this.discNumber
        val displayYear = cachedTags?.year ?: this.releaseYear ?: this.recordingYear

        return MediaItem.Builder()
            .setUri(this.uri)
            .setMediaId(this.mediaId ?: this.uri?.toString() ?: this.uri?.lastPathSegment ?: "0")
            .setMimeType(this.mimeType)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(displayTitle)
                    .setWriter(this.writer)
                    .setCompilation(this.compilation)
                    .setComposer(displayComposer)
                    .setArtist(displayArtist)
                    .setAlbumTitle(displayAlbum)
                    .setAlbumArtist(displayAlbumArtist)
                    .setArtworkUri(this.thumb)
                    .setTrackNumber(displayTrackNumber)
                    .setDiscNumber(displayDiscNumber)
                    .setGenre(displayGenre)
                    .setRecordingDay(this.recordingDay)
                    .setRecordingMonth(this.recordingMonth)
                    .setRecordingYear(displayYear ?: this.recordingYear)
                    .setReleaseYear(displayYear ?: this.releaseYear)
                    .setExtras(Bundle().apply {
                        this@toMediaItem.artistId?.let { putLong("ArtistId", it) }
                        this@toMediaItem.albumId?.let { putLong("AlbumId", it) }
                        this@toMediaItem.genreId?.let { putLong("GenreId", it) }
                        putString("Author", this@toMediaItem.author)
                        this@toMediaItem.addDate?.let { putLong("AddDate", it) }
                        putLong("Duration", this@toMediaItem.duration)
                        this@toMediaItem.modifiedDate?.let { putLong("ModifiedDate", it) }
                        this@toMediaItem.cdTrackNumber?.let { putInt("CdTrackNumber", it) }
                        this@toMediaItem.fileSize?.let { putLong("FileSize", it) }
                    })
                    .build()
            )
            .build()
    }

    suspend fun updatePlayStatus(playStatus: PlayStatus) =
        requirePlaybackPersistence().savePlayStatus(playStatus)

    internal suspend fun updatePlayback(status: PlayStatus, playlist: PlayListV1?) =
        requirePlaybackPersistence().savePlayback(status, playlist)

    suspend fun loadPlayStatus(): PlayStatus =
        requirePlaybackPersistence().loadPlayStatus()

    private val playCountMap: MutableMap<String, Int> by lazy {
        // Gson deserializes numeric values as Double; convert explicitly
        @Suppress("UNCHECKED_CAST")
        val raw = loadData<MutableMap<String, Any>>(playCountKey) ?: mutableMapOf()
        ConcurrentHashMap<String, Int>(raw.size).apply {
            raw.forEach { (uri, count) -> put(uri, (count as? Number)?.toInt() ?: 0) }
        }
    }

    private val playCountPersistExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Flamingo-PlayCountIO").apply { isDaemon = true }
    }

    var playCountVersion by mutableLongStateOf(0L)
        private set

    fun incrementPlayCount(uri: Uri?) {
        val key = uri?.toString() ?: return
        synchronized(playCountMap) {
            playCountMap[key] = (playCountMap[key] ?: 0) + 1
            playCountVersion++
        }
        // A single writer keeps saves ordered. The playback thread only changes one entry.
        playCountPersistExecutor.execute {
            runCatching { updateData(playCountKey, getPlayCountSnapshot()) }
        }
    }

    fun getPlayCount(uri: Uri?): Int = uri?.let { playCountMap[it.toString()] } ?: 0

    fun getPlayCountSnapshot(): Map<String, Int> = playCountMap.toMap()

    // --- 远程服务器配置持久化 ---

    fun saveRemoteServers(json: String): Boolean =
        try { updateData(remoteServersKey, json) } catch (_: Exception) { false }

    fun loadRemoteServers(): String? {
        return loadData<String>(remoteServersKey)
    }

    fun updateSongSaver(songs: List<YosMediaItem>) = synchronized(this) {
        setSongSaverRaw(songs)
    }

    private var rawIndex: Map<String, Int>? = null
    private var indexedRows: List<YosMediaItem>? = null

    private fun rawSongIndex(all: List<YosMediaItem>): Map<String, Int> {
        // A Compose reader can hold a snapshot older than the last indexing pass.
        if (indexedRows === all) rawIndex?.let { return it }
        val index = HashMap<String, Int>(all.size)
        // Retain first-match semantics for older libraries with duplicate URIs.
        for (i in all.indices.reversed()) all[i].uri?.let { index[it.toString()] = i }
        indexedRows = all
        rawIndex = index
        return index
    }

    private val metadataWriter = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Flamingo-Metadata").apply { isDaemon = true }
    }

    // Never wait for a catalogue serialization on the player's application thread.
    // A newer edit/scan wins over any queued snapshot for the same URI.
    private class MetadataUpdate(val item: YosMediaItem)
    private val pendingMetadata = ConcurrentHashMap<Uri, MetadataUpdate>()

    internal fun postSongUpdate(updated: YosMediaItem) {
        val uri = updated.uri ?: return
        yos.music.player.code.MediaController.syncQueueMetadata(listOf(updated))
        yos.music.player.data.objects.LibraryObject.updateSongsInTargetList(listOf(updated))
        val request = MetadataUpdate(updated)
        pendingMetadata[uri] = request
        metadataWriter.execute {
            synchronized(this) {
                if (!pendingMetadata.remove(uri, request)) return@execute
                applyMetadataLocked(listOf(request.item))
            }
            visibleLibrary()
        }
    }

    fun updateSongInFullList(updated: YosMediaItem) = updateSongsInFullList(listOf(updated))

    internal fun updateSongsInFullList(updates: List<YosMediaItem>) {
        if (updates.isEmpty()) return
        synchronized(this) {
            updates.forEach { song -> song.uri?.let(pendingMetadata::remove) }
            applyMetadataLocked(updates)
        }
        visibleLibrary()
        yos.music.player.code.MediaController.syncQueueMetadata(updates)
        yos.music.player.data.objects.LibraryObject.updateSongsInTargetList(updates)
    }

    private fun applyMetadataLocked(updates: List<YosMediaItem>) {
        val all = songSaver
        val index = rawSongIndex(all)
        var copy: MutableList<YosMediaItem>? = null
        val changedIndices = HashSet<Int>(updates.size)
        for (song in updates) {
            val i = index[song.uri?.toString() ?: continue] ?: continue
            if ((copy ?: all)[i] == song) continue
            if (copy == null) copy = all.toMutableList()
            copy[i] = song
            changedIndices.add(i)
        }
        // A failed metadata write keeps the latest values in memory. Even a
        // duplicate callback must allow the store to retry its dirty snapshot.
        if (!Catalog.songStore.update(copy ?: all, changedIndices)) {
            android.util.Log.e("Flamingo", "Could not persist metadata. Retrying on the next update.")
        }
        if (copy != null) {
            Catalog.songs = copy
            indexedRows = copy // Metadata only, URI positions are unchanged.
        }
        if (remoteFolders.isNotEmpty()) {
            val byFolder = updates.filter { it.serverId != null }.groupBy {
                it.serverId to normalizePath(it.uri?.path?.substringBeforeLast('/', "").orEmpty())
            }
            var changed = false
            remoteFolders.forEachIndexed { pos, folder ->
                val batch = byFolder[folder.serverId to normalizePath(folder.path)] ?: return@forEachIndexed
                val byUri = batch.associateBy { it.uri }
                var next: MutableList<YosMediaItem>? = null
                folder.songs.forEachIndexed { i, old ->
                    val new = byUri[old.uri]
                    if (new != null && new != old) {
                        if (next == null) next = folder.songs.toMutableList()
                        next[i] = new
                    }
                }
                next?.let {
                    remoteFolders[pos] = folder.copy(songs = it)
                    changed = true
                }
            }
            if (changed) folderListVersion++
        }
    }

    internal fun pendingRemoteSongs(serverId: String): List<YosMediaItem> {
        return songs.filter { it.serverId == serverId &&
            (it.tagScanStatus == "PENDING" || yos.music.player.data.remote.RemoteRetryManager.isRecoverable(it.tagScanStatus))
        }
    }

    var folderListVersion by mutableIntStateOf(0)
        internal set

    // 远程文件夹独立追踪（绕开 mutableDataSaverListStateOf 的 Gson 序列化问题）
    internal val remoteFolders = mutableListOf<Folder>()
    private class FolderSnapshot(
        val local: List<Folder>,
        val version: Int,
        val combined: List<Folder>
    ) {
        val sorted by lazy { combined.sortedBy { it.name } }
    }

    @Volatile private var folderCache: FolderSnapshot? = null

    private fun folderSnapshot(): FolderSnapshot {
        val local = folders
        val version = folderListVersion
        folderCache?.let { if (it.local === local && it.version == version) return it }
        val remote = synchronized(this) { remoteFolders.toList() }
        val combined = (remote + local).distinctBy { it.serverId to normalizePath(it.path) }
        return FolderSnapshot(local, version, combined).also { folderCache = it }
    }

    val allFolders: List<Folder> get() = folderSnapshot().combined
    val sortedFolders: List<Folder> get() = folderSnapshot().sorted

    /** 统一路径格式，去除前后斜杠 */
    internal fun normalizePath(path: String) = path.trim('/')

    private fun normalizeHiddenFolderKey(key: String): String {
        return if (key.startsWith("remote:")) key else normalizePath(key)
    }

    private fun folderVisibilityKey(folder: Folder): String {
        val normalizedPath = normalizePath(folder.path)
        val serverId = folder.serverId
        return if (serverId != null) "remote:$serverId:$normalizedPath" else normalizedPath
    }

    private class HiddenKeys(val source: List<YosStringWrapper>, val keys: Set<String>)
    @Volatile private var hiddenKeyCache: HiddenKeys? = null

    private fun hiddenFolderKeys(values: List<YosStringWrapper>): Set<String> {
        hiddenKeyCache?.let { if (it.source === values) return it.keys }
        return values.mapTo(HashSet()) { normalizeHiddenFolderKey(it.value) }
            .also { hiddenKeyCache = HiddenKeys(values, it) }
    }

    fun isFolderHidden(folder: Folder): Boolean = folderVisibilityKey(folder) in hiddenFolderKeys(hideFoldersSaver)

    internal fun saveRemoteFoldersMetaList(metas: List<RemoteFolderMeta>): Boolean =
        try { updateData(remoteFoldersMetaKey, metas) } catch (_: Exception) { false }

    internal fun loadRemoteFoldersMetaList(): List<RemoteFolderMeta> {
        return loadData<List<RemoteFolderMeta>>(remoteFoldersMetaKey) ?: emptyList()
    }

    fun mountRemoteFolder(folder: Folder) = mountRemoteFolderInternal(folder)

    fun rebuildRemoteFolders() = rebuildRemoteFoldersInternal()

    fun unmountRemoteFolder(serverId: String, folderPath: String): Boolean =
        unmountRemoteFolderInternal(serverId, folderPath)

    fun unmountRemoteServer(serverId: String): Int =
        unmountRemoteServerInternal(serverId)

    internal fun removeHiddenFolderPath(serverId: String?, normalizedPath: String) {
        val remoteKey = serverId?.let { "remote:$it:$normalizedPath" }
        hideFoldersSaver = hideFoldersSaver.filterNot {
            val value = normalizeHiddenFolderKey(it.value)
            value == remoteKey || (serverId == null && value == normalizedPath)
        }
    }

    private val cachedGson get() = SharedGson
    private val cachedMmkv by lazy { MMKV.mmkvWithID(mmkvID) }

    private inline fun <reified T> updateData(key: String, value: T): Boolean {
        val json = cachedGson.toJson(value)
        return cachedMmkv.encode(key, json)
    }

    private inline fun <reified T> loadData(key: String): T? {
        val json = cachedMmkv.decodeString(key)
        return json?.let {
            runCatching {
                val type = object : TypeToken<T>() {}.type
                cachedGson.fromJson<T>(it, type)
            }.getOrNull()
        }
    }

    fun hideFolder(folder: Folder) {
        updateFolderVisibility(folder, hide = true)
    }

    fun unHideFolder(folder: Folder) {
        updateFolderVisibility(folder, hide = false)
    }

    fun hideSong(song: YosMediaItem) = synchronized(this) {
        if (hideSongs.none { if (song.uri == null) it == song else it.uri == song.uri }) {
            hideSongs = hideSongs + song
        }
    }

    fun unHideSong(song: YosMediaItem) = synchronized(this) {
        hideSongs = hideSongs.filterNot { if (song.uri == null) it == song else it.uri == song.uri }
    }

    private fun updateFolderVisibility(folder: Folder, hide: Boolean) {
        synchronized(this) {
            val key = folderVisibilityKey(folder)
            if (hide) {
                if (!isFolderHidden(folder)) hideFoldersSaver = hideFoldersSaver + YosStringWrapper(key)
            } else {
                hideFoldersSaver = hideFoldersSaver.filterNot { normalizeHiddenFolderKey(it.value) == key }
            }
        }
        visibleLibrary()
    }

    private val readerConfiguration = ReaderConfiguration(
        ItemConstructor { uri, mediaId, mimeType, title, writer, compilation,
                          composer, artist, albumTitle, albumArtist, artworkUri,
                          cdTrackNumber, trackNumber, discNumber, genre,
                          recordingDay, recordingMonth, recordingYear, releaseYear,
                          artistId, albumId, genreId, author, addDate,
                          duration, modifiedDate ->
            return@ItemConstructor MediaItem
                .Builder()
                .setUri(uri)
                .setMediaId(mediaId.toString())
                .setMimeType(mimeType)
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setTitle(title)
                        .setWriter(writer)
                        .setCompilation(compilation)
                        .setComposer(composer)
                        .setArtist(artist)
                        .setAlbumTitle(albumTitle)
                        .setAlbumArtist(albumArtist)
                        .setArtworkUri(artworkUri)
                        .setTrackNumber(trackNumber)
                        .setDiscNumber(discNumber)
                        .setGenre(genre)
                        .setRecordingDay(recordingDay)
                        .setRecordingMonth(recordingMonth)
                        .setRecordingYear(recordingYear)
                        .setReleaseYear(releaseYear)
                        .setExtras(Bundle().apply {
                            if (artistId != null) {
                                putLong("ArtistId", artistId)
                            }
                            if (albumId != null) {
                                putLong("AlbumId", albumId)
                            }
                            if (genreId != null) {
                                putLong("GenreId", genreId)
                            }
                            putString("Author", author)
                            if (addDate != null) {
                                putLong("AddDate", addDate)
                            }
                            if (duration != null) {
                                putLong("Duration", duration)
                            }
                            if (modifiedDate != null) {
                                putLong("ModifiedDate", modifiedDate)
                            }
                            cdTrackNumber?.toIntOrNull()
                                ?.let { it1 -> putInt("CdTrackNumber", it1) }
                        })
                        .build(),
                ).build()
        },
        shouldFetchPlaylist = true,
        shouldIncludeExtraFormat = true
    )

    private val scanMutex = Mutex()

    suspend fun scanMedia(context: Context): ReaderResult<MediaItem>? = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            val result = Reader.readFromMediaStore(context, readerConfiguration)
            val local = result.songList.fastMap { it.toYosMediaItem() }
            val localFolders = result.shallowFolder.folderList.map { (name, folder) ->
                val path = folder.songList.firstOrNull()?.uri?.path?.substringBeforeLast("/") ?: ""
                Folder(name, path, folder.songList.fastMap { it.toYosMediaItem() })
            }.distinctBy { normalizePath(it.path) }

            val refreshed = refreshRemoteFolders()
            val accepted = ArrayList<Folder>()
            synchronized(this@MusicLibrary) {
                val nextFolders = remoteFolders.toMutableList()
                val latest = applyRemoteRefresh(refreshed, accepted, nextFolders)
                if (!setSongSaverRaw(local + latest)) return@withLock null
                if (nextFolders.indices.any { nextFolders[it] !== remoteFolders[it] }) {
                    remoteFolders.clear()
                    remoteFolders.addAll(nextFolders)
                    folderListVersion++
                }
                setFoldersRaw(localFolders)
            }
            visibleLibrary()
            sortedFolders.size
            YosPlaybackService.instance?.saveDataWithDelay()
            // Publish the new library before allowing any metadata callback to write back.
            accepted.groupBy { it.serverId }.forEach { (serverId, folders) ->
                if (serverId != null) {
                    val pending = folders.flatMap { folder ->
                        folder.songs.filter { it.tagScanStatus == "PENDING" ||
                            yos.music.player.data.remote.RemoteRetryManager.isRecoverable(it.tagScanStatus) }
                    }
                    if (pending.isNotEmpty()) {
                        yos.music.player.data.remote.RemoteMetadataScanner.startBackgroundScan(pending, serverId)
                    }
                }
            }
            result
        }
    }

    fun findSongByUri(uri: String): YosMediaItem? = synchronized(this) {
        val rows = songSaver
        rawSongIndex(rows)[uri]?.let { rows[it] }
    }
}
