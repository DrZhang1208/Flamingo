package yos.music.player.data.libraries

import com.funny.data_saver.core.DataSaverConfig
import com.google.gson.Gson
import com.tencent.mmkv.MMKV
import java.util.UUID

internal interface CatalogStorage {
    fun readSongs(): String?
    fun writeSongs(value: String): Boolean
    fun editKeys(): Array<String>
    fun readEdit(key: String): String?
    fun writeEdit(key: String, value: String): Boolean
    fun clearEdits()
}

// Same store and key as SongListSaver. Keep write-heavy edits in a separate file
// so MMKV compaction does not copy the entire catalog on every few small writes.
internal class MmkvCatalogStorage(
    private val songs: MMKV = MMKV.mmkvWithID("yos_data_song_list"),
    private val edits: MMKV = MMKV.mmkvWithID("yos_song_metadata_v1")
) : CatalogStorage {
    override fun readSongs(): String? = songs.decodeString("songs") ?: if (songs.contains("songs")) "" else null
    override fun writeSongs(value: String) = songs.encode("songs", value)
    override fun editKeys() = edits.allKeys() ?: emptyArray()
    override fun readEdit(key: String) = edits.decodeString(key)
    override fun writeEdit(key: String, value: String) = edits.encode(key, value)
    override fun clearEdits() {
        songs.sync()
        edits.clearAll()
    }
}

/**
 * Called under MusicLibrary's writer lock. Structural changes replace the original
 * DataSaver list. A generation lives inside its first JSON object, ignored by older
 * Gson readers. A crash after replacement but before cleanup cannot replay records
 * onto a rescan or a removed and re-added URI.
 */
internal class SongCatalogStore(private val disk: CatalogStorage, private val gson: Gson) {
    private var generation: String? = null
    private var batch = 0
    private var units = 0
    private var hasEdits = false
    var readable = true
        private set
    private var retryMetadata = false
    private class Change(val index: Int = -1, val song: YosMediaItem? = null)

    // Legacy DataSaver wrote raw separators inside titles, paths and other strings.
    // Split only between objects. Consume each row immediately to avoid holding both
    // a catalog-sized substring and a list of every serialized row during startup.
    private fun decodeSongs(value: String): List<YosMediaItem>? {
        if (value == "[]") return emptyList()
        if (value.isEmpty() || value.first() != '[' || value.last() != ']') return null
        val separator = DataSaverConfig.LIST_SEPARATOR
        val songs = ArrayList<YosMediaItem>()
        var quoted = false
        var start = 1
        var pos = start
        while (pos <= value.lastIndex) {
            val char = value[pos]
            when {
                quoted && char == '\\' -> pos++
                char == '"' -> quoted = !quoted
                !quoted && (pos == value.lastIndex ||
                    (char == separator[0] && value.startsWith(separator, pos))) -> {
                    val song = gson.fromJson(value.substring(start, pos), YosMediaItem::class.java)
                        ?: return null
                    songs.add(song)
                    start = pos + separator.length
                    pos = start - 1
                }
            }
            pos++
        }
        return songs.takeUnless { quoted }
    }

