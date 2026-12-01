package com.edde746.plezy.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SkipFileTest {
    @Test
    fun readsTheSkipsPastTheHeader() {
        val skips = SkipFile.parse(
            """
            0:00:00.00
            subforge 1 size=9 mtime=8 (a description with --> nowhere near a time)

            0:09:08.13 --> 0:09:08.52
            profanity 3 audio (the word; subforge)

            1:02:03.46 --> 1:02:04
            Profane Word 2

            0:14:08.27 --> 0:14:14
            nude image 1 (male, from behind)

            0:20:00 --> 0:21:00
            sex 2 (scene)
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                SkipFileRange(548.13, 548.52, "profanity 3 audio", 3, SkipHandling.AUDIO, "the word; subforge"),
                SkipFileRange(848.27, 854.0, "nude image 1", 1, SkipHandling.VIDEO, "male, from behind"),
                SkipFileRange(1200.0, 1260.0, "sex 2", 2, SkipHandling.SKIP, "scene"),
                SkipFileRange(3723.46, 3724.0, "Profane Word 2", 2, SkipHandling.AUDIO),
            ),
            skips,
        )
    }

    @Test
    fun aSkipSwitchedOffOrBackwardsIsDropped() {
        val skips = SkipFile.parse("0:01:00 --> 0:01:01\n// profanity 1 audio (hell)\n\n0:02:01 --> 0:02:00\nprofanity 1 audio\n\n0:03:00 --> 0:03:01\nprofanity\n")
        assertEquals(listOf(SkipFileRange(180.0, 181.0, "profanity", 1, SkipHandling.SKIP)), skips)
    }

    @Test
    fun timesWithAndWithoutHoursAndMinutes() {
        assertEquals(3723.5, SkipFile.seconds(" 1:02:03.5 "))
        assertEquals(123.0, SkipFile.seconds("2:03"))
        assertEquals(3.25, SkipFile.seconds("3.25"))
        assertNull(SkipFile.seconds("1:2:3:4"))
        assertNull(SkipFile.seconds("soon"))
        assertNull(SkipFile.seconds("-1"))
    }

    @Test
    fun aFileWithoutSkipsHasNone() {
        assertEquals(emptyList(), SkipFile.parse("0:00:00.00\nsubforge 1 size=9 mtime=8 (nothing found)\n"))
        assertEquals(emptyList(), SkipFile.parse(""))
    }
}
