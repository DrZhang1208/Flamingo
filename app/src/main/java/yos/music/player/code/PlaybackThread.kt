package yos.music.player.code

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import kotlinx.coroutines.android.asCoroutineDispatcher

/**
 * One serial application looper for the process's player and MediaSession. This is
 * separate from both Android UI and ExoPlayer's internal decoder thread. Keeping
 * the same looper across service recreation orders teardown before the next bind.
 * Never wait for it on Main: Media3 can itself wait for a foreground callback.
 */
internal object PlaybackThread {
    val looper: Looper = HandlerThread("FlamingoPlayback").apply { start() }.looper
    val handler = Handler(looper)
    val dispatcher = handler.asCoroutineDispatcher("FlamingoPlayback").immediate
    fun isCurrent(): Boolean = Looper.myLooper() === looper
}
