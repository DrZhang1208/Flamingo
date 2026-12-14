@file:Suppress("SameParameterValue")

package yos.music.player.data.libraries

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.util.fastMap
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.funny.data_saver.core.mutableDataSaverListStateOf
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.akane.libphonograph.constructor.ItemConstructor
import uk.akane.libphonograph.reader.Reader
import uk.akane.libphonograph.reader.ReaderConfiguration
import uk.akane.libphonograph.reader.ReaderResult
import yos.music.player.UriTypeAdapter
import yos.music.player.code.MediaController
import yos.music.player.data.NormalSaver
import yos.music.player.data.SongListSaver
import yos.music.player.data.playback.PlaybackPersistence
import yos.music.player.data.playback.RoomPlaybackPersistence
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteUri
import java.util.Collections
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

    var hideSongs by mutableDataSaverListStateOf(
        dataSaverInterface = SongListSaver,
        key = "hide_songs",
        initialValue = listOf<YosMediaItem>()
    )
        private set

    var folders by mutableDataSaverListStateOf(
        dataSaverInterface = SongListSaver,
        key = "folders",
        initialValue = listOf<Folder>()
    )
        private set

    private var hideFoldersSaver by mutableDataSaverListStateOf(
        dataSaverInterface = NormalSaver, key = "hide_folders", initialValue = listOf<YosStringWrapper>()
    )

    val hideFolders: List<String>
        get() = hideFoldersSaver.map { it.value }

    private var songSaver by mutableDataSaverListStateOf(
        dataSaverInterface = SongListSaver, key = "songs", initialValue = listOf<YosMediaItem>()
    )

    internal fun getSongSaverRaw(): List<YosMediaItem> = songSaver
    internal fun setSongSaverRaw(songs: List<YosMediaItem>) {
        songSaver = songs
    }

    internal fun setFoldersRaw(nextFolders: List<Folder>) {
        folders = nextFolders
    }

    // 缓存过滤结果，使用版本号避免 O(n) hashCode 计算
    @Volatile private var songsCacheVersion = -1L
    @Volatile private var songsCache: List<YosMediaItem> = emptyList()
    @Volatile private var folderListVersionForCache = -1
    // 排除 <1 分钟 歌曲的开关会参与过滤，必须纳入缓存 key，
    // 否则用户在设置里切换后 songs 仍返回旧列表。
    @Volatile private var excludeShortForCache: Boolean = false

    /** 使 songs 缓存失效，在数据变更时调用 */
    private fun invalidateSongsCache() { songsCacheVersion = -1L }

    /** 在后台线程预加载 songSaver，避免主线程首次访问时触发 MMKV + Gson 反序列化 */
    fun preload() {
        songSaver.hashCode()  // 触发 lazy MMKV 加载 + Gson 反序列化
        songs.size           // 预热缓存
        folders.size
        hideSongs.size
        hideFolders.size
    }

    val songs: List<YosMediaItem>
        get() = synchronized(this) {
            val currentSongVersion = songsDataVersion
            val currentFolderVersion = folderListVersion
            val excludeShort = SettingsLibrary.EnableExcludeSongsUnderOneMinute
            if (songsCacheVersion == currentSongVersion &&
                folderListVersionForCache == currentFolderVersion &&
                excludeShortForCache == excludeShort
            ) {
                return@synchronized songsCache
            }

            val hiddenUris = lazy {
                allFolders.filter { isFolderHidden(it) }
                    .flatMap { it.songs }
                    .mapNotNull { it.uri }
                    .toSet()
            }
            val hideSongSet = lazy { hideSongs.toSet() }

            val result = songSaver.filter {
                it !in hideSongSet.value &&
                    it.uri !in hiddenUris.value &&
                    (it.serverId != null || !excludeShort || it.duration >= 60000)
            }

            songsCache = result
            songsCacheVersion = currentSongVersion
            folderListVersionForCache = currentFolderVersion
            excludeShortForCache = excludeShort
            result
        }

    /** 简单自增版本号，替代 O(n) 的 songSaver.hashCode() */
    @Volatile private var songsDataVersion = 0L

    internal fun bumpSongsVersion() {
        songsDataVersion++
        invalidateSongsCache()
    }

    val artists
        get() = songs.flatMap {
            it.artistsList ?: defaultArtists
        }
            .distinct()
            .sorted()

    val albums
        get() = songs.distinctBy { it.album ?: defaultAlbum }.map { it.album ?: defaultAlbum }.sorted()

    @Stable
    object Album {
        operator fun get(albumName: String) =
            songs.filter { (it.album ?: defaultAlbum) == albumName }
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
            songs.filter { (it.artistsList ?: defaultArtists).contains(artistName) }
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

    fun YosMediaItem.toMediaItem(): MediaItem {
        // 远程文件：优先从标签数据库加载缓存标签
        val cachedTags = if (serverId != null) {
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

    suspend fun loadPlayStatus(): PlayStatus =
        requirePlaybackPersistence().loadPlayStatus()

    private val playCountMap: MutableMap<String, Int> by lazy {
        // Gson deserializes numeric values as Double; convert explicitly
        @Suppress("UNCHECKED_CAST")
        val raw = loadData<MutableMap<String, Any>>(playCountKey) ?: mutableMapOf()
        val converted: MutableMap<String, Int> = raw.mapValues { (_, v) ->
            (v as? Double)?.toInt() ?: (v as? Int) ?: 0
        }.toMutableMap()
        Collections.synchronizedMap(converted)
    }

    private val playCountPersistExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Flamingo-PlayCountIO").apply { isDaemon = true }
    }

    fun incrementPlayCount(uri: Uri?) {
        val key = uri?.toString() ?: return
        val snapshot = synchronized(playCountMap) {
            playCountMap[key] = (playCountMap[key] ?: 0) + 1
            playCountMap.toMap()
        }
        playCountPersistExecutor.execute {
            runCatching { updateData(playCountKey, snapshot) }
        }
    }

    fun getPlayCount(uri: Uri?): Int {
        return uri?.toString()?.let { synchronized(playCountMap) { playCountMap[it] } } ?: 0
    }

    /** 一次性拷贝全部播放次数，供批量统计场景使用，避免逐条加锁 */
    fun getPlayCountSnapshot(): Map<String, Int> = synchronized(playCountMap) { playCountMap.toMap() }

    // --- 远程服务器配置持久化 ---

    fun saveRemoteServers(json: String) {
        updateData(remoteServersKey, json)
    }

    fun loadRemoteServers(): String? {
        return loadData<String>(remoteServersKey)
    }

    fun updateSongSaver(songs: List<YosMediaItem>) {
        songSaver = songs
        bumpSongsVersion()
    }

    /** 直接更新 songSaver 中某首歌，绕过 hideSongs/hideFolders 过滤 */
    fun updateSongInFullList(updated: YosMediaItem) {
        // 后台标签扫描回调会高频调用此方法；必须与 mountRemoteFolder / rebuildRemoteFolders
        // 共用同一把锁，否则 songSaver 的读改写会与挂载/重建竞态。
        synchronized(this) {
            val all = songSaver.toMutableList()
            val i = all.indexOfFirst { it.uri == updated.uri }
            if (i >= 0) {
                all[i] = updated
                songSaver = all
                bumpSongsVersion()
            }
        }
    }

    fun updateFolderSongs(serverId: String, folderPath: String, updatedSong: YosMediaItem) {
        synchronized(this) {
            val normalizedPath = normalizePath(folderPath)
            val rIdx = remoteFolders.indexOfFirst { it.serverId == serverId && normalizePath(it.path) == normalizedPath }
            if (rIdx >= 0) {
                val songs = remoteFolders[rIdx].songs.toMutableList()
                val sIdx = songs.indexOfFirst { it.uri == updatedSong.uri }
                if (sIdx >= 0) {
                    songs[sIdx] = updatedSong
                    remoteFolders[rIdx] = remoteFolders[rIdx].copy(songs = songs)
                    folderListVersion++
                }
            }
        }
    }

    var folderListVersion by mutableIntStateOf(0)
        internal set

    // 远程文件夹独立追踪（绕开 mutableDataSaverListStateOf 的 Gson 序列化问题）
    internal val remoteFolders = mutableListOf<Folder>()
    val allFolders: List<Folder>
        get() {
            val remoteSnapshot = synchronized(this) { remoteFolders.toList() }
            val remotePaths = remoteSnapshot.map { normalizePath(it.path) }.toSet()
            // 去重安全网：确保任何来源的重复都不会出现在最终结果中
            return (remoteSnapshot + folders.filter { normalizePath(it.path) !in remotePaths })
                .distinctBy { it.serverId to normalizePath(it.path) }
        }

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

    fun isFolderHidden(folder: Folder): Boolean {
        val key = folderVisibilityKey(folder)
        return hideFolders.any { normalizeHiddenFolderKey(it) == key }
    }

    internal fun saveRemoteFoldersMetaList(metas: List<RemoteFolderMeta>) {
        updateData(remoteFoldersMetaKey, metas)
    }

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

    private val cachedGson by lazy {
        GsonBuilder().registerTypeAdapter(Uri::class.java, UriTypeAdapter()).create()
    }
    private val cachedMmkv by lazy { MMKV.mmkvWithID(mmkvID) }

    private inline fun <reified T> updateData(key: String, value: T) {
        val json = cachedGson.toJson(value)
        cachedMmkv.encode(key, json)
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

    fun hideSong(song: YosMediaItem) {
        hideSongs = hideSongs + song
        invalidateSongsCache()
    }

    fun unHideSong(song: YosMediaItem) {
        hideSongs = hideSongs - song
        invalidateSongsCache()
    }

    private fun updateFolderVisibility(folder: Folder, hide: Boolean) {
        val key = folderVisibilityKey(folder)
        if (hide) {
            if (!hideFolders.any { normalizeHiddenFolderKey(it) == key }) {
                hideFoldersSaver = hideFoldersSaver.plus(YosStringWrapper(key))
            }
        } else {
            hideFoldersSaver = hideFoldersSaver.filterNot { normalizeHiddenFolderKey(it.value) == key }
        }
        invalidateSongsCache()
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

    suspend fun scanMedia(context: Context): ReaderResult<MediaItem> {
        return withContext(Dispatchers.IO) {
            val result = Reader.readFromMediaStore(
                context,
                readerConfiguration
            )

            // 刷新远程文件夹：逐目录重新列出文件，检测新增和删除
            val existingRemoteSongs = songSaver.filter { it.serverId != null }
            val refreshResult = refreshRemoteFolders()
            // 安全保护：只有在刷新真正失败（抛异常）时才回退到已有远程歌曲；
            // 若服务器上确实为空，应尊重刷新结果为 empty，不再误触发回退。
            val finalRemoteSongs = refreshResult.getOrElse { existingRemoteSongs }

            songSaver = result.songList.fastMap {
                it.toYosMediaItem()
            } + finalRemoteSongs

            result.shallowFolder.folderList.map {
                val name = it.key
                val path = it.value.songList.firstOrNull()?.uri?.path?.substringBeforeLast("/") ?: ""
                val songs = it.value.songList.fastMap { thisSong ->
                    thisSong.toYosMediaItem()
                }
                Folder(name, path, songs)
            }.let { localFolders ->
                folders = localFolders
            }

            val playing = MediaController.playingMusicList.value
            if (playing != null) {
                updatePlayList(
                    PlayListV1(
                        MediaController.mainMusicList.toUriStrings(),
                        playing,
                        MediaController.sourceMusicList
                    )
                )
            }

            // 去重：清除 folders 中可能累积的重复条目
            folders = folders.distinctBy { normalizePath(it.path) }

            bumpSongsVersion()
            result
        }
    }

    fun findSongByUri(uri: String): YosMediaItem? = synchronized(this) {
        songSaver.firstOrNull { it.uri?.toString() == uri }
    }
}
