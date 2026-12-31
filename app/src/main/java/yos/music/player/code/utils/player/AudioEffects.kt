package yos.music.player.code.utils.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.flac.VorbisComment
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow

enum class ReplayGainMode {
    OFF, TRACK, ALBUM;

    companion object {
        fun fromSetting(value: String?): ReplayGainMode = when (value) {
            "Track" -> TRACK
            "Album" -> ALBUM
            else -> OFF
        }
    }
}

data class ReplayGainTags(
    val trackGainDb: Float? = null,
    val trackPeak: Float? = null,
    val albumGainDb: Float? = null,
    val albumPeak: Float? = null
)

private val RG_DB_REGEX = Regex("""([+-]?\d+(?:\.\d+)?)""")

internal fun parseReplayGainDb(raw: String?): Float? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val match = RG_DB_REGEX.find(text) ?: return null
    return match.groupValues[1].toFloatOrNull()?.takeIf { it.isFinite() && it in -30f..30f }
}

internal fun parseReplayGainPeak(raw: String?): Float? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val value = text.toFloatOrNull() ?: return null
    return value.takeIf { it.isFinite() && it > 0f && it <= 4f }
}

/** Opus R128 Q7.8 integer gain normalized to ReplayGain -18 LUFS reference (+5 dB). */
internal fun parseR128GainDb(raw: String?): Float? {
    val value = raw?.trim()?.toIntOrNull() ?: return null
    val db = value / 256f + 5f
    return db.takeIf { it.isFinite() && it in -30f..30f }
}

/** Apple iTunNORM space-separated hex sound check values. */
internal fun parseITunNormDb(raw: String?): Float? {
    val tokens = raw?.trim()?.split(Regex("""\s+"""))?.filter { it.isNotEmpty() } ?: return null
    if (tokens.size < 2) return null
    val left = tokens[0].toLongOrNull(16) ?: return null
    val right = tokens[1].toLongOrNull(16) ?: return null
    val peakNorm = maxOf(left, right)
    if (peakNorm <= 0L) return null
    val db = (-10.0 * log10(peakNorm / 1000.0)).toFloat()
    return db.takeIf { it.isFinite() && it in -30f..30f }
}

internal fun mergeReplayGainTags(entries: Sequence<Pair<String, String>>): ReplayGainTags? {
    var trackGain: Float? = null
    var trackPeak: Float? = null
    var albumGain: Float? = null
    var albumPeak: Float? = null
    var r128Track: Float? = null
    var r128Album: Float? = null
    var itunNorm: Float? = null

    for ((rawKey, rawValue) in entries) {
        when (rawKey.trim().uppercase(Locale.ROOT)) {
            "REPLAYGAIN_TRACK_GAIN" -> if (trackGain == null) trackGain = parseReplayGainDb(rawValue)
            "REPLAYGAIN_TRACK_PEAK" -> if (trackPeak == null) trackPeak = parseReplayGainPeak(rawValue)
            "REPLAYGAIN_ALBUM_GAIN" -> if (albumGain == null) albumGain = parseReplayGainDb(rawValue)
            "REPLAYGAIN_ALBUM_PEAK" -> if (albumPeak == null) albumPeak = parseReplayGainPeak(rawValue)
            "R128_TRACK_GAIN" -> if (r128Track == null) r128Track = parseR128GainDb(rawValue)
            "R128_ALBUM_GAIN" -> if (r128Album == null) r128Album = parseR128GainDb(rawValue)
            "ITUNNORM" -> if (itunNorm == null) itunNorm = parseITunNormDb(rawValue)
        }
    }

    val resolvedTrack = trackGain ?: r128Track ?: itunNorm
    val resolvedAlbum = albumGain ?: r128Album
    if (resolvedTrack == null && resolvedAlbum == null && trackPeak == null && albumPeak == null) {
        return null
    }
    return ReplayGainTags(
        trackGainDb = resolvedTrack,
        trackPeak = trackPeak,
        albumGainDb = resolvedAlbum,
        albumPeak = albumPeak
    )
}

