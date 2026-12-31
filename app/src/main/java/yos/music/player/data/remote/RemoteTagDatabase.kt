package yos.music.player.data.remote

import android.content.Context
import android.net.Uri
import com.tencent.mmkv.MMKV
import java.io.File
import yos.music.player.SharedGson
import yos.music.player.code.AudioMetadataUtils
import yos.music.player.data.libraries.YosMediaItem

data class CachedTags(
    val uri: String,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    // 远程文件的版本指纹：写入时机见 RemoteFileIdentity 注释。为空表示未知/未采集过，
    // 不参与播放前的变更比对（RemoteFileIdentity.matches 对未知指纹保守返回「一致」）。
    val identityEtag: String? = null,
    val identityLastModified: Long? = null,
    val identitySize: Long? = null,
    val genre: String? = null,
    val year: Int? = null,
    val duration: Long? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val composer: String? = null,
    val coverPath: String? = null,
    val lyrics: String? = null,
    val sidecarLyrics: String? = null,
    val translationLyrics: String? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val fileSize: Long? = null,
    val updatedAt: Long = System.currentTimeMillis() / 1000
)

object RemoteTagDatabase {
    private const val MMKV_ID = "remote_tags"
    private const val REMOTE_COVER_DIR = "remote_covers"
    private const val KEY_COVERS_MIGRATED = "__meta_covers_migrated"
    private const val KEY_LAST_CLEANUP_MS = "__meta_last_cleanup_ms"
    private const val MAX_MEMORY_CACHE = 256
    private val mmkv by lazy { MMKV.mmkvWithID(MMKV_ID) }
    private val gson get() = SharedGson
    private val memoryCache = object : LinkedHashMap<String, CachedTags>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedTags>) =
            size > MAX_MEMORY_CACHE
    }
    @Volatile private var appContext: Context? = null

    private fun isMetaKey(key: String) = key.startsWith("__meta_")

    fun init(context: Context) {
        appContext = context.applicationContext
        if (mmkv.decodeBool(KEY_COVERS_MIGRATED, false)) return
        // 一次性迁移完成后退出线程，不再保留常驻空闲 Executor 线程
        Thread({
            runCatching { migrateCoversToFilesDir() }
            mmkv.encode(KEY_COVERS_MIGRATED, true)
        }, "RemoteCoverMigrate").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * 将封面从 cacheDir 迁移到 filesDir。
     *
     * 历史上封面存放在 cacheDir/remote_covers，而 cacheDir 会被系统在存储压力下随时清除，
     * 但 MMKV 中的标签索引（含 coverPath 与 count）存放在 filesDir 不会丢失，导致
     * "封面全部消失但缓存数量不变"的现象。改为持久化目录后做一次性迁移：
     * 把旧 cacheDir/remote_covers 下还存在的封面搬到 filesDir/remote_covers，
     * 并更新 MMKV 中的 coverPath 指向新位置。
     */
    private fun migrateCoversToFilesDir() {
        val context = appContext ?: return
        val oldDir = File(context.cacheDir, REMOTE_COVER_DIR)
        val newDir = coverDir() ?: return
        if (!oldDir.isDirectory) return
        newDir.mkdirs()
        var moved = false
        oldDir.listFiles()?.forEach { src ->
            if (!src.isFile) return@forEach
            val dst = File(newDir, src.name)
            // 同名文件已存在于新目录则跳过，避免覆盖
            if (dst.exists()) {
                runCatching { src.delete() }
                return@forEach
            }
            if (src.renameTo(dst)) {
                // 刷新时间戳，避免迁移来的旧文件因 lastModified 过老在随后的 30 天清理中被立即删除，
                // 造成"刚迁移完封面又没了"的二次丢失；交给正常淘汰机制自然管理。
                runCatching { dst.setLastModified(System.currentTimeMillis()) }
                moved = true
            }
        }
        if (moved) {
            // 重写 MMKV 中所有 coverPath，把指向旧目录的路径替换为新目录
            val allKeys = mmkv.allKeys() ?: emptyArray()
            for (key in allKeys) {
                if (isMetaKey(key)) continue
                val json = mmkv.decodeString(key) ?: continue
                val tags = runCatching { gson.fromJson(json, CachedTags::class.java) }.getOrNull() ?: continue
                val cp = tags.coverPath ?: continue
                val oldPrefix = Uri.fromFile(oldDir).toString()
                if (!cp.startsWith(oldPrefix)) continue
                val fileName = cp.removePrefix(oldPrefix).removePrefix("/")
                val newCoverPath = Uri.fromFile(File(newDir, fileName)).toString()
                val updated = tags.copy(coverPath = newCoverPath)
                mmkv.encode(key, gson.toJson(updated))
                synchronized(memoryCache) { memoryCache[key] = updated }
            }
        }
        // 清理空旧目录
        if (oldDir.listFiles()?.isEmpty() == true) runCatching { oldDir.delete() }
    }

    fun get(uri: String): CachedTags? {
        return getRaw(uri)?.let {
            it.copy(bitrate = AudioMetadataUtils.reliableBitrateKbps(it.bitrate, it.fileSize, it.duration))
        }
    }

    /** Both first attempts and retries persist on the extraction worker. */
    internal fun putPlaybackTags(uri: String, item: YosMediaItem, result: RemoteTagExtractor.ExtractedResult) {
        val existing = get(uri) ?: CachedTags(uri = uri)
        put(
            uri,
            existing.copy(
                title = result.title ?: item.title,
                artist = result.artist ?: item.artists,
                album = result.album ?: item.album,
                albumArtist = result.albumArtist ?: item.albumArtists,
                genre = result.genre ?: item.genre,
                year = result.year ?: item.releaseYear ?: item.recordingYear,
                duration = if ((result.duration ?: 0) > 0) result.duration else null,
                trackNumber = result.trackNumber ?: item.trackNumber,
                discNumber = result.discNumber ?: item.discNumber,
                composer = result.composer ?: item.composer,
                coverPath = result.coverUri?.toString() ?: existing.coverPath,
                lyrics = result.lyrics ?: existing.lyrics,
                sidecarLyrics = result.sidecarLyrics ?: existing.sidecarLyrics,
                translationLyrics = result.translationLyrics ?: existing.translationLyrics,
                bitrate = AudioMetadataUtils.reliableBitrateKbps(result.bitrate ?: item.bitrate, item.fileSize, result.duration ?: item.duration),
                sampleRate = result.sampleRate ?: item.sampleRate,
                channels = result.channels ?: item.channels,
                fileSize = item.fileSize
            )
        )
    }

    fun put(uri: String, tags: CachedTags) {
        val updated = tags.copy(updatedAt = System.currentTimeMillis() / 1000)
        mmkv.encode(uri, gson.toJson(updated))
        synchronized(memoryCache) { memoryCache[uri] = updated }
        touchCover(updated.coverPath)
    }

    /** 只更新版本指纹，不动已有的标签/封面字段——用于编辑回传成功后的轻量写入 */
    fun updateIdentity(uri: String, identity: RemoteFileIdentity) {
        val existing = getRaw(uri) ?: CachedTags(uri = uri)
        put(uri, existing.copy(
            identityEtag = identity.etag,
            identityLastModified = identity.lastModified,
            identitySize = identity.size
        ))
    }

    fun getIdentity(uri: String): RemoteFileIdentity? {
        val tags = getRaw(uri) ?: return null
        if (tags.identityEtag == null && tags.identityLastModified == null && tags.identitySize == null) return null
        return RemoteFileIdentity(tags.identityEtag, tags.identityLastModified, tags.identitySize)
    }

    fun delete(uri: String) {
        getRaw(uri)?.coverPath?.let { deleteCover(it) }
        synchronized(memoryCache) { memoryCache.remove(uri) }
        mmkv.removeValueForKey(uri)
    }

    fun count(): Int {
        return mmkv.allKeys()?.count { !isMetaKey(it) } ?: 0
    }

    fun cleanupIfDue(maxDays: Int = 30, minIntervalMs: Long = 24L * 60 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        val last = mmkv.decodeLong(KEY_LAST_CLEANUP_MS, 0L)
        if (last > 0L && now - last in 0L until minIntervalMs) return
        cleanup(maxDays)
        mmkv.encode(KEY_LAST_CLEANUP_MS, now)
    }

    fun cleanup(maxDays: Int = 30) {
        val cutoff = System.currentTimeMillis() / 1000 - maxDays * 86400L
        val allKeys = mmkv.allKeys() ?: emptyArray()
        for (key in allKeys) {
            if (isMetaKey(key)) continue
            val json = mmkv.decodeString(key) ?: continue
            try {
                val tags = gson.fromJson(json, CachedTags::class.java)
                if (tags.updatedAt < cutoff) {
                    deleteCover(tags.coverPath)
                    synchronized(memoryCache) { memoryCache.remove(key) }
                    mmkv.removeValueForKey(key)
                }
            } catch (_: Exception) {
                synchronized(memoryCache) { memoryCache.remove(key) }
                mmkv.removeValueForKey(key)
            }
        }
        cleanupCoverFiles(maxDays)
    }

    fun clearAll() {
        val allKeys = mmkv.allKeys() ?: emptyArray()
        for (key in allKeys) {
            if (isMetaKey(key)) continue
            getRaw(key)?.coverPath?.let { deleteCover(it) }
            mmkv.removeValueForKey(key)
        }
        synchronized(memoryCache) { memoryCache.clear() }
        clearCoverFiles()
    }

    private fun getRaw(uri: String): CachedTags? {
        synchronized(memoryCache) { memoryCache[uri] }?.let { return it }
        val json = mmkv.decodeString(uri) ?: return null
        val parsed = runCatching { gson.fromJson(json, CachedTags::class.java) }.getOrNull() ?: return null
        synchronized(memoryCache) { memoryCache[uri] = parsed }
        return parsed
    }

    private fun touchCover(coverPath: String?) {
        val file = coverFile(coverPath) ?: return
        if (file.exists()) runCatching { file.setLastModified(System.currentTimeMillis()) }
    }

    private fun deleteCover(coverPath: String?) {
        val file = coverFile(coverPath) ?: return
        if (file.exists()) runCatching { file.delete() }
    }

    private fun coverFile(coverPath: String?): File? {
        if (coverPath.isNullOrBlank()) return null
        val rawPath = coverPath.removePrefix("file://").removePrefix("file:")
        return File(rawPath)
    }

    private fun cleanupCoverFiles(maxDays: Int) {
        val cutoff = System.currentTimeMillis() - maxDays * 86400_000L
        coverDir()?.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    private fun clearCoverFiles() {
        coverDir()?.listFiles()?.forEach { file ->
            if (file.isFile) runCatching { file.delete() }
        }
    }

    /** 封面持久化目录：使用 filesDir 而非 cacheDir，避免被系统缓存清理回收。 */
    fun coverDir(): File? {
        val context = appContext ?: RemoteServerManager.appContext ?: return null
        return File(context.filesDir, REMOTE_COVER_DIR)
    }
}
