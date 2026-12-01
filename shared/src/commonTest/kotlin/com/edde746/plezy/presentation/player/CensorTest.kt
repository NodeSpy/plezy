package com.edde746.plezy.presentation.player

import com.edde746.plezy.playback.CensorPlan
import com.edde746.plezy.playback.CensorRange
import com.edde746.plezy.playback.CensorSound
import com.edde746.plezy.playback.censorFilter
import com.edde746.plezy.playback.session.Censor
import kotlin.test.Test
import kotlin.test.assertEquals

class CensorTest {
    private val ranges = List(40) { CensorRange(100.0 * it + 10, 100.0 * it + 11) }
    private fun filter(from: Int, to: Int) = censorFilter(ranges.subList(from, to), CensorSound.BLEEP)

    @Test
    fun theEngineGetsTheFilterOfTheStepThePositionIsIn() = playerTest {
        playing(position = 0.0, duration = 5000.0)
        assertEquals(emptyList(), engine.censors, "a video that isn't censored")

        sessionInfo { it.copy(censor = Censor(ranges, CensorSound.BLEEP)) }
        assertEquals(listOf<String?>(filter(0, CensorPlan.WINDOW)), engine.censors)

        // Playing through the step sends nothing; past its eighth range the next step's filter goes out.
        position(300.0)
        position(710.5)
        assertEquals(1, engine.censors.size)
        position(711.2)
        assertEquals(filter(8, 24), engine.censors.last())

        // A seek lands in another step, and one back before a range that already played needs it again.
        position(3500.0)
        assertEquals(filter(35, 40), engine.censors.last())
        position(5.0)
        assertEquals(filter(0, CensorPlan.WINDOW), engine.censors.last())
        assertEquals(4, engine.censors.size)
    }

    @Test
    fun pastTheLastRangeTheVideoStaysCensoredWithNoFilterAndTheNextVideoIsNot() = playerTest {
        playing(position = 4500.0, duration = 5000.0)
        sessionInfo { it.copy(censor = Censor(ranges, CensorSound.BLEEP)) }
        assertEquals(listOf<String?>(""), engine.censors)

        sessionInfo { it.copy(resolving = true) }
        assertEquals(listOf("", null), engine.censors)
        sessionInfo { it.copy(resolving = false, censor = null) }
        assertEquals(listOf("", null), engine.censors)
    }
}
