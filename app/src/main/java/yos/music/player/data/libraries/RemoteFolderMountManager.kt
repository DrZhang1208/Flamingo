package yos.music.player.data.libraries

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import yos.music.player.code.YosPlaybackService
import yos.music.player.data.remote.RemoteMetadataScanner
import yos.music.player.data.remote.RemoteRetryManager
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase

// 远程文件夹元数据持久化结构（独立于 songSaver，防止竞态导致丢失）
internal data class RemoteFolderMeta(val serverId: String, val name: String, val path: String)

private fun MusicLibrary.saveRemoteFoldersMeta(next: List<Folder> = remoteFolders): Boolean {
    // 按 (serverId, normalizedPath) 去重，防止重复保存
    val metas = next
        .distinctBy { it.serverId to normalizePath(it.path) }
        .map { RemoteFolderMeta(it.serverId ?: "", it.name, normalizePath(it.path)) }
    return saveRemoteFoldersMetaList(metas)
}

// Both records must be accepted before notifying readers or evicting caches.
// The song list remains authoritative when rebuilding after a process restart.
private fun MusicLibrary.commitMounts(next: List<Folder>, songs: List<YosMediaItem>): Boolean {
    if (!catalogReadable || !saveRemoteFoldersMeta(next)) return false
    if (!setSongSaverRaw(songs)) {
        saveRemoteFoldersMeta()
        return false
    }
    remoteFolders.clear()
    remoteFolders.addAll(next)
    folderListVersion++
    return true
}

internal fun MusicLibrary.mountRemoteFolderInternal(folder: Folder): Boolean {
    synchronized(this) {
        val serverId = folder.serverId ?: return false
        val normalizedPath = normalizePath(folder.path)
        // 同一路径的远程文件夹只挂载一次：已存在则更新歌曲列表，不存在则新增
        val existingIdx = remoteFolders.indexOfFirst {
            it.serverId == serverId && normalizePath(it.path) == normalizedPath
        }
        val next = remoteFolders.toMutableList()
        val added = if (existingIdx >= 0) {
            // 更新：合并新增歌曲到已有文件夹
            val existing = remoteFolders[existingIdx]
            val existingUris = existing.songs.mapNotNull { it.uri?.toString() }.toSet()
            val newSongs = folder.songs.filter { it.uri?.toString() !in existingUris }
            next[existingIdx] = existing.copy(songs = existing.songs + newSongs)
            newSongs
        } else {
            next.add(folder.copy(path = normalizedPath))
            folder.songs
        }
        if (!commitMounts(next, getSongSaverRaw() + added)) return false
        removeLegacyRemoteFolderMirror(serverId, normalizedPath)
        return true
    }
}

internal fun MusicLibrary.rebuildRemoteFoldersInternal() {
    synchronized(this) {
        if (!catalogReadable) return
        remoteFolders.clear()
        val remoteSongs = getSongSaverRaw().filter { it.serverId != null }

        val metaByKey = loadRemoteFoldersMetaList().associateBy { it.serverId to normalizePath(it.path) }
        val grouped = remoteSongs.groupBy { song ->
            val path = normalizePath(song.uri?.path?.substringBeforeLast('/') ?: "")
            song.serverId to path
        }
        for ((key, songs) in grouped) {
            val (sid, path) = key
            if (sid == null) continue
            val name = metaByKey[key]?.name ?: path.substringAfterLast('/').ifEmpty { sid }
            remoteFolders.add(Folder(name, path, songs, serverId = sid))
        }
        for ((key, meta) in metaByKey) {
            if (key !in grouped) remoteFolders.add(Folder(meta.name, key.second, emptyList(), serverId = meta.serverId))
        }
        saveRemoteFoldersMeta()
        folderListVersion++
    }
}

internal fun MusicLibrary.unmountRemoteFolderInternal(serverId: String, folderPath: String): Boolean {
    // remoteFolders 的读改写必须与 mount/rebuild/refresh 共用同一把锁，否则
    // 卸载与刷新并发时会出现"卸载完又立即被后台扫描回调复活"等竞态。
    synchronized(this) {
        val normalizedPath = normalizePath(folderPath)
        val rf = remoteFolders.find {
            it.serverId == serverId && normalizePath(it.path) == normalizedPath
        } ?: return false
        val urisToRemove = rf.songs.mapNotNullTo(HashSet()) { it.uri?.toString() }
        val next = remoteFolders.filterNot { it.serverId == serverId && normalizePath(it.path) == normalizedPath }
        if (!commitMounts(next, getSongSaverRaw().filterNot { it.uri?.toString() in urisToRemove })) return false
        RemoteMetadataScanner.cancelScanForUris(serverId, urisToRemove)
        RemoteRetryManager.clearRetriesForUris(urisToRemove)
        clearRemoteCachedArtifacts(urisToRemove)
        removeLegacyRemoteFolderMirror(serverId, normalizedPath)
        removeHiddenFolderPath(serverId, normalizedPath)
        return true
    }
}

