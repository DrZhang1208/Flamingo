package yos.music.player.code

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import yos.music.player.code.utils.player.AudioSinkReadinessTracker
import yos.music.player.code.utils.player.ReplayGainAudioProcessor
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.logic.mss.MssAudioProcessor
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
class YosRenderFactory(context: Context) : DefaultRenderersFactory(context) {
    private val appContext = context.applicationContext

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink = StabilizedAudioSink(
        DefaultAudioSink.Builder(context)
            // All audio renderers, including Media3's reflected FFmpeg extension,
            // receive this same sink. The processor converts each supported PCM
            // representation to PCM16 for MSS and converts the result back afterward.
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(
                enableAudioTrackPlaybackParams && SettingsLibrary.HardwareAudioTrackPlayBackParams
            )
            // 扩大 PCM AudioTrack 缓冲余量（默认仅 250ms，蓝牙 A2DP 延迟即可打穿并触发
            // Media3 1.9.x 的 hasPendingData() 误判缓冲抖动），兼顾实时控制响应速度。
            .setAudioOutputProvider(
                AudioTrackAudioOutputProvider.Builder(context)
                    .setAudioTrackBufferSizeProvider(
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(MIN_PCM_BUFFER_DURATION_US)
                            .setMaxPcmBufferDurationUs(MAX_PCM_BUFFER_DURATION_US)
                            .setPcmBufferMultiplicationFactor(PCM_BUFFER_MULTIPLICATION_FACTOR)
                            .build()
                    )
                    .build()
            )
            .setAudioProcessors(arrayOf(MssAudioProcessor(appContext), ReplayGainAudioProcessor()))
            .build()
    )

    private companion object {
        const val MIN_PCM_BUFFER_DURATION_US = 750_000
        const val MAX_PCM_BUFFER_DURATION_US = 1_500_000
        const val PCM_BUFFER_MULTIPLICATION_FACTOR = 4
    }
}

@OptIn(UnstableApi::class)
private class StabilizedAudioSink(
    delegate: AudioSink
) : ForwardingAudioSink(delegate) {
    private val readinessTracker = AudioSinkReadinessTracker()

    override fun play() {
        readinessTracker.onPlay()
        super.play()
    }

    override fun pause() {
        readinessTracker.onPause()
        super.pause()
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        readinessTracker.onBufferHandled()
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun playToEndOfStream() {
        readinessTracker.onEndOfStream()
        super.playToEndOfStream()
    }

    override fun flush() {
        readinessTracker.onFlush()
        super.flush()
    }

    override fun reset() {
        readinessTracker.onReset()
        super.reset()
    }

    override fun release() {
        readinessTracker.onReset()
        super.release()
    }

    override fun hasPendingData(): Boolean =
        readinessTracker.hasPendingData(super.hasPendingData(), SystemClock.elapsedRealtime())
}
