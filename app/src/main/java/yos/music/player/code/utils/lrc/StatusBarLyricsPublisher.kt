package yos.music.player.code.utils.lrc

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import cn.lyric.getter.api.API
import cn.lyric.getter.api.data.ExtraData
import cn.lyric.getter.api.tools.Tools
import com.hchen.superlyricapi.SuperLyricData
import com.hchen.superlyricapi.SuperLyricPush
import com.hchen.superlyricapi.SuperLyricTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import yos.music.player.R
import yos.music.player.data.libraries.SettingsLibrary

data class LyricTrackInfo(
    val title: String,
    val artist: String,
    val mediaId: String,
    val mediaUri: String,
    val durationMs: Long
)

/** Service-owned lyric clock and all external lyric publication channels. */
@Suppress("DEPRECATION")
class StatusBarLyricsPublisher(
    private val context: Context,
    private val scope: CoroutineScope,
    private val trackKeyProvider: () -> String?,
    private val positionProvider: () -> Long,
    private val playingProvider: () -> Boolean,
    private val trackInfoProvider: () -> LyricTrackInfo?,
    private val mediaSessionPublisher: (line: String?, subtitle: String?, lyricInfo: String?) -> Unit,
    private val tickerPublisher: (String?) -> Unit
) {
    private var job: Job? = null
    private val lyriconPublisher = LyriconLyricsPublisher(context)

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val lyricApi = runCatching { API() }.getOrNull()
            val icon = runCatching {
                Tools.drawableToBase64(ContextCompat.getDrawable(context, R.drawable.flamingo_icon_notification)!!)
            }.getOrDefault("")
            var hooked = false
            var superLyricHooked = false
            var lastHookCheck = 0L
            var lastPublishedTrack: String? = null
            var lastPublishedLine = -1
            var lastPublishedGeneration = -1
            var lyricInfo: String? = null
            var lastColorOsEnabled = false
            var lastProviderEnabled = false
            var lastTicker: String? = null
            var colorOsProviderUri: String? = null
            var colorOsProviderPayload: String? = null
            var colorOsProviderGeneration = 0L

            while (isActive) {
                val trackKey = trackKeyProvider()
                // One position/playing read per tick; every provider call is a
                // controller round trip, so reuse them across consumers below.
                val position = positionProvider()
                val playing = playingProvider()
                LyricsController.updatePosition(trackKey, position.toFloat())
                val now = System.currentTimeMillis()
                if (now - lastHookCheck >= HOOK_CHECK_INTERVAL_MS) {
                    hooked = runCatching { lyricApi?.hasEnable == true }.getOrDefault(false)
                    superLyricHooked = runCatching { SuperLyricTool.isEnabled }.getOrDefault(false)
                    if (SettingsLibrary.StatusBarLyricHooked != hooked) SettingsLibrary.StatusBarLyricHooked = hooked
                    if (SettingsLibrary.SuperLyricAPIHooked != superLyricHooked) {
                        SettingsLibrary.SuperLyricAPIHooked = superLyricHooked
                    }
                    lastHookCheck = now
                }

                val state = LyricsController.currentState()
                val lyriconEnabled = SettingsLibrary.LyriconEnabled
                lyriconPublisher.update(
                    enabled = lyriconEnabled,
                    track = if (lyriconEnabled) trackInfoProvider() else null,
                    state = state,
                    positionMs = position,
                    playing = playing,
                    showTranslation = SettingsLibrary.NowPlayingTranslation
                )
                if (lyriconEnabled && (trackKey != trackKeyProvider() ||
                        state.generation != LyricsController.currentState().generation)) continue
                if (trackKey != lastPublishedTrack) {
                    lastPublishedTrack = trackKey
                    lastPublishedLine = -1
                    lastPublishedGeneration = -1
                    lyricInfo = null
                    mediaSessionPublisher(null, null, null)
                    tickerPublisher(null)
                    lastTicker = null
                }

                val colorOsEnabled = SettingsLibrary.ColorOsLockScreenLyricEnabled
                val providerEnabled = colorOsEnabled && SettingsLibrary.ColorOsLockScreenLyricProviderEnabled
                if (state.trackKey == trackKey && (state.generation != lastPublishedGeneration ||
                        colorOsEnabled != lastColorOsEnabled || providerEnabled != lastProviderEnabled)) {
                    // Most users do not publish a lock-screen document. Avoid formatting
                    // every timestamp and building the full JSON at each track change.
                    val trackInfo = if (colorOsEnabled) trackInfoProvider() else null
                    val payload = if (trackInfo != null && state.entries.isNotEmpty()) {
                        withContext(Dispatchers.Default) {
                            buildColorOsPayload(trackInfo, state.entries, state.generation.toLong())
                        }
                    } else null
                    if (payload != null && (trackKey != trackKeyProvider() ||
                            state.generation != LyricsController.currentState().generation)) continue
                    if (lastColorOsEnabled && !colorOsEnabled) mediaSessionPublisher(null, null, null)
                    lastColorOsEnabled = colorOsEnabled
                    lastProviderEnabled = providerEnabled
                    lyricInfo = payload?.json
                    if (providerEnabled && trackInfo != null) {
                        when {
                            lyricInfo == null && colorOsProviderPayload != null -> {
                                colorOsProviderGeneration += 1L
                                publishColorOs("trackChanged", trackInfo, null, colorOsProviderGeneration)
                                colorOsProviderUri = trackInfo.mediaUri
                                colorOsProviderPayload = null
                            }
                            payload != null && (
                                colorOsProviderUri != trackInfo.mediaUri || colorOsProviderPayload != lyricInfo
                            ) -> {
                                if (colorOsProviderGeneration <= 0L) colorOsProviderGeneration = 1L
                                publishColorOs("lyricReady", trackInfo, payload, colorOsProviderGeneration)
                                colorOsProviderUri = trackInfo.mediaUri
                                colorOsProviderPayload = lyricInfo
                            }
                        }
                    } else {
                        colorOsProviderUri = null
                        colorOsProviderPayload = null
                    }
                    lastPublishedGeneration = state.generation
                    lastPublishedLine = -1
                }

                if (
                    state.trackKey == trackKey && state.currentLineIndex >= 0 &&
                    state.currentLineIndex != lastPublishedLine
                ) {
                    val line = state.entries.getOrNull(state.currentLineIndex)
                    if (line != null && !line.isCountdown) {
                        if (hooked && SettingsLibrary.StatusBarLyricEnabled) {
                            runCatching {
                                lyricApi?.sendLyric(
                                    line.text,
                                    extra = ExtraData().apply {
                                        customIcon = icon.isNotEmpty()
                                        base64Icon = icon
                                        val duration = (line.endMs - line.startMs).toInt()
                                        if (duration > 0) delay = duration
                                    }
                                )
                            }
                        }
                        if (superLyricHooked && SettingsLibrary.SuperLyricAPIEnabled) {
                            runCatching {
                                val data = SuperLyricData()
                                    .setLyric(line.text)
                                    .setPackageName(context.packageName)
                                    .setBase64Icon(icon)
                                val duration = (line.endMs - line.startMs).toInt()
                                if (duration > 0) data.setDelay(duration)
                                if (line.translation.isNotBlank()) data.setTranslation(line.translation)
                                SuperLyricPush.onSuperLyric(data)
                            }
                        }
                        if (SettingsLibrary.MediaSessionLyricEnabled) {
                            val subtitle = if (
                                SettingsLibrary.MediaSessionLyricTranslationEnabled && line.translation.isNotBlank()
                            ) line.translation else trackInfoProvider()?.let { "${it.title} - ${it.artist}" }
                            mediaSessionPublisher(line.text, subtitle, lyricInfo)
                        } else {
                            mediaSessionPublisher(null, null, lyricInfo)
                        }
                    }
                    lastPublishedLine = state.currentLineIndex
                }
                val ticker = state.entries.getOrNull(state.currentLineIndex)
                    ?.takeIf { SettingsLibrary.TickerLyricEnabled && !it.isCountdown }
                    ?.text
                    ?.takeIf(String::isNotBlank)
                if (ticker != lastTicker) {
                    tickerPublisher(ticker)
                    lastTicker = ticker
                }
                // Paused playback still polls for seeks and hook state, but the
                // lyric clock has nothing new to advance at full rate.
                delay(if (playing) TICK_INTERVAL_MS else IDLE_TICK_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { API().clearLyric() }
        runCatching { SuperLyricPush.onStop(SuperLyricData().setPackageName(context.packageName)) }
        mediaSessionPublisher(null, null, null)
        tickerPublisher(null)
        lyriconPublisher.stop()
        SettingsLibrary.StatusBarLyricHooked = false
        SettingsLibrary.SuperLyricAPIHooked = false
    }

    private fun publishColorOs(eventType: String, info: LyricTrackInfo, payload: ColorOsPayload?, generation: Long) {
        runCatching {
            val intent = Intent(COLOR_OS_ACTION)
                .setPackage("com.android.systemui")
                .putExtra("protocolVersion", 4)
                .putExtra("source", "lyricprovider/flamingo")
                .putExtra("playerPackage", context.packageName)
                .putExtra("senderPackage", context.packageName)
                .putExtra("senderKind", "provider")
                .putExtra("capabilities", "trackGeneration,currentTrackAuthority,translationToggle")
                .putExtra("identityConfidence", "currentTrack")
                .putExtra("eventType", eventType)
                .putExtra("requestId", "${info.mediaId}:$generation:$eventType")
                .putExtra("mediaId", info.mediaId)
                .putExtra("mediaUri", info.mediaUri)
                .putExtra("songName", info.title)
                .putExtra("artist", info.artist)
                .putExtra("duration", info.durationMs)
                .putExtra("trackGeneration", generation)
                .putExtra("capturedAt", System.currentTimeMillis())
            if (payload != null) {
                intent.putExtra("lyricInfo", payload.json)
                    .putExtra("lyric", payload.raw)
                    .putExtra("rawLyric", payload.raw)
                    .putExtra("translationLyric", payload.translation)
            }
            context.sendBroadcast(intent)
        }
    }

    private companion object {
        const val TICK_INTERVAL_MS = 100L
        const val IDLE_TICK_INTERVAL_MS = 500L
        const val HOOK_CHECK_INTERVAL_MS = 2_000L
        const val COLOR_OS_ACTION = "io.github.andrealtb.lockscreenlyrics.action.EXTERNAL_LYRIC_DIRECT_V4"
    }
}

internal fun buildTimedLyrics(entries: List<YosLyricLine>, translation: Boolean): String =
    entries.asSequence()
        .filterNot(YosLyricLine::isCountdown)
        .mapNotNull { line ->
            val text = if (translation) line.translation else line.text
            text.takeIf(String::isNotBlank)?.let { "[${formatLrcTimestamp(line.startMs.toLong())}]$it" }
        }
        .joinToString("\n")

internal fun buildColorOsLyricInfo(
    track: LyricTrackInfo,
    entries: List<YosLyricLine>,
    generation: Long
): String = buildColorOsPayload(track, entries, generation).json

private class ColorOsPayload(val raw: String, val translation: String, val json: String)

private fun buildColorOsPayload(
    track: LyricTrackInfo,
    entries: List<YosLyricLine>,
    generation: Long
): ColorOsPayload {
    val raw = buildTimedLyrics(entries, false)
    val translation = buildTimedLyrics(entries, true)
    val escapedRaw = jsonEscape(raw)
    val json = "{" + listOf(
        "\"songName\":\"${jsonEscape(track.title)}\"",
        "\"artist\":\"${jsonEscape(track.artist)}\"",
        "\"songId\":\"${jsonEscape(track.mediaId)}\"",
        "\"lyric\":\"$escapedRaw\"",
        "\"rawLyric\":\"$escapedRaw\"",
        "\"translationLyric\":\"${jsonEscape(translation)}\"",
        "\"sessionGeneration\":$generation"
    ).joinToString(",") + "}"
    return ColorOsPayload(raw, translation, json)
}

private fun formatLrcTimestamp(timeMs: Long): String {
    val safe = timeMs.coerceAtLeast(0L)
    return buildString {
        append((safe / 60_000).toString().padStart(2, '0'))
        append(':').append(((safe / 1_000) % 60).toString().padStart(2, '0'))
        append('.').append((safe % 1_000).toString().padStart(3, '0'))
    }
}

private fun jsonEscape(value: String): String = buildString(value.length + 16) {
    value.forEach { char ->
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
        }
    }
}
