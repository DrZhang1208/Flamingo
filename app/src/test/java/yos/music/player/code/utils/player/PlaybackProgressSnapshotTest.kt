package yos.music.player.code.utils.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackProgressSnapshotTest {
    // 未显式传入已缓冲进度时，退化为与播放位置一致（视觉上等价于没有额外缓冲条）
    @Test fun restoredPositionAndDurationAreAvailableBeforeControllerConnects() {
        assertEquals(PlaybackProgressSnapshot(42000, 180000, 42000),
            playbackProgressSnapshot(null, null, 42000, 180000))
    }

    @Test fun anActualSeekToZeroDoesNotFallBackToOldSavedPosition() {
        assertEquals(PlaybackProgressSnapshot(0, 180000, 0),
            playbackProgressSnapshot(0, 180000, 42000, 180000))
    }

    @Test fun liveSessionWinsAndUnknownPlayerDurationUsesSongMetadata() {
        assertEquals(PlaybackProgressSnapshot(48000, 180000, 48000),
            playbackProgressSnapshot(48000, -9223372036854775807L, 42000, 180000))
        assertEquals(PlaybackProgressSnapshot(48000, 200000, 48000),
            playbackProgressSnapshot(48000, 200000, 42000, 180000))
    }

    @Test fun malformedSavedPositionsAreClampedWithoutDiscardingUnknownDuration() {
        assertEquals(PlaybackProgressSnapshot(180000, 180000, 180000),
            playbackProgressSnapshot(null, null, 200000, 180000))
        assertEquals(PlaybackProgressSnapshot(0, 180000, 0),
            playbackProgressSnapshot(null, null, -100, 180000))
        assertEquals(PlaybackProgressSnapshot(42000, 0, 42000),
            playbackProgressSnapshot(null, null, 42000, 0))
    }

    // 实况播放器已提供真实缓冲进度：优先采用，而不是回退到播放位置
    @Test fun liveBufferedPositionIsUsedWhenProvided() {
        assertEquals(PlaybackProgressSnapshot(42000, 180000, 90000),
            playbackProgressSnapshot(42000, 180000, 0, 180000, playerBufferedPositionMs = 90000))
    }

    // 缓冲永远不少于播放位置——即使上游汇报的缓冲值暂时滞后
    @Test fun bufferedNeverFallsBehindPlaybackPosition() {
        assertEquals(PlaybackProgressSnapshot(90000, 180000, 90000),
            playbackProgressSnapshot(90000, 180000, 0, 180000, playerBufferedPositionMs = 50000))
    }

    // 缓冲值同样按曲目总时长夹住，不越界
    @Test fun bufferedIsClampedToDuration() {
        assertEquals(PlaybackProgressSnapshot(42000, 180000, 180000),
            playbackProgressSnapshot(42000, 180000, 0, 180000, playerBufferedPositionMs = 999000))
    }
}
