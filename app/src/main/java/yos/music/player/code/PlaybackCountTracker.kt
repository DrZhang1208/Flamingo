package yos.music.player.code

/** One counter per playback, owned by the service on the player's application thread. */
internal class PlaybackCountTracker {
    private var uri: String? = null
    private var counted: Boolean? = false
    private var restoredPositionMs = 0L

    fun restore(track: String, positionMs: Long, playCounted: Boolean?) {
        uri = track
        restoredPositionMs = positionMs
        counted = playCounted
    }

    fun onTransition(track: String?, playlistChanged: Boolean) {
        // Installing the restored queue or refreshing metadata can report this same
        // item again. An actual repeat or track change starts a fresh playback.
        if (playlistChanged && track == uri) return
        uri = track
        restoredPositionMs = 0L
        counted = false
    }

    fun countedFor(track: String, durationMs: Long): Boolean? {
        if (track != uri) return null
        // Legacy saves lack the flag. Compare their original position, even if the
        // duration arrives later or the user has already moved the seek bar.
        if (counted == null && (durationMs > 0L || restoredPositionMs <= 0L)) {
            counted = restoredPositionMs > 0L && restoredPositionMs >= durationMs / 2
        }
        return counted
    }

    fun takePlay(track: String, positionMs: Long, durationMs: Long, playing: Boolean): Boolean {
        if (!playing || durationMs <= 0L || positionMs < durationMs / 2) return false
        if (countedFor(track, durationMs) != false) return false
        counted = true
        return true
    }
}
