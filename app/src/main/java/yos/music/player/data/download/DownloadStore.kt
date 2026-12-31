package yos.music.player.data.download

import com.google.gson.reflect.TypeToken
import com.tencent.mmkv.MMKV
import yos.music.player.SharedGson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.ConcurrentHashMap

interface DownloadKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class MmkvDownloadKeyValueStore(mmkvId: String = MMKV_ID) : DownloadKeyValueStore {
    private val mmkv by lazy { MMKV.mmkvWithID(mmkvId) }

    override fun getString(key: String): String? = mmkv.decodeString(key)

    override fun putString(key: String, value: String) {
        mmkv.encode(key, value)
    }

    override fun remove(key: String) {
        mmkv.removeValueForKey(key)
    }

    companion object {
        const val MMKV_ID = "offline_downloads"
    }
}

class InMemoryDownloadKeyValueStore : DownloadKeyValueStore {
    private val map = ConcurrentHashMap<String, String>()

    override fun getString(key: String): String? = map[key]

    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

internal fun DownloadStatus.queueSortRank(): Int = when (this) {
    DownloadStatus.DOWNLOADING -> 0
    DownloadStatus.QUEUED -> 1
    DownloadStatus.PAUSED -> 2
    DownloadStatus.FAILED -> 3
    DownloadStatus.COMPLETED -> 4
}

// Both views share a flat immutable patch of downloading rows, not a chain of snapshots.
// A structural change builds fresh bases. Keeping equality local avoids StateFlow scanning
// the whole library when the active URI happens to be the last record.
private class RecordSnapshot(
    private val base: Map<String, DownloadRecord>,
    private val progress: Map<String, DownloadRecord>
) : AbstractMap<String, DownloadRecord>() {
    override val size get() = base.size
    override fun get(key: String) = progress[key] ?: base[key]
    override fun containsKey(key: String) = base.containsKey(key)
    override val keys get() = base.keys
    override val entries: Set<Map.Entry<String, DownloadRecord>>
        get() = if (progress.isEmpty()) base.entries else object : AbstractSet<Map.Entry<String, DownloadRecord>>() {
            override val size get() = base.size
            override fun iterator() = base.entries.asSequence().map { entry ->
                progress[entry.key]?.let { java.util.AbstractMap.SimpleImmutableEntry(entry.key, it) } ?: entry
            }.iterator()
        }

    override fun equals(other: Any?): Boolean =
        if (other is RecordSnapshot && base === other.base) progress == other.progress
        else super.equals(other)

    override fun hashCode() = super.hashCode()
}

private class PendingSnapshot(
    private val base: List<DownloadRecord>,
    private val progress: Map<String, DownloadRecord>
) : AbstractList<DownloadRecord>(), RandomAccess {
    override val size get() = base.size
    override fun get(index: Int): DownloadRecord {
        val row = base[index]
        return progress[row.uri] ?: row
    }

    override fun equals(other: Any?): Boolean =
        if (other is PendingSnapshot && base === other.base) progress == other.progress
        else super.equals(other)

    override fun hashCode() = super.hashCode()
}

class DownloadRepository(
    private val kv: DownloadKeyValueStore,
    val rootDir: File
) {
    val audioDir: File = File(rootDir, "audio")
    val coversDir: File = File(rootDir, "covers")
    val lyricsDir: File = File(rootDir, "lyrics")

    private val lock = Any()
    private val gson get() = SharedGson
    private val listType = object : TypeToken<List<DownloadRecord>>() {}.type
    private val recordsMap = LinkedHashMap<String, DownloadRecord>()
    private val completedFiles = ConcurrentHashMap<String, File>()

    private val _records = MutableStateFlow<Map<String, DownloadRecord>>(emptyMap())
    val records: StateFlow<Map<String, DownloadRecord>> = _records.asStateFlow()

    private var baseRecords: Map<String, DownloadRecord> = emptyMap()
    private var basePending: List<DownloadRecord> = emptyList()
    private var progress: Map<String, DownloadRecord> = emptyMap()
    private val _pendingTasks = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val pendingTasks: StateFlow<List<DownloadRecord>> = _pendingTasks.asStateFlow()

    private val _completedUris = MutableStateFlow<Set<String>>(emptySet())
    val completedUris: StateFlow<Set<String>> = _completedUris.asStateFlow()

    private val _summary = MutableStateFlow(DownloadSummary())
    val summary: StateFlow<DownloadSummary> = _summary.asStateFlow()

    fun ensureDirs() {
        audioDir.mkdirs()
        coversDir.mkdirs()
        lyricsDir.mkdirs()
    }

    fun reconcileOnStartup() {
        ensureDirs()
        val raw = kv.getString(RECORDS_KEY)
        val loaded: List<DownloadRecord> = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { gson.fromJson<List<DownloadRecord>>(raw, listType) }
                .getOrNull()
                .orEmpty()
        }

        var changed = false
        synchronized(lock) {
            recordsMap.clear()
            completedFiles.clear()
            for (record in loaded) {
                val reconciled = when (record.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        changed = true
                        record.copy(
                            status = DownloadStatus.PAUSED,
                            downloadedBytes = 0L,
                            errorMessage = null
                        )
                    }
                    DownloadStatus.COMPLETED -> {
                        val audioFile = record.localAudioPath?.let { File(it) }
                        if (audioFile != null && audioFile.isFile && audioFile.length() > 0L) {
                            completedFiles[record.uri] = audioFile
                            if (record.totalBytes != audioFile.length()) {
                                changed = true
                                record.copy(
                                    totalBytes = audioFile.length(),
                                    downloadedBytes = audioFile.length()
                                )
                            } else {
                                record
                            }
                        } else {
                            changed = true
                            record.copy(
                                status = DownloadStatus.FAILED,
                                localAudioPath = null,
                                downloadedBytes = 0L,
                                errorMessage = MISSING_FILE_ERROR
                            )
                        }
                    }
                    else -> record
                }
                recordsMap[reconciled.uri] = reconciled
            }
            if (changed) {
                persistLocked()
            }
            publishLocked(emitCompleted = true, emitSummary = true)
        }

