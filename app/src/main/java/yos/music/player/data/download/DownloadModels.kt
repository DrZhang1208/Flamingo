package yos.music.player.data.download

import java.security.MessageDigest

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

data class DownloadRecord(
    val uri: String,
    val serverId: String,
    val remotePath: String,
    val title: String,
    val artists: String? = null,
    val album: String? = null,
    val albumArtists: String? = null,
    val genre: String? = null,
    val composer: String? = null,
    val duration: Long = 0L,
    val releaseYear: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val mimeType: String? = null,
    val fileName: String,
    val localAudioPath: String? = null,
    val localCoverPath: String? = null,
    val localSidecarLyricPath: String? = null,
    val localTranslationLyricPath: String? = null,
    val coverThumbUri: String? = null,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val createdAtMs: Long = 0L,
    val completedAtMs: Long = 0L,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null
) {
    val progressFraction: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            totalBytes > 0L -> (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }

    val isActive: Boolean
        get() = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING

    val isCompleted: Boolean
        get() = status == DownloadStatus.COMPLETED && !localAudioPath.isNullOrBlank()
}

data class DownloadSummary(
    val completedCount: Int = 0,
    val activeCount: Int = 0,
    val pausedCount: Int = 0,
    val failedCount: Int = 0,
    val totalDownloadedBytes: Long = 0L
)

data class DownloadRequestItem(
    val uri: String,
    val serverId: String,
    val remotePath: String,
    val title: String,
    val artists: String? = null,
    val album: String? = null,
    val albumArtists: String? = null,
    val genre: String? = null,
    val composer: String? = null,
    val duration: Long = 0L,
    val releaseYear: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val mimeType: String? = null,
    val fileSize: Long = 0L,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val coverThumbUri: String? = null
)

enum class EnqueueOutcome {
    ENQUEUED,
    PAUSED_FOR_WIFI,
    ALREADY_DOWNLOADED,
    ALREADY_QUEUED,
    SKIPPED_LOCAL
}

data class BatchEnqueueResult(
    val enqueuedCount: Int,
    val alreadyDownloadedCount: Int,
    val alreadyQueuedCount: Int,
    val skippedLocalCount: Int,
    val pausedForWifiOnly: Boolean
)

data class HydratedOfflineAssets(
    val localCoverPath: String? = null,
    val localSidecarLyricPath: String? = null,
    val localTranslationLyricPath: String? = null,
    val title: String? = null,
    val artists: String? = null,
    val album: String? = null,
    val albumArtists: String? = null,
    val genre: String? = null,
    val composer: String? = null,
    val releaseYear: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val duration: Long? = null,
    val bitrate: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val coverThumbUri: String? = null
)

internal const val WIFI_WAIT_REASON = "等待 Wi-Fi 网络"
internal const val MISSING_FILE_ERROR = "本地文件已丢失，请重新下载"

object DownloadFileNaming {
    fun fileKeyForUri(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(24)
        for (i in 0 until 12) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX_CHARS[b ushr 4])
            sb.append(HEX_CHARS[b and 0x0F])
        }
        return sb.toString()
    }

    fun extensionFrom(remotePath: String, mimeType: String?): String {
        val fromPath = remotePath
            .substringAfterLast('/', remotePath)
            .substringAfterLast('.', "")
            .lowercase()
            .filter { it.isLetterOrDigit() }
        if (fromPath.isNotEmpty() && fromPath.length <= 8) return fromPath

        val fromMime = mimeType
            ?.substringAfterLast('/', "")
            ?.substringBefore(';')
            ?.lowercase()
            ?.let { mappedMimeExtension(it) }
            ?.filter { it.isLetterOrDigit() }
        if (!fromMime.isNullOrEmpty() && fromMime.length <= 8) return fromMime

        return "audio"
    }

    private fun mappedMimeExtension(subtype: String): String = when (subtype) {
        "mpeg", "mp3" -> "mp3"
        "mp4", "x-m4a", "aac" -> "m4a"
        "x-flac", "flac" -> "flac"
        "x-wav", "wav", "wave" -> "wav"
        "vorbis", "ogg" -> "ogg"
        "opus" -> "opus"
        "x-ape", "ape" -> "ape"
        "x-aiff", "aiff" -> "aiff"
        "x-ms-wma", "wma" -> "wma"
        else -> subtype
    }

    fun audioFileName(uri: String, remotePath: String, mimeType: String?): String =
        "${fileKeyForUri(uri)}.${extensionFrom(remotePath, mimeType)}"

    fun partFileName(audioFileName: String): String = "$audioFileName.part"

    fun coverFileName(uri: String): String = "${fileKeyForUri(uri)}.jpg"

    fun sidecarLyricFileName(uri: String): String = "${fileKeyForUri(uri)}.lrc"

    fun translationLyricFileName(uri: String): String = "${fileKeyForUri(uri)}.trans.lrc"

    private const val HEX_CHARS = "0123456789abcdef"
}

fun computeDownloadSummary(records: Collection<DownloadRecord>): DownloadSummary {
    var completed = 0
    var active = 0
    var paused = 0
    var failed = 0
    var bytes = 0L
    for (record in records) {
        when (record.status) {
            DownloadStatus.COMPLETED -> {
                if (!record.localAudioPath.isNullOrBlank()) {
                    completed++
                    bytes += record.totalBytes.coerceAtLeast(0L)
                }
            }
            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> active++
            DownloadStatus.PAUSED -> paused++
            DownloadStatus.FAILED -> failed++
        }
    }
    return DownloadSummary(
        completedCount = completed,
        activeCount = active,
        pausedCount = paused,
        failedCount = failed,
        totalDownloadedBytes = bytes
    )
}