internal fun extractReplayGainFromPropertyMap(props: Map<String, Array<String>>): ReplayGainTags? =
    mergeReplayGainTags(
        props.asSequence().flatMap { (key, values) ->
            values.asSequence().map { value -> key to value }
        }
    )

@OptIn(UnstableApi::class)
internal fun extractReplayGainFromExoMetadata(metadata: Metadata): ReplayGainTags? {
    val pairs = ArrayList<Pair<String, String>>()
    for (i in 0 until metadata.length()) {
        when (val entry = metadata[i]) {
            is VorbisComment -> pairs.add(entry.key to entry.value)
            is TextInformationFrame -> {
                if (entry.id.equals("TXXX", ignoreCase = true) && !entry.description.isNullOrBlank()) {
                    entry.values.firstOrNull()?.let { pairs.add(entry.description!! to it) }
                }
            }
            is InternalFrame -> {
                if (entry.description.equals("iTunNORM", ignoreCase = true)) {
                    pairs.add("ITUNNORM" to entry.text)
                }
            }
        }
    }
    return if (pairs.isEmpty()) null else mergeReplayGainTags(pairs.asSequence())
}

internal fun computeLinearGain(
    tags: ReplayGainTags?,
    mode: ReplayGainMode,
    preampDb: Float = 0f
): Float {
    if (mode == ReplayGainMode.OFF || tags == null) return 1f
    val db = when (mode) {
        ReplayGainMode.TRACK -> tags.trackGainDb ?: tags.albumGainDb
        ReplayGainMode.ALBUM -> tags.albumGainDb ?: tags.trackGainDb
        ReplayGainMode.OFF -> null
    } ?: return 1f
    val peak = when (mode) {
        ReplayGainMode.TRACK -> tags.trackPeak ?: tags.albumPeak
        ReplayGainMode.ALBUM -> tags.albumPeak ?: tags.trackPeak
        ReplayGainMode.OFF -> null
    }
    var linear = 10.0.pow((db + preampDb) / 20.0).toFloat()
    if (!linear.isFinite() || linear <= 0f) return 1f
    if (peak != null && peak > 0f && linear * peak > 0.99f) {
        linear = 0.99f / peak
    }
    return linear.coerceIn(0.125f, 2.5f)
}

object ReplayGainController {
    @Volatile var targetLinearGain: Float = 1f
        private set

    @Volatile private var lastTags: ReplayGainTags? = null

    fun updateTrackTags(tags: ReplayGainTags?) {
        lastTags = tags
        reapplyCurrentGain()
    }

    fun reapplyCurrentGain() {
        val mode = ReplayGainMode.fromSetting(runCatching { SettingsLibrary.ReplayGainMode }.getOrNull())
        targetLinearGain = computeLinearGain(lastTags, mode)
    }
}

