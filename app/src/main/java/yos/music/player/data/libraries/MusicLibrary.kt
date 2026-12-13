@file:Suppress("SameParameterValue")

package yos.music.player.data.libraries

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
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
import kotlinx.parcelize.Parcelize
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

/*@Parcelize
@Stable
data class Music(
    val title: String,
    val artist: List<String>,
    val album: String,
    val path: String,
    val date: Long,
    val id: Long,
    var thumb: String?,
    val duration: Long = 0,
    val bitrate: Int,
    val samplingRate: Int
) : Parcelable {
    fun artistsToString(): String {
        return artist.joinToString("、")
    }
}*/

@Stable
data class Time(
    val min: String,
    val sec: String
)
@Parcelize
@Stable
data class PlayListV1(
    val mainMusicList: List<String>?,
    val playingMusicList: List<YosMediaItem>?,
    val sourceMusicList: List<YosMediaItem>? = null  // 打乱前的原始顺序
) : Parcelable

@Parcelize
@Stable
data class PlayStatus(
    val music: YosMediaItem?,
    val position: Long,
    val shuffleModeEnabled: Boolean,
    val repeatMode: Int
) : Parcelable

@Parcelize
@Stable
data class Folder(val name: String, val path: String, val songs: List<YosMediaItem>, val source: String? = null, val serverId: String? = null) : Parcelable

@Parcelize
@Stable
data class YosMediaItem(
    val uri: Uri?,
    val mediaId: String?,
    val mimeType: String?,
    val title: String?,
    val writer: String?,
    val compilation: String?,
    val composer: String?,
    val artists: String?,
    val album: String?,
    val albumArtists: String?,
    val thumb: Uri?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val genre: String?,
    val recordingDay: Int?,
    val recordingMonth: Int?,
    val recordingYear: Int?,
    val releaseYear: Int?,
    val artistId: Long?,
    val albumId: Long?,
    val genreId: Long?,
    val author: String?,
    val addDate: Long?,
    val duration: Long,
    val modifiedDate: Long?,
    val cdTrackNumber: Int?,
    val serverId: String? = null,
    val tagScanStatus: String? = null,  // "PENDING"/"SCANNING"/"COMPLETE"/"FAILED"，null 等同于 COMPLETE
    val bitrate: Int? = null,   // kbps，远程扫描填充
    val sampleRate: Int? = null, // Hz，远程扫描填充
    val channels: Int? = null,   // 声道数，远程扫描填充
    val fileSize: Long? = null   // bytes，远程文件列表填充
) : Parcelable {

    val effectiveTagScanStatus: String get() = tagScanStatus ?: "COMPLETE"
}

