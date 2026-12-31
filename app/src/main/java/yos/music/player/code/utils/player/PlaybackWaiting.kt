package yos.music.player.code.utils.player

import androidx.media3.common.PlaybackException
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.StreamResetException
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal fun playbackIsWaiting(
    playWhenReady: Boolean,
    pausePending: Boolean,
    buffering: Boolean,
    networkRetry: Boolean,
    stalled: Boolean = false
): Boolean = playWhenReady && !pausePending && (buffering || networkRetry || stalled)

internal fun bufferingIndicatorDelayMs(
    isLocalOrDownloaded: Boolean,
    networkRetry: Boolean,
    stalled: Boolean
): Long = when {
    networkRetry || stalled -> 0L
    isLocalOrDownloaded -> 450L
    else -> 200L
}

/** Retry transport failures only, not missing files, HTTP errors or bad decoders. */
internal fun retryableNetworkPlaybackFailure(code: Int, scheme: String?, cause: Throwable?): Boolean {
    if (scheme !in setOf("http", "https", "webdav", "smb", "alist")) return false
    if (code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) return true
    if (code != PlaybackException.ERROR_CODE_IO_UNSPECIFIED) return false
    var error = cause
    repeat(16) {
        if (error == null) return false
        if (error is SocketException ||
            error is SocketTimeoutException ||
            error is InterruptedIOException ||
            error is UnknownHostException ||
            error is SSLException ||
            error is EOFException ||
            error is ProtocolException ||
            error is StreamResetException ||
            error is ConnectionShutdownException
        ) return true
        // SMB 传输错误（jcifs-ng）不在 Socket 体系里，断网/超时值得重试，但排除文件不存在/认证拒绝等永久性错误
        if (error is jcifs.smb.SmbException) {
            val status = error.ntStatus
            val permanent = status == jcifs.smb.SmbException.NT_STATUS_OBJECT_NAME_NOT_FOUND ||
                status == jcifs.smb.SmbException.NT_STATUS_NO_SUCH_FILE ||
                status == jcifs.smb.SmbException.NT_STATUS_ACCESS_DENIED ||
                status == jcifs.smb.SmbException.NT_STATUS_LOGON_FAILURE ||
                status == jcifs.smb.SmbException.NT_STATUS_BAD_NETWORK_NAME
            return !permanent
        }
        if (error is jcifs.CIFSException) return true
        error = error.cause
    }
    return false
}

internal fun networkPlaybackRetryDelayMs(attempt: Int): Long = when (attempt) {
    0 -> 2000L
    1 -> 4000L
    2 -> 8000L
    else -> 10000L
}
