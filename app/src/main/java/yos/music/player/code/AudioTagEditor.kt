package yos.music.player.code

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import com.kyant.taglib.AudioPropertiesReadStyle
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import java.io.File
import java.io.IOException

/**
 * 音乐元信息与内嵌歌词编辑的 TagLib 读写封装。
 *
 * 健壮性保证：
 * 1. Read-Modify-Write：以原文件完整 propertyMap 为基准增量合并，保留未触碰的 ReplayGain、ISRC、自定义标签等；
 * 2. 副本写入 + 回读校验 + 原子替换：先在同目录临时副本写入并回读验证文件完好，再替换原文件，防止写中断损坏音频；
 * 3. 兼容多格式别名键（DATE/YEAR、LYRICS/UNSYNCEDLYRICS、TRACKTOTAL/TOTALTRACKS 等），避免写入后出现新旧冲突。
 */
object AudioTagEditor {

    private val WRITABLE_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "mp4", "ogg", "opus", "wav", "aiff", "aif", "wma", "wv", "mpc"
    )

    /** 表单管理的标准键集合（含常见别名），用于区分「标准字段」和「高级原始标签」 */
    internal val STANDARD_KEYS = setOf(
        "TITLE", "ARTIST", "ALBUM", "ALBUMARTIST", "GENRE",
        "DATE", "YEAR",
        "TRACKNUMBER", "TRACKTOTAL", "TOTALTRACKS",
        "DISCNUMBER", "DISCTOTAL", "TOTALDISCS",
        "COMPOSER", "LYRICIST", "BPM", "LABEL", "ORGANIZATION",
        "COPYRIGHT", "COMMENT",
        "LYRICS", "UNSYNCEDLYRICS", "LYRIC"
    )

    data class EditableFields(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val genre: String? = null,
        val year: Int? = null,
        val trackNumber: Int? = null,
        val trackTotal: Int? = null,
        val discNumber: Int? = null,
        val discTotal: Int? = null,
        val composer: String? = null,
        val lyricist: String? = null,
        val bpm: Int? = null,
        val label: String? = null,
        val copyright: String? = null,
        val comment: String? = null,
        val lyrics: String? = null,
        /** 高级区管理的非标准原始标签（Key -> 多值列表） */
        val extraTags: Map<String, List<String>>? = null
    )

    sealed interface CoverAction {
        data object Keep : CoverAction
        data class Replace(val bytes: ByteArray, val mimeType: String = "image/jpeg") : CoverAction
        data object Clear : CoverAction
    }

    data class EmbeddedCoverInfo(
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int,
        val height: Int
    )

    data class TechnicalInfo(
        val format: String,
        val fileSizeBytes: Long,
        val bitrateKbps: Int,
        val sampleRateHz: Int,
        val channels: Int,
        val durationMs: Long
    )

    data class LoadedAudioMetadata(
        val fields: EditableFields,
        val rawProperties: Map<String, List<String>>,
        val cover: EmbeddedCoverInfo?,
        val technical: TechnicalInfo
    )

    fun isFormatWritable(fileNameOrPath: String): Boolean {
        val ext = fileNameOrPath.substringAfterLast('.', "").lowercase()
        return ext in WRITABLE_EXTENSIONS
    }

    /** 从真实本地音频文件读取全量标签、内嵌歌词、封面与技术参数 */
    fun readFullMetadata(file: File, displayNameForExt: String = file.name): LoadedAudioMetadata {
        val meta = withReadOnlyFd(file) { fd -> TagLib.getMetadata(fd, true) }
        val props = withReadOnlyFd(file) { fd -> TagLib.getAudioProperties(fd, AudioPropertiesReadStyle.Fast) }

        val rawMap = LinkedHashMap<String, List<String>>()
        meta?.propertyMap?.forEach { (k, v) ->
            if (k.isNotBlank()) rawMap[k] = v.toList()
        }

        fun firstOf(vararg keys: String): String? {
            for (k in keys) {
                val hit = rawMap.entries.firstOrNull { it.key.equals(k, ignoreCase = true) }
                    ?.value?.firstOrNull { it.isNotBlank() }
                if (hit != null) return hit
            }
            return null
        }

        fun parseSlashPair(raw: String?): Pair<Int?, Int?> {
            if (raw.isNullOrBlank()) return null to null
            val parts = raw.split('/')
            val first = parts.getOrNull(0)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            val second = parts.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            return first to second
        }

        val (trackNo, trackFromSlash) = parseSlashPair(firstOf("TRACKNUMBER"))
        val trackTotal = firstOf("TRACKTOTAL", "TOTALTRACKS")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: trackFromSlash
        val (discNo, discFromSlash) = parseSlashPair(firstOf("DISCNUMBER"))
        val discTotal = firstOf("DISCTOTAL", "TOTALDISCS")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: discFromSlash
        val year = firstOf("DATE", "YEAR")?.let { Regex("\\d{4}").find(it)?.value?.toIntOrNull() }
        val bpm = firstOf("BPM")?.trim()?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

        val extraTags = LinkedHashMap<String, List<String>>()
        rawMap.forEach { (k, v) ->
            if (k.uppercase() !in STANDARD_KEYS) {
                extraTags[k] = v
            }
        }

        val fields = EditableFields(
            title = firstOf("TITLE"),
            artist = firstOf("ARTIST"),
            album = firstOf("ALBUM"),
            albumArtist = firstOf("ALBUMARTIST"),
            genre = firstOf("GENRE"),
            year = year,
            trackNumber = trackNo,
            trackTotal = trackTotal,
            discNumber = discNo,
            discTotal = discTotal,
            composer = firstOf("COMPOSER"),
            lyricist = firstOf("LYRICIST"),
            bpm = bpm,
            label = firstOf("LABEL", "ORGANIZATION"),
            copyright = firstOf("COPYRIGHT"),
            comment = firstOf("COMMENT"),
            lyrics = firstOf("LYRICS", "UNSYNCEDLYRICS", "LYRIC"),
            extraTags = extraTags
        )

        val cover = meta?.pictures?.firstOrNull { it.data.isNotEmpty() }?.let { pic ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching { BitmapFactory.decodeByteArray(pic.data, 0, pic.data.size, opts) }
            EmbeddedCoverInfo(
                bytes = pic.data,
                mimeType = pic.mimeType.ifBlank { "image/jpeg" },
                width = opts.outWidth.coerceAtLeast(0),
                height = opts.outHeight.coerceAtLeast(0)
            )
        }

        val rawLength = props?.length?.toLong() ?: 0L
        val durationMs = if (rawLength in 1..10000) rawLength * 1000L else rawLength
        val ext = displayNameForExt.substringAfterLast('.', "").uppercase().ifBlank { "AUDIO" }
        val technical = TechnicalInfo(
            format = ext,
            fileSizeBytes = file.length(),
            bitrateKbps = AudioMetadataUtils.normalizeBitrateKbps(props?.bitrate) ?: 0,
            sampleRateHz = props?.sampleRate ?: 0,
            channels = props?.channels ?: 0,
            durationMs = durationMs
        )

        return LoadedAudioMetadata(
            fields = fields,
            rawProperties = rawMap,
            cover = cover,
            technical = technical
        )
    }

    /**
     * 纯函数：以原文件 [originalRaw] 为底，按 Read-Modify-Write 合并表单修改。
     * 未触碰的原有扩展标签（ReplayGain、MusicBrainz、ISRC 等）完整保留；
     * 表单清空的字段会显式移除（含常见别名键），避免旧值残留。
     */
    internal fun mergePropertyMap(
        originalRaw: Map<String, List<String>>,
        fields: EditableFields
    ): HashMap<String, Array<String>> {
        val merged = LinkedHashMap<String, List<String>>()
        originalRaw.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotEmpty()) merged[k] = v
        }

        fun removeIgnoreCase(vararg keys: String) {
            val lowerSet = keys.map { it.uppercase() }.toSet()
            merged.keys.removeAll { it.uppercase() in lowerSet }
        }

        fun setSingle(primaryKey: String, value: String?, vararg aliasesToClear: String) {
            removeIgnoreCase(primaryKey, *aliasesToClear)
            val trimmed = value?.trim()
            if (!trimmed.isNullOrEmpty()) {
                merged[primaryKey] = listOf(trimmed)
            }
        }

        setSingle("TITLE", fields.title)
        setSingle("ARTIST", fields.artist)
        setSingle("ALBUM", fields.album)
        setSingle("ALBUMARTIST", fields.albumArtist)
        setSingle("GENRE", fields.genre)
        setSingle("DATE", fields.year?.takeIf { it > 0 }?.toString(), "YEAR")
        setSingle("TRACKNUMBER", fields.trackNumber?.takeIf { it > 0 }?.toString())
        setSingle("TRACKTOTAL", fields.trackTotal?.takeIf { it > 0 }?.toString(), "TOTALTRACKS")
        setSingle("DISCNUMBER", fields.discNumber?.takeIf { it > 0 }?.toString())
        setSingle("DISCTOTAL", fields.discTotal?.takeIf { it > 0 }?.toString(), "TOTALDISCS")
        setSingle("COMPOSER", fields.composer)
        setSingle("LYRICIST", fields.lyricist)
        setSingle("BPM", fields.bpm?.takeIf { it > 0 }?.toString())
        setSingle("LABEL", fields.label, "ORGANIZATION")
        setSingle("COPYRIGHT", fields.copyright)
        setSingle("COMMENT", fields.comment)

        // 歌词保留原始换行与缩进，仅检查是否全空白
        removeIgnoreCase("LYRICS", "UNSYNCEDLYRICS", "LYRIC")
        if (!fields.lyrics.isNullOrBlank()) {
            merged["LYRICS"] = listOf(fields.lyrics)
        }

        // 若调用方显式传入了高级原始标签表，则以它为准同步所有非标准键（支持修改/新增/删除）
        if (fields.extraTags != null) {
            merged.keys.removeAll { it.uppercase() !in STANDARD_KEYS }
            fields.extraTags.forEach { (k, vals) ->
                val cleanKey = k.trim().uppercase()
                val cleanVals = vals.map { it.trim() }.filter { it.isNotEmpty() }
                if (cleanKey.isNotEmpty() && cleanKey !in STANDARD_KEYS && cleanVals.isNotEmpty()) {
                    merged[cleanKey] = cleanVals
                }
            }
        }

        val out = HashMap<String, Array<String>>(merged.size)
        merged.forEach { (k, v) -> out[k] = v.toTypedArray() }
        return out
    }

    private val LRC_TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:([.:])(\d{1,3}))?]""")

    /**
     * 纯函数：对 LRC 文本中的所有时间标签整体平移 [offsetMs] 毫秒（正数延后、负数提前，最小钳制为 0）。
     * 保留原始小数位格式（2 位厘秒 / 3 位毫秒 / 无小数），非时间标签（如 `[ti:xxx]`）原样不变。
     */
    internal fun shiftLrcTimestamps(text: String, offsetMs: Long): String {
        if (offsetMs == 0L || text.isEmpty()) return text
        return LRC_TIMESTAMP_REGEX.replace(text) { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            val sec = m.groupValues[2].toLongOrNull() ?: return@replace m.value
            val sep = m.groupValues[3]
            val fracRaw = m.groupValues[4]
            val fracMs = when (fracRaw.length) {
                0 -> 0L
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                else -> fracRaw.take(3).toLongOrNull() ?: 0L
            }
            val totalMs = ((min * 60_000L) + (sec * 1_000L) + fracMs + offsetMs).coerceAtLeast(0L)
            val newMin = totalMs / 60_000L
            val newSec = (totalMs % 60_000L) / 1_000L
            val remMs = totalMs % 1_000L
            val minStr = if (newMin < 100) "%02d".format(newMin) else newMin.toString()
            val secStr = "%02d".format(newSec)
            when (fracRaw.length) {
                0 -> "[$minStr:$secStr]"
                1 -> "[$minStr:$secStr$sep${remMs / 100L}]"
                2 -> "[$minStr:$secStr$sep${"%02d".format(remMs / 10L)}]"
                else -> "[$minStr:$secStr$sep${"%03d".format(remMs)}]"
            }
        }
    }

    /**
     * 安全写入：先复制到同目录临时副本 -> Read-Modify-Write 写入 -> 回读校验结构完好 -> 原子替换目标文件。
     * 任何一步失败都会清理副本且保持原文件完整不受损。
     */
    fun writeSafely(
        targetFile: File,
        originalRaw: Map<String, List<String>>,
        fields: EditableFields,
        coverAction: CoverAction = CoverAction.Keep
    ) {
        if (!targetFile.exists() || !targetFile.canRead()) {
            throw IOException("音频文件不存在或不可读: ${targetFile.name}")
        }
        val parent = targetFile.parentFile ?: throw IOException("无法定位文件所在目录")
        val ext = targetFile.extension.ifBlank { "tmp" }
        val staging = File(parent, ".${targetFile.nameWithoutExtension}_${System.nanoTime()}.tagedit.$ext")
        try {
            targetFile.copyTo(staging, overwrite = true)

            val mergedMap = mergePropertyMap(originalRaw, fields)
            val tagsOk = withWritableFd(staging) { fd -> TagLib.savePropertyMap(fd, mergedMap) } ?: false
            if (!tagsOk) throw IOException("写入音频标签失败（该格式可能不支持写入）")

            when (coverAction) {
                CoverAction.Keep -> Unit
                CoverAction.Clear -> {
                    val ok = withWritableFd(staging) { fd -> TagLib.savePictures(fd, emptyArray()) } ?: false
                    if (!ok) throw IOException("清除音频封面失败")
                }
                is CoverAction.Replace -> {
                    val picture = Picture(coverAction.bytes, "Cover", "Front Cover", coverAction.mimeType)
                    val ok = withWritableFd(staging) { fd -> TagLib.savePictures(fd, arrayOf(picture)) } ?: false
                    if (!ok) throw IOException("写入音频封面失败")
                }
            }

            // 写后回读校验：确认容器头部未被破坏且文件非空
            if (staging.length() <= 0L) throw IOException("校验失败：写入后文件为空")
            val verify = withReadOnlyFd(staging) { fd -> TagLib.getMetadata(fd, false) }
                ?: throw IOException("校验失败：写入后无法回读音频元数据，已放弃覆盖原文件")
            if (verify.propertyMap.isEmpty() && mergedMap.isNotEmpty()) {
                throw IOException("校验失败：标签未成功写入，已放弃覆盖原文件")
            }

            // 原子替换目标文件；部分 Android 存储卷不支持 renameTo，降级时先备份原文件，
            // 覆盖失败立即从备份还原，绝不把原音频截断成 0 字节
            if (!staging.renameTo(targetFile)) {
                val backup = File(parent, ".${targetFile.nameWithoutExtension}_${System.nanoTime()}.bak.$ext")
                targetFile.copyTo(backup, overwrite = true)
                try {
                    staging.inputStream().use { input ->
                        targetFile.outputStream().use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                    runCatching { backup.delete() }
                    runCatching { staging.delete() }
                } catch (copyErr: Throwable) {
                    runCatching {
                        backup.inputStream().use { input ->
                            targetFile.outputStream().use { output ->
                                input.copyTo(output)
                                output.fd.sync()
                            }
                        }
                    }
                    runCatching { backup.delete() }
                    throw copyErr
                }
            }
        } catch (t: Throwable) {
            runCatching { staging.delete() }
            throw t
        }
    }

    private inline fun <T> withReadOnlyFd(file: File, block: (Int) -> T): T? {
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                // detachFd() 后 fd 所有权已移交 TagLib 原生层，由 C++ FileStream 负责关闭，
                // 绝不在 catch 中重复 adoptFd().close()，避免触发 Android 10+ fdsan SIGABRT
                block(pfd.dup().detachFd())
            }
        }.getOrNull()
    }

    private inline fun <T> withWritableFd(file: File, block: (Int) -> T): T? {
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use { pfd ->
                block(pfd.dup().detachFd())
            }
        }.getOrNull()
    }
}
