package com.edde746.plezy.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioCensorTest {
    private fun ranges(count: Int) = List(count) { CensorRange(100.0 * it + 10, 100.0 * it + 11) }

    @Test
    fun theFilterIsOneLengthQuotedGraph() {
        val filter = censorFilter(listOf(CensorRange(548.13, 548.52), CensorRange(3723.4104, 3724.0)), CensorSound.BLEEP)
        val graph = "aeval=exprs='if(between(t\\,548.130\\,3724.000)*(gte(nb_in_channels\\,6)*eq(ch\\,2)+lt(nb_in_channels\\,6))\\," +
            "if(between(t\\,548.130\\,548.520)+between(t\\,3723.410\\,3724.000)\\,0.125*sin(2*PI*1000*n/s)\\,val(ch))\\,val(ch))':c=same"
        assertEquals("lavfi=graph=%${graph.length}%$graph", filter)
    }

    @Test
    fun silenceIsVolumeSwitchedOnAFrameEarlyAndNothingIsNoFilter() {
        val graph = "volume=volume=0:enable='between(t\\,0.950\\,2.000)+between(t\\,0.000\\,0.500)'"
        assertEquals("lavfi=graph=%${graph.length}%$graph", censorFilter(listOf(CensorRange(1.0, 2.0), CensorRange(0.02, 0.5)), CensorSound.SILENCE))
        assertEquals("", censorFilter(emptyList(), CensorSound.BLEEP))
        assertEquals("", censorFilter(emptyList(), CensorSound.SILENCE))
    }

    @Test
    fun timesAreMillisecondsWithoutAnExponent() {
        assertEquals("0.000", decimal(0.0))
        assertEquals("0.001", decimal(0.0005))
        assertEquals("12345.679", decimal(12345.6789))
        assertEquals("0.000", decimal(-1.0))
    }

    @Test
    fun aShortPlanIsOneStepForTheWholeVideo() {
        val plan = CensorPlan(ranges(3), CensorSound.BLEEP)
        val step = plan.at(0.0)
        assertEquals(censorFilter(ranges(3), CensorSound.BLEEP), step.filter)
        assertTrue(step.covers(0.0) && step.covers(9999.0))
        // Past the first range, a seek back before it needs it again.
        val later = plan.at(50.0)
        assertEquals(censorFilter(ranges(3).drop(1), CensorSound.BLEEP), later.filter)
        assertFalse(later.covers(10.5))
        assertTrue(later.covers(11.0))
    }

    @Test
    fun aLongPlanStepsHalfAWindowAtATime() {
        val all = ranges(40)
        val plan = CensorPlan(all, CensorSound.BLEEP)
        val first = plan.at(0.0)
        assertEquals(censorFilter(all.take(CensorPlan.WINDOW), CensorSound.BLEEP), first.filter)
        // Right until the eighth range has played; the ninth to sixteenth are in the next step too.
        assertTrue(first.covers(710.99))
        assertFalse(first.covers(711.0))
        val second = plan.at(711.0)
        assertEquals(censorFilter(all.subList(8, 24), CensorSound.BLEEP), second.filter)
        assertTrue(second.covers(711.0))
        // The last ranges: nothing to step to.
        val last = plan.at(3000.0)
        assertEquals(censorFilter(all.drop(30), CensorSound.BLEEP), last.filter)
        assertTrue(last.covers(1e9))
    }

    @Test
    fun pastTheLastRangeTheFilterIsEmptyButTheVideoStaysCensored() {
        val plan = CensorPlan(ranges(2), CensorSound.BLEEP)
        val step = plan.at(500.0)
        assertEquals("", step.filter)
        assertTrue(step.covers(500.0))
        assertFalse(step.covers(110.5), "a seek back into the last range")
        assertEquals(CensorStep("", Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY), CensorPlan(emptyList(), CensorSound.BLEEP).at(5.0))
    }

    @Test
    fun rangesAreSortedJoinedAndCleaned() {
        val plan = CensorPlan(
            listOf(CensorRange(20.0, 21.0), CensorRange(10.0, 11.0), CensorRange(10.5, 12.0), CensorRange(12.0, 12.5), CensorRange(30.0, 30.0), CensorRange(41.0, 40.0)),
            CensorSound.BLEEP,
        )
        assertEquals(listOf(CensorRange(10.0, 12.5), CensorRange(20.0, 21.0)), plan.ranges)
    }

    @Test
    fun onlyTheSilencedSkipsAtTheLevelAndAboveAreCensored() {
        val skips = listOf(
            SkipFileRange(1.0, 2.0, "profanity 1 audio", 1, SkipHandling.AUDIO),
            SkipFileRange(3.0, 4.0, "profanity 2 audio", 2, SkipHandling.AUDIO),
            SkipFileRange(5.0, 6.0, "profanity 3 audio", 3, SkipHandling.AUDIO),
            SkipFileRange(7.0, 8.0, "sex 3", 3, SkipHandling.SKIP),
        )
        assertEquals(listOf(CensorRange(1.0, 2.0), CensorRange(3.0, 4.0), CensorRange(5.0, 6.0)), censoredRanges(skips, 1))
        assertEquals(listOf(CensorRange(5.0, 6.0)), censoredRanges(skips, 3))
    }

    @Test
    fun theReconcilerWritesTheCensorBeforeNormalizationAndKeepsTheAudioDecoded() {
        val writes = mutableListOf<Pair<String, String>>()
        val audio = AudioStateReconciler("loudnorm", exclusiveHint = false, codecs = { "ac3,dts" }, warn = { _, _ -> }) { name, value ->
            writes += name to value
        }
        audio.reconcile(audio.requestPassthrough(true))
        assertEquals(listOf("audio-spdif" to "ac3,dts"), writes)

        // A censored video with nothing near: decoded from here on, and no filter yet.
        writes.clear()
        audio.reconcile(audio.requestCensor(""))
        assertEquals(listOf("audio-spdif" to ""), writes)
        assertFalse(audio.accepted.passesThrough)

        writes.clear()
        audio.reconcile(audio.requestCensor("lavfi=graph=%1%a"))
        audio.reconcile(audio.requestNormalization(true))
        audio.reconcile(audio.requestCensor("lavfi=graph=%1%b"))
        audio.reconcile(audio.requestCensor("lavfi=graph=%1%b"))
        assertEquals(listOf("af" to "lavfi=graph=%1%a", "af" to "lavfi=graph=%1%a,loudnorm", "af" to "lavfi=graph=%1%b,loudnorm"), writes)

        // Off: the normalization filter alone, still decoded for it; with that off too, passthrough comes back.
        writes.clear()
        audio.reconcile(audio.requestCensor(null))
        audio.reconcile(audio.requestNormalization(false))
        assertEquals(listOf("af" to "loudnorm", "af" to "", "audio-spdif" to "ac3,dts"), writes)
    }
}