    fun load(): List<YosMediaItem> {
        // Preserve the only copy of a damaged catalog during an automatic scan.
        readable = false
        return try {
            readCatalog()?.also { readable = true } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readCatalog(): List<YosMediaItem>? {
        generation = null
        batch = 0
        units = 0
        retryMetadata = false
        val keys = disk.editKeys()
        hasEdits = keys.isNotEmpty()
        val value = disk.readSongs() ?: return if (hasEdits) null else emptyList()
        val base = decodeSongs(value) ?: return null
        if (!value.startsWith(PREFIX)) return base
        val end = value.indexOf('"', PREFIX.length)
        if (end != PREFIX.length + 36) return base
        val id = value.substring(PREFIX.length, end)
        generation = id
        if (keys.isEmpty()) return base

        val order = keys.mapNotNull { key ->
            if (key.startsWith("$id:")) key.substringAfter(':').toIntOrNull() else null
        }.filter { it in 1..MAX_BATCHES }.sorted()
        if (order.isEmpty()) {
            // A prior process replaced the snapshot and exited before cleanup.
            clearStaleEdits()
            return base
        }
        val rows = base.toMutableList()
        for (number in order) {
            batch = number
            val raw = disk.readEdit("$id:$number") ?: continue
            units += raw.length
            if (units > MAX_UNITS) break
            val changes = runCatching { gson.fromJson(raw, Array<Change?>::class.java) }.getOrNull() ?: continue
            for (change in changes) {
                val song = change?.song ?: continue
                val old = rows.getOrNull(change.index) ?: continue
                if (old.uri == song.uri && (old.uri != null || old.mediaId == song.mediaId)) {
                    rows[change.index] = song
                }
            }
        }
        return rows
    }

    private fun clearStaleEdits() {
        // Cleanup is best-effort. The generation already invalidates the old edits.
        if (!hasEdits) return
        try {
            disk.clearEdits()
            hasEdits = false
        } catch (_: Exception) {
            // Retry on the next successful replacement.
        }
    }

    fun replaceIfChanged(previous: List<YosMediaItem>, rows: List<YosMediaItem>): List<YosMediaItem>? {
        if (!readable) return null
        if (rows == previous) return previous.takeIf { !retryMetadata || replace(previous) }
        return rows.takeIf { replace(rows) }
    }

    fun replace(rows: List<YosMediaItem>): Boolean {
        if (!readable) return false
        return try {
            writeSnapshot(rows)
        } catch (_: Exception) {
            generation = null
            false
        }
    }

    private fun writeSnapshot(rows: List<YosMediaItem>): Boolean {
        val id = if (rows.size >= MIN_SONGS) UUID.randomUUID().toString() else null
        // Use the registered SongListSaver format. Avoid allocating a second
        // catalog-sized String just to add the generation field.
        val separator = DataSaverConfig.LIST_SEPARATOR
        val escaped = separator.map { "\\u%04x".format(it.code) }.joinToString("")
        val serialized = buildString {
            append('[')
            rows.forEachIndexed { index, song ->
                if (index > 0) append(separator)
                val raw = gson.toJson(song)
                // The legacy decoder splits before JSON parsing, including inside song names.
                val json = if (separator in raw) raw.replace(separator, escaped) else raw
                if (index == 0 && id != null) {
                    append(PREFIX, 1, PREFIX.length).append(id).append("\",").append(json, 1, json.length)
                } else append(json)
            }
            append(']')
        }
        if (!disk.writeSongs(serialized)) {
            generation = null // Retry a full snapshot before any subsequent edits.
            return false
        }
        generation = id
        batch = 0
        units = 0
        retryMetadata = false
        clearStaleEdits()
        return true
    }

    fun update(rows: List<YosMediaItem>, positions: Set<Int>): Boolean {
        if (!readable) return false
        if (retryMetadata) return replace(rows)
        if (positions.isEmpty()) return true
        val saved = try {
            appendOrReplace(rows, positions)
        } catch (_: Exception) {
            replace(rows)
        }
        retryMetadata = !saved
        return saved
    }

    private fun appendOrReplace(rows: List<YosMediaItem>, positions: Set<Int>): Boolean {
        val id = generation
        if (id == null || batch >= MAX_BATCHES || positions.size > MAX_BATCH_ROWS) return replace(rows)
        val payload = gson.toJson(positions.map { Change(it, rows[it]) })
        if (units + payload.length > MAX_UNITS) return replace(rows)
        if (!disk.writeEdit("$id:${batch + 1}", payload)) return replace(rows)
        hasEdits = true
        batch++
        units += payload.length
        return true
    }

    private companion object {
        const val PREFIX = "[{\"_catalog_v1\":\""
        const val MIN_SONGS = 4096
        const val MAX_BATCHES = 256
        const val MAX_BATCH_ROWS = 128
        const val MAX_UNITS = 2 * 1024 * 1024
    }
}
