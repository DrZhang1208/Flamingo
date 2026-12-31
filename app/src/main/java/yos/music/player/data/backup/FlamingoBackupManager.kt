package yos.music.player.data.backup

import android.net.Uri
import androidx.annotation.Keep
import yos.music.player.SharedGson
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayList
import yos.music.player.data.libraries.PlayListLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.ServerConfig
import java.io.File
import java.net.URLDecoder
import java.util.Locale

@Keep
data class BackupPreferences(
    val customTheme: String? = null,
    val fadePlay: Boolean? = null,
    val listenHistory: Boolean? = null,
    val replayGainMode: String? = null,
    val crossfadeDurationSec: Int? = null,
    val crossfadeDisableForAlbum: Boolean? = null,
    val lyricBlurEffect: Boolean? = null,
    val nowPlayingTranslation: Boolean? = null
)

@Keep
data class FlamingoBackupPayload(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val playlists: List<PlayList> = emptyList(),
    val favoriteUris: List<String> = emptyList(),
    val listenStats: ListenStatsLibrary.ListenStatsBackup? = null,
    /** Deliberately excludes server passwords (kept only in EncryptedSharedPreferences). */
    val remoteServers: List<ServerConfig> = emptyList(),
    val preferences: BackupPreferences? = null
)

data class RestoreSummary(
    val playlistsMerged: Int,
    val favoritesAdded: Int,
    val serversAdded: Int,
    val statsMerged: Int
)

data class M3uEntry(
    val location: String,
    val extInfTitle: String? = null
)

object FlamingoBackupManager {
    private val gson get() = SharedGson

    fun createBackupPayload(): FlamingoBackupPayload = FlamingoBackupPayload(
        version = 1,
        exportedAt = System.currentTimeMillis(),
        playlists = PlayListLibrary.playList.toList(),
        favoriteUris = FavPlayListLibrary.favPlayList.mapNotNull { it.uri?.toString() },
        listenStats = ListenStatsLibrary.exportBackup(),
        remoteServers = RemoteServerManager.getAllServers(),
        preferences = BackupPreferences(
            customTheme = SettingsLibrary.CustomTheme,
            fadePlay = SettingsLibrary.FadePlay,
            listenHistory = SettingsLibrary.ListenHistory,
            replayGainMode = SettingsLibrary.ReplayGainMode,
            crossfadeDurationSec = SettingsLibrary.CrossfadeDurationSec,
            crossfadeDisableForAlbum = SettingsLibrary.CrossfadeDisableForAlbum,
            lyricBlurEffect = SettingsLibrary.LyricBlurEffect,
            nowPlayingTranslation = SettingsLibrary.NowPlayingTranslation
        )
    )

    fun createBackupJson(): String = gson.toJson(createBackupPayload())

    fun parseBackupJson(json: String): FlamingoBackupPayload {
        val parsed = gson.fromJson(json, FlamingoBackupPayload::class.java)
            ?: throw IllegalArgumentException("备份文件格式无效")
        if (parsed.version <= 0) throw IllegalArgumentException("不支持的备份版本")
        return parsed
    }

    fun restoreFromJson(json: String): RestoreSummary {
        val payload = parseBackupJson(json)
        val playlistsMerged = PlayListLibrary.mergeImportedPlaylists(payload.playlists)
        val favUris = payload.favoriteUris.mapNotNull { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()
        }
        val favoritesAdded = FavPlayListLibrary.mergeFavorites(favUris, MusicLibrary.songs)
        val statsMerged = payload.listenStats?.let { ListenStatsLibrary.importBackup(it) } ?: 0

        var serversAdded = 0
        val existingIds = RemoteServerManager.getAllServers().map { it.id }.toHashSet()
        for (server in payload.remoteServers) {
            if (server.id in existingIds || server.host.isBlank()) continue
            val added = runCatching {
                RemoteServerManager.addServer(server, password = null)
                existingIds.add(server.id)
                true
            }.getOrDefault(false)
            if (added) serversAdded++
        }

        payload.preferences?.let { pref ->
            pref.customTheme?.let { SettingsLibrary.CustomTheme = it }
            pref.fadePlay?.let { SettingsLibrary.FadePlay = it }
            pref.listenHistory?.let { SettingsLibrary.ListenHistory = it }
            pref.replayGainMode?.let { SettingsLibrary.ReplayGainMode = it }
            pref.crossfadeDurationSec?.let { SettingsLibrary.CrossfadeDurationSec = it }
            pref.crossfadeDisableForAlbum?.let { SettingsLibrary.CrossfadeDisableForAlbum = it }
            pref.lyricBlurEffect?.let { SettingsLibrary.LyricBlurEffect = it }
            pref.nowPlayingTranslation?.let { SettingsLibrary.NowPlayingTranslation = it }
        }

        return RestoreSummary(
            playlistsMerged = playlistsMerged,
            favoritesAdded = favoritesAdded,
            serversAdded = serversAdded,
            statsMerged = statsMerged
        )
    }

