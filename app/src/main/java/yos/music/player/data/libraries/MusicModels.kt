package yos.music.player.data.libraries

import android.net.Uri
import android.os.Parcelable
import androidx.compose.runtime.Stable
import kotlinx.parcelize.Parcelize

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
    val repeatMode: Int,
    // null for sessions saved before the per-play counter was persisted.
    val playCounted: Boolean? = null,
    // A one-song queue need not be a wander session. Old saves lack both fields.
    val wanderMode: Boolean? = null,
    val queueIndex: Int? = null
) : Parcelable

@Parcelize
@Stable
data class Folder(
    val name: String,
    val path: String,
    val songs: List<YosMediaItem>,
    val source: String? = null,
    val serverId: String? = null
) : Parcelable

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

fun List<YosMediaItem>.toUriStrings() = mapNotNull { it.uri?.toString() }

val YosMediaItem.artistsList: List<String>?
    get() = this.artists?.toMultipleArtists()

val YosMediaItem.artistsName: String?
    get() = artists?.displayArtists()
