package yos.music.player.code.utils.lrc

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.AudioMetadataUtils
import java.io.File
import yos.music.player.code.utils.player.optionalPlaybackTask

/** 选中的歌词：主文本 + 可选的独立翻译文件内容 + 来源 */
internal data class LyricSelection(
    val text: String,
    val translation: String?,
    val source: LyricSource
)

/**
 * The sole local-file lyric acquisition job. A track change cancels the previous
 * read, then resolves the APK source order before handing one immutable document
 * to [LyricsController].
 */
class LocalLyricsLoader(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var loadJob: Job? = null
    private var prefetchJob: Job? = null

    fun load(
        trackKey: String,
        audioPath: String,
        durationMs: Long,
        currentPositionMs: Int
    ) {
        loadJob?.cancel()
        LyricsController.activateTrack(trackKey, currentPositionMs, durationMs)
        loadJob = scope.launch(Dispatchers.IO) {
            try {
                val reportFailure: (Exception) -> Unit = {
                    android.util.Log.w("LocalLyricsLoader", "可选歌词读取失败，继续播放", it)
                }
                val selected = selectLyricSource(trackKey, audioPath, reportFailure)
                if (selected != null) {
                    withContext(Dispatchers.Main.immediate) {
                        val submitted = LyricsController.submitRawLyricsAsync(
                            trackKey = trackKey,
                            rawLyrics = selected.text,
                            currentPositionMs = currentPositionMs,
                            source = selected.source,
                            durationMs = durationMs,
                            translationText = selected.translation
                        )
                        if (submitted == null) {
                            LyricsController.submitNone(trackKey, currentPositionMs)
                        }
                    }
                } else {
                    // 无任何歌词源也要结束 loading，否则依赖歌词 settle 的 UI 会一直等待
                    withContext(Dispatchers.Main.immediate) {
                        LyricsController.submitNone(trackKey, currentPositionMs)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("LocalLyricsLoader", "歌词加载异常，已隔离防止崩溃", e)
                withContext(Dispatchers.Main.immediate) {
                    LyricsController.submitNone(trackKey, currentPositionMs)
                }
            }
        }
    }

    /**
     * Warm the lyric cache for the next queue item so a switch renders lyrics
     * from memory. Single-flight: only the newest prefetch request runs.
     */
    fun prefetchNext(trackKey: String, audioPath: String, durationMs: Long) {
        if (LyricsController.isCached(trackKey)) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            try {
                if (LyricsController.isCached(trackKey)) return@launch
                val selected = selectLyricSource(
                    trackKey,
                    audioPath,
                    { android.util.Log.w("LocalLyricsLoader", "预取歌词失败，忽略", it) }
                ) ?: return@launch
                LyricsController.cacheRawLyrics(
                    trackKey, selected.text, selected.source, durationMs,
                    translationText = selected.translation
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("LocalLyricsLoader", "歌词预取异常，忽略", e)
            }
        }
    }

    fun cancel() {
        loadJob?.cancel()
        loadJob = null
        prefetchJob?.cancel()
        prefetchJob = null
    }

    private suspend fun selectLyricSource(
        trackKey: String,
        audioPath: String,
        reportFailure: (Exception) -> Unit
    ): LyricSelection? {
        val sidecarText = optionalPlaybackTask(reportFailure) { loadSidecar(audioPath) }
            ?: optionalPlaybackTask(reportFailure) { loadSafSidecar(trackKey) }
        val embedded = optionalPlaybackTask(reportFailure) { AudioMetadataUtils.extractEmbeddedLyrics(audioPath) }
        val candidate = chooseLyricCandidate(embedded, sidecarText) ?: return null
        // 独立翻译文件与主来源无关：存在即合并（xxx.zh.lrc 优先于 xxx.trc）
        val translation = optionalPlaybackTask(reportFailure) {
            loadTranslationSidecar(audioPath) ?: loadSafTranslationSidecar(trackKey)
        }
        return LyricSelection(candidate.first, translation, candidate.second)
    }

    private fun loadSidecar(audioPath: String): String? {
        val audioFile = File(audioPath)
        val baseName = audioFile.name.substringBeforeLast('.', audioFile.name)
        val desiredNames = SIDECAR_EXTENSIONS.map { "$baseName.$it" }
        return readLocalNamedSibling(audioFile.parentFile, desiredNames)
    }

    private fun loadTranslationSidecar(audioPath: String): String? {
        val audioFile = File(audioPath)
        val baseName = audioFile.name.substringBeforeLast('.', audioFile.name)
        val desiredNames = buildTranslationFileNames(baseName)
        return readLocalNamedSibling(audioFile.parentFile, desiredNames)
    }

    private fun readLocalNamedSibling(parentDir: File?, desiredNames: List<String>): String? {
        if (parentDir == null || !parentDir.isDirectory) return null
        // 先按优先级直接精确匹配（微秒级 stat）
        for (name in desiredNames) {
            val file = File(parentDir, name)
            if (!file.isFile) continue
            val content = readText(file)?.takeIf(String::isNotBlank) ?: continue
            return content
        }
        // 大小写不敏感兜底（兼容 .LRC / .TTML / .SRT 等大写后缀）
        val siblings = parentDir.listFiles()?.filter { it.isFile } ?: return null
        if (siblings.isEmpty()) return null
        val byLowerName = HashMap<String, File>(siblings.size)
        for (sibling in siblings) {
            byLowerName.putIfAbsent(sibling.name.lowercase(), sibling)
        }
        for (name in desiredNames) {
            val matched = byLowerName[name.lowercase()] ?: continue
            val content = readText(matched)?.takeIf(String::isNotBlank) ?: continue
            return content
        }
        return null
    }

    private fun loadSafSidecar(trackKey: String): String? =
        safReadNamedSibling(trackKey) { base -> SIDECAR_EXTENSIONS.map { "$base.$it" } }

    private fun loadSafTranslationSidecar(trackKey: String): String? =
        safReadNamedSibling(trackKey) { base -> buildTranslationFileNames(base) }

    private fun buildTranslationFileNames(base: String): List<String> =
        TRANSLATION_SUFFIXES.map { "$base.$it" } + TRANSLATION_DASH_SUFFIXES.map { "$base-$it" }

    /** content:// 曲目：按文件名在同目录/同相对路径下查找兄弟文档并读取 */
    private fun safReadNamedSibling(
        trackKey: String,
        desiredNamesFor: (String) -> List<String>
    ): String? {
        val uri = runCatching { Uri.parse(trackKey) }.getOrNull() ?: return null
        if (uri.scheme != "content") return null
        val displayName = context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: return null
        val desiredNames = desiredNamesFor(displayName.substringBeforeLast('.', displayName))

        findDocumentSibling(uri, desiredNames)?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativePath = context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                null,
                null,
                null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            if (relativePath != null) {
                val volume = runCatching { MediaStore.getVolumeName(uri) }.getOrDefault(MediaStore.VOLUME_EXTERNAL)
                for (name in desiredNames) {
                    val sibling = context.contentResolver.query(
                        MediaStore.Files.getContentUri(volume),
                        arrayOf(MediaStore.MediaColumns._ID),
                        "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                        arrayOf(relativePath, name),
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            Uri.withAppendedPath(MediaStore.Files.getContentUri(volume), cursor.getLong(0).toString())
                        } else null
                    }
                    readText(sibling)?.takeIf(String::isNotBlank)?.let { return it }
                }
            }
        }
        return null
    }

    private fun findDocumentSibling(uri: Uri, desiredNames: List<String>): String? = runCatching {
        if (!DocumentsContract.isDocumentUri(context, uri)) return@runCatching null
        val documentId = DocumentsContract.getDocumentId(uri)
        val parentId = documentId.substringBeforeLast('/', missingDelimiterValue = "")
        if (parentId.isBlank()) return@runCatching null
        val children = DocumentsContract.buildChildDocumentsUri(uri.authority, parentId)
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val matches = HashMap<String, String>()
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                matches.putIfAbsent(name.lowercase(), docId)
            }
            for (desired in desiredNames) {
                val docId = matches[desired.lowercase()] ?: continue
                val sibling = DocumentsContract.buildDocumentUri(uri.authority, docId)
                readText(sibling)?.takeIf(String::isNotBlank)?.let { return@use it }
            }
            null
        }
    }.getOrNull()

    private fun readText(uri: Uri?): String? {
        if (uri == null) return null
        return context.contentResolver.openInputStream(uri)?.use { input ->
            readBoundedBytes(input)?.let { LyricsTextDecoder.decode(it) }
        }
    }

    private fun readText(file: File): String? {
        if (file.length() > MAX_LYRIC_FILE_BYTES) return null
        return file.inputStream().use { input ->
            readBoundedBytes(input)?.let { LyricsTextDecoder.decode(it) }
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_LYRIC_FILE_BYTES) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_LYRIC_FILE_BYTES = 2L * 1024 * 1024
        val SIDECAR_EXTENSIONS = listOf(
            "ttml", "yrc", "qrc", "krc", "lys", "elrc", "eslrc", "spl", "lrc", "vtt", "ass", "ssa", "srt"
        )
        val TRANSLATION_SUFFIXES = listOf(
            "zh.lrc", "zh-cn.lrc", "zh-hans.lrc", "zh-hant.lrc", "chs.lrc", "cht.lrc", "trans.lrc", "trc"
        )
        val TRANSLATION_DASH_SUFFIXES = listOf("zh.lrc", "trans.lrc")
    }
}
