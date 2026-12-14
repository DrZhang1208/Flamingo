package yos.music.player.data.libraries

import android.util.Log
import yos.music.player.code.YosPlaybackService
import yos.music.player.data.remote.RemoteFile
import yos.music.player.data.remote.RemoteMetadataScanner
import yos.music.player.data.remote.RemoteRetryManager
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.RemoteUri
import yos.music.player.data.remote.ServerType

// 远程文件夹元数据持久化结构（独立于 songSaver，防止竞态导致丢失）
internal data class RemoteFolderMeta(val serverId: String, val name: String, val path: String)

internal fun MusicLibrary.saveRemoteFoldersMeta() {
    // 按 (serverId, normalizedPath) 去重，防止重复保存
    val metas = remoteFolders
        .distinctBy { it.serverId to normalizePath(it.path) }
        .map { RemoteFolderMeta(it.serverId ?: "", it.name, normalizePath(it.path)) }
    saveRemoteFoldersMetaList(metas)
}

internal fun MusicLibrary.mountRemoteFolderInternal(folder: Folder) {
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
            setSongSaverRaw(getSongSaverRaw() + newSongs)
            removeLegacyRemoteFolderMirror(serverId, normalizedPath)
        } else {
            remoteFolders.add(folder.copy(path = normalizedPath))
            setSongSaverRaw(getSongSaverRaw() + folder.songs)
            removeLegacyRemoteFolderMirror(serverId, normalizedPath)
        }
        saveRemoteFoldersMeta()
        folderListVersion++
        bumpSongsVersion()
    }
}

internal fun MusicLibrary.rebuildRemoteFoldersInternal() {
    synchronized(this) {
        remoteFolders.clear()
        val remoteSongs = getSongSaverRaw().filter { it.serverId != null }

        val metaByKey = loadRemoteFoldersMetaList().associateBy { it.serverId to normalizePath(it.path) }
        val grouped = remoteSongs.groupBy { song ->
            val path = normalizePath(song.uri?.path?.substringBeforeLast('/') ?: "")
            song.serverId to path
        }
        val keysFromSongs = grouped.keys.toSet()

        // [DEBUG-REMOTE-RESURRECT] 诊断：卸载的文件夹为何复活
        Log.w(
            "RemoteResurrect",
            "rebuild: songSaver remoteSongs=${remoteSongs.size}, songKeys=${grouped.keys}, metaKeys=${metaByKey.keys}"
        )
        for (s in remoteSongs) {
            Log.w("RemoteResurrect", "  song: serverId=${s.serverId} uri=${s.uri} path=${s.uri?.path}")
        }
        for ((k, m) in metaByKey) {
            Log.w("RemoteResurrect", "  meta: key=$k serverId=${m.serverId} path=${m.path} name=${m.name}")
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
                }
            ) {
                remoteFolders.add(Folder(meta.name, path, emptyList(), serverId = meta.serverId))
            }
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
        val rf = remoteFolders.find { it.serverId == serverId && normalizePath(it.path) == normalizedPath } ?: run {
            Log.w("RemoteResurrect", "unmount: folder NOT FOUND in remoteFolders! serverId=$serverId path=$folderPath norm=$normalizedPath")
            Log.w("RemoteResurrect", "unmount: current remoteFolders=${remoteFolders.map { it.serverId to it.path }}")
            return false
        }
        val urisToRemove = rf.songs.mapNotNull { it.uri?.toString() }
        Log.w("RemoteResurrect", "unmount: removing serverId=$serverId path=$folderPath, urisToRemove=${urisToRemove.size}, songSaver size before=${getSongSaverRaw().size}")
        RemoteMetadataScanner.cancelScanForUris(urisToRemove)
        RemoteRetryManager.clearRetriesForUris(urisToRemove)
        clearRemoteCachedArtifacts(urisToRemove)
        remoteFolders.removeAll { it.serverId == serverId && normalizePath(it.path) == normalizedPath }
        removeLegacyRemoteFolderMirror(serverId, normalizedPath)
        removeHiddenFolderPath(serverId, normalizedPath)
        val currentSongs = getSongSaverRaw()
        val beforeCount = currentSongs.size
        setSongSaverRaw(currentSongs.filter { it.uri?.toString() !in urisToRemove })
        Log.w("RemoteResurrect", "unmount: songSaver after=${getSongSaverRaw().size} (removed ${beforeCount - getSongSaverRaw().size}), remaining remote=${getSongSaverRaw().count { it.serverId != null }}")
        saveRemoteFoldersMeta()
        Log.w("RemoteResurrect", "unmount: meta after save=${loadRemoteFoldersMetaList().map { it.serverId to it.path }}")
        folderListVersion++
        bumpSongsVersion()
        return true
    }
}

internal fun MusicLibrary.unmountRemoteServerInternal(serverId: String): Int {
    synchronized(this) {
        val foldersToRemove = remoteFolders.filter { it.serverId == serverId }
        val currentSongs = getSongSaverRaw()
        val urisToRemove = currentSongs
            .filter { it.serverId == serverId }
            .mapNotNull { it.uri?.toString() }
            .toSet()
        if (foldersToRemove.isEmpty() && urisToRemove.isEmpty()) return 0

        RemoteMetadataScanner.cancelScanForServer(serverId)
        RemoteRetryManager.clearRetriesForServer(serverId)
        clearRemoteCachedArtifacts(urisToRemove)
        remoteFolders.removeAll { it.serverId == serverId }
        foldersToRemove.forEach { removeHiddenFolderPath(serverId, normalizePath(it.path)) }
        setFoldersRaw(
            folders.filterNot { folder ->
                folder.songs.any { it.serverId == serverId || it.uri?.toString() in urisToRemove }
            }
        )
        setSongSaverRaw(currentSongs.filter { it.serverId != serverId && it.uri?.toString() !in urisToRemove })
        saveRemoteFoldersMeta()
        folderListVersion++
        bumpSongsVersion()
        return foldersToRemove.size
    }
}

/**
 * 刷新所有已挂载的远程文件夹：重新 PROPFIND 列出文件，合并新增/删除。
 * 返回更新后的远程歌曲列表。新文件统一汇总后启动一次后台标签扫描。
 *
 * 用 Result 承载结果：成功时返回真实的远程歌曲（可能为空，代表远端无音频），
 * 失败时由调用方决定是否回退到已有歌曲，避免"empty 视同失败"造成的误清空。
 */
internal suspend fun MusicLibrary.refreshRemoteFolders(): Result<List<YosMediaItem>> = runCatching {
    // 每次刷新前从持久化数据重建，确保状态干净、去重
    rebuildRemoteFolders()
    val savedConfigs = loadRemoteServers()
    if (savedConfigs.isNullOrBlank()) return@runCatching getSongSaverRaw().filter { it.serverId != null }
    RemoteServerManager.loadConfigs(savedConfigs)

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
            RemoteServerManager.connect(serverId)
            val remoteFiles = RemoteServerManager.listAudioFilesOrThrow(serverId, path)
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
                val config = RemoteServerManager.getServer(serverId) ?: return@runCatching
                val newSongs = RemoteMetadataScanner.quickListAudioFiles(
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
            RemoteMetadataScanner.startBackgroundScan(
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

/** 将 RemoteFile 按所属服务器的协议类型转为远程 URI 字符串（webdav:// 或 smb://） */
private fun RemoteFile.toRemoteUri(serverId: String): String {
    val type = RemoteServerManager.getServer(serverId)?.type
        ?: ServerType.WEBDAV
    return RemoteUri.buildUri(serverId, path, type)
}
