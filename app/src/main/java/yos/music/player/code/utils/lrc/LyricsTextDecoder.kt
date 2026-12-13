package yos.music.player.code.utils.lrc

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 歌词文件字节解码：BOM 判定（UTF-8 / UTF-16 / UTF-32）→ 严格 UTF-8 校验 → GB18030 / GBK 回退。
 * 本地 sidecar 与远程 sidecar 共用；音频文件头防呆。
 */
internal object LyricsTextDecoder {

    fun decode(bytes: ByteArray): String? {
        if (looksLikeAudio(bytes)) return null
        return when {
            bytes.size >= 4 &&
                bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() &&
                bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte() ->
                decodeWithCharsetName(bytes, 4, "UTF-32LE")
            bytes.size >= 4 &&
                bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
                bytes[2] == 0xFE.toByte() && bytes[3] == 0xFF.toByte() ->
                decodeWithCharsetName(bytes, 4, "UTF-32BE")
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                bytes.copyOfRange(3, bytes.size).toString(Charsets.UTF_8)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16BE)
            else -> decodeStrictUtf8OrLegacy(bytes)
        }
    }

    private fun decodeWithCharsetName(bytes: ByteArray, offset: Int, charsetName: String): String =
        runCatching { String(bytes, offset, bytes.size - offset, Charset.forName(charsetName)) }
            .getOrElse { bytes.toString(Charsets.UTF_8) }

    /**
     * 无 BOM 时先用严格模式（REPORT）尝试 UTF-8：只有真实存在非法 UTF-8 字节序列时才回退，
     * 避免合法 UTF-8 文件内含字面 `\uFFFD` 被误判；回退优先 GB18030（GBK/GB2312 超集）。
     */
    private fun decodeStrictUtf8OrLegacy(bytes: ByteArray): String {
        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8

        for (name in LEGACY_FALLBACK_CHARSETS) {
            val decoded = runCatching {
                Charset.forName(name).newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return runCatching { bytes.toString(Charset.forName("GBK")) }
            .getOrElse { bytes.toString(Charsets.UTF_8) }
    }

    private fun looksLikeAudio(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val head = bytes.take(12).toByteArray().toString(Charsets.ISO_8859_1)
        return head.startsWith("ID3") || head.startsWith("fLaC") || head.startsWith("OggS") ||
            head.startsWith("RIFF") || head.contains("ftyp")
    }

    private val LEGACY_FALLBACK_CHARSETS = listOf("GB18030", "GBK", "Shift_JIS", "Big5")
}
