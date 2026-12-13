package yos.music.player.code

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTagEditorTest {

    @Test
    fun mergePropertyMapPreservesUntouchedExtendedTagsAndNormalizesAliases() {
        val original = mapOf(
            "TITLE" to listOf("Old Title"),
            "YEAR" to listOf("2019"),
            "UNSYNCEDLYRICS" to listOf("old lyrics"),
            "ORGANIZATION" to listOf("Old Label"),
            "REPLAYGAIN_TRACK_GAIN" to listOf("-6.5 dB"),
            "ISRC" to listOf("CN1234567890")
        )
        val merged = AudioTagEditor.mergePropertyMap(
            originalRaw = original,
            fields = AudioTagEditor.EditableFields(
                title = "New Title",
                year = 2024,
                label = "New Label",
                lyrics = "[00:01.00]Hello\n[00:05.00]World"
            )
        )
        assertArrayEquals(arrayOf("New Title"), merged["TITLE"])
        assertArrayEquals(arrayOf("2024"), merged["DATE"])
        assertNull(merged["YEAR"])
        assertArrayEquals(arrayOf("New Label"), merged["LABEL"])
        assertNull(merged["ORGANIZATION"])
        assertArrayEquals(arrayOf("[00:01.00]Hello\n[00:05.00]World"), merged["LYRICS"])
        assertNull(merged["UNSYNCEDLYRICS"])
        // 未触碰的原有扩展标签必须完整保留
        assertArrayEquals(arrayOf("-6.5 dB"), merged["REPLAYGAIN_TRACK_GAIN"])
        assertArrayEquals(arrayOf("CN1234567890"), merged["ISRC"])
    }

    @Test
    fun mergePropertyMapAllowsClearingLyricsAndEditingExtraTags() {
        val original = mapOf(
            "TITLE" to listOf("Song"),
            "LYRICS" to listOf("line1"),
            "REPLAYGAIN_TRACK_GAIN" to listOf("-5 dB"),
            "CUSTOM_OLD" to listOf("remove-me")
        )
        val merged = AudioTagEditor.mergePropertyMap(
            originalRaw = original,
            fields = AudioTagEditor.EditableFields(
                title = "Song",
                lyrics = null,
                extraTags = mapOf(
                    "REPLAYGAIN_TRACK_GAIN" to listOf("-5 dB"),
                    "MOOD" to listOf("Chill", "Night")
                )
            )
        )
        assertNull(merged["LYRICS"])
        assertNull(merged["CUSTOM_OLD"])
        assertArrayEquals(arrayOf("-5 dB"), merged["REPLAYGAIN_TRACK_GAIN"])
        assertArrayEquals(arrayOf("Chill", "Night"), merged["MOOD"])
    }

    @Test
    fun shiftLrcTimestampsShiftsAndClampsWhilePreservingFormat() {
        val raw = """
            [ti:Test Song]
            [00:00.30]First line
            [01:02.500]Second line
            [02:10]Third line
        """.trimIndent()

        val delayed = AudioTagEditor.shiftLrcTimestamps(raw, 500L)
        assertEquals(
            """
            [ti:Test Song]
            [00:00.80]First line
            [01:03.000]Second line
            [02:10]Third line
            """.trimIndent(),
            delayed
        )

        val advanced = AudioTagEditor.shiftLrcTimestamps(raw, -500L)
        assertEquals(
            """
            [ti:Test Song]
            [00:00.00]First line
            [01:02.000]Second line
            [02:09]Third line
            """.trimIndent(),
            advanced
        )
    }

    @Test
    fun writableFormatCheckCoversCommonFormatsAndBlocksUnsupportedOnes() {
        assertTrue(AudioTagEditor.isFormatWritable("song.flac"))
        assertTrue(AudioTagEditor.isFormatWritable("track.MP3"))
        assertTrue(AudioTagEditor.isFormatWritable("audio.m4a"))
        assertTrue(AudioTagEditor.isFormatWritable("voice.opus"))
        assertFalse(AudioTagEditor.isFormatWritable("hi-res.dsf"))
        assertFalse(AudioTagEditor.isFormatWritable("archive.ape"))
    }
}