        // Remove orphaned .part files left by abrupt process kill.
        audioDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".part")) {
                runCatching { file.delete() }
            }
        }
    }

    fun getRecord(uri: String?): DownloadRecord? {
        if (uri.isNullOrBlank()) return null
        return synchronized(lock) { recordsMap[uri] }
    }

    fun getAllRecords(): List<DownloadRecord> = synchronized(lock) {
        recordsMap.values.toList()
    }

    fun getCompletedFile(uri: String?): File? {
        if (uri.isNullOrBlank()) return null
        val file = completedFiles[uri] ?: return null
        return if (file.isFile && file.length() > 0L) file else null
    }

    fun isDownloaded(uri: String?): Boolean = getCompletedFile(uri) != null

    internal fun updateIfCurrent(
        expected: DownloadRecord,
        updated: DownloadRecord,
        persist: Boolean
    ): Boolean = synchronized(lock) {
        require(expected.uri == updated.uri)
        if (recordsMap[expected.uri] !== expected) return@synchronized false
        upsert(updated, persist)
        true
    }

    private fun staysInPosition(old: DownloadRecord, record: DownloadRecord): Boolean {
        if (record.status != DownloadStatus.DOWNLOADING || old.createdAtMs != record.createdAtMs) return false
        if (old.status == DownloadStatus.DOWNLOADING) return true
        if (old.status != DownloadStatus.QUEUED) return false
        // Only the queue head can become active in place. Re-sort ties to keep insertion order.
        for (row in _pendingTasks.value) {
            if (row.status != DownloadStatus.DOWNLOADING) return row.uri == record.uri
            if (row.createdAtMs >= record.createdAtMs) return false
        }
        return false
    }

    fun upsert(record: DownloadRecord, persist: Boolean = true) {
        synchronized(lock) {
            val prev = recordsMap[record.uri]
            if (!persist && prev != null && staysInPosition(prev, record)) {
                if (prev == record) return
                recordsMap[record.uri] = record
                progress = if (record == baseRecords[record.uri]) progress - record.uri
                    else progress + (record.uri to record)
                _records.value = RecordSnapshot(baseRecords, progress)
                _pendingTasks.value = PendingSnapshot(basePending, progress)
                return
            }
            recordsMap[record.uri] = record
            val prevCompleted = prev?.isCompleted == true
            val nextCompleted = updateCompletedFile(record)
            if (persist) {
                persistLocked()
            }
            val completedChanged = prevCompleted != nextCompleted ||
                (nextCompleted && prev?.localAudioPath != record.localAudioPath)
            val summaryChanged = prev?.status != record.status || prevCompleted != nextCompleted ||
                (nextCompleted && prev.totalBytes != record.totalBytes)
            publishLocked(emitCompleted = completedChanged, emitSummary = summaryChanged)
        }
    }

    fun upsertAll(records: List<DownloadRecord>, persist: Boolean = true) {
        if (records.isEmpty()) return
        synchronized(lock) {
            var completedChanged = false
            var summaryChanged = false
            for (record in records) {
                val prev = recordsMap[record.uri]
                recordsMap[record.uri] = record
                val prevCompleted = prev?.isCompleted == true
                val nextCompleted = updateCompletedFile(record)
                if (prevCompleted != nextCompleted || (nextCompleted && prev?.localAudioPath != record.localAudioPath)) {
                    completedChanged = true
                }
                if (prev?.status != record.status || prevCompleted != nextCompleted ||
                    (nextCompleted && prev.totalBytes != record.totalBytes)
                ) {
                    summaryChanged = true
                }
            }
            if (persist) {
                persistLocked()
            }
            publishLocked(emitCompleted = completedChanged, emitSummary = summaryChanged)
        }
    }

    private fun updateCompletedFile(record: DownloadRecord): Boolean {
        if (record.isCompleted) {
            completedFiles[record.uri] = File(requireNotNull(record.localAudioPath))
            return true
        }
        completedFiles.remove(record.uri)
        return false
    }

    fun remove(uri: String): DownloadRecord? {
        return synchronized(lock) {
            val removed = recordsMap.remove(uri) ?: return@synchronized null
            completedFiles.remove(uri)
            persistLocked()
            publishLocked(emitCompleted = true, emitSummary = true)
            removed
        }
    }

    fun removeAll(uris: Collection<String>): List<DownloadRecord> {
        if (uris.isEmpty()) return emptyList()
        return synchronized(lock) {
            val removed = ArrayList<DownloadRecord>(uris.size)
            for (uri in uris) {
                val item = recordsMap.remove(uri)
                if (item != null) {
                    completedFiles.remove(uri)
                    removed.add(item)
                }
            }
            if (removed.isNotEmpty()) {
                persistLocked()
                publishLocked(emitCompleted = true, emitSummary = true)
            }
            removed
        }
    }

    fun clearAll(): List<DownloadRecord> {
        return synchronized(lock) {
            val all = recordsMap.values.toList()
            recordsMap.clear()
            completedFiles.clear()
            kv.remove(RECORDS_KEY)
            publishLocked(emitCompleted = true, emitSummary = true)
            all
        }
    }

    fun audioFileFor(record: DownloadRecord): File = File(audioDir, record.fileName)

    fun partFileFor(record: DownloadRecord): File = File(audioDir, DownloadFileNaming.partFileName(record.fileName))

    fun deleteAssetFiles(record: DownloadRecord) {
        runCatching { audioFileFor(record).delete() }
        runCatching { partFileFor(record).delete() }
        record.localAudioPath?.let { path -> runCatching { File(path).delete() } }
        record.localCoverPath?.let { path -> runCatching { File(path).delete() } }
        record.localSidecarLyricPath?.let { path -> runCatching { File(path).delete() } }
        record.localTranslationLyricPath?.let { path -> runCatching { File(path).delete() } }
    }

    fun computeTotalDiskBytes(): Long {
        if (!rootDir.exists()) return 0L
        var total = 0L
        rootDir.walkTopDown().forEach { file ->
            if (file.isFile && !file.name.endsWith(".part")) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun persistLocked() {
        runCatching {
            kv.putString(RECORDS_KEY, gson.toJson(recordsMap.values, listType))
        }
    }

    private fun publishLocked(emitCompleted: Boolean, emitSummary: Boolean) {
        baseRecords = recordsMap.toMap()
        basePending = recordsMap.values.filterNotTo(ArrayList()) { it.isCompleted }.apply {
            sortWith(pendingOrder)
        }
        progress = emptyMap()
        _records.value = RecordSnapshot(baseRecords, progress)
        _pendingTasks.value = PendingSnapshot(basePending, progress)
        if (emitCompleted) {
            _completedUris.value = completedFiles.keys.toSet()
        }
        if (emitSummary) {
            _summary.value = computeDownloadSummary(recordsMap.values)
        }
    }

    companion object {
        const val RECORDS_KEY = "records_v1"
        private val pendingOrder = Comparator<DownloadRecord> { a, b ->
            val rank = a.status.queueSortRank().compareTo(b.status.queueSortRank())
            if (rank != 0) rank else a.createdAtMs.compareTo(b.createdAtMs)
        }
    }
}