@OptIn(UnstableApi::class)
class ReplayGainAudioProcessor : BaseAudioProcessor() {
    private var currentGain = 1f
    private var rampStepPerFrame = 0.001f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!supported || inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        // ~20ms ramp across frames to prevent clicks/pops when gain changes
        val rampFrames = (inputAudioFormat.sampleRate * 0.02f).coerceAtLeast(64f)
        rampStepPerFrame = 1f / rampFrames
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        currentGain = ReplayGainController.targetLinearGain
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val target = ReplayGainController.targetLinearGain
        val passthrough = abs(currentGain - 1f) < 0.001f && abs(target - 1f) < 0.001f
        val out = replaceOutputBuffer(remaining)
        if (passthrough) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val channels = inputAudioFormat.channelCount
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        val frameCount = remaining / bytesPerFrame
        var gain = currentGain
        val step = (target - gain).let { diff ->
            if (abs(diff) < 0.0005f) {
                gain = target
                0f
            } else {
                val maxDelta = rampStepPerFrame * abs(diff).coerceAtLeast(0.15f)
                if (diff > 0f) maxDelta else -maxDelta
            }
        }
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                for (f in 0 until frameCount) {
                    gain = advanceGain(gain, target, step)
                    for (c in 0 until channels) {
                        val s = (inputBuffer.short * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        out.putShort(s.toShort())
                    }
                }
            }
            C.ENCODING_PCM_24BIT -> {
                for (f in 0 until frameCount) {
                    gain = advanceGain(gain, target, step)
                    for (c in 0 until channels) {
                        val b0 = inputBuffer.get().toInt() and 0xFF
                        val b1 = inputBuffer.get().toInt() and 0xFF
                        val b2 = inputBuffer.get().toInt()
                        val sample = (b2 shl 16) or (b1 shl 8) or b0
                        val scaled = (sample * gain).toInt().coerceIn(-8_388_608, 8_388_607)
                        out.put((scaled and 0xFF).toByte())
                        out.put(((scaled shr 8) and 0xFF).toByte())
                        out.put(((scaled shr 16) and 0xFF).toByte())
                    }
                }
            }
            C.ENCODING_PCM_32BIT -> {
                for (f in 0 until frameCount) {
                    gain = advanceGain(gain, target, step)
                    for (c in 0 until channels) {
                        val scaled = (inputBuffer.int.toDouble() * gain.toDouble())
                            .coerceIn(Int.MIN_VALUE.toDouble(), Int.MAX_VALUE.toDouble()).toInt()
                        out.putInt(scaled)
                    }
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                for (f in 0 until frameCount) {
                    gain = advanceGain(gain, target, step)
                    for (c in 0 until channels) {
                        val scaled = (inputBuffer.float * gain).coerceIn(-1f, 1f)
                        out.putFloat(scaled)
                    }
                }
            }
        }
        if (inputBuffer.hasRemaining()) out.put(inputBuffer)
        currentGain = gain
        out.flip()
    }

    private fun advanceGain(current: Float, target: Float, step: Float): Float {
        if (step == 0f) return target
        val next = current + step
        return if ((step > 0f && next >= target) || (step < 0f && next <= target)) target else next
    }
}

/** Apple Music 27 inspired crossfade policy: disable automatically for sequential album tracks. */
internal fun shouldApplyCrossfade(
    crossfadeSec: Int,
    current: YosMediaItem?,
    next: YosMediaItem?,
    isShuffled: Boolean,
    repeatMode: Int,
    albumDisableEnabled: Boolean,
    sleepFinishingTrack: Boolean
): Boolean {
    if (crossfadeSec <= 0 || current == null || next == null) return false
    if (repeatMode == Player.REPEAT_MODE_ONE || sleepFinishingTrack) return false
    if (albumDisableEnabled && !isShuffled) {
        val curAlbum = current.album?.trim().orEmpty()
        val nextAlbum = next.album?.trim().orEmpty()
        if (curAlbum.isNotEmpty() && curAlbum == nextAlbum) {
            val curTrack = current.trackNumber
            val nextTrack = next.trackNumber
            if (curTrack != null && nextTrack != null) {
                if ((current.discNumber ?: 1) == (next.discNumber ?: 1) && nextTrack == curTrack + 1) {
                    return false
                }
            } else {
                return false
            }
        }
    }
    return true
}

internal fun effectiveHalfFadeMs(crossfadeSec: Int, trackDurationMs: Long): Long {
    if (crossfadeSec <= 0 || trackDurationMs < 15_000L) return 0L
    return minOf(crossfadeSec * 500L, trackDurationMs / 6L).coerceAtLeast(0L)
}

/** Smooth equal-power cosine curve: 1.0 at progress=0 -> 0.0 at progress=1. */
internal fun crossfadeCurve(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return (0.5 * (1.0 + cos(PI * p))).toFloat()
}
