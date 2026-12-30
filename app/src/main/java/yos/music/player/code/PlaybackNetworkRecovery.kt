package yos.music.player.code

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.utils.player.BufferingThrashDetector
import yos.music.player.code.utils.player.FadeExo
import yos.music.player.code.utils.player.PlaybackStallAction
import yos.music.player.code.utils.player.PlaybackStallWatchdog
import yos.music.player.code.utils.player.networkPlaybackRetryDelayMs
import yos.music.player.code.utils.player.retryableNetworkPlaybackFailure
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.remote.RemoteServerManager

/**
 * 弱网/断网恢复与卡死自愈控制器：
 * - 监听 ConnectivityManager 网络变化并驱逐半开连接、自动恢复失败流；
 * - 对可重试的传输错误执行指数退避重试；
 * - 驱动 [PlaybackStallWatchdog] 检测欠载假 `STATE_READY` 僵尸态并原位重连。
 */
internal class PlaybackNetworkRecovery(
    private val context: Context,
    private val serviceScope: CoroutineScope,
    private val playerProvider: () -> ExoPlayer?,
    private val onPauseCacheForError: () -> Unit,
    private val onPauseCacheForBuffering: () -> Unit,
    private val onScheduleCacheResume: (String) -> Unit,
    private val onWaitingStateChanged: (Player) -> Unit
) {
    private var networkPlaybackRetry: Job? = null
    private var networkRetryUri: String? = null
    private var networkRetryAttempt = 0
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkLost = false

    private val stallWatchdog = PlaybackStallWatchdog()
    private val bufferingThrashDetector = BufferingThrashDetector()
    private var stallWatchdogJob: Job? = null
    private var stallRecoveryJob: Job? = null
    @Volatile var isPlaybackStalled: Boolean = false
        private set

    val hasPendingNetworkRetry: Boolean
        get() = networkRetryUri != null

    fun cancelNetworkPlaybackRetry() {
        networkPlaybackRetry?.cancel()
        networkPlaybackRetry = null
        networkRetryUri = null
        networkRetryAttempt = 0
    }

    fun cancelStaleRetryIfNeeded(player: Player) {
        val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (!player.playWhenReady || FadeExo.isPausePending ||
            (networkRetryUri != null && currentUri != networkRetryUri) ||
            player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED
        ) {
            cancelNetworkPlaybackRetry()
        }
    }

    fun onTrackChanged() {
        cancelNetworkPlaybackRetry()
        stallWatchdog.reset()
        bufferingThrashDetector.reset()
        isPlaybackStalled = false
        stallRecoveryJob?.cancel()
    }

    /**
     * 兜底检测有充裕缓冲却反复 `STATE_READY ↔ STATE_BUFFERING` 抖动且进度不推进的 AudioTrack 异常，
     * 通过原位 seek 触发 `audioSink.flush()` 重建底层 AudioTrack。
     */
    fun onPlaybackStateSample(player: Player) {
        val uri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        val decision = bufferingThrashDetector.onStateSample(
            nowMs = SystemClock.elapsedRealtime(),
            trackUri = uri,
            playWhenReady = player.playWhenReady,
            pausePending = FadeExo.isPausePending,
            isReady = player.playbackState == Player.STATE_READY,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition,
            bufferedPositionMs = player.bufferedPosition
        )
        if (decision.shouldResetAudioSink) {
            Log.w(
                "Flamingo",
                "Detected rapid READY<->BUFFERING thrashing at ${decision.seekPositionMs}ms with healthy buffer; rebuilding AudioTrack"
            )
            player.seekTo(decision.seekPositionMs)
        }
    }

    private fun isNetworkBackedRemote(uri: android.net.Uri?): Boolean {
        val scheme = uri?.scheme ?: return false
        if (scheme !in setOf("http", "https", "webdav", "smb", "alist")) return false
        return !OfflineDownloadManager.isDownloaded(uri.toString())
    }

    fun registerNetworkMonitor() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        connectivityManager = cm
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                networkLost = true
            }

            override fun onAvailable(network: Network) {
                serviceScope.launch {
                    val player = playerProvider() ?: return@launch
                    val uri = player.currentMediaItem?.localConfiguration?.uri
                    val isRemote = isNetworkBackedRemote(uri)
                    val hadError = player.playerError != null || networkRetryUri != null
                    if (!networkLost && !hadError) return@launch
                    networkLost = false
                    withContext(Dispatchers.IO) {
                        RemoteServerManager.onNetworkRestored()
                    }
                    if (!isRemote) return@launch
                    val shouldResume = (networkRetryUri != null ||
                        (player.playerError != null && player.playbackState == Player.STATE_IDLE)) &&
                        player.playWhenReady && !FadeExo.isPausePending &&
                        player.currentMediaItem?.localConfiguration?.uri == uri
                    if (shouldResume) {
                        networkPlaybackRetry?.cancel()
                        networkPlaybackRetry = null
                        networkRetryAttempt = 0
                        MediaViewModelObject.isBuffering.value = true
                        player.prepare()
                    }
                }
            }
        }
        networkCallback = callback
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, callback)
            }
        }
    }

    fun unregisterNetworkMonitor() {
        val cm = connectivityManager
        val cb = networkCallback
        connectivityManager = null
        networkCallback = null
        if (cm != null && cb != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    fun handlePlayerError(player: ExoPlayer, error: PlaybackException) {
        val uri = player.currentMediaItem?.localConfiguration?.uri
        val isLocalDownload = OfflineDownloadManager.isDownloaded(uri?.toString())
        if (!isLocalDownload && uri != null && player.playWhenReady && !FadeExo.isPausePending &&
            retryableNetworkPlaybackFailure(error.errorCode, uri.scheme, error.cause)
        ) {
            onPauseCacheForError()
            networkPlaybackRetry?.cancel()
            networkRetryUri = uri.toString()
            val retryDelay = networkPlaybackRetryDelayMs(networkRetryAttempt++)
            MediaViewModelObject.isBuffering.value = true
            networkPlaybackRetry = serviceScope.launch {
                delay(retryDelay)
                networkPlaybackRetry = null
                withContext(Dispatchers.IO) {
                    RemoteServerManager.onNetworkRestored()
                }
                if (networkRetryUri == uri.toString() && player.playWhenReady &&
                    !FadeExo.isPausePending &&
                    player.currentMediaItem?.localConfiguration?.uri == uri
                ) {
                    player.prepare()
                }
            }
        } else {
            cancelNetworkPlaybackRetry()
            MediaViewModelObject.isBuffering.value = false
            MediaViewModelObject.isPlaying.value = false
        }
    }

    fun startStallWatchdog(player: ExoPlayer) {
        stallWatchdogJob?.cancel()
        stallWatchdogJob = serviceScope.launch {
            while (isActive) {
                delay(500L)
                val uri = player.currentMediaItem?.localConfiguration?.uri
                val isRemote = uri?.scheme in setOf("http", "https", "webdav", "smb", "alist")
                val shouldMonitor = player.playWhenReady &&
                    player.playbackState == Player.STATE_READY &&
                    !FadeExo.isPausePending
                val decision = stallWatchdog.onTick(
                    nowMs = SystemClock.elapsedRealtime(),
                    trackUri = uri?.toString(),
                    isRemote = isRemote,
                    shouldMonitor = shouldMonitor,
                    positionMs = player.currentPosition,
                    bufferedPositionMs = player.bufferedPosition,
                    isLoading = player.isLoading
                )
                when (decision.action) {
                    PlaybackStallAction.ENTER_STALLED -> {
                        isPlaybackStalled = true
                        onWaitingStateChanged(player)
                        onPauseCacheForBuffering()
                    }
                    PlaybackStallAction.RECOVER_STREAM -> {
                        isPlaybackStalled = true
                        onWaitingStateChanged(player)
                        onPauseCacheForBuffering()
                        if (uri != null && stallRecoveryJob?.isActive != true) {
                            stallRecoveryJob = serviceScope.launch {
                                Log.w(
                                    "Flamingo",
                                    "Playback stalled at ${decision.seekPositionMs}ms, forcing reconnect"
                                )
                                withContext(Dispatchers.IO) {
                                    RemoteServerManager.onNetworkRestored()
                                }
                                if (player.currentMediaItem?.localConfiguration?.uri == uri &&
                                    player.playWhenReady &&
                                    !FadeExo.isPausePending
                                ) {
                                    player.seekTo(decision.seekPositionMs)
                                    player.prepare()
                                }
                            }
                        }
                    }
                    PlaybackStallAction.RECOVERED -> {
                        isPlaybackStalled = false
                        onWaitingStateChanged(player)
                        uri?.toString()?.let { onScheduleCacheResume(it) }
                    }
                    PlaybackStallAction.NONE -> {
                        if (isPlaybackStalled != decision.isStalled) {
                            isPlaybackStalled = decision.isStalled
                            onWaitingStateChanged(player)
                        }
                    }
                }
            }
        }
    }

    fun destroy() {
        unregisterNetworkMonitor()
        cancelNetworkPlaybackRetry()
        stallWatchdogJob?.cancel()
        stallRecoveryJob?.cancel()
        stallWatchdog.reset()
        bufferingThrashDetector.reset()
        isPlaybackStalled = false
    }
}