internal fun MusicLibrary.unmountRemoteServerInternal(serverId: String): Int {
    synchronized(this) {
        if (!catalogReadable) return -1
        val foldersToRemove = remoteFolders.filter { it.serverId == serverId }
        val currentSongs = getSongSaverRaw()
        val urisToRemove = currentSongs
            .filter { it.serverId == serverId }
            .mapNotNull { it.uri?.toString() }
            .toSet()
        if (foldersToRemove.isEmpty() && urisToRemove.isEmpty()) return 0

        val kept = currentSongs.filter { it.serverId != serverId && it.uri?.toString() !in urisToRemove }
        if (!commitMounts(remoteFolders.filterNot { it.serverId == serverId }, kept)) return -1
        RemoteMetadataScanner.cancelScanForServer(serverId)
        RemoteRetryManager.clearRetriesForServer(serverId)
        clearRemoteCachedArtifacts(urisToRemove)
        foldersToRemove.forEach { removeHiddenFolderPath(serverId, normalizePath(it.path)) }
        setFoldersRaw(
            folders.filterNot { folder ->
                folder.songs.any { it.serverId == serverId || it.uri?.toString() in urisToRemove }
            }
        )
        return foldersToRemove.size
    }
}

internal class RemoteRefresh(
    val folder: Folder,
    val listed: Set<String>,
    val added: List<YosMediaItem>
)

/** Network work never holds the library lock. Failed and hidden folders stay untouched. */
internal suspend fun MusicLibrary.refreshRemoteFolders(): List<RemoteRefresh> {
    if (synchronized(this) { remoteFolders.isEmpty() }) rebuildRemoteFolders()
    if (RemoteServerManager.getAllServers().isEmpty()) RemoteServerManager.loadConfigs(loadRemoteServers())
    val snapshot = synchronized(this) { remoteFolders.toList() }
    val result = mutableListOf<RemoteRefresh>()
    for (folder in snapshot) {
        currentCoroutineContext().ensureActive()
        val id = folder.serverId ?: continue
        if (isFolderHidden(folder)) continue
        val config = RemoteServerManager.getServer(id) ?: continue
        try {
            if (!RemoteServerManager.isConnected(id) && !RemoteServerManager.connect(id)) continue
            val files = RemoteServerManager.listAudioFilesOrThrow(id, folder.path)
            val existing = folder.songs.mapNotNullTo(HashSet()) { it.uri?.toString() }
            val listed = HashSet<String>(files.size)
            val newFiles = files.filter { file ->
                val key = RemoteMetadataScanner.resourceKey(config, file)
                listed.add(key) && key !in existing
            }
            result += RemoteRefresh(folder, listed, RemoteMetadataScanner.fromFiles(newFiles, config))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An unavailable server is different from a successful empty directory.
        }
    }
    currentCoroutineContext().ensureActive()
    return result
}

/** Called under the same lock as mount and unmount. A result belongs to the exact
 * folder requested. An intervening unmount, remount or edit wins over a stale scan. */
internal fun MusicLibrary.applyRemoteRefresh(
    refresh: List<RemoteRefresh>,
    accepted: MutableList<Folder> = mutableListOf(),
    nextFolders: MutableList<Folder> = remoteFolders.toMutableList()
): List<YosMediaItem> {
    val replacements = refresh.associateBy { it.folder.serverId to normalizePath(it.folder.path) }
    val previous = getSongSaverRaw().filter { it.serverId != null }
    if (replacements.isEmpty()) return previous
    val removed = HashSet<String>()
    val added = ArrayList<YosMediaItem>()
    nextFolders.forEachIndexed { i, current ->
        val proposal = replacements[current.serverId to normalizePath(current.path)] ?: return@forEachIndexed
        if (current !== proposal.folder || isFolderHidden(current)) return@forEachIndexed
        if (current.songs.size != proposal.listed.size || proposal.added.isNotEmpty()) {
            val retained = current.songs.filter { song ->
                val uri = song.uri?.toString()
                if (uri != null && uri in proposal.listed) true else {
                    if (uri != null) removed.add(uri)
                    false
                }
            }
            nextFolders[i] = current.copy(songs = retained + proposal.added)
            added.addAll(proposal.added)
        }
        accepted.add(nextFolders[i])
    }
    if (removed.isEmpty() && added.isEmpty()) return previous
    return previous.filterNot { it.uri?.toString() in removed } + added
}

private fun clearRemoteCachedArtifacts(resourceKeys: Collection<String>) {
    val keys = resourceKeys.filter { it.isNotBlank() }.toSet()
    if (keys.isEmpty()) return

    YosPlaybackService.removeCachedResources(keys)
    keys.forEach { uri ->
        runCatching { RemoteTagDatabase.delete(uri) }
    }
}

private fun MusicLibrary.removeLegacyRemoteFolderMirror(serverId: String, normalizedPath: String) {
    setFoldersRaw(
        folders.filterNot { folder ->
            normalizePath(folder.path) == normalizedPath &&
                folder.songs.any { it.serverId == serverId }
        }
    )
}