    fun exportToWebDav(serverId: String, remotePath: String, cacheDir: File) {
        val cleanPath = if (remotePath.startsWith("/")) remotePath else "/$remotePath"
        val tempFile = File(cacheDir, "flamingo_backup_${System.currentTimeMillis()}.json")
        try {
            tempFile.writeText(createBackupJson(), Charsets.UTF_8)
            RemoteServerManager.uploadFile(serverId, cleanPath, tempFile)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    fun restoreFromWebDav(serverId: String, remotePath: String): RestoreSummary {
        val cleanPath = if (remotePath.startsWith("/")) remotePath else "/$remotePath"
        val json = RemoteServerManager.openFileStream(serverId, cleanPath).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        return restoreFromJson(json)
    }

    fun exportM3u8(playlistName: String, songs: List<YosMediaItem>): String = buildString {
        appendLine("#EXTM3U")
        if (playlistName.isNotBlank()) appendLine("#PLAYLIST:$playlistName")
        for (song in songs) {
            val seconds = (song.duration / 1000L).coerceAtLeast(0L)
            val artist = song.artistsName?.takeIf { it.isNotBlank() }
            val title = song.title?.takeIf { it.isNotBlank() } ?: defaultTitle
            val label = if (artist != null) "$artist - $title" else title
            appendLine("#EXTINF:$seconds,$label")
            val location = song.uri?.toString() ?: song.mediaId.orEmpty()
            if (location.isNotBlank()) appendLine(location)
        }
    }

    fun parseM3u8(content: String): List<M3uEntry> {
        val entries = ArrayList<M3uEntry>()
        var pendingTitle: String? = null
        val cleaned = content.removePrefix("\uFEFF")
        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingTitle = line.substringAfter(',', missingDelimiterValue = "").trim().ifEmpty { null }
                continue
            }
            if (line.startsWith("#")) continue
            entries.add(M3uEntry(location = line, extInfTitle = pendingTitle))
            pendingTitle = null
        }
        return entries
    }

    fun matchM3uEntries(entries: List<M3uEntry>, catalog: List<YosMediaItem>): List<YosMediaItem> {
        if (entries.isEmpty() || catalog.isEmpty()) return emptyList()
        val byUri = HashMap<String, YosMediaItem>(catalog.size)
        val byPath = HashMap<String, YosMediaItem>(catalog.size)
        val byFileName = HashMap<String, YosMediaItem>(catalog.size)
        val byArtistTitle = HashMap<String, YosMediaItem>(catalog.size)
        val byTitle = HashMap<String, YosMediaItem>(catalog.size)

        for (song in catalog) {
            val uriStr = song.uri?.toString()
            if (!uriStr.isNullOrBlank()) {
                byUri.putIfMissing(uriStr, song)
                val decoded = decodeSafe(uriStr)
                byUri.putIfMissing(decoded, song)
                val fileName = decoded.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.ROOT)
                if (fileName.isNotBlank()) byFileName.putIfMissing(fileName, song)
            }
            val path = song.uri?.path
            if (!path.isNullOrBlank()) {
                byPath.putIfMissing(path, song)
                val fileName = decodeSafe(path).substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.ROOT)
                if (fileName.isNotBlank()) byFileName.putIfMissing(fileName, song)
            }
            val titleKey = normalizeMatchText(song.title)
            val artistKey = normalizeMatchText(song.artistsName)
            if (titleKey.isNotEmpty()) {
                byTitle.putIfMissing(titleKey, song)
                if (artistKey.isNotEmpty()) byArtistTitle.putIfMissing("$artistKey|$titleKey", song)
            }
        }

        val matched = ArrayList<YosMediaItem>()
        val seenUris = HashSet<String>()
        for (entry in entries) {
            val decodedLoc = decodeSafe(entry.location)
            val fileName = decodedLoc.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.ROOT)
            val found = byUri[entry.location]
                ?: byUri[decodedLoc]
                ?: byPath[decodedLoc]
                ?: fileName.takeIf { it.isNotBlank() }?.let { byFileName[it] }
                ?: matchByExtInf(entry.extInfTitle, byArtistTitle, byTitle)
            if (found != null) {
                val dedupeKey = found.uri?.toString() ?: found.mediaId ?: found.title.orEmpty()
                if (seenUris.add(dedupeKey)) matched.add(found)
            }
        }
        return matched
    }

    private fun matchByExtInf(
        extInf: String?,
        byArtistTitle: Map<String, YosMediaItem>,
        byTitle: Map<String, YosMediaItem>
    ): YosMediaItem? {
        val raw = extInf?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (" - " in raw) {
            val artist = normalizeMatchText(raw.substringBefore(" - "))
            val title = normalizeMatchText(raw.substringAfter(" - "))
            if (artist.isNotEmpty() && title.isNotEmpty()) {
                byArtistTitle["$artist|$title"]?.let { return it }
            }
            if (title.isNotEmpty()) return byTitle[title]
        }
        return byTitle[normalizeMatchText(raw)]
    }

    private fun normalizeMatchText(value: String?): String =
        value?.trim()?.lowercase(Locale.ROOT).orEmpty()

    private fun <K, V> MutableMap<K, V>.putIfMissing(key: K, value: V) {
        if (key !in this) this[key] = value
    }

    private fun decodeSafe(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