@Stable
@Parcelize
data class YosStringWrapper(val value: String) : Parcelable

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

    private fun bumpSongsVersion() {
        songsDataVersion++
        invalidateSongsCache()
    }

    val artists
        get() = songs/*.distinctBy { it.artist }.map { it.artist }*/.flatMap {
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
        val serverId = yos.music.player.data.remote.RemoteUri.parseServerId(rawUri)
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
            yos.music.player.data.remote.RemoteTagDatabase.get(this.uri?.toString() ?: "")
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
                        //this@toMediaItem.samplingRate?.let { putInt("SamplingRate", it) }
                        //this@toMediaItem.bitrate?.let { putInt("Bitrate", it) }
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
        java.util.Collections.synchronizedMap(converted)
    }

    private val playCountPersistExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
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

    fun updateSongSaver(songs: List<YosMediaItem>) { songSaver = songs; bumpSongsVersion() }

    /** 直接更新 songSaver 中某首歌，绕过 hideSongs/hideFolders 过滤 */
    fun updateSongInFullList(updated: YosMediaItem) {
        // 后台标签扫描回调会高频调用此方法；必须与 mountRemoteFolder / rebuildRemoteFolders
        // 共用同一把锁，否则 songSaver 的读改写会与挂载/重建竞态。
        synchronized(this) {
            val all = songSaver.toMutableList()
            val i = all.indexOfFirst { it.uri == updated.uri }
            if (i >= 0) { all[i] = updated; songSaver = all; bumpSongsVersion() }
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
        private set

    // 远程文件夹独立追踪（绕开 mutableDataSaverListStateOf 的 Gson 序列化问题）
    private val remoteFolders = mutableListOf<Folder>()
    val allFolders: List<Folder> get() {
        val remoteSnapshot = synchronized(this) { remoteFolders.toList() }
        val remotePaths = remoteSnapshot.map { normalizePath(it.path) }.toSet()
        // 去重安全网：确保任何来源的重复都不会出现在最终结果中
        return (remoteSnapshot + folders.filter { normalizePath(it.path) !in remotePaths })
            .distinctBy { it.serverId to normalizePath(it.path) }
    }

    // 远程文件夹元数据持久化结构（独立于 songSaver，防止竞态导致丢失）
    data class RemoteFolderMeta(val serverId: String, val name: String, val path: String)

    /** 统一路径格式，去除前后斜杠 */
    private fun normalizePath(path: String) = path.trim('/')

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

    private fun saveRemoteFoldersMeta() {
        // 按 (serverId, normalizedPath) 去重，防止重复保存
        val metas = remoteFolders
            .distinctBy { it.serverId to normalizePath(it.path) }
            .map { RemoteFolderMeta(it.serverId ?: "", it.name, normalizePath(it.path)) }
        updateData(remoteFoldersMetaKey, metas)
    }

    private fun loadRemoteFoldersMeta(): List<RemoteFolderMeta> {
        return loadData<List<RemoteFolderMeta>>(remoteFoldersMetaKey) ?: emptyList()
    }

    fun mountRemoteFolder(folder: Folder) {
        synchronized(this) {
            val serverId = folder.serverId ?: return
            val normalizedPath = normalizePath(folder.path)
            // 同一路径的远程文件夹只挂载一次：已存在则更新歌曲列表，不存在则新增
            val existingIdx = remoteFolders.indexOfFirst {
                it.serverId == serverId && normalizePath(it.path) == normalizedPath
            }
            if (existingIdx >= 0) {
                // 更新：合并新增歌曲到已有文件夹
                val existing = remoteFolders[existingIdx]
                val existingUris = existing.songs.mapNotNull { it.uri?.toString() }.toSet()
                val newSongs = folder.songs.filter { it.uri?.toString() !in existingUris }
                val updated = existing.copy(songs = existing.songs + newSongs)
                remoteFolders[existingIdx] = updated
                songSaver = songSaver + newSongs
                removeLegacyRemoteFolderMirror(serverId, normalizedPath)
            } else {
                remoteFolders.add(folder.copy(path = normalizedPath))
                songSaver = songSaver + folder.songs
                removeLegacyRemoteFolderMirror(serverId, normalizedPath)
            }
            saveRemoteFoldersMeta()
            folderListVersion++
            bumpSongsVersion()
        }
    }

    fun rebuildRemoteFolders() {
        synchronized(this) {
            remoteFolders.clear()
            val remoteSongs = songSaver.filter { it.serverId != null }

            val metaByKey = loadRemoteFoldersMeta().associateBy { it.serverId to normalizePath(it.path) }
            val grouped = remoteSongs.groupBy { song ->
                val path = normalizePath(song.uri?.path?.substringBeforeLast('/') ?: "")
                song.serverId to path
            }
            val keysFromSongs = grouped.keys.toSet()

            // [DEBUG-REMOTE-RESURRECT] 诊断：卸载的文件夹为何复活
            android.util.Log.w("RemoteResurrect", "rebuild: songSaver remoteSongs=${remoteSongs.size}, " +
                "songKeys=${grouped.keys}, metaKeys=${metaByKey.keys}")
            for (s in remoteSongs) {
                android.util.Log.w("RemoteResurrect", "  song: serverId=${s.serverId} uri=${s.uri} path=${s.uri?.path}")
            }
            for ((k, m) in metaByKey) {
                android.util.Log.w("RemoteResurrect", "  meta: key=$k serverId=${m.serverId} path=${m.path} name=${m.name}")
            }

            for ((key, songs) in grouped) {
                val (sid, path) = key
                if (sid != null && path.isNotEmpty()) {
                    val name = path.substringAfterLast('/').ifEmpty { path }
                    if (remoteFolders.none { it.serverId == sid && normalizePath(it.path) == path }) {
                        remoteFolders.add(Folder(name, path, songs, serverId = sid))
                    }
                }
            }

            for ((key, meta) in metaByKey) {
                val (_, path) = key
                if (key !in keysFromSongs && remoteFolders.none {
                    it.serverId == meta.serverId && normalizePath(it.path) == path
                }) {
                    remoteFolders.add(Folder(meta.name, path, emptyList(), serverId = meta.serverId))
                }
            }
            saveRemoteFoldersMeta()
            folderListVersion++
        }
    }

    fun unmountRemoteFolder(serverId: String, folderPath: String): Boolean {
        // remoteFolders 的读改写必须与 mount/rebuild/refresh 共用同一把锁，否则
        // 卸载与刷新并发时会出现"卸载完又立即被后台扫描回调复活"等竞态。
        synchronized(this) {
            val normalizedPath = normalizePath(folderPath)
            val rf = remoteFolders.find { it.serverId == serverId && normalizePath(it.path) == normalizedPath } ?: run {
                android.util.Log.w("RemoteResurrect", "unmount: folder NOT FOUND in remoteFolders! serverId=$serverId path=$folderPath norm=$normalizedPath")
                android.util.Log.w("RemoteResurrect", "unmount: current remoteFolders=${remoteFolders.map { it.serverId to it.path }}")
                return false
            }
            val urisToRemove = rf.songs.mapNotNull { it.uri?.toString() }
            android.util.Log.w("RemoteResurrect", "unmount: removing serverId=$serverId path=$folderPath, urisToRemove=${urisToRemove.size}, songSaver size before=${songSaver.size}")
            yos.music.player.data.remote.RemoteMetadataScanner.cancelScanForUris(urisToRemove)
            yos.music.player.data.remote.RemoteRetryManager.clearRetriesForUris(urisToRemove)
            clearRemoteCachedArtifacts(urisToRemove)
            remoteFolders.removeAll { it.serverId == serverId && normalizePath(it.path) == normalizedPath }
            removeLegacyRemoteFolderMirror(serverId, normalizedPath)
            removeHiddenFolderPath(serverId, normalizedPath)
            val beforeCount = songSaver.size
            songSaver = songSaver.filter { it.uri?.toString() !in urisToRemove }
            android.util.Log.w("RemoteResurrect", "unmount: songSaver after=${songSaver.size} (removed ${beforeCount - songSaver.size}), remaining remote=${songSaver.count { it.serverId != null }}")
            saveRemoteFoldersMeta()
            android.util.Log.w("RemoteResurrect", "unmount: meta after save=${loadRemoteFoldersMeta().map { it.serverId to it.path }}")
            folderListVersion++
            bumpSongsVersion()
            return true
        }
    }

    fun unmountRemoteServer(serverId: String): Int {
        synchronized(this) {
            val foldersToRemove = remoteFolders.filter { it.serverId == serverId }
            val urisToRemove = songSaver
                .filter { it.serverId == serverId }
                .mapNotNull { it.uri?.toString() }
                .toSet()
            if (foldersToRemove.isEmpty() && urisToRemove.isEmpty()) return 0

            yos.music.player.data.remote.RemoteMetadataScanner.cancelScanForServer(serverId)
            yos.music.player.data.remote.RemoteRetryManager.clearRetriesForServer(serverId)
            clearRemoteCachedArtifacts(urisToRemove)
            remoteFolders.removeAll { it.serverId == serverId }
            foldersToRemove.forEach { removeHiddenFolderPath(serverId, normalizePath(it.path)) }
            folders = folders.filterNot { folder ->
                folder.songs.any { it.serverId == serverId || it.uri?.toString() in urisToRemove }
            }
            songSaver = songSaver.filter { it.serverId != serverId && it.uri?.toString() !in urisToRemove }
            saveRemoteFoldersMeta()
            folderListVersion++
            bumpSongsVersion()
            return foldersToRemove.size
        }
    }

    private fun clearRemoteCachedArtifacts(resourceKeys: Collection<String>) {
        val keys = resourceKeys.filter { it.isNotBlank() }.toSet()
        if (keys.isEmpty()) return

        yos.music.player.code.YosPlaybackService.removeCachedResources(keys)
        keys.forEach { uri ->
            runCatching { yos.music.player.data.remote.RemoteTagDatabase.delete(uri) }
        }
    }

    private fun removeLegacyRemoteFolderMirror(serverId: String, normalizedPath: String) {
        folders = folders.filterNot { folder ->
            normalizePath(folder.path) == normalizedPath &&
                folder.songs.any { it.serverId == serverId }
        }
    }

    private fun removeHiddenFolderPath(serverId: String?, normalizedPath: String) {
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

    /*fun removeSong(song: YosMediaItem) {
        folders = folders.map {
            if (it.songs.contains(song)) {
                return@map it.copy(
                    name = it.name,
                    songs = it.songs.toMutableList().apply { remove(song) })
            }
            it
        }
        hideSongs = hideSongs - song
    }*/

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
            //val audioProperties = getAudioProperties(uri.path!!)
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
                            /*audioProperties?.let {
                                putInt("SamplingRate", it.first)
                                putInt("Bitrate", it.second)
                            }*/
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
                        yos.music.player.code.MediaController.sourceMusicList
                    )
                )
            }

            // 去重：清除 folders 中可能累积的重复条目
            folders = folders.distinctBy { normalizePath(it.path) }

            bumpSongsVersion()
            result
        }
    }

    /**
     * 刷新所有已挂载的远程文件夹：重新 PROPFIND 列出文件，合并新增/删除。
     * 返回更新后的远程歌曲列表。新文件统一汇总后启动一次后台标签扫描。
     *
     * 用 Result 承载结果：成功时返回真实的远程歌曲（可能为空，代表远端无音频），
     * 失败时由调用方决定是否回退到已有歌曲，避免"empty 视同失败"造成的误清空。
     */
    private suspend fun refreshRemoteFolders(): Result<List<YosMediaItem>> = runCatching {
        // 每次刷新前从持久化数据重建，确保状态干净、去重
        rebuildRemoteFolders()
        val savedConfigs = loadRemoteServers()
        if (savedConfigs.isNullOrBlank()) return@runCatching songSaver.filter { it.serverId != null }
        yos.music.player.data.remote.RemoteServerManager.loadConfigs(savedConfigs)

        val result = mutableListOf<YosMediaItem>()
        val foldersToRefresh = synchronized(this) { remoteFolders.toList() }
        // 汇总所有文件夹的歌曲，统一启动一次后台标签扫描（避免多次 startBackgroundScan 互相取消）
        val allSongsByServer = mutableMapOf<String, MutableList<YosMediaItem>>()
        val folderPathByUri = mutableMapOf<String, Pair<String, String>>()

        for (folder in foldersToRefresh) {
            val serverId = folder.serverId ?: continue
            val path = folder.path
            if (isFolderHidden(folder)) {
                result.addAll(folder.songs)
                continue
            }

            runCatching {
                yos.music.player.data.remote.RemoteServerManager.connect(serverId)
                val remoteFiles = yos.music.player.data.remote.RemoteServerManager.listAudioFilesOrThrow(serverId, path)
                val currentUris = folder.songs.mapNotNull { it.uri?.toString() }.toSet()
                val remoteUris = remoteFiles.map { it.toRemoteUri(serverId) }.toSet()

                // 保留仍然存在的歌曲
                val retained = folder.songs.filter { it.uri?.toString() in remoteUris }
                retained.forEach { song ->
                    song.uri?.toString()?.let { folderPathByUri[it] = serverId to path }
                }
                result.addAll(retained)
                allSongsByServer.getOrPut(serverId) { mutableListOf() }.addAll(retained)

                // 更新 remoteFolders 中的歌曲列表（synchronized 防止并发挂载/卸载竞态）
                synchronized(this) {
                    val idx = remoteFolders.indexOfFirst { it.serverId == serverId && normalizePath(it.path) == normalizePath(path) }
                    if (idx >= 0) remoteFolders[idx] = remoteFolders[idx].copy(songs = retained)
                }

                // 新文件：远程有但本地没有
                val newFiles = remoteFiles.filter { it.toRemoteUri(serverId) !in currentUris }
                if (newFiles.isNotEmpty()) {
                    val config = yos.music.player.data.remote.RemoteServerManager.getServer(serverId) ?: return@runCatching
                    val newSongs = yos.music.player.data.remote.RemoteMetadataScanner.quickListAudioFiles(
                        serverId, path, config
                    ).filter { it.uri?.toString() !in currentUris }
                    newSongs.forEach { song ->
                        song.uri?.toString()?.let { folderPathByUri[it] = serverId to path }
                    }
                    result.addAll(newSongs)

                    synchronized(this) {
                        val idx = remoteFolders.indexOfFirst { it.serverId == serverId && normalizePath(it.path) == normalizePath(path) }
                        if (idx >= 0) remoteFolders[idx] = remoteFolders[idx].copy(songs = retained + newSongs)
                    }

                    allSongsByServer.getOrPut(serverId) { mutableListOf() }.addAll(newSongs)
                }
            }.getOrElse {
                // 连接失败时保留原有歌曲
                result.addAll(folder.songs)
            }
        }

        // 汇总所有歌曲，按 serverId 统一启动后台标签扫描（强制重扫全部歌曲）
        for ((serverId, songs) in allSongsByServer) {
            if (songs.isNotEmpty()) {
                yos.music.player.data.remote.RemoteMetadataScanner.startBackgroundScan(
                    songs, serverId
                ) { updated ->
                    updateSongInFullList(updated)
                    val uri = updated.uri?.toString() ?: return@startBackgroundScan
                    val (_, path) = folderPathByUri[uri] ?: return@startBackgroundScan
                    updateFolderSongs(serverId, path, updated)
                }
            }
        }

        synchronized(this) { saveRemoteFoldersMeta() }
        folderListVersion++
        result
    }

    /** 将 RemoteFile 按所属服务器的协议类型转为远程 URI 字符串（webdav:// 或 smb://） */
    private fun yos.music.player.data.remote.RemoteFile.toRemoteUri(serverId: String): String {
        val type = yos.music.player.data.remote.RemoteServerManager.getServer(serverId)?.type
            ?: yos.music.player.data.remote.ServerType.WEBDAV
        return yos.music.player.data.remote.RemoteUri.buildUri(serverId, path, type)
    }

    fun findSongByUri(uri: String): YosMediaItem? = synchronized(this) {
        songSaver.firstOrNull { it.uri?.toString() == uri }
    }
}

fun List<YosMediaItem>.toUriStrings() = mapNotNull { it.uri?.toString() }
